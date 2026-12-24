package net.actinium.dev;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

final class ConverterSelfTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/ConverterSelfTest");

    private static final int VERTEX = 0x8B31;
    private static final int FRAGMENT = 0x8B30;
    private static final int COMPUTE = 0x91B9;
    private static final int TEXTURE_2D = 0x0DE1;
    private static final int ARRAY = 0x8892;
    private static final int STORAGE = 0x90D2;
    private static final int FRAMEBUFFER = 0x8D40;
    private static final int STATIC_DRAW = 0x88E4;
    private static final int DYNAMIC_DRAW = 0x88E8;

    private static final int RED = 0xFF0000FF;
    private static final int GREEN = 0xFF00FF00;
    private static final int BLUE = 0xFFFF0000;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int SIZE = 16;

    private static final String CLIP_VERTEX = """
            #version 150
            in vec3 Position;
            void main() { gl_Position = vec4(Position, 1.0); }
            """;

    private static int frames;
    private static int passed;
    private static int failed;

    private static int reader;
    private static int results;
    private static int copyProgram;
    private static int triangle;
    private static int vertices;
    private static int source;
    private static int target;
    private static int framebuffer;

    private ConverterSelfTest() {
    }

    static void tick() {
        if (++frames != 60 || !net.actinium.ActiniumMixinPlugin.rendererMode()) {
            return;
        }
        setUp();
        run("texture upload", () -> expect(RED, texel(texture(4, RED), 0, 0, 0)));
        run("mip level upload", ConverterSelfTest::mipUpload);
        run("generated mipmaps", ConverterSelfTest::generatedMipmaps);
        run("static buffer read", ConverterSelfTest::staticBufferRead);
        run("static buffer map", ConverterSelfTest::staticBufferMap);
        run("delete shader before link", ConverterSelfTest::deleteBeforeLink);
        run("framebuffer draw", () -> {
            paint(target, BLUE);
            draw(copyProgram);
            expect(RED, texel(target, 1, 1, 0));
        });
        run("framebuffer scissor", ConverterSelfTest::scissor);
        run("texture upload after draw", ConverterSelfTest::textureOrder);
        run("static buffer update after draw", () -> bufferOrder(STATIC_DRAW));
        run("dynamic buffer update after draw", () -> bufferOrder(DYNAMIC_DRAW));
        run("dynamic buffer map after draw", ConverterSelfTest::mapOrder);
        run("clear", ConverterSelfTest::clear);
        run("vector uniform default", ConverterSelfTest::uniformDefault);
        run("read pixels", ConverterSelfTest::readPixels);
        run("read pixels into a buffer", ConverterSelfTest::readIntoBuffer);
        run("texture readback", ConverterSelfTest::textureReadback);
        run("texture upload from a buffer", ConverterSelfTest::uploadFromBuffer);
        run("pixel format conversion", ConverterSelfTest::formatConversion);
        run("clear buffer", ConverterSelfTest::clearBuffer);
        run("stencil", ConverterSelfTest::stencil);
        run("depth range", ConverterSelfTest::depthRange);
        run("polygon offset", ConverterSelfTest::polygonOffset);
        run("blend colour and separate equation", ConverterSelfTest::blending);
        run("logic op", ConverterSelfTest::logicOp);
        run("quads with indices", ConverterSelfTest::indexedQuads);
        run("byte indices", ConverterSelfTest::byteIndices);
        run("line loop", ConverterSelfTest::lineLoop);
        run("instanced attribute", ConverterSelfTest::instancing);
        run("indirect draw", ConverterSelfTest::indirect);
        run("copy into mip level", ConverterSelfTest::copyIntoMip);
        run("renderbuffer", ConverterSelfTest::renderbuffer);
        run("capability queries", ConverterSelfTest::capabilities);
        run("uniforms survive a late fallback", ConverterSelfTest::lateFallback);
        run("shader comments and sized arrays", ConverterSelfTest::awkwardSource);
        run("uniform blocks", ConverterSelfTest::uniformBlocks);
        run("array sized by a constant", ConverterSelfTest::constantArray);
        run("occlusion query", ConverterSelfTest::occlusionQuery);
        run("query polling", ConverterSelfTest::queryPolling);
        run("timer queries", ConverterSelfTest::timerQueries);
        run("render into mip levels", ConverterSelfTest::renderIntoMips);
        run("blit between mip levels", ConverterSelfTest::blitBetweenMips);
        run("multisample renderbuffer", ConverterSelfTest::multisample);
        run("multisample depth", ConverterSelfTest::multisampleDepth);
        run("read from the screen", ConverterSelfTest::readScreen);
        run("instanced attribute with divisor 2", ConverterSelfTest::divisorTwo);
        tearDown();
        if (failed == 0) {
            LOGGER.info("converter self-test PASSED: {} checks", passed);
        } else {
            LOGGER.error("converter self-test FAILED: {} of {} checks", failed, passed + failed);
        }
    }

    private static void run(String name, Runnable check) {
        try {
            check.run();
            passed++;
            LOGGER.info("  {}: ok", name);
        } catch (RuntimeException | AssertionError e) {
            failed++;
            LOGGER.error("  {}: {}", name, e.getMessage());
        }
    }

    private static void setUp() {
        reader = program(shader(COMPUTE, """
                #version 430
                layout(local_size_x = 1) in;
                layout(std430, binding = 3) buffer Result { ivec4 value; };
                uniform sampler2D tex;
                uniform ivec3 at;
                void main() { value = ivec4(texelFetch(tex, at.xy, at.z) * 255.0 + 0.5); }
                """));
        results = GL15.glGenBuffers();
        copyProgram = program(shader(VERTEX, CLIP_VERTEX), shader(FRAGMENT, """
                #version 150
                uniform sampler2D src;
                out vec4 color;
                void main() { color = texelFetch(src, ivec2(0), 0); }
                """));
        triangle = GL30.glGenVertexArrays();
        source = texture(1, RED);
        target = texture(SIZE, BLUE);
        framebuffer = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
        GL30.glFramebufferTexture2D(FRAMEBUFFER, 0x8CE0, TEXTURE_2D, target, 0);
        fullscreen(STATIC_DRAW);
        GL11.glDisable(0x0B71);
        GL11.glDisable(0x0BE2);
        GL11.glDisable(0x0B44);
    }

    private static void tearDown() {
        GL20.glUseProgram(0);
        GL30.glBindVertexArray(0);
        GL11.glEnable(0x0B71);
        GL11.glEnable(0x0B44);
        com.mojang.blaze3d.vertex.BufferUploader.invalidate();
        net.minecraft.client.Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
    }

    private static void mipUpload() {
        int texture = texture(4, RED);
        GL11.glTexImage2D(TEXTURE_2D, 1, 0x8058, 2, 2, 0, 0x1908, 0x1401, (ByteBuffer) null);
        upload(texture, 1, 2, GREEN);
        expect(RED, texel(texture, 0, 0, 0));
        expect(GREEN, texel(texture, 1, 1, 1));
    }

    private static void generatedMipmaps() {
        int texture = texture(4, GREEN);
        GL30.glGenerateMipmap(TEXTURE_2D);
        expect(GREEN, texel(texture, 0, 0, 0));
        expect(GREEN, texel(texture, 0, 0, 2));
    }

    private static void staticBufferRead() {
        int buffer = GL15.glGenBuffers();
        GL15.glBindBuffer(ARRAY, buffer);
        GL15.glBufferData(ARRAY, new int[]{7, 8, 9, 10}, STATIC_DRAW);
        expectInts(new int[]{7, 8, 9, 10}, ints(ARRAY));
    }

    private static void staticBufferMap() {
        int buffer = GL15.glGenBuffers();
        GL15.glBindBuffer(ARRAY, buffer);
        GL15.glBufferData(ARRAY, new int[]{7, 8, 9, 10}, STATIC_DRAW);
        ByteBuffer mapped = GL30.glMapBufferRange(ARRAY, 0, 16, 0x1);
        int first = mapped.order(ByteOrder.nativeOrder()).getInt(0);
        GL15.glUnmapBuffer(ARRAY);
        if (first != 7) {
            throw new AssertionError("mapped value " + first + ", expected 7");
        }
        expectInts(new int[]{7, 8, 9, 10}, ints(ARRAY));

        mapped = GL30.glMapBufferRange(ARRAY, 0, 16, 0x2);
        mapped.order(ByteOrder.nativeOrder()).putInt(4, 42);
        GL15.glUnmapBuffer(ARRAY);
        expectInts(new int[]{7, 42, 9, 10}, ints(ARRAY));

        mapped = GL30.glMapBufferRange(ARRAY, 0, 16, 0x2 | 0x10);
        mapped.order(ByteOrder.nativeOrder()).putInt(0, 1).putInt(12, 5);
        GL30.glFlushMappedBufferRange(ARRAY, 12, 4);
        GL15.glUnmapBuffer(ARRAY);
        expectInts(new int[]{7, 42, 9, 5}, ints(ARRAY));

        int copy = GL15.glGenBuffers();
        GL15.glBindBuffer(0x8F37, copy);
        GL15.glBufferData(0x8F37, 16, STATIC_DRAW);
        GL15.glBindBuffer(0x8F36, buffer);
        GL31.glCopyBufferSubData(0x8F36, 0x8F37, 0, 0, 16);
        expectInts(new int[]{7, 42, 9, 5}, ints(0x8F37));
    }

    private static void deleteBeforeLink() {
        int vertex = shader(VERTEX, CLIP_VERTEX);
        int fragment = shader(FRAGMENT, "#version 150\nout vec4 color;\nvoid main() { color = vec4(1.0); }\n");
        int program = GL20.glCreateProgram();
        GL20.glAttachShader(program, vertex);
        GL20.glAttachShader(program, fragment);
        GL20.glDeleteShader(vertex);
        GL20.glDeleteShader(fragment);
        GL20.glLinkProgram(program);
        if (GL20.glGetProgrami(program, 0x8B82) == 0) {
            throw new AssertionError(GL20.glGetProgramInfoLog(program));
        }
        GL20.glDeleteProgram(program);
    }

    private static void scissor() {
        paint(target, BLUE);
        GL11.glEnable(0x0C11);
        GL11.glScissor(0, 0, SIZE, 4);
        draw(copyProgram);
        GL11.glDisable(0x0C11);
        expect(RED, texel(target, 1, 1, 0));
        expect(BLUE, texel(target, 1, SIZE - 2, 0));
    }

    private static void textureOrder() {
        paint(target, BLUE);
        draw(copyProgram);
        upload(source, 0, 1, GREEN);
        int first = texel(target, 1, 1, 0);
        draw(copyProgram);
        int second = texel(target, 1, 1, 0);
        upload(source, 0, 1, RED);
        expect(RED, first);
        expect(GREEN, second);
    }

    private static void bufferOrder(int usage) {
        paint(target, BLUE);
        fullscreen(usage);
        draw(copyProgram);
        GL15.glBindBuffer(ARRAY, vertices);
        GL15.glBufferSubData(ARRAY, 0, new float[9]);
        expect(RED, texel(target, 1, 1, 0));
        paint(target, BLUE);
        draw(copyProgram);
        int collapsed = texel(target, 1, 1, 0);
        fullscreen(STATIC_DRAW);
        expect(BLUE, collapsed);
    }

    private static void mapOrder() {
        paint(target, BLUE);
        fullscreen(DYNAMIC_DRAW);
        draw(copyProgram);
        GL15.glBindBuffer(ARRAY, vertices);
        ByteBuffer mapped = GL30.glMapBufferRange(ARRAY, 0, 36, 0x2 | 0x4);
        MemoryUtil.memSet(mapped, 0);
        GL15.glUnmapBuffer(ARRAY);
        int drawn = texel(target, 1, 1, 0);
        fullscreen(STATIC_DRAW);
        expect(RED, drawn);
    }

    private static void clear() {
        paint(target, BLUE);
        GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
        GL11.glClearColor(1, 1, 1, 1);
        GL11.glColorMask(false, false, false, false);
        GL11.glClear(0x4000);
        GL11.glColorMask(true, true, true, true);
        expect(BLUE, texel(target, 1, 1, 0));
        GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
        GL11.glClear(0x4000);
        GL11.glClearColor(0, 0, 0, 0);
        expect(WHITE, texel(target, 1, 1, 0));
    }

    private static void uniformDefault() {
        int program = program(shader(VERTEX, CLIP_VERTEX), shader(FRAGMENT, """
                #version 150
                uniform vec2 tint = vec2(0.0, 1.0);
                out vec4 color;
                void main() { color = vec4(tint, 0.0, 1.0); }
                """));
        paint(target, BLUE);
        draw(program);
        expect(GREEN, texel(target, 1, 1, 0));
    }

    private static int pixel(int x, int y) {
        int[] value = new int[1];
        GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
        GL11.glReadPixels(x, y, 1, 1, 0x1908, 0x1401, value);
        return value[0];
    }

    private static void readPixels() {
        paint(target, BLUE);
        GL11.glEnable(0x0C11);
        GL11.glScissor(0, 0, SIZE, 4);
        draw(copyProgram);
        GL11.glDisable(0x0C11);
        expect(RED, pixel(2, 0));
        expect(BLUE, pixel(2, SIZE - 1));
        int[] block = new int[4];
        GL11.glReadPixels(0, 3, 2, 2, 0x80E1, 0x1401, block);
        expectInts(new int[]{0xFFFF0000, 0xFFFF0000, 0xFF0000FF, 0xFF0000FF}, block);
    }

    private static void readIntoBuffer() {
        paint(target, GREEN);
        int buffer = GL15.glGenBuffers();
        GL15.glBindBuffer(0x88EB, buffer);
        GL15.glBufferData(0x88EB, 16, 0x88E9);
        GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
        GL11.glReadPixels(0, 0, 2, 2, 0x1908, 0x1401, 0L);
        int[] values = ints(0x88EB);
        GL15.glBindBuffer(0x88EB, 0);
        GL15.glDeleteBuffers(buffer);
        expectInts(new int[]{GREEN, GREEN, GREEN, GREEN}, values);
    }

    private static void textureReadback() {
        int texture = texture(4, RED);
        GL11.glTexImage2D(TEXTURE_2D, 1, 0x8058, 2, 2, 0, 0x1908, 0x1401, (ByteBuffer) null);
        upload(texture, 1, 2, GREEN);
        int[] values = new int[4];
        GL11.glGetTexImage(TEXTURE_2D, 1, 0x1908, 0x1401, values);
        expectInts(new int[]{GREEN, GREEN, GREEN, GREEN}, values);
        GL11.glDeleteTextures(texture);
    }

    private static void uploadFromBuffer() {
        int texture = texture(2, RED);
        int buffer = GL15.glGenBuffers();
        GL15.glBindBuffer(0x88EC, buffer);
        GL15.glBufferData(0x88EC, new int[]{0, GREEN, GREEN, GREEN, GREEN}, 0x88E0);
        GL11.glTexSubImage2D(TEXTURE_2D, 0, 0, 0, 2, 2, 0x1908, 0x1401, 4L);
        GL15.glBindBuffer(0x88EC, 0);
        GL15.glDeleteBuffers(buffer);
        expect(GREEN, texel(texture, 1, 1, 0));
        GL11.glDeleteTextures(texture);
    }

    private static void formatConversion() {
        int texture = texture(2, RED);
        GL11.glTexImage2D(TEXTURE_2D, 0, 0x881A, 2, 2, 0, 0x1908, 0x1406,
                new float[]{0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1});
        expect(GREEN, texel(texture, 1, 1, 0));
        GL11.glTexImage2D(TEXTURE_2D, 0, 0x8C3A, 2, 2, 0, 0x1907, 0x1406, new float[]{1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0});
        expect(RED, texel(texture, 1, 1, 0));
        GL11.glDeleteTextures(texture);
    }

    private static void clearBuffer() {
        paint(target, BLUE);
        GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
        GL30.glClearBufferfv(0x1800, 0, new float[]{0, 1, 0, 1});
        expect(GREEN, pixel(3, 3));
    }

    private static void withDepth(Runnable check) {
        int depth = GL11.glGenTextures();
        GL11.glBindTexture(TEXTURE_2D, depth);
        GL11.glTexParameteri(TEXTURE_2D, 0x2801, 0x2600);
        GL11.glTexImage2D(TEXTURE_2D, 0, 0x88F0, SIZE, SIZE, 0, 0x84F9, 0x84FA, (ByteBuffer) null);
        GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
        GL30.glFramebufferTexture2D(FRAMEBUFFER, 0x821A, TEXTURE_2D, depth, 0);
        try {
            check.run();
        } finally {
            GL11.glDisable(0x0B71);
            GL11.glDepthFunc(0x0203);
            GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
            GL30.glFramebufferTexture2D(FRAMEBUFFER, 0x821A, TEXTURE_2D, 0, 0);
            GL11.glDeleteTextures(depth);
        }
    }

    private static void stencil() {
        withDepth(() -> {
            paint(target, BLUE);
            GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
            GL11.glClearStencil(0);
            GL11.glClear(0x400);
            GL11.glEnable(0x0B90);
            GL11.glStencilFunc(0x0207, 5, 0xFF);
            GL11.glStencilOp(0x1E00, 0x1E00, 0x1E01);
            GL11.glColorMask(false, false, false, false);
            GL11.glEnable(0x0C11);
            GL11.glScissor(0, 0, SIZE, 4);
            draw(copyProgram);
            GL11.glDisable(0x0C11);
            GL11.glColorMask(true, true, true, true);
            GL11.glStencilFunc(0x0202, 5, 0xFF);
            GL11.glStencilOp(0x1E00, 0x1E00, 0x1E00);
            draw(copyProgram);
            GL11.glDisable(0x0B90);
            expect(RED, pixel(2, 1));
            expect(BLUE, pixel(2, SIZE - 2));
        });
    }

    private static void depthRange() {
        withDepth(() -> {
            GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
            GL11.glClearDepth(0.5);
            GL11.glClear(0x100);
            GL11.glClearDepth(1.0);
            GL11.glEnable(0x0B71);
            GL11.glDepthFunc(0x0201);
            paint(target, BLUE);
            GL11.glDepthRange(0.8, 1.0);
            draw(copyProgram);
            int far = pixel(2, 2);
            GL11.glDepthRange(0.0, 0.2);
            draw(copyProgram);
            int near = pixel(2, 2);
            GL11.glDepthRange(0.0, 1.0);
            expect(BLUE, far);
            expect(RED, near);
        });
    }

    private static void polygonOffset() {
        withDepth(() -> {
            GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
            GL11.glClear(0x100);
            GL11.glEnable(0x0B71);
            GL11.glDepthFunc(0x0201);
            draw(copyProgram);
            paint(target, BLUE);
            draw(copyProgram);
            int equal = pixel(2, 2);
            GL11.glEnable(0x8037);
            GL11.glPolygonOffset(-1.0f, -100.0f);
            draw(copyProgram);
            GL11.glDisable(0x8037);
            GL11.glPolygonOffset(0.0f, 0.0f);
            expect(BLUE, equal);
            expect(RED, pixel(2, 2));
        });
    }

    private static void blending() {
        paint(target, BLUE);
        GL11.glEnable(0x0BE2);
        GL14.glBlendColor(0.0f, 0.0f, 1.0f, 1.0f);
        GL14.glBlendFuncSeparate(0x8001, 1, 1, 1);
        GL20.glBlendEquationSeparate(0x8006, 0x800A);
        draw(copyProgram);
        GL20.glBlendEquationSeparate(0x8006, 0x8006);
        GL14.glBlendFuncSeparate(1, 0, 1, 0);
        GL14.glBlendColor(0, 0, 0, 0);
        GL11.glDisable(0x0BE2);
        expect(BLUE & 0xFFFFFF, pixel(2, 2));
    }

    private static void logicOp() {
        paint(target, WHITE);
        GL11.glEnable(0x0BF2);
        GL11.glLogicOp(0x1506);
        draw(copyProgram);
        GL11.glDisable(0x0BF2);
        GL11.glLogicOp(0x1503);
        expect(0x00FFFF00, pixel(2, 2));
    }

    private static int elements(int target, java.util.function.IntConsumer fill) {
        int buffer = GL15.glGenBuffers();
        GL30.glBindVertexArray(triangle);
        GL15.glBindBuffer(target, buffer);
        fill.accept(target);
        return buffer;
    }

    private static void vertexData(float... positions) {
        GL30.glBindVertexArray(triangle);
        GL15.glBindBuffer(ARRAY, vertices);
        GL15.glBufferData(ARRAY, positions, STATIC_DRAW);
    }

    private static void bindForDraw() {
        GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
        GL11.glViewport(0, 0, SIZE, SIZE);
        GL30.glBindVertexArray(triangle);
        GL20.glUseProgram(copyProgram);
        GL13.glActiveTexture(0x84C0);
        GL11.glBindTexture(TEXTURE_2D, source);
        GL20.glUniform1i(GL20.glGetUniformLocation(copyProgram, "src"), 0);
    }

    private static void indexedQuads() {
        paint(target, BLUE);
        vertexData(-1, -1, 0, 1, -1, 0, 1, 1, 0, -1, 1, 0);
        int indices = elements(0x8893, at -> GL15.glBufferData(at, new short[]{0, 1, 2, 3}, STATIC_DRAW));
        bindForDraw();
        GL11.glDrawElements(7, 4, 0x1403, 0L);
        int low = pixel(SIZE - 2, 1);
        int high = pixel(1, SIZE - 2);
        GL15.glDeleteBuffers(indices);
        fullscreen(STATIC_DRAW);
        expect(RED, low);
        expect(RED, high);
    }

    private static void byteIndices() {
        paint(target, BLUE);
        ByteBuffer data = MemoryUtil.memAlloc(4).put(0, (byte) 9).put(1, (byte) 0).put(2, (byte) 1).put(3, (byte) 2);
        int indices = elements(0x8893, at -> GL15.glBufferData(at, data, STATIC_DRAW));
        MemoryUtil.memFree(data);
        bindForDraw();
        GL11.glDrawElements(4, 3, 0x1401, 1L);
        int drawn = pixel(2, 2);
        GL15.glDeleteBuffers(indices);
        expect(RED, drawn);
    }

    private static void lineLoop() {
        paint(target, BLUE);
        float edge = 1.0f - 1.0f / SIZE;
        vertexData(-edge, -edge, 0, edge, -edge, 0, edge, edge, 0, -edge, edge, 0);
        bindForDraw();
        GL11.glDrawArrays(2, 0, 4);
        int closing = pixel(0, SIZE / 2);
        int middle = pixel(SIZE / 2, SIZE / 2);
        fullscreen(STATIC_DRAW);
        expect(RED, closing);
        expect(BLUE, middle);
    }

    private static void instancing() {
        int program = program(shader(VERTEX, """
                #version 150
                in vec3 Position;
                in vec4 Tint;
                out vec4 tint;
                void main() { tint = Tint; gl_Position = vec4(Position, 1.0); }
                """), shader(FRAGMENT, """
                #version 150
                in vec4 tint;
                out vec4 color;
                void main() { color = tint; }
                """));
        paint(target, BLUE);
        GL30.glBindVertexArray(triangle);
        int tints = GL15.glGenBuffers();
        GL15.glBindBuffer(ARRAY, tints);
        GL15.glBufferData(ARRAY, new float[]{1, 0, 0, 1, 0, 1, 0, 1}, STATIC_DRAW);
        int tint = GL20.glGetAttribLocation(program, "Tint");
        int position = GL20.glGetAttribLocation(program, "Position");
        GL20.glEnableVertexAttribArray(tint);
        GL20.glVertexAttribPointer(tint, 4, 0x1406, false, 0, 0L);
        GL33.glVertexAttribDivisor(tint, 1);
        GL15.glBindBuffer(ARRAY, vertices);
        GL20.glEnableVertexAttribArray(position);
        GL20.glVertexAttribPointer(position, 3, 0x1406, false, 12, 0L);
        GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
        GL20.glUseProgram(program);
        GL31.glDrawArraysInstanced(4, 0, 3, 1);
        int first = pixel(2, 2);
        GL31.glDrawArraysInstanced(4, 0, 3, 2);
        int second = pixel(2, 2);
        GL33.glVertexAttribDivisor(tint, 0);
        GL20.glDisableVertexAttribArray(tint);
        GL15.glDeleteBuffers(tints);
        GL20.glDeleteProgram(program);
        fullscreen(STATIC_DRAW);
        expect(RED, first);
        expect(GREEN, second);
    }

    private static void indirect() {
        paint(target, BLUE);
        int commands = elements(0x8F3F, at -> GL15.glBufferData(at, new int[]{3, 1, 0, 0}, STATIC_DRAW));
        bindForDraw();
        GL40.glDrawArraysIndirect(4, 0L);
        int drawn = pixel(2, 2);
        GL15.glBindBuffer(0x8F3F, 0);
        GL15.glDeleteBuffers(commands);
        expect(RED, drawn);
    }

    private static void copyIntoMip() {
        int texture = texture(4, RED);
        paint(target, GREEN);
        GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
        GL11.glBindTexture(TEXTURE_2D, texture);
        GL11.glCopyTexSubImage2D(TEXTURE_2D, 1, 0, 0, 0, 0, 2, 2);
        expect(RED, texel(texture, 0, 0, 0));
        expect(GREEN, texel(texture, 1, 1, 1));
        GL11.glDeleteTextures(texture);
    }

    private static void renderbuffer() {
        int buffer = GL30.glGenRenderbuffers();
        GL30.glBindRenderbuffer(0x8D41, buffer);
        GL30.glRenderbufferStorage(0x8D41, 0x8058, SIZE, SIZE);
        int other = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(FRAMEBUFFER, other);
        GL30.glFramebufferRenderbuffer(FRAMEBUFFER, 0x8CE0, 0x8D41, buffer);
        GL11.glClearColor(0, 1, 0, 1);
        GL11.glClear(0x4000);
        GL11.glClearColor(0, 0, 0, 0);
        int[] value = new int[1];
        GL11.glReadPixels(1, 1, 1, 1, 0x1908, 0x1401, value);
        GL30.glDeleteFramebuffers(other);
        GL30.glDeleteRenderbuffers(buffer);
        expect(GREEN, value[0]);
    }

    private static void capabilities() {
        GL11.glEnable(0x0B90);
        boolean on = GL11.glIsEnabled(0x0B90);
        GL11.glDisable(0x0B90);
        if (!on || GL11.glIsEnabled(0x0B90)) {
            throw new AssertionError("glIsEnabled does not follow glEnable");
        }
    }

    private static void lateFallback() {
        int program = program(shader(VERTEX, CLIP_VERTEX), shader(FRAGMENT, """
                #version 150
                uniform float unused;
                uniform sampler2D other;
                uniform sampler2D src;
                uniform vec4 tint;
                out vec4 color;
                void main() {
                    float shared = texelFetch(src, ivec2(0), 0).r + texelFetch(other, ivec2(0), 0).r * 0.0;
                    color = tint * shared + vec4(unused);
                }
                """));
        int tint = GL20.glGetUniformLocation(program, "tint");
        int src = GL20.glGetUniformLocation(program, "src");
        GL20.glUseProgram(program);
        GL20.glUniform4f(tint, 0, 1, 0, 1);
        GL20.glUniform1i(src, 0);
        GL20.glUniform1i(GL20.glGetUniformLocation(program, "other"), 0);
        paint(target, BLUE);
        draw(program);
        expect(GREEN, pixel(2, 2));
        GL20.glUniform4f(tint, 1, 0, 0, 1);
        draw(program);
        expect(RED, pixel(2, 2));
        GL20.glUniform4f(GL20.glGetUniformLocation(program, "tint"), 0, 1, 0, 1);
        draw(program);
        expect(GREEN, pixel(2, 2));
        GL20.glDeleteProgram(program);
    }

    private static void awkwardSource() {
        int program = program(shader(VERTEX, CLIP_VERTEX), shader(FRAGMENT, """
                #version 150
                #define COUNT 2
                // first; second (unbalanced; {
                /* uniform vec4 gone; ( */
                uniform vec4 tints[COUNT]; // tail; (
                out vec4 color;
                void main() { color = tints[1]; }
                """));
        GL20.glUseProgram(program);
        GL20.glUniform4fv(GL20.glGetUniformLocation(program, "tints"), new float[]{1, 0, 0, 1, 0, 1, 0, 1});
        paint(target, BLUE);
        draw(program);
        expect(GREEN, pixel(2, 2));
        GL20.glDeleteProgram(program);
    }

    private static void expectFastPath(int program) {
        if (net.actinium.interop.ActiniumGLState.get().program(program).translated) {
            throw new AssertionError("needed the fallback converter");
        }
    }

    private static void uniformBlocks() {
        String vertex = """
                #version 330
                #define SLOTS 3
                in vec3 Position;
                layout(std140) uniform Placement { vec4 offsets[SLOTS]; };
                void main() { gl_Position = vec4(Position + offsets[2].xyz, 1.0); }
                """;
        String fragment = """
                #version 330
                uniform sampler2D src;
                uniform float strength;
                layout(std140) uniform Tint {
                    vec3 colour; // rgb; (
                    float alpha;
                    mat4 unused;
                } tint;
                layout(std140) uniform Placement { vec4 offsets[3]; };
                out vec4 color;
                void main() { color = vec4(tint.colour * strength * texelFetch(src, ivec2(0), 0).r, tint.alpha) + offsets[0]; }
                """;
        int buffer = GL15.glGenBuffers();
        for (int round = 0; round < 2; round++) {
            int program = program(shader(VERTEX, vertex), shader(FRAGMENT, fragment));
            expectFastPath(program);
            int tint = GL31.glGetUniformBlockIndex(program, "Tint");
            int placement = GL31.glGetUniformBlockIndex(program, "Placement");
            expectInts(new int[]{80, 48}, new int[]{GL31.glGetActiveUniformBlocki(program, tint, 0x8A40),
                    GL31.glGetActiveUniformBlocki(program, placement, 0x8A40)});
            float[] data = new float[128];
            data[1] = 1.0f;
            data[3] = 1.0f;
            data[64 + 8] = round == 0 ? 0.0f : 4.0f;
            GL15.glBindBuffer(0x8A11, buffer);
            GL15.glBufferData(0x8A11, data, DYNAMIC_DRAW);
            GL31.glUniformBlockBinding(program, tint, 4);
            GL31.glUniformBlockBinding(program, placement, 5);
            GL30.glBindBufferRange(0x8A11, 4, buffer, 0, 80);
            GL30.glBindBufferRange(0x8A11, 5, buffer, 256, 48);
            paint(target, BLUE);
            GL20.glUseProgram(program);
            GL20.glUniform1f(GL20.glGetUniformLocation(program, "strength"), 1.0f);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "src"), 0);
            draw(program);
            expect(round == 0 ? GREEN : BLUE, pixel(2, 2));
            GL20.glDeleteProgram(program);
        }
        GL30.glBindBufferBase(0x8A11, 4, 0);
        GL30.glBindBufferBase(0x8A11, 5, 0);
        GL15.glDeleteBuffers(buffer);
    }

    private static void constantArray() {
        int program = program(shader(VERTEX, CLIP_VERTEX), shader(FRAGMENT, """
                #version 150
                const int COUNT = 3;
                uniform vec4 tints[COUNT];
                out vec4 color;
                void main() { color = tints[COUNT - 1]; }
                """));
        expectFastPath(program);
        GL20.glUseProgram(program);
        GL20.glUniform4fv(GL20.glGetUniformLocation(program, "tints"), new float[]{1, 0, 0, 1, 1, 0, 0, 1, 0, 1, 0, 1});
        paint(target, BLUE);
        draw(program);
        expect(GREEN, pixel(2, 2));
        GL20.glDeleteProgram(program);
    }

    private static void expectValue(String what, long expected, long actual) {
        if (expected != actual) {
            throw new AssertionError(what + " is " + actual + ", expected " + expected);
        }
    }

    private static void occlusionQuery() {
        int query = GL15.glGenQueries();
        paint(target, BLUE);
        GL15.glBeginQuery(0x8914, query);
        draw(copyProgram);
        GL15.glEndQuery(0x8914);
        expectValue("full draw", SIZE * SIZE, GL33.glGetQueryObjecti64(query, 0x8866));
        GL15.glBeginQuery(0x8914, query);
        draw(copyProgram);
        expect(RED, pixel(2, 2));
        GL11.glEnable(0x0C11);
        GL11.glScissor(0, 0, SIZE, 4);
        draw(copyProgram);
        GL15.glEndQuery(0x8914);
        draw(copyProgram);
        expectValue("draws in two submissions", SIZE * SIZE + SIZE * 4, GL33.glGetQueryObjecti64(query, 0x8866));
        GL11.glScissor(0, 0, 0, 0);
        GL15.glBeginQuery(0x8C2F, query);
        draw(copyProgram);
        GL15.glEndQuery(0x8C2F);
        GL11.glDisable(0x0C11);
        expectValue("hidden draw", 0, GL15.glGetQueryObjecti(query, 0x8866));
        GL15.glDeleteQueries(query);
    }

    private static void queryPolling() {
        int query = GL15.glGenQueries();
        GL15.glBeginQuery(0x8C2F, query);
        draw(copyProgram);
        GL15.glEndQuery(0x8C2F);
        long deadline = System.nanoTime() + 1_000_000_000L;
        while (GL15.glGetQueryObjecti(query, 0x8867) == 0) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("the result never became available");
            }
        }
        expectValue("visible draw", 1, GL15.glGetQueryObjecti(query, 0x8866));
        GL15.glDeleteQueries(query);
    }

    private static void timerQueries() {
        int elapsed = GL15.glGenQueries();
        int before = GL15.glGenQueries();
        int after = GL15.glGenQueries();
        long clock = GL32.glGetInteger64(0x8E28);
        GL33.glQueryCounter(before, 0x8E28);
        GL15.glBeginQuery(0x88BF, elapsed);
        for (int i = 0; i < 50; i++) {
            draw(copyProgram);
        }
        GL15.glEndQuery(0x88BF);
        GL33.glQueryCounter(after, 0x8E28);
        long time = GL33.glGetQueryObjecti64(elapsed, 0x8866);
        long start = GL33.glGetQueryObjecti64(before, 0x8866);
        long span = GL33.glGetQueryObjecti64(after, 0x8866) - start;
        GL15.glDeleteQueries(new int[]{elapsed, before, after});
        if (time <= 0 || time > 1_000_000_000L || span < time || Math.abs(start - clock) > 1_000_000_000L) {
            throw new AssertionError("elapsed " + time + " ns, counters " + span + " ns apart, " + (start - clock) + " ns from the clock");
        }
    }

    private static void renderIntoMips() {
        int program = program(shader(VERTEX, CLIP_VERTEX), shader(FRAGMENT, """
                #version 150
                uniform sampler2D src;
                uniform int level;
                out vec4 color;
                void main() { color = texelFetch(src, ivec2(0), level).grba; }
                """));
        int texture = texture(8, RED);
        for (int level = 1; level < 4; level++) {
            GL11.glTexImage2D(TEXTURE_2D, level, 0x8058, 8 >> level, 8 >> level, 0, 0x1908, 0x1401, (ByteBuffer) null);
        }
        GL11.glTexParameteri(TEXTURE_2D, 0x813D, 0);
        int other = GL30.glGenFramebuffers();
        for (int level = 1; level < 3; level++) {
            GL30.glBindFramebuffer(FRAMEBUFFER, other);
            GL30.glFramebufferTexture2D(FRAMEBUFFER, 0x8CE0, TEXTURE_2D, texture, level);
            expectValue("framebuffer status", 0x8CD5, GL30.glCheckFramebufferStatus(FRAMEBUFFER));
            GL11.glViewport(0, 0, 8 >> level, 8 >> level);
            GL30.glBindVertexArray(triangle);
            GL20.glUseProgram(program);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "src"), 0);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "level"), level - 1);
            GL13.glActiveTexture(0x84C0);
            GL11.glBindTexture(TEXTURE_2D, texture);
            GL11.glTexParameteri(TEXTURE_2D, 0x813D, level - 1);
            GL11.glDrawArrays(4, 0, 3);
        }
        int[] value = new int[1];
        GL11.glReadPixels(1, 1, 1, 1, 0x1908, 0x1401, value);
        GL11.glBindTexture(TEXTURE_2D, texture);
        GL11.glTexParameteri(TEXTURE_2D, 0x813D, 3);
        expect(RED, value[0]);
        expect(RED, texel(texture, 7, 7, 0));
        expect(GREEN, texel(texture, 3, 3, 1));
        expect(RED, texel(texture, 1, 1, 2));
        GL30.glDeleteFramebuffers(other);
        GL11.glDeleteTextures(texture);
        GL20.glDeleteProgram(program);
    }

    private static void blitBetweenMips() {
        int texture = texture(4, GREEN);
        GL11.glTexImage2D(TEXTURE_2D, 1, 0x8058, 2, 2, 0, 0x1908, 0x1401, (ByteBuffer) null);
        int from = GL30.glGenFramebuffers();
        int to = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(0x8CA8, from);
        GL30.glFramebufferTexture2D(0x8CA8, 0x8CE0, TEXTURE_2D, texture, 0);
        GL30.glBindFramebuffer(0x8CA9, to);
        GL30.glFramebufferTexture2D(0x8CA9, 0x8CE0, TEXTURE_2D, texture, 1);
        GL30.glBlitFramebuffer(0, 0, 4, 4, 0, 0, 2, 2, 0x4000, 0x2601);
        expect(GREEN, texel(texture, 0, 0, 0));
        expect(GREEN, texel(texture, 1, 1, 1));
        GL30.glDeleteFramebuffers(new int[]{from, to});
        GL11.glDeleteTextures(texture);
    }

    private static int multisampleBuffer(int format, int attachment) {
        int buffer = GL30.glGenRenderbuffers();
        GL30.glBindRenderbuffer(0x8D41, buffer);
        GL30.glRenderbufferStorageMultisample(0x8D41, 4, format, SIZE, SIZE);
        GL30.glFramebufferRenderbuffer(FRAMEBUFFER, attachment, 0x8D41, buffer);
        if (GL30.glGetRenderbufferParameteri(0x8D41, 0x8CAB) < 4) {
            throw new AssertionError("only " + GL30.glGetRenderbufferParameteri(0x8D41, 0x8CAB) + " samples");
        }
        return buffer;
    }

    private static void multisample() {
        int other = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(FRAMEBUFFER, other);
        int buffer = multisampleBuffer(0x8058, 0x8CE0);
        paint(target, BLUE);
        float edge = 1.0f / SIZE;
        vertexData(-1, -1, 0, edge, -1, 0, -1, 1, 0, edge, -1, 0, edge, 1, 0, -1, 1, 0);
        bindForDraw();
        GL30.glBindFramebuffer(FRAMEBUFFER, other);
        GL11.glClearColor(0, 0, 0, 0);
        GL11.glClear(0x4000);
        GL11.glDrawArrays(4, 0, 6);
        GL30.glBindFramebuffer(0x8CA8, other);
        GL30.glBindFramebuffer(0x8CA9, framebuffer);
        GL30.glBlitFramebuffer(0, 0, SIZE, SIZE, 0, 0, SIZE, SIZE, 0x4000, 0x2600);
        int inside = pixel(2, SIZE / 2);
        int partial = pixel(SIZE / 2, SIZE / 2) & 0xFF;
        int outside = pixel(SIZE - 2, SIZE / 2);
        GL30.glDeleteFramebuffers(other);
        GL30.glDeleteRenderbuffers(buffer);
        fullscreen(STATIC_DRAW);
        expect(RED, inside);
        expect(0, outside);
        if (partial < 60 || partial > 200) {
            throw new AssertionError("edge pixel is " + partial + ", expected a blend");
        }
    }

    private static void multisampleDepth() {
        withDepth(() -> {
            int other = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(FRAMEBUFFER, other);
            int colour = multisampleBuffer(0x8058, 0x8CE0);
            int depth = multisampleBuffer(0x88F0, 0x821A);
            vertexData(-1, -1, 0.5f, 3, -1, 0.5f, -1, 3, 0.5f);
            bindForDraw();
            GL30.glBindFramebuffer(FRAMEBUFFER, other);
            GL11.glClear(0x4100);
            GL11.glEnable(0x0B71);
            GL11.glDepthFunc(0x0201);
            GL11.glDrawArrays(4, 0, 3);
            GL30.glBindFramebuffer(0x8CA8, other);
            GL30.glBindFramebuffer(0x8CA9, framebuffer);
            GL30.glBlitFramebuffer(0, 0, SIZE, SIZE, 0, 0, SIZE, SIZE, 0x100, 0x2600);
            GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
            float[] value = new float[1];
            GL11.glReadPixels(3, 3, 1, 1, 0x1902, 0x1406, value);
            GL30.glDeleteFramebuffers(other);
            GL30.glDeleteRenderbuffers(new int[]{colour, depth});
            fullscreen(STATIC_DRAW);
            if (Math.abs(value[0] - 0.75f) > 0.01f) {
                throw new AssertionError("resolved depth is " + value[0] + ", expected 0.75");
            }
        });
    }

    private static void readScreen() {
        com.mojang.blaze3d.platform.Window window = net.minecraft.client.Minecraft.getInstance().getWindow();
        GL30.glBindFramebuffer(FRAMEBUFFER, 0);
        GL11.glViewport(0, 0, window.getWidth(), window.getHeight());
        GL11.glClearColor(1, 0, 0, 1);
        GL11.glClear(0x4000);
        GL11.glEnable(0x0C11);
        GL11.glScissor(0, 0, 8, 8);
        GL11.glClearColor(0, 1, 0, 1);
        GL11.glClear(0x4000);
        GL11.glDisable(0x0C11);
        GL11.glClearColor(0, 0, 0, 0);
        int[] column = new int[4];
        GL11.glReadPixels(2, 6, 1, 4, 0x1908, 0x1401, column);
        expectInts(new int[]{GREEN, GREEN, RED, RED}, column);

        int copy = texture(4, BLUE);
        GL30.glBindFramebuffer(FRAMEBUFFER, 0);
        GL11.glCopyTexSubImage2D(TEXTURE_2D, 0, 0, 0, 2, 6, 4, 4);
        expect(GREEN, texel(copy, 1, 0, 0));
        expect(RED, texel(copy, 1, 3, 0));
        GL11.glDeleteTextures(copy);

        paint(target, BLUE);
        GL30.glBindFramebuffer(0x8CA8, 0);
        GL30.glBindFramebuffer(0x8CA9, framebuffer);
        GL30.glBlitFramebuffer(0, 0, SIZE, SIZE, 0, 0, SIZE, SIZE, 0x4000, 0x2600);
        expect(GREEN, pixel(3, 3));
        expect(RED, pixel(3, SIZE - 3));
    }

    private static void divisorTwo() {
        int program = program(shader(VERTEX, """
                #version 150
                in vec3 Position;
                in vec4 Tint;
                out vec4 tint;
                void main() { tint = Tint; gl_Position = vec4(Position, 1.0); }
                """), shader(FRAGMENT, """
                #version 150
                in vec4 tint;
                out vec4 color;
                void main() { color = tint; }
                """));
        GL30.glBindVertexArray(triangle);
        int tints = GL15.glGenBuffers();
        GL15.glBindBuffer(ARRAY, tints);
        GL15.glBufferData(ARRAY, new float[]{1, 0, 0, 1, 0, 1, 0, 1, 0, 0, 1, 1, 0, 0, 1, 1}, STATIC_DRAW);
        int tint = GL20.glGetAttribLocation(program, "Tint");
        int position = GL20.glGetAttribLocation(program, "Position");
        GL20.glEnableVertexAttribArray(tint);
        GL20.glVertexAttribPointer(tint, 4, 0x1406, false, 0, 0L);
        GL33.glVertexAttribDivisor(tint, 2);
        GL15.glBindBuffer(ARRAY, vertices);
        GL20.glEnableVertexAttribArray(position);
        GL20.glVertexAttribPointer(position, 3, 0x1406, false, 12, 0L);
        GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
        GL20.glUseProgram(program);
        GL31.glDrawArraysInstanced(4, 0, 3, 2);
        int second = pixel(2, 2);
        GL31.glDrawArraysInstanced(4, 0, 3, 4);
        int fourth = pixel(2, 2);
        GL33.glVertexAttribDivisor(tint, 0);
        GL20.glDisableVertexAttribArray(tint);
        GL15.glDeleteBuffers(tints);
        GL20.glDeleteProgram(program);
        fullscreen(STATIC_DRAW);
        expect(RED, second);
        expect(GREEN, fourth);
    }

    private static int shader(int type, String text) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, text);
        GL20.glCompileShader(shader);
        return shader;
    }

    private static int program(int... shaders) {
        int program = GL20.glCreateProgram();
        for (int shader : shaders) {
            GL20.glAttachShader(program, shader);
        }
        GL20.glLinkProgram(program);
        if (GL20.glGetProgrami(program, 0x8B82) == 0) {
            throw new IllegalStateException(GL20.glGetProgramInfoLog(program));
        }
        return program;
    }

    private static void fullscreen(int usage) {
        if (vertices != 0) {
            GL15.glDeleteBuffers(vertices);
        }
        vertices = GL15.glGenBuffers();
        GL30.glBindVertexArray(triangle);
        GL15.glBindBuffer(ARRAY, vertices);
        GL15.glBufferData(ARRAY, new float[]{-1, -1, 0, 3, -1, 0, -1, 3, 0}, usage);
        int position = GL20.glGetAttribLocation(copyProgram, "Position");
        GL20.glEnableVertexAttribArray(position);
        GL20.glVertexAttribPointer(position, 3, 0x1406, false, 12, 0L);
    }

    private static void draw(int program) {
        GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
        GL11.glViewport(0, 0, SIZE, SIZE);
        GL30.glBindVertexArray(triangle);
        GL20.glUseProgram(program);
        GL13.glActiveTexture(0x84C0);
        GL11.glBindTexture(TEXTURE_2D, source);
        if (program == copyProgram) {
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "src"), 0);
        }
        GL11.glDrawArrays(4, 0, 3);
    }

    private static int texture(int size, int colour) {
        int texture = GL11.glGenTextures();
        GL13.glActiveTexture(0x84C0);
        GL11.glBindTexture(TEXTURE_2D, texture);
        GL11.glTexParameteri(TEXTURE_2D, 0x2801, 0x2700);
        GL11.glTexParameteri(TEXTURE_2D, 0x2800, 0x2600);
        GL11.glTexImage2D(TEXTURE_2D, 0, 0x8058, size, size, 0, 0x1908, 0x1401, (ByteBuffer) null);
        upload(texture, 0, size, colour);
        return texture;
    }

    private static void paint(int texture, int colour) {
        upload(texture, 0, SIZE, colour);
    }

    private static void upload(int texture, int level, int size, int colour) {
        ByteBuffer pixels = MemoryUtil.memAlloc(size * size * 4);
        try {
            for (int i = 0; i < size * size; i++) {
                pixels.putInt(i * 4, colour);
            }
            GL11.glPixelStorei(0x0CF2, 0);
            GL11.glPixelStorei(0x0CF3, 0);
            GL11.glPixelStorei(0x0CF4, 0);
            GL13.glActiveTexture(0x84C0);
            GL11.glBindTexture(TEXTURE_2D, texture);
            GL11.glTexSubImage2D(TEXTURE_2D, level, 0, 0, size, size, 0x1908, 0x1401, pixels);
        } finally {
            MemoryUtil.memFree(pixels);
        }
    }

    private static int texel(int texture, int x, int y, int level) {
        GL15.glBindBuffer(STORAGE, results);
        GL15.glBufferData(STORAGE, new int[4], 0x88EA);
        GL30.glBindBufferBase(STORAGE, 3, results);
        GL20.glUseProgram(reader);
        GL13.glActiveTexture(0x84C0);
        GL11.glBindTexture(TEXTURE_2D, texture);
        GL20.glUniform1i(GL20.glGetUniformLocation(reader, "tex"), 0);
        GL20.glUniform3i(GL20.glGetUniformLocation(reader, "at"), x, y, level);
        GL43.glDispatchCompute(1, 1, 1);
        GL42.glMemoryBarrier(0x2000);
        GL20.glUseProgram(0);
        int[] value = ints(STORAGE);
        return value[0] | value[1] << 8 | value[2] << 16 | value[3] << 24;
    }

    private static int[] ints(int binding) {
        int[] values = new int[4];
        GL15.glGetBufferSubData(binding, 0, values);
        return values;
    }

    private static void expect(int colour, int actual) {
        if (colour != actual) {
            throw new AssertionError(String.format("got ABGR %08x, expected %08x", actual, colour));
        }
    }

    private static void expectInts(int[] expected, int[] actual) {
        if (!Arrays.equals(expected, actual)) {
            throw new AssertionError("got " + Arrays.toString(actual) + ", expected " + Arrays.toString(expected));
        }
    }
}
