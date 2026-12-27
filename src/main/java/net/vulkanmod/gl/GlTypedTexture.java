package net.vulkanmod.gl;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.nio.LongBuffer;
import net.vulkanmod.vulkan.device.DeviceManager;
import net.vulkanmod.vulkan.queue.Queue;
import net.vulkanmod.vulkan.texture.SamplerManager;
import net.vulkanmod.vulkan.texture.VTextureSelector;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkSubmitInfo;

import static org.lwjgl.vulkan.VK10.*;

public final class GlTypedTexture extends TypedImage {
   private static final int UNITS = VTextureSelector.SIZE;
   private static final Int2ObjectOpenHashMap<GlTypedTexture> TEXTURES = new Int2ObjectOpenHashMap<>();
   private static final Int2ObjectOpenHashMap<int[]> BOUND = new Int2ObjectOpenHashMap<>();
   private static final Int2ObjectOpenHashMap<GlTypedTexture> DUMMIES = new Int2ObjectOpenHashMap<>();
   private static final Host HOST = new VulkanModHost();
   private static long commandPool;

   public final int id;
   private VulkanImage wrapper;
   private boolean linear = true;
   private boolean mipmapped;
   private boolean clamp;
   private int texelBufferId;
   private long texelOffset;
   private long texelSize;

   private GlTypedTexture(int id, int target) {
      super(target);
      this.id = id;
   }

   @Override
   protected Host host() {
      return HOST;
   }

   @Override
   protected void onAllocated() {
      this.wrapper = new VulkanImage("GlTypedTexture " + this.id, this.image, this.vkFormat, this.levels, this.width, this.height, texelBytes(this.vkFormat), this.usage, this.view);
      this.wrapper.samples = this.samples;
      this.updateSampler();
   }

   @Override
   protected void onFreed() {
      this.wrapper = null;
      for (int attachment : this.attachments.values()) {
         VkGlTexture.setVulkanImage(attachment, null);
      }
      this.attachments.clear();
   }

   private final java.util.Map<Long, Integer> attachments = new java.util.HashMap<>();

   public static GlTypedTexture get(int id) {
      return id != 0 ? TEXTURES.get(id) : null;
   }

   public int attachmentTexture(int level, int layer) {
      if (this.wrapper == null) {
         return 0;
      }

      long key = (long)level << 32 | (layer & 0xFFFFFFFFL);
      Integer existing = this.attachments.get(key);
      if (existing != null) {
         return existing;
      }

      int clampedLevel = Math.max(0, Math.min(level, this.levels - 1));
      boolean layered = layer == LAYERED;
      VulkanImage layerImage = new VulkanImage("GlTypedTexture " + this.id + (layered ? " layered" : " layer " + layer) + " level " + level, this.image,
         this.vkFormat, 1, this.levelWidth(level), this.levelHeight(level), texelBytes(this.vkFormat), this.usage,
         layered ? this.layeredView(level) : this.layerView(level, layer));
      this.wrapper.addLayerChild(layerImage, clampedLevel, layered ? 0 : layer, layered ? this.layerCount(clampedLevel) : 1);
      int name = VkGlTexture.genTextureId();
      VkGlTexture.bindIdToImage(name, layerImage);
      this.attachments.put(key, name);
      return name;
   }

   @Override
   protected int layout() {
      return this.wrapper != null ? this.wrapper.getCurrentLayout() : super.layout();
   }

   @Override
   protected void setLayout(int layout) {
      super.setLayout(layout);
      if (this.wrapper != null) {
         this.wrapper.setCurrentLayout(layout);
      }
   }

   public static void bind(int target, int id) {
      int unit = VkGlTexture.getActiveTexture();
      int[] slots = BOUND.computeIfAbsent(target, t -> new int[UNITS]);
      if (unit >= 0 && unit < UNITS) {
         slots[unit] = id;
      }

      if (id != 0 && isTyped(target)) {
         ensure(target, id);
      }
   }

   public static GlTypedTexture ensure(int target, int id) {
      GlTypedTexture texture = TEXTURES.get(id);
      if (texture == null || texture.target != target && texture.image == 0L && texture.texelBufferId == 0) {
         if (texture != null) {
            texture.free();
         }
         texture = new GlTypedTexture(id, target);
         TEXTURES.put(id, texture);
      }

      return texture;
   }

   public static void delete(int id) {
      GlTypedTexture texture = TEXTURES.remove(id);
      if (texture != null) {
         texture.free();
      }
   }

   public static GlTypedTexture bound(int target) {
      int unit = VkGlTexture.getActiveTexture();
      return bound(target, unit);
   }

   public static GlTypedTexture bound(int target, int unit) {
      int[] slots = BOUND.get(target);
      if (slots == null || unit < 0 || unit >= UNITS || slots[unit] == 0) {
         return null;
      }

      return TEXTURES.get(slots[unit]);
   }

   public static VulkanImage imageFor(int target, int unit, char kind) {
      GlTypedTexture texture = bound(target, unit);
      if (texture != null && texture.target == target && texture.wrapper != null && kindOf(texture.vkFormat) == kind) {
         return texture.wrapper;
      }

      return dummy(target, kind).wrapper;
   }

   public static long bufferViewFor(int unit, char kind) {
      GlTypedTexture texture = bound(GL_TEXTURE_BUFFER, unit);
      long view = texture != null && kindOf(texture.vkFormat) == kind ? texture.texelView(false) : 0L;
      return view != 0L ? view : dummy(GL_TEXTURE_BUFFER, kind).bufferView;
   }

   public static VulkanImage storageImage(int id, int target, char kind) {
      GlTypedTexture texture = id != 0 ? TEXTURES.get(id) : null;
      if (texture != null && texture.target == target && texture.wrapper != null && kindOf(texture.vkFormat) == kind
         && (texture.wrapper.usage & VK_IMAGE_USAGE_STORAGE_BIT) != 0) {
         return texture.wrapper;
      }

      return dummy(target, kind).wrapper;
   }

   public static long storageBufferView(int id, char kind) {
      GlTypedTexture texture = id != 0 ? TEXTURES.get(id) : null;
      long view = texture != null && texture.target == GL_TEXTURE_BUFFER && kindOf(texture.vkFormat) == kind ? texture.texelView(true) : 0L;
      return view != 0L ? view : dummy(GL_TEXTURE_BUFFER, kind).bufferView;
   }

   private static GlTypedTexture dummy(int target, char kind) {
      int key = target * 4 + kind;
      GlTypedTexture dummy = DUMMIES.get(key);
      if (dummy == null) {
         dummy = new GlTypedTexture(-1, target);
         int format = switch (kind) {
            case 'i' -> VK_FORMAT_R8G8B8A8_SINT;
            case 'u' -> VK_FORMAT_R8G8B8A8_UINT;
            default -> VK_FORMAT_R8G8B8A8_UNORM;
         };
         if (target == GL_TEXTURE_BUFFER) {
            dummy.vkFormat = format;
            dummy.createBufferView(dummyBuffer().getId(), 0, 256);
         } else {
            int layers = target == GL_TEXTURE_CUBE_MAP ? 6 : target == GL_TEXTURE_CUBE_MAP_ARRAY ? 6 : 1;
            dummy.allocate(format, 1, 1, 1, layers, 1, target == GL_TEXTURE_2D_MULTISAMPLE || target == GL_TEXTURE_2D_MULTISAMPLE_ARRAY ? 4 : 1);
         }
         DUMMIES.put(key, dummy);
      }

      return dummy;
   }

   private static net.vulkanmod.vulkan.memory.buffer.Buffer dummyTexelBuffer;

   private static net.vulkanmod.vulkan.memory.buffer.Buffer dummyBuffer() {
      if (dummyTexelBuffer == null) {
         dummyTexelBuffer = new net.vulkanmod.vulkan.memory.buffer.Buffer("GlTypedTexture dummy texels", 0x4 | 0x8, net.vulkanmod.vulkan.memory.MemoryTypes.HOST_MEM);
         dummyTexelBuffer.createBuffer(256);
         MemoryUtil.memSet(dummyTexelBuffer.getDataPtr(), 0, 256);
      }

      return dummyTexelBuffer;
   }

   public void texBuffer(int internalFormat, int bufferId, long offset, long size) {
      this.vkFormat = vulkanFormat(internalFormat);
      this.texelBufferId = bufferId;
      this.texelOffset = offset;
      this.texelSize = size;
   }

   private long texelView(boolean writable) {
      VkGlBuffer glBuffer = VkGlBuffer.getBuffer(this.texelBufferId);
      GlBufferCopy storage = glBuffer == null ? null : writable ? glBuffer.forWriting() : glBuffer.forReading();
      if (storage == null) {
         return 0L;
      }

      int texel = texelBytes(this.vkFormat);
      long range = this.texelSize > 0L ? Math.min(this.texelSize, glBuffer.size() - this.texelOffset) : glBuffer.size() - this.texelOffset;
      range = Math.min(range, Integer.toUnsignedLong(DeviceManager.deviceProperties.limits().maxTexelBufferElements()) * texel);
      range -= range % texel;
      return range > 0L ? storage.view(this.vkFormat, this.texelOffset, range) : 0L;
   }

   public void parameter(int name, int value) {
      switch (name) {
         case 0x2801 -> {
            this.linear = value == 0x2601 || value == 0x2703 || value == 0x2701;
            this.mipmapped = value >= 0x2700 && value <= 0x2703;
         }
         case 0x2800 -> this.linear = value == 0x2601;
         case 0x2802, 0x2803, 0x8072 -> this.clamp = value == 0x812F || value == 0x812D;
         default -> {
            return;
         }
      }
      this.updateSampler();
   }

   private void updateSampler() {
      if (this.wrapper != null) {
         boolean integer = kindOf(this.vkFormat) != 'f';
         this.wrapper.setSampler(SamplerManager.getSampler(this.clamp, this.linear && !integer, this.mipmapped ? this.levels - 1 : 0));
      }
   }

   private static final class VulkanModHost implements Host {
      @Override
      public VkDevice device() {
         return DeviceManager.vkDevice;
      }

      @Override
      public long allocator() {
         return net.vulkanmod.vulkan.Vulkan.getAllocator();
      }

      @Override
      public VkCommandBuffer begin(MemoryStack stack) {
         if (commandPool == 0L) {
            LongBuffer pPool = stack.mallocLong(1);
            vkCreateCommandPool(DeviceManager.vkDevice, VkCommandPoolCreateInfo.calloc(stack).sType$Default()
               .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT | VK_COMMAND_POOL_CREATE_TRANSIENT_BIT)
               .queueFamilyIndex(Queue.getQueueFamilies().graphicsFamily), null, pPool);
            commandPool = pPool.get(0);
         }

         PointerBuffer pBuffer = stack.mallocPointer(1);
         vkAllocateCommandBuffers(DeviceManager.vkDevice, VkCommandBufferAllocateInfo.calloc(stack).sType$Default().commandPool(commandPool)
            .level(VK_COMMAND_BUFFER_LEVEL_PRIMARY).commandBufferCount(1), pBuffer);
         VkCommandBuffer cmd = new VkCommandBuffer(pBuffer.get(0), DeviceManager.vkDevice);
         vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(stack).sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT));
         return cmd;
      }

      @Override
      public void submit(MemoryStack stack, VkCommandBuffer cmd, long staging, long stagingAllocation) {
         vkEndCommandBuffer(cmd);
         vkQueueSubmit(DeviceManager.getGraphicsQueue().vkQueue(), VkSubmitInfo.calloc(stack).sType$Default().pCommandBuffers(stack.pointers(cmd)), VK_NULL_HANDLE);
         vkQueueWaitIdle(DeviceManager.getGraphicsQueue().vkQueue());
         vkFreeCommandBuffers(DeviceManager.vkDevice, commandPool, cmd);
         if (staging != 0L) {
            org.lwjgl.util.vma.Vma.vmaDestroyBuffer(this.allocator(), staging, stagingAllocation);
         }
      }

      @Override
      public void defer(Runnable destroy) {
         net.vulkanmod.vulkan.memory.MemoryManager.getInstance().addFrameOp(destroy);
      }

      @Override
      public boolean storageFormat(int vkFormat) {
         return StorageFormats.supports(vkFormat);
      }

      @Override
      public boolean attachmentFormat(int vkFormat, boolean depth) {
         return StorageFormats.attachment(vkFormat, depth);
      }
   }
}
