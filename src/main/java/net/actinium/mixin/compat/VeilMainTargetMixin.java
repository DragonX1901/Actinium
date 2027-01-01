package net.actinium.mixin.compat;

import com.mojang.blaze3d.pipeline.MainTarget;
import net.actinium.compat.veil.BoundFramebuffer;
import net.vulkanmod.interfaces.ScreenTarget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MainTarget.class, priority = 1100)
public abstract class VeilMainTargetMixin {
   @Inject(method = "bindWrite(Z)V", at = @At("RETURN"), require = 0)
   private void actinium$recordBinding(boolean setViewport, CallbackInfo ci) {
      if (ScreenTarget.isScreen((MainTarget)(Object)this)) {
         BoundFramebuffer.bound(36160, 0);
      }
   }
}
