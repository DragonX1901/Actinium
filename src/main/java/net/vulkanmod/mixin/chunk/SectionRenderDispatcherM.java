package net.vulkanmod.mixin.chunk;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.SectionBufferBuilderPool;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.util.thread.ProcessorMailbox;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SectionRenderDispatcher.class)
public class SectionRenderDispatcherM {
   @Unique
   private static final int MOD_SECTION_BUFFERS = 2;
   @Shadow
   @Final
   private SectionBufferBuilderPool bufferPool;
   @Shadow
   private volatile boolean closed;
   @Unique
   private boolean buffersReady;

   @WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/thread/ProcessorMailbox;tell(Ljava/lang/Object;)V"))
   private void redirectTask(ProcessorMailbox instance, Object object, Operation<Void> original) {
   }

   @Inject(method = "runTask", at = @At("HEAD"))
   private void allocateOnFirstUse(CallbackInfo ci) {
      if (this.buffersReady || this.closed) {
         return;
      }

      this.buffersReady = true;
      while (this.bufferPool.getFreeBufferCount() < MOD_SECTION_BUFFERS) {
         this.bufferPool.release(new SectionBufferBuilderPack());
      }
   }
}
