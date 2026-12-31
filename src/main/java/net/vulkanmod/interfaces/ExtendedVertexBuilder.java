package net.vulkanmod.interfaces;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

public interface ExtendedVertexBuilder {
   static ExtendedVertexBuilder of(VertexConsumer vertexConsumer) {
      if (vertexConsumer != null && vertexConsumer.getClass() == BufferBuilder.class) {
         return (ExtendedVertexBuilder)vertexConsumer;
      }

      return vertexConsumer instanceof ExtendedVertexBuilder ? (ExtendedVertexBuilder)vertexConsumer : null;
   }

   default boolean canUseFastVertex() {
      return true;
   }

   default long beginEntityVertices(int count) {
      return 0L;
   }

   default long beginParticleQuad() {
      return 0L;
   }

   default long beginTextQuad() {
      return 0L;
   }

   default void skipBackFaces(boolean skip) {
   }

   default TextureAtlasSprite targetSprite() {
      return null;
   }

   void vertex(float var1, float var2, float var3, int var4, float var5, float var6, int var7, int var8, int var9);

   default void vertex(float x, float y, float z, float u, float v, int packedColor, int light) {
   }
}
