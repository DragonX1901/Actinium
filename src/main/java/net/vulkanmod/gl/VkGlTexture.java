package net.vulkanmod.gl;

import it.unimi.dsi.fastutil.ints.Int2ReferenceOpenHashMap;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import net.actinium.interop.GLPixelConverter;
import net.actinium.interop.PixelTransfer;
import net.vulkanmod.Initializer;
import net.vulkanmod.render.texture.ImageUploadHelper;
import net.vulkanmod.vulkan.VRenderSystem;
import net.vulkanmod.vulkan.memory.MemoryManager;
import net.vulkanmod.vulkan.texture.ImageUtil;
import net.vulkanmod.vulkan.texture.SamplerManager;
import net.vulkanmod.vulkan.texture.VTextureSelector;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

public class VkGlTexture {
   private static int ID_COUNTER = 1;
   private static final Int2ReferenceOpenHashMap<VkGlTexture> map = new Int2ReferenceOpenHashMap();
   private static int boundTextureId = 0;
   private static VkGlTexture boundTexture;
   private static int activeTexture = 0;
   public final int id;
   VulkanImage vulkanImage;
   int width;
   int height;
   int vkFormat;
   boolean needsUpdate = false;
   int maxLevel = 0;
   int maxLod = 0;
   int minFilter = 9728;
   int magFilter = 9728;
   boolean clamp = true;

   public static void bindIdToImage(int id, VulkanImage vulkanImage) {
      VkGlTexture texture = (VkGlTexture)map.get(id);
      texture.setVulkanImage(vulkanImage);
   }

   public static int genTextureId() {
      int id = ID_COUNTER;
      map.put(id, new VkGlTexture(id));
      ID_COUNTER++;
      return id;
   }

   public static void bindTexture(int id) {
      GlTypedTexture.bind(GlTypedTexture.GL_TEXTURE_2D, id);
      boundTextureId = id;
      boundTexture = (VkGlTexture)map.get(id);
      if (id > 0) {
         if (boundTexture == null) {
            Initializer.LOGGER.error("Invalid id({}) value", id);
         } else {
            VulkanImage vulkanImage = boundTexture.vulkanImage;
            if (vulkanImage != null) {
               VTextureSelector.bindTexture(activeTexture, vulkanImage);
            }
         }

         VRenderSystem.setShaderTexture(activeTexture, id);
      }
   }

   public static void glDeleteTextures(IntBuffer intBuffer) {
      for (int i = intBuffer.position(); i < intBuffer.limit(); i++) {
         glDeleteTextures(intBuffer.get(i));
      }
   }

   public static void glDeleteTextures(int i) {
      GlTypedTexture.delete(i);
      VkGlTexture glTexture = (VkGlTexture)map.remove(i);
      VulkanImage image = glTexture != null ? glTexture.vulkanImage : null;
      if (image != null) {
         MemoryManager.getInstance().addToFreeable(image);
      }
   }

   public static VkGlTexture getTexture(int id) {
      return id == 0 ? null : (VkGlTexture)map.get(id);
   }

   public static void activeTexture(int i) {
      activeTexture = i - 33984;
      VTextureSelector.setActiveTexture(activeTexture);
   }

   public static void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, long pixels) {
      if (!checkParams(level, width, height)) {
         boundTexture.updateParams(level, width, height, internalFormat, type);
         boundTexture.allocateIfNeeded();
         VTextureSelector.bindTexture(activeTexture, boundTexture.vulkanImage);
         texSubImage2D(target, level, 0, 0, width, height, format, type, pixels);
      }
   }

   public static void texImage2D(
      int target, int level, int internalFormat, int width, int height, int border, int format, int type, @Nullable ByteBuffer pixels
   ) {
      if (!checkParams(level, width, height)) {
         boundTexture.updateParams(level, width, height, internalFormat, type);
         boundTexture.allocateIfNeeded();
         VTextureSelector.bindTexture(activeTexture, boundTexture.vulkanImage);
         texSubImage2D(target, level, 0, 0, width, height, format, type, pixels);
      }
   }

   private static boolean checkParams(int level, int width, int height) {
      return width == 0 || height == 0;
   }

   public static void texSubImage2D(int target, int level, int xOffset, int yOffset, int width, int height, int format, int type, long pixels) {
      if (width != 0 && height != 0) {
         VkGlBuffer glBuffer = VkGlBuffer.getPixelUnpackBufferBound();
         if (glBuffer != null) {
            if (glBuffer.data == null) {
               return;
            }

            long base = MemoryUtil.memAddress0(glBuffer.data);
            boundTexture.uploadSubImage(level, xOffset, yOffset, width, height, format, type, base + pixels, glBuffer.data.capacity() - pixels);
         } else if (pixels != 0L) {
            boundTexture.uploadSubImage(level, xOffset, yOffset, width, height, format, type, pixels, Long.MAX_VALUE);
         }
      }
   }

   public static void texSubImage2D(int target, int level, int xOffset, int yOffset, int width, int height, int format, int type, @Nullable ByteBuffer pixels) {
      if (width != 0 && height != 0) {
         VkGlBuffer glBuffer = VkGlBuffer.getPixelUnpackBufferBound();
         if (glBuffer != null) {
            if (pixels != null) {
               throw new IllegalStateException("Trying to use pixel buffer when there is a Pixel Unpack Buffer bound.");
            }

            texSubImage2D(target, level, xOffset, yOffset, width, height, format, type, 0L);
         } else if (pixels != null) {
            boundTexture.uploadSubImage(level, xOffset, yOffset, width, height, format, type, MemoryUtil.memAddress(pixels), pixels.remaining());
         }
      }
   }

   public static void texParameteri(int target, int pName, int param) {
      if (target != 3553) {
         throw new UnsupportedOperationException("target != GL_TEXTURE_2D not supported");
      }

      if (boundTexture != null) {
         switch (pName) {
            case 10240:
               boundTexture.setMagFilter(param);
               break;
            case 10241:
               boundTexture.setMinFilter(param);
               break;
            case 10242:
            case 10243:
               boundTexture.setClamp(param);
            case 33082:
            case 34049:
            default:
               break;
            case 33083:
               boundTexture.setMaxLod(param);
               break;
            case 33085:
               boundTexture.setMaxLevel(param);
         }
      }
   }

   public static float parameter(int name) {
      if (boundTexture == null) {
         return 0.0F;
      }

      return switch (name) {
         case 10240 -> boundTexture.magFilter;
         case 10241 -> boundTexture.minFilter;
         case 10242, 10243 -> boundTexture.clamp ? 33071 : 10497;
         case 33085 -> boundTexture.maxLevel;
         default -> GlSamplers.defaultParameter(name);
      };
   }

   public static int getTexParameteri(int target, int pName) {
      if (target != 3553) {
         throw new UnsupportedOperationException("target != GL_TEXTURE_2D not supported");
      }

      if (boundTexture == null) {
         return -1;
      }

      return switch (pName) {
         case 4096 -> boundTexture.vulkanImage.width;
         case 4097 -> boundTexture.vulkanImage.height;
         case 4099 -> GlUtil.getGlFormat(boundTexture.vulkanImage.format);
         case 10240 -> boundTexture.magFilter;
         case 10241 -> boundTexture.minFilter;
         case 33083 -> boundTexture.maxLod;
         case 33085 -> boundTexture.maxLevel;
         default -> -1;
      };
   }

   public static int getTexLevelParameter(int target, int level, int pName) {
      if (target != 3553) {
         throw new UnsupportedOperationException("target != GL_TEXTURE_2D not supported");
      }

      if (boundTexture == null) {
         return -1;
      }

      return switch (pName) {
         case 4096 -> boundTexture.vulkanImage.width;
         case 4097 -> boundTexture.vulkanImage.height;
         default -> -1;
         case 4099 -> GlUtil.getGlFormat(boundTexture.vulkanImage.format);
      };
   }

   public static void pixelStoreI(int pName, int value) {
      PixelTransfer.pixelStore(pName, value);
   }

   public static void generateMipmap(int target) {
      if (target != 3553) {
         throw new UnsupportedOperationException("target != GL_TEXTURE_2D not supported");
      }
   }

   public static void getTexImage(int tex, int level, int format, int type, long pixels) {
      VulkanImage image = boundTexture == null ? null : boundTexture.vulkanImage;
      VkGlBuffer buffer = VkGlBuffer.getPixelPackBufferBound();
      if (image == null || level >= image.mipLevels || (buffer == null ? pixels == 0L : buffer.data == null)) {
         return;
      }

      long ptr = buffer != null ? MemoryUtil.memAddress0(buffer.data) + pixels : pixels;
      int width = Math.max(1, image.width >> level);
      int height = Math.max(1, image.height >> level);
      if (buffer != null && pixels + PixelTransfer.packedSize(width, height, format, type) > buffer.data.capacity()) {
         Initializer.LOGGER.warn("Skipped a texture read that does not fit in the bound pixel pack buffer");
         return;
      }

      ByteBuffer copy = MemoryUtil.memAlloc(ImageUtil.downloadSize(image, level));

      try {
         ImageUtil.downloadTexture(image, level, MemoryUtil.memAddress(copy));
         PixelTransfer.fromImage(image.format, copy, width, height, format, type, ptr);
      } finally {
         MemoryUtil.memFree(copy);
      }
   }

   public static void setVulkanImage(int id, VulkanImage vulkanImage) {
      VkGlTexture texture = (VkGlTexture)map.get(id);
      texture.vulkanImage = vulkanImage;
   }

   public static VkGlTexture getBoundTexture() {
      return boundTexture;
   }

   public static int getBoundTextureId() {
      return boundTextureId;
   }

   public static int getActiveTexture() {
      return activeTexture;
   }

   public static void texSubImage2DPacked(int level, int xOffset, int yOffset, int width, int height, @Nullable ByteBuffer rgba) {
      if (rgba != null && boundTexture != null && boundTexture.vulkanImage != null) {
         VulkanImage image = boundTexture.vulkanImage;
         int previousLayout = image.getCurrentLayout();
         if (image.format == 37) {
            image.uploadSubTextureAsync(level, width, height, xOffset, yOffset, 0, 0, 0, rgba);
         } else if (image.format == 44) {
            int size = width * height * 4;
            ByteBuffer bgra = MemoryUtil.memAlloc(size);
            long src = MemoryUtil.memAddress(rgba);
            long dst = MemoryUtil.memAddress(bgra);

            for (int i = 0; i < size; i += 4) {
               int color = MemoryUtil.memGetInt(src + i);
               MemoryUtil.memPutInt(dst + i, color & 0xFF00FF00 | (color & 0xFF) << 16 | color >> 16 & 0xFF);
            }

            image.uploadSubTextureAsync(level, width, height, xOffset, yOffset, 0, 0, 0, bgra);
            MemoryUtil.memFree(bgra);
         }

         if (previousLayout == 5) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
               image.readOnlyLayout(stack, ImageUploadHelper.INSTANCE.getOrStartCommandBuffer().getHandle());
            }
         }
      }
   }

   public VkGlTexture(int id) {
      this.id = id;
   }

   void updateParams(int level, int width, int height, int internalFormat, int type) {
      if (level > this.maxLevel) {
         this.maxLevel = level;
         this.needsUpdate = true;
      }

      if (level == 0) {
         int vkFormat = GlUtil.vulkanFormat(internalFormat, type);
         if (this.vulkanImage == null || this.width != width || this.height != height || vkFormat != this.vulkanImage.format) {
            this.width = width;
            this.height = height;
            this.vkFormat = vkFormat;
            this.needsUpdate = true;
         }
      }
   }

   void allocateIfNeeded() {
      if (this.needsUpdate) {
         this.allocateImage(this.width, this.height, this.vkFormat);
         this.updateSampler();
         this.needsUpdate = false;
      }
   }

   void allocateImage(int width, int height, int vkFormat) {
      VulkanImage previous = this.vulkanImage;
      if (this.vulkanImage != null) {
         this.vulkanImage.free();
      }

      if (VulkanImage.isDepthFormat(vkFormat)) {
         this.vulkanImage = VulkanImage.createDepthImage(vkFormat, width, height, 39, false, true);
      } else {
         this.vulkanImage = new VulkanImage.Builder(width, height)
            .setName(String.format("GlTexture %d", this.id))
            .setMipLevels(this.maxLevel + 1)
            .setFormat(vkFormat)
            .addUsage(16 | (StorageFormats.supports(vkFormat) ? 8 : 0))
            .createVulkanImage();
         clearNewImage(this.vulkanImage);
      }

      VkGlFramebuffer.textureReallocated(previous, this.vulkanImage);
   }

   private static void clearNewImage(VulkanImage image) {
      if (VulkanImage.getAspect(image.format) != 1) {
         return;
      }

      try (org.lwjgl.system.MemoryStack stack = org.lwjgl.system.MemoryStack.stackPush()) {
         org.lwjgl.vulkan.VkCommandBuffer uploads = net.vulkanmod.render.texture.ImageUploadHelper.INSTANCE.getOrStartCommandBuffer().getHandle();
         image.transitionImageLayout(stack, uploads, 7);
         org.lwjgl.vulkan.VkImageSubresourceRange.Buffer everything = org.lwjgl.vulkan.VkImageSubresourceRange.calloc(1, stack)
            .aspectMask(1)
            .levelCount(-1)
            .layerCount(-1);
         org.lwjgl.vulkan.VK10.vkCmdClearColorImage(uploads, image.getId(), 7, org.lwjgl.vulkan.VkClearColorValue.calloc(stack), everything);

         for (int level = 0; level < image.mipLevels; level++) {
            net.vulkanmod.vulkan.texture.ImageUtil.imageTransferMemoryBarrier(stack, uploads, image, level);
         }
      }
   }

   void updateSampler() {
      if (this.vulkanImage != null) {
         int addressMode = this.clamp ? 2 : 0;
         int vkMinFilter;
         int mipmapMode;
         switch (this.minFilter) {
            case 9728:
            case 9984:
               vkMinFilter = 0;
               mipmapMode = 0;
               break;
            case 9729:
            case 9987:
               vkMinFilter = 1;
               mipmapMode = 1;
               break;
            case 9985:
               vkMinFilter = 1;
               mipmapMode = 0;
               break;
            case 9986:
               vkMinFilter = 0;
               mipmapMode = 1;
               break;
            default:
               throw new IllegalStateException("Unexpected min filter value: %d".formatted(this.minFilter));
         }
         int vkMagFilter = switch (this.magFilter) {
            case 9728 -> 0;
            case 9729 -> 1;
            default -> throw new IllegalStateException("Unexpected mag filter value: %d".formatted(this.magFilter));
         };
         long sampler = SamplerManager.getSampler(addressMode, addressMode, vkMinFilter, vkMagFilter, mipmapMode, this.maxLod, false, 0.0F, -1);
         this.vulkanImage.setSampler(sampler);
      }
   }

   private void uploadSubImage(
      int level, int xOffset, int yOffset, int width, int height, int format, int type, long pixels, long available
   ) {
      if (this.vulkanImage == null) {
         return;
      }

      int texel = GLPixelConverter.bytesPerPixel(format, type);
      int stride = GLPixelConverter.rowStride(width, format, type);
      long start = GLPixelConverter.startOffset(width, format, type);
      if (start + (height - 1L) * stride + (long)width * texel > available) {
         Initializer.LOGGER.warn("Skipped a {}x{} texture upload whose source holds only {} bytes", width, height, available);
         return;
      }

      int vkFormat = this.vulkanImage.format;
      if (stride % texel == 0 && PixelTransfer.sameLayout(vkFormat, format, type)) {
         this.vulkanImage.uploadSubTextureAsync(level, 0, width, height, xOffset, yOffset, 0, 0, stride / texel, pixels + start);
      } else if (vkFormat == 37) {
         ByteBuffer rgba = GLPixelConverter.toRGBA8(pixels, width, height, format, type);
         this.vulkanImage.uploadSubTextureAsync(level, width, height, xOffset, yOffset, 0, 0, 0, rgba);
      } else {
         ByteBuffer converted = PixelTransfer.toImage(vkFormat, pixels + start, stride, width, height, format, type);
         if (converted != null) {
            try {
               this.vulkanImage.uploadSubTextureAsync(level, width, height, xOffset, yOffset, 0, 0, 0, converted);
            } finally {
               MemoryUtil.memFree(converted);
            }
         }
      }
   }

   void generateMipmaps() {
      ImageUtil.generateMipmaps(this.vulkanImage);
   }

   void setMaxLevel(int l) {
      if (l < 0) {
         throw new IllegalStateException("max level cannot be < 0.");
      }

      if (this.maxLevel != l) {
         this.maxLevel = l;
         this.needsUpdate = true;
      }
   }

   void setMaxLod(int l) {
      if (l < 0) {
         throw new IllegalStateException("max level cannot be < 0.");
      }

      if (this.maxLod != l) {
         this.maxLod = l;
         this.updateSampler();
      }
   }

   void setMagFilter(int v) {
      switch (v) {
         case 9728:
         case 9729:
            this.magFilter = v;
            this.updateSampler();
            return;
         default:
            throw new IllegalArgumentException("illegal mag filter value: " + v);
      }
   }

   void setMinFilter(int v) {
      switch (v) {
         case 9728:
         case 9729:
         case 9984:
         case 9985:
         case 9986:
         case 9987:
            this.minFilter = v;
            this.updateSampler();
            return;
         default:
            throw new IllegalArgumentException("illegal min filter value: " + v);
      }
   }

   public boolean isClamp() {
      return this.clamp;
   }

   public static void setBoundClamp(VulkanImage image, boolean clamp) {
      if (boundTexture != null && boundTexture.vulkanImage == image) {
         boundTexture.clamp = clamp;
      }
   }

   void setClamp(int v) {
      if (v == 33071) {
         this.clamp = true;
      } else {
         this.clamp = false;
      }

      this.updateSampler();
   }

   public VulkanImage getVulkanImage() {
      return this.vulkanImage;
   }

   public void setVulkanImage(VulkanImage vulkanImage) {
      VkGlFramebuffer.textureReallocated(this.vulkanImage, vulkanImage);
      this.vulkanImage = vulkanImage;
      this.width = vulkanImage.width;
      this.height = vulkanImage.height;
      this.maxLevel = vulkanImage.mipLevels;
      this.vkFormat = vulkanImage.format;
   }
}
