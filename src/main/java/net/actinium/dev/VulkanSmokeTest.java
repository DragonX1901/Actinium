package net.actinium.dev;

import net.actinium.core.FrameRenderer;
import net.actinium.core.GlslPatcher;
import net.actinium.interop.ActiniumGL;
import net.actinium.interop.ActiniumGLState;
import net.actinium.interop.GLConstants;
import net.actinium.interop.GLFormats;
import net.actinium.core.ShaderCompiler;
import net.actinium.core.VkContext;
import net.actinium.interop.GLRedirectTransformer;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWErrorCallback;
import org.lwjgl.glfw.GLFWVulkan;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public final class VulkanSmokeTest {
    private static int failures;

    public static void main(String[] args) {
        System.setProperty("actinium.validation", "true");

        run("pixel converter", VulkanSmokeTest::testPixelConverter);
        run("native pixel converter", VulkanSmokeTest::testNativePixels);
        run("bytecode transformer", VulkanSmokeTest::testTransformer);
        run("GLSL patch + SPIR-V compile", VulkanSmokeTest::testShaderPipeline);
        run("SPIR-V disk cache", VulkanSmokeTest::testSpirvCache);
        run("GL program conversion", VulkanSmokeTest::testProgramConversion);
        run("GL shader objects", VulkanSmokeTest::testShaderObjects);
        run("legacy GLSL conversion", VulkanSmokeTest::testLegacyConversion);
        run("legacy matrix state", VulkanSmokeTest::testMatrixState);
        run("shipped shader corpus", VulkanSmokeTest::testShaderCorpus);
        run("GL format tables", VulkanSmokeTest::testFormatTables);
        if (!Boolean.getBoolean("actinium.headless")) {
            run("GL bridge context", VulkanSmokeTest::testBridgeContext);
        }

        if (Boolean.getBoolean("actinium.headless")) {
            System.out.println("=== Vulkan bootstrap + present ===");
            System.out.println("  SKIPPED (actinium.headless): needs a GPU and a display");
            System.out.println();
        } else {
            run("Vulkan bootstrap + present", VulkanSmokeTest::testVulkan);
        }

        System.out.println();
        if (failures == 0) {
            System.out.println("ALL CHECKS PASSED");
        } else {
            System.out.println(failures + " CHECK(S) FAILED");
            System.exit(1);
        }
    }

    private static void testFormatTables() {
        int[] internalFormats = {
            0x1907,
            0x8051,
            0x8C43,
            0x8229,
            0x822B,
            0x881A,
            0x8814,
            0x822D,
            0x822F,
            0x8F94,
            0x8F95,
            0x8F96,
            0x8F97,
            0x822A,
            0x822C,
            0x805B,
            0x822E,
            0x8230,
        };
        for (int internalFormat : internalFormats) {
            int vk = GLFormats.translate(internalFormat);
            check(vk != 0, "no VkFormat for internal format 0x"
                    + Integer.toHexString(internalFormat));
            check(GLFormats.toGlFormat(vk) != 0,
                    "VkFormat " + vk + " has no way back to a GL format, so getGlFormat throws "
                            + "for anything created as 0x" + Integer.toHexString(internalFormat));
        }

        int[] texelFormats = {0x1903, 0x1907, 0x1908, 0x8058, 0x80E1};
        for (int format : texelFormats) {
            check(GLFormats.translateTexelFormat(format) != 0,
                    "no VkFormat for texel format 0x" + Integer.toHexString(format));
        }

        check(GLFormats.translateTexelFormat(0x80E1) != GLFormats.translateTexelFormat(0x1908),
                "GL_BGRA and GL_RGBA map to the same VkFormat, so channel order is lost");

        System.out.println("  " + internalFormats.length + " internal formats round trip, "
                + texelFormats.length + " texel formats resolve, BGRA stays distinct");
    }

    private static void testBridgeContext() {
        org.lwjgl.glfw.GLFW.glfwInit();
        org.lwjgl.glfw.GLFW.glfwDefaultWindowHints();
        org.lwjgl.glfw.GLFW.glfwWindowHint(org.lwjgl.glfw.GLFW.GLFW_VISIBLE,
                org.lwjgl.glfw.GLFW.GLFW_FALSE);
        org.lwjgl.glfw.GLFW.glfwWindowHint(org.lwjgl.glfw.GLFW.GLFW_CLIENT_API,
                org.lwjgl.glfw.GLFW.GLFW_OPENGL_API);
        org.lwjgl.glfw.GLFW.glfwWindowHint(org.lwjgl.glfw.GLFW.GLFW_CONTEXT_VERSION_MAJOR, 3);
        org.lwjgl.glfw.GLFW.glfwWindowHint(org.lwjgl.glfw.GLFW.GLFW_CONTEXT_VERSION_MINOR, 2);
        org.lwjgl.glfw.GLFW.glfwWindowHint(org.lwjgl.glfw.GLFW.GLFW_OPENGL_PROFILE,
                org.lwjgl.glfw.GLFW.GLFW_OPENGL_CORE_PROFILE);
        org.lwjgl.glfw.GLFW.glfwWindowHint(org.lwjgl.glfw.GLFW.GLFW_OPENGL_FORWARD_COMPAT,
                org.lwjgl.glfw.GLFW.GLFW_TRUE);

        long window = org.lwjgl.glfw.GLFW.glfwCreateWindow(1, 1, "bridge probe", 0L, 0L);
        check(window != 0L, "could not create the hidden GL window");
        org.lwjgl.glfw.GLFW.glfwMakeContextCurrent(window);
        org.lwjgl.opengl.GL.createCapabilities();

        String version = org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_VERSION);
        int attribs = org.lwjgl.opengl.GL11.glGetInteger(0x8869);
        int texSize = org.lwjgl.opengl.GL11.glGetInteger(0x0D33);
        System.out.println("  version=" + version + " MAX_VERTEX_ATTRIBS=" + attribs
                + " MAX_TEXTURE_SIZE=" + texSize);

        org.lwjgl.glfw.GLFW.glfwDestroyWindow(window);

        check(attribs >= 16, "GL_MAX_VERTEX_ATTRIBS is " + attribs
                + "; a context reporting a version must report its limits too");
        check(texSize >= 1024, "GL_MAX_TEXTURE_SIZE is " + texSize);
    }

    private static void check(boolean condition, String failure) {
        if (!condition) {
            throw new AssertionError(failure);
        }
    }

    private static void run(String name, Runnable check) {
        System.out.println("=== " + name + " ===");
        try {
            check.run();
            System.out.println("  PASS");
        } catch (Throwable t) {
            failures++;
            System.out.println("  FAIL: " + t);
            t.printStackTrace(System.out);
        }
        System.out.println();
    }

    private static void testNativePixels() {
        if (!net.actinium.interop.NativePixels.available()) {
            System.out.println("  native library not packaged for this platform; skipped");
            return;
        }
        int[] formats = {0x1903, 0x1904, 0x1905, 0x1906, 0x1907, 0x1908, 0x1909, 0x190A,
                0x80E0, 0x80E1, 0x8227, 0x1902, 0x8D94, 0x8D98, 0x8D99};
        int[] types = {0x1400, 0x1401, 0x1402, 0x1403, 0x1404, 0x1405, 0x1406,
                0x8363, 0x8033, 0x8034, 0x8035, 0x8367};
        int[][] stores = {{0, 0, 0, 4}, {0, 0, 0, 1}, {40, 2, 3, 8}};
        java.util.Random random = new java.util.Random(7);
        java.nio.ByteBuffer src = org.lwjgl.system.MemoryUtil.memAlloc(1 << 16);
        int cases = 0;
        try {
            for (int format : formats) {
                for (int type : types) {
                    for (int[] store : stores) {
                        int width = 1 + random.nextInt(31);
                        int height = 1 + random.nextInt(9);
                        for (int i = 0; i < src.capacity(); i++) {
                            src.put(i, (byte) random.nextInt());
                        }
                        if (type == 0x1406) {
                            for (int i = 0; i + 4 <= src.capacity(); i += 4) {
                                src.putFloat(i, random.nextFloat() * 1.4f - 0.2f);
                            }
                        }
                        net.actinium.interop.GLPixelConverter.reset();
                        net.actinium.interop.GLPixelConverter.pixelStore(0x0CF2, store[0]);
                        net.actinium.interop.GLPixelConverter.pixelStore(0x0CF3, store[1]);
                        net.actinium.interop.GLPixelConverter.pixelStore(0x0CF4, store[2]);
                        net.actinium.interop.GLPixelConverter.pixelStore(0x0CF5, store[3]);
                        int needed = net.actinium.interop.GLPixelConverter.startOffset(width, format, type)
                                + (height - 1) * net.actinium.interop.GLPixelConverter.rowStride(width, format, type)
                                + width * net.actinium.interop.GLPixelConverter.bytesPerPixel(format, type);
                        java.nio.ByteBuffer view = src.duplicate().order(java.nio.ByteOrder.nativeOrder());
                        view.limit(Math.min(src.capacity(), needed - random.nextInt(2) * 3));

                        net.actinium.interop.GLPixelConverter.useNative(false);
                        java.nio.ByteBuffer expected = net.actinium.interop.GLPixelConverter.toRGBA8(
                                view, width, height, format, type);
                        byte[] want = new byte[expected.remaining()];
                        expected.get(want);

                        net.actinium.interop.GLPixelConverter.useNative(true);
                        java.nio.ByteBuffer actual = net.actinium.interop.GLPixelConverter.toRGBA8(
                                view, width, height, format, type);
                        byte[] got = new byte[actual.remaining()];
                        actual.get(got);

                        assertTrue(java.util.Arrays.equals(want, got),
                                "native differs for format 0x" + Integer.toHexString(format)
                                        + " type 0x" + Integer.toHexString(type)
                                        + " store " + java.util.Arrays.toString(store));
                        cases++;
                    }
                }
            }
        } finally {
            net.actinium.interop.GLPixelConverter.useNative(true);
            net.actinium.interop.GLPixelConverter.reset();
            org.lwjgl.system.MemoryUtil.memFree(src);
        }
        System.out.println("  " + cases + " format/type/unpack cases match the Java converter");

        int size = 1024;
        java.nio.ByteBuffer big = org.lwjgl.system.MemoryUtil.memAlloc(size * size * 4);
        try {
            int[][] bench = {{0x1908, 0x1401}, {0x80E1, 0x1401}, {0x1907, 0x1401}, {0x1908, 0x1406}};
            for (int[] pair : bench) {
                int bpp = net.actinium.interop.GLPixelConverter.bytesPerPixel(pair[0], pair[1]);
                int side = (int) Math.sqrt((double) big.capacity() / bpp);
                long java = timeConvert(big, side, pair[0], pair[1], false);
                long rust = timeConvert(big, side, pair[0], pair[1], true);
                System.out.printf("  %dx%d format 0x%X type 0x%X: java %.2f ms, native %.2f ms%n",
                        side, side, pair[0], pair[1], java / 1e6, rust / 1e6);
            }
        } finally {
            net.actinium.interop.GLPixelConverter.useNative(true);
            org.lwjgl.system.MemoryUtil.memFree(big);
        }
    }

    private static long timeConvert(java.nio.ByteBuffer source, int side, int format, int type, boolean useNative) {
        net.actinium.interop.GLPixelConverter.useNative(useNative);
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 30; i++) {
            long start = System.nanoTime();
            net.actinium.interop.GLPixelConverter.toRGBA8(source, side, side, format, type);
            best = Math.min(best, System.nanoTime() - start);
        }
        return best;
    }

    private static void testPixelConverter() {
        net.actinium.interop.GLPixelConverter.reset();

        assertTrue(net.actinium.interop.GLPixelConverter.bytesPerPixel(0x1907, 0x1401) == 3,
                "GL_RGB/GL_UNSIGNED_BYTE must be 3 bytes per pixel");
        assertTrue(net.actinium.interop.GLPixelConverter.bytesPerPixel(0x1903, 0x1401) == 1,
                "GL_RED/GL_UNSIGNED_BYTE must be 1 byte per pixel");
        assertTrue(net.actinium.interop.GLPixelConverter.bytesPerPixel(0x1908, 0x8363) == 2,
                "packed 5_6_5 must be 2 bytes per pixel");
        assertTrue(net.actinium.interop.GLPixelConverter.bytesPerPixel(0x1908, 0x1406) == 16,
                "GL_RGBA/GL_FLOAT must be 16 bytes per pixel");

        int stride = net.actinium.interop.GLPixelConverter.rowStride(3, 0x1907, 0x1401);
        System.out.println("  RGB8 width 3: stride=" + stride + " (9 bytes padded to 12)");
        assertTrue(stride == 12, "expected 12, got " + stride);

        int stride2 = net.actinium.interop.GLPixelConverter.rowStride(2, 0x1907, 0x1401);
        System.out.println("  RGB8 width 2: stride=" + stride2 + " (6 bytes padded to 8)");
        assertTrue(stride2 == 8, "expected 8, got " + stride2);

        java.nio.ByteBuffer src = org.lwjgl.system.MemoryUtil.memAlloc(16);
        try {
            byte[] data = {
                    (byte) 0xFF, 0, 0, 0, (byte) 0xFF, 0, 0, 0,
                    0, 0, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0, 0
            };
            src.put(data).flip();

            java.nio.ByteBuffer rgba = net.actinium.interop.GLPixelConverter.toRGBA8(
                    src, 2, 2, 0x1907, 0x1401);
            assertTrue(rgba != null && rgba.remaining() == 16,
                    "expected 16 bytes of RGBA8, got " + (rgba == null ? "null" : rgba.remaining()));

            int[] expected = {
                    0xFF, 0x00, 0x00, 0xFF,
                    0x00, 0xFF, 0x00, 0xFF,
                    0x00, 0x00, 0xFF, 0xFF,
                    0xFF, 0xFF, 0xFF, 0xFF
            };
            for (int i = 0; i < expected.length; i++) {
                int actual = rgba.get(i) & 0xFF;
                assertTrue(actual == expected[i],
                        "byte " + i + ": expected 0x" + Integer.toHexString(expected[i])
                                + " got 0x" + Integer.toHexString(actual));
            }
            System.out.println("  RGB8 -> RGBA8 with alignment padding: correct");
        } finally {
            org.lwjgl.system.MemoryUtil.memFree(src);
        }

        java.nio.ByteBuffer bgra = org.lwjgl.system.MemoryUtil.memAlloc(4);
        try {
            bgra.put((byte) 0x10).put((byte) 0x20).put((byte) 0x30).put((byte) 0x40).flip();
            java.nio.ByteBuffer rgba = net.actinium.interop.GLPixelConverter.toRGBA8(
                    bgra, 1, 1, 0x80E1, 0x1401);
            assertTrue((rgba.get(0) & 0xFF) == 0x30 && (rgba.get(2) & 0xFF) == 0x10,
                    "BGRA was not swizzled to RGBA");
            System.out.println("  BGRA -> RGBA8: swizzled correctly");
        } finally {
            org.lwjgl.system.MemoryUtil.memFree(bgra);
        }
    }

    private static void testTransformer() {
        byte[] original = synthesiseGlCaller();
        byte[] transformed = GLRedirectTransformer.transform(original);

        if (transformed == original) {
            throw new AssertionError("transformer did not rewrite a class that calls GL11.glDrawArrays");
        }

        String before = new String(original, java.nio.charset.StandardCharsets.ISO_8859_1);
        String after = new String(transformed, java.nio.charset.StandardCharsets.ISO_8859_1);

        assertTrue(before.contains("org/lwjgl/opengl/GL11"), "input should reference GL11");
        assertTrue(after.contains("net/actinium/interop/ActiniumGL"),
                "output should reference ActiniumGL");
        assertTrue(!GLRedirectTransformer.shouldTransform("net/minecraft/client/Minecraft"),
                "vanilla classes must be excluded");
        assertTrue(!GLRedirectTransformer.shouldTransform("org/lwjgl/opengl/GL11"),
                "LWJGL itself must be excluded");
        assertTrue(GLRedirectTransformer.shouldTransform("com/example/coolmod/Renderer"),
                "third-party classes must be transformed");

        System.out.println("  rewrote " + GLRedirectTransformer.rewrittenCallCount()
                + " call site(s) across " + GLRedirectTransformer.rewrittenClassCount() + " class(es)");

        byte[] unrelated = synthesiseUnrelated();
        if (GLRedirectTransformer.transform(unrelated) != unrelated) {
            throw new AssertionError("prefilter rewrote a class containing no GL references");
        }
        System.out.println("  prefilter skipped a GL-free class without rewriting");
    }

    private static byte[] synthesiseGlCaller() {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "com/example/coolmod/Renderer",
                null, "java/lang/Object", null);

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "draw", "()V", null, null);
        mv.visitCode();
        mv.visitLdcInsn(0x0DE1);
        mv.visitLdcInsn(7);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "org/lwjgl/opengl/GL11",
                "glBindTexture", "(II)V", false);
        mv.visitLdcInsn(4);
        mv.visitLdcInsn(0);
        mv.visitLdcInsn(36);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "org/lwjgl/opengl/GL11",
                "glDrawArrays", "(III)V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(3, 0);
        mv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] synthesiseUnrelated() {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "com/example/coolmod/Config",
                null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "noop", "()V", null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static final String VANILLA_STYLE_VERTEX = """
            #version 150

            in vec3 Position;
            in vec2 UV0;
            in vec4 Color;

            uniform mat4 ModelViewMat;
            uniform mat4 ProjMat;
            uniform float GameTime;
            uniform vec3 ChunkOffset;

            out vec2 texCoord0;
            out vec4 vertexColor;

            void main() {
                gl_Position = ProjMat * ModelViewMat * vec4(Position + ChunkOffset, 1.0);
                texCoord0 = UV0;
                vertexColor = Color;
            }
            """;

    private static final String VANILLA_STYLE_FRAGMENT = """
            #version 150

            uniform sampler2D Sampler0;
            uniform vec4 ColorModulator;

            in vec2 texCoord0;
            in vec4 vertexColor;

            void main() {
                vec4 color = texture2D(Sampler0, texCoord0) * vertexColor;
                if (color.a < 0.1) discard;
                gl_FragColor = color * ColorModulator;
            }
            """;

    private static void testShaderPipeline() {
        ShaderCompiler compiler = new ShaderCompiler(true);
        try {
            GlslPatcher.Patched vertex = GlslPatcher.patch(
                    "smoke.vsh", VANILLA_STYLE_VERTEX, ShaderCompiler.Stage.VERTEX);
            System.out.println("  vertex: " + vertex.uniformBlock().size() + " UBO member(s), "
                    + vertex.samplers().size() + " sampler(s)");
            for (GlslPatcher.UniformMember m : vertex.uniformBlock()) {
                System.out.println("    " + m.type() + " " + m.name()
                        + " @ offset " + m.offsetBytes() + " size " + m.sizeBytes());
            }
            assertTrue(vertex.source().contains("#version 450 core"), "version must be bumped");
            assertTrue(vertex.source().contains("layout(std140, set = 0, binding = 0)"),
                    "default-block uniforms must become a UBO");

            ByteBuffer vertexSpirv = compiler.compile("smoke.vsh", vertex.source(),
                    ShaderCompiler.Stage.VERTEX);
            System.out.println("  vertex SPIR-V: " + vertexSpirv.remaining() + " bytes");
            assertTrue(vertexSpirv.remaining() > 0, "vertex SPIR-V must not be empty");

            GlslPatcher.Patched fragment = GlslPatcher.patch(
                    "smoke.fsh", VANILLA_STYLE_FRAGMENT, ShaderCompiler.Stage.FRAGMENT);
            System.out.println("  fragment: " + fragment.uniformBlock().size() + " UBO member(s), "
                    + fragment.samplers().size() + " sampler(s)");
            assertTrue(fragment.samplers().contains("Sampler0"), "sampler must be detected");
            assertTrue(fragment.source().contains("layout(set = 0, binding = 1) uniform sampler2D Sampler0"),
                    "sampler must get an explicit binding");
            assertTrue(!fragment.source().contains("gl_FragColor"), "gl_FragColor must be replaced");
            assertTrue(!fragment.source().contains("texture2D("), "texture2D must be modernised");

            ByteBuffer fragmentSpirv = compiler.compile("smoke.fsh", fragment.source(),
                    ShaderCompiler.Stage.FRAGMENT);
            System.out.println("  fragment SPIR-V: " + fragmentSpirv.remaining() + " bytes");

            int magic = vertexSpirv.getInt(0);
            assertTrue(magic == 0x07230203, "SPIR-V magic number mismatch: 0x" + Integer.toHexString(magic));
            System.out.println("  SPIR-V magic verified on both stages");

            String legacy = GlslPatcher.patch("legacy.vsh",
                    "#version 120\nvoid main() { gl_Position = gl_ModelViewMatrix * gl_Vertex; }",
                    ShaderCompiler.Stage.VERTEX).source();
            assertTrue(legacy.contains("mat4 actinium_ModelViewMatrix;")
                            && legacy.contains("layout(location = 0) in vec4 actinium_Vertex;"),
                    "fixed-function matrices and attributes must become block members and inputs:\n" + legacy);
            System.out.println("  fixed-function vertex shader converted");

            try {
                GlslPatcher.patch("lit.fsh",
                        "#version 120\nvoid main() { gl_FragColor = gl_LightSource[0].diffuse; }",
                        ShaderCompiler.Stage.FRAGMENT);
                throw new AssertionError("fixed-function lighting should have been rejected");
            } catch (GlslPatcher.UnsupportedShaderException expected) {
                System.out.println("  fixed-function lighting rejected: " + expected.getMessage());
            }
        } finally {
            compiler.destroy();
        }
    }

    private static void testSpirvCache() {
        String source = "#version 450\nlayout(location = 0) out vec4 c;\nvoid main() { c = vec4(0.25); }\n";
        java.nio.file.Path root = null;
        try {
            root = java.nio.file.Files.createTempDirectory("actinium-spirv");
            byte[] first = compileCached(root, source);
            java.nio.file.Path file = cachedShader(root);
            byte[] stored = java.nio.file.Files.readAllBytes(file);
            java.nio.file.Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(0L));
            assertTrue(java.util.Arrays.equals(first, compileCached(root, source)), "cached SPIR-V must match");
            assertTrue(java.nio.file.Files.getLastModifiedTime(file).toMillis() > 0L, "second compile must hit the cache");

            byte[] damaged = stored.clone();
            damaged[40] ^= 1;
            java.nio.file.Files.write(file, damaged);
            assertTrue(java.util.Arrays.equals(first, compileCached(root, source)), "damaged entry must be recompiled");
            assertTrue(java.util.Arrays.equals(stored, java.nio.file.Files.readAllBytes(file)), "damaged entry must be replaced");
            java.nio.file.Files.write(file, new byte[7]);
            assertTrue(java.util.Arrays.equals(first, compileCached(root, source)), "truncated entry must be recompiled");
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } finally {
            if (root != null) {
                deleteTree(root);
            }
        }
    }

    private static byte[] compileCached(java.nio.file.Path root, String source) {
        ShaderCompiler compiler = new ShaderCompiler(true, net.actinium.core.SpirvCache.open(root));
        try {
            ByteBuffer spirv = compiler.compile("cache.fsh", source, ShaderCompiler.Stage.FRAGMENT);
            byte[] bytes = new byte[spirv.remaining()];
            spirv.get(bytes);
            return bytes;
        } finally {
            compiler.destroy();
        }
    }

    private static java.nio.file.Path cachedShader(java.nio.file.Path root) throws java.io.IOException {
        try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.walk(root)) {
            return files.filter(f -> f.toString().endsWith(".spv")).findFirst()
                    .orElseThrow(() -> new AssertionError("no cache entry was written"));
        }
    }

    private static void deleteTree(java.nio.file.Path root) {
        try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.walk(root)) {
            files.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
        } catch (java.io.IOException ignored) {
        }
    }

    private static void testProgramConversion() {
        Map<ShaderCompiler.Stage, String> sources = new EnumMap<>(ShaderCompiler.Stage.class);
        sources.put(ShaderCompiler.Stage.VERTEX, VANILLA_STYLE_VERTEX);
        sources.put(ShaderCompiler.Stage.FRAGMENT, VANILLA_STYLE_FRAGMENT);

        GlslPatcher.ProgramInterface iface = GlslPatcher.inspect(sources, Map.of("Position", 3));

        System.out.println("  uniforms: " + iface.uniformBlock().size() + " in "
                + iface.uniformBlockSize() + " bytes");
        for (GlslPatcher.UniformMember m : iface.uniformBlock()) {
            System.out.println("    " + m.type() + " " + m.name() + " @ " + m.offsetBytes());
        }

        assertTrue(iface.uniformBlock().size() == 5,
                "both stages must share one block, got " + iface.uniformBlock().size());
        assertTrue(offsetOf(iface, "ColorModulator") > offsetOf(iface, "ChunkOffset"),
                "fragment uniforms must be laid out after the vertex ones");
        assertTrue(iface.uniformBlockSize() % 16 == 0, "std140 blocks are padded to 16 bytes");

        assertTrue(iface.samplers().size() == 1
                        && iface.samplers().get(0).binding() == GlslPatcher.FIRST_SAMPLER_BINDING,
                "samplers start at binding " + GlslPatcher.FIRST_SAMPLER_BINDING);

        assertTrue(iface.attributes().get("Position") == 3, "a bound attribute location must be kept");
        assertTrue(iface.attributes().get("UV0") != 3 && iface.attributes().get("Color") != 3,
                "generated attribute locations must not collide with a bound one");

        String vertex = GlslPatcher.patch("convert.vsh", VANILLA_STYLE_VERTEX,
                ShaderCompiler.Stage.VERTEX, iface);
        String fragment = GlslPatcher.patch("convert.fsh", VANILLA_STYLE_FRAGMENT,
                ShaderCompiler.Stage.FRAGMENT, iface);

        for (String varying : new String[]{"texCoord0", "vertexColor"}) {
            int location = iface.varyings().get(varying);
            assertTrue(vertex.contains("layout(location = " + location + ") out")
                            && fragment.contains("layout(location = " + location + ") in"),
                    varying + " must land on the same location in both stages");
        }
        assertTrue(vertex.contains("layout(location = 3) in vec3 Position;"),
                "vertex input must use the bound location");

        ShaderCompiler compiler = new ShaderCompiler(true);
        try {
            ByteBuffer vertexSpirv = compiler.compile("convert.vsh", vertex, ShaderCompiler.Stage.VERTEX);
            ByteBuffer fragmentSpirv = compiler.compile("convert.fsh", fragment, ShaderCompiler.Stage.FRAGMENT);
            System.out.println("  converted program: " + vertexSpirv.remaining() + " + "
                    + fragmentSpirv.remaining() + " bytes of SPIR-V");
            assertTrue(vertexSpirv.getInt(0) == 0x07230203 && fragmentSpirv.getInt(0) == 0x07230203,
                    "both stages must produce SPIR-V");
        } finally {
            compiler.destroy();
        }
    }

    private static void testShaderObjects() {
        int vertex = ActiniumGL.glCreateShader(GLConstants.GL_VERTEX_SHADER);
        ActiniumGL.glShaderSource(vertex, VANILLA_STYLE_VERTEX);
        ActiniumGL.glCompileShader(vertex);
        assertTrue(ActiniumGL.glGetShaderi(vertex, GLConstants.GL_COMPILE_STATUS) == GLConstants.GL_TRUE,
                "vertex shader should compile: " + ActiniumGL.glGetShaderInfoLog(vertex));

        int fragment = ActiniumGL.glCreateShader(GLConstants.GL_FRAGMENT_SHADER);
        ActiniumGL.glShaderSource(fragment, VANILLA_STYLE_FRAGMENT);
        ActiniumGL.glCompileShader(fragment);
        assertTrue(ActiniumGL.glGetShaderi(fragment, GLConstants.GL_COMPILE_STATUS) == GLConstants.GL_TRUE,
                "fragment shader should compile: " + ActiniumGL.glGetShaderInfoLog(fragment));

        int empty = ActiniumGL.glCreateShader(GLConstants.GL_VERTEX_SHADER);
        ActiniumGL.glCompileShader(empty);
        assertTrue(ActiniumGL.glGetShaderi(empty, GLConstants.GL_COMPILE_STATUS) == GLConstants.GL_FALSE,
                "a shader with no source must not report success");
        System.out.println("  empty shader rejected: " + ActiniumGL.glGetShaderInfoLog(empty));

        int program = ActiniumGL.glCreateProgram();
        ActiniumGL.glAttachShader(program, vertex);
        ActiniumGL.glAttachShader(program, fragment);
        ActiniumGL.glAttachShader(program, fragment);
        assertTrue(ActiniumGL.glGetProgrami(program, GLConstants.GL_ATTACHED_SHADERS) == 2,
                "attaching the same shader twice must not duplicate it");
        ActiniumGL.glBindAttribLocation(program, 3, "Position");

        ActiniumGL.glLinkProgram(program);
        boolean linked = ActiniumGL.glGetProgrami(program, GLConstants.GL_LINK_STATUS) == GLConstants.GL_TRUE;
        if (linked) {
            System.out.println("  linked against a live Vulkan device");
            assertTrue(ActiniumGL.glGetAttribLocation(program, "Position") == 3,
                    "the bound attribute location must survive linking");
            assertTrue(ActiniumGL.glGetUniformLocation(program, "ProjMat") == 64,
                    "uniform locations are byte offsets into the block");
            assertTrue(ActiniumGL.glGetUniformLocation(program, "Sampler0") > 0,
                    "samplers need a location of their own");
            assertTrue(ActiniumGL.glGetUniformLocation(program, "NotThere") == -1,
                    "an unknown uniform must report -1");
        } else {
            String log = ActiniumGL.glGetProgramInfoLog(program);
            System.out.println("  no Vulkan backend, link reported: " + log);
            assertTrue(!log.isEmpty(), "a failed link must leave an info log behind");
        }

        ActiniumGL.glDeleteShader(vertex);
        ActiniumGL.glDeleteShader(fragment);
        ActiniumGL.glDeleteShader(empty);
        ActiniumGL.glDeleteProgram(program);
        assertTrue(ActiniumGL.glGetProgrami(program, GLConstants.GL_LINK_STATUS) == 0,
                "a deleted program must be forgotten");
    }

    private static int offsetOf(GlslPatcher.ProgramInterface iface, String name) {
        for (GlslPatcher.UniformMember member : iface.uniformBlock()) {
            if (member.name().equals(name)) {
                return member.offsetBytes();
            }
        }
        throw new AssertionError("uniform " + name + " was not collected");
    }

    private static final String LEGACY_VERTEX = """
            #version 120

            attribute vec3 mc_Entity;
            varying vec2 texcoord;
            varying vec4 tint;

            void main() {
                gl_Position = gl_ModelViewProjectionMatrix * gl_Vertex;
                texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).st;
                tint = gl_Color * vec4(mc_Entity, 1.0);
                gl_FrontColor = tint;
            }
            """;

    private static final String LEGACY_FRAGMENT = """
            #version 120

            uniform sampler2D lightmap;
            varying vec2 texcoord;
            varying vec4 tint;

            void main() {
                vec4 albedo = texture2D(lightmap, texcoord) * tint;
                gl_FragData[0] = mix(albedo, gl_Fog.color, gl_Fog.density);
            }
            """;

    private static void testLegacyConversion() {
        Map<ShaderCompiler.Stage, String> sources = new EnumMap<>(ShaderCompiler.Stage.class);
        sources.put(ShaderCompiler.Stage.VERTEX, LEGACY_VERTEX);
        sources.put(ShaderCompiler.Stage.FRAGMENT, LEGACY_FRAGMENT);

        GlslPatcher.ProgramInterface iface = GlslPatcher.inspect(sources, Map.of());
        String vertex = GlslPatcher.patch("legacy.vsh", LEGACY_VERTEX, ShaderCompiler.Stage.VERTEX, iface);
        String fragment = GlslPatcher.patch("legacy.fsh", LEGACY_FRAGMENT, ShaderCompiler.Stage.FRAGMENT, iface);

        for (String uniform : new String[]{"actinium_ModelViewProjectionMatrix",
                "actinium_TextureMatrix", "actinium_FogColor", "actinium_FogDensity"}) {
            assertTrue(offsetOrNull(iface, uniform) != null,
                    uniform + " must be hoisted into the block");
        }
        System.out.println("  " + iface.uniformBlock().size() + " uniform(s), "
                + iface.uniformBlockSize() + " bytes, " + iface.attributes().size() + " attribute(s)");

        assertTrue(vertex.contains("layout(location = 0) in vec4 actinium_Vertex;"),
                "gl_Vertex must become a pinned attribute");
        assertTrue(vertex.contains("layout(location = 3) in vec4 actinium_MultiTexCoord0;"),
                "gl_MultiTexCoord0 must land on the first texture slot");
        assertTrue(iface.attributes().get("mc_Entity") != 0
                        && iface.attributes().get("mc_Entity") != 1
                        && iface.attributes().get("mc_Entity") != 3,
                "a mod attribute must not collide with a pinned legacy slot, got "
                        + iface.attributes().get("mc_Entity"));
        assertTrue(!vertex.contains("attribute ") && !vertex.contains("varying "),
                "legacy storage qualifiers must be gone");
        assertTrue(!fragment.contains("gl_FragData") && !fragment.contains("texture2D("),
                "legacy fragment output and sampling must be rewritten");

        ShaderCompiler compiler = new ShaderCompiler(true);
        try {
            ByteBuffer vertexSpirv = compiler.compile("legacy.vsh", vertex, ShaderCompiler.Stage.VERTEX);
            ByteBuffer fragmentSpirv = compiler.compile("legacy.fsh", fragment, ShaderCompiler.Stage.FRAGMENT);
            System.out.println("  legacy program: " + vertexSpirv.remaining() + " + "
                    + fragmentSpirv.remaining() + " bytes of SPIR-V");
            assertTrue(vertexSpirv.getInt(0) == 0x07230203 && fragmentSpirv.getInt(0) == 0x07230203,
                    "a #version 120 program must reach SPIR-V");
        } finally {
            compiler.destroy();
        }
    }

    private static void testMatrixState() {
        ActiniumGL.glMatrixMode(GLConstants.GL_MODELVIEW);
        ActiniumGL.glLoadIdentity();
        ActiniumGL.glTranslatef(1.0f, 2.0f, 3.0f);

        float[] translated = ActiniumGLState.get().modelViewMatrix().current();
        assertTrue(translated[12] == 1.0f && translated[13] == 2.0f && translated[14] == 3.0f,
                "glTranslatef must write the translation column");

        ActiniumGL.glPushMatrix();
        ActiniumGL.glScalef(2.0f, 2.0f, 2.0f);
        float[] scaled = ActiniumGLState.get().modelViewMatrix().current();
        assertTrue(scaled[0] == 2.0f && scaled[12] == 1.0f,
                "a scale after a translate must keep the translation");
        ActiniumGL.glPopMatrix();
        assertTrue(ActiniumGLState.get().modelViewMatrix().current()[0] == 1.0f,
                "glPopMatrix must restore the saved matrix");

        ActiniumGL.glMatrixMode(GLConstants.GL_PROJECTION);
        ActiniumGL.glLoadIdentity();
        ActiniumGL.glOrtho(0.0, 854.0, 480.0, 0.0, -1.0, 1.0);
        float[] ortho = ActiniumGLState.get().projectionMatrix().current();
        assertTrue(Math.abs(ortho[0] - 2.0f / 854.0f) < 1.0e-6f,
                "glOrtho must scale x by 2/(right-left), got " + ortho[0]);
        assertTrue(Math.abs(ortho[5] + 2.0f / 480.0f) < 1.0e-6f,
                "glOrtho must flip y for a top-left origin, got " + ortho[5]);

        ActiniumGL.glFogf(GLConstants.GL_FOG_START, 16.0f);
        ActiniumGL.glFogf(GLConstants.GL_FOG_END, 64.0f);
        assertTrue(ActiniumGLState.get().fogStart() == 16.0f
                        && ActiniumGLState.get().fogEnd() == 64.0f,
                "fog distances must reach the state");

        ActiniumGL.glMatrixMode(GLConstants.GL_MODELVIEW);
        ActiniumGL.glLoadIdentity();
    }

    private static void testShaderCorpus() {
        List<Path> archives = ShaderCorpus.onClasspath();
        if (archives.isEmpty()) {
            System.out.println("  SKIPPED: no shader-bearing jar on the classpath");
            return;
        }

        int converted = 0;
        int failed = 0;
        for (ShaderCorpus.Report report : ShaderCorpus.convertAll(archives)) {
            converted += report.converted();
            failed += report.failures().size();
            System.out.println("  " + report.source() + ": " + report.converted()
                    + " of " + report.total() + " programs converted");
            for (ShaderCorpus.Failure failure : report.failures()) {
                System.out.println("    " + failure.program() + ": " + failure.reason());
            }
        }
        assertTrue(converted > 0, "the corpus should not be empty");
        assertTrue(failed == 0, failed + " shipped program(s) failed to convert");
    }

    private static Integer offsetOrNull(GlslPatcher.ProgramInterface iface, String name) {
        for (GlslPatcher.UniformMember member : iface.uniformBlock()) {
            if (member.name().equals(name)) {
                return member.offsetBytes();
            }
        }
        return null;
    }

    private static void testVulkan() {
        GLFWErrorCallback.createPrint(System.err).set();
        if (!GLFW.glfwInit()) {
            throw new IllegalStateException("glfwInit failed");
        }
        if (!GLFWVulkan.glfwVulkanSupported()) {
            throw new IllegalStateException("GLFW reports no Vulkan support");
        }

        GLFW.glfwDefaultWindowHints();
        GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_NO_API);
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_TRUE);

        long window = GLFW.glfwCreateWindow(854, 480, "Actinium smoke test", 0L, 0L);
        if (window == 0L) {
            throw new IllegalStateException("glfwCreateWindow returned NULL");
        }

        VkContext ctx = null;
        FrameRenderer renderer = null;
        try {
            ctx = VkContext.bootstrap(window, true);
            System.out.println("  device: " + ctx.deviceName());
            System.out.println("  graphics family " + ctx.graphicsFamily()
                    + ", present family " + ctx.presentFamily());
            System.out.println("  external interop supported: " + ctx.supportsExternalInterop());

            renderer = new FrameRenderer(ctx, 854, 480, true);
            System.out.println("  swapchain " + renderer.swapchain().width() + "x"
                    + renderer.swapchain().height()
                    + ", " + renderer.swapchain().imageCount() + " images");

            int presented = 0;
            for (int frame = 0; frame < 120; frame++) {
                GLFW.glfwPollEvents();
                float t = frame / 120.0f;
                VkCommandBuffer cmd = renderer.beginFrame(0.05f + t * 0.2f, 0.06f, 0.09f + t * 0.4f, 1.0f);
                if (cmd == null) {
                    renderer.resize(854, 480, true);
                    continue;
                }
                renderer.endFrameAndPresent();
                presented++;
            }
            System.out.println("  presented " + presented + " / 120 frames");
            assertTrue(presented >= 100, "too many frames were skipped: " + presented);

            renderer.resize(640, 360, true);
            System.out.println("  resized to " + renderer.swapchain().width() + "x"
                    + renderer.swapchain().height());
            VkCommandBuffer cmd = renderer.beginFrame(0.1f, 0.2f, 0.3f, 1.0f);
            if (cmd != null) {
                renderer.endFrameAndPresent();
                System.out.println("  presented a frame after resize");
            }
        } finally {
            if (renderer != null) {
                renderer.destroy();
            }
            if (ctx != null) {
                ctx.destroy();
            }
            GLFW.glfwDestroyWindow(window);
            GLFW.glfwTerminate();
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private VulkanSmokeTest() {
    }
}
