package net.vulkanmod.mixin.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.systems.TimerQuery;
import java.util.Optional;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.main.GameConfig;
import net.vulkanmod.Initializer;
import net.vulkanmod.render.texture.SpriteUpdateUtil;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.Vulkan;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public class MinecraftMixin {
   @Shadow
   @Final
   public Options options;

   @Inject(
      method = "<init>",
      at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;initBackendSystem()Lnet/minecraft/util/TimeSource$NanoTimeSource;")
   )
   private void initPlatform(GameConfig gameConfig, CallbackInfo ci) {
      Initializer.onPreGlfwInit();
   }

   @Inject(method = "<init>", at = @At("RETURN"))
   private void forceGraphicsMode(GameConfig gameConfig, CallbackInfo ci) {
      OptionInstance<GraphicsStatus> graphicsModeOption = this.options.graphicsMode();
      if (graphicsModeOption.get() == GraphicsStatus.FABULOUS) {
         Initializer.LOGGER.error("Fabulous graphics mode not supported, forcing Fancy");
         graphicsModeOption.set(GraphicsStatus.FANCY);
      }
   }

   @WrapOperation(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/TimerQuery;getInstance()Ljava/util/Optional;"))
   private Optional<TimerQuery> removeTimer(Operation<Optional<TimerQuery>> original) {
      return Optional.empty();
   }

   @Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;tick()V"))
   private void redirectResourceTick(boolean bl, CallbackInfo ci, @Local(ordinal = 0) int i, @Local(ordinal = 1) int j) {
      int n = Math.min(10, i) - 1;
      boolean doUpload = j == n;
      SpriteUpdateUtil.setDoUpload(doUpload);
   }

   @Inject(method = "close", at = @At("HEAD"))
   public void close(CallbackInfo ci) {
      Vulkan.waitIdle();
   }

   @Inject(method = "close", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/VirtualScreen;close()V"))
   public void close2(CallbackInfo ci) {
      Vulkan.cleanUp();
   }

   @Inject(method = "resizeDisplay", at = @At("HEAD"))
   public void onResolutionChanged(CallbackInfo ci) {
      Renderer.scheduleSwapChainUpdate();
   }

   @WrapOperation(method = "setScreen", at = @At(value = "FIELD", target = "Lnet/minecraft/client/Minecraft;noRender:Z", opcode = 181))
   private void keepVar(Minecraft instance, boolean value, Operation<Void> original) {
   }
}
