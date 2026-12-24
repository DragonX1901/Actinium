package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkImageMemoryBarrier;
import org.lwjgl.vulkan.VkImageViewCreateInfo;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.vulkan.VK10.*;

final class TextureUploader {
    private TextureUploader() {
    }

    static boolean isDepth(int vkFormat) {
        return aspect(vkFormat) != VK_IMAGE_ASPECT_COLOR_BIT;
    }

    static int sampledAspect(int vkFormat) {
        return isDepth(vkFormat) ? VK_IMAGE_ASPECT_DEPTH_BIT : VK_IMAGE_ASPECT_COLOR_BIT;
    }

    static boolean hasStencil(int vkFormat) {
        return (aspect(vkFormat) & VK_IMAGE_ASPECT_STENCIL_BIT) != 0;
    }

    static int aspect(int vkFormat) {
        return switch (vkFormat) {
            case VK_FORMAT_D16_UNORM, VK_FORMAT_X8_D24_UNORM_PACK32, VK_FORMAT_D32_SFLOAT -> VK_IMAGE_ASPECT_DEPTH_BIT;
            case VK_FORMAT_D16_UNORM_S8_UINT, VK_FORMAT_D24_UNORM_S8_UINT, VK_FORMAT_D32_SFLOAT_S8_UINT ->
                    VK_IMAGE_ASPECT_DEPTH_BIT | VK_IMAGE_ASPECT_STENCIL_BIT;
            default -> VK_IMAGE_ASPECT_COLOR_BIT;
        };
    }

    static void upload(VulkanBackend ctx, ActiniumGLState.GLTexture texture, int level, int internalFormat,
                       int width, int height, int format, int type, ByteBuffer pixels) {
        int vkFormat = format(internalFormat);

        if (level > 0) {
            if (texture.vkImage == VK_NULL_HANDLE || texture.borrowed || texture.internalFormat != vkFormat
                    || width != Math.max(1, texture.width >> level) || height != Math.max(1, texture.height >> level)) {
                return;
            }
            enableMipmaps(ctx, texture);
            if (level < texture.mipLevels) {
                texture.definedLevels = Math.max(texture.definedLevels, level + 1);
                uploadRegion(ctx, texture, level, 0, 0, width, height, format, type, pixels);
            }
            return;
        }

        if (texture.vkImage == VK_NULL_HANDLE || texture.width != width || texture.height != height
                || texture.internalFormat != vkFormat || texture.samples != 1) {
            createImage(ctx, texture, width, height, vkFormat, 1);
        }
        if (pixels == null || isDepth(vkFormat)) {
            return;
        }
        uploadRegion(ctx, texture, 0, 0, 0, width, height, format, type, pixels);
    }

    static void allocate(VulkanBackend ctx, ActiniumGLState.GLTexture texture, int internalFormat, int width, int height, int samples) {
        int vkFormat = format(internalFormat);
        int supported = samples > 1 ? supportedSamples(ctx, vkFormat, samples) : 1;
        if (texture.vkImage == VK_NULL_HANDLE || texture.width != width || texture.height != height
                || texture.internalFormat != vkFormat || texture.samples != supported) {
            createImage(ctx, texture, width, height, vkFormat, supported);
        }
    }

    static void resolveTarget(VulkanBackend ctx, ActiniumGLState.GLTexture target, ActiniumGLState.GLTexture source) {
        if (target.vkImage == VK_NULL_HANDLE || target.width != source.width || target.height != source.height
                || target.internalFormat != source.internalFormat) {
            createImage(ctx, target, source.width, source.height, source.internalFormat, 1);
        }
    }

    static int supportedSamples(VulkanBackend ctx, int vkFormat, int requested) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            org.lwjgl.vulkan.VkImageFormatProperties properties = org.lwjgl.vulkan.VkImageFormatProperties.calloc(stack);
            if (vkGetPhysicalDeviceImageFormatProperties(ctx.physicalDevice(), vkFormat, VK_IMAGE_TYPE_2D, VK_IMAGE_TILING_OPTIMAL,
                    usage(vkFormat), 0, properties) != VK_SUCCESS) {
                return 1;
            }
            int wanted = Integer.highestOneBit(Math.max(1, requested) * 2 - 1);
            for (int samples = wanted; samples <= VK_SAMPLE_COUNT_64_BIT; samples <<= 1) {
                if ((properties.sampleCounts() & samples) != 0) {
                    return samples;
                }
            }
            return Math.max(1, Integer.highestOneBit(properties.sampleCounts()));
        }
    }

    private static int usage(int vkFormat) {
        return VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT
                | (isDepth(vkFormat) ? VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT : VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT);
    }

    static void release(ActiniumGLState.GLTexture texture) {
        FramebufferCache.forgetView(texture.vkImageView);
        FramebufferCache.forgetView(texture.attachmentView);
        if (!texture.borrowed) {
            DeferredDestroy.image(texture.vkImage, texture.allocation, texture.vkImageView);
        } else if (texture.parent != null) {
            DeferredDestroy.image(VK_NULL_HANDLE, VK_NULL_HANDLE, texture.vkImageView);
        }
        if (texture.attachmentView != VK_NULL_HANDLE) {
            DeferredDestroy.image(VK_NULL_HANDLE, VK_NULL_HANDLE, texture.attachmentView);
        }
        texture.vkImageView = VK_NULL_HANDLE;
        texture.attachmentView = VK_NULL_HANDLE;
        texture.vkImage = VK_NULL_HANDLE;
        texture.allocation = VK_NULL_HANDLE;
    }

    static ActiniumGLState.GLTexture levelAttachment(VulkanBackend ctx, ActiniumGLState.GLTexture texture, int level) {
        enableMipmaps(ctx, texture);
        if (texture.vkImage == VK_NULL_HANDLE || level >= texture.mipLevels) {
            return null;
        }
        ActiniumGLState.GLTexture known = texture.levelTextures.get(level);
        if (known != null) {
            return known;
        }
        ActiniumGLState state = ActiniumGLState.get();
        ActiniumGLState.GLTexture view = state.texture(state.genTexture());
        view.borrowed = true;
        view.parent = texture;
        view.baseLevel = level;
        texture.levelTextures.put(level, view);
        texture.definedLevels = Math.max(texture.definedLevels, level + 1);
        texture.storageGeneral = true;
        restoreLayout(ctx, texture, texture.usedEpoch);
        refreshLevel(ctx, view);
        return view;
    }

    private static void refreshLevel(VulkanBackend ctx, ActiniumGLState.GLTexture view) {
        ActiniumGLState.GLTexture texture = view.parent;
        release(view);
        if (view.baseLevel >= texture.mipLevels) {
            return;
        }
        view.vkImage = texture.vkImage;
        view.width = Math.max(1, texture.width >> view.baseLevel);
        view.height = Math.max(1, texture.height >> view.baseLevel);
        view.internalFormat = texture.internalFormat;
        view.storageGeneral = true;
        view.currentLayout = VK_IMAGE_LAYOUT_GENERAL;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageViewCreateInfo info = VkImageViewCreateInfo.calloc(stack)
                    .sType$Default()
                    .image(texture.vkImage)
                    .viewType(VK_IMAGE_VIEW_TYPE_2D)
                    .format(texture.internalFormat);
            info.subresourceRange().aspectMask(aspect(texture.internalFormat))
                    .baseMipLevel(view.baseLevel).levelCount(1).layerCount(1);
            LongBuffer pView = stack.mallocLong(1);
            net.actinium.core.VkContext.check(vkCreateImageView(ctx.device(), info, null, pView), "vkCreateImageView");
            view.vkImageView = pView.get(0);
        }
    }

    private static void createImage(VulkanBackend ctx, ActiniumGLState.GLTexture texture,
                                    int width, int height, int vkFormat, int samples) {
        if (texture.vkImage != VK_NULL_HANDLE) {
            release(texture);
        }
        int levels = texture.mipmapped && samples == 1 ? 32 - Integer.numberOfLeadingZeros(Math.max(1, Math.max(width, height))) : 1;
        boolean storage = samples == 1 && storageSupported(ctx, vkFormat);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType$Default()
                    .imageType(VK_IMAGE_TYPE_2D)
                    .format(vkFormat)
                    .mipLevels(levels)
                    .arrayLayers(1)
                    .samples(samples)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(usage(vkFormat) | (storage ? VK_IMAGE_USAGE_STORAGE_BIT : 0))
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            imageInfo.extent().set(width, height, 1);

            VmaAllocationCreateInfo allocInfo = VmaAllocationCreateInfo.calloc(stack)
                    .usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE);

            LongBuffer pImage = stack.mallocLong(1);
            PointerBuffer pAllocation = stack.mallocPointer(1);
            Vma.vmaCreateImage(ctx.allocator(), imageInfo, allocInfo, pImage, pAllocation, null);

            texture.vkImage = pImage.get(0);
            texture.allocation = pAllocation.get(0);
            texture.width = width;
            texture.height = height;
            texture.internalFormat = vkFormat;
            texture.mipLevels = levels;
            texture.currentLayout = VK_IMAGE_LAYOUT_UNDEFINED;
            texture.samples = samples;
            texture.storageCapable = storage;
            texture.storageGeneral = !texture.levelTextures.isEmpty();
            texture.definedLevels = 1;
            texture.usedEpoch = -1L;

            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType$Default()
                    .image(texture.vkImage)
                    .viewType(VK_IMAGE_VIEW_TYPE_2D)
                    .format(vkFormat);
            viewInfo.subresourceRange()
                    .aspectMask(sampledAspect(vkFormat))
                    .baseMipLevel(0).levelCount(levels)
                    .baseArrayLayer(0).layerCount(1);
            LongBuffer pView = stack.mallocLong(1);
            vkCreateImageView(ctx.device(), viewInfo, null, pView);
            texture.vkImageView = pView.get(0);
            if (levels > 1 || hasStencil(vkFormat)) {
                viewInfo.subresourceRange().aspectMask(aspect(vkFormat)).levelCount(1);
                vkCreateImageView(ctx.device(), viewInfo, null, pView);
                texture.attachmentView = pView.get(0);
            }
        }

        zeroFill(ctx, texture);
        makeSampleable(ctx, texture);
        for (ActiniumGLState.GLTexture view : texture.levelTextures.values()) {
            texture.definedLevels = Math.min(texture.mipLevels, Math.max(texture.definedLevels, view.baseLevel + 1));
            refreshLevel(ctx, view);
        }
    }

    private static void zeroFill(VulkanBackend ctx, ActiniumGLState.GLTexture texture) {
        VkCommandBuffer cmd = TransferQueue.begin(ctx);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            transition(stack, cmd, texture, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
            org.lwjgl.vulkan.VkImageSubresourceRange.Buffer range = org.lwjgl.vulkan.VkImageSubresourceRange.calloc(1, stack)
                    .aspectMask(aspect(texture.internalFormat)).baseMipLevel(0).levelCount(VK_REMAINING_MIP_LEVELS)
                    .baseArrayLayer(0).layerCount(1);
            if (isDepth(texture.internalFormat)) {
                vkCmdClearDepthStencilImage(cmd, texture.vkImage, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                        org.lwjgl.vulkan.VkClearDepthStencilValue.calloc(stack), range);
            } else {
                vkCmdClearColorImage(cmd, texture.vkImage, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                        org.lwjgl.vulkan.VkClearColorValue.calloc(stack), range);
            }
        }
        TransferQueue.submitAndRetire(ctx, cmd, VK_NULL_HANDLE, VK_NULL_HANDLE);
    }

    static void enableMipmaps(VulkanBackend ctx, ActiniumGLState.GLTexture texture) {
        if (texture.mipmapped || texture.vkImage == VK_NULL_HANDLE || texture.borrowed || texture.samples > 1) {
            return;
        }
        long oldImage = texture.vkImage;
        int oldLayout = texture.currentLayout;
        long usedEpoch = texture.usedEpoch;
        boolean general = texture.storageGeneral;
        texture.mipmapped = true;
        createImage(ctx, texture, texture.width, texture.height, texture.internalFormat, 1);
        copyBase(ctx, texture, oldImage, oldLayout, usedEpoch);
        if (general) {
            texture.storageGeneral = true;
        }
        restoreLayout(ctx, texture, usedEpoch);
    }

    private static void copyBase(VulkanBackend ctx, ActiniumGLState.GLTexture texture, long oldImage, int oldLayout, long usedEpoch) {
        VkCommandBuffer cmd = TransferQueue.begin(ctx, usedEpoch);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            imageBarrier(stack, cmd, oldImage, texture.internalFormat, oldLayout, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
            transition(stack, cmd, texture, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
            org.lwjgl.vulkan.VkImageCopy.Buffer region = org.lwjgl.vulkan.VkImageCopy.calloc(1, stack);
            region.srcSubresource().aspectMask(aspect(texture.internalFormat)).layerCount(1);
            region.dstSubresource().aspectMask(aspect(texture.internalFormat)).layerCount(1);
            region.extent().set(texture.width, texture.height, 1);
            vkCmdCopyImage(cmd, oldImage, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, texture.vkImage,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);
        }
        TransferQueue.submitAndRetire(ctx, cmd, VK_NULL_HANDLE, VK_NULL_HANDLE);
        texture.usedEpoch = usedEpoch;
    }

    private static void restoreLayout(VulkanBackend ctx, ActiniumGLState.GLTexture texture, long usedEpoch) {
        VkCommandBuffer cmd = TransferQueue.begin(ctx, usedEpoch);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            transition(stack, cmd, texture, texture.storageGeneral ? VK_IMAGE_LAYOUT_GENERAL : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        }
        TransferQueue.submitAndRetire(ctx, cmd, VK_NULL_HANDLE, VK_NULL_HANDLE);
    }

    static void uploadRegion(VulkanBackend ctx, ActiniumGLState.GLTexture texture, int level, int x, int y,
                             int width, int height, int format, int type, ByteBuffer pixels) {
        if (texture.vkImage == VK_NULL_HANDLE || pixels == null || width <= 0 || height <= 0) {
            return;
        }
        if (level < 0 || level >= texture.mipLevels || x < 0 || y < 0
                || x + width > Math.max(1, texture.width >> level) || y + height > Math.max(1, texture.height >> level)) {
            return;
        }
        ByteBuffer rgba = pixelsFor(texture.internalFormat, pixels, width, height, format, type);
        if (rgba == null) {
            return;
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            long size = rgba.remaining();
            VkBufferCreateInfo stagingInfo = VkBufferCreateInfo.calloc(stack)
                    .sType$Default()
                    .size(size)
                    .usage(VK_BUFFER_USAGE_TRANSFER_SRC_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            VmaAllocationCreateInfo stagingAlloc = VmaAllocationCreateInfo.calloc(stack)
                    .usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_HOST)
                    .flags(Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT
                            | Vma.VMA_ALLOCATION_CREATE_MAPPED_BIT);

            LongBuffer pStaging = stack.mallocLong(1);
            PointerBuffer pStagingAlloc = stack.mallocPointer(1);
            Vma.vmaCreateBuffer(ctx.allocator(), stagingInfo, stagingAlloc, pStaging, pStagingAlloc, null);

            PointerBuffer pMapped = stack.mallocPointer(1);
            Vma.vmaMapMemory(ctx.allocator(), pStagingAlloc.get(0), pMapped);
            org.lwjgl.system.MemoryUtil.memCopy(org.lwjgl.system.MemoryUtil.memAddress(rgba),
                    pMapped.get(0), size);
            Vma.vmaUnmapMemory(ctx.allocator(), pStagingAlloc.get(0));

            VkCommandBuffer cmd = TransferQueue.begin(ctx, texture.usedEpoch);
            transition(stack, cmd, texture, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);

            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack);
            region.get(0).bufferOffset(0).bufferRowLength(0).bufferImageHeight(0);
            region.get(0).imageSubresource()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .mipLevel(level)
                    .baseArrayLayer(0)
                    .layerCount(1);
            region.get(0).imageOffset().set(x, y, 0);
            region.get(0).imageExtent().set(width, height, 1);
            vkCmdCopyBufferToImage(cmd, pStaging.get(0), texture.vkImage,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);

            transition(stack, cmd, texture, texture.storageGeneral ? VK_IMAGE_LAYOUT_GENERAL : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            TransferQueue.submitAndRetire(ctx, cmd, pStaging.get(0), pStagingAlloc.get(0), rgba.remaining());
        }
    }

    private static final java.util.Map<Integer, Boolean> STORAGE_FORMATS = new java.util.HashMap<>();

    static boolean storageSupported(VulkanBackend ctx, int vkFormat) {
        if (isDepth(vkFormat)) {
            return false;
        }
        return STORAGE_FORMATS.computeIfAbsent(vkFormat, format -> {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                org.lwjgl.vulkan.VkFormatProperties properties = org.lwjgl.vulkan.VkFormatProperties.calloc(stack);
                vkGetPhysicalDeviceFormatProperties(ctx.physicalDevice(), format, properties);
                return (properties.optimalTilingFeatures() & VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT) != 0;
            }
        });
    }

    static void makeGeneral(VulkanBackend ctx, ActiniumGLState.GLTexture texture) {
        texture.storageGeneral = true;
        if (texture.vkImage == VK_NULL_HANDLE || texture.currentLayout == VK_IMAGE_LAYOUT_GENERAL) {
            return;
        }
        VkCommandBuffer cmd = TransferQueue.begin(ctx);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            transition(stack, cmd, texture, VK_IMAGE_LAYOUT_GENERAL);
        }
        TransferQueue.submitAndRetire(ctx, cmd, VK_NULL_HANDLE, VK_NULL_HANDLE);
    }

    static void makeSampleable(VulkanBackend ctx, ActiniumGLState.GLTexture texture) {
        if (texture.storageGeneral) {
            makeGeneral(ctx, texture);
            return;
        }
        if (texture.vkImage == VK_NULL_HANDLE
                || texture.currentLayout == VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL) {
            return;
        }
        VkCommandBuffer cmd = TransferQueue.begin(ctx);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            transition(stack, cmd, texture, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        }
        TransferQueue.submitAndRetire(ctx, cmd, VK_NULL_HANDLE, VK_NULL_HANDLE);
    }

    private static void transition(MemoryStack stack, VkCommandBuffer cmd,
                                   ActiniumGLState.GLTexture texture, int newLayout) {
        if (texture.currentLayout == newLayout) {
            return;
        }
        imageBarrier(stack, cmd, texture.vkImage, texture.internalFormat, texture.currentLayout, newLayout);
        texture.currentLayout = newLayout;
    }

    private static void imageBarrier(MemoryStack stack, VkCommandBuffer cmd, long image, int format, int from, int to) {
        VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                .sType$Default()
                .oldLayout(from)
                .newLayout(to)
                .srcAccessMask(VK_ACCESS_MEMORY_WRITE_BIT)
                .dstAccessMask(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(image);
        barrier.subresourceRange()
                .aspectMask(aspect(format))
                .baseMipLevel(0).levelCount(VK_REMAINING_MIP_LEVELS)
                .baseArrayLayer(0).layerCount(1);
        vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                0, null, null, barrier);
    }

    private static boolean eightBitColour(int vkFormat) {
        return vkFormat == VK_FORMAT_R8G8B8A8_UNORM || vkFormat == VK_FORMAT_R8G8B8A8_SRGB
                || vkFormat == VK_FORMAT_B8G8R8A8_UNORM || vkFormat == VK_FORMAT_B8G8R8A8_SRGB;
    }

    private static ByteBuffer pixelsFor(int vkFormat, ByteBuffer pixels, int width, int height, int format, int type) {
        if (eightBitColour(vkFormat)) {
            return GLPixelConverter.toRGBA8(pixels, width, height, format, type);
        }
        int texel = net.vulkanmod.gl.TypedImage.texelBytes(vkFormat);
        int pixel = GLPixelConverter.bytesPerPixel(format, type);
        int stride = GLPixelConverter.rowStride(width, format, type);
        int start = GLPixelConverter.startOffset(width, format, type);
        if (pixels.remaining() < start + (long) (height - 1) * stride + (long) width * pixel) {
            return null;
        }
        boolean direct = PixelCodec.sameLayout(vkFormat, format, type) || !PixelCodec.supports(vkFormat) && pixel == texel;
        if (direct && start == 0 && stride == width * texel) {
            return pixels.slice(pixels.position(), width * height * texel);
        }
        if (!direct && !PixelCodec.supports(vkFormat)) {
            return null;
        }
        ByteBuffer out = scratch(width * height * texel);
        long source = org.lwjgl.system.MemoryUtil.memAddress(pixels) + start;
        long target = org.lwjgl.system.MemoryUtil.memAddress(out);
        float[] colour = new float[4];
        for (int row = 0; row < height; row++) {
            long from = source + (long) row * stride;
            long to = target + (long) row * width * texel;
            if (direct) {
                org.lwjgl.system.MemoryUtil.memCopy(from, to, (long) width * texel);
                continue;
            }
            for (int column = 0; column < width; column++) {
                if (!PixelCodec.loadGL(format, type, from + (long) column * pixel, colour)) {
                    return null;
                }
                PixelCodec.store(vkFormat, to + (long) column * texel, colour);
            }
        }
        return out;
    }

    private static ByteBuffer scratch;

    private static ByteBuffer scratch(int bytes) {
        if (scratch == null || scratch.capacity() < bytes) {
            org.lwjgl.system.MemoryUtil.memFree(scratch);
            scratch = org.lwjgl.system.MemoryUtil.memAlloc(Math.max(bytes, 64 * 1024));
        }
        return scratch.clear().limit(bytes);
    }

    private static int format(int glInternalFormat) {
        return switch (glInternalFormat) {
            case 0x8058, 0x1908 -> VK_FORMAT_R8G8B8A8_UNORM;
            case 0x8C43 -> VK_FORMAT_R8G8B8A8_SRGB;
            case 0x8051, 0x1907 -> VK_FORMAT_R8G8B8A8_UNORM;
            case 0x8229 -> VK_FORMAT_R8_UNORM;
            case 0x822B -> VK_FORMAT_R8G8_UNORM;
            case 0x881A -> VK_FORMAT_R16G16B16A16_SFLOAT;
            case 0x81A5 -> VK_FORMAT_D16_UNORM;
            case 0x81A6, 0x81A7, 0x1902, 0x8CAC -> VK_FORMAT_D32_SFLOAT;
            case 0x84F9, 0x88F0, 0x8CAD -> VK_FORMAT_D32_SFLOAT_S8_UINT;
            default -> net.vulkanmod.gl.TypedImage.vulkanFormat(glInternalFormat);
        };
    }
}
