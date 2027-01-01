package net.actinium.interop.bridge;

import java.util.List;
import net.actinium.interop.ActiniumGL;
import net.actinium.interop.ActiniumGLState;
import net.vulkanmod.gl.GlSamplers;
import net.vulkanmod.gl.GlTypedTexture;
import net.vulkanmod.gl.VkGlBuffer;
import net.vulkanmod.gl.VkGlFramebuffer;
import net.vulkanmod.gl.VkGlProgram;
import net.vulkanmod.gl.VkGlRenderbuffer;
import net.vulkanmod.gl.VkGlShader;
import net.vulkanmod.gl.VkGlTexture;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.lwjgl.system.MemoryUtil;

final class GLObjectRoutes {
   private static final int GL_STATIC_DRAW = 0x88E4;
   private static final int GL_READ_WRITE = 0x88BA;
   private static final int GL_TEXTURE = 0x1702;
   private static final int GL_RENDERBUFFER = 0x8D41;
   private static final int GL_READ_FRAMEBUFFER = 0x8CA8;
   private static final int GL_LINEAR = 0x2601;
   private static final int GL_UNSIGNED_NORMALIZED = 0x8C17;
   private static final int GL_FLOAT = 0x1406;
   private static final int GL_INT = 0x1404;
   private static final int GL_UNSIGNED_INT = 0x1405;

   static boolean renderer;

   private GLObjectRoutes() {
   }

   static int boundBuffer(int target) {
      return renderer ? ActiniumGLState.get().boundBuffer(target) : VkGlBuffer.boundId(target);
   }

   static long bufferParameter(int id, int name) {
      long size = 0L;
      boolean mapped = false;
      int access = 0;
      long offset = 0L;
      long length = 0L;
      if (renderer) {
         ActiniumGLState.GLBuffer buffer = ActiniumGLState.get().buffer(id);
         if (buffer != null) {
            size = buffer.size;
            mapped = buffer.mapAddress != 0L;
            access = buffer.mapAccess;
            offset = buffer.mapOffset;
            length = buffer.mapLength;
         }
      } else {
         VkGlBuffer buffer = VkGlBuffer.getBuffer(id);
         if (buffer != null) {
            size = buffer.size();
            mapped = buffer.isMapped();
            access = buffer.mapAccess();
            length = size;
         }
      }

      return switch (name) {
         case 0x8764 -> size;
         case 0x8765 -> GL_STATIC_DRAW;
         case 0x88BB -> GL_READ_WRITE;
         case 0x88BC -> mapped ? 1L : 0L;
         case 0x911F -> mapped ? access : 0L;
         case 0x9120 -> mapped ? length : 0L;
         case 0x9121 -> mapped ? offset : 0L;
         default -> 0L;
      };
   }

   static long bufferPointer(int id) {
      if (renderer) {
         ActiniumGLState.GLBuffer buffer = ActiniumGLState.get().buffer(id);
         return buffer != null ? buffer.mapAddress : 0L;
      }

      VkGlBuffer buffer = VkGlBuffer.getBuffer(id);
      return buffer != null && buffer.isMapped() ? buffer.address() : 0L;
   }

   static boolean isTexture(int name) {
      if (name == 0) {
         return false;
      }

      return renderer ? ActiniumGLState.get().texture(name) != null : VkGlTexture.getTexture(name) != null || GlTypedTexture.get(name) != null;
   }

   static boolean isFramebuffer(int name) {
      return name != 0 && (renderer ? ActiniumGLState.get().framebuffer(name) != null : VkGlFramebuffer.isKnown(name));
   }

   static boolean isRenderbuffer(int name) {
      return name != 0 && (renderer ? ActiniumGLState.get().texture(name) != null : VkGlRenderbuffer.getRenderbuffer(name) != null);
   }

   static int renderbufferParameter(int name) {
      if (renderer) {
         return ActiniumGL.glGetRenderbufferParameter(name);
      }

      VkGlRenderbuffer renderbuffer = VkGlRenderbuffer.getRenderbuffer(VkGlRenderbuffer.getBoundId());
      VulkanImage image = renderbuffer != null ? renderbuffer.getVulkanImage() : null;
      if (image == null) {
         return 0;
      }

      return switch (name) {
         case 0x8D42 -> image.width;
         case 0x8D43 -> image.height;
         case 0x8D44 -> renderbuffer.getInternalFormat();
         case 0x8CAB -> image.samples > 1 ? image.samples : 0;
         default -> componentBits(image.format, name - 0x8D50);
      };
   }

   static int attachmentParameter(int target, int attachment, int name) {
      int object;
      int format = 0;
      if (renderer) {
         ActiniumGLState state = ActiniumGLState.get();
         ActiniumGLState.GLFramebuffer framebuffer = state.framebuffer(target == GL_READ_FRAMEBUFFER ? state.boundReadFramebuffer() : state.boundDrawFramebuffer());
         object = framebuffer == null ? 0 : attachment == 0x8CE0 ? framebuffer.colorTexture
            : attachment > 0x8CE0 && attachment <= 0x8CE7 ? framebuffer.extraColorTextures[attachment - 0x8CE1] : framebuffer.depthTexture;
         ActiniumGLState.GLTexture texture = state.texture(object);
         format = texture == null ? 0 : texture.internalFormat;
      } else {
         object = VkGlFramebuffer.attachmentName(target, attachment);
         VulkanImage image = VkGlFramebuffer.attachmentImage(target, attachment);
         format = image == null ? 0 : image.format;
      }

      return switch (name) {
         case 0x8CD0 -> object == 0 ? 0 : object < 0 ? GL_RENDERBUFFER : GL_TEXTURE;
         case 0x8CD1 -> Math.abs(object);
         case 0x8210 -> GL_LINEAR;
         case 0x8211 -> componentType(format);
         default -> name >= 0x8212 && name <= 0x8217 ? componentBits(format, name - 0x8212) : 0;
      };
   }

   private static int componentType(int format) {
      return switch (GlTypedTexture.kindOf(format)) {
         case 'i' -> GL_INT;
         case 'u' -> GL_UNSIGNED_INT;
         default -> format == 76 || format == 83 || format == 90 || format >= 97 && format <= 109 || format == 122 || format == 126 ? GL_FLOAT : GL_UNSIGNED_NORMALIZED;
      };
   }

   private static int componentBits(int format, int component) {
      if (component < 0 || component > 5 || format == 0) {
         return 0;
      }

      boolean depth = format >= 124 && format <= 130;
      if (depth) {
         return switch (component) {
            case 4 -> format == 124 || format == 128 ? 16 : format == 126 || format == 130 ? 32 : 24;
            case 5 -> format >= 127 ? 8 : 0;
            default -> 0;
         };
      }

      if (component > 3) {
         return 0;
      }

      int channels = format <= 15 ? 1 : format <= 22 ? 2 : format <= 36 ? 3 : format <= 69 ? 4
         : format <= 76 ? 1 : format <= 83 ? 2 : format <= 90 ? 3 : format <= 97 ? 4 : format <= 100 ? 1 : format <= 103 ? 2 : format <= 106 ? 3 : 4;
      if (format == 122) {
         return component == 3 ? 0 : component == 2 ? 10 : 11;
      }

      if (format >= 58 && format <= 69) {
         return component == 3 ? 2 : 10;
      }

      return component < channels ? format <= 57 ? 8 : format <= 97 ? 16 : 32 : 0;
   }

   static float textureParameter(int target, int name) {
      if (renderer) {
         ActiniumGLState state = ActiniumGLState.get();
         ActiniumGLState.GLTexture texture = state.texture(state.boundTexture(state.activeTextureUnit()));
         if (texture == null) {
            return 0.0F;
         }

         return switch (name) {
            case 0x2801 -> texture.minFilter;
            case 0x2800 -> texture.magFilter;
            case 0x2802 -> texture.wrapS;
            case 0x2803 -> texture.wrapT;
            case 0x8072 -> texture.wrapR;
            case 0x813D -> texture.maxLevel;
            default -> GlSamplers.defaultParameter(name);
         };
      }

      return VkGlTexture.parameter(name);
   }

   static void bindSamplers(int first, int count, long names) {
      for (int i = 0; i < count; i++) {
         GlSamplers.bind(first + i, names == 0L ? 0 : MemoryUtil.memGetInt(names + 4L * i));
      }
   }

   static void bindFragData(int program, int location, long name) {
      String text = MemoryUtil.memUTF8(name);
      if (!renderer) {
         VkGlProgram.glBindFragDataLocation(program, location, text);
      } else if (ActiniumGLState.get().program(program) != null) {
         ActiniumGLState.get().program(program).boundOutputs.put(text, location);
      }
   }

   static int fragDataLocation(int program, long name) {
      String text = MemoryUtil.memUTF8(name);
      if (!renderer) {
         return VkGlProgram.glGetFragDataLocation(program, text);
      }

      ActiniumGLState.GLProgram object = ActiniumGLState.get().program(program);
      return object != null ? object.boundOutputs.getOrDefault(text, 0) : -1;
   }

   static void attachedShaders(int program, int max, long count, long names) {
      List<Integer> shaders = List.of();
      if (!renderer) {
         shaders = VkGlProgram.attachedShaders(program);
      } else if (ActiniumGLState.get().program(program) != null) {
         shaders = ActiniumGLState.get().program(program).attachedShaders;
      }

      int written = Math.min(Math.max(0, max), shaders.size());
      for (int i = 0; i < written; i++) {
         MemoryUtil.memPutInt(names + 4L * i, shaders.get(i));
      }

      if (count != 0L) {
         MemoryUtil.memPutInt(count, written);
      }
   }

   static String shaderSource(int id) {
      String source;
      if (renderer) {
         ActiniumGLState.GLShader shader = ActiniumGLState.get().shader(id);
         source = shader != null ? shader.source : null;
      } else {
         VkGlShader shader = VkGlShader.getShader(id);
         source = shader != null ? shader.getSource() : null;
      }

      return source != null ? source : "";
   }
}
