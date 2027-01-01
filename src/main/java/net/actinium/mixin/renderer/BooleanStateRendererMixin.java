package net.actinium.mixin.renderer;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.actinium.renderer.GlEmulation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "com.mojang.blaze3d.platform.GlStateManager$BooleanState")
public abstract class BooleanStateRendererMixin {
    @WrapOperation(
            method = "setEnabled",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL11;glEnable(I)V"),
            remap = false)
    private void actinium$enable(int cap, Operation<Void> original) {
        GlEmulation.setCapability(cap, true);
    }

    @WrapOperation(
            method = "setEnabled",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL11;glDisable(I)V"),
            remap = false)
    private void actinium$disable(int cap, Operation<Void> original) {
        GlEmulation.setCapability(cap, false);
    }
}
