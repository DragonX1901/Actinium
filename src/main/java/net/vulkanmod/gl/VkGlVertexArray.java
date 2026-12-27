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
   private final Binding[] bindings = new Binding[MAX_ATTRIBUTES];
   int elementBuffer;
   GlVertexCache.Entry cached;

   private VkGlVertexArray(int id) {
      this.id = id;
      for (int i = 0; i < MAX_ATTRIBUTES; i++) {
         this.attributes[i] = new Attribute();
         this.attributes[i].binding = i;
         this.bindings[i] = new Binding();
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

   public static VkGlVertexArray get(int id) {
      return id == 0 ? DEFAULT : map.get(id);
   }

   public static void enable(int index, boolean enabled) {
      enable(bound, index, enabled);
   }

   public static void enable(VkGlVertexArray array, int index, boolean enabled) {
      if (array != null && valid(index)) {
         array.attributes[index].enabled = enabled;
         array.changed();
      }
   }

   public static void pointer(int index, int size, int type, boolean normalized, int stride, long offset, boolean integer) {
      if (!valid(index)) {
         return;
      }

      VkGlBuffer buffer = VkBuffers.bound(GL_ARRAY_BUFFER) instanceof VkGlBuffer source ? source : null;
      format(bound, index, size, type, normalized, integer, 0);
      attributeBinding(bound, index, index);
      vertexBuffer(bound, index, buffer, offset, stride);
   }

   public static void format(VkGlVertexArray array, int index, int size, int type, boolean normalized, boolean integer, int relativeOffset) {
      if (array == null || !valid(index)) {
         return;
      }

      Attribute attribute = array.attributes[index];
      attribute.size = size;
      attribute.type = type;
      attribute.normalized = normalized;
      attribute.integer = integer;
      attribute.relativeOffset = relativeOffset;
      attribute.specified = true;
      array.resolve(attribute);
   }

   public static void attributeBinding(VkGlVertexArray array, int index, int binding) {
      if (array != null && valid(index) && valid(binding)) {
         array.attributes[index].binding = binding;
         array.resolve(array.attributes[index]);
      }
   }

   public static void vertexBuffer(VkGlVertexArray array, int binding, int buffer, long offset, int stride) {
      vertexBuffer(array, binding, VkGlBuffer.getBuffer(buffer), offset, stride);
   }

   private static void vertexBuffer(VkGlVertexArray array, int index, VkGlBuffer buffer, long offset, int stride) {
      if (array == null || !valid(index)) {
         return;
      }

      Binding binding = array.bindings[index];
      binding.buffer = buffer;
      binding.offset = offset;
      binding.stride = stride;
      array.resolve(index);
   }

   public static void bindingDivisor(VkGlVertexArray array, int binding, int divisor) {
      if (array != null && valid(binding)) {
         array.bindings[binding].divisor = Math.max(0, divisor);
         array.resolve(binding);
      }
   }

   public static void elementBuffer(VkGlVertexArray array, int buffer) {
      if (array == bound) {
         VkBuffers.bind(GL_ELEMENT_ARRAY_BUFFER, buffer);
      } else if (array != null) {
         array.elementBuffer = buffer;
      }
   }

   private static boolean valid(int index) {
      return index >= 0 && index < MAX_ATTRIBUTES;
   }

   private void resolve(int binding) {
      for (Attribute attribute : this.attributes) {
         if (attribute.binding == binding) {
            this.resolve(attribute);
         }
      }
   }

   private void resolve(Attribute attribute) {
      Binding binding = this.bindings[attribute.binding];
      attribute.buffer = binding.buffer;
      attribute.offset = binding.offset + attribute.relativeOffset;
      attribute.stride = binding.stride;
      attribute.divisor = binding.divisor;
      this.changed();
   }

   private void changed() {
      this.cached = null;
   }

   public static int boundId() {
      return bound.id;
   }

   public static boolean exists(int id) {
      return id == 0 || map.containsKey(id);
   }

   public static void divisor(int index, int divisor) {
      attributeBinding(bound, index, index);
      bindingDivisor(bound, index, divisor);
   }

   public static void drawArrays(int mode, int first, int count) {
      drawArrays(mode, first, count, 1);
   }

   public static void drawArrays(int mode, int first, int count, int instances) {
      GlProgramConverter converter = VkGlProgram.getBoundConverter();
      if (converter != null && count > 0 && first >= 0 && instances > 0) {
         bound.awaitGpuWrites();
         converter.drawArrays(bound, mode, first, count, instances);
      }
   }

   public static void drawElements(int mode, int count, int type, long indices) {
      drawElements(mode, count, type, indices, 0, 1);
   }

   public static void drawElements(int mode, int count, int type, long indices, int baseVertex, int instances) {
      GlProgramConverter converter = VkGlProgram.getBoundConverter();
      if (converter != null && count > 0 && instances > 0) {
         bound.awaitGpuWrites();
         converter.drawElements(bound, mode, count, type, indices, baseVertex, instances);
      }
   }

   private void awaitGpuWrites() {
      VkGlBuffer elements = this.elementArray();
      if (elements != null) {
         elements.awaitGpuWrites();
      }

      for (Attribute attribute : this.attributes) {
         if (attribute.enabled && attribute.buffer != null) {
            attribute.buffer.awaitGpuWrites();
         }
      }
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
      int binding;
      int relativeOffset;
   }

   private static final class Binding {
      VkGlBuffer buffer;
      long offset;
      int stride;
      int divisor;
   }
}
