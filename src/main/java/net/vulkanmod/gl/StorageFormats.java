package net.vulkanmod.gl;

import it.unimi.dsi.fastutil.ints.Int2BooleanOpenHashMap;
import net.vulkanmod.vulkan.device.DeviceManager;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkFormatProperties;

public final class StorageFormats {
   private static final Int2BooleanOpenHashMap CACHE = new Int2BooleanOpenHashMap();
   private static final Int2BooleanOpenHashMap ATTACHMENTS = new Int2BooleanOpenHashMap();

   private StorageFormats() {
   }

   public static synchronized boolean supports(int format) {
      if (CACHE.containsKey(format)) {
         return CACHE.get(format);
      }

      boolean supported = false;
      if (DeviceManager.physicalDevice != null) {
         try (MemoryStack stack = MemoryStack.stackPush()) {
            VkFormatProperties properties = VkFormatProperties.calloc(stack);
            VK10.vkGetPhysicalDeviceFormatProperties(DeviceManager.physicalDevice, format, properties);
            supported = (properties.optimalTilingFeatures() & VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT) != 0;
         }
      }

      CACHE.put(format, supported);
      return supported;
   }

   public static synchronized boolean attachment(int format, boolean depth) {
      if (ATTACHMENTS.containsKey(format)) {
         return ATTACHMENTS.get(format);
      }

      boolean supported = false;
      if (DeviceManager.physicalDevice != null) {
         try (MemoryStack stack = MemoryStack.stackPush()) {
            VkFormatProperties properties = VkFormatProperties.calloc(stack);
            VK10.vkGetPhysicalDeviceFormatProperties(DeviceManager.physicalDevice, format, properties);
            int feature = depth ? VK10.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT : VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT;
            supported = (properties.optimalTilingFeatures() & feature) != 0;
         }
      }

      ATTACHMENTS.put(format, supported);
      return supported;
   }
}
