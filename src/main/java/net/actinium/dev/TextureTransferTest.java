package net.actinium.dev;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Platform;
import org.lwjgl.system.linux.MMAN;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Constructor;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.function.IntUnaryOperator;

final class TextureTransferTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/TextureTest");
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_RED = 0x1903;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_FLOAT = 0x1406;
    private static int passed;
    private static int failed;

    private TextureTransferTest() {
    }

    static void run() {
        passed = failed = 0;
        check("one channel image", () -> image(NativeImage.Format.LUMINANCE));
        check("two channel image", () -> image(NativeImage.Format.LUMINANCE_ALPHA));
        check("three channel image", () -> image(NativeImage.Format.RGB));
        check("four channel image", () -> image(NativeImage.Format.RGBA));
        if (Platform.get() == Platform.LINUX) {
            check("image at the end of a page", TextureTransferTest::guarded);
        }
        check("mip level readback", TextureTransferTest::levels);
        check("red pixels into rgba", TextureTransferTest::subImage);
        check("float texture", TextureTransferTest::floats);
        LOGGER.info("texture transfer test: {} passed, {} failed", passed, failed);
    }

    private interface Check {
        String run();
    }

    private static void check(String name, Check check) {
        String problem;
        try {
            problem = check.run();
        } catch (RuntimeException | LinkageError e) {
            problem = e.toString();
        }
        if (problem == null) {
            passed++;
        } else {
            failed++;
            LOGGER.error("texture transfer {} failed: {}", name, problem);
        }
        RenderSystem.bindTexture(0);
    }

    private static int value(int index) {
        return index * 37 + 11 & 0xFF;
    }

    private static void fill(long address, int bytes) {
        for (int i = 0; i < bytes; i++) {
            MemoryUtil.memPutByte(address + i, (byte) value(i));
        }
    }

    private static int expected(int components, int pixel) {
        int at = pixel * components;
        int g = components > 1 ? value(at + 1) : 0;
        int b = components > 2 ? value(at + 2) : 0;
        int a = components > 3 ? value(at + 3) : 0xFF;
        return value(at) | g << 8 | b << 16 | a << 24;
    }

    private static String compare(int level, int width, int height, IntUnaryOperator expected) {
        IntBuffer out = MemoryUtil.memAllocInt(width * height + 64);
        try {
            MemoryUtil.memSet(out, 0x5A);
            GlStateManager._getTexImage(GL_TEXTURE_2D, level, GL_RGBA, GL_UNSIGNED_BYTE, MemoryUtil.memAddress(out));
            for (int i = 0; i < width * height; i++) {
                if (out.get(i) != expected.applyAsInt(i)) {
                    return "pixel " + i + " is " + Integer.toHexString(out.get(i)) + ", expected " + Integer.toHexString(expected.applyAsInt(i));
                }
            }
            for (int i = width * height; i < out.capacity(); i++) {
                if (out.get(i) != 0x5A5A5A5A) {
                    return "wrote past the end of the destination";
                }
            }
            return null;
        } finally {
            MemoryUtil.memFree(out);
        }
    }

    private static String image(NativeImage.Format format) {
        int components = format.components();
        long pixels = MemoryUtil.nmemAlloc(64L * 64L * components);
        fill(pixels, 64 * 64 * components);
        return upload(wrap(format, pixels), components);
    }

    private static NativeImage wrap(NativeImage.Format format, long pixels) {
        try {
            Constructor<NativeImage> constructor = NativeImage.class.getDeclaredConstructor(
                    NativeImage.Format.class, int.class, int.class, boolean.class, long.class);
            constructor.setAccessible(true);
            return constructor.newInstance(format, 64, 64, false, pixels);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String upload(NativeImage image, int components) {
        DynamicTexture texture = new DynamicTexture(image);
        try {
            texture.bind();
            return compare(0, 64, 64, pixel -> expected(components, pixel));
        } finally {
            texture.releaseId();
        }
    }

    private static String guarded() {
        long pages = MMAN.mmap(0L, 8192L, MMAN.PROT_READ | MMAN.PROT_WRITE, MMAN.MAP_PRIVATE | MMAN.MAP_ANONYMOUS, -1, 0L);
        if (pages == -1L || MMAN.mmap(pages + 4096L, 4096L, MMAN.PROT_NONE,
                MMAN.MAP_PRIVATE | MMAN.MAP_ANONYMOUS | MMAN.MAP_FIXED, -1, 0L) == -1L) {
            return "could not reserve a guard page";
        }
        fill(pages, 4096);
        try {
            return upload(wrap(NativeImage.Format.LUMINANCE, pages), 1);
        } finally {
            MMAN.nmunmap(pages, 8192L);
        }
    }

    private static String levels() {
        int id = TextureUtil.generateTextureId();
        TextureUtil.prepareImage(NativeImage.InternalGlFormat.RGBA, id, 1, 32, 32);
        try (NativeImage base = new NativeImage(32, 32, false); NativeImage half = new NativeImage(16, 16, false);
             NativeImage read = new NativeImage(16, 16, false)) {
            base.fillRect(0, 0, 32, 32, 0xFF112233);
            half.fillRect(0, 0, 16, 16, 0xFF445566);
            base.upload(0, 0, 0, false);
            half.upload(1, 0, 0, false);
            RenderSystem.bindTexture(id);
            read.downloadTexture(1, false);
            if (read.getPixelRGBA(5, 5) != 0xFF445566) {
                return "native image read " + Integer.toHexString(read.getPixelRGBA(5, 5));
            }
            String problem = compare(1, 16, 16, pixel -> 0xFF445566);
            return problem != null ? problem : compare(0, 32, 32, pixel -> 0xFF112233);
        } finally {
            TextureUtil.releaseTextureId(id);
        }
    }

    private static String subImage() {
        int id = GlStateManager._genTexture();
        ByteBuffer source = MemoryUtil.memAlloc(16 * 8);
        try {
            fill(MemoryUtil.memAddress(source), 16 * 8);
            GlStateManager._bindTexture(id);
            GlStateManager._texImage2D(GL_TEXTURE_2D, 0, 0x8058, 8, 8, 0, GL_RGBA, GL_UNSIGNED_BYTE, null);
            GlStateManager._pixelStore(0x0CF2, 16);
            GlStateManager._pixelStore(0x0CF4, 8);
            GlStateManager._texSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 8, 8, GL_RED, GL_UNSIGNED_BYTE, MemoryUtil.memAddress(source));
            GlStateManager._pixelStore(0x0CF2, 0);
            GlStateManager._pixelStore(0x0CF4, 0);
            return compare(0, 8, 8, pixel -> value(pixel / 8 * 16 + 8 + pixel % 8) | 0xFF000000);
        } finally {
            MemoryUtil.memFree(source);
            GlStateManager._deleteTexture(id);
        }
    }

    private static String floats() {
        int id = GlStateManager._genTexture();
        IntBuffer source = MemoryUtil.memAllocInt(4 * 4 * 4);
        try {
            float[] colour = {1.0f, 0.0f, 0.2f, 1.0f};
            for (int i = 0; i < source.capacity(); i++) {
                source.put(i, Float.floatToRawIntBits(colour[i & 3]));
            }
            GlStateManager._bindTexture(id);
            GlStateManager._texImage2D(GL_TEXTURE_2D, 0, 0x881A, 4, 4, 0, GL_RGBA, GL_FLOAT, source);
            return compare(0, 4, 4, pixel -> 0xFF3300FF);
        } finally {
            MemoryUtil.memFree(source);
            GlStateManager._deleteTexture(id);
        }
    }
}
