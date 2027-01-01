package net.actinium.mixin.compat;

import dev.engine_room.flywheel.backend.compile.core.ShaderCache;
import java.util.Map;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = ShaderCache.class, remap = false)
public interface FlywheelLightingShaderCacheAccessor {
   @Accessor("inner")
   Map<Object, Object> actinium$shaders();
}
