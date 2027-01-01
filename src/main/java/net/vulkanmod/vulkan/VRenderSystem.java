package net.vulkanmod.vulkan;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import net.minecraft.client.Minecraft;
import net.vulkanmod.gl.VkGlTexture;
import net.vulkanmod.vulkan.device.DeviceManager;
import net.vulkanmod.vulkan.shader.PipelineState;
import net.vulkanmod.vulkan.texture.VulkanImage;
import net.vulkanmod.vulkan.util.ColorUtil;
import net.vulkanmod.vulkan.util.MappedBuffer;
import net.vulkanmod.vulkan.util.VUtil;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

public abstract class VRenderSystem {
   private static final float DEFAULT_DEPTH_VALUE = 1.0F;
   private static long window;
   public static boolean depthTest = true;
   public static boolean depthMask = true;
   public static int depthFun = 515;
   public static int topology = 3;
   public static int polygonMode = 0;
   public static boolean canSetLineWidth = false;
   public static int colorMask = PipelineState.ColorMask.getColorMask(true, true, true, true);
   public static boolean cull = true;
   public static int cullMode = 2;
   public static int frontFace = 0;
   public static boolean logicOp = false;
   public static int logicOpFun = 0;
   public static float clearDepthValue = 1.0F;
   public static FloatBuffer clearColor = MemoryUtil.memCallocFloat(4);
   public static MappedBuffer modelViewMatrix = new MappedBuffer(64);
   public static MappedBuffer projectionMatrix = new MappedBuffer(64);
   public static MappedBuffer TextureMatrix = new MappedBuffer(64);
   public static MappedBuffer MVP = new MappedBuffer(64);
   public static MappedBuffer modelOffset = new MappedBuffer(12);
   public static MappedBuffer lightDirection0 = new MappedBuffer(12);
   public static MappedBuffer lightDirection1 = new MappedBuffer(12);
   public static MappedBuffer shaderColor = new MappedBuffer(16);
   public static MappedBuffer shaderFogColor = new MappedBuffer(16);
   public static MappedBuffer screenSize = new MappedBuffer(8);
   public static float alphaCutout = 0.0F;
   private static boolean depthBiasEnabled = false;
   private static float depthBiasConstant = 0.0F;
   private static float depthBiasSlope = 0.0F;
   private static final int[] shaderGlTextures = new int[12];
   private static final VulkanImage[] shaderImages = new VulkanImage[12];

   public static void initRenderer() {
      Vulkan.initVulkan(window);
      Renderer.initRenderer();
   }

   public static MappedBuffer getScreenSize() {
      updateScreenSize();
      return screenSize;
   }

   public static void updateScreenSize() {
      Window window = Minecraft.getInstance().getWindow();
      screenSize.putFloat(0, window.getWidth());
      screenSize.putFloat(4, window.getHeight());
   }

   public static void setWindow(long window) {
      VRenderSystem.window = window;
   }

   public static ByteBuffer getModelOffset() {
      return modelOffset.buffer;
   }

   public static int maxSupportedTextureSize() {
      return DeviceManager.deviceProperties.limits().maxImageDimension2D();
   }

   private static final Matrix4f DEPTH_RANGE_REMAP = new Matrix4f().m22(0.5F).m32(0.5F);
   private static final Matrix4f remappedProjection = new Matrix4f();
   private static final Matrix4f glProjection = new Matrix4f();
   private static final Matrix4f currentModelView = new Matrix4f();

   public static Matrix4f toVulkanDepthRange(Matrix4f projection, Matrix4f dest) {
      return DEPTH_RANGE_REMAP.mul(projection, dest);
   }

   public static void applyMVP(Matrix4f MV, Matrix4f P) {
      applyModelViewMatrix(MV);
      applyProjectionMatrix(P);
      calculateMVP();
   }

   public static void syncMatrices(Matrix4f modelView, Matrix4f projection) {
      if (!currentModelView.equals(modelView) || !glProjection.equals(projection)) {
         applyMVP(modelView, projection);
      }
   }

   public static void applyModelViewMatrix(Matrix4f mat) {
      currentModelView.set(mat);
      mat.get(modelViewMatrix.buffer.asFloatBuffer());
   }

   public static void applyProjectionMatrix(Matrix4f mat) {
      glProjection.set(mat);
      toVulkanDepthRange(mat, remappedProjection).get(projectionMatrix.buffer.asFloatBuffer());
   }

   public static void calculateMVP() {
      Matrix4f MV = new Matrix4f(modelViewMatrix.buffer.asFloatBuffer());
      Matrix4f P = new Matrix4f(projectionMatrix.buffer.asFloatBuffer());
      P.mul(MV).get(MVP.buffer);
   }

   public static void setTextureMatrix(Matrix4f mat) {
      mat.get(TextureMatrix.buffer.asFloatBuffer());
   }

   public static MappedBuffer getTextureMatrix() {
      return TextureMatrix;
   }

   public static MappedBuffer getModelViewMatrix() {
      return modelViewMatrix;
   }

   public static Matrix4f getGlProjection() {
      return glProjection;
   }

   public static MappedBuffer getProjectionMatrix() {
      return projectionMatrix;
   }

   public static MappedBuffer getMVP() {
      return MVP;
   }

   public static void setModelOffset(float x, float y, float z) {
      long ptr = modelOffset.ptr;
      VUtil.UNSAFE.putFloat(ptr, x);
      VUtil.UNSAFE.putFloat(ptr + 4L, y);
      VUtil.UNSAFE.putFloat(ptr + 8L, z);
   }

   public static void setShaderColor(int color) {
      ColorUtil.setRGBA_Buffer(
         shaderColor, ColorUtil.ARGB.unpackR(color), ColorUtil.ARGB.unpackG(color), ColorUtil.ARGB.unpackB(color), ColorUtil.ARGB.unpackA(color)
      );
   }

   public static void setShaderColor(float f1, float f2, float f3, float f4) {
      ColorUtil.setRGBA_Buffer(shaderColor, f1, f2, f3, f4);
   }

   public static void setShaderFogColor(float f1, float f2, float f3, float f4) {
      ColorUtil.setRGBA_Buffer(shaderFogColor, f1, f2, f3, f4);
   }

   public static MappedBuffer getShaderColor() {
      return shaderColor;
   }

   public static MappedBuffer getShaderFogColor() {
      return shaderFogColor;
   }

   public static void setClearColor(float f1, float f2, float f3, float f4) {
      ColorUtil.setRGBA_Buffer(clearColor, f1, f2, f3, f4);
   }

   public static void clear(int mask) {
      Renderer.clearAttachments(mask);
   }

   public static void clearDepth(double depth) {
      clearDepthValue = (float)depth;
   }

   public static void disableDepthTest() {
      depthTest = false;
   }

   public static void depthMask(boolean b) {
      depthMask = b;
   }

   public static void setPrimitiveTopologyGL(int mode) {
      topology = switch (mode) {
         case 0 -> 0;
         case 1, 3 -> 1;
         default -> throw new RuntimeException(String.format("Unknown GL primitive topology: %s", mode));
         case 4, 5, 6 -> 3;
      };
   }

   public static void setPolygonModeGL(int mode) {
      polygonMode = switch (mode) {
         case 6912 -> 2;
         case 6913 -> 1;
         case 6914 -> 0;
         default -> throw new RuntimeException(String.format("Unknown GL polygon mode: %s", mode));
      };
   }

   public static void setLineWidth(float width) {
      if (canSetLineWidth) {
         Renderer.setLineWidth(width);
      }
   }

   public static void colorMask(boolean b, boolean b1, boolean b2, boolean b3) {
      colorMask = PipelineState.ColorMask.getColorMask(b, b1, b2, b3);
   }

   public static int getColorMask() {
      return colorMask;
   }

   public static void enableDepthTest() {
      depthTest = true;
   }

   public static void enableCull() {
      cull = true;
   }

   public static void cullFace(int face) {
      cullMode = switch (face) {
         case 0x0404 -> 1;
         case 0x0408 -> 3;
         default -> 2;
      };
   }

   public static void frontFace(int order) {
      frontFace = order == 0x0900 ? 1 : 0;
   }

   public static int currentFrontFace() {
      return GlStateManager.Viewport.height() < 0 ? 1 - frontFace : frontFace;
   }

   public static void disableCull() {
      cull = false;
   }

   public static void depthFunc(int depthFun) {
      VRenderSystem.depthFun = depthFun;
   }

   public static void enableBlend() {
      PipelineState.updateBlend(blend -> blend.enabled = true);
   }

   public static void disableBlend() {
      PipelineState.updateBlend(blend -> blend.enabled = false);
   }

   public static void blendFunc(int srcFactor, int dstFactor) {
      PipelineState.updateBlend(blend -> blend.setBlendFunction(srcFactor, dstFactor));
   }

   public static void blendFuncSeparate(int srcFactorRGB, int dstFactorRGB, int srcFactorAlpha, int dstFactorAlpha) {
      PipelineState.updateBlend(blend -> blend.setBlendFuncSeparate(srcFactorRGB, dstFactorRGB, srcFactorAlpha, dstFactorAlpha));
   }

   public static void blendOp(int op) {
      PipelineState.updateBlend(blend -> blend.setBlendOp(op));
   }

   public static void enableColorLogicOp() {
      logicOp = true;
   }

   public static void disableColorLogicOp() {
      logicOp = false;
   }

   public static void logicOp(int glLogicOp) {
      logicOpFun = glLogicOp;
   }

   public static void polygonOffset(float slope, float biasConstant) {
      if (depthBiasConstant != biasConstant || depthBiasSlope != slope) {
         depthBiasConstant = biasConstant;
         depthBiasSlope = slope;
         Renderer.setDepthBias(depthBiasConstant, depthBiasSlope);
      }
   }

   public static boolean isPolygonOffsetEnabled() {
      return depthBiasEnabled;
   }

   public static void enablePolygonOffset() {
      if (!depthBiasEnabled) {
         Renderer.setDepthBias(depthBiasConstant, depthBiasSlope);
         depthBiasEnabled = true;
      }
   }

   public static void disablePolygonOffset() {
      if (depthBiasEnabled) {
         Renderer.setDepthBias(0.0F, 0.0F);
         depthBiasEnabled = false;
      }
   }

   public static VulkanImage getShaderTexture(int imageIdx) {
      if (shaderImages[imageIdx] == null) {
         VkGlTexture glTexture = VkGlTexture.getTexture(shaderGlTextures[imageIdx]);
         VulkanImage image = glTexture != null ? glTexture.getVulkanImage() : null;
         shaderImages[imageIdx] = image;
      }

      return shaderImages[imageIdx];
   }

   public static void setShaderTexture(int i, int glId) {
      if (i >= 0 && i < shaderGlTextures.length) {
         shaderGlTextures[i] = glId;
         shaderImages[i] = null;
      }
   }

   public static void restoreShaderTextures() {
      for (int i = 0; i < shaderGlTextures.length; i++) {
         int glId = RenderSystem.getShaderTexture(i);
         if (shaderGlTextures[i] != glId) {
            setShaderTexture(i, glId);
         }
      }
   }

   public static void setShaderTexture(int i, VulkanImage image) {
      if (i >= 0 && i < shaderImages.length) {
         shaderImages[i] = image;
      }
   }
}
