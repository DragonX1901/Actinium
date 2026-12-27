package net.vulkanmod.gl;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.vulkanmod.vulkan.memory.MemoryManager;
import net.vulkanmod.vulkan.memory.MemoryTypes;
import net.vulkanmod.vulkan.memory.buffer.Buffer;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;

final class GlVertexCache {
   private static final int IDLE_FRAMES = 240;
   private static final Map<List<Source>, Entry> ENTRIES = new HashMap<>();
   private static long lastSweep;

   private GlVertexCache() {
   }

   record Source(int location, int buffer, long offset, int stride, int type, int size, boolean normalized, boolean integer) {
   }

   static final class Entry {
      private final List<VkGlBuffer> buffers = new ArrayList<>();
      private int[] versions;
      private long lastUse;
      private boolean settled;
      private Buffer vertices;
      private int vertexCount;

      Buffer vertices() {
         return this.vertices;
      }

      int vertexCount() {
         return this.vertexCount;
      }

      private boolean isCurrent() {
         boolean current = this.versions != null;
         if (!current) {
            this.versions = new int[this.buffers.size()];
         }

         for (int i = 0; i < this.versions.length; i++) {
            int version = this.buffers.get(i).version();
            current &= this.versions[i] == version;
            this.versions[i] = version;
         }

         return current;
      }

      private void release() {
         if (this.vertices != null) {
            this.vertices.scheduleFree();
            this.vertices = null;
         }
      }
   }

   static Entry find(VkGlVertexArray array, GlVertexPacker.Layout layout) {
      sweep();
      Entry entry = array.cached;
      if (entry == null) {
         List<Source> key = new ArrayList<>();
         List<VkGlBuffer> buffers = new ArrayList<>();
         for (int i = 0; i < layout.locations().length; i++) {
            if (layout.perInstance()[i]) {
               continue;
            }

            int location = layout.locations()[i];
            VkGlVertexArray.Attribute attribute = array.attributes[location];
            if (attribute.buffer == null) {
               return null;
            }

            key.add(new Source(location, attribute.buffer.id, attribute.offset, attribute.stride, attribute.type, attribute.size, attribute.normalized, attribute.integer));
            buffers.add(attribute.buffer);
         }

         if (key.isEmpty()) {
            return null;
         }

         entry = ENTRIES.computeIfAbsent(key, k -> new Entry());
         if (!entry.buffers.equals(buffers)) {
            entry.buffers.clear();
            entry.buffers.addAll(buffers);
            entry.versions = null;
         }
         array.cached = entry;
      }

      entry.lastUse = MemoryManager.getFrameNumber();
      if (!entry.isCurrent()) {
         entry.settled = false;
         entry.release();
         return null;
      }

      if (!entry.settled) {
         entry.settled = true;
         build(entry, array, layout);
      }

      return entry.vertices != null ? entry : null;
   }

   private static void build(Entry entry, VkGlVertexArray array, GlVertexPacker.Layout layout) {
      int count = GlVertexPacker.availableVertices(array, layout);
      long size = (long)count * layout.stride();
      if (count <= 0 || size > Integer.MAX_VALUE) {
         return;
      }

      Buffer vertices = new Buffer("GlVertexCache", VK10.VK_BUFFER_USAGE_VERTEX_BUFFER_BIT, MemoryTypes.HOST_MEM);
      vertices.createBuffer(size);
      MemoryUtil.memSet(vertices.getDataPtr(), 0, size);
      GlVertexPacker.writeVertices(array, layout, 0, count, vertices.getDataPtr());
      entry.vertices = vertices;
      entry.vertexCount = count;
   }

   private static void sweep() {
      long frame = MemoryManager.getFrameNumber();
      if (frame - lastSweep < IDLE_FRAMES) {
         return;
      }

      lastSweep = frame;
      ENTRIES.values().removeIf(entry -> {
         boolean idle = frame - entry.lastUse > IDLE_FRAMES;
         if (idle) {
            entry.release();
            entry.versions = null;
            entry.settled = false;
         }

         return idle;
      });
   }
}
