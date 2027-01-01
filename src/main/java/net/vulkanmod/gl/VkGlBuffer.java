package net.vulkanmod.gl;

import it.unimi.dsi.fastutil.ints.Int2ReferenceOpenHashMap;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.memory.MemoryManager;
import net.vulkanmod.vulkan.memory.buffer.Buffer;
import net.vulkanmod.vulkan.shader.DispatchPipeline;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkCommandBuffer;

public class VkGlBuffer {
   private static final int IDLE_FRAMES = 240;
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
   private final List<GlBufferCopy> copies = new ArrayList<>();
   private GlBufferCopy current;
   private GlBufferCopy pinned;
   private boolean mapped;
   private int mapAccess;
   private int version;
   private int indexVersion = -1;
   private final Map<IndexRange, Integer> largestIndices = new HashMap<>();
   private static long uses;
   private static long finishedUses;
   private long lastUse;
   private long lastUseFrame;
   private long lastWrite;
   private long lastWriteFrame;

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
      return buffer.view();
   }

   public ByteBuffer view() {
      return this.data == null ? null : MemoryUtil.memByteBuffer(MemoryUtil.memAddress0(this.data), this.data.capacity());
   }

   public static boolean glUnmapBuffer(int i) {
      setMapped(i, false);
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
      pixelPackBufferBound.setMapped(pixelPackBufferBound.mapped);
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
      this.version++;
      if (this.pinned != null) {
         this.freeData();
         this.pin(size, null);
         return;
      }

      if (this.data == null || this.data.capacity() != size) {
         if (this.data != null) {
            MemoryUtil.memFree(this.data);
         }

         this.data = MemoryUtil.memAlloc(size);
         this.copies.removeIf(copy -> {
            boolean unsuitable = copy.capacity < size || copy.capacity / 4 > Math.max(size, 1024);
            if (unsuitable) {
               copy.free();
            }

            return unsuitable;
         });
         if (!this.copies.contains(this.current)) {
            this.current = null;
         }
      }

      this.markDirty(0, size);
   }

   public void write(long offset, long source, long size) {
      if (this.data == null || source == 0L || size <= 0L || offset < 0L || offset + size > this.data.capacity()) {
         return;
      }

      this.prepareCpuWrite(offset == 0L && size == this.data.capacity());

      MemoryUtil.memCopy(source, MemoryUtil.memAddress0(this.data) + offset, size);
      this.version++;
      this.markDirty((int)offset, (int)(offset + size));
   }

   public void store(long source, long size) {
      this.allocate((int)size);
      this.write(0L, source, size);
   }

   public boolean isMapped() {
      return this.mapped;
   }

   public int mapAccess() {
      return this.mapAccess;
   }

   public void setMapped(int access) {
      this.mapAccess = access;
      this.setMapped(true);
   }

   public void setMapped(boolean mapped) {
      this.mapped = mapped;
      this.version++;
      this.markDirty(0, this.size());
   }

   void markGpuUse(boolean written) {
      if (this.pinned == null) {
         return;
      }

      this.lastUse = ++uses;
      this.lastUseFrame = MemoryManager.getFrameNumber();
      if (written) {
         this.lastWrite = this.lastUse;
         this.lastWriteFrame = this.lastUseFrame;
         this.version++;
      }
   }

   private static boolean isPending(long use, long frame) {
      return use > finishedUses && MemoryManager.getFrameNumber() - frame < MemoryManager.getFrames();
   }

   public void awaitGpuWrites() {
      if (this.pinned != null && isPending(this.lastWrite, this.lastWriteFrame)) {
         Renderer.getInstance().awaitFrame(this.lastWriteFrame);
         finishedUses = Math.max(finishedUses, this.lastWrite);
      }
   }

   private void prepareCpuWrite(boolean discard) {
      if (this.pinned == null || this.mapped) {
         return;
      }

      if (!discard) {
         this.awaitGpuWrites();
      }

      if (isPending(this.lastUse, this.lastUseFrame)) {
         GlBufferCopy busy = this.pinned;
         this.pin(this.size(), discard ? null : this.data);
         busy.free();
         this.lastUse = 0L;
         this.lastWrite = 0L;
      }
   }

   public static void prepareMap(int name, boolean read, boolean write, boolean discard) {
      VkGlBuffer buffer = map.get(name);
      if (buffer == null) {
         return;
      }

      if (read) {
         buffer.awaitGpuWrites();
      }

      if (write) {
         buffer.prepareCpuWrite(discard && !read);
      }
   }

   public static void copy(VkGlBuffer source, VkGlBuffer target, long readOffset, long writeOffset, long size) {
      if (size <= 0L || readOffset < 0L || writeOffset < 0L || readOffset + size > source.size() || writeOffset + size > target.size()) {
         return;
      }

      if (source.pinned == null) {
         target.write(writeOffset, source.address() + readOffset, size);
         return;
      }

      Buffer to = target.vulkanStorage();
      Renderer renderer = Renderer.getInstance();
      VkCommandBuffer commandBuffer = renderer.pauseRenderPass();
      try (MemoryStack stack = MemoryStack.stackPush()) {
         DispatchPipeline.barrier(commandBuffer);
         VkBufferCopy.Buffer region = VkBufferCopy.calloc(1, stack).srcOffset(readOffset).dstOffset(writeOffset).size(size);
         VK10.vkCmdCopyBuffer(commandBuffer, source.pinned.buffer.getId(), to.getId(), region);
         DispatchPipeline.barrier(commandBuffer);
         source.markGpuUse(false);
         target.markGpuUse(true);
      } finally {
         renderer.resumeAfterFlush();
      }
   }

   public static void setMapped(int target, boolean mapped) {
      VkGlBuffer buffer = map.get(boundId(target));
      if (buffer != null) {
         buffer.setMapped(mapped);
      }
   }

   int largestIndex(int type, long offset, int count) {
      if (this.indexVersion != this.version()) {
         this.indexVersion = this.version;
         this.largestIndices.clear();
      }

      return this.largestIndices.computeIfAbsent(new IndexRange(type, offset, count), range -> {
         long address = this.address() + offset;
         int largest = 0;
         for (int i = 0; i < count; i++) {
            int index = type == 0x1403 ? MemoryUtil.memGetShort(address + i * 2L) & 0xFFFF : MemoryUtil.memGetInt(address + i * 4L);
            if (index < 0) {
               return Integer.MAX_VALUE;
            }

            largest = Math.max(largest, index);
         }

         return largest;
      });
   }

   private record IndexRange(int type, long offset, int count) {
   }

   private void markDirty(int from, int to) {
      for (GlBufferCopy copy : this.copies) {
         copy.markDirty(from, to);
      }
   }

   int version() {
      if (this.mapped) {
         this.version++;
      }

      return this.version;
   }

   GlBufferCopy forReading() {
      if (this.data == null) {
         return null;
      }

      if (this.pinned != null) {
         return this.pinned;
      }

      if (this.mapped) {
         this.markDirty(0, this.size());
      }

      if (this.current == null || this.current.isDirty() && this.current.isInFlight()) {
         this.current = this.idleCopy();
      }

      this.current.synchronize(this.address(), this.size());
      this.current.markUsed();
      return this.current;
   }

   private GlBufferCopy idleCopy() {
      GlBufferCopy idle = null;
      for (int i = this.copies.size() - 1; i >= 0; i--) {
         GlBufferCopy copy = this.copies.get(i);
         if (copy.isInFlight()) {
            continue;
         }

         if (idle == null) {
            idle = copy;
         } else if (copy.idleFrames() > IDLE_FRAMES) {
            copy.free();
            this.copies.remove(i);
         }
      }

      if (idle == null) {
         idle = new GlBufferCopy("GlBuffer " + this.id, this.size());
         idle.markDirty(0, this.size());
         this.copies.add(idle);
      }

      return idle;
   }

   public Buffer gpuStorage() {
      GlBufferCopy copy = this.forReading();
      return copy != null ? copy.buffer : null;
   }

   GlBufferCopy forWriting() {
      if (this.data != null && this.pinned == null) {
         ByteBuffer previous = this.data;
         this.freeCopies();
         this.pin(previous.capacity(), previous);
         MemoryUtil.memFree(previous);
      }

      return this.pinned;
   }

   public Buffer vulkanStorage() {
      GlBufferCopy copy = this.forWriting();
      return copy != null ? copy.buffer : null;
   }

   public boolean isVulkanBacked() {
      return this.pinned != null;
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

   private void pin(int size, ByteBuffer contents) {
      GlBufferCopy copy = new GlBufferCopy("GlBuffer " + this.id, size);
      long target = copy.buffer.getDataPtr();
      if (contents != null) {
         MemoryUtil.memCopy(MemoryUtil.memAddress0(contents), target, Math.min(size, contents.capacity()));
      } else {
         MemoryUtil.memSet(target, 0, size);
      }

      this.pinned = copy;
      this.data = MemoryUtil.memByteBuffer(target, size);
   }

   private void freeCopies() {
      this.copies.forEach(GlBufferCopy::free);
      this.copies.clear();
      this.current = null;
   }

   private void freeData() {
      this.freeCopies();
      if (this.pinned != null) {
         this.pinned.free();
         this.pinned = null;
      } else if (this.data != null) {
         MemoryUtil.memFree(this.data);
      }

      this.data = null;
      this.version++;
   }
}
