package net.vulkanmod.gl;

import it.unimi.dsi.fastutil.ints.Int2ReferenceOpenHashMap;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import org.lwjgl.system.MemoryUtil;

public class VkGlBuffer {
   private static int ID_COUNTER = 1;
   private static final Int2ReferenceOpenHashMap<VkGlBuffer> map = new Int2ReferenceOpenHashMap();
   private static int boundId = 0;
   private static VkGlBuffer boundBuffer;
   private static VkGlBuffer arrayBufferBound;
   private static VkGlBuffer pixelPackBufferBound;
   private static VkGlBuffer pixelUnpackBufferBound;
   int id;
   int target;
   ByteBuffer data;
   net.vulkanmod.vulkan.memory.buffer.Buffer vulkan;

   public static int glGenBuffers() {
      int id = ID_COUNTER;
      map.put(id, new VkGlBuffer(id));
      ID_COUNTER++;
      return id;
   }

   public static void glBindBuffer(int target, int buffer) {
      boundId = buffer;
      VkGlBuffer glBuffer = (VkGlBuffer)map.get(buffer);
      if (buffer > 0 && glBuffer == null) {
         throw new NullPointerException("bound texture is null");
      }

      if (glBuffer != null) {
         glBuffer.target = target;
      }

      switch (target) {
         case 34962:
            arrayBufferBound = glBuffer;
            break;
         case 35051:
            pixelPackBufferBound = glBuffer;
            break;
         case 35052:
            pixelUnpackBufferBound = glBuffer;
            break;
         default:
            throw new IllegalStateException("Unexpected value: " + target);
      }
   }

   public static void glBufferData(int target, ByteBuffer byteBuffer, int usage) {
      checkTarget(target);
      pixelUnpackBufferBound = boundBuffer;
   }

   public static void glBufferData(int target, long size, int usage) {
      VkGlBuffer buffer = switch (target) {
         case 35051 -> pixelPackBufferBound;
         case 35052 -> pixelUnpackBufferBound;
         default -> throw new IllegalStateException("Unexpected value: " + target);
      };
      buffer.allocate((int)size);
   }

   public static ByteBuffer glMapBuffer(int target, int access) {
      VkGlBuffer buffer = switch (target) {
         case 35051 -> pixelPackBufferBound;
         case 35052 -> pixelUnpackBufferBound;
         default -> throw new IllegalStateException("Unexpected value: " + target);
      };
      ByteBuffer mappedBuffer = buffer.data;
      mappedBuffer.position(0);
      return mappedBuffer;
   }

   public static boolean glUnmapBuffer(int i) {
      return true;
   }

   public static void glDeleteBuffers(IntBuffer intBuffer) {
      for (int i = intBuffer.position(); i < intBuffer.limit(); i++) {
         glDeleteBuffers(intBuffer.get(i));
      }
   }

   public static void glDeleteBuffers(int id) {
      VkGlBuffer buffer = (VkGlBuffer)map.remove(id);
      if (buffer != null) {
         buffer.freeData();
      }
   }

   public static java.nio.ByteBuffer boundData(int target) {
      Object bound = switch (target) {
         case 35051 -> pixelPackBufferBound;
         case 35052 -> pixelUnpackBufferBound;
         default -> net.actinium.gl.VkBuffers.bound(target);
      };
      return bound instanceof VkGlBuffer buffer ? buffer.data : null;
   }

   public static int boundId(int target) {
      Object bound = switch (target) {
         case 35051 -> pixelPackBufferBound;
         case 35052 -> pixelUnpackBufferBound;
         default -> net.actinium.gl.VkBuffers.bound(target);
      };
      return bound instanceof VkGlBuffer buffer ? buffer.id : 0;
   }

   public static VkGlBuffer getBuffer(int id) {
      return map.get(id);
   }

   public static boolean exists(int id) {
      return map.containsKey(id);
   }

   public static VkGlBuffer getPixelUnpackBufferBound() {
      return pixelUnpackBufferBound;
   }

   public static long packAddress(long pixels, long size) {
      if (pixelPackBufferBound == null) {
         return pixels;
      }

      ByteBuffer data = pixelPackBufferBound.data;
      return data != null && pixels >= 0L && pixels + size <= data.capacity() ? MemoryUtil.memAddress0(data) + pixels : 0L;
   }

   public static VkGlBuffer getPixelPackBufferBound() {
      return pixelPackBufferBound;
   }

   private static void checkTarget(int target) {
      if (target != 35052 && target != 35051) {
         throw new IllegalArgumentException("target %d not supported".formatted(target));
      }
   }

   public VkGlBuffer(int id) {
      this.id = id;
   }

   private void allocate(int size) {
      boolean backed = this.vulkan != null;
      if (this.data != null) {
         this.freeData();
      }

      if (backed) {
         this.createVulkanStorage(size, null);
      } else {
         this.data = MemoryUtil.memAlloc(size);
      }
   }

   public net.vulkanmod.vulkan.memory.buffer.Buffer vulkanStorage() {
      if (this.data == null) {
         return null;
      }

      if (this.vulkan == null) {
         ByteBuffer previous = this.data;
         this.createVulkanStorage(previous.capacity(), previous);
         MemoryUtil.memFree(previous);
      }

      return this.vulkan;
   }

   public boolean isVulkanBacked() {
      return this.vulkan != null;
   }

   public int getId() {
      return this.id;
   }

   public long address() {
      return this.data == null ? 0L : MemoryUtil.memAddress0(this.data);
   }

   public int size() {
      return this.data == null ? 0 : this.data.capacity();
   }

   private void createVulkanStorage(int size, ByteBuffer contents) {
      net.vulkanmod.vulkan.memory.buffer.Buffer buffer = new net.vulkanmod.vulkan.memory.buffer.Buffer("GlBuffer " + this.id, 0x4 | 0x8 | 0x10 | 0x20, net.vulkanmod.vulkan.memory.MemoryTypes.HOST_MEM);
      buffer.createBuffer(Math.max(size, 16));
      ByteBuffer mapped = MemoryUtil.memByteBuffer(buffer.getDataPtr(), size);
      if (contents != null) {
         MemoryUtil.memCopy(MemoryUtil.memAddress0(contents), buffer.getDataPtr(), Math.min(size, contents.capacity()));
      } else {
         MemoryUtil.memSet(buffer.getDataPtr(), 0, size);
      }

      this.vulkan = buffer;
      this.data = mapped;
   }

   private ByteBuffer getData() {
      return this.data;
   }

   private void freeData() {
      if (this.vulkan != null) {
         this.vulkan.scheduleFree();
         this.vulkan = null;
      } else if (this.data != null) {
         MemoryUtil.memFree(this.data);
      }

      this.data = null;
   }
}
