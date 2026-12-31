package net.actinium.mixin.compat;

import foundry.veil.api.client.render.framebuffer.AdvancedFboAttachment;
import foundry.veil.impl.client.render.framebuffer.AdvancedFboImpl;
import foundry.veil.impl.client.render.framebuffer.LegacyAdvancedFboImpl;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LegacyAdvancedFboImpl.class, remap = false)
public abstract class VeilLegacyAdvancedFboImplMixin extends AdvancedFboImpl {
   private VeilLegacyAdvancedFboImplMixin(int width, int height, AdvancedFboAttachment[] color, @Nullable AdvancedFboAttachment depth, @Nullable String label) {
      super(width, height, color, depth, label);
   }

   @Shadow
   private void setDrawBuffers(int[] buffers) {
      throw new AssertionError();
   }

   @Inject(method = "create", at = @At("RETURN"), require = 0)
   private void actinium$applyDrawBuffers(CallbackInfo ci) {
      if (this.drawBuffers.length > 1) {
         this.setDrawBuffers(this.drawBuffers);
      }
   }

   @Inject(method = "drawBuffers", at = @At("HEAD"), require = 0)
   private void actinium$keepReferenceList(int[] buffers, CallbackInfo ci) {
      this.currentDrawBuffers = (int[])this.currentDrawBuffers.clone();
   }
}
