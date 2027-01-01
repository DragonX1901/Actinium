package net.actinium.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.actinium.compat.veil.TerrainPipelines;
import net.actinium.compat.veil.VeilTargets;
import net.vulkanmod.render.chunk.WorldRenderer;
import net.vulkanmod.vulkan.pass.MainPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = WorldRenderer.class, remap = false)
public abstract class VeilWorldRendererMixin {
   @Unique
   private boolean actinium$pushed;

   @WrapOperation(
      method = {"renderSectionLayer", "resolveOcclusion"},
      at = @At(value = "INVOKE", target = "Lnet/vulkanmod/vulkan/pass/MainPass;rebindMainTarget()V"),
      require = 0
   )
   private void actinium$bindVeilTarget(MainPass mainPass, Operation<Void> original) {
      int buffers = VeilTargets.usable() ? VeilTargets.collecting() : 0;
      TerrainPipelines.collecting(buffers);
      if (buffers == 0) {
         original.call(mainPass);
      } else {
         if (this.actinium$pushed) {
            VeilTargets.popMain();
         }

         VeilTargets.pushMain();
         this.actinium$pushed = true;
      }
   }

   @Inject(method = "renderSectionLayer", at = @At("RETURN"), require = 0)
   private void actinium$restoreTarget(CallbackInfo ci) {
      TerrainPipelines.collecting(0);
      if (this.actinium$pushed) {
         this.actinium$pushed = false;
         VeilTargets.popMain();
      }
   }
}
