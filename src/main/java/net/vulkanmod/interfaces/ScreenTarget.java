package net.vulkanmod.interfaces;

import com.mojang.blaze3d.pipeline.RenderTarget;

public interface ScreenTarget {
   boolean actinium$isScreen();

   static boolean isScreen(RenderTarget target) {
      return target instanceof ScreenTarget screenTarget && screenTarget.actinium$isScreen();
   }
}
