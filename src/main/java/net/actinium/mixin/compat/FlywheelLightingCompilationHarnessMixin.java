package net.actinium.mixin.compat;

import net.actinium.compat.flywheel.ProgramSets;
import dev.engine_room.flywheel.backend.compile.core.CompilationHarness;
import dev.engine_room.flywheel.backend.compile.core.ShaderCache;
import dev.engine_room.flywheel.backend.compile.core.ShaderResult.Success;
import dev.engine_room.flywheel.backend.gl.GlObject;
import it.unimi.dsi.fastutil.ints.Int2ObjectArrayMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.util.HashMap;
import java.util.Map;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = CompilationHarness.class, remap = false)
public abstract class FlywheelLightingCompilationHarnessMixin implements ProgramSets {
   @Shadow
   @Final
   private ShaderCache shaderCache;
   @Shadow
   @Final
   private Map<Object, Object> programs;
   @Unique
   private final Int2ObjectMap<ProgramSets.Parked> actinium$parked = new Int2ObjectArrayMap(2);

   @Override
   public void actinium$swapPrograms(int oldBuffers, int newBuffers) {
      Map<Object, Object> shaders = ((FlywheelLightingShaderCacheAccessor)this.shaderCache).actinium$shaders();
      this.actinium$parked.put(oldBuffers, new ProgramSets.Parked(new HashMap<>(this.programs), new HashMap<>(shaders)));
      this.programs.clear();
      shaders.clear();
      ProgramSets.Parked next = (ProgramSets.Parked)this.actinium$parked.remove(newBuffers);
      if (next != null) {
         this.programs.putAll(next.programs());
         shaders.putAll(next.shaders());
      }
   }

   @Inject(method = "delete", at = @At("HEAD"), require = 0)
   private void actinium$deleteParked(CallbackInfo ci) {
      ObjectIterator var2 = this.actinium$parked.values().iterator();

      while (var2.hasNext()) {
         ProgramSets.Parked set = (ProgramSets.Parked)var2.next();
         set.programs().values().forEach(program -> ((GlObject)program).delete());
         set.shaders().values().forEach(shader -> {
            if (shader instanceof Success compiled) {
               compiled.shader().delete();
            }
         });
      }

      this.actinium$parked.clear();
   }
}
