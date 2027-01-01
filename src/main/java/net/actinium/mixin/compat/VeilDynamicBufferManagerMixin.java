package net.actinium.mixin.compat;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.actinium.compat.CompatFeature;
import foundry.veil.api.client.render.framebuffer.AdvancedFbo;
import foundry.veil.impl.client.render.dynamicbuffer.DynamicBufferManager;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.NativeResource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = DynamicBufferManager.class, remap = false)
public abstract class VeilDynamicBufferManagerMixin {
   @Shadow
   @Final
   private Map<ResourceLocation, AdvancedFbo> framebuffers;
   @Unique
   private final Map<ResourceLocation, Int2ObjectMap<AdvancedFbo>> actinium$parked = new HashMap<>();

   @Shadow
   public abstract boolean isEnabled();

   @Inject(method = "setupRenderState", at = @At("HEAD"), require = 0)
   private void actinium$followSwapchain(ResourceLocation name, @Nullable RenderTarget target, boolean setViewport, CallbackInfo ci) {
      if (target != null && this.isEnabled() && CompatFeature.VEIL.active()) {
         AdvancedFbo current = this.framebuffers.get(name);
         if (current != null) {
            int wanted = target.getColorTextureId();
            int held = current.getColorTextureAttachment(0).getId();
            if (wanted != held) {
               Int2ObjectMap<AdvancedFbo> parked = this.actinium$parked.computeIfAbsent(name, key -> new Int2ObjectOpenHashMap(4));
               parked.put(held, current);
               AdvancedFbo next = (AdvancedFbo)parked.remove(wanted);
               if (next != null) {
                  this.framebuffers.put(name, next);
               } else {
                  this.framebuffers.remove(name);
               }
            }
         }
      }
   }

   @Inject(method = "deleteFramebuffers", at = @At("HEAD"), require = 0)
   private void actinium$freeParked(CallbackInfo ci) {
      for (Int2ObjectMap<AdvancedFbo> parked : this.actinium$parked.values()) {
         parked.values().forEach(NativeResource::free);
      }

      this.actinium$parked.clear();
   }
}
