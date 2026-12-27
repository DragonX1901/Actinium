package net.vulkanmod.mixin.texture.image;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.NativeImage.Format;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import java.util.Locale;
import net.actinium.interop.PixelTransfer;
import net.vulkanmod.gl.VkGlTexture;
import net.vulkanmod.vulkan.texture.ImageUtil;
import net.vulkanmod.vulkan.texture.SamplerManager;
import net.vulkanmod.vulkan.texture.VTextureSelector;
import net.vulkanmod.vulkan.texture.VulkanImage;
import net.vulkanmod.vulkan.util.ColorUtil;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(NativeImage.class)
public abstract class MNativeImage {
   @Shadow
   private long pixels;
   @Shadow
   private long size;
   @Shadow
   @Final
   private Format format;
   @Shadow
   @Final
   private int width;
   @Shadow
   @Final
   private int height;
   private ByteBuffer buffer;

   @Shadow
   public abstract void close();

   @Shadow
   public abstract int getWidth();

   @Shadow
   public abstract int getHeight();

   @Shadow
   public abstract void setPixelRGBA(int var1, int var2, int var3);

   @Shadow
   public abstract int getPixelRGBA(int var1, int var2);

   @Shadow
   protected abstract void checkAllocated();

   @Inject(method = "<init>(Lcom/mojang/blaze3d/platform/NativeImage$Format;IIZ)V", at = @At("RETURN"))
   private void constr(Format format, int width, int height, boolean useStb, CallbackInfo ci) {
      if (this.pixels != 0L) {
         this.buffer = MemoryUtil.memByteBuffer(this.pixels, (int)this.size);
      }
   }

   @Inject(method = "<init>(Lcom/mojang/blaze3d/platform/NativeImage$Format;IIZJ)V", at = @At("RETURN"))
   private void constr(Format format, int width, int height, boolean useStb, long pixels, CallbackInfo ci) {
      if (this.pixels != 0L) {
         this.buffer = MemoryUtil.memByteBuffer(this.pixels, (int)this.size);
      }
   }

   @Overwrite
   private void _upload(
      int level,
      int xOffset,
      int yOffset,
      int unpackSkipPixels,
      int unpackSkipRows,
      int widthIn,
      int heightIn,
      boolean blur,
      boolean clamp,
      boolean mipmap,
      boolean autoClose
   ) {
      RenderSystem.assertOnRenderThreadOrInit();
      this.checkAllocated();
      VulkanImage image = VTextureSelector.getBoundTexture();
      if (image == null || PixelTransfer.sameLayout(image.format, this.format.glFormat(), 5121)) {
         VTextureSelector.uploadSubTexture(level, widthIn, heightIn, xOffset, yOffset, unpackSkipRows, unpackSkipPixels, this.getWidth(), this.buffer);
      } else {
         this.uploadConverted(image.format, level, xOffset, yOffset, unpackSkipPixels, unpackSkipRows, widthIn, heightIn);
      }

      long sampler = SamplerManager.getSampler(clamp, blur, 100);
      image.setSampler(sampler);
      VkGlTexture.setBoundClamp(image, clamp);
      if (autoClose) {
         this.close();
      }
   }

   @Unique
   private void uploadConverted(int vkFormat, int level, int xOffset, int yOffset, int skipPixels, int skipRows, int width, int height) {
      int components = this.format.components();
      long source = this.pixels + ((long)skipRows * this.width + skipPixels) * components;
      ByteBuffer converted = PixelTransfer.toImage(vkFormat, source, this.width * components, width, height, this.format.glFormat(), 5121);
      if (converted != null) {
         try {
            VTextureSelector.uploadSubTexture(level, width, height, xOffset, yOffset, 0, 0, width, converted);
         } finally {
            MemoryUtil.memFree(converted);
         }
      }
   }

   @Overwrite
   public void downloadTexture(int level, boolean removeAlpha) {
      RenderSystem.assertOnRenderThread();
      this.checkAllocated();
      if (removeAlpha && this.format.hasAlpha() && this.format != Format.RGBA) {
         throw new IllegalArgumentException(String.format(Locale.ROOT, "getPixelRGBA only works on RGBA images; have %s", this.format));
      }

      VulkanImage image = VTextureSelector.getBoundTexture(0);
      if (image == null || level >= image.mipLevels) {
         return;
      }

      int levelWidth = Math.max(1, image.width >> level);
      int levelHeight = Math.max(1, image.height >> level);
      boolean sameSize = levelWidth == this.width && levelHeight == this.height;
      boolean swapped = image.format == 44 && this.format == Format.RGBA;
      if (sameSize && (swapped || PixelTransfer.sameLayout(image.format, this.format.glFormat(), 5121))) {
         ImageUtil.downloadTexture(image, level, this.pixels);
      } else {
         swapped = false;
         ByteBuffer copy = MemoryUtil.memAlloc(ImageUtil.downloadSize(image, level));

         try {
            ImageUtil.downloadTexture(image, level, MemoryUtil.memAddress(copy));
            PixelTransfer.fromImage(
               image.format,
               copy,
               levelWidth,
               Math.min(levelWidth, this.width),
               Math.min(levelHeight, this.height),
               this.format.glFormat(),
               this.width * this.format.components(),
               this.pixels
            );
         } finally {
            MemoryUtil.memFree(copy);
         }
      }

      int opaque = removeAlpha && this.format.hasAlpha() ? 255 << this.format.alphaOffset() : 0;
      if (swapped || opaque != 0) {
         for (long l = 0L; l < this.width * this.height * 4L; l += 4L) {
            int v = MemoryUtil.memGetInt(this.pixels + l);
            MemoryUtil.memPutInt(this.pixels + l, (swapped ? ColorUtil.BGRAtoRGBA(v) : v) | opaque);
         }
      }
   }
}
