package net.actinium.compat.veil;

import net.actinium.compat.CompatFeature;
import net.actinium.compat.CompatLog;
import foundry.veil.api.client.render.dynamicbuffer.DynamicBufferType;
import it.unimi.dsi.fastutil.ints.Int2ObjectArrayMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import net.vulkanmod.render.shader.PipelineManager;
import net.vulkanmod.render.vertex.CustomVertexFormat;
import net.vulkanmod.vulkan.shader.GraphicsPipeline;
import net.vulkanmod.vulkan.shader.PipelineConfig;
import net.vulkanmod.vulkan.shader.Pipeline.Builder;
import net.vulkanmod.vulkan.shader.PipelineConfig.UB;
import net.vulkanmod.vulkan.shader.SPIRVUtils.ShaderKind;
import net.vulkanmod.vulkan.shader.descriptor.UBO;

public final class TerrainPipelines {
   private static final int VERTEX = 1;
   private static final int ALL = 31;
   private static final Int2ObjectMap<TerrainPipelines.Pair> BY_BUFFERS = new Int2ObjectArrayMap(2);
   private static int collecting;

   private TerrainPipelines() {
   }

   public static void collecting(int buffers) {
      collecting = buffers;
   }

   public static boolean isCollecting() {
      return collecting != 0;
   }

   public static GraphicsPipeline select(GraphicsPipeline chosen) {
      if (collecting != 0 && CompatFeature.VEIL.active()) {
         boolean solid = chosen == PipelineManager.getTerrainIndirectShader(null);
         if (!solid && chosen != PipelineManager.getTerrainDirectShader(null)) {
            CompatFeature.VEIL.degrade("another mod replaced the terrain shader, so terrain stays unlit");
            return chosen;
         }

         TerrainPipelines.Pair pair = (TerrainPipelines.Pair)BY_BUFFERS.get(collecting);
         if (pair == null) {
            try {
               pair = create(collecting);
            } catch (IOException | RuntimeException e) {
               CompatFeature.VEIL.fail("the terrain shader for Veil's buffers did not compile", e);
               return chosen;
            }

            BY_BUFFERS.put(collecting, pair);
         }

         return solid ? pair.solid : pair.cutout;
      } else {
         return chosen;
      }
   }

   public static void destroy() {
      ObjectIterator var0 = BY_BUFFERS.values().iterator();

      while (var0.hasNext()) {
         TerrainPipelines.Pair pair = (TerrainPipelines.Pair)var0.next();
         pair.solid.cleanUp();
         pair.cutout.cleanUp();
      }

      BY_BUFFERS.clear();
      collecting = 0;
   }

   private static TerrainPipelines.Pair create(int buffers) throws IOException {
      long start = System.nanoTime();
      GraphicsPipeline solid = create(buffers, true);

      GraphicsPipeline cutout;
      try {
         cutout = create(buffers, false);
      } catch (IOException | RuntimeException e) {
         solid.cleanUp();
         throw e;
      }

      CompatLog.info("Built terrain shaders for Veil buffers {} in {} ms", Integer.toBinaryString(buffers), (System.nanoTime() - start) / 1000000L);
      return new TerrainPipelines.Pair(solid, cutout);
   }

   private static GraphicsPipeline create(int buffers, boolean solid) throws IOException {
      PipelineConfig config = PipelineConfig.builder()
         .addUB(UB.builder(0, 1).addUniform("mat4", "MVP").addUniform("mat4", "ModelViewMat").build())
         .addUB(
            UB.builder(1, 31)
               .addUniform("vec4", "FogColor")
               .addUniform("float", "FogStart")
               .addUniform("float", "FogEnd")
               .addUniform("float", "AlphaCutout")
               .build()
         )
         .setPushConstants(UB.builder(0, 1).addUniform("vec3", "ModelOffset").build())
         .addImageDescriptor(2, "sampler2D", "Sampler0", 0)
         .addImageDescriptor(3, "sampler2D", "LightTexture", 2)
         .build();
      StringBuilder defines = new StringBuilder(solid ? "#define SOLID\n" : "");
      int location = 1;

      for (DynamicBufferType type : DynamicBufferType.values()) {
         if ((buffers & type.getMask()) != 0) {
            defines.append("#define OUT_").append(type.name()).append(' ').append(location++).append('\n');
         }
      }

      Builder builder = new Builder(CustomVertexFormat.COMPRESSED_TERRAIN, "actinium_terrain_" + (solid ? "solid_" : "cutout_") + buffers);
      builder.applyConfig(config);
      builder.setShaderSrc(ShaderKind.VERTEX_SHADER, load("terrain.vsh", defines));
      builder.setShaderSrc(ShaderKind.FRAGMENT_SHADER, load("terrain.fsh", defines));
      GraphicsPipeline pipeline = builder.createGraphicsPipeline();

      for (UBO block : pipeline.getBuffers()) {
         block.setUseGlobalBuffer(true);
      }

      return pipeline;
   }

   private static String load(String name, CharSequence defines) throws IOException {
      try (InputStream in = TerrainPipelines.class.getResourceAsStream("/assets/actinium/shaders/compat/" + name)) {
         if (in == null) {
            throw new IOException("missing shader " + name);
         }

         String source = new String(in.readAllBytes(), StandardCharsets.UTF_8);
         int versionEnd = source.indexOf(10, source.indexOf("#version")) + 1;
         return source.substring(0, versionEnd) + defines + source.substring(versionEnd);
      }
   }

   private record Pair(GraphicsPipeline solid, GraphicsPipeline cutout) {
   }
}
