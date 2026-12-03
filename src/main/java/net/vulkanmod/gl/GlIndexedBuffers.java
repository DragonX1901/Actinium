package net.vulkanmod.gl;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.vulkanmod.vulkan.device.DeviceManager;
import net.vulkanmod.vulkan.memory.MemoryTypes;
import net.vulkanmod.vulkan.memory.buffer.Buffer;
import org.lwjgl.system.MemoryUtil;

public final class GlIndexedBuffers {
   public static final int GL_UNIFORM_BUFFER = 0x8A11;
   public static final int GL_SHADER_STORAGE_BUFFER = 0x90D2;
   public static final int GL_ATOMIC_COUNTER_BUFFER = 0x92C0;
   public static final int MAX_BINDINGS = 96;
   private static final int DUMMY_SIZE = 65536;
   private static final Int2ObjectOpenHashMap<Binding[]> BINDINGS = new Int2ObjectOpenHashMap<>();
   private static Buffer dummy;

   private GlIndexedBuffers() {
   }

   public record Binding(int buffer, long offset, long size) {
   }

   public static boolean handles(int target) {
      return target == GL_UNIFORM_BUFFER || target == GL_SHADER_STORAGE_BUFFER || target == GL_ATOMIC_COUNTER_BUFFER;
   }

   public static void bind(int target, int index, int buffer, long offset, long size) {
      if (!handles(target) || index < 0 || index >= MAX_BINDINGS) {
         return;
      }

      Binding[] bindings = BINDINGS.computeIfAbsent(target, t -> new Binding[MAX_BINDINGS]);
      bindings[index] = buffer == 0 ? null : new Binding(buffer, offset, size);
   }

   public static Binding get(int target, int index) {
      Binding[] bindings = BINDINGS.get(target);
      return bindings == null || index < 0 || index >= MAX_BINDINGS ? null : bindings[index];
   }

   public static int alignment(int target) {
      try {
         return (int)(target == GL_UNIFORM_BUFFER
            ? DeviceManager.deviceProperties.limits().minUniformBufferOffsetAlignment()
            : DeviceManager.deviceProperties.limits().minStorageBufferOffsetAlignment());
      } catch (RuntimeException e) {
         return 256;
      }
   }

   public static int maxRange(int target) {
      try {
         long limit = Integer.toUnsignedLong(target == GL_UNIFORM_BUFFER
            ? DeviceManager.deviceProperties.limits().maxUniformBufferRange()
            : DeviceManager.deviceProperties.limits().maxStorageBufferRange());
         return (int)Math.min(limit, Integer.MAX_VALUE);
      } catch (RuntimeException e) {
         return 65536;
      }
   }

   public static Buffer dummy() {
      if (dummy == null) {
         dummy = new Buffer("GlIndexedBuffers dummy", 0x10 | 0x20, MemoryTypes.HOST_MEM);
         dummy.createBuffer(DUMMY_SIZE);
         MemoryUtil.memSet(dummy.getDataPtr(), 0, DUMMY_SIZE);
      }

      return dummy;
   }

   public static int dummySize() {
      return DUMMY_SIZE;
   }
}
