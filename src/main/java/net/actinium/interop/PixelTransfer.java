package net.actinium.interop;

import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.lwjgl.vulkan.VK10.*;

public final class PixelTransfer {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/Pixels");
    private static final Set<Integer> REPORTED = ConcurrentHashMap.newKeySet();

    private PixelTransfer() {
    }

    public static boolean sameLayout(int vkFormat, int format, int type) {
        return PixelCodec.sameLayout(vkFormat, format, type);
    }

    public static int copyAspect(int vkFormat) {
        return TextureUploader.sampledAspect(vkFormat);
    }

    public static int copyTexelBytes(int vkFormat, int colourBytes) {
        return switch (vkFormat) {
            case VK_FORMAT_D16_UNORM, VK_FORMAT_D16_UNORM_S8_UINT -> 2;
            case VK_FORMAT_X8_D24_UNORM_PACK32, VK_FORMAT_D24_UNORM_S8_UINT, VK_FORMAT_D32_SFLOAT, VK_FORMAT_D32_SFLOAT_S8_UINT -> 4;
            default -> colourBytes;
        };
    }

    public static ByteBuffer toImage(int vkFormat, long pixels, int stride, int width, int height, int format, int type) {
        if (PixelCodec.channels(vkFormat) == 0) {
            report(vkFormat);
            return null;
        }
        int texel = PixelCodec.bytes(vkFormat);
        int pixel = GLPixelConverter.bytesPerPixel(format, type);
        ByteBuffer converted = MemoryUtil.memAlloc(width * height * texel);
        long target = MemoryUtil.memAddress(converted);
        float[] colour = new float[4];
        for (int row = 0; row < height; row++) {
            long source = pixels + (long) row * stride;
            for (int column = 0; column < width; column++) {
                if (!PixelCodec.loadGL(format, type, source + (long) column * pixel, colour)) {
                    MemoryUtil.memFree(converted);
                    report(vkFormat);
                    return null;
                }
                PixelCodec.store(vkFormat, target, colour);
                target += texel;
            }
        }
        return converted;
    }

    public static void fromImage(int vkFormat, ByteBuffer pixels, int width, int height, int format, int type, long out) {
        if (!PixelCodec.supports(vkFormat) || !TextureReader.convert(vkFormat, pixels, width, height, false, 0, 0, width, format, type, out)) {
            report(vkFormat);
        }
    }

    public static void fromImage(int vkFormat, ByteBuffer pixels, int sourceWidth, int width, int height, int format, int stride, long out) {
        if (PixelCodec.channels(vkFormat) == 0) {
            report(vkFormat);
            return;
        }
        int texel = PixelCodec.bytes(vkFormat);
        int pixel = GLPixelConverter.components(format);
        long start = MemoryUtil.memAddress(pixels);
        float[] colour = new float[4];
        for (int row = 0; row < height; row++) {
            for (int column = 0; column < width; column++) {
                PixelCodec.load(vkFormat, start + ((long) row * sourceWidth + column) * texel, colour);
                PixelCodec.storeGL(format, GLPixelConverter.GL_UNSIGNED_BYTE, out + (long) row * stride + (long) column * pixel, colour);
            }
        }
    }

    public static long packedSize(int width, int height, int format, int type) {
        return TextureReader.packedSize(width, height, format, type);
    }

    public static void pixelStore(int name, int value) {
        GLPixelConverter.pixelStore(name, value);
        TextureReader.pixelStore(name, value);
    }

    private static void report(int vkFormat) {
        if (REPORTED.add(vkFormat)) {
            LOGGER.warn("Skipped a pixel transfer: no conversion for image format {}", vkFormat);
        }
    }
}
