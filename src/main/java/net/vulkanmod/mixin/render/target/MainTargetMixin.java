package net.vulkanmod.mixin.render.target;

import com.mojang.blaze3d.pipeline.MainTarget;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import net.minecraft.client.Minecraft;
import net.vulkanmod.interfaces.ScreenTarget;
import net.vulkanmod.vulkan.Renderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Unique;

@Mixin(MainTarget.class)
public class MainTargetMixin extends RenderTarget implements ScreenTarget {
   @Unique
   private boolean screen;

   public MainTargetMixin(boolean useDepth) {
      super(useDepth);
   }

   @Overwrite
   private void createFrameBuffer(int width, int height) {
      this.screen = Minecraft.getInstance().getMainRenderTarget() == null;
      this.createBuffers(width, height, Minecraft.ON_OSX);
   }

   public void createBuffers(int width, int height, boolean clearError) {
      if (!this.screen) {
         super.createBuffers(width, height, clearError);
         GlStateManager._glBindFramebuffer(36160, 0);
         return;
      }

      this.frameBufferId = 0;
      this.viewWidth = width;
      this.viewHeight = height;
      this.width = width;
      this.height = height;
   }

   public void bindWrite(boolean setViewport) {
      if (this.screen) {
         Renderer.getInstance().getMainPass().rebindMainTarget();
      } else {
         super.bindWrite(setViewport);
      }
   }

   public void bindRead() {
      if (this.screen) {
         Renderer.getInstance().getMainPass().bindAsTexture();
      } else {
         super.bindRead();
      }
   }

   public int getDepthTextureId() {
      return this.screen ? Renderer.getInstance().getMainPass().getDepthAttachment().id : super.getDepthTextureId();
   }

   public int getColorTextureId() {
      return this.screen ? Renderer.getInstance().getMainPass().getColorAttachment().id : super.getColorTextureId();
   }

   @Override
   public boolean actinium$isScreen() {
      return this.screen;
   }
}
