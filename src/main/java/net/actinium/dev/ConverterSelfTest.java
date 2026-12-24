package net.actinium.dev;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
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
