package net.vulkanmod.gl;

import it.unimi.dsi.fastutil.ints.Int2ReferenceOpenHashMap;
import net.actinium.gl.VkBuffers;

public final class VkGlVertexArray {
   public static final int GL_ARRAY_BUFFER = 0x8892;
   public static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
   public static final int MAX_ATTRIBUTES = 16;
   private static final Int2ReferenceOpenHashMap<VkGlVertexArray> map = new Int2ReferenceOpenHashMap<>();
   private static final VkGlVertexArray DEFAULT = new VkGlVertexArray(0);
   private static int ID_COUNTER = 1;
   private static VkGlVertexArray bound = DEFAULT;

   final int id;
   final Attribute[] attributes = new Attribute[MAX_ATTRIBUTES];
   int elementBuffer;

   private VkGlVertexArray(int id) {
      this.id = id;
      for (int i = 0; i < MAX_ATTRIBUTES; i++) {
         this.attributes[i] = new Attribute();
      }
   }

   public static int gen() {
      int id = ID_COUNTER++;
      map.put(id, new VkGlVertexArray(id));
      return id;
   }

   public static void bind(int id) {
      VkGlVertexArray next = id == 0 ? DEFAULT : map.get(id);
      if (next == null) {
         next = new VkGlVertexArray(id);
         map.put(id, next);
      }

      if (next == bound) {
         return;
      }

      bound.elementBuffer = boundBufferId(GL_ELEMENT_ARRAY_BUFFER);
      bound = next;
      VkBuffers.bind(GL_ELEMENT_ARRAY_BUFFER, next.elementBuffer);
   }

   public static void delete(int id) {
      VkGlVertexArray array = map.remove(id);
      if (array != null && array == bound) {
         bound = DEFAULT;
         VkBuffers.bind(GL_ELEMENT_ARRAY_BUFFER, DEFAULT.elementBuffer);
      }
   }

   public static VkGlVertexArray current() {
      return bound;
   }

   public static void enable(int index, boolean enabled) {
      if (index >= 0 && index < MAX_ATTRIBUTES) {
         bound.attributes[index].enabled = enabled;
      }
   }

   public static void pointer(int index, int size, int type, boolean normalized, int stride, long offset, boolean integer) {
      if (index < 0 || index >= MAX_ATTRIBUTES) {
         return;
      }

      Attribute attribute = bound.attributes[index];
      attribute.buffer = VkBuffers.bound(GL_ARRAY_BUFFER) instanceof VkGlBuffer buffer ? buffer : null;
      attribute.size = size;
      attribute.type = type;
      attribute.normalized = normalized;
      attribute.stride = stride;
      attribute.offset = offset;
      attribute.integer = integer;
      attribute.specified = true;
   }

   public static int boundId() {
      return bound.id;
   }

   public static boolean exists(int id) {
      return id == 0 || map.containsKey(id);
   }

   public static void divisor(int index, int divisor) {
      if (index >= 0 && index < MAX_ATTRIBUTES) {
         bound.attributes[index].divisor = Math.max(0, divisor);
      }
   }

   public static void drawArrays(int mode, int first, int count) {
      drawArrays(mode, first, count, 1);
   }

   public static void drawArrays(int mode, int first, int count, int instances) {
      GlProgramConverter converter = VkGlProgram.getBoundConverter();
      if (converter != null && count > 0 && first >= 0 && instances > 0) {
         converter.drawArrays(bound, mode, first, count, instances);
      }
   }

   public static void drawElements(int mode, int count, int type, long indices) {
      drawElements(mode, count, type, indices, 0, 1);
   }

   public static void drawElements(int mode, int count, int type, long indices, int baseVertex, int instances) {
      GlProgramConverter converter = VkGlProgram.getBoundConverter();
      if (converter != null && count > 0 && instances > 0) {
         converter.drawElements(bound, mode, count, type, indices, baseVertex, instances);
      }
   }

   boolean hasInstancedAttributes() {
      for (Attribute attribute : this.attributes) {
         if (attribute.enabled && attribute.specified && attribute.divisor > 0) {
            return true;
         }
      }

      return false;
   }

   VkGlBuffer elementArray() {
      return VkBuffers.bound(GL_ELEMENT_ARRAY_BUFFER) instanceof VkGlBuffer buffer ? buffer : null;
   }

   private static int boundBufferId(int target) {
      return VkBuffers.bound(target) instanceof VkGlBuffer buffer ? buffer.id : 0;
   }

   static final class Attribute {
      boolean enabled;
      boolean specified;
      VkGlBuffer buffer;
      int size = 4;
      int type = 0x1406;
      boolean normalized;
      boolean integer;
      int stride;
      int divisor;
      long offset;
   }
}
