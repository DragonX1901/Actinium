package net.actinium.interop.bridge;

import com.mojang.blaze3d.platform.GlStateManager;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import net.vulkanmod.gl.GlImageUnits;
import net.vulkanmod.gl.GlIndexedBuffers;
import net.vulkanmod.gl.GlProgramConverter;
import net.vulkanmod.gl.VkGlBuffer;
import net.vulkanmod.gl.VkGlProgram;
import net.vulkanmod.gl.VkGlShader;
import net.vulkanmod.gl.VkGlVertexArray;
import org.lwjgl.system.MemoryUtil;

final class GLShaderRoutes {
   static final int GL_CURRENT_PROGRAM = 0x8B8D;
   static final int GL_ARRAY_BUFFER_BINDING = 0x8894;
   static final int GL_ELEMENT_ARRAY_BUFFER_BINDING = 0x8895;
   static final int GL_VERTEX_ARRAY_BINDING = 0x85B5;
   static final int GL_MAX_VERTEX_ATTRIBS = 0x8869;
   private static final int GL_ARRAY_BUFFER = 0x8892;
   private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;

   private GLShaderRoutes() {
   }

   static boolean handlesQuery(int pname) {
      return pname == 0x8A34 || pname == 0x90DF || pname == 0x8A2F || pname == 0x90DD || pname == 0x92D2 || pname == 0x8F38 || pname == GL_CURRENT_PROGRAM || pname == GL_ARRAY_BUFFER_BINDING || pname == GL_ELEMENT_ARRAY_BUFFER_BINDING
         || pname == GL_VERTEX_ARRAY_BINDING || pname == GL_MAX_VERTEX_ATTRIBS;
   }

   static int query(int pname) {
      return switch (pname) {
         case GL_CURRENT_PROGRAM -> VkGlProgram.getBoundProgramId();
         case GL_ARRAY_BUFFER_BINDING -> VkGlBuffer.boundId(GL_ARRAY_BUFFER);
         case GL_ELEMENT_ARRAY_BUFFER_BINDING -> VkGlBuffer.boundId(GL_ELEMENT_ARRAY_BUFFER);
         case GL_VERTEX_ARRAY_BINDING -> VkGlVertexArray.boundId();
         case GL_MAX_VERTEX_ATTRIBS -> VkGlVertexArray.MAX_ATTRIBUTES;
         case 0x8A34 -> GlIndexedBuffers.alignment(GlIndexedBuffers.GL_UNIFORM_BUFFER);
         case 0x90DF -> GlIndexedBuffers.alignment(GlIndexedBuffers.GL_SHADER_STORAGE_BUFFER);
         case 0x8A2F, 0x90DD, 0x92D2 -> GlIndexedBuffers.MAX_BINDINGS;
         case 0x8F38 -> GlImageUnits.MAX_UNITS;
         default -> 0;
      };
   }

   static int createShader(int type) {
      return GlStateManager.glCreateShader(type);
   }

   static void shaderSource(int shader, int count, long strings, long lengths) {
      StringBuilder source = new StringBuilder();
      for (int i = 0; i < count; i++) {
         long text = MemoryUtil.memGetAddress(strings + (long)i * Long.BYTES);
         int length = lengths == 0L ? -1 : MemoryUtil.memGetInt(lengths + (long)i * Integer.BYTES);
         if (text == 0L) {
            continue;
         }

         source.append(length < 0 ? MemoryUtil.memUTF8(text) : MemoryUtil.memUTF8(text, length));
      }

      VkGlShader.glShaderSource(shader, source.toString());
   }

   static void getShaderiv(int shader, int pname, long params) {
      MemoryUtil.memPutInt(params, VkGlShader.glGetShaderi(shader, pname));
   }

   static void getProgramiv(int program, int pname, long params) {
      MemoryUtil.memPutInt(params, VkGlProgram.glGetProgrami(program, pname));
   }

   static void writeLog(String log, int bufSize, long length, long infoLog) {
      byte[] bytes = log.getBytes(StandardCharsets.UTF_8);
      int written = bufSize <= 0 ? 0 : Math.min(bytes.length, bufSize - 1);
      if (infoLog != 0L && bufSize > 0) {
         for (int i = 0; i < written; i++) {
            MemoryUtil.memPutByte(infoLog + i, bytes[i]);
         }
         MemoryUtil.memPutByte(infoLog + written, (byte)0);
      }

      if (length != 0L) {
         MemoryUtil.memPutInt(length, written);
      }
   }

   static int location(int program, long name, boolean uniform) {
      String text = MemoryUtil.memUTF8(name);
      return uniform ? VkGlProgram.glGetUniformLocation(program, text) : VkGlProgram.glGetAttribLocation(program, text);
   }

   static void bindAttribLocation(int program, int index, long name) {
      VkGlProgram.glBindAttribLocation(program, index, MemoryUtil.memUTF8(name));
   }

   static void activeVariable(int program, int index, int bufSize, long length, long size, long type, long name, boolean uniform) {
      VkGlProgram object = VkGlProgram.getProgram(program);
      GlProgramConverter converter = object != null ? object.getConverter() : null;
      GlProgramConverter.ActiveVariable variable = converter == null ? null
         : uniform ? converter.activeUniform(index) : converter.activeAttribute(index);
      if (variable == null) {
         writeLog("", bufSize, length, name);
         return;
      }

      if (size != 0L) {
         MemoryUtil.memPutInt(size, variable.size());
      }

      if (type != 0L) {
         MemoryUtil.memPutInt(type, variable.glType());
      }

      writeLog(variable.name(), bufSize, length, name);
   }

   static void getUniform(int program, int location, long params, boolean asFloat) {
      VkGlProgram object = VkGlProgram.getProgram(program);
      if (object != null && object.getConverter() != null) {
         object.getConverter().readUniform(location, params, asFloat);
      }
   }

   static void uniformInts(int location, int count, int components, long values) {
      GlProgramConverter converter = VkGlProgram.getBoundConverter();
      if (converter != null && values != 0L && count > 0) {
         converter.uniformInts(location, components, MemoryUtil.memIntBuffer(values, count * components));
      }
   }

   static void uniformFloats(int location, int count, int components, long values) {
      GlProgramConverter converter = VkGlProgram.getBoundConverter();
      if (converter != null && values != 0L && count > 0) {
         converter.uniformFloats(location, components, MemoryUtil.memFloatBuffer(values, count * components));
      }
   }

   static void uniformScalars(int location, float... values) {
      GlProgramConverter converter = VkGlProgram.getBoundConverter();
      if (converter != null) {
         converter.uniformFloats(location, values.length, java.nio.FloatBuffer.wrap(values));
      }
   }

   static void uniformIntegers(int location, int... values) {
      GlProgramConverter converter = VkGlProgram.getBoundConverter();
      if (converter == null) {
         return;
      }

      if (values.length == 1) {
         converter.uniformInt(location, values[0]);
      } else {
         converter.uniformInts(location, values.length, java.nio.IntBuffer.wrap(values));
      }
   }

   static void uniformMatrix(int location, int count, int columns, int rows, boolean transpose, long values) {
      GlProgramConverter converter = VkGlProgram.getBoundConverter();
      if (converter != null && values != 0L && count > 0) {
         converter.uniformMatrix(location, columns, rows, transpose, MemoryUtil.memFloatBuffer(values, count * columns * rows));
      }
   }

   static void genVertexArrays(int count, long arrays) {
      for (int i = 0; i < count; i++) {
         MemoryUtil.memPutInt(arrays + i * 4L, VkGlVertexArray.gen());
      }
   }

   static void deleteVertexArrays(int count, long arrays) {
      for (int i = 0; i < count; i++) {
         VkGlVertexArray.delete(MemoryUtil.memGetInt(arrays + i * 4L));
      }
   }

   static void genBuffers(int count, long buffers) {
      for (int i = 0; i < count; i++) {
         MemoryUtil.memPutInt(buffers + i * 4L, GlStateManager._glGenBuffers());
      }
   }

   static void deleteBuffers(int count, long buffers) {
      for (int i = 0; i < count; i++) {
         GlStateManager._glDeleteBuffers(MemoryUtil.memGetInt(buffers + i * 4L));
      }
   }

   static void bufferData(int target, long size, long data, int usage) {
      if (data == 0L) {
         GlStateManager._glBufferData(target, size, usage);
      } else {
         GlStateManager._glBufferData(target, MemoryUtil.memByteBuffer(data, (int)size), usage);
      }
   }

   static void bufferSubData(int target, long offset, long size, long data) {
      namedBufferSubData(VkGlBuffer.boundId(target), offset, size, data);
   }

   static void bindBufferRange(int target, int index, int buffer, long offset, long size) {
      GlStateManager._glBindBuffer(target, buffer);
      GlIndexedBuffers.bind(target, index, buffer, offset, size);
   }

   static int blockIndex(int program, long name, boolean storage) {
      VkGlProgram object = VkGlProgram.getProgram(program);
      int index = object != null && object.getConverter() != null ? object.getConverter().blockIndex(MemoryUtil.memUTF8(name), storage) : -1;
      return index < 0 ? 0xFFFFFFFF : index;
   }

   static void blockBinding(int program, int index, int binding, boolean storage) {
      VkGlProgram object = VkGlProgram.getProgram(program);
      if (object != null && object.getConverter() != null) {
         object.getConverter().blockBinding(index, binding, storage);
      }
   }

   static void activeBlockiv(int program, int index, int pname, long params) {
      VkGlProgram object = VkGlProgram.getProgram(program);
      GlProgramConverter converter = object != null ? object.getConverter() : null;
      net.vulkanmod.gl.shader.GlslTranslator.BufferBlock block = converter != null ? converter.block(index, false) : null;
      if (block == null) {
         return;
      }

      int value = switch (pname) {
         case 0x8A3F -> converter.blockBindingPoint(index, false);
         case 0x8A40 -> block.dataSize;
         case 0x8A41 -> block.name.length() + 1;
         case 0x8A42 -> 0;
         default -> 1;
      };
      MemoryUtil.memPutInt(params, value);
   }

   static void activeBlockName(int program, int index, int bufSize, long length, long name) {
      VkGlProgram object = VkGlProgram.getProgram(program);
      GlProgramConverter converter = object != null ? object.getConverter() : null;
      net.vulkanmod.gl.shader.GlslTranslator.BufferBlock block = converter != null ? converter.block(index, false) : null;
      writeLog(block != null ? block.name : "", bufSize, length, name);
   }

   static int resourceIndex(int program, int programInterface, long name) {
      return switch (programInterface) {
         case 0x92E2 -> blockIndex(program, name, false);
         case 0x92E6 -> blockIndex(program, name, true);
         case 0x92E1 -> location(program, name, true) >= 0 ? location(program, name, true) : 0xFFFFFFFF;
         default -> 0xFFFFFFFF;
      };
   }

   private static void synchronizeForRead(int name) {
      VkGlBuffer buffer = VkGlBuffer.getBuffer(name);
      if (buffer == null || !buffer.isVulkanBacked()) {
         return;
      }

      net.vulkanmod.vulkan.Renderer renderer = net.vulkanmod.vulkan.Renderer.getInstance();
      boolean resume = renderer.flushFrame();
      org.lwjgl.vulkan.VK10.vkDeviceWaitIdle(net.vulkanmod.vulkan.device.DeviceManager.vkDevice);
      if (resume) {
         renderer.resumeAfterFlush();
      }
   }

   static void getBufferSubData(int buffer, long offset, long size, long data) {
      synchronizeForRead(buffer);
      VkGlBuffer source = VkGlBuffer.getBuffer(buffer);
      if (source == null || data == 0L || offset < 0 || offset + size > source.size()) {
         return;
      }

      MemoryUtil.memCopy(source.address() + offset, data, size);
   }

   static long mapBuffer(int buffer, long offset) {
      synchronizeForRead(buffer);
      VkGlBuffer mapped = VkGlBuffer.getBuffer(buffer);
      if (mapped == null || mapped.size() == 0) {
         return 0L;
      }

      mapped.setMapped(true);
      return mapped.address() + offset;
   }

   static void unmapBuffer(int buffer) {
      VkGlBuffer mapped = VkGlBuffer.getBuffer(buffer);
      if (mapped != null) {
         mapped.setMapped(false);
      }
   }

   static void namedBufferData(int buffer, long size, long data) {
      VkGlBuffer target = VkGlBuffer.getBuffer(buffer);
      if (target != null && size >= 0L && size <= Integer.MAX_VALUE) {
         target.store(data, size);
      }
   }

   static void namedBufferSubData(int buffer, long offset, long size, long data) {
      VkGlBuffer target = VkGlBuffer.getBuffer(buffer);
      if (target != null) {
         target.write(offset, data, size);
      }
   }

   static void copyBufferSubData(int from, int to, long readOffset, long writeOffset, long size) {
      VkGlBuffer source = VkGlBuffer.getBuffer(from);
      VkGlBuffer target = VkGlBuffer.getBuffer(to);
      if (source == null || target == null || readOffset < 0L || readOffset + size > source.size()) {
         return;
      }

      synchronizeForRead(from);
      target.write(writeOffset, source.address() + readOffset, size);
   }

   static void vertexBuffers(VkGlVertexArray array, int first, int count, long buffers, long offsets, long strides) {
      for (int i = 0; i < count; i++) {
         VkGlVertexArray.vertexBuffer(array, first + i, buffers == 0L ? 0 : MemoryUtil.memGetInt(buffers + i * 4L),
            buffers == 0L ? 0L : MemoryUtil.memGetAddress(offsets + i * 8L), buffers == 0L ? 16 : MemoryUtil.memGetInt(strides + i * 4L));
      }
   }
}
