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

import static org.lwjgl.system.MemoryUtil.memAddress;
import static org.lwjgl.system.MemoryUtil.memCopy;
import static org.lwjgl.vulkan.VK10.*;

final class TextureUploader {
    private TextureUploader() {
    }

    static boolean isDepth(int vkFormat) {
        return aspect(vkFormat) != VK_IMAGE_ASPECT_COLOR_BIT;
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
            return;
        }

        if (texture.vkImage == VK_NULL_HANDLE || texture.width != width || texture.height != height
                || texture.internalFormat != vkFormat) {
            createImage(ctx, texture, width, height, vkFormat);
        }
        if (pixels == null || isDepth(vkFormat)) {
            return;
        }
        ByteBuffer rgba = pixelsFor(vkFormat, pixels, width, height, format, type);
        if (rgba == null) {
            return;
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkBufferCreateInfo stagingInfo = VkBufferCreateInfo.calloc(stack)
                    .sType$Default()
                    .size(rgba.remaining())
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
            memCopy(memAddress(rgba), pMapped.get(0), rgba.remaining());
            Vma.vmaUnmapMemory(ctx.allocator(), pStagingAlloc.get(0));

            VkCommandBuffer cmd = TransferQueue.begin(ctx);

            transition(stack, cmd, texture, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);

            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack)
                    .bufferOffset(0)
                    .bufferRowLength(0)
                    .bufferImageHeight(0);
            region.imageSubresource()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .mipLevel(level)
                    .baseArrayLayer(0)
                    .layerCount(1);
            region.imageOffset().set(0, 0, 0);
            region.imageExtent().set(width, height, 1);

            vkCmdCopyBufferToImage(cmd, pStaging.get(0), texture.vkImage,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);

            transition(stack, cmd, texture, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            TransferQueue.submitAndRetire(ctx, cmd, pStaging.get(0), pStagingAlloc.get(0), rgba.remaining());
        }
    }

    private static void createImage(VulkanBackend ctx, ActiniumGLState.GLTexture texture,
                                    int width, int height, int vkFormat) {
        if (texture.vkImage != VK_NULL_HANDLE) {
            FramebufferCache.forgetView(texture.vkImageView);
            FramebufferCache.forgetView(texture.attachmentView);
            DeferredDestroy.image(texture.vkImage, texture.allocation, texture.vkImageView);
            if (texture.attachmentView != VK_NULL_HANDLE) {
                DeferredDestroy.image(VK_NULL_HANDLE, VK_NULL_HANDLE, texture.attachmentView);
            }
            texture.vkImageView = VK_NULL_HANDLE;
            texture.attachmentView = VK_NULL_HANDLE;
            texture.vkImage = VK_NULL_HANDLE;
            texture.allocation = VK_NULL_HANDLE;
        }
        int levels = texture.mipmapped ? 32 - Integer.numberOfLeadingZeros(Math.max(1, Math.max(width, height))) : 1;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType$Default()
                    .imageType(VK_IMAGE_TYPE_2D)
                    .format(vkFormat)
                    .mipLevels(levels)
                    .arrayLayers(1)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT
                            | (isDepth(vkFormat) ? VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT : VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT)
                            | (storageSupported(ctx, vkFormat) ? VK_IMAGE_USAGE_STORAGE_BIT : 0))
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
            texture.storageCapable = storageSupported(ctx, vkFormat);
            texture.storageGeneral = false;

            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType$Default()
                    .image(texture.vkImage)
                    .viewType(VK_IMAGE_VIEW_TYPE_2D)
                    .format(vkFormat);
            viewInfo.subresourceRange()
                    .aspectMask(aspect(vkFormat))
                    .baseMipLevel(0).levelCount(levels)
                    .baseArrayLayer(0).layerCount(1);
            LongBuffer pView = stack.mallocLong(1);
            vkCreateImageView(ctx.device(), viewInfo, null, pView);
            texture.vkImageView = pView.get(0);
            if (levels > 1) {
                viewInfo.subresourceRange().levelCount(1);
                vkCreateImageView(ctx.device(), viewInfo, null, pView);
                texture.attachmentView = pView.get(0);
            }
        }

        zeroFill(ctx, texture);
        makeSampleable(ctx, texture);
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
        if (texture.mipmapped || texture.vkImage == VK_NULL_HANDLE || texture.borrowed) {
            return;
        }
        texture.mipmapped = true;
        boolean general = texture.storageGeneral;
        createImage(ctx, texture, texture.width, texture.height, texture.internalFormat);
        if (general) {
            makeGeneral(ctx, texture);
        }
    }

    static void uploadRegion(VulkanBackend ctx, ActiniumGLState.GLTexture texture, int x, int y,
                             int width, int height, int format, int type, ByteBuffer pixels) {
        if (texture.vkImage == VK_NULL_HANDLE || pixels == null || width <= 0 || height <= 0) {
            return;
        }
        if (x < 0 || y < 0 || x + width > texture.width || y + height > texture.height) {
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

            VkCommandBuffer cmd = TransferQueue.begin(ctx);
            transition(stack, cmd, texture, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);

            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack);
            region.get(0).bufferOffset(0).bufferRowLength(0).bufferImageHeight(0);
            region.get(0).imageSubresource()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .mipLevel(0)
                    .baseArrayLayer(0)
                    .layerCount(1);
            region.get(0).imageOffset().set(x, y, 0);
            region.get(0).imageExtent().set(width, height, 1);
            vkCmdCopyBufferToImage(cmd, pStaging.get(0), texture.vkImage,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);

            transition(stack, cmd, texture, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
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
        VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                .sType$Default()
                .oldLayout(texture.currentLayout)
                .newLayout(newLayout)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(texture.vkImage);
        barrier.subresourceRange()
                .aspectMask(aspect(texture.internalFormat))
                .baseMipLevel(0).levelCount(VK_REMAINING_MIP_LEVELS)
                .baseArrayLayer(0).layerCount(1);

        int srcStage;
        int dstStage;
        if (texture.currentLayout == VK_IMAGE_LAYOUT_UNDEFINED
                && newLayout == VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL) {
            barrier.srcAccessMask(0).dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            srcStage = VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT;
            dstStage = VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;
        } else if (newLayout == VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL) {
            barrier.srcAccessMask(0).dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
            srcStage = VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT;
            dstStage = VK_PIPELINE_STAGE_TRANSFER_BIT;
        } else {
            barrier.srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            srcStage = VK_PIPELINE_STAGE_TRANSFER_BIT;
            dstStage = VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;
        }

        vkCmdPipelineBarrier(cmd, srcStage, dstStage, 0, null, null, barrier);
        texture.currentLayout = newLayout;
    }

    private static boolean eightBitColour(int vkFormat) {
        return vkFormat == VK_FORMAT_R8G8B8A8_UNORM || vkFormat == VK_FORMAT_R8G8B8A8_SRGB
                || vkFormat == VK_FORMAT_B8G8R8A8_UNORM || vkFormat == VK_FORMAT_B8G8R8A8_SRGB;
    }

    private static ByteBuffer pixelsFor(int vkFormat, ByteBuffer pixels, int width, int height, int format, int type) {
        if (eightBitColour(vkFormat)) {
            return GLPixelConverter.toRGBA8(pixels, width, height, format, type);
        }
        long expected = (long) width * height * net.vulkanmod.gl.TypedImage.texelBytes(vkFormat);
        if (pixels.remaining() < expected) {
            return null;
        }
        return pixels.slice(pixels.position(), (int) expected);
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
