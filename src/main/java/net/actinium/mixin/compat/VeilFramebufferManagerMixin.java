package net.actinium.mixin.compat;

import foundry.veil.api.client.render.framebuffer.AdvancedFbo;
import foundry.veil.api.client.render.framebuffer.FramebufferDefinition;
import foundry.veil.api.client.render.framebuffer.FramebufferManager;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = FramebufferManager.class, remap = false)
public abstract class VeilFramebufferManagerMixin {
   @Shadow
   @Final
   private Map<ResourceLocation, AdvancedFbo> framebuffers;
   @Shadow
   @Final
   private Set<ResourceLocation> manualFramebuffers;
   @Unique
   private final Map<ResourceLocation, AdvancedFbo> actinium$madeByVeil = new HashMap<>();

   @Inject(method = "initFramebuffer", at = @At("RETURN"), require = 0)
   private void actinium$remember(ResourceLocation name, FramebufferDefinition definition, @Coerce Object runtime, CallbackInfo ci) {
      this.actinium$madeByVeil.put(name, this.framebuffers.get(name));
   }

   @Inject(method = "free", at = @At("HEAD"), require = 0)
   private void actinium$freeSkipped(CallbackInfo ci) {
      this.actinium$madeByVeil.forEach((name, fbo) -> {
         if (fbo != null && this.manualFramebuffers.contains(name) && this.framebuffers.get(name) == fbo) {
            fbo.free();
         }
      });
      this.actinium$madeByVeil.clear();
   }
}
