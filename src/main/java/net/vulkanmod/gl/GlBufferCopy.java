package net.vulkanmod.gl;

import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;
import net.vulkanmod.vulkan.device.DeviceManager;
import net.vulkanmod.vulkan.memory.MemoryManager;
import net.vulkanmod.vulkan.memory.MemoryTypes;
import net.vulkanmod.vulkan.memory.buffer.Buffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferViewCreateInfo;

final class GlBufferCopy {
   private static final int USAGE = VK10.VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT | VK10.VK_BUFFER_USAGE_STORAGE_TEXEL_BUFFER_BIT
      | VK10.VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT | VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT
      | VK10.VK_BUFFER_USAGE_INDEX_BUFFER_BIT | VK10.VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT | VK10.VK_BUFFER_USAGE_VERTEX_BUFFER_BIT;

   final Buffer buffer;
   final int capacity;
   private final Map<View, Long> views = new HashMap<>();
   private long lastUse = -1L;
   private int dirtyFrom;
   private int dirtyTo;

   private record View(int format, long offset, long range) {
   }

   GlBufferCopy(String name, int capacity) {
      this.capacity = Math.max(capacity, 16);
      this.buffer = new Buffer(name, USAGE, MemoryTypes.HOST_MEM);
      this.buffer.createBuffer(this.capacity);
   }

   void markDirty(int from, int to) {
      if (this.dirtyFrom >= this.dirtyTo) {
         this.dirtyFrom = from;
         this.dirtyTo = to;
      } else {
         this.dirtyFrom = Math.min(this.dirtyFrom, from);
         this.dirtyTo = Math.max(this.dirtyTo, to);
      }
   }

   boolean isDirty() {
      return this.dirtyFrom < this.dirtyTo;
   }

   boolean isInFlight() {
      return this.lastUse >= 0L && MemoryManager.getFrameNumber() - this.lastUse < MemoryManager.getFrames();
   }

   long idleFrames() {
      return this.lastUse < 0L ? 0L : MemoryManager.getFrameNumber() - this.lastUse;
   }

   void synchronize(long source, int size) {
      int to = Math.min(this.dirtyTo, size);
      if (this.dirtyFrom < to) {
         MemoryUtil.memCopy(source + this.dirtyFrom, this.buffer.getDataPtr() + this.dirtyFrom, to - this.dirtyFrom);
      }

      this.dirtyFrom = 0;
      this.dirtyTo = 0;
   }

   void markUsed() {
      this.lastUse = MemoryManager.getFrameNumber();
   }

   long view(int format, long offset, long range) {
      return this.views.computeIfAbsent(new View(format, offset, range), this::createView);
   }

   private long createView(View view) {
      try (MemoryStack stack = MemoryStack.stackPush()) {
         VkBufferViewCreateInfo info = VkBufferViewCreateInfo.calloc(stack).sType$Default()
            .buffer(this.buffer.getId()).format(view.format).offset(view.offset).range(view.range);
         LongBuffer pView = stack.mallocLong(1);
         int result = VK10.vkCreateBufferView(DeviceManager.vkDevice, info, null, pView);
         if (result != VK10.VK_SUCCESS) {
            throw new IllegalStateException("Could not create a buffer view: " + result);
         }

         return pView.get(0);
      }
   }

   void free() {
      if (!this.views.isEmpty()) {
         long[] stale = this.views.values().stream().mapToLong(Long::longValue).toArray();
         this.views.clear();
         MemoryManager.getInstance().addFrameOp(() -> {
            for (long view : stale) {
               VK10.vkDestroyBufferView(DeviceManager.vkDevice, view, null);
            }
         });
      }

      this.buffer.scheduleFree();
   }
}
