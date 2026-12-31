package net.actinium.mixin.compat;

import net.minecraft.client.renderer.RenderType;
import net.neoforged.neoforge.client.loading.ClientModLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * RenderType and its parent RenderStateShard need each other to initialise. Mods are constructed on
 * parallel threads, and when one thread starts with the child and another with the parent the game
 * hangs while loading. Seen with Immersive Portals next to Create Aeronautics. Initialising them
 * here, on one thread, before any mod is constructed removes the race.
 */
@Mixin(value = ClientModLoader.class, remap = false)
public abstract class ModLoadingClassOrderMixin {
    @Inject(method = "begin", at = @At("HEAD"))
    private static void actinium$initialiseRenderTypes(CallbackInfo ci) {
        RenderType.solid();
    }
}
