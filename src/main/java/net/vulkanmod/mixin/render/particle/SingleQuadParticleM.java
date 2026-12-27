package net.vulkanmod.mixin.render.particle;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.particle.SingleQuadParticle.FacingCameraMode;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.vulkanmod.interfaces.ExtendedVertexBuilder;
import net.vulkanmod.render.chunk.RenderSection;
import net.vulkanmod.render.chunk.WorldRenderer;
import net.vulkanmod.render.particle.Billboard;
import net.vulkanmod.render.particle.ParticleQuads;
import net.vulkanmod.vulkan.util.ColorUtil;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(SingleQuadParticle.class)
public abstract class SingleQuadParticleM extends Particle {
   @Shadow
   protected float quadSize;
   @Unique
   private int lightTick = -1;
   @Unique
   private int lightX;
   @Unique
   private int lightY;
   @Unique
   private int lightZ;
   @Unique
   private int light;

   @Shadow
   protected abstract float getU0();

   @Shadow
   protected abstract float getU1();

   @Shadow
   protected abstract float getV0();

   @Shadow
   protected abstract float getV1();

   @Shadow
   public abstract float getQuadSize(float var1);

   @Shadow
   public abstract FacingCameraMode getFacingCameraMode();

   protected SingleQuadParticleM(ClientLevel clientLevel, double d, double e, double f, double g, double h, double i) {
      super(clientLevel, d, e, f, g, h, i);
      this.quadSize = 0.1F * (this.random.nextFloat() * 0.5F + 0.5F) * 2.0F;
   }

   @Shadow
   protected abstract void renderRotatedQuad(VertexConsumer vertexConsumer, Camera camera, Quaternionf quaternionf, float f);

   @Overwrite
   public void render(VertexConsumer vertexConsumer, Camera camera, float f) {
      double lx = Mth.lerp(f, this.xo, this.x);
      double ly = Mth.lerp(f, this.yo, this.y);
      double lz = Mth.lerp(f, this.zo, this.z);
      if (this.cull(WorldRenderer.getInstance(), lx, ly, lz)) {
         return;
      }

      FacingCameraMode mode = this.getFacingCameraMode();
      float roll = this.roll != 0.0F ? Mth.lerp(f, this.oRoll, this.roll) : 0.0F;
      ExtendedVertexBuilder builder = ExtendedVertexBuilder.of(vertexConsumer);
      if (builder != null && !ParticleQuads.drawsOwnQuad(this.getClass())) {
         Vec3 position = camera.getPosition();
         float size = this.getQuadSize(f);
         float u0 = this.getU0();
         float u1 = this.getU1();
         float v0 = this.getV0();
         float v1 = this.getV1();
         int light = this.getLightColor(f);
         int color = ColorUtil.RGBA.pack(this.rCol, this.gCol, this.bCol, this.alpha);
         Billboard billboard = Billboard.facing(mode, camera, f);
         long ptr = builder.beginParticleQuad();
         if (ptr != 0L) {
            billboard.write(ptr, (float)(lx - position.x()), (float)(ly - position.y()), (float)(lz - position.z()), size, roll, u0, u1, v0, v1, color, light);
            return;
         }
      }

      Quaternionf rotation = new Quaternionf();
      mode.setRotation(rotation, camera, f);
      if (roll != 0.0F) {
         rotation.rotateZ(roll);
      }

      this.renderRotatedQuad(vertexConsumer, camera, rotation, f);
   }

   protected int getLightColor(float f) {
      int blockX = Mth.floor(this.x);
      int blockY = Mth.floor(this.y);
      int blockZ = Mth.floor(this.z);
      int tick = ParticleQuads.lightTick();
      if (this.lightTick != tick || this.lightX != blockX || this.lightY != blockY || this.lightZ != blockZ) {
         BlockPos blockPos = new BlockPos(blockX, blockY, blockZ);
         this.light = this.level.hasChunkAt(blockPos) ? LevelRenderer.getLightColor(this.level, blockPos) : 0;
         this.lightTick = tick;
         this.lightX = blockX;
         this.lightY = blockY;
         this.lightZ = blockZ;
      }

      return this.light;
   }

   private boolean cull(WorldRenderer worldRenderer, double x, double y, double z) {
      RenderSection section = worldRenderer.getSectionGrid().getSectionAtBlockPos(Mth.floor(x), Mth.floor(y), Mth.floor(z));
      return section != null && section.getLastFrame() != worldRenderer.getLastFrame();
   }

   public ParticleRenderType getRenderType() {
      return null;
   }
}
