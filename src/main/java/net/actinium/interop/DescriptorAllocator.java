package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkDescriptorImageInfo;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkWriteDescriptorSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.Arrays;

import net.vulkanmod.gl.TypedImage;

import static org.lwjgl.vulkan.VK10.*;

final class DescriptorAllocator {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/Descriptors");

    private static final int SETS_PER_POOL = 4096;
    private static final int MAX_POOLS_PER_FRAME = 64;
    private static final int POOL_COUNT = 3;
    private static final int VK_ERROR_OUT_OF_POOL_MEMORY = -1000069000;

    private static final long[][] POOLS = new long[POOL_COUNT][0];
    private static final int[] CURSOR = new int[POOL_COUNT];

    private static int current;
    private static int epoch;
    private static boolean exhaustionReported;

    private static long setsAllocated;
    private static long setsReused;

    private DescriptorAllocator() {
    }

    static void beginFrame(VulkanBackend ctx) {
        current = (current + 1) % POOL_COUNT;
        epoch++;
        long[] pools = POOLS[current];
        for (int i = 0; i < pools.length && i <= CURSOR[current]; i++) {
            vkResetDescriptorPool(ctx.device(), pools[i], 0);
        }
        CURSOR[current] = 0;
    }

    static void destroy(VulkanBackend ctx) {
        for (int slot = 0; slot < POOL_COUNT; slot++) {
            for (long pool : POOLS[slot]) {
                vkDestroyDescriptorPool(ctx.device(), pool, null);
            }
            POOLS[slot] = new long[0];
            CURSOR[slot] = 0;
        }
        epoch++;
    }

    static long setsAllocated() {
        return setsAllocated;
    }

    static long setsReused() {
        return setsReused;
    }

    static void forget(ActiniumGLState.GLProgram program) {
        program.cachedSetEpoch = -1;
        program.uniformEpoch = -1;
        if (program.uniformShadow != null) {
            MemoryUtil.memFree(program.uniformShadow);
            program.uniformShadow = null;
        }
    }

    private static final boolean REUSE_RESOURCE_SETS =
            Boolean.parseBoolean(System.getProperty("actinium.reuseResourceSets", "true"));

    static long setFor(ActiniumGLState state) {
        ActiniumGLState.GLProgram program = state.program(state.boundProgram());
        if (program == null || program.descriptorSetLayout == VK_NULL_HANDLE) {
            return VK_NULL_HANDLE;
        }
        VulkanBackend ctx = VulkanBackend.require();

        int samplerCount = program.samplerBindings.size();
        if (program.boundViews.length != samplerCount) {
            program.boundViews = new long[samplerCount];
            program.boundSamplers = new long[samplerCount];
            program.boundBindings = new int[samplerCount];
            program.boundGeneral = new boolean[samplerCount];
            program.cachedSetEpoch = -1;
        }

        boolean reuse = program.cachedSetEpoch == epoch;
        int index = 0;
        for (int binding : program.samplerBindings.values()) {
            int unit = binding < program.samplerUnits.length ? program.samplerUnits[binding] : 0;
            String type = program.samplerTypes.get(binding);
            ActiniumGLState.GLTexture texture = state.texture(state.boundTexture(unit));
            long view = VK_NULL_HANDLE;
            long sampler = VK_NULL_HANDLE;
            boolean general = false;
            if (type != null && TypedImage.needsTypedDescriptor(type)) {
                int target = TypedImage.targetOf(type);
                char component = TypedImage.componentOf(type);
                if (target == TypedImage.GL_TEXTURE_BUFFER) {
                    view = TypedTextures.texelView(unit, component);
                } else {
                    TypedTextures.Texture typed = TypedTextures.sampled(target, unit, component);
                    view = typed.imageView();
                    sampler = typed.sampler();
                    general = typed.general;
                }
            } else if (texture != null && texture.vkImageView != VK_NULL_HANDLE) {
                if (texture.currentLayout != VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL) {
                    TextureUploader.makeSampleable(ctx, texture);
                }
                texture.markUsed();
                view = texture.vkImageView;
                general = texture.storageGeneral;
                ActiniumGLState.GLTexture params = state.boundSamplerObject(unit);
                if (params == null) {
                    params = texture;
                }
                sampler = !program.translated && type != null && type.endsWith("Shadow") && TextureUploader.isDepth(texture.internalFormat)
                        ? SamplerCache.comparingFor(params) : SamplerCache.forTexture(params, texture);
            }
            if (program.boundViews[index] != view || program.boundSamplers[index] != sampler
                    || program.boundBindings[index] != binding || program.boundGeneral[index] != general) {
                program.boundViews[index] = view;
                program.boundSamplers[index] = sampler;
                program.boundBindings[index] = binding;
                program.boundGeneral[index] = general;
                reuse = false;
            }
            index++;
        }

        int uniformOffset = -1;
        if (program.uniformStaging != null) {
            uniformOffset = uniformOffsetFor(program);
            if (uniformOffset < 0) {
                return VK_NULL_HANDLE;
            }
            program.dynamicOffset = uniformOffset;
            if (UniformRing.currentBuffer() != program.cachedSetUniformBuffer) {
                reuse = false;
            }
        }

        long[] resources = resolveResources(ctx, state, program);
        if (!REUSE_RESOURCE_SETS && resources.length > 0
                || !java.util.Arrays.equals(resources, program.boundResources)) {
            if (program.boundResources.length != resources.length) {
                program.boundResources = new long[resources.length];
            }
            System.arraycopy(resources, 0, program.boundResources, 0, resources.length);
            reuse = false;
        }

        if (reuse) {
            setsReused++;
            return program.cachedSet;
        }

        long set = allocate(ctx, program.descriptorSetLayout);
        if (set == VK_NULL_HANDLE) {
            program.cachedSetEpoch = -1;
            return VK_NULL_HANDLE;
        }
        setsAllocated++;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            int writeCount = 0;
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(1 + samplerCount
                    + program.bufferDescriptors.size() + program.imageDescriptors.size(), stack);

            if (program.uniformStaging != null) {
                VkDescriptorBufferInfo.Buffer bufferInfo = VkDescriptorBufferInfo.calloc(1, stack)
                        .buffer(UniformRing.currentBuffer())
                        .offset(0)
                        .range(program.uniformStaging.remaining());
                writes.get(writeCount++)
                        .sType$Default()
                        .dstSet(set)
                        .dstBinding(0)
                        .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC)
                        .descriptorCount(1)
                        .pBufferInfo(bufferInfo);
            }

            for (int i = 0; i < samplerCount; i++) {
                if (program.boundViews[i] == VK_NULL_HANDLE) {
                    continue;
                }
                String type = program.samplerTypes.get(program.boundBindings[i]);
                boolean typed = type != null && TypedImage.needsTypedDescriptor(type);
                if (typed && TypedImage.targetOf(type) == TypedImage.GL_TEXTURE_BUFFER) {
                    writes.get(writeCount++).sType$Default().dstSet(set).dstBinding(program.boundBindings[i])
                            .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER).descriptorCount(1)
                            .pTexelBufferView(stack.longs(program.boundViews[i]));
                    continue;
                }
                int unit = program.boundBindings[i] < program.samplerUnits.length ? program.samplerUnits[program.boundBindings[i]] : 0;
                ActiniumGLState.GLTexture sampled = typed ? null : state.texture(state.boundTexture(unit));
                boolean general = program.boundGeneral[i];
                VkDescriptorImageInfo.Buffer imageInfo = VkDescriptorImageInfo.calloc(1, stack)
                        .imageLayout(general ? VK_IMAGE_LAYOUT_GENERAL : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                        .imageView(program.boundViews[i])
                        .sampler(program.boundSamplers[i]);
                writes.get(writeCount++)
                        .sType$Default()
                        .dstSet(set)
                        .dstBinding(program.boundBindings[i])
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1)
                        .pImageInfo(imageInfo);
            }

            int slot = 0;
            for (int[] descriptor : program.bufferDescriptors) {
                VkDescriptorBufferInfo.Buffer info = VkDescriptorBufferInfo.calloc(1, stack)
                        .buffer(resources[slot]).offset(resources[slot + 1]).range(resources[slot + 2]);
                slot += 3;
                writes.get(writeCount++).sType$Default().dstSet(set).dstBinding(descriptor[0]).descriptorType(descriptor[1])
                        .descriptorCount(1).pBufferInfo(info);
            }

            for (int[] descriptor : program.imageDescriptors) {
                long view = resources[slot++];
                if (descriptor[2] == TypedImage.GL_TEXTURE_BUFFER) {
                    writes.get(writeCount++).sType$Default().dstSet(set).dstBinding(descriptor[0]).descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_TEXEL_BUFFER)
                            .descriptorCount(1).pTexelBufferView(stack.longs(view));
                    continue;
                }
                VkDescriptorImageInfo.Buffer info = VkDescriptorImageInfo.calloc(1, stack).imageLayout(VK_IMAGE_LAYOUT_GENERAL).imageView(view);
                writes.get(writeCount++).sType$Default().dstSet(set).dstBinding(descriptor[0]).descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                        .descriptorCount(1).pImageInfo(info);
            }

            if (writeCount > 0) {
                writes.limit(writeCount);
                vkUpdateDescriptorSets(ctx.device(), writes, null);
            }
        }

        program.cachedSet = set;
        program.cachedSetEpoch = epoch;
        program.cachedSetUniformOffset = uniformOffset;
        program.cachedSetUniformBuffer = UniformRing.currentBuffer();
        return set;
    }

    private static long[] resolveResources(VulkanBackend ctx, ActiniumGLState state, ActiniumGLState.GLProgram program) {
        int length = program.bufferDescriptors.size() * 3 + program.imageDescriptors.size();
        if (program.resolvedResources.length != length) {
            program.resolvedResources = new long[length];
        }
        long[] out = program.resolvedResources;
        int slot = 0;
        for (int[] descriptor : program.bufferDescriptors) {
            int point = descriptor[4] == 1 ? descriptor[3]
                    : descriptor[2] == GLConstants.GL_UNIFORM_BUFFER
                    ? (descriptor[3] < program.uniformBlockPoints.length ? program.uniformBlockPoints[descriptor[3]] : 0)
                    : (descriptor[3] < program.storageBlockPoints.length ? program.storageBlockPoints[descriptor[3]] : 0);
            long[] binding = state.indexedBuffer(descriptor[2], point);
            ActiniumGLState.GLBuffer buffer = binding != null ? state.buffer((int) binding[0]) : null;
            if (buffer == null || buffer.vkBuffer == VK_NULL_HANDLE || binding[1] >= buffer.size) {
                out[slot] = dummyBuffer(ctx);
                out[slot + 1] = 0;
                out[slot + 2] = DUMMY_SIZE;
            } else {
                buffer.markUsed();
                if (descriptor[2] != GLConstants.GL_UNIFORM_BUFFER) {
                    buffer.blank = false;
                    buffer.revision++;
                }
                long offset = binding[1];
                out[slot] = buffer.vkBuffer;
                out[slot + 1] = offset;
                out[slot + 2] = binding[2] > 0 ? Math.min(binding[2], buffer.size - offset) : buffer.size - offset;
            }
            slot += 3;
        }
        for (int[] descriptor : program.imageDescriptors) {
            int unit = descriptor[1] < program.imageUnits.length ? program.imageUnits[descriptor[1]] : 0;
            if (descriptor[2] == TypedImage.GL_TEXTURE_BUFFER) {
                out[slot++] = TypedTextures.storageTexelView(state.imageUnitTexture(unit), (char) descriptor[3]);
                continue;
            }
            if (descriptor[2] != TypedImage.GL_TEXTURE_2D || descriptor[3] != 'f') {
                out[slot++] = TypedTextures.storage(state.imageUnitTexture(unit), descriptor[2], (char) descriptor[3]).imageView();
                continue;
            }
            ActiniumGLState.GLTexture texture = state.texture(state.imageUnitTexture(unit));
            if (texture != null && texture.storageCapable && texture.vkImageView != VK_NULL_HANDLE) {
                TextureUploader.makeGeneral(ctx, texture);
                texture.markUsed();
                out[slot++] = texture.vkImageView;
            } else {
                out[slot++] = dummyImage(ctx);
            }
        }
        return out;
    }

    private static final int DUMMY_SIZE = 65536;
    private static ActiniumGLState.GLBuffer dummyBuffer;
    private static ActiniumGLState.GLTexture dummyImage;

    private static long dummyBuffer(VulkanBackend ctx) {
        if (dummyBuffer == null) {
            dummyBuffer = new ActiniumGLState.GLBuffer(-1);
            dummyBuffer.readable = true;
            ByteBuffer zeros = org.lwjgl.system.MemoryUtil.memCalloc(DUMMY_SIZE);
            try {
                BufferUploader.upload(ctx, dummyBuffer, zeros, true);
            } finally {
                org.lwjgl.system.MemoryUtil.memFree(zeros);
            }
        }
        return dummyBuffer.vkBuffer;
    }

    private static long dummyImage(VulkanBackend ctx) {
        if (dummyImage == null) {
            dummyImage = new ActiniumGLState.GLTexture(-1);
            TextureUploader.upload(ctx, dummyImage, 0, 0x8058, 1, 1, 0x1908, 0x1401, null);
        }
        TextureUploader.makeGeneral(ctx, dummyImage);
        return dummyImage.vkImageView;
    }

    private static int uniformOffsetFor(ActiniumGLState.GLProgram program) {
        ByteBuffer staging = program.uniformStaging;
        int size = staging.remaining();
        ByteBuffer shadow = program.uniformShadow;
        if (program.uniformEpoch == epoch && shadow != null && shadow.remaining() == size
                && staging.mismatch(shadow) == -1) {
            return program.uniformOffset;
        }
        int offset = UniformRing.write(staging);
        if (offset < 0) {
            program.uniformEpoch = -1;
            return -1;
        }
        if (shadow == null || shadow.capacity() != size) {
            if (shadow != null) {
                MemoryUtil.memFree(shadow);
            }
            shadow = MemoryUtil.memAlloc(size);
            program.uniformShadow = shadow;
        }
        MemoryUtil.memCopy(MemoryUtil.memAddress(staging), MemoryUtil.memAddress(shadow), size);
        program.uniformOffset = offset;
        program.uniformEpoch = epoch;
        return offset;
    }

    private static long allocate(VulkanBackend ctx, long layout) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType$Default()
                    .pSetLayouts(stack.longs(layout));
            LongBuffer pSet = stack.mallocLong(1);
            while (CURSOR[current] < MAX_POOLS_PER_FRAME) {
                allocInfo.descriptorPool(pool(ctx, CURSOR[current]));
                int result = vkAllocateDescriptorSets(ctx.device(), allocInfo, pSet);
                if (result == VK_SUCCESS) {
                    return pSet.get(0);
                }
                if (result != VK_ERROR_OUT_OF_POOL_MEMORY && result != VK_ERROR_FRAGMENTED_POOL) {
                    LOGGER.warn("Descriptor set allocation failed ({}); draw skipped",
                            net.actinium.core.VkResults.describe(result));
                    return VK_NULL_HANDLE;
                }
                CURSOR[current]++;
            }
            if (!exhaustionReported) {
                exhaustionReported = true;
                LOGGER.error("More than {} descriptor sets in one frame; further draws are skipped",
                        SETS_PER_POOL * MAX_POOLS_PER_FRAME);
            }
            return VK_NULL_HANDLE;
        }
    }

    private static long pool(VulkanBackend ctx, int index) {
        long[] pools = POOLS[current];
        if (index < pools.length) {
            return pools[index];
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorPoolSize.Buffer sizes = VkDescriptorPoolSize.calloc(7, stack);
            sizes.get(5).type(VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER).descriptorCount(SETS_PER_POOL * 4);
            sizes.get(6).type(VK_DESCRIPTOR_TYPE_STORAGE_TEXEL_BUFFER).descriptorCount(SETS_PER_POOL * 4);
            sizes.get(4).type(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC).descriptorCount(SETS_PER_POOL);
            sizes.get(0).type(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(SETS_PER_POOL * 4);
            sizes.get(1).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(SETS_PER_POOL * ActiniumGLState.MAX_TEXTURE_UNITS);
            sizes.get(2).type(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).descriptorCount(SETS_PER_POOL * 4);
            sizes.get(3).type(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(SETS_PER_POOL * 4);

            VkDescriptorPoolCreateInfo info = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType$Default()
                    .maxSets(SETS_PER_POOL)
                    .pPoolSizes(sizes);

            LongBuffer pPool = stack.mallocLong(1);
            int result = vkCreateDescriptorPool(ctx.device(), info, null, pPool);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("vkCreateDescriptorPool failed: "
                        + net.actinium.core.VkResults.describe(result));
            }
            long[] grown = Arrays.copyOf(pools, index + 1);
            grown[index] = pPool.get(0);
            POOLS[current] = grown;
            if (index > 0) {
                LOGGER.debug("Descriptor pool {} added to frame slot {}", index + 1, current);
            }
            return grown[index];
        }
    }
}
