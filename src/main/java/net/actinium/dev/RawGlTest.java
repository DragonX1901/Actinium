package net.actinium.dev;

import net.actinium.ActiniumMixinPlugin;
import net.actinium.gl.VkImages;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import com.mojang.blaze3d.vertex.VertexSorting;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL45;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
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

   private static final String FULLSCREEN_VERTEX = """
      #version 330
      void main() {
          vec2 corners[3] = vec2[3](vec2(-1, -1), vec2(3, -1), vec2(-1, 3));
          gl_Position = vec4(corners[gl_VertexID], 0, 1);
      }
      """;
   private static final String RANGE_FRAGMENT = """
      #version 330
      uniform vec2 range;
      out vec2 result;
      void main() { result = range; }
      """;
   private static final String LAYERS_FRAGMENT = """
      #version 330
      uniform sampler2DArray layers;
      out vec4 first;
      out vec4 second;
      float stored() { return texelFetch(layers, ivec3(gl_FragCoord.xy, 0), 0).r; }
      void main() { first = vec4(4.0, -2.0, 0.0, 1.0); second = vec4(0.5, 0.0, 9.0, 1.0); }
      """;
   private static final String RESOLVE_FRAGMENT = """
      #version 330
      uniform sampler2D range;
      uniform sampler2DArray layers;
      out vec4 fragColor;
      void main() {
          ivec2 at = ivec2(gl_FragCoord.xy);
          bool ranged = texelFetch(range, at, 0).rg == vec2(-5.0, 7.0);
          bool first = texelFetch(layers, ivec3(at, 0), 0) == vec4(8.0, -4.0, 0.0, 2.0);
          bool second = texelFetch(layers, ivec3(at, 1), 0) == vec4(1.0, 0.0, 18.0, 2.0);
          fragColor = vec4(ranged ? 1.0 : 0.0, first ? 1.0 : 0.0, second ? 1.0 : 0.0, 1.0);
      }
      """;
   private static final String BUFFER_FRAGMENT = """
      #version 330
      uniform samplerBuffer values;
      out vec4 fragColor;
      void main() { fragColor = texelFetch(values, 1); }
      """;
   private static final String VERTEX_ID_VERTEX = """
      #version 330
      layout(location = 0) in vec2 aPos;
      out vec4 vColor;
      void main() { gl_Position = vec4(aPos, 0.0, 1.0); vColor = gl_VertexID >= 4 ? vec4(0.0, 1.0, 0.0, 1.0) : vec4(1.0, 0.0, 0.0, 1.0); }
      """;

   private static final String CENTRE_FRAGMENT = """
      #version 330
      uniform sampler2D image;
      out vec4 fragColor;
      void main() { fragColor = texture(image, vec2(0.5, 0.5)); }
      """;
   private static final String SWAPPED_FRAGMENT = """
      #version 330
      out vec4 first;
      out vec4 second;
      void main() { first = vec4(1.0, 0.0, 0.0, 1.0); second = vec4(0.0, 1.0, 0.0, 1.0); }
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
      mainTargetCopies(framebuffer);
      bufferUpdates();
      textureBuffer();
      culling(framebuffer);
      samplers();
      objects(colour, depth);
      fragmentLocations();
      if (!ActiniumMixinPlugin.rendererMode()) {
         recycledHandle();
         directAccess();
         compute();
         programResources();
         blendPerTarget();
         orientation();
      }
      floatTargets(framebuffer);
      GL30.glBindFramebuffer(0x8D40, framebuffer);
      GL11.glViewport(0, 0, SIZE, SIZE);
      shaderDraws();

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

      reset();
      GL20.glUseProgram(program(VERTEX_ID_VERTEX, FRAGMENT));
      GL32.glDrawElementsBaseVertex(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_SHORT, 0L, 4);
      checkPixel("vertex id counts from the base vertex", 8, 8, GREEN);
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

   private static void mainTargetCopies(int framebuffer) {
      RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
      TextureTarget copy = new TextureTarget(main.width, main.height, true, false);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, main.frameBufferId);
      GL11.glViewport(0, 0, main.width, main.height);
      GL11.glClearDepth(1.0);
      GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
      GL11.glEnable(GL11.GL_DEPTH_TEST);
      GL11.glDepthMask(true);
      GL11.glDepthFunc(GL11.GL_ALWAYS);
      GL11.glViewport(0, 0, main.width, main.height / 2);
      draw(1.0F, 0.0F, 0.0F, 1.0F, 0.0F);
      GL11.glViewport(0, 0, main.width, main.height);
      GL11.glViewport(3, 5, 20, 30);
      try (MemoryStack stack = MemoryStack.stackPush()) {
         IntBuffer viewport = stack.callocInt(4);
         GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
         check("main target viewport read back", 5, viewport.get(1));
      }

      GL11.glViewport(0, 0, main.width, main.height);
      int top = main.height - 4;
      checkPixel("main target read bottom", 4, 4, RED);
      checkDepth("main target depth bottom", 4, 0.5F);
      checkDepth("main target depth top", top, 1.0F);

      copy.copyDepthFrom(main);
      GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
      GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, copy.frameBufferId);
      GL30.glBlitFramebuffer(0, 0, main.width, main.height, 0, 0, main.width, main.height, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, copy.frameBufferId);
      checkPixel("main target copied, bottom", 4, 4, RED);
      checkDepth("main target depth copied, bottom", 4, 0.5F);
      checkDepth("main target depth copied, top", top, 1.0F);

      GL11.glClearColor(0.0F, 0.0F, 1.0F, 1.0F);
      GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
      GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, main.frameBufferId);
      GL30.glBlitFramebuffer(0, 0, 8, 8, 0, top - 4, 8, top + 4, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, main.frameBufferId);
      checkPixel("copied into the main target", 4, top, BLUE);
      checkPixel("rest of the main target kept", 4, 4, RED);
      copy.destroyBuffers();
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
      GL11.glDisable(GL11.GL_DEPTH_TEST);
      GL11.glDepthFunc(GL11.GL_LEQUAL);
      GL11.glViewport(0, 0, SIZE, SIZE);
   }

   private static void recycledHandle() {
      long handle = 0x7EADBEEF1234L;
      VkImages.markFreed(handle);
      new VulkanImage("Recycled", handle, VK10.VK_FORMAT_R8G8B8A8_UNORM, 1, 4, 4, 4, 0, 0L);
      check("wrapped image with a recycled handle", 0, VkImages.isFreed(handle) ? 1 : 0);
   }

   private static void checkDepth(String name, int y, float expected) {
      try (MemoryStack stack = MemoryStack.stackPush()) {
         FloatBuffer depth = stack.callocFloat(1);
         GL11.glReadPixels(4, y, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depth);
         check(name, Math.round(expected * 100), Math.round(depth.get(0) * 100));
      }
   }

   private static void bufferUpdates() {
      reset();
      GL30.glBindVertexArray(GL30.glGenVertexArrays());
      int vertices = GL15.glGenBuffers();
      GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vertices);
      GL15.glBufferData(GL15.GL_ARRAY_BUFFER, strip(-1, -1, 0, 1), GL15.GL_DYNAMIC_DRAW);
      GL20.glEnableVertexAttribArray(0);
      GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 8, 0L);
      colour(1.0F, 0.0F, 0.0F, 1.0F, 0.0F);
      GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
      GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0L, strip(0, -1, 1, 0));
      colour(0.0F, 1.0F, 0.0F, 1.0F, 0.0F);
      GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
      int source = GL15.glGenBuffers();
      GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, source);
      GL15.glBufferData(GL31.GL_COPY_READ_BUFFER, strip(0, 0, 1, 1), GL15.GL_STATIC_DRAW);
      GL31.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL15.GL_ARRAY_BUFFER, 0L, 0L, 32L);
      colour(0.0F, 0.0F, 1.0F, 1.0F, 0.0F);
      GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
      checkPixel("buffer before an update", 3, 8, RED);
      checkPixel("buffer after an update", 12, 3, GREEN);
      checkPixel("buffer after a copy", 12, 12, BLUE);
   }

   private static void textureBuffer() {
      reset();
      int program = program(TEXTURED_VERTEX, BUFFER_FRAGMENT);
      int buffer = GL15.glGenBuffers();
      GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buffer);
      GL15.glBufferData(GL31.GL_TEXTURE_BUFFER, new float[]{0, 0, 0, 0, 1, 0, 0, 1}, GL15.GL_DYNAMIC_DRAW);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, GL11.glGenTextures());
      GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32F, buffer);
      GL20.glUseProgram(program);
      GL20.glUniform1i(GL20.glGetUniformLocation(program, "values"), 0);
      GL30.glBindVertexArray(quad);
      GL11.glViewport(0, 0, SIZE / 2, SIZE);
      GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
      GL15.glBufferSubData(GL31.GL_TEXTURE_BUFFER, 16L, new float[]{0, 1, 0, 1});
      GL11.glViewport(SIZE / 2, 0, SIZE / 2, SIZE);
      GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
      GL11.glViewport(0, 0, SIZE, SIZE);
      checkPixel("texture buffer", 3, 8, RED);
      checkPixel("texture buffer after an update", 12, 8, GREEN);
      GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
   }

   private static void directAccess() {
      reset();
      int vertices = GL45.glCreateBuffers();
      GL45.glNamedBufferData(vertices, strip(-1, -1, 1, 1), GL15.GL_STATIC_DRAW);
      int instances = GL45.glCreateBuffers();
      GL45.glNamedBufferData(instances, 48L, GL15.GL_DYNAMIC_DRAW);
      GL45.glNamedBufferSubData(instances, 0L, new float[]{-0.5F, 0, 1, 0, 0, 1, 0.5F, 0, 0, 1, 0, 1});
      int elements = GL45.glCreateBuffers();
      GL45.glNamedBufferData(elements, new int[]{0, 1, 2, 2, 1, 3}, GL15.GL_STATIC_DRAW);
      int array = GL45.glCreateVertexArrays();
      GL45.glVertexArrayVertexBuffer(array, 0, vertices, 0L, 8);
      GL45.glVertexArrayVertexBuffer(array, 3, instances, 0L, 24);
      GL45.glVertexArrayBindingDivisor(array, 3, 1);
      GL45.glVertexArrayElementBuffer(array, elements);
      int[][] attributes = {{0, 0, 2, 0}, {1, 3, 2, 0}, {2, 3, 4, 8}};
      for (int[] attribute : attributes) {
         GL45.glEnableVertexArrayAttrib(array, attribute[0]);
         GL45.glVertexArrayAttribBinding(array, attribute[0], attribute[1]);
         GL45.glVertexArrayAttribFormat(array, attribute[0], attribute[2], GL11.GL_FLOAT, false, attribute[3]);
      }
      GL20.glUseProgram(program(INSTANCED_VERTEX, FRAGMENT));
      GL30.glBindVertexArray(array);
      GL31.glDrawElementsInstanced(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_INT, 0L, 2);
      checkPixel("direct access first instance", 3, 8, RED);
      checkPixel("direct access second instance", 12, 8, GREEN);
      GL43.glBindVertexBuffer(3, instances, 24L, 24);
      GL31.glDrawElementsInstanced(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_INT, 0L, 1);
      checkPixel("rebound vertex buffer offset", 12, 8, GREEN);
      GL45.glCopyNamedBufferSubData(vertices, instances, 0L, 0L, 8L);
      try (MemoryStack stack = MemoryStack.stackPush()) {
         FloatBuffer copied = stack.callocFloat(2);
         GL45.glGetNamedBufferSubData(instances, 0L, copied);
         check("named buffer copy", -1, copied.get(0) == -1.0F && copied.get(1) == -1.0F ? -1 : 0);
      }
   }

   private static final String ACCUMULATE = """
      #version 430
      layout(local_size_x = 4) in;
      layout(std430) restrict buffer Totals { float totals[]; };
      layout(std430) restrict readonly buffer Steps { float steps[]; };
      uniform float Scale = 1.0;
      void main() { totals[gl_GlobalInvocationID.x] += steps[gl_GlobalInvocationID.x] * Scale; }
      """;
   private static final String PAINT = """
      #version 430
      layout(local_size_x = 8, local_size_y = 8) in;
      layout(rgba8) restrict writeonly uniform image2D Target;
      void main() {
         ivec2 at = ivec2(gl_GlobalInvocationID.xy);
         imageStore(Target, at, at.x < 8 ? vec4(1.0, 0.0, 0.0, 1.0) : vec4(0.0, 0.0, 1.0, 1.0));
      }
      """;

   private static final String RESOURCES = """
      #version 430
      layout(local_size_x = 1) in;
      layout(std140) uniform Camera { mat4 view; vec3 position; float fade[3]; } camera;
      struct Item { vec4 color; };
      layout(std430) buffer Items { int count; mat2 turn; vec3 moves[]; };
      layout(std430) buffer Structured { uint total; Item items[]; };
      uniform sampler2D First;
      uniform sampler2D Second;
      void main() {
         moves[0] = camera.position * camera.fade[1] + texture(First, vec2(0.5)).rgb + texture(Second, vec2(0.5)).rgb;
         items[0].color = camera.view[0] + vec4(turn[0], float(count), float(total));
      }
      """;

   private static int resource(int program, int programInterface, String name, int property) {
      int index = GL43.glGetProgramResourceIndex(program, programInterface, name);
      int[] value = {-99};
      if (index >= 0) {
         GL43.glGetProgramResourceiv(program, programInterface, index, new int[]{property}, null, value);
      }

      return value[0];
   }

   private static void programResources() {
      reset();
      int program = computeProgram(RESOURCES);
      check("program resources: uniform count", 5, GL43.glGetProgramInterfacei(program, GL43.GL_UNIFORM, GL43.GL_ACTIVE_RESOURCES));
      check("program resources: sampler type", GL20.GL_SAMPLER_2D, resource(program, GL43.GL_UNIFORM, "Second", GL43.GL_TYPE));
      check("program resources: sampler location", GL20.glGetUniformLocation(program, "Second"), resource(program, GL43.GL_UNIFORM, "Second", GL43.GL_LOCATION));
      check("program resources: uniform block member offset", 64, resource(program, GL43.GL_UNIFORM, "Camera.position", GL43.GL_OFFSET));
      check("program resources: uniform block array stride", 16, resource(program, GL43.GL_UNIFORM, "Camera.fade", GL43.GL_ARRAY_STRIDE));
      check("program resources: storage matrix offset", 8, resource(program, GL43.GL_BUFFER_VARIABLE, "turn", GL43.GL_OFFSET));
      check("program resources: storage matrix stride", 8, resource(program, GL43.GL_BUFFER_VARIABLE, "turn", GL43.GL_MATRIX_STRIDE));
      check("program resources: runtime array offset", 32, resource(program, GL43.GL_BUFFER_VARIABLE, "moves[0]", GL43.GL_OFFSET));
      check("program resources: runtime array size", 0, resource(program, GL43.GL_BUFFER_VARIABLE, "moves", GL43.GL_ARRAY_SIZE));
      check("program resources: storage block variables", 3, resource(program, GL43.GL_SHADER_STORAGE_BLOCK, "Items", GL43.GL_NUM_ACTIVE_VARIABLES));
      check("program resources: structured block variables", 2, resource(program, GL43.GL_SHADER_STORAGE_BLOCK, "Structured", GL43.GL_NUM_ACTIVE_VARIABLES));
      int second = GL43.glGetProgramResourceIndex(program, GL43.GL_UNIFORM, "Second");
      check("program resources: name", 1, GL43.glGetProgramResourceName(program, GL43.GL_UNIFORM, second, 64).equals("Second") ? 1 : 0);
      check("program resources: active uniform type", GL20.GL_SAMPLER_2D, GL31.glGetActiveUniformsi(program, second, GL31.GL_UNIFORM_TYPE));
      GL20.glDeleteProgram(program);
   }

   private static int computeProgram(String source) {
      int shader = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
      GL20.glShaderSource(shader, source);
      GL20.glCompileShader(shader);
      int program = GL20.glCreateProgram();
      GL20.glAttachShader(program, shader);
      GL20.glLinkProgram(program);
      if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) {
         LOGGER.error("compute program did not link: {}", GL20.glGetProgramInfoLog(program));
      }

      return program;
   }

   private static int storage(int program, String block, int binding, float[] values) {
      int buffer = GL15.glGenBuffers();
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
      GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, values, GL15.GL_DYNAMIC_DRAW);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, binding, buffer);
      GL43.glShaderStorageBlockBinding(program, GL43.glGetProgramResourceIndex(program, GL43.GL_SHADER_STORAGE_BLOCK, block), binding);
      return buffer;
   }

   private static void compute() {
      reset();
      int program = computeProgram(ACCUMULATE);
      int totals = storage(program, "Totals", 5, new float[]{0, 0, 0, 0});
      int steps = storage(program, "Steps", 6, new float[]{1, 2, 3, 4});
      GL20.glUseProgram(program);
      GL43.glDispatchCompute(1, 1, 1);
      GL45.glNamedBufferSubData(steps, 0L, new float[]{10, 20, 30, 40});
      GL43.glDispatchCompute(1, 1, 1);
      GL41.glProgramUniform1f(program, GL20.glGetUniformLocation(program, "Scale"), 10.0F);
      GL43.glDispatchCompute(1, 1, 1);
      GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      int copy = GL45.glCreateBuffers();
      GL45.glNamedBufferData(copy, 16L, GL15.GL_STATIC_DRAW);
      GL45.glCopyNamedBufferSubData(totals, copy, 0L, 0L, 16L);
      checkFloats("compute copied on the GPU", copy, 111, 222, 333, 444);
      GL45.glNamedBufferSubData(totals, 4L, new float[]{5});
      GL43.glDispatchCompute(1, 1, 1);
      checkFloats("compute after a partial write", totals, 211, 205, 633, 844);

      int arguments = GL15.glGenBuffers();
      GL15.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, arguments);
      GL15.glBufferData(GL43.GL_DISPATCH_INDIRECT_BUFFER, new int[]{0, 1, 1, 1}, GL15.GL_STATIC_DRAW);
      GL43.glDispatchComputeIndirect(4L);
      checkFloats("indirect dispatch", totals, 311, 405, 933, 1244);

      int vertices = storage(program, "Totals", 5, new float[]{-1, -1, -1, 1});
      int moves = storage(program, "Steps", 6, new float[]{0, 0, 0, 0});
      GL45.glNamedBufferSubData(moves, 0L, new float[]{0.1F, 0, 0.1F, 0});
      GL43.glDispatchCompute(1, 1, 1);
      int corners = GL45.glCreateBuffers();
      GL45.glNamedBufferData(corners, strip(-1, -1, 1, 1), GL15.GL_STATIC_DRAW);
      GL45.glCopyNamedBufferSubData(vertices, corners, 0L, 0L, 16L);
      GL30.glBindVertexArray(GL30.glGenVertexArrays());
      GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, corners);
      GL20.glEnableVertexAttribArray(0);
      GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 8, 0L);
      colour(0.0F, 1.0F, 0.0F, 1.0F, 0.0F);
      GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
      checkPixel("vertices moved by compute, outside", 1, 1, 0);
      checkPixel("vertices moved by compute, inside", 12, 2, GREEN);

      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      int texture = texture();
      GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer)null);
      int paint = computeProgram(PAINT);
      GL41.glProgramUniform1i(paint, GL20.glGetUniformLocation(paint, "Target"), 3);
      GL42.glBindImageTexture(3, texture, 0, false, 0, GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);
      GL20.glUseProgram(paint);
      GL43.glDispatchCompute(SIZE / 8, SIZE / 8, 1);
      GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT);
      int textured = program(TEXTURED_VERTEX, TEXTURED_FRAGMENT);
      GL20.glUseProgram(textured);
      GL30.glBindVertexArray(quad);
      GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
      checkPixel("image written by compute, left", 3, 8, RED);
      checkPixel("image written by compute, right", 12, 8, BLUE);
      GL20.glUseProgram(0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
   }

   private static void checkFloats(String name, int buffer, float... expected) {
      try (MemoryStack stack = MemoryStack.stackPush()) {
         FloatBuffer values = stack.callocFloat(expected.length);
         GL45.glGetNamedBufferSubData(buffer, 0L, values);
         for (int i = 0; i < expected.length; i++) {
            check(name + " [" + i + "]", Math.round(expected[i]), Math.round(values.get(i)));
         }
      }
   }

   private static void shaderDraws() {
      Matrix4f projection = RenderSystem.getProjectionMatrix();
      VertexSorting sorting = RenderSystem.getVertexSorting();
      Matrix4f modelView = RenderSystem.getModelViewMatrix();
      Matrix4f previous = new Matrix4f(modelView);
      float fogStart = RenderSystem.getShaderFogStart();
      RenderSystem.setProjectionMatrix(new Matrix4f(), VertexSorting.ORTHOGRAPHIC_Z);
      RenderSystem.setShader(GameRenderer::getPositionShader);
      RenderSystem.setShaderColor(0.0F, 1.0F, 0.0F, 1.0F);
      RenderSystem.setShaderFogStart(Float.MAX_VALUE);
      RenderSystem.disableBlend();
      RenderSystem.disableDepthTest();
      RenderSystem.disableCull();

      modelView.identity();
      reset();
      shaderQuad(DefaultVertexFormat.POSITION);
      checkPixel("shader draw, left", 4, 8, GREEN);
      checkPixel("shader draw, right", 12, 8, GREEN);

      modelView.translation(1.0F, 0.0F, 0.0F);
      reset();
      shaderQuad(DefaultVertexFormat.POSITION);
      checkPixel("matrix changed in place, left", 4, 8, 0);
      checkPixel("matrix changed in place, right", 12, 8, GREEN);

      modelView.identity();
      reset();
      shaderQuad(DefaultVertexFormat.POSITION_COLOR);
      checkPixel("vertices with more than the shader reads, left", 4, 8, GREEN);
      checkPixel("vertices with more than the shader reads, right", 12, 8, GREEN);

      reset();
      shaderQuad(DefaultVertexFormat.POSITION);
      checkPixel("shader draw after another layout", 12, 8, GREEN);

      RenderSystem.setShader(GameRenderer::getRendertypeEntityTranslucentCullShader);
      for (int unit = 0; unit < 3; unit++) {
         RenderSystem.setShaderTexture(unit, MissingTextureAtlasSprite.getTexture().getId());
      }

      reset();
      shaderQuad(DefaultVertexFormat.NEW_ENTITY);
      checkAlpha("entity draw, left", 4, 255);
      checkAlpha("entity draw, right", 12, 255);

      modelView.translation(1.0F, 0.0F, 0.0F);
      reset();
      shaderQuad(DefaultVertexFormat.NEW_ENTITY);
      checkAlpha("entity draw with a matrix changed in place, left", 4, 0);
      checkAlpha("entity draw with a matrix changed in place, right", 12, 255);

      modelView.set(previous);
      RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
      RenderSystem.setShaderFogStart(fogStart);
      RenderSystem.setProjectionMatrix(projection, sorting);
      RenderSystem.enableCull();
   }

   private static void shaderQuad(VertexFormat format) {
      BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, format);
      for (float[] corner : new float[][]{{-1, -1}, {1, -1}, {1, 1}, {-1, 1}}) {
         VertexConsumer vertex = builder.addVertex(corner[0], corner[1], 0.0F);
         if (format.contains(VertexFormatElement.COLOR)) {
            vertex.setColor(255, 0, 0, 255);
         }

         if (format.contains(VertexFormatElement.NORMAL)) {
            vertex.setUv(0.0F, 0.0F).setOverlay(0).setLight(0).setNormal(0.0F, 0.0F, 1.0F);
         }
      }

      BufferUploader.drawWithShader(builder.buildOrThrow());
   }

   private static void orientation() {
      reset();
      int previous = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      int texture = texture();
      GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer)null);
      int target = GL30.glGenFramebuffers();
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target);
      GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
      int split = program(TEXTURED_VERTEX, """
         #version 330 core
         out vec4 color;
         void main() { color = gl_FragCoord.y < 8.0 ? vec4(1.0, 0.0, 0.0, 1.0) : vec4(0.0, 0.0, 1.0, 1.0); }
         """);
      int reading = program(TEXTURED_VERTEX, """
         #version 330 core
         uniform sampler2D image;
         out vec4 color;
         vec4 fetch(sampler2D source, vec2 at) { return texture(source, at); }
         void main() {
            vec2 at = gl_FragCoord.xy / 16.0;
            ivec2 texel = ivec2(gl_FragCoord.xy);
            color = texel.x < 4 ? texture(image, at) : texel.x < 8 ? texelFetch(image, texel, 0)
               : texel.x < 12 ? fetch(image, at) : textureOffset(image, at, ivec2(0, 8));
         }
         """);
      GL30.glBindVertexArray(quad);
      for (boolean topDown : new boolean[]{false, true}) {
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target);
         if (topDown) {
            GlStateManager._viewport(0, 0, SIZE, SIZE);
         } else {
            GL11.glViewport(0, 0, SIZE, SIZE);
         }

         GL20.glUseProgram(split);
         GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, previous);
         GL11.glViewport(0, 0, SIZE, SIZE);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
         GL20.glUseProgram(reading);
         GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
         String kind = topDown ? "top-down" : "bottom-up";
         checkPixel(kind + " image sampled", 2, 3, RED);
         checkPixel(kind + " image fetched", 6, 12, BLUE);
         checkPixel(kind + " image passed to a function", 10, 3, RED);
         checkPixel(kind + " image sampled with an offset", 14, 3, BLUE);
      }

      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL20.glUseProgram(0);
   }

   private static void blendPerTarget() {
      reset();
      int previous = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
      int targets = GL30.glGenFramebuffers();
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, targets);
      int[] textures = {texture(), texture()};
      for (int i = 0; i < textures.length; i++) {
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, textures[i]);
         GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer)null);
         GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0 + i, GL11.GL_TEXTURE_2D, textures[i], 0);
      }

      GL20.glDrawBuffers(new int[]{GL30.GL_COLOR_ATTACHMENT0, GL30.GL_COLOR_ATTACHMENT1});
      GL11.glViewport(0, 0, SIZE, SIZE);
      GL11.glClearColor(1.0F, 0.0F, 0.0F, 1.0F);
      GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
      GL20.glUseProgram(program(TEXTURED_VERTEX, """
         #version 330 core
         layout(location = 0) out vec4 first;
         layout(location = 1) out vec4 second;
         void main() { first = vec4(0.0, 0.0, 1.0, 1.0); second = vec4(0.0, 0.0, 1.0, 1.0); }
         """));
      GL11.glDisable(GL11.GL_BLEND);
      GL30.glEnablei(GL11.GL_BLEND, 0);
      GL40.glBlendEquationi(0, GL14.GL_FUNC_ADD);
      GL40.glBlendFunci(0, GL11.GL_ONE, GL11.GL_ONE);
      GL30.glBindVertexArray(quad);
      GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
      GL30.glDisablei(GL11.GL_BLEND, 0);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, previous);
      GL20.glUseProgram(program(TEXTURED_VERTEX, TEXTURED_FRAGMENT));
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, textures[0]);
      GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
      checkPixel("first target blended", 8, 8, RED | BLUE);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, textures[1]);
      GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
      checkPixel("second target replaced", 8, 8, BLUE);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL20.glUseProgram(0);
   }

   private static void floatTargets(int framebuffer) {
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      int range = texture();
      GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RG32F, SIZE, SIZE, 0, GL30.GL_RG, GL11.GL_BYTE, (ByteBuffer)null);
      check("float texture format", GL30.GL_RG32F, GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT));
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      int layers = GL11.glGenTextures();
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, layers);
      GL12.glTexImage3D(GL30.GL_TEXTURE_2D_ARRAY, 0, GL30.GL_RGBA16F, SIZE, SIZE, 2, 0, GL11.GL_RGBA, GL11.GL_BYTE, (ByteBuffer)null);
      GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
      GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);

      int targets = GL30.glGenFramebuffers();
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, targets);
      GL32.glFramebufferTexture(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, range, 0);
      GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT1, layers, 0, 0);
      GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT2, layers, 0, 1);
      GL30.glBindVertexArray(GL30.glGenVertexArrays());
      GL11.glEnable(GL11.GL_BLEND);
      GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);

      GL20.glDrawBuffers(GL30.GL_COLOR_ATTACHMENT0);
      GL11.glViewport(0, 0, SIZE, SIZE);
      GL11.glClearColor(-512.0F, -512.0F, -512.0F, -512.0F);
      GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
      GL14.glBlendEquation(GL14.GL_MAX);
      int ranged = program(FULLSCREEN_VERTEX, RANGE_FRAGMENT);
      GL20.glUseProgram(ranged);
      GL20.glUniform2f(GL20.glGetUniformLocation(ranged, "range"), -5.0F, 3.0F);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
      GL20.glUniform2f(GL20.glGetUniformLocation(ranged, "range"), -9.0F, 7.0F);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

      GL20.glDrawBuffers(new int[]{GL30.GL_COLOR_ATTACHMENT1, GL30.GL_COLOR_ATTACHMENT2});
      reset();
      GL14.glBlendEquation(GL14.GL_FUNC_ADD);
      int layered = program(FULLSCREEN_VERTEX, LAYERS_FRAGMENT);
      GL20.glUseProgram(layered);
      GL20.glUniform1i(GL20.glGetUniformLocation(layered, "layers"), 1);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
      GL11.glDisable(GL11.GL_BLEND);

      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
      GL11.glViewport(0, 0, SIZE, SIZE);
      reset();
      int resolve = program(FULLSCREEN_VERTEX, RESOLVE_FRAGMENT);
      GL20.glUseProgram(resolve);
      GL20.glUniform1i(GL20.glGetUniformLocation(resolve, "range"), 0);
      GL20.glUniform1i(GL20.glGetUniformLocation(resolve, "layers"), 1);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
      checkPixel("float, layered and multiple targets", 8, 8, -1);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL30.glDeleteFramebuffers(targets);
   }

   private static void culling(int framebuffer) {
      GL11.glEnable(GL11.GL_CULL_FACE);
      GL11.glCullFace(GL11.GL_BACK);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
      GL11.glViewport(0, 0, SIZE, SIZE);
      reset();
      draw(1, 0, 0, 1, 0);
      checkPixel("culling stays on when a framebuffer is bound", 8, 8, 0);
      GL11.glEnable(GL11.GL_CULL_FACE);
      reset();
      draw(1, 0, 0, 1, 0);
      checkPixel("back faces are culled", 8, 8, 0);
      GL11.glCullFace(GL11.GL_FRONT);
      draw(1, 0, 0, 1, 0);
      checkPixel("front face culling keeps back faces", 8, 8, RED);
      GL11.glCullFace(GL11.GL_BACK);
      GL11.glFrontFace(GL11.GL_CW);
      reset();
      draw(0, 1, 0, 1, 0);
      checkPixel("clockwise front faces", 8, 8, GREEN);
      GL11.glFrontFace(GL11.GL_CCW);
      GL11.glDisable(GL11.GL_CULL_FACE);
   }

   private static void samplers() {
      int program = program(FULLSCREEN_VERTEX, CENTRE_FRAGMENT);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      int texture = GL11.glGenTextures();
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
      try (MemoryStack stack = MemoryStack.stackPush()) {
         ByteBuffer pixels = stack.malloc(8).putInt(0, RED).putInt(4, GREEN);
         GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 2, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
      }
      int sampler = GL33.glGenSamplers();
      GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
      GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
      GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
      GL33.glBindSampler(0, sampler);
      GL30.glBindVertexArray(quad);
      GL20.glUseProgram(program);
      GL20.glUniform1i(GL20.glGetUniformLocation(program, "image"), 0);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
      check("sampler object filter", 1, Math.abs(readRed(8, 8) - 128) < 4 ? 1 : 0);
      GL33.glBindSampler(0, 0);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
      int red = readRed(8, 8);
      check("texture filter without a sampler object", 1, red == 0 || red == 255 ? 1 : 0);
      GL33.glDeleteSamplers(sampler);
      GL11.glDeleteTextures(texture);
   }

   private static int readRed(int x, int y) {
      try (MemoryStack stack = MemoryStack.stackPush()) {
         ByteBuffer pixel = stack.calloc(4);
         GL11.glReadPixels(x, y, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
         return pixel.get(0) & 0xFF;
      }
   }

   private static void objects(int colour, int depth) {
      int buffer = GL15.glGenBuffers();
      GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
      GL15.glBufferData(GL15.GL_ARRAY_BUFFER, 48L, GL15.GL_STATIC_DRAW);
      check("buffer size", 48, GL15.glGetBufferParameteri(GL15.GL_ARRAY_BUFFER, GL15.GL_BUFFER_SIZE));
      ByteBuffer mapped = GL15.glMapBuffer(GL15.GL_ARRAY_BUFFER, GL15.GL_WRITE_ONLY);
      check("mapped buffer capacity", 48, mapped == null ? 0 : mapped.remaining());
      check("buffer is mapped", 1, GL15.glGetBufferParameteri(GL15.GL_ARRAY_BUFFER, GL15.GL_BUFFER_MAPPED));
      GL15.glUnmapBuffer(GL15.GL_ARRAY_BUFFER);
      check("buffer is unmapped", 0, GL15.glGetBufferParameteri(GL15.GL_ARRAY_BUFFER, GL15.GL_BUFFER_MAPPED));
      GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
      ByteBuffer pixels = GL15.glMapBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, GL15.GL_WRITE_ONLY);
      check("mapped pixel buffer capacity", 48, pixels == null ? 0 : pixels.remaining());
      GL15.glUnmapBuffer(GL21.GL_PIXEL_UNPACK_BUFFER);
      GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
      GL15.glDeleteBuffers(buffer);

      check("texture name", 1, GL11.glIsTexture(colour) ? 1 : 0);
      check("unknown texture name", 0, GL11.glIsTexture(1 << 28) ? 1 : 0);
      check("colour attachment type", GL11.GL_TEXTURE, GL30.glGetFramebufferAttachmentParameteri(0x8D40, 0x8CE0, 0x8CD0));
      check("colour attachment name", colour, GL30.glGetFramebufferAttachmentParameteri(0x8D40, 0x8CE0, 0x8CD1));
      check("depth attachment name", depth, GL30.glGetFramebufferAttachmentParameteri(0x8D40, 0x8D00, 0x8CD1));
      check("red bits", 8, GL30.glGetFramebufferAttachmentParameteri(0x8D40, 0x8CE0, 0x8212));
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, colour);
      check("texture filter query", GL11.GL_NEAREST, GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER));
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
   }

   private static void fragmentLocations() {
      int program = GL20.glCreateProgram();
      attach(program, GL20.GL_VERTEX_SHADER, FULLSCREEN_VERTEX);
      attach(program, GL20.GL_FRAGMENT_SHADER, SWAPPED_FRAGMENT);
      GL30.glBindFragDataLocation(program, 1, "first");
      GL30.glBindFragDataLocation(program, 0, "second");
      GL20.glLinkProgram(program);
      int[] shaders = new int[4];
      int[] count = new int[1];
      GL20.glGetAttachedShaders(program, count, shaders);
      check("attached shaders", 2, count[0]);
      check("shader source", 1, GL20.glGetShaderSource(shaders[1]).contains("second") ? 1 : 0);
      reset();
      GL30.glBindVertexArray(quad);
      GL20.glUseProgram(program);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
      checkPixel("bound fragment output", 8, 8, GREEN);
   }

   private static void attach(int program, int type, String source) {
      int shader = GL20.glCreateShader(type);
      GL20.glShaderSource(shader, source);
      GL20.glCompileShader(shader);
      GL20.glAttachShader(program, shader);
   }

   private static float[] strip(float left, float bottom, float right, float top) {
      return new float[]{left, bottom, left, top, right, bottom, right, top};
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

   private static void checkAlpha(String name, int x, int expected) {
      try (MemoryStack stack = MemoryStack.stackPush()) {
         ByteBuffer pixel = stack.calloc(4);
         GL11.glReadPixels(x, 8, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
         check(name, expected, pixel.get(3) & 0xFF);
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
