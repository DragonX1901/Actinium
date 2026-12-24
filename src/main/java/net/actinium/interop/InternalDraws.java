package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import net.actinium.core.ShaderCompiler;
import net.actinium.core.VkContext;
import net.vulkanmod.gl.TypedImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDescriptorImageInfo;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkFramebufferCreateInfo;
import org.lwjgl.vulkan.VkGraphicsPipelineCreateInfo;
import org.lwjgl.vulkan.VkImageViewCreateInfo;
import org.lwjgl.vulkan.VkPipelineColorBlendAttachmentState;
import org.lwjgl.vulkan.VkPipelineColorBlendStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDepthStencilStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDynamicStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineInputAssemblyStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPipelineMultisampleStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineRasterizationStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo;
import org.lwjgl.vulkan.VkPipelineVertexInputStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineViewportStateCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;
import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkRenderPassBeginInfo;
import org.lwjgl.vulkan.VkSamplerCreateInfo;
import org.lwjgl.vulkan.VkViewport;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.vulkan.VK10.*;

final class InternalDraws {
    private static final String VERTEX = """
            #version 450
            layout(location = 0) flat out int layer;
            void main() {
                layer = gl_InstanceIndex;
                gl_Position = vec4(vec2((gl_VertexIndex << 1) & 2, gl_VertexIndex & 2) * 2.0 - 1.0, 0.0, 1.0);
            }
            """;
    private static final String LAYERS = """
            #version 450
            layout(triangles) in;
            layout(triangle_strip, max_vertices = 3) out;
            layout(location = 0) flat in int layer[];
            void main() {
                for (int i = 0; i < 3; i++) {
                    gl_Position = gl_in[i].gl_Position;
                    gl_Layer = layer[0];
                    EmitVertex();
                }
            }
            """;
    private static final String CLEAR = """
            #version 450
            layout(push_constant) uniform Values { KINDvec4 value; };
            layout(location = SLOT) out KINDvec4 colour;
            void main() { colour = value; }
            """;
    private static final String COPY = """
            #version 450
            layout(push_constant) uniform Values { ivec4 shift; };
            layout(set = 0, binding = 0) uniform KINDsampler2D source;
            layout(location = 0) out KINDvec4 colour;
            void main() { colour = texelFetch(source, ivec2(gl_FragCoord.xy) + shift.xy, 0); }
            """;
    private static final String COPY_DEPTH = """
            #version 450
            layout(push_constant) uniform Values { ivec4 shift; };
            layout(set = 0, binding = 0) uniform sampler2D source;
            void main() { gl_FragDepth = texelFetch(source, ivec2(gl_FragCoord.xy) + shift.xy, 0).r; }
            """;
    private static final String COPY_STENCIL_BIT = """
            #version 450
            layout(push_constant) uniform Values { ivec4 shift; };
            layout(set = 0, binding = 0) uniform usampler2D source;
            void main() {
                if ((texelFetch(source, ivec2(gl_FragCoord.xy) + shift.xy, 0).r & uint(shift.z)) == 0u) {
                    discard;
                }
            }
            """;
    private static final String NOTHING = """
            #version 450
            void main() { }
            """;
    private static final int PUSH_BYTES = 16;

    private record Key(long pass, String fragment, int attachment, int mask, boolean depth, boolean stencil, boolean layered) {
    }

    private static final Map<Key, Long> PIPELINES = new HashMap<>();
    private static final Map<String, Long> MODULES = new HashMap<>();
    private static long setLayout;
    private static long pipelineLayout;
    private static long sampler;

    private InternalDraws() {
    }

    private static String kind(int vkFormat) {
        char kind = TypedImage.kindOf(vkFormat);
        return kind == 'f' ? "" : String.valueOf(kind);
    }

    static void clearColour(VkCommandBuffer cmd, long pass, int attachment, int format, int mask, int[] bits, VkRect2D area, int layers) {
        String fragment = CLEAR.replace("KIND", kind(format)).replace("SLOT", Integer.toString(attachment));
        begin(cmd, new Key(pass, fragment, attachment, mask, false, false, layers > 1), area);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkCmdPushConstants(cmd, pipelineLayout, VK_SHADER_STAGE_FRAGMENT_BIT, 0, stack.ints(bits));
        }
        vkCmdDraw(cmd, 3, layers, 0, 0);
    }

    static void clearStencil(VkCommandBuffer cmd, long pass, int value, int writeMask, VkRect2D area, int layers) {
        begin(cmd, new Key(pass, NOTHING, -1, 0, false, true, layers > 1), area);
        vkCmdSetStencilReference(cmd, VK_STENCIL_FACE_FRONT_AND_BACK, value);
        vkCmdSetStencilWriteMask(cmd, VK_STENCIL_FACE_FRONT_AND_BACK, writeMask);
        vkCmdDraw(cmd, 3, layers, 0, 0);
    }

    static void spread(VkCommandBuffer cmd, ActiniumGLState.GLTexture source, ActiniumGLState.GLTexture destination,
                       int srcX, int srcY, int dstX, int dstY, int width, int height, int aspects) {
        VulkanBackend ctx = VulkanBackend.require();
        boolean depth = TextureUploader.isDepth(destination.internalFormat);
        long pass = FramebufferCache.passFor(ctx, depth ? new int[0] : new int[]{destination.internalFormat},
                depth ? destination.internalFormat : VK_FORMAT_UNDEFINED, destination.samples);
        FramebufferCache.transition(cmd, source, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        FramebufferCache.transition(cmd, destination, VK_IMAGE_LAYOUT_GENERAL);
        TransferQueue.fullBarrier(cmd);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer pFramebuffer = stack.mallocLong(1);
            VkContext.check(vkCreateFramebuffer(ctx.device(), VkFramebufferCreateInfo.calloc(stack)
                    .sType$Default()
                    .renderPass(pass)
                    .pAttachments(stack.longs(FramebufferCache.attachmentViewOf(destination)))
                    .width(destination.width)
                    .height(destination.height)
                    .layers(1), null, pFramebuffer), "vkCreateFramebuffer");
            long framebuffer = pFramebuffer.get(0);
            DeferredDestroy.run(() -> vkDestroyFramebuffer(ctx.device(), framebuffer, null));

            VkRect2D area = VkRect2D.calloc(stack);
            area.offset().set(dstX, dstY);
            area.extent().set(width, height);
            vkCmdBeginRenderPass(cmd, VkRenderPassBeginInfo.calloc(stack)
                    .sType$Default()
                    .renderPass(pass)
                    .framebuffer(framebuffer)
                    .renderArea(area), VK_SUBPASS_CONTENTS_INLINE);
            if ((aspects & VK_IMAGE_ASPECT_STENCIL_BIT) != 0) {
                spreadStencil(ctx, cmd, stack, pass, source, srcX - dstX, srcY - dstY, area);
            }
            if ((aspects & (VK_IMAGE_ASPECT_COLOR_BIT | VK_IMAGE_ASPECT_DEPTH_BIT)) != 0) {
                String fragment = depth ? COPY_DEPTH : COPY.replace("KIND", kind(destination.internalFormat));
                begin(cmd, new Key(pass, fragment, depth ? -1 : 0, 0xF, depth, false, false), area);
                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipelineLayout, 0,
                        stack.longs(sourceSet(ctx, stack, source, source.vkImageView)), null);
                vkCmdPushConstants(cmd, pipelineLayout, VK_SHADER_STAGE_FRAGMENT_BIT, 0, stack.ints(srcX - dstX, srcY - dstY, 0, 0));
                vkCmdDraw(cmd, 3, 1, 0, 0);
            }
            vkCmdEndRenderPass(cmd);
        }
        TransferQueue.fullBarrier(cmd);
        FramebufferCache.transition(cmd, destination, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
    }

    private static void spreadStencil(VulkanBackend ctx, VkCommandBuffer cmd, MemoryStack stack, long pass, ActiniumGLState.GLTexture source,
                                      int shiftX, int shiftY, VkRect2D area) {
        VkImageViewCreateInfo info = VkImageViewCreateInfo.calloc(stack)
                .sType$Default()
                .image(source.vkImage)
                .viewType(VK_IMAGE_VIEW_TYPE_2D)
                .format(source.internalFormat);
        info.subresourceRange().aspectMask(VK_IMAGE_ASPECT_STENCIL_BIT)
                .baseMipLevel(source.baseLevel).levelCount(1).baseArrayLayer(source.baseLayer).layerCount(1);
        LongBuffer pView = stack.mallocLong(1);
        VkContext.check(vkCreateImageView(ctx.device(), info, null, pView), "vkCreateImageView");
        long view = pView.get(0);
        DeferredDestroy.run(() -> vkDestroyImageView(ctx.device(), view, null));

        clearStencil(cmd, pass, 0, 0xFF, area, 1);
        begin(cmd, new Key(pass, COPY_STENCIL_BIT, -1, 0, false, true, false), area);
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipelineLayout, 0,
                stack.longs(sourceSet(ctx, stack, source, view)), null);
        vkCmdSetStencilReference(cmd, VK_STENCIL_FACE_FRONT_AND_BACK, 0xFF);
        for (int bit = 1; bit <= 0x80; bit <<= 1) {
            vkCmdSetStencilWriteMask(cmd, VK_STENCIL_FACE_FRONT_AND_BACK, bit);
            vkCmdPushConstants(cmd, pipelineLayout, VK_SHADER_STAGE_FRAGMENT_BIT, 0, new int[]{shiftX, shiftY, bit, 0});
            vkCmdDraw(cmd, 3, 1, 0, 0);
        }
    }

    private static long sourceSet(VulkanBackend ctx, MemoryStack stack, ActiniumGLState.GLTexture source, long view) {
        LongBuffer handle = stack.mallocLong(1);
        VkContext.check(vkCreateDescriptorPool(ctx.device(), VkDescriptorPoolCreateInfo.calloc(stack)
                .sType$Default()
                .maxSets(1)
                .pPoolSizes(VkDescriptorPoolSize.calloc(1, stack).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(1)),
                null, handle), "vkCreateDescriptorPool");
        long pool = handle.get(0);
        DeferredDestroy.run(() -> vkDestroyDescriptorPool(ctx.device(), pool, null));
        VkContext.check(vkAllocateDescriptorSets(ctx.device(), VkDescriptorSetAllocateInfo.calloc(stack)
                .sType$Default()
                .descriptorPool(pool)
                .pSetLayouts(stack.longs(setLayout)), handle), "vkAllocateDescriptorSets");
        long set = handle.get(0);
        VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1, stack);
        write.get(0)
                .sType$Default()
                .dstSet(set)
                .descriptorCount(1)
                .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                .pImageInfo(VkDescriptorImageInfo.calloc(1, stack)
                        .sampler(sampler)
                        .imageView(view)
                        .imageLayout(source.currentLayout));
        vkUpdateDescriptorSets(ctx.device(), write, null);
        return set;
    }

    private static void begin(VkCommandBuffer cmd, Key key, VkRect2D area) {
        VulkanBackend ctx = VulkanBackend.require();
        if (pipelineLayout == VK_NULL_HANDLE) {
            createLayout(ctx);
        }
        long pipeline = PIPELINES.computeIfAbsent(key, k -> build(ctx, k));
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkCmdSetViewport(cmd, 0, VkViewport.calloc(1, stack)
                    .x(area.offset().x()).y(area.offset().y())
                    .width(area.extent().width()).height(area.extent().height())
                    .minDepth(0.0f).maxDepth(1.0f));
            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack);
            scissor.put(0, area);
            vkCmdSetScissor(cmd, 0, scissor);
        }
    }

    private static void createLayout(VulkanBackend ctx) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer handle = stack.mallocLong(1);
            VkContext.check(vkCreateSampler(ctx.device(), VkSamplerCreateInfo.calloc(stack).sType$Default(), null, handle), "vkCreateSampler");
            sampler = handle.get(0);
            VkContext.check(vkCreateDescriptorSetLayout(ctx.device(), VkDescriptorSetLayoutCreateInfo.calloc(stack)
                    .sType$Default()
                    .pBindings(VkDescriptorSetLayoutBinding.calloc(1, stack)
                            .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                            .descriptorCount(1)
                            .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT)), null, handle), "vkCreateDescriptorSetLayout");
            setLayout = handle.get(0);
            VkContext.check(vkCreatePipelineLayout(ctx.device(), VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType$Default()
                    .pSetLayouts(stack.longs(setLayout))
                    .pPushConstantRanges(VkPushConstantRange.calloc(1, stack)
                            .stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT).size(PUSH_BYTES)), null, handle), "vkCreatePipelineLayout");
            pipelineLayout = handle.get(0);
        }
    }

    private static long module(VulkanBackend ctx, String source, ShaderCompiler.Stage stage) {
        return MODULES.computeIfAbsent(source, text -> {
            ShaderCompiler compiler = ShaderConverter.compiler();
            return compiler.createModule(ctx.device(), compiler.compile("internal." + stage, text, stage));
        });
    }

    private static long build(VulkanBackend ctx, Key key) {
        FramebufferCache.PassInfo pass = FramebufferCache.passInfo(key.pass());
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(key.layered() ? 3 : 2, stack);
            stages.get(0).sType$Default().stage(VK_SHADER_STAGE_VERTEX_BIT)
                    .module(module(ctx, VERTEX, ShaderCompiler.Stage.VERTEX)).pName(stack.UTF8("main"));
            stages.get(1).sType$Default().stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .module(module(ctx, key.fragment(), ShaderCompiler.Stage.FRAGMENT)).pName(stack.UTF8("main"));
            if (key.layered()) {
                stages.get(2).sType$Default().stage(VK_SHADER_STAGE_GEOMETRY_BIT)
                        .module(module(ctx, LAYERS, ShaderCompiler.Stage.GEOMETRY)).pName(stack.UTF8("main"));
            }

            VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                    .sType$Default()
                    .depthTestEnable(key.depth())
                    .depthWriteEnable(key.depth())
                    .depthCompareOp(VK_COMPARE_OP_ALWAYS)
                    .stencilTestEnable(key.stencil());
            depthStencil.front().compareOp(VK_COMPARE_OP_ALWAYS).passOp(VK_STENCIL_OP_REPLACE).compareMask(0xFF);
            depthStencil.back().set(depthStencil.front());

            VkPipelineColorBlendAttachmentState.Buffer blend = VkPipelineColorBlendAttachmentState.calloc(pass.colours(), stack);
            for (int i = 0; i < pass.colours(); i++) {
                blend.get(i).colorWriteMask(i == key.attachment() ? key.mask() : 0);
            }

            VkGraphicsPipelineCreateInfo.Buffer info = VkGraphicsPipelineCreateInfo.calloc(1, stack);
            info.get(0)
                    .sType$Default()
                    .pStages(stages)
                    .pVertexInputState(VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default())
                    .pInputAssemblyState(VkPipelineInputAssemblyStateCreateInfo.calloc(stack).sType$Default()
                            .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST))
                    .pViewportState(VkPipelineViewportStateCreateInfo.calloc(stack).sType$Default().viewportCount(1).scissorCount(1))
                    .pRasterizationState(VkPipelineRasterizationStateCreateInfo.calloc(stack).sType$Default()
                            .polygonMode(VK_POLYGON_MODE_FILL).cullMode(VK_CULL_MODE_NONE).lineWidth(1.0f))
                    .pMultisampleState(VkPipelineMultisampleStateCreateInfo.calloc(stack).sType$Default().rasterizationSamples(pass.samples()))
                    .pDepthStencilState(depthStencil)
                    .pColorBlendState(VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default().pAttachments(blend))
                    .pDynamicState(VkPipelineDynamicStateCreateInfo.calloc(stack).sType$Default()
                            .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR,
                                    VK_DYNAMIC_STATE_STENCIL_WRITE_MASK, VK_DYNAMIC_STATE_STENCIL_REFERENCE)))
                    .layout(pipelineLayout)
                    .renderPass(key.pass())
                    .basePipelineIndex(-1);
            LongBuffer pPipeline = stack.mallocLong(1);
            VkContext.check(vkCreateGraphicsPipelines(ctx.device(), PipelineBuilder.pipelineCache(ctx), info, null, pPipeline),
                    "vkCreateGraphicsPipelines");
            return pPipeline.get(0);
        }
    }

    static void destroy(VulkanBackend ctx) {
        for (long pipeline : PIPELINES.values()) {
            vkDestroyPipeline(ctx.device(), pipeline, null);
        }
        PIPELINES.clear();
        for (long module : MODULES.values()) {
            vkDestroyShaderModule(ctx.device(), module, null);
        }
        MODULES.clear();
        vkDestroyPipelineLayout(ctx.device(), pipelineLayout, null);
        vkDestroyDescriptorSetLayout(ctx.device(), setLayout, null);
        vkDestroySampler(ctx.device(), sampler, null);
        pipelineLayout = VK_NULL_HANDLE;
        setLayout = VK_NULL_HANDLE;
        sampler = VK_NULL_HANDLE;
    }
}
