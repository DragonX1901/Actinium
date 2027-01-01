package net.actinium.mixin.compat;

import com.mojang.blaze3d.systems.RenderSystem;
import net.actinium.interop.bridge.GLContextBridge;
import org.lwjgl.opengl.GL;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = RenderSystem.class, remap = false)
public abstract class FlywheelBridgeMixin {
    @Inject(method = "initRenderer", at = @At("HEAD"), require = 0)
    private static void actinium$prepareBridge(CallbackInfo ci) {
        if (GLContextBridge.wanted()) {
            GLContextBridge.install();
        }
        if (GLContextBridge.isActive()) {
            GL.setCapabilities(GL.getCapabilities());
        }
    }
}