package net.vulkanmod.gl;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.lwjgl.system.MemoryUtil;

final class GlVertexPacker {
   static final int GL_POINTS = 0;
   static final int GL_LINES = 1;
   static final int GL_TRIANGLES = 4;
   private static final int GL_BYTE = 0x1400;
   private static final int GL_UNSIGNED_BYTE = 0x1401;
   private static final int GL_SHORT = 0x1402;
   private static final int GL_UNSIGNED_SHORT = 0x1403;
   private static final int GL_INT = 0x1404;
   private static final int GL_UNSIGNED_INT = 0x1405;
   private static final int GL_FLOAT = 0x1406;
   private static final int GL_DOUBLE = 0x140A;
   private static final int GL_HALF_FLOAT = 0x140B;
   private static final int GL_FIXED = 0x140C;
   private static final int GL_UNSIGNED_INT_2_10_10_10_REV = 0x8368;
   private static final int GL_INT_2_10_10_10_REV = 0x8D9F;
   private static final int GL_BGRA = 0x80E1;

   private GlVertexPacker() {
   }

   record Layout(String key, String[] kinds, int stride, int instanceStride, int[] locations, int[] formats, int[] offsets, boolean[] perInstance) {
   }

   record Indices(int[] data, int topology, int min, int max) {
   }

   static Indices elements(VkGlVertexArray array, int mode, int count, int indexType, long indicesOffset, int baseVertex) {
      int[] source = readIndices(array, count, indexType, indicesOffset);
      if (source == null) {
         return null;
      }

      if (baseVertex != 0) {
         for (int i = 0; i < source.length; i++) {
            source[i] += baseVertex;
         }
      }

      return assemble(mode, source);
   }

   static Indices sequence(int mode, int first, int count) {
      int[] source = new int[count];
      for (int i = 0; i < count; i++) {
         source[i] = first + i;
      }

      return assemble(mode, source);
   }

   private static Indices assemble(int mode, int[] source) {
      int topology;
      int[] indices;
      switch (mode) {
         case 0 -> {
            topology = GL_POINTS;
            indices = source;
         }
         case 1 -> {
            topology = GL_LINES;
            indices = trim(source, 2);
         }
         case 2, 3 -> {
            topology = GL_LINES;
            int segments = Math.max(0, source.length - 1) + (mode == 2 && source.length > 2 ? 1 : 0);
            indices = new int[segments * 2];
            for (int i = 0; i < source.length - 1; i++) {
               indices[i * 2] = source[i];
               indices[i * 2 + 1] = source[i + 1];
            }

            if (mode == 2 && source.length > 2) {
               indices[indices.length - 2] = source[source.length - 1];
               indices[indices.length - 1] = source[0];
            }
         }
         case 4 -> {
            topology = GL_TRIANGLES;
            indices = trim(source, 3);
         }
         case 5 -> {
            topology = GL_TRIANGLES;
            indices = new int[Math.max(0, source.length - 2) * 3];
            for (int i = 0; i < source.length - 2; i++) {
               boolean odd = (i & 1) == 1;
               indices[i * 3] = odd ? source[i + 1] : source[i];
               indices[i * 3 + 1] = odd ? source[i] : source[i + 1];
               indices[i * 3 + 2] = source[i + 2];
            }
         }
         case 6, 9 -> {
            topology = GL_TRIANGLES;
            indices = new int[Math.max(0, source.length - 2) * 3];
            for (int i = 0; i < source.length - 2; i++) {
               indices[i * 3] = source[0];
               indices[i * 3 + 1] = source[i + 1];
               indices[i * 3 + 2] = source[i + 2];
            }
         }
         case 7 -> {
            topology = GL_TRIANGLES;
            int quads = source.length / 4;
            indices = new int[quads * 6];
            for (int q = 0; q < quads; q++) {
               int b = q * 4;
               int[] order = {0, 1, 2, 2, 3, 0};
               for (int k = 0; k < 6; k++) {
                  indices[q * 6 + k] = source[b + order[k]];
               }
            }
         }
         case 8 -> {
            topology = GL_TRIANGLES;
            int quads = Math.max(0, source.length / 2 - 1);
            indices = new int[quads * 6];
            for (int q = 0; q < quads; q++) {
               int a = source[q * 2];
               int b = source[q * 2 + 1];
               int c = source[q * 2 + 3];
               int d = source[q * 2 + 2];
               int[] quad = {a, b, c, c, d, a};
               System.arraycopy(quad, 0, indices, q * 6, 6);
            }
         }
         default -> {
            return null;
         }
      }

      if (indices.length == 0) {
         return null;
      }

      int min = Integer.MAX_VALUE;
      int max = 0;
      for (int index : indices) {
         min = Math.min(min, index);
         max = Math.max(max, index);
      }

      if (min < 0) {
         return null;
      }

      return new Indices(indices, topology, min, max);
   }

   static Layout layout(VkGlVertexArray array, int maxVertex, int instances) {
      List<int[]> attributes = new ArrayList<>();
      String[] kinds = new String[VkGlVertexArray.MAX_ATTRIBUTES];
      int stride = 0;
      int instanceStride = 0;
      for (int location = 0; location < VkGlVertexArray.MAX_ATTRIBUTES; location++) {
         VkGlVertexArray.Attribute attribute = array.attributes[location];
         if (!attribute.enabled || !attribute.specified || componentCount(attribute) <= 0 || typeSize(attribute.type) <= 0) {
            continue;
         }

         boolean perInstance = attribute.divisor > 0;
         if (sourceAddress(attribute) == 0L || !inRange(attribute, perInstance ? (instances - 1) / attribute.divisor : maxVertex)) {
            continue;
         }

         int components = componentCount(attribute);
         kinds[location] = attribute.integer ? (unsigned(attribute.type) ? "u" : "i") : "f";
         attributes.add(new int[]{location, perInstance ? instanceStride : stride, components, perInstance ? 1 : 0});
         if (perInstance) {
            instanceStride += components * 4;
         } else {
            stride += components * 4;
         }
      }

      if (stride == 0) {
         stride = 4;
      }

      int[] locations = new int[attributes.size()];
      int[] formats = new int[attributes.size()];
      int[] offsets = new int[attributes.size()];
      boolean[] perInstance = new boolean[attributes.size()];
      StringBuilder key = new StringBuilder().append(stride).append('/').append(instanceStride);
      for (int a = 0; a < attributes.size(); a++) {
         int[] spec = attributes.get(a);
         locations[a] = spec[0];
         offsets[a] = spec[1];
         formats[a] = format(kinds[spec[0]], spec[2]);
         perInstance[a] = spec[3] == 1;
         key.append(perInstance[a] ? '|' : ';').append(spec[0]).append(':').append(formats[a]).append('@').append(spec[1]);
      }

      return new Layout(key.toString(), kinds, stride, instanceStride, locations, formats, offsets, perInstance);
   }

   static int availableVertices(VkGlVertexArray array, Layout layout) {
      long available = Integer.MAX_VALUE;
      for (int a = 0; a < layout.locations().length; a++) {
         VkGlVertexArray.Attribute attribute = array.attributes[layout.locations()[a]];
         if (!layout.perInstance()[a]) {
            long bytes = attribute.buffer.size() - attribute.offset - elementSize(attribute);
            available = Math.min(available, bytes < 0L ? 0L : bytes / sourceStride(attribute) + 1L);
         }
      }

      return (int)available;
   }

   static void writeVertices(VkGlVertexArray array, Layout layout, int first, int count, long out) {
      write(array, layout, false, first, count, out);
   }

   static void writeInstances(VkGlVertexArray array, Layout layout, int count, long out) {
      write(array, layout, true, 0, count, out);
   }

   private static void write(VkGlVertexArray array, Layout layout, boolean instances, int first, int count, long out) {
      int stride = instances ? layout.instanceStride() : layout.stride();
      for (int a = 0; a < layout.locations().length; a++) {
         if (layout.perInstance()[a] != instances) {
            continue;
         }

         VkGlVertexArray.Attribute attribute = array.attributes[layout.locations()[a]];
         String kind = layout.kinds()[layout.locations()[a]];
         int components = componentCount(attribute);
         long base = sourceAddress(attribute);
         int sourceStride = sourceStride(attribute);
         for (int i = 0; i < count; i++) {
            int element = instances ? i / attribute.divisor : first + i;
            convert(attribute, kind, components, base + (long)element * sourceStride, out + (long)i * stride + layout.offsets()[a]);
         }
      }
   }

   private static int sourceStride(VkGlVertexArray.Attribute attribute) {
      return attribute.stride != 0 ? attribute.stride : elementSize(attribute);
   }

   private static int[] trim(int[] indices, int multiple) {
      int length = indices.length / multiple * multiple;
      return length == indices.length ? indices : java.util.Arrays.copyOf(indices, length);
   }

   private static int[] readIndices(VkGlVertexArray array, int count, int type, long offset) {
      int size = switch (type) {
         case GL_UNSIGNED_BYTE -> 1;
         case GL_UNSIGNED_SHORT -> 2;
         case GL_UNSIGNED_INT -> 4;
         default -> 0;
      };
      if (size == 0) {
         return null;
      }

      long address;
      VkGlBuffer elements = array.elementArray();
      if (elements != null) {
         if (elements.data == null || offset < 0 || offset + (long)count * size > elements.data.capacity()) {
            return null;
         }

         address = MemoryUtil.memAddress0(elements.data) + offset;
      } else {
         if (offset == 0L) {
            return null;
         }

         address = offset;
      }

      int[] indices = new int[count];
      for (int i = 0; i < count; i++) {
         indices[i] = switch (size) {
            case 1 -> MemoryUtil.memGetByte(address + i) & 0xFF;
            case 2 -> MemoryUtil.memGetShort(address + i * 2L) & 0xFFFF;
            default -> MemoryUtil.memGetInt(address + i * 4L);
         };
      }

      return indices;
   }

   private static long sourceAddress(VkGlVertexArray.Attribute attribute) {
      if (attribute.buffer == null) {
         return attribute.offset;
      }

      ByteBuffer data = attribute.buffer.data;
      return data == null ? 0L : MemoryUtil.memAddress0(data) + attribute.offset;
   }

   private static boolean inRange(VkGlVertexArray.Attribute attribute, int maxIndex) {
      if (attribute.buffer == null) {
         return true;
      }

      ByteBuffer data = attribute.buffer.data;
      return data != null && attribute.offset + (long)maxIndex * sourceStride(attribute) + elementSize(attribute) <= data.capacity();
   }

   private static int componentCount(VkGlVertexArray.Attribute attribute) {
      if (attribute.size == GL_BGRA) {
         return 4;
      }

      return attribute.size >= 1 && attribute.size <= 4 ? attribute.size : 0;
   }

   private static int elementSize(VkGlVertexArray.Attribute attribute) {
      if (attribute.type == GL_INT_2_10_10_10_REV || attribute.type == GL_UNSIGNED_INT_2_10_10_10_REV) {
         return 4;
      }

      return componentCount(attribute) * typeSize(attribute.type);
   }

   private static int typeSize(int type) {
      return switch (type) {
         case GL_BYTE, GL_UNSIGNED_BYTE -> 1;
         case GL_SHORT, GL_UNSIGNED_SHORT, GL_HALF_FLOAT -> 2;
         case GL_INT, GL_UNSIGNED_INT, GL_FLOAT, GL_FIXED, GL_INT_2_10_10_10_REV, GL_UNSIGNED_INT_2_10_10_10_REV -> 4;
         case GL_DOUBLE -> 8;
         default -> 0;
      };
   }

   private static boolean unsigned(int type) {
      return type == GL_UNSIGNED_BYTE || type == GL_UNSIGNED_SHORT || type == GL_UNSIGNED_INT || type == GL_UNSIGNED_INT_2_10_10_10_REV;
   }

   private static int format(String kind, int components) {
      int base = switch (kind) {
         case "u" -> 98;
         case "i" -> 99;
         default -> 100;
      };
      return base + (components - 1) * 3;
   }

   private static void convert(VkGlVertexArray.Attribute attribute, String kind, int components, long src, long dst) {
      if (attribute.type == GL_INT_2_10_10_10_REV || attribute.type == GL_UNSIGNED_INT_2_10_10_10_REV) {
         int packed = MemoryUtil.memGetInt(src);
         boolean signed = attribute.type == GL_INT_2_10_10_10_REV;
         int[] bits = {10, 10, 10, 2};
         int shift = 0;
         for (int c = 0; c < components; c++) {
            int width = bits[c];
            int raw = packed >>> shift & (1 << width) - 1;
            shift += width;
            int value = signed ? raw << 32 - width >> 32 - width : raw;
            float max = signed ? (1 << width - 1) - 1 : (1 << width) - 1;
            if (kind.equals("f")) {
               float f = attribute.normalized ? (signed ? Math.max(value / max, -1.0F) : value / max) : value;
               MemoryUtil.memPutFloat(dst + c * 4L, f);
            } else {
               MemoryUtil.memPutInt(dst + c * 4L, value);
            }
         }
         return;
      }

      int size = typeSize(attribute.type);
      for (int c = 0; c < components; c++) {
         int sourceComponent = attribute.size == GL_BGRA && c < 3 ? 2 - c : c;
         long at = src + (long)sourceComponent * size;
         if (kind.equals("f")) {
            MemoryUtil.memPutFloat(dst + c * 4L, readFloat(attribute, at));
         } else {
            MemoryUtil.memPutInt(dst + c * 4L, (int)readInteger(attribute.type, at));
         }
      }
   }

   private static long readInteger(int type, long at) {
      return switch (type) {
         case GL_BYTE -> MemoryUtil.memGetByte(at);
         case GL_UNSIGNED_BYTE -> MemoryUtil.memGetByte(at) & 0xFF;
         case GL_SHORT -> MemoryUtil.memGetShort(at);
         case GL_UNSIGNED_SHORT -> MemoryUtil.memGetShort(at) & 0xFFFF;
         case GL_UNSIGNED_INT -> MemoryUtil.memGetInt(at) & 0xFFFFFFFFL;
         case GL_FLOAT -> (long)MemoryUtil.memGetFloat(at);
         case GL_DOUBLE -> (long)MemoryUtil.memGetDouble(at);
         default -> MemoryUtil.memGetInt(at);
      };
   }

   private static float readFloat(VkGlVertexArray.Attribute attribute, long at) {
      boolean normalized = attribute.normalized;
      return switch (attribute.type) {
         case GL_FLOAT -> MemoryUtil.memGetFloat(at);
         case GL_DOUBLE -> (float)MemoryUtil.memGetDouble(at);
         case GL_HALF_FLOAT -> Float.float16ToFloat(MemoryUtil.memGetShort(at));
         case GL_FIXED -> MemoryUtil.memGetInt(at) / 65536.0F;
         case GL_BYTE -> normalized ? Math.max(MemoryUtil.memGetByte(at) / 127.0F, -1.0F) : MemoryUtil.memGetByte(at);
         case GL_UNSIGNED_BYTE -> normalized ? (MemoryUtil.memGetByte(at) & 0xFF) / 255.0F : MemoryUtil.memGetByte(at) & 0xFF;
         case GL_SHORT -> normalized ? Math.max(MemoryUtil.memGetShort(at) / 32767.0F, -1.0F) : MemoryUtil.memGetShort(at);
         case GL_UNSIGNED_SHORT -> normalized ? (MemoryUtil.memGetShort(at) & 0xFFFF) / 65535.0F : MemoryUtil.memGetShort(at) & 0xFFFF;
         case GL_INT -> normalized ? Math.max(MemoryUtil.memGetInt(at) / 2147483647.0F, -1.0F) : MemoryUtil.memGetInt(at);
         case GL_UNSIGNED_INT -> {
            long value = MemoryUtil.memGetInt(at) & 0xFFFFFFFFL;
            yield normalized ? (float)(value / 4294967295.0) : value;
         }
         default -> 0.0F;
      };
   }
}
