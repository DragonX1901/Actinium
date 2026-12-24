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
    private static final int GL_PACK_SKIP_IMAGES = 0x806B;
    private static final int GL_PACK_IMAGE_HEIGHT = 0x806C;

    private static int rowLength;
    private static int skipRows;
    private static int skipPixels;
    private static int alignment = 4;
    private static int imageHeight;
    private static int skipImages;

    private TextureReader() {
    }

    static void pixelStore(int name, int value) {
        switch (name) {
            case GL_PACK_ROW_LENGTH -> rowLength = value;
            case GL_PACK_SKIP_ROWS -> skipRows = value;
            case GL_PACK_SKIP_PIXELS -> skipPixels = value;
            case GL_PACK_IMAGE_HEIGHT -> imageHeight = value;
            case GL_PACK_SKIP_IMAGES -> skipImages = value;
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

    private static long imageStride(int width, int height, int format, int type) {
        return (long) (imageHeight != 0 ? imageHeight : height) * stride(width, format, type);
    }

    static long packedSize(int width, int height, int images, int format, int type) {
        return (skipImages + images - 1) * imageStride(width, height, format, type) + packedSize(width, height, format, type);
    }

    static boolean readTyped(VulkanBackend ctx, TypedTextures.Texture texture, int level, int first, int count, boolean images,
                             int format, int type, long out) {
        int vkFormat = texture.format();
        if (level < 0 || level >= texture.levels() || texture.samples() > 1 || !PixelCodec.supports(vkFormat)) {
            return false;
        }
        int width = texture.levelWidth(level);
        int height = texture.levelHeight(level);
        long layerBytes = (long) width * height * PixelCodec.bytes(vkFormat);
        ByteBuffer pixels = MemoryUtil.memAlloc(Math.toIntExact(layerBytes * count));
        ActiniumGLState.GLBuffer staging = new ActiniumGLState.GLBuffer(-5);
        BufferUploader.createReadback(ctx, staging, pixels.remaining());
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ActiniumTranslator.get().flushForReadback();
            texture.prepareTransfer(false);
            VkCommandBuffer cmd = TransferQueue.begin(ctx);
            boolean volume = texture.target == net.vulkanmod.gl.TypedImage.GL_TEXTURE_3D;
            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack);
            region.imageSubresource()
                    .aspectMask(TextureUploader.sampledAspect(vkFormat))
                    .mipLevel(level)
                    .baseArrayLayer(volume ? 0 : first)
                    .layerCount(volume ? 1 : count);
            region.imageOffset().set(0, 0, volume ? first : 0);
            region.imageExtent().set(width, height, volume ? count : 1);
            TransferQueue.fullBarrier(cmd);
            vkCmdCopyImageToBuffer(cmd, texture.image(), VK_IMAGE_LAYOUT_GENERAL, staging.vkBuffer, region);
            TransferQueue.fullBarrier(cmd);
            TransferQueue.submitAndRetire(ctx, cmd, VK_NULL_HANDLE, VK_NULL_HANDLE);
            BufferUploader.read(ctx, staging, 0L, pixels);

            long step = images ? imageStride(width, height, format, type) : stride(width, format, type);
            long start = out + (images ? skipImages * step : 0L);
            for (int layer = 0; layer < count; layer++) {
                ByteBuffer slice = pixels.slice((int) (layerBytes * layer), (int) layerBytes);
                if (!convert(vkFormat, slice, width, height, false, 0, 0, width, format, type, start + layer * step)) {
                    return false;
                }
            }
            return true;
        } finally {
            BufferUploader.destroy(ctx, staging);
            MemoryUtil.memFree(pixels);
        }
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
            return convert(vkFormat, pixels, columns, rows, false, left - x, bottom - y, width, format, type, out);
        } finally {
            MemoryUtil.memFree(pixels);
        }
    }

    static boolean readScreen(VulkanBackend ctx, int x, int y, int width, int height, int format, int type, long out) {
        int vkFormat = ctx.screenFormat();
        int[] screen = ctx.screenSize();
        if (!PixelCodec.supports(vkFormat)) {
            return false;
        }
        int left = Math.max(0, x);
        int bottom = Math.max(0, y);
        int right = Math.min(screen[0], x + width);
        int top = Math.min(screen[1], y + height);
        if (left >= right || bottom >= top) {
            return true;
        }
        int columns = right - left;
        int rows = top - bottom;
        ByteBuffer pixels = MemoryUtil.memAlloc(columns * rows * PixelCodec.bytes(vkFormat));
        ActiniumGLState.GLBuffer staging = new ActiniumGLState.GLBuffer(-5);
        BufferUploader.createReadback(ctx, staging, pixels.remaining());
        try {
            VkCommandBuffer cmd = ActiniumTranslator.get().interruptPass();
            if (cmd == null) {
                return false;
            }
            ctx.copyScreen(staging.vkBuffer, left, screen[1] - top, columns, rows);
            TransferQueue.fullBarrier(cmd);
            ActiniumTranslator.get().flushForReadback();
            BufferUploader.read(ctx, staging, 0L, pixels);
            return convert(vkFormat, pixels, columns, rows, true, left - x, bottom - y, width, format, type, out);
        } finally {
            BufferUploader.destroy(ctx, staging);
            MemoryUtil.memFree(pixels);
        }
    }

    private static boolean convert(int vkFormat, ByteBuffer pixels, int columns, int rows, boolean topDown, int offsetX, int offsetY,
                                   int width, int format, int type, long out) {
        int texel = PixelCodec.bytes(vkFormat);
        int stride = stride(width, format, type);
        int pixel = GLPixelConverter.bytesPerPixel(format, type);
        long start = MemoryUtil.memAddress(pixels);
        long target = out + (long) (skipRows + offsetY) * stride + (long) (skipPixels + offsetX) * pixel;
        boolean direct = PixelCodec.sameLayout(vkFormat, format, type);
        float[] colour = new float[4];
        long[] whole = new long[4];
        boolean integer = PixelCodec.integer(vkFormat);
        if (integer != PixelCodec.integerFormat(format)) {
            return false;
        }
        for (int row = 0; row < rows; row++) {
            long source = start + (long) (topDown ? rows - 1 - row : row) * columns * texel;
            if (direct) {
                MemoryUtil.memCopy(source, target + (long) row * stride, (long) columns * texel);
                continue;
            }
            for (int column = 0; column < columns; column++) {
                if (integer) {
                    PixelCodec.loadInteger(vkFormat, source + (long) column * texel, whole);
                    if (!PixelCodec.storeInteger(format, type, target + (long) row * stride + (long) column * pixel, whole)) {
                        return false;
                    }
                    continue;
                }
                PixelCodec.load(vkFormat, source + (long) column * texel, colour);
                if (!PixelCodec.storeGL(format, type, target + (long) row * stride + (long) column * pixel, colour)) {
                    return false;
                }
            }
        }
        return true;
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
            region.imageOffset().set(x, y, texture.slice);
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
