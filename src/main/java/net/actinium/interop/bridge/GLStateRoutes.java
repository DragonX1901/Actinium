package net.actinium.interop.bridge;

import com.mojang.blaze3d.platform.GlStateManager;
import java.nio.FloatBuffer;
import net.actinium.interop.PixelTransfer;
import net.vulkanmod.gl.VkGlBuffer;
import net.vulkanmod.gl.VkGlFramebuffer;
import net.vulkanmod.gl.VkGlRenderbuffer;
import net.vulkanmod.gl.VkGlTexture;
import net.vulkanmod.gl.VkGlVertexArray;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.VRenderSystem;
import net.vulkanmod.vulkan.shader.PipelineState;
import org.lwjgl.system.MemoryUtil;

final class GLStateRoutes {
   private static final int GL_TEXTURE_2D = 0x0DE1;
   private static final int GL_COLOR_CLEAR_VALUE = 0x0C22;
   private static final int GL_DEPTH_CLEAR_VALUE = 0x0B73;

   private GLStateRoutes() {
   }

   static int[] query(int name) {
      return switch (name) {
         case 0x0BE1, 0x80C9 -> new int[]{GlStateManager.BLEND.srcRgb};
         case 0x0BE0, 0x80C8 -> new int[]{GlStateManager.BLEND.dstRgb};
         case 0x80CB -> new int[]{GlStateManager.BLEND.srcAlpha};
         case 0x80CA -> new int[]{GlStateManager.BLEND.dstAlpha};
         case 0x8009, 0x883D -> new int[]{blendEquation()};
         case 0x0B74 -> new int[]{VRenderSystem.depthFun};
         case 0x0B72 -> new int[]{VRenderSystem.depthMask ? 1 : 0};
         case 0x0C23 -> colorMask();
         case 0x0B40 -> new int[]{polygonMode()};
         case 0x0BE2 -> new int[]{GlStateManager.BLEND.mode.enabled ? 1 : 0};
         case 0x0B71 -> new int[]{GlStateManager.DEPTH.mode.enabled ? 1 : 0};
         case 0x0B44 -> new int[]{VRenderSystem.cull ? 1 : 0};
         case 0x0B45 -> new int[]{VRenderSystem.cullMode == 1 ? 0x0404 : VRenderSystem.cullMode == 3 ? 0x0408 : 0x0405};
         case 0x0B46 -> new int[]{VRenderSystem.frontFace == 1 ? 0x0900 : 0x0901};
         case 0x8919 -> new int[]{net.vulkanmod.gl.GlSamplers.bound(net.vulkanmod.gl.VkGlTexture.getActiveTexture())};
         case 0x8CA7 -> new int[]{VkGlRenderbuffer.getBoundId()};
         default -> null;
      };
   }

   static float[] queryFloats(int name) {
      if (name == GL_COLOR_CLEAR_VALUE) {
         FloatBuffer colour = VRenderSystem.clearColor;
         return new float[]{colour.get(0), colour.get(1), colour.get(2), colour.get(3)};
      }

      if (name == GL_DEPTH_CLEAR_VALUE) {
         return new float[]{VRenderSystem.clearDepthValue};
      }

      int[] values = query(name);
      if (values == null) {
         return null;
      }

      float[] floats = new float[values.length];
      for (int i = 0; i < values.length; i++) {
         floats[i] = values[i];
      }

      return floats;
   }

   private static int blendEquation() {
      return switch (PipelineState.blendInfo.blendOp) {
         case 1 -> 0x800A;
         case 2 -> 0x800B;
         case 3 -> 0x8007;
         case 4 -> 0x8008;
         default -> 0x8006;
      };
   }

   private static int polygonMode() {
      return switch (VRenderSystem.polygonMode) {
         case 1 -> 0x1B01;
         case 2 -> 0x1B00;
         default -> 0x1B02;
      };
   }

   private static int[] colorMask() {
      int mask = VRenderSystem.getColorMask();
      return new int[]{mask & 1, mask >> 1 & 1, mask >> 2 & 1, mask >> 3 & 1};
   }

   static void genFramebuffers(int count, long out) {
      for (int i = 0; i < count; i++) {
         MemoryUtil.memPutInt(out + 4L * i, VkGlFramebuffer.genFramebufferId());
      }
   }

   static void deleteFramebuffers(int count, long names) {
      for (int i = 0; i < count; i++) {
         int name = MemoryUtil.memGetInt(names + 4L * i);
         if (name != 0 && VkGlFramebuffer.isKnown(name)) {
            VkGlFramebuffer.deleteFramebuffer(name);
         }
      }
   }

   static void genRenderbuffers(int count, long out) {
      for (int i = 0; i < count; i++) {
         MemoryUtil.memPutInt(out + 4L * i, VkGlRenderbuffer.genId());
      }
   }

   static void deleteRenderbuffers(int count, long names) {
      for (int i = 0; i < count; i++) {
         int name = MemoryUtil.memGetInt(names + 4L * i);
         if (name != 0) {
            VkGlRenderbuffer.deleteRenderbuffer(name);
         }
      }
   }

   static void framebufferRenderbuffer(int target, int attachment, int renderbuffer) {
      if (renderbuffer != 0) {
         GlStateManager._glFramebufferRenderbuffer(target, attachment, 0x8D41, renderbuffer);
      }
   }

   static void clearBuffer(int buffer, int drawBuffer, long values) {
      if (buffer == 0x1800) {
         Renderer.clearColorAttachment(drawBuffer, MemoryUtil.memFloatBuffer(values, 4));
      } else if (buffer == 0x1801) {
         clearDepth(MemoryUtil.memGetFloat(values));
      }
   }

   static void clearDepth(float depth) {
      float previous = VRenderSystem.clearDepthValue;
      VRenderSystem.clearDepth(depth);
      VRenderSystem.clear(0x100);
      VRenderSystem.clearDepth(previous);
   }

   static void readPixels(int x, int y, int width, int height, int format, int type, long pixels) {
      long out = VkGlBuffer.packAddress(pixels, PixelTransfer.packedSize(width, height, format, type));
      if (out != 0L) {
         VkGlFramebuffer.readPixels(x, y, width, height, format, type, out);
      }
   }

   static void copyTexImage(int target, int level, int internalFormat, int x, int y, int width, int height) {
      VkGlTexture texture = VkGlTexture.getBoundTexture();
      if (target != GL_TEXTURE_2D || level != 0 || texture == null) {
         return;
      }

      boolean depth = internalFormat == 0x1902 || internalFormat >= 0x81A5 && internalFormat <= 0x81A7 || internalFormat == 0x8CAC;
      VkGlTexture.texImage2D(target, level, internalFormat, width, height, 0, depth ? 0x1902 : 0x1908, depth ? 0x1406 : 0x1401, 0L);
      VkGlFramebuffer.copyToTexture(texture.getVulkanImage(), 0, 0, x, y, width, height);
   }

   static void copyTexSubImage(int target, int level, int targetX, int targetY, int x, int y, int width, int height) {
      VkGlTexture texture = VkGlTexture.getBoundTexture();
      if (target == GL_TEXTURE_2D && level == 0 && texture != null) {
         VkGlFramebuffer.copyToTexture(texture.getVulkanImage(), targetX, targetY, x, y, width, height);
      }
   }

   static void multiDrawArrays(int mode, long firsts, long counts, int draws) {
      for (int i = 0; i < draws; i++) {
         VkGlVertexArray.drawArrays(mode, MemoryUtil.memGetInt(firsts + 4L * i), MemoryUtil.memGetInt(counts + 4L * i));
      }
   }

   static void multiDrawElements(int mode, long counts, int type, long indices, int draws, long baseVertices) {
      for (int i = 0; i < draws; i++) {
         int baseVertex = baseVertices == 0L ? 0 : MemoryUtil.memGetInt(baseVertices + 4L * i);
         VkGlVertexArray.drawElements(mode, MemoryUtil.memGetInt(counts + 4L * i), type, MemoryUtil.memGetAddress(indices + 8L * i), baseVertex, 1);
      }
   }
}
