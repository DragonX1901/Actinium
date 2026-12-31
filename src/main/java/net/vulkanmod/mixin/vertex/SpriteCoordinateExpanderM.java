package net.vulkanmod.mixin.vertex;

import net.actinium.perf.SpriteActivity;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SpriteCoordinateExpander;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.vulkanmod.interfaces.ExtendedVertexBuilder;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SpriteCoordinateExpander.class)
public class SpriteCoordinateExpanderM implements ExtendedVertexBuilder {
   @Shadow
   @Final
   private TextureAtlasSprite sprite;
   @Unique
   private ExtendedVertexBuilder extDelegate;
   @Unique
   private boolean canUseFastVertex = false;

   @Inject(method = "<init>", at = @At("RETURN"))
   private void getExtBuilder(VertexConsumer vertexConsumer, TextureAtlasSprite textureAtlasSprite, CallbackInfo ci) {
      SpriteActivity.markVisible(textureAtlasSprite.contents());
      if (vertexConsumer instanceof ExtendedVertexBuilder) {
         this.extDelegate = (ExtendedVertexBuilder)vertexConsumer;
         this.canUseFastVertex = this.extDelegate.canUseFastVertex();
      }
   }

   @Override
   public boolean canUseFastVertex() {
      return this.canUseFastVertex;
   }

   @Override
   public long beginEntityVertices(int count) {
      return this.targetSprite() != null && this.extDelegate.targetSprite() == null ? this.extDelegate.beginEntityVertices(count) : 0L;
   }

   @Override
   public TextureAtlasSprite targetSprite() {
      return this.sprite.getClass() == TextureAtlasSprite.class ? this.sprite : null;
   }

   @Override
   public void vertex(float x, float y, float z, int packedColor, float u, float v, int overlay, int light, int packedNormal) {
      this.extDelegate.vertex(x, y, z, packedColor, this.sprite.getU(u), this.sprite.getV(v), overlay, light, packedNormal);
   }
}
