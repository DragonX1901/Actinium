package net.vulkanmod.gl;

import net.vulkanmod.vulkan.shader.descriptor.ImageDescriptor;
import net.vulkanmod.vulkan.texture.VulkanImage;

public final class GlTypedSamplerDescriptor extends ImageDescriptor {
   private final int target;
   private final char component;
   private int unit;

   public GlTypedSamplerDescriptor(int binding, String glslType, String name) {
      super(binding, glslType, name, 0, GlTypedTexture.targetOf(glslType) == GlTypedTexture.GL_TEXTURE_BUFFER ? 4 : 1);
      this.target = GlTypedTexture.targetOf(glslType);
      this.component = GlTypedTexture.componentOf(glslType);
   }

   @Override
   public void setImageIdx(int unit) {
      this.unit = unit;
      super.setImageIdx(unit);
   }

   @Override
   public VulkanImage getImage() {
      return this.target == GlTypedTexture.GL_TEXTURE_BUFFER
         ? GlTypedTexture.imageFor(GlTypedTexture.GL_TEXTURE_2D, -1, 'f')
         : GlTypedTexture.imageFor(this.target, this.unit, this.component);
   }

   @Override
   public long getImageView(VulkanImage image) {
      return this.target == GlTypedTexture.GL_TEXTURE_BUFFER ? GlTypedTexture.bufferViewFor(this.unit, this.component) : image.getImageView();
   }

   @Override
   public boolean isTexelBuffer() {
      return this.target == GlTypedTexture.GL_TEXTURE_BUFFER;
   }
}
