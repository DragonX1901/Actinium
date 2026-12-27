package net.vulkanmod.gl;

import net.vulkanmod.vulkan.memory.buffer.Buffer;
import net.vulkanmod.vulkan.shader.descriptor.UBO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class GlBufferDescriptor extends UBO {
   private static final Logger LOGGER = LoggerFactory.getLogger("VulkanMod/GlBufferDescriptor");
   private static boolean reportedMisaligned;
   public final int target;
   public final int blockIndex;
   private final int descriptorType;
   private final boolean written;

   public GlBufferDescriptor(String name, int binding, int target, int blockIndex, boolean written) {
      super(name, binding, 63, 16, null);
      this.descriptorType = target == GlIndexedBuffers.GL_UNIFORM_BUFFER ? 8 : 9;
      this.written = written;
      this.target = target;
      this.blockIndex = blockIndex;
      this.setUseGlobalBuffer(false);
   }

   @Override
   public int getType() {
      return this.descriptorType;
   }

   public void attach(int bindingPoint) {
      GlIndexedBuffers.Binding binding = GlIndexedBuffers.get(this.target, bindingPoint);
      VkGlBuffer glBuffer = binding != null ? VkGlBuffer.getBuffer(binding.buffer()) : null;
      boolean uniform = this.target == GlIndexedBuffers.GL_UNIFORM_BUFFER;
      Buffer buffer = glBuffer == null ? null : uniform ? glBuffer.gpuStorage() : glBuffer.vulkanStorage();
      if (buffer == null) {
         this.point(GlIndexedBuffers.dummy(), 0, GlIndexedBuffers.dummySize());
         return;
      }

      glBuffer.markGpuUse(this.written);
      long offset = Math.max(0L, binding.offset());
      int alignment = Math.max(1, GlIndexedBuffers.alignment(this.target));
      if (offset % alignment != 0) {
         if (!reportedMisaligned) {
            reportedMisaligned = true;
            LOGGER.warn("A buffer range bound at offset {} is not aligned to this device's {} bytes; it is rounded down", offset, alignment);
         }
         offset -= offset % alignment;
      }

      long available = glBuffer.size() - offset;
      long size = binding.size() > 0 ? Math.min(binding.size(), available) : available;
      size = Math.min(size, GlIndexedBuffers.maxRange(this.target));
      if (size <= 0) {
         this.point(GlIndexedBuffers.dummy(), 0, GlIndexedBuffers.dummySize());
         return;
      }

      this.point(buffer, (int)offset, (int)size);
   }

   private void point(Buffer buffer, int offset, int size) {
      this.size = Math.min(size, GlIndexedBuffers.maxRange(this.target));
      this.getBufferSlice().set(buffer, offset, this.size);
   }
}
