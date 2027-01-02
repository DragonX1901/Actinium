package net.vulkanmod.mixin.render.entity;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import it.unimi.dsi.fastutil.objects.Object2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectListIterator;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.vulkanmod.Initializer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.At.Shift;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public class LevelRendererM {
   @Shadow
   @Final
   private Minecraft minecraft;
   @Unique
   private Object2ReferenceOpenHashMap<MultiBufferSource, Map<Class<? extends Entity>, ObjectArrayList<Entity>>> bufferSourceMap = new Object2ReferenceOpenHashMap();
   @Unique
   boolean managed;

   @Inject(
      method = "renderLevel",
      at = @At(
         value = "INVOKE",
         target = "Lnet/minecraft/client/renderer/LevelRenderer;setupRender(Lnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/culling/Frustum;ZZ)V",
         shift = Shift.AFTER
      )
   )
   private void clearMap(
      DeltaTracker deltaTracker,
      boolean bl,
      Camera camera,
      GameRenderer gameRenderer,
      LightTexture lightTexture,
      Matrix4f matrix4f,
      Matrix4f matrix4f2,
      CallbackInfo ci
   ) {
      ObjectIterator var9 = this.bufferSourceMap.keySet().iterator();

      while (var9.hasNext()) {
         MultiBufferSource bufferSource = (MultiBufferSource)var9.next();
         Map<Class<? extends Entity>, ObjectArrayList<Entity>> entityMap = (Map<Class<? extends Entity>, ObjectArrayList<Entity>>)this.bufferSourceMap
            .get(bufferSource);
         entityMap.clear();
      }

      this.managed = true;
   }

   @Shadow
   private void renderEntity(Entity entity, double camX, double camY, double camZ, float partialTick, PoseStack poseStack, MultiBufferSource bufferSource) {
   }

   @WrapOperation(
      method = "renderLevel",
      at = @At(
         value = "INVOKE",
         target = "Lnet/minecraft/client/renderer/LevelRenderer;renderEntity(Lnet/minecraft/world/entity/Entity;DDDFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;)V"
      )
   )
   private void queueEntity(
      LevelRenderer renderer,
      Entity entity,
      double camX,
      double camY,
      double camZ,
      float partialTick,
      PoseStack poseStack,
      MultiBufferSource bufferSource,
      Operation<Void> original
   ) {
      if (Initializer.CONFIG.entityCulling && this.managed) {
         this.bufferSourceMap
            .computeIfAbsent(bufferSource, source -> new Object2ReferenceOpenHashMap<>())
            .computeIfAbsent(entity.getClass(), type -> new ObjectArrayList<>())
            .add(entity);
      } else {
         original.call(renderer, entity, camX, camY, camZ, partialTick, poseStack, bufferSource);
      }
   }

   @Inject(
      method = "renderLevel",
      at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;endLastBatch()V", shift = Shift.AFTER, ordinal = 0)
   )
   private void renderEntities(
      DeltaTracker deltaTracker,
      boolean bl,
      Camera camera,
      GameRenderer gameRenderer,
      LightTexture lightTexture,
      Matrix4f matrix4f,
      Matrix4f matrix4f2,
      CallbackInfo ci
   ) {
      if (Initializer.CONFIG.entityCulling) {
         // This pass's camera. Vista skips setupRender, so the terrain renderer still holds the player's.
         Vec3 cameraPos = camera.getPosition();
         TickRateManager tickRateManager = this.minecraft.level.tickRateManager();
         PoseStack poseStack = new PoseStack();
         ObjectIterator var12 = this.bufferSourceMap.keySet().iterator();

         while (var12.hasNext()) {
            MultiBufferSource bufferSource = (MultiBufferSource)var12.next();
            Map<Class<? extends Entity>, ObjectArrayList<Entity>> entityMap = (Map<Class<? extends Entity>, ObjectArrayList<Entity>>)this.bufferSourceMap
               .get(bufferSource);

            for (ObjectArrayList<Entity> list : entityMap.values()) {
               ObjectListIterator var17 = list.iterator();

               while (var17.hasNext()) {
                  Entity entity = (Entity)var17.next();
                  float partialTicks = deltaTracker.getGameTimeDeltaPartialTick(!tickRateManager.isEntityFrozen(entity));
                  this.renderEntity(entity, cameraPos.x, cameraPos.y, cameraPos.z, partialTicks, poseStack, bufferSource);
               }
            }
         }

         this.managed = false;
      }
   }
}
