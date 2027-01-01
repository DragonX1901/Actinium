package net.vulkanmod.mixin.render.vertex;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.ByteBufferBuilder.Result;
import com.mojang.blaze3d.vertex.VertexBuffer.Usage;
import net.minecraft.client.renderer.ShaderInstance;
import net.vulkanmod.render.VBO;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VertexBuffer.class)
public class VertexBufferM {
   @Unique
   private VBO vbo;
   @Shadow
   private int vertexBufferId;
   @Shadow
   private int indexBufferId;
   @Shadow
   private int arrayObjectId;

   @Inject(method = "<init>", at = @At("RETURN"))
   private void constructor(Usage usage, CallbackInfo ci) {
      this.vbo = new VBO(usage == Usage.STATIC);
      this.releaseUnusedNames();
   }

   @Unique
   private void releaseUnusedNames() {
      if (this.vertexBufferId > 0) {
         GL15.glDeleteBuffers(this.vertexBufferId);
         this.vertexBufferId = 0;
      }

      if (this.indexBufferId > 0) {
         GL15.glDeleteBuffers(this.indexBufferId);
         this.indexBufferId = 0;
      }

      if (this.arrayObjectId > 0) {
         GL30.glDeleteVertexArrays(this.arrayObjectId);
         this.arrayObjectId = 0;
      }
   }

   @WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/GlStateManager;_glGenBuffers()I"))
   private int doNothing(Operation<Integer> original) {
      return 0;
   }

   @WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/GlStateManager;_glGenVertexArrays()I"))
   private int doNothing2(Operation<Integer> original) {
      return 0;
   }

   @Overwrite
   public void bind() {
   }

   @Overwrite
   public static void unbind() {
   }

   @Overwrite
   public void upload(MeshData meshData) {
      this.vbo.upload(meshData);
   }

   @Overwrite
   public void uploadIndexBuffer(Result result) {
      this.vbo.uploadIndexBuffer(result.byteBuffer());
   }

   @Overwrite
   public void drawWithShader(Matrix4f viewMatrix, Matrix4f projectionMatrix, ShaderInstance shader) {
      this.vbo.drawWithShader(viewMatrix, projectionMatrix, shader);
   }

   @Overwrite
   public void draw() {
      this.vbo.draw();
   }

   @Overwrite
   public void close() {
      this.vbo.close();
   }
}
