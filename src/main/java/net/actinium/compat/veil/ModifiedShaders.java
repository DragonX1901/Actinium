package net.actinium.compat.veil;

import com.mojang.blaze3d.preprocessor.GlslPreprocessor;
import net.actinium.compat.CompatFeature;
import net.actinium.compat.CompatLog;
import net.actinium.mixin.compat.VeilVanillaShaderProcessorAccessor;
import foundry.veil.ext.ShaderInstanceExtension;
import foundry.veil.impl.client.render.dynamicbuffer.DynamicBufferProcessor;
import foundry.veil.impl.client.render.shader.processor.ShaderProcessorList;
import foundry.veil.impl.client.render.shader.processor.VanillaShaderProcessor;
import foundry.veil.impl.client.render.shader.program.ShaderProgramImpl.Wrapper;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.FileUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.apache.commons.io.IOUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;

public final class ModifiedShaders {
   private ModifiedShaders() {
   }

   public static void prepare(Collection<ShaderInstance> shaders) {
      long start = System.nanoTime();
      ResourceManager resources = Minecraft.getInstance().getResourceManager();
      GLCapabilities capabilities = GL.getCapabilities();
      List<String> changed = new ArrayList<>();

      for (ShaderInstance shader : shaders) {
         if (!(shader instanceof Wrapper)) {
            try {
               List<String> sources = changedSources(resources, shader, capabilities);
               if (sources != null) {
                  ((ShaderVariants.Host)shader).actinium$variants().prepareUnlit(sources.get(0), sources.get(1));
                  changed.add(shader.getName());
               }
            } catch (Exception e) {
               CompatFeature.VEIL.degrade("shader " + shader.getName() + " shows without the changes other mods make to it: " + e.getMessage());
               CompatLog.debug("could not rewrite {}", shader.getName(), e);
            }
         }
      }

      CompatLog.debug("{} of {} shaders are changed by other mods: {} ({} ms)", changed.size(), shaders.size(), changed, (System.nanoTime() - start) / 1000000L);
   }

   private static List<String> changedSources(ResourceManager resources, ShaderInstance shader, GLCapabilities capabilities) throws Exception {
      List<String> plain = new ArrayList<>();

      for (ResourceLocation path : ((ShaderInstanceExtension)shader).veil$getShaderSources()) {
         plain.add(withImports(resources, path));
      }

      VanillaShaderProcessor.setup(resources);

      try {
         List<String> withMods = process(shader, plain, capabilities);
         ShaderProcessorList veilOnly = new ShaderProcessorList(resources);
         veilOnly.addPreprocessor(new DynamicBufferProcessor(), false);
         VeilVanillaShaderProcessorAccessor.actinium$processor().set(veilOnly);
         return withMods.equals(process(shader, plain, capabilities)) ? null : withMods;
      } finally {
         VanillaShaderProcessor.free();
      }
   }

   private static List<String> process(ShaderInstance shader, List<String> sources, GLCapabilities capabilities) throws Exception {
      Map<String, Object> shared = new HashMap<>();
      List<String> processed = new ArrayList<>();

      for (ResourceLocation path : ((ShaderInstanceExtension)shader).veil$getShaderSources()) {
         int type = path.getPath().endsWith(".vsh") ? 35633 : 35632;
         processed.add(
            VanillaShaderProcessor.modify(shared, shader.getName(), path, shader.getVertexFormat(), 0, type, sources.get(processed.size()), capabilities)
         );
      }

      return processed;
   }

   private static String withImports(final ResourceManager resources, final ResourceLocation path) throws IOException {
      final Set<ResourceLocation> imported = new HashSet<>();
      return String.join("", (new GlslPreprocessor() {
         public String applyImport(boolean relative, String directory) {
            ResourceLocation location = ResourceLocation.parse(directory);
            String file = FileUtil.normalizeResourcePath((relative ? FileUtil.getFullResourcePath(path.getPath()) : "shaders/include/") + location.getPath());
            ResourceLocation include = location.withPath(file);
            if (!imported.add(include)) {
               return null;
            }

            try {
               return ModifiedShaders.read(resources, include);
            } catch (IOException e) {
               return "#error " + e.getMessage();
            }
         }
      }).process(read(resources, path)));
   }

   private static String read(ResourceManager resources, ResourceLocation path) throws IOException {
      try (Reader reader = resources.openAsReader(path)) {
         return IOUtils.toString(reader);
      }
   }
}
