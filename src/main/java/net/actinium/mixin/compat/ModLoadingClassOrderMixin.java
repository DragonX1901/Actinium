package net.actinium.mixin.compat;

import net.minecraft.client.renderer.RenderType;
import net.neoforged.neoforge.client.loading.ClientModLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ClientModLoader.class, remap = false)
public abstract class ModLoadingClassOrderMixin {
    @Inject(method = "begin", at = @At("HEAD"))
    private static void actinium$initialiseRenderTypes(CallbackInfo ci) {
        RenderType.solid();
    }
}
