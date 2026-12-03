package net.vulkanmod.gl;

import java.util.HashSet;
import java.util.Set;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class GlImageUnits {
   public static final int MAX_UNITS = 16;
   private static final Logger LOGGER = LoggerFactory.getLogger("VulkanMod/GlImageUnits");
   private static final int[] TEXTURES = new int[MAX_UNITS];
   private static final int[] LEVELS = new int[MAX_UNITS];
   private static final Set<Integer> REPORTED = new HashSet<>();
   private static VulkanImage dummy;

   private GlImageUnits() {
   }

   public static void bind(int unit, int texture, int level) {
      if (unit >= 0 && unit < MAX_UNITS) {
         TEXTURES[unit] = texture;
         LEVELS[unit] = Math.max(0, level);
      }
   }

   public static VulkanImage image(int unit) {
      if (unit < 0 || unit >= MAX_UNITS || TEXTURES[unit] == 0) {
         return dummy();
      }

      VkGlTexture texture = VkGlTexture.getTexture(TEXTURES[unit]);
      VulkanImage image = texture != null ? texture.getVulkanImage() : null;
      if (image == null) {
         return dummy();
      }

      if ((image.usage & 8) == 0) {
         if (REPORTED.add(TEXTURES[unit])) {
            LOGGER.warn("Texture {} was bound to image unit {} but its format cannot be used as a storage image; writes go to a placeholder", TEXTURES[unit], unit);
         }
         return dummy();
      }

      return image;
   }

   public static VulkanImage typedImage(int unit, int target, char component) {
      int texture = unit >= 0 && unit < MAX_UNITS ? TEXTURES[unit] : 0;
      return GlTypedTexture.storageImage(texture, target, component);
   }

   public static long bufferView(int unit, char component) {
      int texture = unit >= 0 && unit < MAX_UNITS ? TEXTURES[unit] : 0;
      return GlTypedTexture.storageBufferView(texture, component);
   }

   public static int level(int unit, VulkanImage image) {
      if (unit < 0 || unit >= MAX_UNITS || image == dummy) {
         return 0;
      }

      return Math.min(LEVELS[unit], image.mipLevels - 1);
   }

   private static VulkanImage dummy() {
      if (dummy == null) {
         dummy = VulkanImage.builder(1, 1).setFormat(37).setUsage(7 | 8).createVulkanImage();
      }

      return dummy;
   }
}
