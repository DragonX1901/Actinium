package net.vulkanmod.gl;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.vulkanmod.vulkan.texture.SamplerInfo;
import net.vulkanmod.vulkan.texture.SamplerManager;
import net.vulkanmod.vulkan.texture.VTextureSelector;
import net.vulkanmod.vulkan.texture.VulkanImage;

public final class GlSamplers {
   private static final int GL_NEAREST = 0x2600;
   private static final int GL_LINEAR = 0x2601;
   private static final int GL_LINEAR_MIPMAP_NEAREST = 0x2701;
   private static final int GL_NEAREST_MIPMAP_LINEAR = 0x2702;
   private static final int GL_LINEAR_MIPMAP_LINEAR = 0x2703;
   private static final int GL_TEXTURE_MAG_FILTER = 0x2800;
   private static final int GL_TEXTURE_MIN_FILTER = 0x2801;
   private static final int GL_TEXTURE_WRAP_S = 0x2802;
   private static final int GL_TEXTURE_WRAP_T = 0x2803;
   private static final int GL_TEXTURE_WRAP_R = 0x8072;
   private static final int GL_TEXTURE_COMPARE_MODE = 0x884C;
   private static final int GL_TEXTURE_COMPARE_FUNC = 0x884D;
   private static final int GL_REPEAT = 0x2901;
   private static final int GL_MIRRORED_REPEAT = 0x8370;
   private static final int GL_LEQUAL = 0x0203;
   private static final int GL_NEVER = 0x0200;
   private static final float NO_LOD_LIMIT = 1000.0F;

   private static final Int2ObjectOpenHashMap<Sampler> SAMPLERS = new Int2ObjectOpenHashMap<>();
   private static final Sampler[] BOUND = new Sampler[VTextureSelector.SIZE];
   private static int nextId = 1;
   private static int boundCount;

   private GlSamplers() {
   }

   public static int gen() {
      int id = nextId++;
      SAMPLERS.put(id, new Sampler(id));
      return id;
   }

   public static void delete(int id) {
      Sampler sampler = SAMPLERS.remove(id);
      for (int unit = 0; sampler != null && unit < BOUND.length; unit++) {
         if (BOUND[unit] == sampler) {
            bind(unit, 0);
         }
      }
   }

   public static boolean exists(int id) {
      return SAMPLERS.containsKey(id);
   }

   public static void bind(int unit, int id) {
      if (unit < 0 || unit >= BOUND.length) {
         return;
      }

      Sampler sampler = SAMPLERS.get(id);
      boundCount += (sampler != null ? 1 : 0) - (BOUND[unit] != null ? 1 : 0);
      BOUND[unit] = sampler;
   }

   public static int bound(int unit) {
      return unit >= 0 && unit < BOUND.length && BOUND[unit] != null ? BOUND[unit].id : 0;
   }

   public static void parameter(int id, int name, int value) {
      Sampler sampler = SAMPLERS.get(id);
      if (sampler != null) {
         sampler.parameters.put(name, value);
         sampler.handle = 0L;
         sampler.nearestHandle = 0L;
      }
   }

   public static int parameter(int id, int name) {
      Sampler sampler = SAMPLERS.get(id);
      return sampler != null ? sampler.get(name) : 0;
   }

   public static int defaultParameter(int name) {
      return switch (name) {
         case GL_TEXTURE_MAG_FILTER -> GL_LINEAR;
         case GL_TEXTURE_MIN_FILTER -> GL_NEAREST_MIPMAP_LINEAR;
         case GL_TEXTURE_WRAP_S, GL_TEXTURE_WRAP_T, GL_TEXTURE_WRAP_R -> GL_REPEAT;
         case GL_TEXTURE_COMPARE_FUNC -> GL_LEQUAL;
         case 0x813A -> -1000;
         case 0x813B, 0x813D -> 1000;
         case 0x84FE -> 1;
         default -> 0;
      };
   }

   public static long select(int unit, VulkanImage image) {
      if (boundCount == 0 || unit < 0 || unit >= BOUND.length || BOUND[unit] == null) {
         return image.getSampler();
      }

      return BOUND[unit].handle(TypedImage.kindOf(image.format) != 'f');
   }

   private static final class Sampler {
      final int id;
      final Int2IntOpenHashMap parameters = new Int2IntOpenHashMap();
      long handle;
      long nearestHandle;

      Sampler(int id) {
         this.id = id;
      }

      int get(int name) {
         return this.parameters.containsKey(name) ? this.parameters.get(name) : defaultParameter(name);
      }

      long handle(boolean nearestOnly) {
         if (nearestOnly) {
            this.nearestHandle = this.nearestHandle != 0L ? this.nearestHandle : this.create(true);
            return this.nearestHandle;
         }

         this.handle = this.handle != 0L ? this.handle : this.create(false);
         return this.handle;
      }

      private long create(boolean nearestOnly) {
         int min = this.get(GL_TEXTURE_MIN_FILTER);
         boolean mipmapped = min != GL_NEAREST && min != GL_LINEAR;
         boolean minLinear = min == GL_LINEAR || min == GL_LINEAR_MIPMAP_NEAREST || min == GL_LINEAR_MIPMAP_LINEAR;
         boolean mipLinear = min == GL_NEAREST_MIPMAP_LINEAR || min == GL_LINEAR_MIPMAP_LINEAR;
         return SamplerManager.getSampler(new SamplerInfo(
            address(this.get(GL_TEXTURE_WRAP_S)), address(this.get(GL_TEXTURE_WRAP_T)),
            minLinear && !nearestOnly ? 1 : 0, this.get(GL_TEXTURE_MAG_FILTER) == GL_LINEAR && !nearestOnly ? 1 : 0, mipLinear && !nearestOnly ? 1 : 0,
            mipmapped ? NO_LOD_LIMIT : 0.0F, false, 0.0F,
            this.get(GL_TEXTURE_COMPARE_MODE) != 0, this.get(GL_TEXTURE_COMPARE_FUNC) - GL_NEVER, -1));
      }

      private static int address(int wrap) {
         return wrap == GL_REPEAT || wrap == GL_MIRRORED_REPEAT ? 0 : 2;
      }
   }
}
