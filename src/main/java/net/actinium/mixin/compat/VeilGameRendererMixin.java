package net.actinium.mixin.compat;

import net.actinium.compat.CompatFeature;
import net.actinium.compat.veil.ModifiedShaders;
import foundry.veil.api.client.render.VeilRenderSystem;
import java.util.Map;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class VeilGameRendererMixin {
   @Shadow
   @Final
   private Map<String, ShaderInstance> shaders;

   @Inject(method = "reloadShaders", at = @At("RETURN"), require = 0)
   private void actinium$rebuildVariants(ResourceProvider resources, CallbackInfo ci) {
      if (CompatFeature.VEIL.active() && VeilRenderSystem.renderer() != null) {
         ModifiedShaders.prepare(this.shaders.values());
         if (VeilRenderSystem.renderer().getDynamicBufferManger().getActiveBuffers() != 0) {
            VeilRenderSystem.renderer().getVanillaShaderCompiler().reload(this.shaders.values());
         }
      }
   }
}
