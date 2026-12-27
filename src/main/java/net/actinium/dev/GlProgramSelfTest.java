package net.actinium.dev;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.nio.FloatBuffer;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class GlProgramSelfTest {
   private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/GlProgramSelfTest");
   private static final int GL_VERTEX_SHADER = 0x8B31;
   private static final int GL_FRAGMENT_SHADER = 0x8B30;
   private static final int GL_COMPILE_STATUS = 0x8B81;
   private static final int GL_LINK_STATUS = 0x8B82;
   private static final int GL_TEXTURE0 = 0x84C0;

   private static final String LEGACY_VERTEX = """
      #version 120
      varying vec2 uv;
      void main() {
          gl_Position = ftransform();
          gl_FrontColor = gl_Color;
          uv = gl_MultiTexCoord0.st;
      }
      """;
   private static final String LEGACY_FRAGMENT = """
      #version 120
      uniform sampler2D texture;
      uniform vec4 tint;
      varying vec2 uv;
      void main() {
          gl_FragColor = texture2D(texture, uv) * gl_Color * tint;
      }
      """;
   private static final String MODERN_VERTEX = """
      #version 330 core
      in vec3 Position;
      in vec4 Color;
      uniform mat4 uMVP;
      uniform float uScale[2];
      out vec4 vColor;
      void main() {
          gl_Position = uMVP * vec4(Position.xy * uScale[1], Position.z, 1.0);
          vColor = Color;
      }
      """;
   private static final String MODERN_FRAGMENT = """
      #version 330 core
      in vec4 vColor;
      uniform ivec2 uStripes;
      out vec4 fragColor;
      void main() {
          bool stripe = (int(gl_FragCoord.x) / uStripes.x) % 2 == 0;
          fragColor = stripe ? vColor : vec4(vColor.rgb * 0.25, 1.0);
      }
      """;

   private static final int GL_GEOMETRY_SHADER = 0x8DD9;
   private static final int GL_ARRAY_BUFFER = 0x8892;
   private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
   private static final int GL_STATIC_DRAW = 0x88E4;
   private static final int GL_FLOAT = 0x1406;
   private static final int GL_UNSIGNED_BYTE = 0x1401;
   private static final int GL_UNSIGNED_SHORT = 0x1403;
   private static final int GL_TRIANGLE_FAN = 6;

   private static final String GEOMETRY_VERTEX = """
      #version 330
      in vec3 Position;
      in vec4 Color;
      out vec4 vColor;
      void main() { gl_Position = vec4(Position, 1.0); vColor = Color; }
      """;
   private static final String GEOMETRY_SHADER = """
      #version 330
      layout(triangles) in;
      layout(triangle_strip, max_vertices = 6) out;
      in vec4 vColor[];
      uniform mat4 uMVP;
      out vec4 gColor;
      void main() {
          for (int copy = 0; copy < 2; copy++) {
              for (int i = 0; i < 3; i++) {
                  gl_Position = uMVP * (gl_in[i].gl_Position + vec4(float(copy) * 55.0, 0.0, 0.0, 0.0));
                  gColor = copy == 0 ? vColor[i] : vec4(1.0) - vColor[i] + vec4(0.0, 0.0, 0.0, 1.0);
                  EmitVertex();
              }
              EndPrimitive();
          }
      }
      """;
   private static final String GEOMETRY_FRAGMENT = """
      #version 330
      in vec4 gColor;
      out vec4 fragColor;
      void main() { fragColor = gColor; }
      """;
   private static final String RAW_VERTEX = """
      #version 330
      layout(location = 0) in vec2 aPos;
      layout(location = 1) in vec4 aColor;
      uniform mat4 uMVP;
      out vec4 vColor;
      void main() { gl_Position = uMVP * vec4(aPos, 0.0, 1.0); vColor = aColor; }
      """;
   private static final String RAW_FRAGMENT = """
      #version 330
      in vec4 vColor;
      out vec4 fragColor;
      void main() { fragColor = vColor; }
      """;
   private static final String FIXED_VERTEX = """
      #version 120
      varying vec3 dir;
      varying float light;
      void main() {
          gl_Position = ftransform();
          gl_TexCoord[0] = gl_MultiTexCoord0;
          dir = vec3(gl_MultiTexCoord0.st * 2.0 - 1.0, 0.5);
          light = max(dot(normalize(vec3(0.0, 0.0, 1.0)), normalize(gl_LightSource[0].position.xyz)), 0.0) * 0.0
              + gl_FrontLightModelProduct.sceneColor.r + gl_LightSource[0].diffuse.r;
      }
      """;
   private static final String FIXED_FRAGMENT = """
      #version 120
      uniform samplerCube env;
      uniform sampler2D layers[2];
      uniform int which;
      varying vec3 dir;
      varying float light;
      void main() {
          vec4 base = texture2D(layers[which], gl_TexCoord[0].st);
          gl_FragColor = vec4(mix(base.rgb, textureCube(env, dir).rgb, 0.3) * light, 1.0);
      }
      """;

   private static int bufferProgram = -1;
   private static int bufferArray;
   private static int counterBuffer;
   private static int storageTexture;
   private static int bufferFrames;
   private static int typedProgram = -1;
   private static int typedFrames;
   private static int typedArray;
   private static final int[] typedTextures = new int[8];
   private static int lwjglProgram = -1;
   private static int lwjglArray;
   private static int lwjglMvp;
   private static int geometryProgram;
   private static int rawProgram;
   private static int fixedProgram;
   private static int rawArray;
   private static int legacyProgram = -1;
   private static int modernProgram = -1;
   private static VertexBuffer cached;
   private static int frames;
   private static boolean failed;

   private GlProgramSelfTest() {
   }

   public static boolean enabled() {
      return Boolean.getBoolean("actinium.glProgramTest");
   }

   public static void render() {
      if (failed) {
         return;
      }

      try {
         if (legacyProgram < 0) {
            TextureTransferTest.run();
            legacyProgram = build("legacy", LEGACY_VERTEX, LEGACY_FRAGMENT);
            modernProgram = build("modern", MODERN_VERTEX, MODERN_FRAGMENT);
            geometryProgram = build("geometry", GEOMETRY_VERTEX, GEOMETRY_SHADER, GEOMETRY_FRAGMENT);
            rawProgram = build("raw", RAW_VERTEX, RAW_FRAGMENT);
            fixedProgram = build("fixed", FIXED_VERTEX, FIXED_FRAGMENT);
            if (legacyProgram == 0 || modernProgram == 0 || geometryProgram == 0 || rawProgram == 0 || fixedProgram == 0) {
               failed = true;
               return;
            }
         }

         RenderSystem.disableDepthTest();
         RenderSystem.disableCull();
         RenderSystem.enableBlend();
         RenderSystem.defaultBlendFunc();
         drawLegacy();
         drawModern();
         drawCached();
         drawGeometry();
         drawRaw();
         drawFixed();
         drawLwjgl();
         drawBuffers();
         drawTyped();
         drawTargets();
         runCompute();
         ConverterSelfTest.tick();
         GlStateManager._glUseProgram(0);
         RenderSystem.enableDepthTest();
         if (++frames == 120) {
            LOGGER.info("GL program self-test drew 120 frames through converted programs");
         }
      } catch (RuntimeException e) {
         failed = true;
         LOGGER.error("GL program self-test failed", e);
      }
   }

   private static int build(String name, String vertexSource, String fragmentSource) {
      return build(name, vertexSource, null, fragmentSource);
   }

   private static int build(String name, String vertexSource, String geometrySource, String fragmentSource) {
      int geometry = 0;
      if (geometrySource != null) {
         geometry = GlStateManager.glCreateShader(GL_GEOMETRY_SHADER);
         GlStateManager.glShaderSource(geometry, List.of(geometrySource));
         GlStateManager.glCompileShader(geometry);
         if (GlStateManager.glGetShaderi(geometry, GL_COMPILE_STATUS) == 0) {
            LOGGER.error("{} geometry shader did not compile: {}", name, GlStateManager.glGetShaderInfoLog(geometry, 4096));
            return 0;
         }
      }

      int vertex = GlStateManager.glCreateShader(GL_VERTEX_SHADER);
      GlStateManager.glShaderSource(vertex, List.of(vertexSource));
      GlStateManager.glCompileShader(vertex);
      int fragment = GlStateManager.glCreateShader(GL_FRAGMENT_SHADER);
      GlStateManager.glShaderSource(fragment, List.of(fragmentSource));
      GlStateManager.glCompileShader(fragment);
      if (GlStateManager.glGetShaderi(vertex, GL_COMPILE_STATUS) == 0 || GlStateManager.glGetShaderi(fragment, GL_COMPILE_STATUS) == 0) {
         LOGGER.error("{} shaders did not compile: {} {}", name, GlStateManager.glGetShaderInfoLog(vertex, 4096), GlStateManager.glGetShaderInfoLog(fragment, 4096));
         return 0;
      }

      int program = GlStateManager.glCreateProgram();
      GlStateManager.glAttachShader(program, vertex);
      GlStateManager.glAttachShader(program, fragment);
      if (geometry != 0) {
         GlStateManager.glAttachShader(program, geometry);
      }
      GlStateManager.glLinkProgram(program);
      GlStateManager.glDeleteShader(vertex);
      GlStateManager.glDeleteShader(fragment);
      if (GlStateManager.glGetProgrami(program, GL_LINK_STATUS) == 0) {
         LOGGER.error("{} program did not link: {}", name, GlStateManager.glGetProgramInfoLog(program, 4096));
         return 0;
      }

      LOGGER.info("{} program {} linked through the GL program converter", name, program);
      return program;
   }

   private static void drawLegacy() {
      GlStateManager._glUseProgram(legacyProgram);
      int texture = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getId();
      GlStateManager._activeTexture(GL_TEXTURE0);
      GlStateManager._bindTexture(texture);
      GlStateManager._glUniform1i(GlStateManager._glGetUniformLocation(legacyProgram, "texture"), 0);
      try (MemoryStack stack = MemoryStack.stackPush()) {
         GlStateManager._glUniform4(GlStateManager._glGetUniformLocation(legacyProgram, "tint"), stack.floats(1.0F, 0.6F, 0.6F, 1.0F));
      }

      BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
      builder.addVertex(10.0F, 10.0F, 0.0F).setUv(0.0F, 0.0F).setColor(255, 255, 255, 255);
      builder.addVertex(10.0F, 110.0F, 0.0F).setUv(0.0F, 0.5F).setColor(255, 255, 255, 255);
      builder.addVertex(110.0F, 110.0F, 0.0F).setUv(0.5F, 0.5F).setColor(255, 255, 255, 255);
      builder.addVertex(110.0F, 10.0F, 0.0F).setUv(0.5F, 0.0F).setColor(255, 255, 255, 255);
      BufferUploader.draw(builder.buildOrThrow());
   }

   private static void drawModern() {
      GlStateManager._glUseProgram(modernProgram);
      Matrix4f mvp = new Matrix4f(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix());
      try (MemoryStack stack = MemoryStack.stackPush()) {
         FloatBuffer matrix = mvp.get(stack.mallocFloat(16));
         GlStateManager._glUniformMatrix4(GlStateManager._glGetUniformLocation(modernProgram, "uMVP"), false, matrix);
         GlStateManager._glUniform1(GlStateManager._glGetUniformLocation(modernProgram, "uScale"), stack.floats(0.5F, 1.0F));
         GlStateManager._glUniform2(GlStateManager._glGetUniformLocation(modernProgram, "uStripes"), stack.ints(8, 0));
      }

      BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
      builder.addVertex(130.0F, 10.0F, 0.0F).setColor(255, 0, 0, 255);
      builder.addVertex(130.0F, 110.0F, 0.0F).setColor(0, 255, 0, 255);
      builder.addVertex(230.0F, 110.0F, 0.0F).setColor(0, 0, 255, 255);
      builder.addVertex(230.0F, 10.0F, 0.0F).setColor(255, 255, 0, 255);
      BufferUploader.draw(builder.buildOrThrow());
   }

   private static FloatBuffer mvp(MemoryStack stack) {
      return new Matrix4f(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).get(stack.mallocFloat(16));
   }

   private static void drawGeometry() {
      GlStateManager._glUseProgram(geometryProgram);
      try (MemoryStack stack = MemoryStack.stackPush()) {
         GlStateManager._glUniformMatrix4(GlStateManager._glGetUniformLocation(geometryProgram, "uMVP"), false, mvp(stack));
      }

      BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
      builder.addVertex(10.0F, 130.0F, 0.0F).setColor(255, 0, 0, 255);
      builder.addVertex(10.0F, 230.0F, 0.0F).setColor(0, 255, 0, 255);
      builder.addVertex(50.0F, 230.0F, 0.0F).setColor(0, 0, 255, 255);
      builder.addVertex(50.0F, 130.0F, 0.0F).setColor(255, 255, 0, 255);
      BufferUploader.draw(builder.buildOrThrow());
   }

   private static void drawRaw() {
      if (rawArray == 0) {
         rawArray = GlStateManager._glGenVertexArrays();
         GlStateManager._glBindVertexArray(rawArray);
         int vertices = GlStateManager._glGenBuffers();
         GlStateManager._glBindBuffer(GL_ARRAY_BUFFER, vertices);
         try (MemoryStack stack = MemoryStack.stackPush()) {
            java.nio.ByteBuffer data = stack.malloc(4 * 12);
            float[][] corners = {{130, 130}, {130, 230}, {230, 230}, {230, 130}};
            int[] colors = {0xFF0000FF, 0xFF00FF00, 0xFFFF0000, 0xFFFFFFFF};
            for (int i = 0; i < 4; i++) {
               data.putFloat(corners[i][0]).putFloat(corners[i][1]).putInt(colors[i]);
            }
            data.flip();
            GlStateManager._glBufferData(GL_ARRAY_BUFFER, data, GL_STATIC_DRAW);
            int indices = GlStateManager._glGenBuffers();
            GlStateManager._glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, indices);
            java.nio.ByteBuffer index = stack.malloc(8);
            index.putShort((short)0).putShort((short)1).putShort((short)2).putShort((short)3).flip();
            GlStateManager._glBufferData(GL_ELEMENT_ARRAY_BUFFER, index, GL_STATIC_DRAW);
         }

         GlStateManager._enableVertexAttribArray(0);
         GlStateManager._vertexAttribPointer(0, 2, GL_FLOAT, false, 12, 0L);
         GlStateManager._enableVertexAttribArray(1);
         GlStateManager._vertexAttribPointer(1, 4, GL_UNSIGNED_BYTE, true, 12, 8L);
         GlStateManager._glBindVertexArray(0);
      }

      GlStateManager._glUseProgram(rawProgram);
      try (MemoryStack stack = MemoryStack.stackPush()) {
         GlStateManager._glUniformMatrix4(GlStateManager._glGetUniformLocation(rawProgram, "uMVP"), false, mvp(stack));
      }

      GlStateManager._glBindVertexArray(rawArray);
      GlStateManager._drawElements(GL_TRIANGLE_FAN, 4, GL_UNSIGNED_SHORT, 0L);
      GlStateManager._glBindVertexArray(0);
      BufferUploader.invalidate();
   }

   private static void drawFixed() {
      GlStateManager._glUseProgram(fixedProgram);
      int atlas = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getId();
      int title = Minecraft.getInstance().getTextureManager().getTexture(net.minecraft.resources.ResourceLocation.withDefaultNamespace("textures/gui/title/background/panorama_0.png")).getId();
      GlStateManager._activeTexture(GL_TEXTURE0);
      GlStateManager._bindTexture(atlas);
      GlStateManager._activeTexture(GL_TEXTURE0 + 1);
      GlStateManager._bindTexture(title);
      GlStateManager._activeTexture(GL_TEXTURE0);
      GlStateManager._glUniform1i(GlStateManager._glGetUniformLocation(fixedProgram, "layers[0]"), 0);
      GlStateManager._glUniform1i(GlStateManager._glGetUniformLocation(fixedProgram, "layers[1]"), 1);
      GlStateManager._glUniform1i(GlStateManager._glGetUniformLocation(fixedProgram, "env"), 1);
      GlStateManager._glUniform1i(GlStateManager._glGetUniformLocation(fixedProgram, "which"), 1);
      BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
      builder.addVertex(250.0F, 130.0F, 0.0F).setUv(0.0F, 0.0F).setColor(255, 255, 255, 255);
      builder.addVertex(250.0F, 230.0F, 0.0F).setUv(0.0F, 1.0F).setColor(255, 255, 255, 255);
      builder.addVertex(350.0F, 230.0F, 0.0F).setUv(1.0F, 1.0F).setColor(255, 255, 255, 255);
      builder.addVertex(350.0F, 130.0F, 0.0F).setUv(1.0F, 0.0F).setColor(255, 255, 255, 255);
      BufferUploader.draw(builder.buildOrThrow());
   }

   private static final String BUFFER_FRAGMENT = """
      #version 430
      layout(binding = 0, offset = 0) uniform atomic_uint fragments;
      layout(binding = 0, rgba8) uniform writeonly image2D target;
      layout(std140, binding = 1) uniform Palette { vec4 color; } palette;
      layout(std430, binding = 2) readonly buffer Tint { vec4 tint; };
      in vec4 vColor;
      out vec4 fragColor;
      void main() {
          atomicCounterIncrement(fragments);
          imageStore(target, ivec2(gl_FragCoord.xy) % ivec2(64), vec4(1.0, 0.0, 0.0, 1.0));
          fragColor = vec4(palette.color.rgb * tint.rgb, 1.0);
      }
      """;

   private static void drawBuffers() {
      try {
         if (bufferProgram < 0) {
            bufferProgram = 0;
            int vertex = org.lwjgl.opengl.GL20.glCreateShader(GL_VERTEX_SHADER);
            org.lwjgl.opengl.GL20.glShaderSource(vertex, RAW_VERTEX);
            org.lwjgl.opengl.GL20.glCompileShader(vertex);
            int fragment = org.lwjgl.opengl.GL20.glCreateShader(GL_FRAGMENT_SHADER);
            org.lwjgl.opengl.GL20.glShaderSource(fragment, BUFFER_FRAGMENT);
            org.lwjgl.opengl.GL20.glCompileShader(fragment);
            int program = org.lwjgl.opengl.GL20.glCreateProgram();
            org.lwjgl.opengl.GL20.glAttachShader(program, vertex);
            org.lwjgl.opengl.GL20.glAttachShader(program, fragment);
            org.lwjgl.opengl.GL20.glLinkProgram(program);
            if (org.lwjgl.opengl.GL20.glGetProgrami(program, GL_LINK_STATUS) == 0) {
               LOGGER.error("buffer program did not link: {}", org.lwjgl.opengl.GL20.glGetProgramInfoLog(program));
               return;
            }

            int ubo = org.lwjgl.opengl.GL15.glGenBuffers();
            org.lwjgl.opengl.GL15.glBindBuffer(0x8A11, ubo);
            org.lwjgl.opengl.GL15.glBufferData(0x8A11, new float[]{0.0F, 0.5F, 1.0F, 1.0F}, GL_STATIC_DRAW);
            org.lwjgl.opengl.GL30.glBindBufferBase(0x8A11, 1, ubo);
            int ssbo = org.lwjgl.opengl.GL15.glGenBuffers();
            org.lwjgl.opengl.GL15.glBindBuffer(0x90D2, ssbo);
            org.lwjgl.opengl.GL15.glBufferData(0x90D2, new float[]{1.0F, 1.0F, 0.0F, 1.0F}, GL_STATIC_DRAW);
            org.lwjgl.opengl.GL30.glBindBufferBase(0x90D2, 2, ssbo);
            counterBuffer = org.lwjgl.opengl.GL15.glGenBuffers();
            org.lwjgl.opengl.GL15.glBindBuffer(0x92C0, counterBuffer);
            org.lwjgl.opengl.GL15.glBufferData(0x92C0, new int[]{0}, GL_STATIC_DRAW);
            org.lwjgl.opengl.GL30.glBindBufferBase(0x92C0, 0, counterBuffer);
            storageTexture = org.lwjgl.opengl.GL11.glGenTextures();
            org.lwjgl.opengl.GL11.glBindTexture(0x0DE1, storageTexture);
            org.lwjgl.opengl.GL11.glTexImage2D(0x0DE1, 0, 0x8058, 64, 64, 0, 0x1908, GL_UNSIGNED_BYTE, (java.nio.ByteBuffer)null);
            org.lwjgl.opengl.GL42.glBindImageTexture(0, storageTexture, 0, false, 0, 0x88B9, 0x8058);
            int uniformBlock = org.lwjgl.opengl.GL31.glGetUniformBlockIndex(program, "Palette");
            LOGGER.info("buffer program {} linked through LWJGL routing; Palette block index {}, size {} bytes", program, uniformBlock,
               org.lwjgl.opengl.GL31.glGetActiveUniformBlocki(program, uniformBlock, 0x8A40));

            bufferArray = org.lwjgl.opengl.GL30.glGenVertexArrays();
            org.lwjgl.opengl.GL30.glBindVertexArray(bufferArray);
            int vertices = org.lwjgl.opengl.GL15.glGenBuffers();
            org.lwjgl.opengl.GL15.glBindBuffer(GL_ARRAY_BUFFER, vertices);
            org.lwjgl.opengl.GL15.glBufferData(GL_ARRAY_BUFFER, new float[]{
               370, 10, 1, 1, 1, 1, 370, 60, 1, 1, 1, 1, 420, 10, 1, 1, 1, 1, 420, 60, 1, 1, 1, 1
            }, GL_STATIC_DRAW);
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(0);
            org.lwjgl.opengl.GL20.glVertexAttribPointer(0, 2, GL_FLOAT, false, 24, 0L);
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(1);
            org.lwjgl.opengl.GL20.glVertexAttribPointer(1, 4, GL_FLOAT, false, 24, 8L);
            org.lwjgl.opengl.GL30.glBindVertexArray(0);
            bufferProgram = program;
         }

         if (bufferProgram == 0) {
            return;
         }

         org.lwjgl.opengl.GL15.glBindBuffer(0x92C0, counterBuffer);
         if (++bufferFrames == 60) {
            int[] count = new int[1];
            org.lwjgl.opengl.GL15.glGetBufferSubData(0x92C0, 0, count);
            LOGGER.info("atomic counter read back {} fragment(s) from the previous frames", count[0]);
         }

         if (bufferFrames == 90) {
            org.lwjgl.opengl.GL15.glBufferSubData(0x92C0, 0, new int[]{0});
         }

         org.lwjgl.opengl.GL20.glUseProgram(bufferProgram);
         try (MemoryStack stack = MemoryStack.stackPush()) {
            org.lwjgl.opengl.GL20.glUniformMatrix4fv(org.lwjgl.opengl.GL20.glGetUniformLocation(bufferProgram, "uMVP"), false, mvp(stack));
         }
         org.lwjgl.opengl.GL30.glBindVertexArray(bufferArray);
         org.lwjgl.opengl.GL11.glDrawArrays(5, 0, 4);
         org.lwjgl.opengl.GL30.glBindVertexArray(0);
         org.lwjgl.opengl.GL20.glUseProgram(0);
         if (bufferFrames == 90) {
            int[] count = new int[1];
            org.lwjgl.opengl.GL15.glBindBuffer(0x92C0, counterBuffer);
            org.lwjgl.opengl.GL15.glGetBufferSubData(0x92C0, 0, count);
            LOGGER.info("atomic counter read back {} fragment(s) from the draw just made", count[0]);
         }
         BufferUploader.invalidate();

         GlStateManager._glUseProgram(legacyProgram);
         GlStateManager._activeTexture(GL_TEXTURE0);
         GlStateManager._bindTexture(storageTexture);
         GlStateManager._glUniform1i(GlStateManager._glGetUniformLocation(legacyProgram, "texture"), 0);
         try (MemoryStack stack = MemoryStack.stackPush()) {
            GlStateManager._glUniform4(GlStateManager._glGetUniformLocation(legacyProgram, "tint"), stack.floats(1.0F, 1.0F, 1.0F, 1.0F));
         }
         BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
         builder.addVertex(370.0F, 65.0F, 0.0F).setUv(0.0F, 0.0F).setColor(255, 255, 255, 255);
         builder.addVertex(370.0F, 115.0F, 0.0F).setUv(0.0F, 1.0F).setColor(255, 255, 255, 255);
         builder.addVertex(420.0F, 115.0F, 0.0F).setUv(1.0F, 1.0F).setColor(255, 255, 255, 255);
         builder.addVertex(420.0F, 65.0F, 0.0F).setUv(1.0F, 0.0F).setColor(255, 255, 255, 255);
         BufferUploader.draw(builder.buildOrThrow());
      } catch (RuntimeException | LinkageError e) {
         bufferProgram = 0;
         LOGGER.error("buffer self-test could not run", e);
      }
   }

   private static final String TYPED_VERTEX = """
      #version 330
      layout(location = 0) in vec2 aPos;
      layout(location = 1) in vec2 aUv;
      uniform mat4 uMVP;
      uniform vec2 uOffset;
      out vec2 vUv;
      void main() { gl_Position = uMVP * vec4(aPos + uOffset, 0.0, 1.0); vUv = aUv; }
      """;
   private static final String TYPED_FRAGMENT = """
      #version 430
      in vec2 vUv;
      out vec4 fragColor;
      uniform int mode;
      uniform samplerCube cube;
      uniform sampler3D volume;
      uniform sampler2DArray layers;
      uniform isampler2D ints;
      uniform samplerBuffer texels;
      uniform sampler1D ramp;
      uniform samplerCube target;
      uniform sampler2DArray scratch;
      void main() {
          vec2 uv = vUv;
          if (mode == 0) {
              vec3 d = uv.x < 0.5 ? (uv.y < 0.5 ? vec3(1.0, 0.0, 0.0) : vec3(-1.0, 0.0, 0.0)) : (uv.y < 0.5 ? vec3(0.0, 1.0, 0.0) : vec3(0.0, 0.0, 1.0));
              fragColor = texture(cube, d);
          } else if (mode == 1) {
              fragColor = texture(volume, vec3(0.5, 0.5, uv.x));
          } else if (mode == 2) {
              fragColor = texture(layers, vec3(uv, floor(uv.x * 3.0)));
          } else if (mode == 3) {
              ivec4 v = texelFetch(ints, ivec2(min(uv * 2.0, vec2(1.0))), 0);
              fragColor = vec4(v) / 1000.0;
          } else if (mode == 4) {
              fragColor = texelFetch(texels, int(uv.x * 4.0));
          } else if (mode == 5) {
              fragColor = texture(ramp, uv.x);
          } else if (mode == 6) {
              vec3 d = uv.x < 0.5 ? (uv.y < 0.5 ? vec3(1.0, 0.0, 0.0) : vec3(-1.0, 0.0, 0.0)) : (uv.y < 0.5 ? vec3(0.0, 1.0, 0.0) : vec3(0.0, 0.0, 1.0));
              fragColor = texture(target, d);
          } else {
              fragColor = texture(scratch, vec3(uv, 1.0));
          }
      }
      """;

   private static final String STORE_FRAGMENT = """
      #version 430
      layout(binding = 1, rgba8) uniform writeonly image2DArray scratchImage;
      in vec2 vUv;
      out vec4 fragColor;
      void main() {
          imageStore(scratchImage, ivec3(0, 0, 1), vec4(1.0, 0.5, 0.0, 1.0));
          fragColor = vec4(0.0);
      }
      """;
   private static int storeProgram;

   private static final String COMPUTE_SHADER = """
      #version 430
      layout(local_size_x = 64) in;
      layout(std430, binding = 3) buffer Results { uint values[]; };
      uniform uint uScale;
      void main() { values[gl_GlobalInvocationID.x] = gl_GlobalInvocationID.x * uScale + 1u; }
      """;
   private static int computeFrames;

   private static void reportCompute(String kind, int program, int buffer, int scale) {
      int[] values = new int[256];
      org.lwjgl.opengl.GL15.glBindBuffer(0x90D2, buffer);
      org.lwjgl.opengl.GL15.glGetBufferSubData(0x90D2, 0, values);
      int wrong = 0;
      for (int i = 0; i < values.length; i++) {
         if (values[i] != i * scale + 1) {
            wrong++;
         }
      }
      LOGGER.info("compute program {} {} dispatch of 256 invocations: values[0]={}, values[255]={}, {} wrong",
            program, kind, values[0], values[255], wrong);
   }

   private static void runCompute() {
      if (++computeFrames != 30 || !net.actinium.ActiniumMixinPlugin.rendererMode()) {
         return;
      }
      try {
         int shader = org.lwjgl.opengl.GL20.glCreateShader(0x91B9);
         org.lwjgl.opengl.GL20.glShaderSource(shader, COMPUTE_SHADER);
         org.lwjgl.opengl.GL20.glCompileShader(shader);
         int program = org.lwjgl.opengl.GL20.glCreateProgram();
         org.lwjgl.opengl.GL20.glAttachShader(program, shader);
         org.lwjgl.opengl.GL20.glLinkProgram(program);
         if (org.lwjgl.opengl.GL20.glGetProgrami(program, GL_LINK_STATUS) == 0) {
            LOGGER.error("compute program did not link: {}", org.lwjgl.opengl.GL20.glGetProgramInfoLog(program));
            return;
         }
         int buffer = org.lwjgl.opengl.GL15.glGenBuffers();
         org.lwjgl.opengl.GL15.glBindBuffer(0x90D2, buffer);
         org.lwjgl.opengl.GL15.glBufferData(0x90D2, new int[256], 0x88EA);
         org.lwjgl.opengl.GL30.glBindBufferBase(0x90D2, 3, buffer);
         org.lwjgl.opengl.GL20.glUseProgram(program);
         org.lwjgl.opengl.GL30.glUniform1ui(org.lwjgl.opengl.GL20.glGetUniformLocation(program, "uScale"), 3);
         org.lwjgl.opengl.GL43.glDispatchCompute(4, 1, 1);
         org.lwjgl.opengl.GL42.glMemoryBarrier(0x2000);
         org.lwjgl.opengl.GL20.glUseProgram(0);
         reportCompute("direct", program, buffer, 3);

         int arguments = org.lwjgl.opengl.GL15.glGenBuffers();
         org.lwjgl.opengl.GL15.glBindBuffer(0x90EE, arguments);
         org.lwjgl.opengl.GL15.glBufferData(0x90EE, new int[]{0, 4, 1, 1}, 0x88E4);
         org.lwjgl.opengl.GL20.glUseProgram(program);
         org.lwjgl.opengl.GL30.glUniform1ui(org.lwjgl.opengl.GL20.glGetUniformLocation(program, "uScale"), 5);
         org.lwjgl.opengl.GL43.glDispatchComputeIndirect(4L);
         org.lwjgl.opengl.GL42.glMemoryBarrier(0x2000);
         org.lwjgl.opengl.GL20.glUseProgram(0);
         org.lwjgl.opengl.GL15.glBindBuffer(0x90EE, 0);
         reportCompute("indirect", program, buffer, 5);
         org.lwjgl.opengl.GL15.glDeleteBuffers(arguments);
      } catch (RuntimeException | LinkageError e) {
         LOGGER.error("compute self-test could not run", e);
      }
   }

   private static int link(String vertexSource, String fragmentSource) {
      int vertex = org.lwjgl.opengl.GL20.glCreateShader(GL_VERTEX_SHADER);
      org.lwjgl.opengl.GL20.glShaderSource(vertex, vertexSource);
      org.lwjgl.opengl.GL20.glCompileShader(vertex);
      int fragment = org.lwjgl.opengl.GL20.glCreateShader(GL_FRAGMENT_SHADER);
      org.lwjgl.opengl.GL20.glShaderSource(fragment, fragmentSource);
      org.lwjgl.opengl.GL20.glCompileShader(fragment);
      int program = org.lwjgl.opengl.GL20.glCreateProgram();
      org.lwjgl.opengl.GL20.glAttachShader(program, vertex);
      org.lwjgl.opengl.GL20.glAttachShader(program, fragment);
      org.lwjgl.opengl.GL20.glLinkProgram(program);
      if (org.lwjgl.opengl.GL20.glGetProgrami(program, GL_LINK_STATUS) == 0) {
         LOGGER.error("program did not link: {}", org.lwjgl.opengl.GL20.glGetProgramInfoLog(program));
         return 0;
      }
      return program;
   }

   private static int typedTexture(int target) {
      int texture = org.lwjgl.opengl.GL11.glGenTextures();
      org.lwjgl.opengl.GL11.glBindTexture(target, texture);
      org.lwjgl.opengl.GL11.glTexParameteri(target, 0x2801, 0x2600);
      org.lwjgl.opengl.GL11.glTexParameteri(target, 0x2800, 0x2600);
      return texture;
   }

   private static java.nio.ByteBuffer rgba(int... colors) {
      java.nio.ByteBuffer buffer = org.lwjgl.BufferUtils.createByteBuffer(colors.length * 4);
      for (int color : colors) {
         buffer.put((byte)(color >>> 24)).put((byte)(color >>> 16)).put((byte)(color >>> 8)).put((byte)color);
      }
      return buffer.flip();
   }

   private static void drawTyped() {
      try {
         if (typedProgram < 0) {
            typedProgram = 0;
            int vertex = org.lwjgl.opengl.GL20.glCreateShader(GL_VERTEX_SHADER);
            org.lwjgl.opengl.GL20.glShaderSource(vertex, TYPED_VERTEX);
            org.lwjgl.opengl.GL20.glCompileShader(vertex);
            int fragment = org.lwjgl.opengl.GL20.glCreateShader(GL_FRAGMENT_SHADER);
            org.lwjgl.opengl.GL20.glShaderSource(fragment, TYPED_FRAGMENT);
            org.lwjgl.opengl.GL20.glCompileShader(fragment);
            int program = org.lwjgl.opengl.GL20.glCreateProgram();
            org.lwjgl.opengl.GL20.glAttachShader(program, vertex);
            org.lwjgl.opengl.GL20.glAttachShader(program, fragment);
            org.lwjgl.opengl.GL20.glLinkProgram(program);
            if (org.lwjgl.opengl.GL20.glGetProgrami(program, GL_LINK_STATUS) == 0) {
               LOGGER.error("typed program did not link: {}", org.lwjgl.opengl.GL20.glGetProgramInfoLog(program));
               return;
            }

            typedTextures[0] = typedTexture(0x8513);
            int[] faces = {0xFF0000FF, 0x00FF00FF, 0x0000FFFF, 0xFFFF00FF, 0xFF00FFFF, 0x00FFFFFF};
            for (int face = 0; face < 6; face++) {
               org.lwjgl.opengl.GL11.glTexImage2D(0x8515 + face, 0, 0x8058, 1, 1, 0, 0x1908, GL_UNSIGNED_BYTE, rgba(faces[face]));
            }
            typedTextures[1] = typedTexture(0x806F);
            org.lwjgl.opengl.GL11.glTexParameteri(0x806F, 0x2801, 0x2601);
            org.lwjgl.opengl.GL11.glTexParameteri(0x806F, 0x2800, 0x2601);
            org.lwjgl.opengl.GL11.glTexParameteri(0x806F, 0x8072, 0x812F);
            org.lwjgl.opengl.GL12.glTexImage3D(0x806F, 0, 0x8058, 1, 1, 2, 0, 0x1908, GL_UNSIGNED_BYTE, rgba(0xFF0000FF, 0x0000FFFF));
            typedTextures[2] = typedTexture(0x8C1A);
            org.lwjgl.opengl.GL12.glTexImage3D(0x8C1A, 0, 0x8058, 1, 1, 3, 0, 0x1908, GL_UNSIGNED_BYTE, rgba(0xFF0000FF, 0x00FF00FF, 0x0000FFFF));
            typedTextures[3] = typedTexture(0x0DE1);
            java.nio.IntBuffer ints = org.lwjgl.BufferUtils.createIntBuffer(16);
            ints.put(new int[]{1000, 0, 0, 1000, 0, 1000, 0, 1000, 0, 0, 1000, 1000, 1000, 1000, 1000, 1000}).flip();
            org.lwjgl.opengl.GL11.glTexImage2D(0x0DE1, 0, 0x8D82, 2, 2, 0, 0x8D99, 0x1404, ints);
            typedTextures[4] = typedTexture(0x8C2A);
            int texelBuffer = org.lwjgl.opengl.GL15.glGenBuffers();
            org.lwjgl.opengl.GL15.glBindBuffer(GL_ARRAY_BUFFER, texelBuffer);
            org.lwjgl.opengl.GL15.glBufferData(GL_ARRAY_BUFFER, rgba(0xFFFFFFFF, 0xFF0000FF, 0x00FF00FF, 0x0000FFFF), GL_STATIC_DRAW);
            org.lwjgl.opengl.GL31.glTexBuffer(0x8C2A, 0x8058, texelBuffer);
            typedTextures[5] = typedTexture(0x0DE0);
            org.lwjgl.opengl.GL11.glTexImage1D(0x0DE0, 0, 0x8058, 4, 0, 0x1908, GL_UNSIGNED_BYTE, rgba(0x000000FF, 0xFF0000FF, 0xFFFF00FF, 0xFFFFFFFF));

            typedTextures[6] = typedTexture(0x8513);
            org.lwjgl.opengl.GL42.glTexStorage2D(0x8513, 1, 0x8058, 4, 4);
            int framebuffer = GlStateManager.glGenFramebuffers();
            GlStateManager._glBindFramebuffer(0x8D40, framebuffer);
            float[][] clears = {{1, 1, 0}, {0, 1, 1}, {1, 1, 1}, {0, 0, 0}, {1, 0, 0}, {0, 1, 0}};
            for (int face = 0; face < 6; face++) {
               org.lwjgl.opengl.GL30.glFramebufferTexture2D(0x8D40, 0x8CE0, 0x8515 + face, typedTextures[6], 0);
               GlStateManager._clearColor(clears[face][0], clears[face][1], clears[face][2], 1.0F);
               GlStateManager._clear(0x4000, false);
            }
            net.minecraft.client.Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
            typedTextures[7] = typedTexture(0x8C1A);
            org.lwjgl.opengl.GL42.glTexStorage3D(0x8C1A, 1, 0x8058, 1, 1, 2);
            org.lwjgl.opengl.GL42.glBindImageTexture(1, typedTextures[7], 0, true, 0, 0x88B9, 0x8058);
            storeProgram = link(TYPED_VERTEX, STORE_FRAGMENT);

            typedArray = org.lwjgl.opengl.GL30.glGenVertexArrays();
            org.lwjgl.opengl.GL30.glBindVertexArray(typedArray);
            int vertices = org.lwjgl.opengl.GL15.glGenBuffers();
            org.lwjgl.opengl.GL15.glBindBuffer(GL_ARRAY_BUFFER, vertices);
            org.lwjgl.opengl.GL15.glBufferData(GL_ARRAY_BUFFER, new float[]{
               0, 0, 0, 0, 0, 25, 0, 1, 25, 0, 1, 0, 25, 25, 1, 1
            }, GL_STATIC_DRAW);
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(0);
            org.lwjgl.opengl.GL20.glVertexAttribPointer(0, 2, GL_FLOAT, false, 16, 0L);
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(1);
            org.lwjgl.opengl.GL20.glVertexAttribPointer(1, 2, GL_FLOAT, false, 16, 8L);
            org.lwjgl.opengl.GL30.glBindVertexArray(0);
            org.lwjgl.opengl.GL20.glUseProgram(program);
            String[] names = {"cube", "volume", "layers", "ints", "texels", "ramp", "target", "scratch"};
            for (int i = 0; i < names.length; i++) {
               org.lwjgl.opengl.GL20.glUniform1i(org.lwjgl.opengl.GL20.glGetUniformLocation(program, names[i]), 2 + i);
            }
            org.lwjgl.opengl.GL20.glUseProgram(0);
            LOGGER.info("typed program {} linked through LWJGL routing with cube, 3D, array, integer, buffer and 1D textures", program);
            typedProgram = program;
         }

         if (typedProgram == 0) {
            return;
         }

         if (++typedFrames % 30 == 0) {
            org.lwjgl.opengl.GL11.glDeleteTextures(typedTextures[1]);
            typedTextures[1] = typedTexture(0x806F);
            org.lwjgl.opengl.GL11.glTexParameteri(0x806F, 0x2801, 0x2601);
            org.lwjgl.opengl.GL11.glTexParameteri(0x806F, 0x2800, 0x2601);
            org.lwjgl.opengl.GL11.glTexParameteri(0x806F, 0x8072, 0x812F);
            org.lwjgl.opengl.GL12.glTexImage3D(0x806F, 0, 0x8058, 1, 1, 2, 0, 0x1908, GL_UNSIGNED_BYTE, rgba(0xFF0000FF, 0x0000FFFF));
         }
         int churn = GlStateManager._genTexture();
         GlStateManager._bindTexture(churn);
         GlStateManager._texImage2D(0x0DE1, 0, 0x8058, 16, 16, 0, 0x1908, GL_UNSIGNED_BYTE, null);
         GlStateManager._bindTexture(0);
         GlStateManager._deleteTexture(churn);
         int[] targets = {0x8513, 0x806F, 0x8C1A, 0x0DE1, 0x8C2A, 0x0DE0, 0x8513, 0x8C1A};
         for (int i = 0; i < targets.length; i++) {
            org.lwjgl.opengl.GL13.glActiveTexture(GL_TEXTURE0 + 2 + i);
            org.lwjgl.opengl.GL11.glBindTexture(targets[i], typedTextures[i]);
         }
         org.lwjgl.opengl.GL13.glActiveTexture(GL_TEXTURE0);
         org.lwjgl.opengl.GL30.glBindVertexArray(typedArray);
         if (storeProgram != 0) {
            org.lwjgl.opengl.GL20.glUseProgram(storeProgram);
            try (MemoryStack stack = MemoryStack.stackPush()) {
               org.lwjgl.opengl.GL20.glUniformMatrix4fv(org.lwjgl.opengl.GL20.glGetUniformLocation(storeProgram, "uMVP"), false, mvp(stack));
            }
            org.lwjgl.opengl.GL20.glUniform2f(org.lwjgl.opengl.GL20.glGetUniformLocation(storeProgram, "uOffset"), 10 + 7 * 30, 205);
            org.lwjgl.opengl.GL11.glDrawArrays(5, 0, 4);
         }
         org.lwjgl.opengl.GL20.glUseProgram(typedProgram);
         try (MemoryStack stack = MemoryStack.stackPush()) {
            org.lwjgl.opengl.GL20.glUniformMatrix4fv(org.lwjgl.opengl.GL20.glGetUniformLocation(typedProgram, "uMVP"), false, mvp(stack));
         }
         org.lwjgl.opengl.GL30.glBindVertexArray(typedArray);
         int mode = org.lwjgl.opengl.GL20.glGetUniformLocation(typedProgram, "mode");
         int offset = org.lwjgl.opengl.GL20.glGetUniformLocation(typedProgram, "uOffset");
         for (int i = 0; i < 8; i++) {
            org.lwjgl.opengl.GL20.glUniform1i(mode, i);
            org.lwjgl.opengl.GL20.glUniform2f(offset, 10 + i * 30, 205);
            org.lwjgl.opengl.GL11.glDrawArrays(5, 0, 4);
         }
         org.lwjgl.opengl.GL30.glBindVertexArray(0);
         org.lwjgl.opengl.GL20.glUseProgram(0);
         BufferUploader.invalidate();
      } catch (RuntimeException | LinkageError e) {
         typedProgram = 0;
         LOGGER.error("typed texture self-test could not run", e);
      }
   }

   private static final String CLIP_VERTEX = """
      #version 330
      layout(location = 0) in vec2 aPos;
      void main() { gl_Position = vec4(aPos, 0.0, 1.0); }
      """;
   private static final String MRT_FRAGMENT = """
      #version 330
      layout(location = 0) out vec4 first;
      layout(location = 1) out vec4 second;
      void main() { first = vec4(1.0, 0.0, 0.0, 1.0); second = vec4(0.0, 0.0, 1.0, 1.0); }
      """;
   private static final String LAYERED_GEOMETRY = """
      #version 330
      layout(triangles) in;
      layout(triangle_strip, max_vertices = 6) out;
      out vec4 gColor;
      void main() {
          for (int layer = 0; layer < 2; layer++) {
              for (int i = 0; i < 3; i++) {
                  gl_Layer = layer;
                  gColor = layer == 0 ? vec4(1.0, 0.0, 0.0, 1.0) : vec4(0.0, 1.0, 0.0, 1.0);
                  gl_Position = gl_in[i].gl_Position;
                  EmitVertex();
              }
              EndPrimitive();
          }
      }
      """;
   private static final String LAYERED_FRAGMENT = """
      #version 330
      in vec4 gColor;
      out vec4 fragColor;
      void main() { fragColor = gColor; }
      """;
   private static final String SOLID_FRAGMENT = """
      #version 330
      out vec4 fragColor;
      void main() { fragColor = vec4(1.0, 1.0, 0.0, 1.0); }
      """;
   private static final String TARGETS_FRAGMENT = """
      #version 430
      in vec2 vUv;
      out vec4 fragColor;
      uniform int mode;
      uniform sampler2D first;
      uniform sampler2D second;
      uniform sampler2DArray layered;
      uniform sampler2D resolved;
      uniform sampler2DMS samples;
      uniform sampler2D swappedFirst;
      uniform sampler2D swappedSecond;
      uniform sampler2D gapped;
      uniform sampler2D depthOnly;
      void main() {
          if (mode == 0) {
              fragColor = texture(first, vUv);
          } else if (mode == 1) {
              fragColor = texture(second, vUv);
          } else if (mode == 2) {
              fragColor = texture(layered, vec3(vUv, 0.0));
          } else if (mode == 3) {
              fragColor = texture(layered, vec3(vUv, 1.0));
          } else if (mode == 4) {
              fragColor = texture(resolved, vUv);
          } else if (mode == 5) {
              fragColor = texelFetch(samples, ivec2(vUv * 8.0), 0);
          } else if (mode == 6) {
              fragColor = texture(swappedFirst, vUv);
          } else if (mode == 7) {
              fragColor = texture(swappedSecond, vUv);
          } else if (mode == 8) {
              fragColor = texture(gapped, vUv);
          } else {
              fragColor = vec4(texture(depthOnly, vUv).r, 0.0, 0.0, 1.0);
          }
      }
      """;
   private static int targetsProgram = -1;
   private static final int[] targetTextures = new int[9];
   private static final int[] targetUnits = {0x0DE1, 0x0DE1, 0x8C1A, 0x0DE1, 0x9100, 0x0DE1, 0x0DE1, 0x0DE1, 0x0DE1};
   private static final String DEPTH_FRAGMENT = """
      #version 330
      void main() { gl_FragDepth = 0.25; }
      """;

   private static int texture2D(int size) {
      int texture = org.lwjgl.opengl.GL11.glGenTextures();
      org.lwjgl.opengl.GL11.glBindTexture(0x0DE1, texture);
      org.lwjgl.opengl.GL11.glTexParameteri(0x0DE1, 0x2801, 0x2600);
      org.lwjgl.opengl.GL11.glTexParameteri(0x0DE1, 0x2800, 0x2600);
      org.lwjgl.opengl.GL11.glTexImage2D(0x0DE1, 0, 0x8058, size, size, 0, 0x1908, GL_UNSIGNED_BYTE, (java.nio.ByteBuffer)null);
      return texture;
   }

   private static void drawClip(int program, int array, int size) {
      GlStateManager._viewport(0, 0, size, size);
      org.lwjgl.opengl.GL20.glUseProgram(program);
      org.lwjgl.opengl.GL30.glBindVertexArray(array);
      org.lwjgl.opengl.GL11.glDrawArrays(5, 0, 4);
      org.lwjgl.opengl.GL30.glBindVertexArray(0);
      org.lwjgl.opengl.GL20.glUseProgram(0);
      BufferUploader.invalidate();
   }

   private static void renderTargets() {
      int clipArray = org.lwjgl.opengl.GL30.glGenVertexArrays();
      org.lwjgl.opengl.GL30.glBindVertexArray(clipArray);
      int vertices = org.lwjgl.opengl.GL15.glGenBuffers();
      org.lwjgl.opengl.GL15.glBindBuffer(GL_ARRAY_BUFFER, vertices);
      org.lwjgl.opengl.GL15.glBufferData(GL_ARRAY_BUFFER, new float[]{-1, -1, -1, 1, 1, -1, 1, 1}, GL_STATIC_DRAW);
      org.lwjgl.opengl.GL20.glEnableVertexAttribArray(0);
      org.lwjgl.opengl.GL20.glVertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0L);
      org.lwjgl.opengl.GL30.glBindVertexArray(0);

      targetTextures[0] = texture2D(8);
      targetTextures[1] = texture2D(8);
      int mrt = GlStateManager.glGenFramebuffers();
      GlStateManager._glBindFramebuffer(0x8D40, mrt);
      org.lwjgl.opengl.GL30.glFramebufferTexture2D(0x8D40, 0x8CE0, 0x0DE1, targetTextures[0], 0);
      org.lwjgl.opengl.GL30.glFramebufferTexture2D(0x8D40, 0x8CE1, 0x0DE1, targetTextures[1], 0);
      org.lwjgl.opengl.GL20.glDrawBuffers(new int[]{0x8CE0, 0x8CE1});
      drawClip(link(CLIP_VERTEX, MRT_FRAGMENT), clipArray, 8);

      targetTextures[2] = typedTexture(0x8C1A);
      org.lwjgl.opengl.GL42.glTexStorage3D(0x8C1A, 1, 0x8058, 8, 8, 2);
      int layered = GlStateManager.glGenFramebuffers();
      GlStateManager._glBindFramebuffer(0x8D40, layered);
      org.lwjgl.opengl.GL32.glFramebufferTexture(0x8D40, 0x8CE0, targetTextures[2], 0);
      drawClip(build("layered", CLIP_VERTEX, LAYERED_GEOMETRY, LAYERED_FRAGMENT), clipArray, 8);

      targetTextures[4] = org.lwjgl.opengl.GL11.glGenTextures();
      org.lwjgl.opengl.GL11.glBindTexture(0x9100, targetTextures[4]);
      org.lwjgl.opengl.GL32.glTexImage2DMultisample(0x9100, 4, 0x8058, 8, 8, true);
      int multisampled = GlStateManager.glGenFramebuffers();
      GlStateManager._glBindFramebuffer(0x8D40, multisampled);
      org.lwjgl.opengl.GL30.glFramebufferTexture2D(0x8D40, 0x8CE0, 0x9100, targetTextures[4], 0);
      drawClip(link(CLIP_VERTEX, SOLID_FRAGMENT), clipArray, 8);

      targetTextures[3] = texture2D(8);
      int resolve = GlStateManager.glGenFramebuffers();
      GlStateManager._glBindFramebuffer(0x8D40, resolve);
      org.lwjgl.opengl.GL30.glFramebufferTexture2D(0x8D40, 0x8CE0, 0x0DE1, targetTextures[3], 0);
      GlStateManager._glBindFramebuffer(0x8CA8, multisampled);
      GlStateManager._glBindFramebuffer(0x8CA9, resolve);
      GlStateManager._glBlitFrameBuffer(0, 0, 8, 8, 0, 0, 8, 8, 0x4000, 0x2600);

      int mrtProgram = link(CLIP_VERTEX, MRT_FRAGMENT);
      targetTextures[5] = texture2D(8);
      targetTextures[6] = texture2D(8);
      int swapped = GlStateManager.glGenFramebuffers();
      GlStateManager._glBindFramebuffer(0x8D40, swapped);
      org.lwjgl.opengl.GL30.glFramebufferTexture2D(0x8D40, 0x8CE0, 0x0DE1, targetTextures[5], 0);
      org.lwjgl.opengl.GL30.glFramebufferTexture2D(0x8D40, 0x8CE1, 0x0DE1, targetTextures[6], 0);
      org.lwjgl.opengl.GL20.glDrawBuffers(new int[]{0x8CE1, 0x8CE0});
      drawClip(mrtProgram, clipArray, 8);

      targetTextures[7] = texture2D(8);
      int gapped = GlStateManager.glGenFramebuffers();
      GlStateManager._glBindFramebuffer(0x8D40, gapped);
      org.lwjgl.opengl.GL30.glFramebufferTexture2D(0x8D40, 0x8CE0, 0x0DE1, targetTextures[7], 0);
      org.lwjgl.opengl.GL20.glDrawBuffers(new int[]{0, 0x8CE0});
      drawClip(mrtProgram, clipArray, 8);

      targetTextures[8] = org.lwjgl.opengl.GL11.glGenTextures();
      org.lwjgl.opengl.GL11.glBindTexture(0x0DE1, targetTextures[8]);
      org.lwjgl.opengl.GL11.glTexParameteri(0x0DE1, 0x2801, 0x2600);
      org.lwjgl.opengl.GL11.glTexParameteri(0x0DE1, 0x2800, 0x2600);
      org.lwjgl.opengl.GL11.glTexImage2D(0x0DE1, 0, 0x1902, 8, 8, 0, 0x1902, GL_FLOAT, (java.nio.ByteBuffer)null);
      int depthOnly = GlStateManager.glGenFramebuffers();
      GlStateManager._glBindFramebuffer(0x8D40, depthOnly);
      org.lwjgl.opengl.GL30.glFramebufferTexture2D(0x8D40, 0x8D00, 0x0DE1, targetTextures[8], 0);
      org.lwjgl.opengl.GL11.glDrawBuffer(0);
      GlStateManager._viewport(0, 0, 8, 8);
      GlStateManager._clearDepth(1.0);
      GlStateManager._clear(0x100, false);
      RenderSystem.enableDepthTest();
      RenderSystem.depthFunc(0x0207);
      RenderSystem.depthMask(true);
      drawClip(link(CLIP_VERTEX, DEPTH_FRAGMENT), clipArray, 8);
      RenderSystem.depthFunc(0x0203);
      RenderSystem.disableDepthTest();
      net.minecraft.client.Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
   }

   private static void drawTargets() {
      try {
         if (targetsProgram < 0) {
            targetsProgram = 0;
            RawGlTest.run();
            renderTargets();
            int program = link(TYPED_VERTEX, TARGETS_FRAGMENT);
            if (program == 0) {
               return;
            }
            org.lwjgl.opengl.GL20.glUseProgram(program);
            String[] names = {"first", "second", "layered", "resolved", "samples", "swappedFirst", "swappedSecond", "gapped", "depthOnly"};
            for (int i = 0; i < names.length; i++) {
               org.lwjgl.opengl.GL20.glUniform1i(org.lwjgl.opengl.GL20.glGetUniformLocation(program, names[i]), 2 + i);
            }
            org.lwjgl.opengl.GL20.glUseProgram(0);
            LOGGER.info("render target program {} sampled multiple render targets, layered and multisampled renders", program);
            targetsProgram = program;
         }

         if (targetsProgram == 0 || typedProgram <= 0) {
            return;
         }

         for (int i = 0; i < targetTextures.length; i++) {
            org.lwjgl.opengl.GL13.glActiveTexture(GL_TEXTURE0 + 2 + i);
            org.lwjgl.opengl.GL11.glBindTexture(targetUnits[i], targetTextures[i]);
         }
         org.lwjgl.opengl.GL13.glActiveTexture(GL_TEXTURE0);
         org.lwjgl.opengl.GL20.glUseProgram(targetsProgram);
         try (MemoryStack stack = MemoryStack.stackPush()) {
            org.lwjgl.opengl.GL20.glUniformMatrix4fv(org.lwjgl.opengl.GL20.glGetUniformLocation(targetsProgram, "uMVP"), false, mvp(stack));
         }
         org.lwjgl.opengl.GL30.glBindVertexArray(typedArray);
         int mode = org.lwjgl.opengl.GL20.glGetUniformLocation(targetsProgram, "mode");
         int offset = org.lwjgl.opengl.GL20.glGetUniformLocation(targetsProgram, "uOffset");
         for (int i = 0; i < 10; i++) {
            org.lwjgl.opengl.GL20.glUniform1i(mode, i);
            org.lwjgl.opengl.GL20.glUniform2f(offset, 10 + i * 30, 175);
            org.lwjgl.opengl.GL11.glDrawArrays(5, 0, 4);
         }
         org.lwjgl.opengl.GL30.glBindVertexArray(0);
         org.lwjgl.opengl.GL20.glUseProgram(0);
         BufferUploader.invalidate();
      } catch (RuntimeException | LinkageError e) {
         targetsProgram = 0;
         LOGGER.error("render target self-test could not run", e);
      }
   }

   private static void drawLwjgl() {
      try {
         if (lwjglProgram < 0) {
            lwjglProgram = 0;
            int vertex = org.lwjgl.opengl.GL20.glCreateShader(GL_VERTEX_SHADER);
            org.lwjgl.opengl.GL20.glShaderSource(vertex, RAW_VERTEX);
            org.lwjgl.opengl.GL20.glCompileShader(vertex);
            int fragment = org.lwjgl.opengl.GL20.glCreateShader(GL_FRAGMENT_SHADER);
            org.lwjgl.opengl.GL20.glShaderSource(fragment, "#version 330\nin vec4 vColor;\nuniform vec3 uTint;\nout vec4 fragColor;\nvoid main() { fragColor = vec4(vColor.rgb * uTint, 1.0); }\n");
            org.lwjgl.opengl.GL20.glCompileShader(fragment);
            int program = org.lwjgl.opengl.GL20.glCreateProgram();
            org.lwjgl.opengl.GL20.glAttachShader(program, vertex);
            org.lwjgl.opengl.GL20.glAttachShader(program, fragment);
            org.lwjgl.opengl.GL20.glLinkProgram(program);
            if (org.lwjgl.opengl.GL20.glGetProgrami(program, GL_LINK_STATUS) == 0) {
               LOGGER.error("lwjgl program did not link: {}", org.lwjgl.opengl.GL20.glGetProgramInfoLog(program));
               return;
            }

            int uniforms = org.lwjgl.opengl.GL20.glGetProgrami(program, 0x8B86);
            try (MemoryStack stack = MemoryStack.stackPush()) {
               java.nio.IntBuffer size = stack.mallocInt(1);
               java.nio.IntBuffer type = stack.mallocInt(1);
               StringBuilder names = new StringBuilder();
               for (int i = 0; i < uniforms; i++) {
                  names.append(org.lwjgl.opengl.GL20.glGetActiveUniform(program, i, size, type)).append(' ');
               }
               LOGGER.info("lwjgl program {} linked through LWJGL routing; active uniforms: {}", program, names.toString().trim());
            }

            lwjglMvp = org.lwjgl.opengl.GL20.glGetUniformLocation(program, "uMVP");
            lwjglArray = org.lwjgl.opengl.GL30.glGenVertexArrays();
            org.lwjgl.opengl.GL30.glBindVertexArray(lwjglArray);
            int buffer = org.lwjgl.opengl.GL15.glGenBuffers();
            org.lwjgl.opengl.GL15.glBindBuffer(GL_ARRAY_BUFFER, buffer);
            float[] data = {
               370, 130, 1, 0, 0, 1,
               370, 230, 0, 1, 0, 1,
               470, 130, 0, 0, 1, 1,
               470, 230, 1, 1, 0, 1
            };
            org.lwjgl.opengl.GL15.glBufferData(GL_ARRAY_BUFFER, data, GL_STATIC_DRAW);
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(0);
            org.lwjgl.opengl.GL20.glVertexAttribPointer(0, 2, GL_FLOAT, false, 24, 0L);
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(1);
            org.lwjgl.opengl.GL20.glVertexAttribPointer(1, 4, GL_FLOAT, false, 24, 8L);
            org.lwjgl.opengl.GL30.glBindVertexArray(0);
            lwjglProgram = program;
         }

         if (lwjglProgram == 0) {
            return;
         }

         org.lwjgl.opengl.GL20.glUseProgram(lwjglProgram);
         try (MemoryStack stack = MemoryStack.stackPush()) {
            org.lwjgl.opengl.GL20.glUniformMatrix4fv(lwjglMvp, false, mvp(stack));
         }
         org.lwjgl.opengl.GL20.glUniform3f(org.lwjgl.opengl.GL20.glGetUniformLocation(lwjglProgram, "uTint"), 1.0F, 1.0F, 1.0F);
         org.lwjgl.opengl.GL30.glBindVertexArray(lwjglArray);
         org.lwjgl.opengl.GL11.glDrawArrays(5, 0, 4);
         org.lwjgl.opengl.GL30.glBindVertexArray(0);
         org.lwjgl.opengl.GL20.glUseProgram(0);
         BufferUploader.invalidate();
      } catch (RuntimeException | LinkageError e) {
         lwjglProgram = 0;
         LOGGER.error("lwjgl self-test could not run", e);
      }
   }

   private static void drawCached() {
      if (cached == null) {
         BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
         builder.addVertex(250.0F, 10.0F, 0.0F).setColor(255, 255, 255, 255);
         builder.addVertex(250.0F, 110.0F, 0.0F).setColor(255, 0, 255, 255);
         builder.addVertex(350.0F, 110.0F, 0.0F).setColor(0, 255, 255, 255);
         builder.addVertex(350.0F, 10.0F, 0.0F).setColor(255, 255, 255, 255);
         cached = new VertexBuffer(VertexBuffer.Usage.STATIC);
         cached.bind();
         cached.upload(builder.buildOrThrow());
         VertexBuffer.unbind();
      }

      GlStateManager._glUseProgram(modernProgram);
      try (MemoryStack stack = MemoryStack.stackPush()) {
         GlStateManager._glUniform1(GlStateManager._glGetUniformLocation(modernProgram, "uScale[1]"), stack.floats(1.0F));
         GlStateManager._glUniform2(GlStateManager._glGetUniformLocation(modernProgram, "uStripes"), stack.ints(4, 0));
      }

      cached.bind();
      cached.draw();
      VertexBuffer.unbind();
   }
}
