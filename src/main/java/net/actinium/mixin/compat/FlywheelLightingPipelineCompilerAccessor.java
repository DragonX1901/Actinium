package net.actinium.mixin.compat;

import dev.engine_room.flywheel.backend.compile.PipelineCompiler;
import dev.engine_room.flywheel.backend.compile.core.CompilationHarness;
import java.util.Set;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = PipelineCompiler.class, remap = false)
public interface FlywheelLightingPipelineCompilerAccessor {
   @Accessor("ALL")
   static Set<PipelineCompiler> actinium$all() {
      throw new AssertionError();
   }

   @Accessor("harness")
   CompilationHarness<?> actinium$harness();
}
