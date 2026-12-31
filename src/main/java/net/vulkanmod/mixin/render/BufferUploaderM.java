package net.vulkanmod.mixin.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.MeshData.DrawState;
import com.mojang.blaze3d.vertex.VertexFormat.Mode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.vulkanmod.gl.GlProgramConverter;
import net.vulkanmod.gl.VkGlProgram;
import net.vulkanmod.interfaces.ShaderMixed;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.VRenderSystem;
import net.vulkanmod.vulkan.shader.GraphicsPipeline;
import net.vulkanmod.vulkan.shader.Pipeline;
import net.vulkanmod.vulkan.shader.PipelineState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

@Mixin(BufferUploader.class)
public abstract class BufferUploaderM {
   @Overwrite
   public static void reset() {
   }

   @Overwrite
   public static void drawWithShader(MeshData meshData) {
      RenderSystem.assertOnRenderThread();
      _drawWithShader(meshData);
   }

   @Overwrite
   private static void _drawWithShader(MeshData meshData) {
      DrawState parameters = meshData.drawState();
      if (parameters.vertexCount() > 0) {
         ShaderInstance shaderInstance = RenderSystem.getShader();
         boolean glProgram = ShaderMixed.of(shaderInstance).usesGlProgram();
         GraphicsPipeline shaderPipeline = ShaderMixed.of(shaderInstance).getPipeline();
         if (!glProgram && shaderPipeline != null && !shaderPipeline.selectFormat(parameters.format())) {
            meshData.close();
            return;
         }

         VRenderSystem.syncMatrices(RenderSystem.getModelViewMatrix(), RenderSystem.getProjectionMatrix());
         VRenderSystem.setPrimitiveTopologyGL(parameters.mode().asGLMode);
         shaderInstance.setDefaultUniforms(
            parameters.mode(), RenderSystem.getModelViewMatrix(), RenderSystem.getProjectionMatrix(), Minecraft.getInstance().getWindow()
         );
         shaderInstance.apply();
         if (glProgram) {
            draw(meshData);
            shaderInstance.clear();
            return;
         }

         if (shaderPipeline != null) {
            Renderer.getDrawer().draw(meshData.vertexBuffer(), meshData.indexBuffer(), parameters.mode(), parameters.format(), parameters.vertexCount());
            PipelineState.drawnFormat = null;
         }
      }

      meshData.close();
   }

   @Overwrite
   public static void draw(MeshData meshData) {
      DrawState parameters = meshData.drawState();
      if (parameters.vertexCount() > 0) {
         Renderer renderer = Renderer.getInstance();
         GlProgramConverter converter = VkGlProgram.getBoundConverter();
         if (converter != null) {
            if (converter.bind(parameters.format(), parameters.mode())) {
               Renderer.getDrawer().draw(meshData.vertexBuffer(), meshData.indexBuffer(), parameters.mode(), parameters.format(), parameters.vertexCount());
            }

            meshData.close();
            return;
         }

         Pipeline pipeline = renderer.getDrawPipeline();
         if (pipeline != null) {
            renderer.uploadAndBindUBOs(pipeline);
            Renderer.getDrawer().draw(meshData.vertexBuffer(), meshData.indexBuffer(), parameters.mode(), parameters.format(), parameters.vertexCount());
         }
      }

      meshData.close();
   }
}
