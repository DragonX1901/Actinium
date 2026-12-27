package net.actinium.dev;

import com.mojang.blaze3d.vertex.BufferUploader;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class RawGlTest {
   private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/RawGlTest");
   private static final int SIZE = 16;
   private static final int RED = 0xFF0000FF;
   private static final int GREEN = 0xFF00FF00;
   private static final int BLUE = 0xFFFF0000;
   private static final String FRAGMENT = """
      #version 330
      in vec4 vColor;
      out vec4 fragColor;
      void main() { fragColor = vColor; }
      """;
   private static final String FLAT_VERTEX = """
      #version 330
      layout(location = 0) in vec2 aPos;
      uniform vec4 uColor;
      uniform float uDepth;
      out vec4 vColor;
      void main() { gl_Position = vec4(aPos, uDepth, 1.0); vColor = uColor; }
      """;
   private static final String INSTANCED_VERTEX = """
      #version 330
      layout(location = 0) in vec2 aPos;
      layout(location = 1) in vec2 aShift;
      layout(location = 2) in vec4 aColor;
      out vec4 vColor;
      void main() {
          gl_Position = vec4(aPos * 0.5 + aShift, 0.0, 1.0);
          vColor = aColor;
      }
      """;
   private static final String INSTANCE_ID_VERTEX = """
      #version 330
      layout(location = 0) in vec2 aPos;
      out vec4 vColor;
      void main() {
          gl_Position = vec4(aPos.x * 0.5 - 0.5 + float(gl_InstanceID), aPos.y, 0.0, 1.0);
          vColor = gl_InstanceID == 0 ? vec4(1.0, 0.0, 0.0, 1.0) : vec4(0.0, 1.0, 0.0, 1.0);
      }
      """;
   private static final String TEXTURED_VERTEX = """
      #version 330
      layout(location = 0) in vec2 aPos;
      out vec2 vUv;
      void main() { gl_Position = vec4(aPos, 0.0, 1.0); vUv = aPos * 0.5 + 0.5; }
      """;
   private static final String TEXTURED_FRAGMENT = """
      #version 330
      uniform sampler2D image;
      in vec2 vUv;
      out vec4 fragColor;
      void main() { fragColor = texture(image, vUv); }
      """;

   private static int passed;
   private static int checks;
   private static int flat;
   private static int quad;

   private RawGlTest() {
   }

   static void run() {
      int framebuffer = GL30.glGenFramebuffers();
      int colour = texture();
      int depth = GL30.glGenRenderbuffers();
      GL30.glBindRenderbuffer(0x8D41, depth);
      GL30.glRenderbufferStorage(0x8D41, 0x81A6, SIZE, SIZE);
      GL30.glBindFramebuffer(0x8D40, framebuffer);
      GL30.glFramebufferTexture2D(0x8D40, 0x8CE0, GL11.GL_TEXTURE_2D, colour, 0);
      GL30.glFramebufferRenderbuffer(0x8D40, 0x8D00, 0x8D41, depth);
      check("framebuffer status", 0x8CD5, GL30.glCheckFramebufferStatus(0x8D40));

      flat = program(FLAT_VERTEX, FRAGMENT);
      quad = quad();
      GL11.glViewport(0, 0, SIZE, SIZE);
      GL11.glDisable(GL11.GL_BLEND);
      GL11.glDisable(GL11.GL_DEPTH_TEST);
      GL11.glDisable(GL11.GL_CULL_FACE);

      state();
      clears();
      viewport();
      blending();
      masks();
      depth();
      instancing();
      baseVertex();
      copies(framebuffer);

      GL30.glBindVertexArray(0);
      GL20.glUseProgram(0);
      GL11.glDepthMask(true);
      GL11.glDepthFunc(GL11.GL_LEQUAL);
      GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
      GL30.glBindFramebuffer(0x8D40, 0);
      GL30.glDeleteFramebuffers(framebuffer);
      GL30.glDeleteRenderbuffers(depth);
      BufferUploader.invalidate();
      if (passed == checks) {
         LOGGER.info("raw OpenGL calls: all {} checks passed", checks);
      } else {
         LOGGER.error("raw OpenGL calls: {} of {} checks failed", checks - passed, checks);
      }
   }

   private static void state() {
      GL14.glBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ZERO, GL11.GL_ONE);
      check("blend source query", GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB));
      check("blend alpha query", GL11.GL_ONE, GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
      GL14.glBlendEquation(GL14.GL_FUNC_REVERSE_SUBTRACT);
      check("blend equation query", GL14.GL_FUNC_REVERSE_SUBTRACT, GL11.glGetInteger(GL20.GL_BLEND_EQUATION_RGB));
      GL14.glBlendEquation(GL14.GL_FUNC_ADD);
      GL11.glDepthFunc(GL11.GL_GREATER);
      check("depth function query", GL11.GL_GREATER, GL11.glGetInteger(GL11.GL_DEPTH_FUNC));
      GL11.glDepthMask(false);
      check("depth mask query", 0, GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK) ? 1 : 0);
      GL11.glDepthMask(true);
      GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
      check("polygon offset query", 1, GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_FILL) ? 1 : 0);
      GL11.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
      GL11.glViewport(1, 2, 3, 4);
      try (MemoryStack stack = MemoryStack.stackPush()) {
         IntBuffer viewport = stack.mallocInt(4);
         GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
         check("viewport query", 1 | 2 << 8 | 3 << 16 | 4 << 24, viewport.get(0) | viewport.get(1) << 8 | viewport.get(2) << 16 | viewport.get(3) << 24);
      }
      GL11.glViewport(0, 0, SIZE, SIZE);
   }

   private static void clears() {
      GL11.glClearColor(0.0F, 0.0F, 1.0F, 1.0F);
      GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
      checkPixel("clear", 3, 3, BLUE);
      GL30.glClearBufferfv(GL11.GL_COLOR, 0, new float[]{0.0F, 1.0F, 0.0F, 1.0F});
      checkPixel("clear buffer", 3, 3, GREEN);
   }

   private static void viewport() {
      reset();
      GL11.glViewport(0, 0, SIZE, SIZE / 2);
      draw(1.0F, 0.0F, 0.0F, 1.0F, 0.0F);
      GL11.glViewport(0, 0, SIZE, SIZE);
      checkPixel("viewport bottom half", 8, 2, RED);
      checkPixel("viewport top half", 8, 13, 0);
   }

   private static void blending() {
      reset();
      draw(1.0F, 0.0F, 0.0F, 1.0F, 0.0F);
      GL11.glEnable(GL11.GL_BLEND);
      GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);
      draw(0.0F, 1.0F, 0.0F, 1.0F, 0.0F);
      GL11.glDisable(GL11.GL_BLEND);
      checkPixel("additive blending", 5, 5, RED | GREEN);
   }

   private static void masks() {
      reset();
      GL11.glColorMask(false, true, false, true);
      draw(1.0F, 1.0F, 1.0F, 1.0F, 0.0F);
      GL11.glColorMask(true, true, true, true);
      checkPixel("colour mask", 5, 5, GREEN);
   }

   private static void depth() {
      reset();
      GL11.glClearDepth(1.0);
      GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
      GL11.glEnable(GL11.GL_DEPTH_TEST);
      GL11.glDepthFunc(GL11.GL_LESS);
      draw(1.0F, 0.0F, 0.0F, 1.0F, -0.5F);
      draw(0.0F, 1.0F, 0.0F, 1.0F, 0.5F);
      checkPixel("depth test", 5, 5, RED);
      try (MemoryStack stack = MemoryStack.stackPush()) {
         FloatBuffer value = stack.callocFloat(1);
         GL11.glReadPixels(5, 5, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, value);
         check("depth range", 25, Math.round(value.get(0) * 100.0F));
      }
      GL11.glDepthMask(false);
      draw(0.0F, 0.0F, 1.0F, 1.0F, -0.8F);
      GL11.glDepthMask(true);
      draw(0.0F, 1.0F, 0.0F, 1.0F, -0.6F);
      checkPixel("depth mask", 5, 5, GREEN);
      GL11.glDisable(GL11.GL_DEPTH_TEST);
   }

   private static void instancing() {
      reset();
      GL20.glUseProgram(program(INSTANCE_ID_VERTEX, FRAGMENT));
      GL30.glBindVertexArray(quad);
      GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, 2);
      checkPixel("first instance id", 3, 8, RED);
      checkPixel("second instance id", 12, 8, GREEN);

      reset();
      int program = program(INSTANCED_VERTEX, FRAGMENT);
      quad();
      GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, GL15.glGenBuffers());
      GL15.glBufferData(GL15.GL_ARRAY_BUFFER, new float[]{-0.5F, -0.5F, 1, 0, 0, 1, 0.5F, -0.5F, 0, 1, 0, 1, 0.5F, 0.5F, 0, 0, 1, 1}, GL15.GL_STATIC_DRAW);
      GL20.glEnableVertexAttribArray(1);
      GL20.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, 24, 0L);
      GL33.glVertexAttribDivisor(1, 1);
      GL20.glEnableVertexAttribArray(2);
      GL20.glVertexAttribPointer(2, 4, GL11.GL_FLOAT, false, 24, 8L);
      GL33.glVertexAttribDivisor(2, 1);
      GL20.glUseProgram(program);
      GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, 3);
      checkPixel("first instanced attribute", 3, 3, RED);
      checkPixel("second instanced attribute", 12, 3, GREEN);
      checkPixel("third instanced attribute", 12, 12, BLUE);
      checkPixel("no fourth instance", 3, 12, 0);
   }

   private static void baseVertex() {
      reset();
      GL30.glBindVertexArray(GL30.glGenVertexArrays());
      GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, GL15.glGenBuffers());
      GL15.glBufferData(GL15.GL_ARRAY_BUFFER, new float[]{5, 5, 5, 5, 5, 5, 5, 5, -1, -1, -1, 1, 1, -1, 1, 1}, GL15.GL_STATIC_DRAW);
      GL20.glEnableVertexAttribArray(0);
      GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 8, 0L);
      GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, GL15.glGenBuffers());
      GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new short[]{0, 1, 2, 2, 1, 3}, GL15.GL_STATIC_DRAW);
      colour(0.0F, 1.0F, 0.0F, 1.0F, 0.0F);
      GL32.glDrawElementsBaseVertex(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_SHORT, 0L, 4);
      checkPixel("base vertex", 8, 8, GREEN);
   }

   private static void copies(int framebuffer) {
      reset();
      GL11.glViewport(0, 0, SIZE, SIZE / 2);
      draw(1.0F, 0.0F, 0.0F, 1.0F, 0.0F);
      GL11.glViewport(0, 0, SIZE, SIZE);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      int copy = texture();
      GL11.glCopyTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 0, 0, SIZE, SIZE, 0);
      check("framebuffer kept after copy", framebuffer, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));

      reset();
      int textured = program(TEXTURED_VERTEX, TEXTURED_FRAGMENT);
      GL20.glUseProgram(textured);
      GL20.glUniform1i(GL20.glGetUniformLocation(textured, "image"), 0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, copy);
      GL30.glBindVertexArray(quad);
      GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
      checkPixel("copied texture bottom", 8, 2, RED);
      checkPixel("copied texture top", 8, 13, 0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
   }

   private static void reset() {
      GL11.glClearColor(0.0F, 0.0F, 0.0F, 0.0F);
      GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
   }

   private static void colour(float red, float green, float blue, float alpha, float depth) {
      GL20.glUseProgram(flat);
      GL20.glUniform4f(GL20.glGetUniformLocation(flat, "uColor"), red, green, blue, alpha);
      GL20.glUniform1f(GL20.glGetUniformLocation(flat, "uDepth"), depth);
   }

   private static void draw(float red, float green, float blue, float alpha, float depth) {
      colour(red, green, blue, alpha, depth);
      GL30.glBindVertexArray(quad);
      GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
   }

   private static int quad() {
      int array = GL30.glGenVertexArrays();
      GL30.glBindVertexArray(array);
      GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, GL15.glGenBuffers());
      GL15.glBufferData(GL15.GL_ARRAY_BUFFER, new float[]{-1, -1, -1, 1, 1, -1, 1, 1}, GL15.GL_STATIC_DRAW);
      GL20.glEnableVertexAttribArray(0);
      GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 8, 0L);
      return array;
   }

   private static int texture() {
      int texture = GL11.glGenTextures();
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
      GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer)null);
      return texture;
   }

   private static int program(String vertexSource, String fragmentSource) {
      int vertex = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
      GL20.glShaderSource(vertex, vertexSource);
      GL20.glCompileShader(vertex);
      int fragment = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
      GL20.glShaderSource(fragment, fragmentSource);
      GL20.glCompileShader(fragment);
      int program = GL20.glCreateProgram();
      GL20.glAttachShader(program, vertex);
      GL20.glAttachShader(program, fragment);
      GL20.glLinkProgram(program);
      if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) {
         LOGGER.error("program did not link: {}", GL20.glGetProgramInfoLog(program));
      }
      return program;
   }

   private static void checkPixel(String name, int x, int y, int expected) {
      try (MemoryStack stack = MemoryStack.stackPush()) {
         ByteBuffer pixel = stack.calloc(4);
         GL11.glReadPixels(x, y, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
         check(name, expected, pixel.getInt(0));
      }
   }

   private static void check(String name, int expected, int actual) {
      checks++;
      if (expected == actual) {
         passed++;
      } else {
         LOGGER.error("{}: expected {} but got {}", name, Integer.toHexString(expected), Integer.toHexString(actual));
      }
   }
}
