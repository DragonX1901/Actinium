package net.actinium.mixin.perf;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.actinium.perf.uranium.SharedLightMap;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.lighting.BlockLightSectionStorage;
import net.minecraft.world.level.lighting.SkyLightSectionStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin({BlockLightSectionStorage.class, SkyLightSectionStorage.class})
public abstract class LightStorageMixin {
    @ModifyExpressionValue(method = "<init>", at = @At(value = "NEW", target = "it/unimi/dsi/fastutil/longs/Long2ObjectOpenHashMap"))
    private static Long2ObjectOpenHashMap<DataLayer> actinium$shareUnchangedLight(Long2ObjectOpenHashMap<DataLayer> map) {
        return new SharedLightMap();
    }
}
