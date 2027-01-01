package net.actinium.mixin.compat;

import net.actinium.compat.flywheel.FlywheelBuffers;
import dev.engine_room.flywheel.backend.engine.instancing.InstancedDrawManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = InstancedDrawManager.class, remap = false)
public abstract class FlywheelLightingInstancedDrawManagerMixin {
   @Inject(method = "submitDraws", at = @At("HEAD"), require = 0)
   private void actinium$bindVeilTarget(CallbackInfo ci) {
      FlywheelBuffers.beginDraws();
   }

   @Inject(method = "submitDraws", at = @At("RETURN"), require = 0)
   private void actinium$restoreTarget(CallbackInfo ci) {
      FlywheelBuffers.endDraws();
   }
}
