package net.vulkanmod.mixin.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "com.mojang.blaze3d.platform.GlStateManager$BooleanState")
public class GlBooleanStateM {
   @WrapOperation(method = "setEnabled", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL11;glEnable(I)V"), remap = false)
   private void enable(int cap, Operation<Void> original) {
   }

   @WrapOperation(method = "setEnabled", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL11;glDisable(I)V"), remap = false)
   private void disable(int cap, Operation<Void> original) {
   }
}
