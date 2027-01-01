package net.actinium.mixin.compat;

import net.actinium.compat.veil.BoundFramebuffer;
import net.vulkanmod.gl.VkGlFramebuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = VkGlFramebuffer.class, remap = false)
public abstract class VeilVkGlFramebufferMixin {
   @Inject(method = "bindFramebuffer", at = @At("RETURN"), require = 0)
   private static void actinium$recordBinding(int target, int id, CallbackInfo ci) {
      BoundFramebuffer.bound(target, id);
   }

   @Inject(method = "deleteFramebuffer", at = @At("RETURN"), require = 0)
   private static void actinium$recordDeletion(int id, CallbackInfo ci) {
      BoundFramebuffer.deleted(id);
   }
}
