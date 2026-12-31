package net.vulkanmod.mixin.render.vertex;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import com.mojang.blaze3d.vertex.PoseStack.Pose;
import java.util.Arrays;
import net.actinium.perf.BackFaces;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.Vec3i;
import net.vulkanmod.interfaces.ExtendedVertexBuilder;
import net.vulkanmod.mixin.matrix.PoseAccessor;
import net.vulkanmod.render.util.MathUtil;
import net.vulkanmod.render.vertex.format.I32_SNorm;
import net.vulkanmod.vulkan.util.ColorUtil;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(BufferBuilder.class)
public abstract class BufferBuilderM implements VertexConsumer, ExtendedVertexBuilder {
   @Shadow
   private boolean fastFormat;
   @Shadow
   private boolean fullFormat;
   @Shadow
   private VertexFormat format;
   @Shadow
   private int elementsToFill;
   @Shadow
   @Final
   private int initialElementsToFill;
   private long ptr;
   @Unique
   private static final float[] FULL_BRIGHTNESS = {1.0F, 1.0F, 1.0F, 1.0F};
   @Unique
   private Pose modelPose;
   @Unique
   private boolean skipBackFaces;
   @Unique
   private int[] bakedNormals;
   @Unique
   private int[] packedNormals;
   @Unique
   private int[] quadLights;
   @Shadow
   @Final
   private ByteBufferBuilder buffer;
   @Shadow
   private int vertices;
   @Shadow
   private long vertexPointer;
   @Shadow
   @Final
   private int vertexSize;

   @Shadow
   protected abstract void ensureBuilding();

   @Shadow
   protected abstract void endLastVertex();

   @Override
   public void beginModel(Pose pose, boolean skipBackFaces) {
      if (this.bakedNormals == null) {
         this.bakedNormals = new int[16];
         this.packedNormals = new int[16];
      } else {
         Arrays.fill(this.bakedNormals, 0);
      }

      this.modelPose = pose;
      this.skipBackFaces = skipBackFaces;
   }

   @Override
   public void endModel() {
      this.modelPose = null;
      this.skipBackFaces = false;
   }

   @Override
   public long beginEntityVertices(int count) {
      return this.format == DefaultVertexFormat.NEW_ENTITY ? this.reserveVertices(count) : 0L;
   }

   @Override
   public long beginParticleQuad() {
      return this.format == DefaultVertexFormat.PARTICLE ? this.reserveVertices(4) : 0L;
   }

   @Override
   public long beginTextQuad() {
      return this.format == DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP ? this.reserveVertices(4) : 0L;
   }

   @Unique
   private long reserveVertices(int count) {
      this.ensureBuilding();
      this.endLastVertex();
      long start = this.buffer.reserve(this.vertexSize * count);
      this.vertices += count;
      this.vertexPointer = start + (long)this.vertexSize * (count - 1);
      return start;
   }

   @Shadow
   protected abstract long beginVertex();

   @Shadow
   protected abstract long beginElement(VertexFormatElement var1);

   @Override
   public void vertex(float x, float y, float z, int packedColor, float u, float v, int overlay, int light, int packedNormal) {
      this.ptr = this.beginVertex();
      if (this.format == DefaultVertexFormat.NEW_ENTITY) {
         MemoryUtil.memPutFloat(this.ptr + 0L, x);
         MemoryUtil.memPutFloat(this.ptr + 4L, y);
         MemoryUtil.memPutFloat(this.ptr + 8L, z);
         MemoryUtil.memPutInt(this.ptr + 12L, packedColor);
         MemoryUtil.memPutFloat(this.ptr + 16L, u);
         MemoryUtil.memPutFloat(this.ptr + 20L, v);
         MemoryUtil.memPutInt(this.ptr + 24L, overlay);
         MemoryUtil.memPutInt(this.ptr + 28L, light);
         MemoryUtil.memPutInt(this.ptr + 32L, packedNormal);
      } else {
         this.elementsToFill = this.initialElementsToFill;
         this.position(x, y, z);
         this.fastColor(packedColor);
         this.fastUv(u, v);
         this.fastOverlay(overlay);
         this.light(light);
         this.fastNormal(packedNormal);
      }
   }

   @Override
   public void vertex(float x, float y, float z, float u, float v, int packedColor, int light) {
      this.ptr = this.beginVertex();
      MemoryUtil.memPutFloat(this.ptr + 0L, x);
      MemoryUtil.memPutFloat(this.ptr + 4L, y);
      MemoryUtil.memPutFloat(this.ptr + 8L, z);
      MemoryUtil.memPutFloat(this.ptr + 12L, u);
      MemoryUtil.memPutFloat(this.ptr + 16L, v);
      MemoryUtil.memPutInt(this.ptr + 20L, packedColor);
      MemoryUtil.memPutInt(this.ptr + 24L, light);
   }

   public void position(float x, float y, float z) {
      MemoryUtil.memPutFloat(this.ptr + 0L, x);
      MemoryUtil.memPutFloat(this.ptr + 4L, y);
      MemoryUtil.memPutFloat(this.ptr + 8L, z);
   }

   public void fastColor(int packedColor) {
      long ptr = this.beginElement(VertexFormatElement.COLOR);
      if (ptr != -1L) {
         MemoryUtil.memPutInt(ptr, packedColor);
      }
   }

   public void fastUv(float u, float v) {
      long ptr = this.beginElement(VertexFormatElement.UV0);
      if (ptr != -1L) {
         MemoryUtil.memPutFloat(ptr, u);
         MemoryUtil.memPutFloat(ptr + 4L, v);
      }
   }

   public void fastOverlay(int o) {
      long ptr = this.beginElement(VertexFormatElement.UV1);
      if (ptr != -1L) {
         MemoryUtil.memPutInt(ptr, o);
      }
   }

   public void light(int l) {
      long ptr = this.beginElement(VertexFormatElement.UV2);
      if (ptr != -1L) {
         MemoryUtil.memPutInt(ptr, l);
      }
   }

   public void fastNormal(int packedNormal) {
      long ptr = this.beginElement(VertexFormatElement.NORMAL);
      if (ptr != -1L) {
         MemoryUtil.memPutInt(ptr, packedNormal);
      }
   }

   @Overwrite
   public void addVertex(float x, float y, float z, int color, float u, float v, int overlay, int light, float normalX, float normalY, float normalZ) {
      if (this.fastFormat) {
         long ptr = this.beginVertex();
         MemoryUtil.memPutFloat(ptr + 0L, x);
         MemoryUtil.memPutFloat(ptr + 4L, y);
         MemoryUtil.memPutFloat(ptr + 8L, z);
         MemoryUtil.memPutInt(ptr + 12L, color);
         MemoryUtil.memPutFloat(ptr + 16L, u);
         MemoryUtil.memPutFloat(ptr + 20L, v);
         byte i;
         if (this.fullFormat) {
            MemoryUtil.memPutInt(ptr + 24L, overlay);
            i = 28;
         } else {
            i = 24;
         }

         MemoryUtil.memPutInt(ptr + i, light);
         int temp = I32_SNorm.packNormal(normalX, normalY, normalZ);
         MemoryUtil.memPutInt(ptr + i + 4L, temp);
      } else {
         VertexConsumer.super.addVertex(x, y, z, color, u, v, overlay, light, normalX, normalY, normalZ);
      }
   }

   public void putBulkData(
      Pose matrixEntry,
      BakedQuad quad,
      float[] brightness,
      float red,
      float green,
      float blue,
      float alpha,
      int[] lights,
      int overlay,
      boolean useQuadColorData
   ) {
      this.putQuadData(matrixEntry, quad, brightness, red, green, blue, alpha, lights, overlay, useQuadColorData);
   }

   @Override
   public void putBulkData(
      Pose matrixEntry, BakedQuad quad, float red, float green, float blue, float alpha, int light, int overlay, boolean useQuadColorData
   ) {
      if (this.quadLights == null) {
         this.quadLights = new int[4];
      }

      Arrays.fill(this.quadLights, light);
      this.putQuadData(matrixEntry, quad, FULL_BRIGHTNESS, red, green, blue, alpha, this.quadLights, overlay, useQuadColorData);
   }

   @Unique
   private void putQuadData(
      Pose matrixEntry,
      BakedQuad quad,
      float[] brightness,
      float red,
      float green,
      float blue,
      float alpha,
      int[] lights,
      int overlay,
      boolean useQuadColorData
   ) {
      boolean inModel = matrixEntry == this.modelPose;
      if (inModel && this.skipBackFaces && BackFaces.facesAway(quad)) {
         return;
      }

      int[] quadData = quad.getVertices();
      Matrix4f matrix4f = matrixEntry.pose();
      boolean trustedNormals = ((PoseAccessor)(Object)matrixEntry).trustedNormals();
      long ptr = this.beginEntityVertices(4);
      int bakedNormal = 0;
      int normal = 0;
      int bakedColor = 0;
      float shade = 0.0F;
      int color = 0;

      for (int k = 0; k < 4; k++) {
         int i = k * 8;
         int vertexColor = useQuadColorData ? quadData[i + 3] : -1;
         if (k == 0 || vertexColor != bakedColor || brightness[k] != shade) {
            bakedColor = vertexColor;
            shade = brightness[k];
            color = tint(vertexColor, red * shade, green * shade, blue * shade, alpha);
         }

         int vertexNormal = quadData[i + 7] & 0xFFFFFF;
         if (k == 0 || vertexNormal != bakedNormal) {
            bakedNormal = vertexNormal;
            normal = inModel && vertexNormal != 0
               ? this.modelNormal(matrixEntry, trustedNormals, quad, vertexNormal)
               : packQuadNormal(matrixEntry, trustedNormals, quad, vertexNormal);
         }

         float x = Float.intBitsToFloat(quadData[i]);
         float y = Float.intBitsToFloat(quadData[i + 1]);
         float z = Float.intBitsToFloat(quadData[i + 2]);
         float tx = MathUtil.transformX(matrix4f, x, y, z);
         float ty = MathUtil.transformY(matrix4f, x, y, z);
         float tz = MathUtil.transformZ(matrix4f, x, y, z);
         int light = brightestLight(lights[k], quadData[i + 6]);
         if (ptr != 0L) {
            MemoryUtil.memPutFloat(ptr, tx);
            MemoryUtil.memPutFloat(ptr + 4L, ty);
            MemoryUtil.memPutFloat(ptr + 8L, tz);
            MemoryUtil.memPutInt(ptr + 12L, color);
            MemoryUtil.memPutInt(ptr + 16L, quadData[i + 4]);
            MemoryUtil.memPutInt(ptr + 20L, quadData[i + 5]);
            MemoryUtil.memPutInt(ptr + 24L, overlay);
            MemoryUtil.memPutInt(ptr + 28L, light);
            MemoryUtil.memPutInt(ptr + 32L, normal);
            ptr += this.vertexSize;
         } else {
            float u = Float.intBitsToFloat(quadData[i + 4]);
            float v = Float.intBitsToFloat(quadData[i + 5]);
            this.vertex(tx, ty, tz, color, u, v, overlay, light, normal);
         }
      }
   }

   @Unique
   private static int tint(int vertexColor, float red, float green, float blue, float alpha) {
      if (vertexColor == -1) {
         if (red == 1.0F && green == 1.0F && blue == 1.0F && alpha == 1.0F) {
            return -1;
         }

         return ColorUtil.RGBA.pack(red, green, blue, alpha);
      }

      int r = (int)((vertexColor & 0xFF) * red) & 0xFF;
      int g = (int)((vertexColor >> 8 & 0xFF) * green) & 0xFF;
      int b = (int)((vertexColor >> 16 & 0xFF) * blue) & 0xFF;
      int a = (int)((vertexColor >>> 24) * alpha) & 0xFF;
      return a << 24 | b << 16 | g << 8 | r;
   }

   @Unique
   private int modelNormal(Pose pose, boolean trustedNormals, BakedQuad quad, int bakedNormal) {
      int slot = bakedNormal * 0xDAA66D13 >>> 28;
      if (this.bakedNormals[slot] != bakedNormal) {
         this.bakedNormals[slot] = bakedNormal;
         this.packedNormals[slot] = packQuadNormal(pose, trustedNormals, quad, bakedNormal);
      }

      return this.packedNormals[slot];
   }

   @Unique
   private static int packQuadNormal(Pose pose, boolean trustedNormals, BakedQuad quad, int bakedNormal) {
      if (bakedNormal == 0) {
         Vec3i facing = quad.getDirection().getNormal();
         return MathUtil.packTransformedNorm(pose.normal(), trustedNormals, facing.getX(), facing.getY(), facing.getZ());
      }

      return MathUtil.packTransformedNorm(
         pose.normal(), trustedNormals, I32_SNorm.unpackX(bakedNormal), I32_SNorm.unpackY(bakedNormal), I32_SNorm.unpackZ(bakedNormal)
      );
   }

   @Unique
   private static int brightestLight(int light, int bakedLight) {
      if (bakedLight == 0) {
         return light;
      }

      return Math.max(light & 0xFFFF, bakedLight & 0xFFFF) | Math.max(light >>> 16, bakedLight >>> 16) << 16;
   }
}
