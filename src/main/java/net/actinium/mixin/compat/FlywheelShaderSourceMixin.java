package net.actinium.mixin.compat;

import net.actinium.compat.flywheel.FlywheelTransparency;
import dev.engine_room.flywheel.backend.compile.core.Compilation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = Compilation.class, remap = false)
public abstract class FlywheelShaderSourceMixin {
   @ModifyArg(
      method = "compile",
      at = @At(value = "INVOKE", target = "Ldev/engine_room/flywheel/backend/gl/GlCompat;safeShaderSource(ILjava/lang/CharSequence;)V"),
      index = 1,
      require = 0
   )
   private CharSequence actinium$turnLayeredReads(CharSequence source) {
      return FlywheelTransparency.patch(source);
   }
}
