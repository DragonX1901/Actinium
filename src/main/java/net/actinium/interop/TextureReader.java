package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;

import static org.lwjgl.vulkan.VK10.*;

final class TextureReader {
    private static final int GL_PACK_ROW_LENGTH = 0x0D02;
    private static final int GL_PACK_SKIP_ROWS = 0x0D03;
    private static final int GL_PACK_SKIP_PIXELS = 0x0D04;
    private static final int GL_PACK_ALIGNMENT = 0x0D05;

    private static int rowLength;
    private static int skipRows;
    private static int skipPixels;
    private static int alignment = 4;

    private TextureReader() {
    }

    static void pixelStore(int name, int value) {
        switch (name) {
            case GL_PACK_ROW_LENGTH -> rowLength = value;
            case GL_PACK_SKIP_ROWS -> skipRows = value;
            case GL_PACK_SKIP_PIXELS -> skipPixels = value;
            case GL_PACK_ALIGNMENT -> alignment = value <= 0 ? 4 : value;
            default -> {
            }
        }
    }

    private static int stride(int width, int format, int type) {
        int bytes = (rowLength != 0 ? rowLength : width) * GLPixelConverter.bytesPerPixel(format, type);
        return (bytes + alignment - 1) / alignment * alignment;
    }

    static long packedSize(int width, int height, int format, int type) {
        int pixel = GLPixelConverter.bytesPerPixel(format, type);
        return (long) (skipRows + height - 1) * stride(width, format, type) + (long) (skipPixels + width) * pixel;
    }

    static boolean read(VulkanBackend ctx, ActiniumGLState.GLTexture texture, int level, int x, int y,
                        int width, int height, int format, int type, long out) {
        int vkFormat = texture.internalFormat;
        if (texture.vkImage == VK_NULL_HANDLE || texture.samples > 1 || !PixelCodec.supports(vkFormat)
                || !texture.borrowed && level >= texture.mipLevels) {
            return false;
        }
        int left = Math.max(0, x);
        int bottom = Math.max(0, y);
        int right = Math.min(Math.max(1, texture.width >> level), x + width);
        int top = Math.min(Math.max(1, texture.height >> level), y + height);
        if (left >= right || bottom >= top) {
            return true;
        }
        int columns = right - left;
        int rows = top - bottom;
        int texel = PixelCodec.bytes(vkFormat);
        ByteBuffer pixels = MemoryUtil.memAlloc(columns * rows * texel);
        try {
            copy(ctx, texture, level, left, bottom, columns, rows, pixels);
            int stride = stride(width, format, type);
            int pixel = GLPixelConverter.bytesPerPixel(format, type);
            long source = MemoryUtil.memAddress(pixels);
            long target = out + (long) (skipRows + bottom - y) * stride + (long) (skipPixels + left - x) * pixel;
            boolean direct = PixelCodec.sameLayout(vkFormat, format, type);
            float[] colour = new float[4];
            for (int row = 0; row < rows; row++) {
                if (direct) {
                    MemoryUtil.memCopy(source + (long) row * columns * texel, target + (long) row * stride, (long) columns * texel);
                    continue;
                }
                for (int column = 0; column < columns; column++) {
                    PixelCodec.load(vkFormat, source + ((long) row * columns + column) * texel, colour);
                    if (!PixelCodec.storeGL(format, type, target + (long) row * stride + (long) column * pixel, colour)) {
                        return false;
                    }
                }
            }
            return true;
        } finally {
            MemoryUtil.memFree(pixels);
        }
    }

    private static void copy(VulkanBackend ctx, ActiniumGLState.GLTexture texture, int level, int x, int y,
                             int width, int height, ByteBuffer out) {
        ActiniumTranslator.get().flushForReadback();
        ActiniumGLState.GLBuffer staging = new ActiniumGLState.GLBuffer(-5);
        BufferUploader.createReadback(ctx, staging, out.remaining());
        VkCommandBuffer cmd = TransferQueue.begin(ctx);
        FramebufferCache.transition(cmd, texture, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack);
            region.imageSubresource()
                    .aspectMask(TextureUploader.sampledAspect(texture.internalFormat))
                    .mipLevel(texture.baseLevel + level)
                    .baseArrayLayer(texture.baseLayer)
                    .layerCount(1);
            region.imageOffset().set(x, y, 0);
            region.imageExtent().set(width, height, 1);
            vkCmdCopyImageToBuffer(cmd, texture.vkImage, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, staging.vkBuffer, region);
        }
        FramebufferCache.transition(cmd, texture, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        TransferQueue.fullBarrier(cmd);
        TransferQueue.submitAndRetire(ctx, cmd, VK_NULL_HANDLE, VK_NULL_HANDLE);
        BufferUploader.read(ctx, staging, 0L, out);
        BufferUploader.destroy(ctx, staging);
    }
}
