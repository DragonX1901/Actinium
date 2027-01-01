package net.vulkanmod.mixin.chunk;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.util.List;
import java.util.SortedSet;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.vulkanmod.interfaces.WorldRendererHolder;
import net.vulkanmod.render.chunk.WorldRenderer;
import net.vulkanmod.render.particle.ParticleQuads;
import net.vulkanmod.render.vertex.TerrainRenderType;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.At.Shift;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin implements WorldRendererHolder {
   @Shadow
   @Final
   private RenderBuffers renderBuffers;
   @Shadow
   @Final
   private Long2ObjectMap<SortedSet<BlockDestructionProgress>> destructionProgress;
   private WorldRenderer worldRenderer;
   @Shadow
   private ViewArea viewArea;

   @Inject(method = "<init>", at = @At("RETURN"))
   private void init(
      Minecraft minecraft,
      EntityRenderDispatcher entityRenderDispatcher,
      BlockEntityRenderDispatcher blockEntityRenderDispatcher,
      RenderBuffers renderBuffers,
      CallbackInfo ci
   ) {
      this.worldRenderer = WorldRenderer.init(this.renderBuffers);
   }

   @Override
   public WorldRenderer actinium$worldRenderer() {
      return this.worldRenderer;
   }

   @Inject(method = "close", at = @At("RETURN"))
   private void releaseRenderer(CallbackInfo ci) {
      this.worldRenderer.release();
   }

   @Inject(method = "tick", at = @At("HEAD"))
   private void refreshParticleLight(CallbackInfo ci) {
      ParticleQuads.tick();
   }

   @Inject(method = "setLevel", at = @At("RETURN"))
   private void setLevel(ClientLevel clientLevel, CallbackInfo ci) {
      this.worldRenderer.setLevel(clientLevel);
   }

   @Inject(method = "allChanged", at = @At("RETURN"))
   private void onAllChanged(CallbackInfo ci) {
      this.worldRenderer.allChanged();
   }

   @Inject(
      method = "renderLevel",
      at = @At(
         value = "INVOKE",
         target = "Lnet/minecraft/client/renderer/LevelRenderer;checkPoseStack(Lcom/mojang/blaze3d/vertex/PoseStack;)V",
         ordinal = 1,
         shift = Shift.BEFORE
      )
   )
   private void renderBlockEntities(
      DeltaTracker deltaTracker,
      boolean bl,
      Camera camera,
      GameRenderer gameRenderer,
      LightTexture lightTexture,
      Matrix4f matrix4f,
      Matrix4f matrix4f2,
      CallbackInfo ci
   ) {
      Vec3 pos = camera.getPosition();
      PoseStack poseStack = new PoseStack();
      this.worldRenderer.renderBlockEntities(poseStack, pos.x(), pos.y(), pos.z(), this.destructionProgress, deltaTracker.getGameTimeDeltaPartialTick(false));
   }

   @WrapOperation(
      method = "setupRender",
      at = @At(
         value = "INVOKE",
         target = "Lnet/minecraft/client/renderer/SectionOcclusionGraph;update(ZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/culling/Frustum;Ljava/util/List;)V"
      )
   )
   private void skipVanillaGraph(
      SectionOcclusionGraph graph, boolean smartCull, Camera camera, Frustum frustum, List<?> sections, Operation<Void> original
   ) {
   }

   @WrapOperation(
      method = "setupRender",
      at = @At(
         value = "INVOKE",
         target = "Lnet/minecraft/client/renderer/LevelRenderer;offsetFrustum(Lnet/minecraft/client/renderer/culling/Frustum;)Lnet/minecraft/client/renderer/culling/Frustum;"
      )
   )
   private Frustum keepFrustum(Frustum frustum, Operation<Frustum> original) {
      return frustum;
   }

   @WrapOperation(
      method = "setupRender",
      at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;applyFrustum(Lnet/minecraft/client/renderer/culling/Frustum;)V")
   )
   private void skipVanillaFrustum(LevelRenderer renderer, Frustum frustum, Operation<Void> original) {
   }

   @Inject(method = "setupRender", at = @At("RETURN"))
   private void setupTerrain(Camera camera, Frustum frustum, boolean isCapturedFrustum, boolean spectator, CallbackInfo ci) {
      this.worldRenderer.setupRenderer(camera, frustum, isCapturedFrustum, spectator);
   }

   @Overwrite
   public boolean isSectionCompiled(BlockPos blockPos) {
      return this.worldRenderer.isSectionCompiled(blockPos);
   }

   @Inject(
      method = "renderSectionLayer",
      at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;assertOnRenderThread()V", shift = Shift.AFTER)
   )
   private void renderTerrain(RenderType renderType, double camX, double camY, double camZ, Matrix4f modelView, Matrix4f projection, CallbackInfo ci) {
      TerrainRenderType terrainRenderType = TerrainRenderType.get(renderType);
      if (terrainRenderType != null) {
         this.worldRenderer.renderSectionLayer(terrainRenderType, camX, camY, camZ, modelView, projection);
      }
   }

   @Overwrite
   public void onChunkLoaded(ChunkPos chunkPos) {
   }

   @Overwrite
   private void setSectionDirty(int x, int y, int z, boolean flag) {
      this.worldRenderer.setSectionDirty(x, y, z, flag);
      if (this.viewArea != null) {
         this.viewArea.setDirty(x, y, z, flag);
      }
   }

   @Overwrite
   public String getSectionStatistics() {
      return this.worldRenderer.getChunkStatistics();
   }

   @Overwrite
   public boolean hasRenderedAllSections() {
      return !this.worldRenderer.graphNeedsUpdate() && this.worldRenderer.getTaskDispatcher().isIdle();
   }

   @Overwrite
   public int countRenderedSections() {
      return this.worldRenderer.getVisibleSectionsCount();
   }
}
