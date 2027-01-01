package net.actinium.compat.veil;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.actinium.compat.CompatFeature;
import foundry.veil.api.client.render.VeilLevelPerspectiveRenderer;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.api.client.render.framebuffer.FramebufferStack;
import foundry.veil.impl.client.render.dynamicbuffer.DynamicBufferManager;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;

public final class VeilTargets {
   private VeilTargets() {
   }

   public static int collecting() {
      if (VeilRenderSystem.renderer() != null && !VeilLevelPerspectiveRenderer.isRenderingPerspective()) {
         DynamicBufferManager buffers = VeilRenderSystem.renderer().getDynamicBufferManger();
         return buffers.isEnabled() ? buffers.getActiveBuffers() : 0;
      } else {
         return 0;
      }
   }

   public static void pushMain() {
      push(DynamicBufferManager.MAIN_WRAPPER, Minecraft.getInstance().getMainRenderTarget());
   }

   public static void popMain() {
      FramebufferStack.pop(DynamicBufferManager.MAIN_WRAPPER);
   }

   private static void push(ResourceLocation name, RenderTarget target) {
      FramebufferStack.push(name);
      VeilRenderSystem.renderer().getDynamicBufferManger().setupRenderState(name, target, true);
   }

   public static boolean usable() {
      return CompatFeature.VEIL.active();
   }
}
