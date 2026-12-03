package net.vulkanmod.gl;

import net.vulkanmod.vulkan.shader.descriptor.ImageDescriptor;
import net.vulkanmod.vulkan.texture.VulkanImage;

public final class GlImageDescriptor extends ImageDescriptor {
   private final int target;
   private final char component;
   private int unit;

   public GlImageDescriptor(int binding, String glslType, String name) {
      super(binding, glslType, name, 0, GlTypedTexture.targetOf(glslType) == GlTypedTexture.GL_TEXTURE_BUFFER ? 5 : 3);
      this.target = GlTypedTexture.targetOf(glslType);
      this.component = GlTypedTexture.componentOf(glslType);
   }

   public void setUnit(int unit) {
      this.unit = unit;
   }

   @Override
   public VulkanImage getImage() {
      if (this.target == GlTypedTexture.GL_TEXTURE_BUFFER) {
         return GlImageUnits.image(-1);
      }

      return this.target == GlTypedTexture.GL_TEXTURE_2D && this.component == 'f'
         ? GlImageUnits.image(this.unit)
         : GlImageUnits.typedImage(this.unit, this.target, this.component);
   }

   @Override
   public long getImageView(VulkanImage image) {
      if (this.target == GlTypedTexture.GL_TEXTURE_BUFFER) {
         return GlImageUnits.bufferView(this.unit, this.component);
      }

      if (this.target != GlTypedTexture.GL_TEXTURE_2D || this.component != 'f') {
         return image.getImageView();
      }

      int level = GlImageUnits.level(this.unit, image);
      return level > 0 ? image.getLevelImageView(level) : image.getImageView();
   }

   @Override
   public boolean isTexelBuffer() {
      return this.target == GlTypedTexture.GL_TEXTURE_BUFFER;
   }
}
