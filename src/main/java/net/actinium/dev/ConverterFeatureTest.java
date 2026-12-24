package net.actinium.dev;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static net.actinium.dev.ConverterSelfTest.*;

final class ConverterFeatureTest {
    private static final int GEOMETRY = 0x8DD9;
    private static final int TEXTURE_3D = 0x806F;
    private static final int TEXTURE_ARRAY = 0x8C1A;
    private static final int CUBE_MAP = 0x8513;
    private static final int CUBE_FACE = 0x8515;
    private static final int FEEDBACK_BUFFER = 0x8C8E;
    private static final int READ_FRAMEBUFFER = 0x8CA8;
    private static final int DRAW_FRAMEBUFFER = 0x8CA9;
    private static final int RESULT = 0x8866;
    private static final float[] TWO_TRIANGLES = {-1, -1, 0, -0.5f, -1, 0, -1, 1, 0, 0.5f, -1, 0, 1, -1, 0, 1, 1, 0};

    private ConverterFeatureTest() {
    }

    static void runAll() {
        run("custom restart index", ConverterFeatureTest::customRestart);
        run("restart inside quads and loops", ConverterFeatureTest::restartQuads);
        run("indirect quads with byte indices", ConverterFeatureTest::indirectQuads);
        run("indirect line loop", ConverterFeatureTest::indirectLoop);
        run("clear with masked channels", ConverterFeatureTest::maskedClear);
        run("clear with a partial stencil mask", ConverterFeatureTest::maskedStencilClear);
        run("multisample blit between formats", ConverterFeatureTest::multisampleFormats);
        run("blit into a multisample framebuffer", ConverterFeatureTest::blitIntoMultisample);
        run("moved multisample depth", ConverterFeatureTest::movedDepth);
        run("array texture readback", () -> layeredReadback(TEXTURE_ARRAY));
        run("3D texture readback", () -> layeredReadback(TEXTURE_3D));
        run("cube face readback", ConverterFeatureTest::cubeReadback);
        run("integer texture readback", ConverterFeatureTest::integerReadback);
        run("copy between array, 3D and plain textures", ConverterFeatureTest::copyLayers);
        run("copy a framebuffer into layers", ConverterFeatureTest::copyIntoLayers);
        run("blit into every draw buffer", ConverterFeatureTest::blitDrawBuffers);
        run("conditional rendering", ConverterFeatureTest::conditional);
        run("primitives generated", ConverterFeatureTest::primitivesGenerated);
        run("transform feedback", ConverterFeatureTest::feedback);
        run("separate transform feedback with pause", ConverterFeatureTest::separateFeedback);
        run("draw transform feedback", ConverterFeatureTest::drawFeedback);
        run("geometry shader transform feedback", ConverterFeatureTest::geometryFeedback);
        run("stencil through a multisample framebuffer", ConverterFeatureTest::multisampleStencil);
        run("draw transform feedback as quads and loops", ConverterFeatureTest::drawFeedbackQuads);
        run("vertex streams", ConverterFeatureTest::vertexStreams);
        run("copy between 1D and 2D textures", ConverterFeatureTest::copyLines);
        run("copy unsized depth into an array", ConverterFeatureTest::copyDepthLayer);
        run("errors for impossible copies", ConverterFeatureTest::copyErrors);
    }

    private static void drawShorts(int mode, int restart, short... indices) {
        int buffer = elements(0x8893, at -> GL15.glBufferData(at, indices, STATIC_DRAW));
        bindForDraw();
        GL11.glEnable(0x8F9D);
        GL31.glPrimitiveRestartIndex(restart);
        GL11.glDrawElements(mode, indices.length, 0x1403, 0L);
        GL11.glDisable(0x8F9D);
        GL15.glDeleteBuffers(buffer);
    }

    private static void customRestart() {
        paint(target, BLUE);
        vertexData(TWO_TRIANGLES);
        drawShorts(5, 100, (short) 0, (short) 1, (short) 2, (short) 100, (short) 3, (short) 4, (short) 5);
        int left = pixel(0, 1);
        int middle = pixel(SIZE / 2, 1);
        int right = pixel(SIZE - 1, 1);
        fullscreen(STATIC_DRAW);
        expect(RED, left);
        expect(BLUE, middle);
        expect(RED, right);
    }

    private static void restartQuads() {
        paint(target, BLUE);
        vertexData(-1, -1, 0, -0.5f, -1, 0, -0.5f, 1, 0, -1, 1, 0, 0.5f, -1, 0, 1, -1, 0, 1, 1, 0, 0.5f, 1, 0);
        drawShorts(7, 0xFFFF, (short) 0, (short) 1, (short) -1, (short) 0, (short) 1, (short) 2, (short) 3, (short) -1,
                (short) 4, (short) 5, (short) 6, (short) 7);
        int left = pixel(1, SIZE - 2);
        int middle = pixel(SIZE / 2, SIZE / 2);
        int right = pixel(SIZE - 2, SIZE - 2);
        paint(target, BLUE);
        float edge = 1.0f - 1.0f / SIZE;
        vertexData(-edge, -edge, 0, -0.5f, -edge, 0, -edge, edge, 0, 0.5f, -edge, 0, edge, -edge, 0, edge, edge, 0);
        drawShorts(2, 50, (short) 0, (short) 1, (short) 2, (short) 50, (short) 3, (short) 4, (short) 5);
        int closing = pixel(0, SIZE / 2);
        int between = pixel(SIZE / 2, 0);
        fullscreen(STATIC_DRAW);
        expect(RED, left);
        expect(BLUE, middle);
        expect(RED, right);
        expect(RED, closing);
        expect(BLUE, between);
    }

    private static void indirectQuads() {
        paint(target, BLUE);
        vertexData(9, 9, 0, -1, -1, 0, 1, -1, 0, 1, 1, 0, -1, 1, 0);
        ByteBuffer data = MemoryUtil.memAlloc(5).put(0, (byte) 9).put(1, (byte) 0).put(2, (byte) 1).put(3, (byte) 2).put(4, (byte) 3);
        int indices = elements(0x8893, at -> GL15.glBufferData(at, data, STATIC_DRAW));
        MemoryUtil.memFree(data);
        int commands = elements(0x8F3F, at -> GL15.glBufferData(at, new int[]{0, 0, 0, 0, 0, 4, 1, 1, 1, 0}, STATIC_DRAW));
        bindForDraw();
        GL43.glMultiDrawElementsIndirect(7, 0x1401, 0L, 2, 0);
        int low = pixel(SIZE - 2, 1);
        int high = pixel(1, SIZE - 2);
        GL15.glBindBuffer(0x8F3F, 0);
        GL15.glDeleteBuffers(new int[]{indices, commands});
        fullscreen(STATIC_DRAW);
        expect(RED, low);
        expect(RED, high);
    }

    private static void indirectLoop() {
        paint(target, BLUE);
        float edge = 1.0f - 1.0f / SIZE;
        vertexData(-edge, -edge, 0, edge, -edge, 0, edge, edge, 0, -edge, edge, 0);
        int commands = elements(0x8F3F, at -> GL15.glBufferData(at, new int[]{4, 1, 0, 0}, STATIC_DRAW));
        bindForDraw();
        GL40.glDrawArraysIndirect(2, 0L);
        int closing = pixel(0, SIZE / 2);
        GL15.glBindBuffer(0x8F3F, 0);
        GL15.glDeleteBuffers(commands);
        fullscreen(STATIC_DRAW);
        expect(RED, closing);
    }

    private static void maskedClear() {
        paint(target, BLUE);
        int query = GL15.glGenQueries();
        GL15.glBeginQuery(0x8914, query);
        draw(copyProgram);
        GL11.glClearColor(0, 1, 1, 0);
        GL11.glColorMask(false, true, false, false);
        GL11.glEnable(0x0C11);
        GL11.glScissor(0, 0, SIZE, 4);
        GL11.glClear(0x4000);
        GL11.glDisable(0x0C11);
        GL11.glColorMask(true, true, true, true);
        GL11.glClearColor(0, 0, 0, 0);
        GL15.glEndQuery(0x8914);
        long samples = GL33.glGetQueryObjecti64(query, RESULT);
        GL15.glDeleteQueries(query);
        expect(0xFF00FFFF, pixel(3, 3));
        expect(RED, pixel(3, 4));
        expectValue("samples counted around the clear", SIZE * SIZE, samples);
    }

    private static void maskedStencilClear() {
        withDepth(() -> {
            paint(target, BLUE);
            GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
            GL11.glClearStencil(0x50);
            GL11.glClear(0x400);
            GL11.glStencilMask(0x0F);
            GL11.glClearStencil(0xFF);
            GL11.glClear(0x400);
            GL11.glStencilMask(0xFF);
            GL11.glClearStencil(0);
            GL11.glEnable(0x0B90);
            GL11.glStencilOp(0x1E00, 0x1E00, 0x1E00);
            GL11.glStencilFunc(0x0202, 0x5F, 0xFF);
            draw(copyProgram);
            GL11.glDisable(0x0B90);
            expect(RED, pixel(2, 2));
        });
    }

    private static void blit(int from, int to, int fromX, int toX, int width, int mask) {
        GL30.glBindFramebuffer(READ_FRAMEBUFFER, from);
        GL30.glBindFramebuffer(DRAW_FRAMEBUFFER, to);
        GL30.glBlitFramebuffer(fromX, 0, fromX + width, SIZE, toX, 0, toX + width, SIZE, mask, 0x2600);
    }

    private static void multisampleFormats() {
        paint(target, BLUE);
        int other = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(FRAMEBUFFER, other);
        int buffer = multisampleBuffer(0x881A, 0x8CE0);
        GL11.glClearColor(0, 1, 0, 1);
        GL11.glClear(0x4000);
        GL11.glClearColor(0, 0, 0, 0);
        blit(other, framebuffer, 0, 4, 8, 0x4000);
        GL30.glDeleteFramebuffers(other);
        GL30.glDeleteRenderbuffers(buffer);
        expect(BLUE, pixel(3, 3));
        expect(GREEN, pixel(4, 3));
        expect(GREEN, pixel(11, 3));
        expect(BLUE, pixel(12, 3));
    }

    private static void blitIntoMultisample() {
        int other = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(FRAMEBUFFER, other);
        int buffer = multisampleBuffer(0x8058, 0x8CE0);
        GL11.glClearColor(0, 1, 0, 1);
        GL11.glClear(0x4000);
        GL11.glClearColor(0, 0, 0, 0);
        paint(target, RED);
        blit(framebuffer, other, 0, 8, 8, 0x4000);
        paint(target, BLUE);
        blit(other, framebuffer, 0, 0, SIZE, 0x4000);
        GL30.glDeleteFramebuffers(other);
        GL30.glDeleteRenderbuffers(buffer);
        expect(GREEN, pixel(7, 5));
        expect(RED, pixel(8, 5));
    }

    private static void movedDepth() {
        withDepth(() -> {
            int other = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(FRAMEBUFFER, other);
            int buffer = multisampleBuffer(0x88F0, 0x821A);
            GL11.glDrawBuffer(0);
            GL11.glClearDepth(0.25);
            GL11.glClear(0x100);
            GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
            GL11.glClearDepth(1.0);
            GL11.glClear(0x500);
            blit(other, framebuffer, 0, 8, 8, 0x100);
            GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
            float[] value = new float[2];
            GL11.glReadPixels(7, 3, 2, 1, 0x1902, 0x1406, value);
            blit(framebuffer, other, 0, 0, SIZE, 0x100);
            GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
            GL11.glClear(0x100);
            blit(other, framebuffer, 0, 0, SIZE, 0x100);
            GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
            float[] returned = new float[2];
            GL11.glReadPixels(7, 3, 2, 1, 0x1902, 0x1406, returned);
            GL30.glDeleteFramebuffers(other);
            GL30.glDeleteRenderbuffers(buffer);
            if (Math.abs(value[0] - 1.0f) > 0.01f || Math.abs(value[1] - 0.25f) > 0.01f) {
                throw new AssertionError("depth is " + Arrays.toString(value) + ", expected [1.0, 0.25]");
            }
            if (Math.abs(returned[0] - 1.0f) > 0.01f || Math.abs(returned[1] - 0.25f) > 0.01f) {
                throw new AssertionError("depth through a multisample buffer is " + Arrays.toString(returned) + ", expected [1.0, 0.25]");
            }
        });
    }

    private static int layered(int type, int size, int... colours) {
        int texture = GL11.glGenTextures();
        GL11.glBindTexture(type, texture);
        GL12.glTexImage3D(type, 0, 0x8058, size, size, colours.length, 0, 0x1908, 0x1401, (ByteBuffer) null);
        for (int layer = 0; layer < colours.length; layer++) {
            int[] pixels = new int[size * size];
            Arrays.fill(pixels, colours[layer]);
            GL12.glTexSubImage3D(type, 0, 0, 0, layer, size, size, 1, 0x1908, 0x1401, pixels);
        }
        return texture;
    }

    private static int[] layers(int type, int texture) {
        int[] pixels = new int[3 * 4];
        GL11.glBindTexture(type, texture);
        GL11.glGetTexImage(type, 0, 0x1908, 0x1401, pixels);
        return new int[]{pixels[0], pixels[5], pixels[11]};
    }

    private static void layeredReadback(int type) {
        int texture = layered(type, 2, RED, GREEN, BLUE);
        expectValue("width", 2, GL11.glGetTexLevelParameteri(type, 0, 0x1000));
        expectValue("depth", 3, GL11.glGetTexLevelParameteri(type, 0, 0x8071));
        int[] read = layers(type, texture);
        GL11.glDeleteTextures(texture);
        expectInts(new int[]{RED, GREEN, BLUE}, read);
    }

    private static void cubeReadback() {
        int texture = GL11.glGenTextures();
        GL11.glBindTexture(CUBE_MAP, texture);
        int[] colours = {RED, GREEN, BLUE, WHITE, RED, GREEN};
        for (int face = 0; face < 6; face++) {
            GL11.glTexImage2D(CUBE_FACE + face, 0, 0x8058, 1, 1, 0, 0x1908, 0x1401, new int[]{colours[face]});
        }
        int[] read = new int[6];
        for (int face = 0; face < 6; face++) {
            int[] value = new int[1];
            GL11.glGetTexImage(CUBE_FACE + face, 0, 0x1908, 0x1401, value);
            read[face] = value[0];
        }
        GL11.glDeleteTextures(texture);
        expectInts(colours, read);
    }

    private static void integerReadback() {
        int texture = GL11.glGenTextures();
        GL11.glBindTexture(TEXTURE_2D, texture);
        GL11.glTexParameteri(TEXTURE_2D, 0x2801, 0x2600);
        GL11.glTexImage2D(TEXTURE_2D, 0, 0x823B, 2, 1, 0, 0x8228, 0x1404, new int[]{-5, 70000, 12, -300});
        int[] values = new int[4];
        GL11.glGetTexImage(TEXTURE_2D, 0, 0x8228, 0x1404, values);
        expectInts(new int[]{-5, 70000, 12, -300}, values);
        short[] narrow = new short[8];
        GL11.glGetTexImage(TEXTURE_2D, 0, 0x8D99, 0x1402, narrow);
        expectInts(new int[]{-5, 32767, 0, 1}, new int[]{narrow[0], narrow[1], narrow[2], narrow[3]});

        int other = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(FRAMEBUFFER, other);
        GL30.glFramebufferTexture2D(FRAMEBUFFER, 0x8CE0, TEXTURE_2D, texture, 0);
        GL30.glClearBufferiv(0x1800, 0, new int[]{-9, 44, 0, 0});
        GL11.glColorMask(true, false, false, false);
        GL30.glClearBufferiv(0x1800, 0, new int[]{31, 45, 0, 0});
        GL11.glColorMask(true, true, true, true);
        int[] pair = new int[2];
        GL11.glReadPixels(1, 0, 1, 1, 0x8228, 0x1404, pair);
        GL30.glDeleteFramebuffers(other);
        GL11.glDeleteTextures(texture);
        expectInts(new int[]{31, 44}, pair);
    }

    private static void copyLayers() {
        int array = layered(TEXTURE_ARRAY, 2, RED, GREEN, BLUE);
        int volume = layered(TEXTURE_3D, 2, WHITE, WHITE, WHITE);
        int plain = texture(2, WHITE);
        GL43.glCopyImageSubData(array, TEXTURE_ARRAY, 0, 0, 0, 1, plain, TEXTURE_2D, 0, 0, 0, 0, 2, 2, 1);
        expect(GREEN, texel(plain, 1, 1, 0));
        GL43.glCopyImageSubData(array, TEXTURE_ARRAY, 0, 0, 0, 0, volume, TEXTURE_3D, 0, 0, 0, 1, 2, 2, 2);
        expectInts(new int[]{WHITE, RED, GREEN}, layers(TEXTURE_3D, volume));
        GL43.glCopyImageSubData(plain, TEXTURE_2D, 0, 0, 0, 0, array, TEXTURE_ARRAY, 0, 0, 0, 2, 2, 2, 1);
        expectInts(new int[]{RED, GREEN, GREEN}, layers(TEXTURE_ARRAY, array));

        int integers = GL11.glGenTextures();
        GL11.glBindTexture(TEXTURE_2D, integers);
        GL11.glTexImage2D(TEXTURE_2D, 0, 0x8236, 2, 2, 0, 0x8D94, 0x1405, new int[4]);
        GL43.glCopyImageSubData(plain, TEXTURE_2D, 0, 0, 0, 0, integers, TEXTURE_2D, 0, 0, 0, 0, 2, 2, 1);
        int[] raw = new int[4];
        GL11.glBindTexture(TEXTURE_2D, integers);
        GL11.glGetTexImage(TEXTURE_2D, 0, 0x8D94, 0x1405, raw);
        GL11.glDeleteTextures(new int[]{array, volume, plain, integers});
        expectInts(new int[]{GREEN, GREEN, GREEN, GREEN}, raw);
    }

    private static void copyIntoLayers() {
        paint(target, GREEN);
        for (int type : new int[]{TEXTURE_ARRAY, TEXTURE_3D}) {
            int texture = layered(type, 2, RED, RED, RED);
            GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
            GL12.glCopyTexSubImage3D(type, 0, 0, 0, 1, 4, 4, 2, 2);
            int[] read = layers(type, texture);
            GL11.glDeleteTextures(texture);
            expectInts(new int[]{RED, GREEN, RED}, read);
        }
        int cube = GL11.glGenTextures();
        GL11.glBindTexture(CUBE_MAP, cube);
        for (int face = 0; face < 6; face++) {
            GL11.glTexImage2D(CUBE_FACE + face, 0, 0x8058, 1, 1, 0, 0x1908, 0x1401, new int[]{RED});
        }
        GL11.glCopyTexSubImage2D(CUBE_FACE + 3, 0, 0, 0, 2, 2, 1, 1);
        int[] first = new int[1];
        int[] copied = new int[1];
        GL11.glGetTexImage(CUBE_FACE, 0, 0x1908, 0x1401, first);
        GL11.glGetTexImage(CUBE_FACE + 3, 0, 0x1908, 0x1401, copied);
        GL11.glDeleteTextures(cube);
        expect(RED, first[0]);
        expect(GREEN, copied[0]);
    }

    private static void blitDrawBuffers() {
        int[] textures = {texture(SIZE, WHITE), texture(SIZE, WHITE), texture(SIZE, RED), texture(SIZE, GREEN)};
        int to = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(FRAMEBUFFER, to);
        GL30.glFramebufferTexture2D(FRAMEBUFFER, 0x8CE0, TEXTURE_2D, textures[0], 0);
        GL30.glFramebufferTexture2D(FRAMEBUFFER, 0x8CE1, TEXTURE_2D, textures[1], 0);
        GL20.glDrawBuffers(new int[]{0x8CE0, 0x8CE1});
        int from = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(FRAMEBUFFER, from);
        GL30.glFramebufferTexture2D(FRAMEBUFFER, 0x8CE0, TEXTURE_2D, textures[2], 0);
        GL30.glFramebufferTexture2D(FRAMEBUFFER, 0x8CE1, TEXTURE_2D, textures[3], 0);
        GL11.glReadBuffer(0x8CE1);
        blit(from, to, 0, 0, SIZE, 0x4000);
        int first = texel(textures[0], 3, 3, 0);
        int second = texel(textures[1], 3, 3, 0);
        GL30.glDeleteFramebuffers(new int[]{from, to});
        GL11.glDeleteTextures(textures);
        expect(GREEN, first);
        expect(GREEN, second);
    }

    private static int conditionalDraw(int query, int mode) {
        GL30.glBeginConditionalRender(query, mode);
        draw(copyProgram);
        GL30.glEndConditionalRender();
        return pixel(2, 2);
    }

    private static void conditional() {
        int query = GL15.glGenQueries();
        for (boolean visible : new boolean[]{false, true}) {
            for (boolean settled : new boolean[]{false, true}) {
                for (boolean inverted : new boolean[]{false, true}) {
                    paint(target, BLUE);
                    draw(copyProgram);
                    paint(target, BLUE);
                    GL11.glEnable(0x0C11);
                    GL11.glScissor(0, 0, visible ? 1 : 0, 1);
                    GL15.glBeginQuery(0x8C2F, query);
                    draw(copyProgram);
                    GL15.glEndQuery(0x8C2F);
                    GL11.glDisable(0x0C11);
                    if (settled) {
                        GL15.glGetQueryObjecti(query, RESULT);
                    }
                    int drawn = conditionalDraw(query, inverted ? 0x8E17 : 0x8E13);
                    if (drawn != (visible != inverted ? RED : BLUE)) {
                        throw new AssertionError(String.format("visible %s, settled %s, inverted %s gave %08x", visible, settled, inverted, drawn));
                    }
                }
            }
        }
        GL15.glDeleteQueries(query);
        paint(target, BLUE);
        draw(copyProgram);
        expect(RED, pixel(2, 2));
    }

    private static void primitivesGenerated() {
        int query = GL15.glGenQueries();
        vertexData(TWO_TRIANGLES);
        bindForDraw();
        GL15.glBeginQuery(0x8C87, query);
        GL11.glDrawArrays(4, 0, 6);
        GL11.glDrawArrays(4, 0, 3);
        GL15.glEndQuery(0x8C87);
        long drawn = GL33.glGetQueryObjecti64(query, RESULT);
        GL11.glEnable(0x8C89);
        GL15.glBeginQuery(0x8C87, query);
        GL11.glDrawArrays(4, 0, 6);
        GL15.glEndQuery(0x8C87);
        GL11.glDisable(0x8C89);
        long discarded = GL33.glGetQueryObjecti64(query, RESULT);
        GL15.glDeleteQueries(query);
        fullscreen(STATIC_DRAW);
        expectValue("primitives", 3, drawn);
        expectValue("primitives without rasterizing", 2, discarded);
    }

    private static final String CAPTURE_VERTEX = """
            #version 150
            in vec3 Position;
            out vec2 doubled;
            flat out int number;
            void main() {
                doubled = Position.xy * 2.0;
                number = gl_VertexID + 10;
                gl_Position = vec4(Position.xy, 0.5, 1.0);
            }
            """;

    private static int captureProgram(String[] varyings, int mode, int... shaders) {
        int program = GL20.glCreateProgram();
        for (int shader : shaders) {
            GL20.glAttachShader(program, shader);
        }
        GL20.glBindAttribLocation(program, GL20.glGetAttribLocation(copyProgram, "Position"), "Position");
        GL30.glTransformFeedbackVaryings(program, varyings, mode);
        GL20.glLinkProgram(program);
        if (GL20.glGetProgrami(program, 0x8B82) == 0) {
            throw new AssertionError(GL20.glGetProgramInfoLog(program));
        }
        return program;
    }

    private static int feedbackBuffer(int index, int floats) {
        int buffer = GL15.glGenBuffers();
        GL15.glBindBuffer(FEEDBACK_BUFFER, buffer);
        float[] empty = new float[floats];
        Arrays.fill(empty, -7.0f);
        GL15.glBufferData(FEEDBACK_BUFFER, empty, 0x88E9);
        GL30.glBindBufferBase(FEEDBACK_BUFFER, index, buffer);
        return buffer;
    }

    private static float[] floats(int buffer, int count) {
        float[] values = new float[count];
        GL15.glBindBuffer(FEEDBACK_BUFFER, buffer);
        GL15.glGetBufferSubData(FEEDBACK_BUFFER, 0L, values);
        return values;
    }

    private static void expectFloats(float[] expected, float... actual) {
        if (!Arrays.equals(expected, actual)) {
            throw new AssertionError("captured " + Arrays.toString(actual) + ", expected " + Arrays.toString(expected));
        }
    }

    private static void feedback() {
        int program = captureProgram(new String[]{"gl_Position", "doubled", "number"}, 0x8C8C, shader(VERTEX, CAPTURE_VERTEX));
        int buffer = feedbackBuffer(0, 7 * 4);
        int query = GL15.glGenQueries();
        paint(target, BLUE);
        bindForDraw();
        GL20.glUseProgram(program);
        GL11.glEnable(0x8C89);
        GL15.glBeginQuery(0x8C88, query);
        GL30.glBeginTransformFeedback(4);
        GL11.glDrawArrays(4, 0, 3);
        GL30.glEndTransformFeedback();
        GL15.glEndQuery(0x8C88);
        GL11.glDisable(0x8C89);
        float[] values = floats(buffer, 28);
        long written = GL33.glGetQueryObjecti64(query, RESULT);
        GL15.glDeleteQueries(query);
        GL15.glDeleteBuffers(buffer);
        GL20.glDeleteProgram(program);
        expectFloats(new float[]{3, -1, 0.5f, 1, 6, -2}, Arrays.copyOfRange(values, 7, 13));
        expectValue("captured integer", 11, Float.floatToRawIntBits(values[13]));
        expectFloats(new float[]{-7, -7}, values[21], values[27]);
        expectValue("primitives written", 1, written);
        expect(BLUE, pixel(2, 2));
    }

    private static void separateFeedback() {
        int program = captureProgram(new String[]{"gl_Position", "doubled"}, 0x8C8D, shader(VERTEX, CAPTURE_VERTEX),
                shader(FRAGMENT, "#version 150\nin vec2 doubled;\nout vec4 color;\nvoid main() { color = vec4(0.0, 1.0, 0.0, 1.0); }\n"));
        int positions = feedbackBuffer(0, 4 * 6);
        int doubles = feedbackBuffer(1, 2 * 6);
        paint(target, BLUE);
        bindForDraw();
        GL20.glUseProgram(program);
        GL30.glBeginTransformFeedback(4);
        GL11.glDrawArrays(4, 0, 3);
        GL40.glPauseTransformFeedback();
        bindForDraw();
        GL11.glDrawArrays(4, 0, 3);
        int between = pixel(2, 2);
        GL20.glUseProgram(program);
        GL40.glResumeTransformFeedback();
        GL11.glEnable(0x0BE2);
        GL14.glBlendFuncSeparate(1, 0, 1, 0);
        GL11.glDrawArrays(4, 0, 3);
        GL11.glDisable(0x0BE2);
        GL30.glEndTransformFeedback();
        int drawn = pixel(2, 2);
        float[] first = floats(positions, 24);
        float[] second = floats(doubles, 12);
        GL30.glBindBufferBase(FEEDBACK_BUFFER, 1, 0);
        GL15.glDeleteBuffers(new int[]{positions, doubles});
        GL20.glDeleteProgram(program);
        expect(RED, between);
        expect(GREEN, drawn);
        expectFloats(new float[]{-2, -2, 6, -2, -2, 6, -2, -2, 6, -2, -2, 6}, second);
        expectFloats(new float[]{3, -1, 0.5f, 1}, Arrays.copyOfRange(first, 16, 20));
    }

    private static void drawFeedback() {
        int program = captureProgram(new String[]{"gl_Position"}, 0x8C8C, shader(VERTEX, CAPTURE_VERTEX));
        int feedback = GL40.glGenTransformFeedbacks();
        GL40.glBindTransformFeedback(0x8E22, feedback);
        int buffer = feedbackBuffer(0, 4 * 6);
        bindForDraw();
        GL20.glUseProgram(program);
        GL11.glEnable(0x8C89);
        GL30.glBeginTransformFeedback(4);
        GL11.glDrawArrays(4, 0, 3);
        GL30.glEndTransformFeedback();
        GL11.glDisable(0x8C89);
        GL40.glBindTransformFeedback(0x8E22, 0);

        paint(target, BLUE);
        int position = GL20.glGetAttribLocation(copyProgram, "Position");
        bindForDraw();
        GL15.glBindBuffer(ARRAY, buffer);
        GL20.glVertexAttribPointer(position, 3, 0x1406, false, 16, 0L);
        GL40.glDrawTransformFeedback(4, feedback);
        int drawn = pixel(2, 2);
        GL40.glDeleteTransformFeedbacks(feedback);
        GL15.glDeleteBuffers(buffer);
        GL20.glDeleteProgram(program);
        fullscreen(STATIC_DRAW);
        expect(RED, drawn);
    }

    private static void geometryFeedback() {
        int program = captureProgram(new String[]{"gl_Position", "middle"}, 0x8C8C, shader(VERTEX, CAPTURE_VERTEX), shader(GEOMETRY, """
                #version 150
                layout(triangles) in;
                layout(points, max_vertices = 1) out;
                in vec2 doubled[];
                out vec2 middle;
                void main() {
                    middle = doubled[0] + doubled[1] + doubled[2];
                    gl_Position = gl_in[1].gl_Position;
                    EmitVertex();
                    EndPrimitive();
                }
                """), shader(FRAGMENT, "#version 150\nin vec2 middle;\nout vec4 color;\nvoid main() { color = vec4(middle, 0.0, 1.0); }\n"));
        int buffer = feedbackBuffer(0, 12);
        bindForDraw();
        GL20.glUseProgram(program);
        GL30.glBeginTransformFeedback(0);
        GL11.glDrawArrays(4, 0, 3);
        GL30.glEndTransformFeedback();
        float[] values = floats(buffer, 7);
        GL15.glDeleteBuffers(buffer);
        GL20.glDeleteProgram(program);
        expectFloats(new float[]{3, -1, 0.5f, 1, 2, 2, -7}, values);
    }

    private static void clearStencil(int x, int width, int value) {
        GL11.glEnable(0x0C11);
        GL11.glScissor(x, 0, width, SIZE);
        GL11.glClearStencil(value);
        GL11.glClear(0x400);
        GL11.glClearStencil(0);
        GL11.glDisable(0x0C11);
    }

    private static void drawWhereStencil(int value) {
        paint(target, BLUE);
        GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
        GL11.glEnable(0x0B90);
        GL11.glStencilOp(0x1E00, 0x1E00, 0x1E00);
        GL11.glStencilFunc(0x0202, value, 0xFF);
        draw(copyProgram);
        GL11.glDisable(0x0B90);
    }

    private static void multisampleStencil() {
        withDepth(() -> {
            int other = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(FRAMEBUFFER, other);
            int buffer = multisampleBuffer(0x88F0, 0x821A);
            GL11.glDrawBuffer(0);
            clearStencil(0, SIZE, 0xFF);
            GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
            GL11.glClearDepth(0.25);
            GL11.glClear(0x100);
            GL11.glClearDepth(1.0);
            clearStencil(0, 4, 0xA5);
            clearStencil(4, SIZE - 4, 0x3C);
            blit(framebuffer, other, 0, 8, 8, 0x400);
            GL30.glBindFramebuffer(FRAMEBUFFER, framebuffer);
            clearStencil(0, SIZE, 0);
            blit(other, framebuffer, 0, 0, SIZE, 0x400);
            drawWhereStencil(0xA5);
            int[] first = {pixel(7, 3), pixel(8, 3), pixel(11, 3), pixel(12, 3)};
            drawWhereStencil(0x3C);
            int[] second = {pixel(11, 3), pixel(12, 3), pixel(15, 3)};
            drawWhereStencil(0xFF);
            int untouched = pixel(7, 3);
            float[] depth = new float[1];
            GL11.glReadPixels(9, 3, 1, 1, 0x1902, 0x1406, depth);
            GL30.glDeleteFramebuffers(other);
            GL30.glDeleteRenderbuffers(buffer);
            expectInts(new int[]{BLUE, RED, RED, BLUE}, first);
            expectInts(new int[]{BLUE, RED, RED}, second);
            expect(RED, untouched);
            if (Math.abs(depth[0] - 0.25f) > 0.01f) {
                throw new AssertionError("a stencil blit changed depth to " + depth[0]);
            }
        });
    }

    private static void drawFeedbackQuads() {
        int program = captureProgram(new String[]{"gl_Position"}, 0x8C8C, shader(VERTEX, CAPTURE_VERTEX));
        int feedback = GL40.glGenTransformFeedbacks();
        int position = GL20.glGetAttribLocation(copyProgram, "Position");
        float edge = 1.0f - 1.0f / SIZE;
        int[] drawn = new int[4];
        for (int mode : new int[]{7, 2}) {
            float size = mode == 7 ? 1.0f : edge;
            fullscreen(STATIC_DRAW);
            GL40.glBindTransformFeedback(0x8E22, feedback);
            int buffer = feedbackBuffer(0, 4 * 8);
            vertexData(-size, -size, 0, size, -size, 0, size, size, 0, -size, size, 0);
            bindForDraw();
            GL20.glUseProgram(program);
            GL11.glEnable(0x8C89);
            GL30.glBeginTransformFeedback(1);
            GL11.glDrawArrays(1, 0, 4);
            GL30.glEndTransformFeedback();
            GL11.glDisable(0x8C89);
            GL40.glBindTransformFeedback(0x8E22, 0);
            paint(target, BLUE);
            bindForDraw();
            GL15.glBindBuffer(ARRAY, buffer);
            GL20.glVertexAttribPointer(position, 3, 0x1406, false, 16, 0L);
            GL40.glDrawTransformFeedback(mode, feedback);
            int at = mode == 7 ? 0 : 2;
            drawn[at] = pixel(mode == 7 ? 1 : 0, mode == 7 ? SIZE - 2 : SIZE / 2);
            drawn[at + 1] = pixel(SIZE / 2, SIZE / 2 + 2);
            GL15.glDeleteBuffers(buffer);
        }
        GL40.glDeleteTransformFeedbacks(feedback);
        GL20.glDeleteProgram(program);
        fullscreen(STATIC_DRAW);
        expectInts(new int[]{RED, RED, RED, BLUE}, drawn);
    }

    private static void vertexStreams() {
        int program = captureProgram(new String[]{"first", "gl_NextBuffer", "corner"}, 0x8C8C, shader(VERTEX, CAPTURE_VERTEX), shader(GEOMETRY, """
                #version 400
                layout(triangles) in;
                layout(points, max_vertices = 8) out;
                in vec2 doubled[];
                layout(stream = 0) out float first;
                layout(stream = 1) out vec4 corner;
                void main() {
                    first = doubled[1].x;
                    gl_Position = vec4(0.0, 0.0, 0.0, 1.0);
                    EmitStreamVertex(0);
                    EndStreamPrimitive(0);
                    for (int i = 0; i < 3; i++) {
                        corner = vec4(doubled[i] * 0.5, 0.0, 1.0);
                        EmitStreamVertex(1);
                        EndStreamPrimitive(1);
                    }
                }
                """), shader(FRAGMENT, "#version 400\nin float first;\nout vec4 color;\nvoid main() { color = vec4(first, 0.0, 0.0, 1.0); }\n"));
        int feedback = GL40.glGenTransformFeedbacks();
        GL40.glBindTransformFeedback(0x8E22, feedback);
        int scalars = feedbackBuffer(0, 4);
        int corners = feedbackBuffer(1, 4 * 4);
        int[] queries = new int[4];
        GL15.glGenQueries(queries);
        fullscreen(STATIC_DRAW);
        bindForDraw();
        GL20.glUseProgram(program);
        GL40.glBeginQueryIndexed(0x8C88, 0, queries[0]);
        GL40.glBeginQueryIndexed(0x8C88, 1, queries[1]);
        GL40.glBeginQueryIndexed(0x8C87, 0, queries[2]);
        GL40.glBeginQueryIndexed(0x8C87, 1, queries[3]);
        GL30.glBeginTransformFeedback(0);
        GL11.glDrawArrays(4, 0, 3);
        GL30.glEndTransformFeedback();
        for (int target : new int[]{0x8C88, 0x8C87}) {
            GL40.glEndQueryIndexed(target, 0);
            GL40.glEndQueryIndexed(target, 1);
        }
        int[] counts = new int[4];
        for (int i = 0; i < 4; i++) {
            counts[i] = (int) GL33.glGetQueryObjecti64(queries[i], RESULT);
        }
        float[] scalar = floats(scalars, 2);
        float[] corner = floats(corners, 16);
        GL40.glBindTransformFeedback(0x8E22, 0);

        paint(target, BLUE);
        bindForDraw();
        GL15.glBindBuffer(ARRAY, corners);
        GL20.glVertexAttribPointer(GL20.glGetAttribLocation(copyProgram, "Position"), 3, 0x1406, false, 16, 0L);
        GL40.glDrawTransformFeedbackStream(4, feedback, 1);
        int drawn = pixel(2, 2);
        GL15.glDeleteQueries(queries);
        GL40.glDeleteTransformFeedbacks(feedback);
        GL15.glDeleteBuffers(new int[]{scalars, corners});
        GL20.glDeleteProgram(program);
        fullscreen(STATIC_DRAW);
        expectFloats(new float[]{6, -7}, scalar);
        expectFloats(new float[]{-1, -1, 0, 1, 3, -1, 0, 1, -1, 3, 0, 1, -7, -7, -7, -7}, corner);
        expectInts(new int[]{1, 3, 1, 3}, counts);
        expect(RED, drawn);
    }

    private static void copyLines() {
        int line = GL11.glGenTextures();
        GL11.glBindTexture(0x0DE0, line);
        GL11.glTexImage1D(0x0DE0, 0, 0x8058, 4, 0, 0x1908, 0x1401, new int[]{RED, GREEN, BLUE, WHITE});
        int plain = texture(4, WHITE);
        GL43.glCopyImageSubData(line, 0x0DE0, 0, 0, 0, 0, plain, TEXTURE_2D, 0, 1, 2, 0, 3, 1, 1);
        int[] copied = {texel(plain, 0, 2, 0), texel(plain, 1, 2, 0), texel(plain, 2, 2, 0), texel(plain, 3, 2, 0), texel(plain, 1, 1, 0)};
        GL43.glCopyImageSubData(plain, TEXTURE_2D, 0, 2, 2, 0, line, 0x0DE0, 0, 0, 0, 0, 2, 1, 1);
        int[] back = new int[4];
        GL11.glBindTexture(0x0DE0, line);
        GL11.glGetTexImage(0x0DE0, 0, 0x1908, 0x1401, back);
        GL11.glDeleteTextures(new int[]{line, plain});
        expectInts(new int[]{WHITE, RED, GREEN, BLUE, WHITE}, copied);
        expectInts(new int[]{GREEN, BLUE, BLUE, WHITE}, back);
    }

    private static void copyDepthLayer() {
        int plain = GL11.glGenTextures();
        GL11.glBindTexture(TEXTURE_2D, plain);
        GL11.glTexParameteri(TEXTURE_2D, 0x2801, 0x2600);
        GL11.glTexImage2D(TEXTURE_2D, 0, 0x1902, 2, 1, 0, 0x1902, 0x1406, new float[]{0.25f, 0.75f});
        int array = GL11.glGenTextures();
        GL11.glBindTexture(TEXTURE_ARRAY, array);
        GL12.glTexImage3D(TEXTURE_ARRAY, 0, 0x1902, 2, 1, 2, 0, 0x1902, 0x1403, new short[]{0, -1, 0, 0});
        GL43.glCopyImageSubData(plain, TEXTURE_2D, 0, 0, 0, 0, array, TEXTURE_ARRAY, 0, 0, 0, 1, 2, 1, 1);
        float[] values = new float[4];
        GL11.glBindTexture(TEXTURE_ARRAY, array);
        GL11.glGetTexImage(TEXTURE_ARRAY, 0, 0x1902, 0x1406, values);
        GL11.glDeleteTextures(new int[]{plain, array});
        expectFloats(new float[]{0, 1, 0.25f, 0.75f}, values);
    }

    private static void copyErrors() {
        int array = layered(TEXTURE_ARRAY, 2, RED, GREEN);
        int integers = GL11.glGenTextures();
        GL11.glBindTexture(TEXTURE_2D, integers);
        GL11.glTexImage2D(TEXTURE_2D, 0, 0x823C, 2, 2, 0, 0x8228, 0x1405, new int[8]);
        GL11.glGetError();
        GL43.glCopyImageSubData(array, TEXTURE_ARRAY, 0, 0, 0, 0, integers, TEXTURE_2D, 0, 0, 0, 0, 2, 2, 1);
        int sizes = GL11.glGetError();
        GL30.glBindFramebuffer(FRAMEBUFFER, 0);
        GL11.glBindTexture(TEXTURE_2D, integers);
        GL11.glCopyTexSubImage2D(TEXTURE_2D, 0, 0, 0, 0, 0, 2, 2);
        int kinds = GL11.glGetError();
        int cleared = GL11.glGetError();
        GL11.glDeleteTextures(new int[]{array, integers});
        expectInts(new int[]{0x0502, 0x0502, 0}, new int[]{sizes, kinds, cleared});
    }
}
