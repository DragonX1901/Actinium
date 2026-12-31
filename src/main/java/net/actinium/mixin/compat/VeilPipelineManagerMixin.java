package net.actinium.mixin.compat;

import net.actinium.compat.veil.TerrainPipelines;
import net.vulkanmod.render.shader.PipelineManager;
import net.vulkanmod.render.vertex.TerrainRenderType;
import net.vulkanmod.vulkan.shader.GraphicsPipeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = PipelineManager.class, remap = false)
public abstract class VeilPipelineManagerMixin {
   @Inject(method = "getTerrainShader", at = @At("RETURN"), cancellable = true, require = 0)
   private static void actinium$selectForVeil(TerrainRenderType type, CallbackInfoReturnable<GraphicsPipeline> cir) {
      if (TerrainPipelines.isCollecting()) {
         cir.setReturnValue(TerrainPipelines.select((GraphicsPipeline)cir.getReturnValue()));
      }
   }

   @Inject(method = "destroyPipelines", at = @At("HEAD"), require = 0)
   private static void actinium$destroy(CallbackInfo ci) {
      TerrainPipelines.destroy();
   }
}
