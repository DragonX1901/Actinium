package net.vulkanmod.gl;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkBufferViewCreateInfo;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkImageBlit;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkImageMemoryBarrier;
import org.lwjgl.vulkan.VkImageViewCreateInfo;
import org.lwjgl.vulkan.VkMemoryBarrier;

import static org.lwjgl.vulkan.VK10.*;

public abstract class TypedImage {
   public static final int GL_TEXTURE_1D = 0x0DE0;
   public static final int GL_TEXTURE_2D = 0x0DE1;
   public static final int GL_TEXTURE_3D = 0x806F;
   public static final int GL_TEXTURE_CUBE_MAP = 0x8513;
   public static final int GL_TEXTURE_1D_ARRAY = 0x8C18;
   public static final int GL_TEXTURE_2D_ARRAY = 0x8C1A;
   public static final int GL_TEXTURE_CUBE_MAP_ARRAY = 0x9009;
   public static final int GL_TEXTURE_BUFFER = 0x8C2A;
   public static final int GL_TEXTURE_2D_MULTISAMPLE = 0x9100;
   public static final int GL_TEXTURE_RECTANGLE = 0x84F5;
   public static final int GL_TEXTURE_2D_MULTISAMPLE_ARRAY = 0x9102;
   private static final int GL_TEXTURE_CUBE_MAP_POSITIVE_X = 0x8515;
   private static final int GL_TEXTURE_CUBE_MAP_NEGATIVE_Z = 0x851A;

   public interface Host {
      VkDevice device();

      long allocator();

      VkCommandBuffer begin(MemoryStack stack);

      void submit(MemoryStack stack, VkCommandBuffer cmd, long staging, long stagingAllocation);

      void defer(Runnable destroy);

      boolean storageFormat(int vkFormat);

      boolean attachmentFormat(int vkFormat, boolean depth);
   }

   public int target;
   protected int vkFormat;
   protected int width;
   protected int height;
   protected int depth;
   protected int layers;
   protected int levels = 1;
   protected int samples = 1;
   protected int usage;
   protected long image;
   protected long allocation;
   protected long view;
   protected long bufferView;
   protected boolean immutable;
   private int layout = VK_IMAGE_LAYOUT_UNDEFINED;

   protected TypedImage(int target) {
      this.target = target;
   }

   protected abstract Host host();

   protected void onAllocated() {
   }

   protected void onFreed() {
   }

   protected int layout() {
      return this.layout;
   }

   protected void setLayout(int layout) {
      this.layout = layout;
   }

   public static boolean isTyped(int target) {
      return switch (target) {
         case GL_TEXTURE_1D, GL_TEXTURE_3D, GL_TEXTURE_CUBE_MAP, GL_TEXTURE_1D_ARRAY, GL_TEXTURE_2D_ARRAY,
              GL_TEXTURE_CUBE_MAP_ARRAY, GL_TEXTURE_BUFFER, GL_TEXTURE_2D_MULTISAMPLE, GL_TEXTURE_2D_MULTISAMPLE_ARRAY -> true;
         default -> false;
      };
   }

   private static final java.util.Map<String, Integer> TARGETS = new java.util.concurrent.ConcurrentHashMap<>();

   public static int targetOf(String glslType) {
      return TARGETS.computeIfAbsent(glslType, TypedImage::resolveTarget);
   }

   private static int resolveTarget(String glslType) {
      String dim = glslType.replaceFirst("^[iu]?(sampler|image)", "").replace("Shadow", "");
      return switch (dim) {
         case "1D" -> GL_TEXTURE_1D;
         case "3D" -> GL_TEXTURE_3D;
         case "Cube" -> GL_TEXTURE_CUBE_MAP;
         case "1DArray" -> GL_TEXTURE_1D_ARRAY;
         case "2DArray" -> GL_TEXTURE_2D_ARRAY;
         case "CubeArray" -> GL_TEXTURE_CUBE_MAP_ARRAY;
         case "Buffer" -> GL_TEXTURE_BUFFER;
         case "2DMS" -> GL_TEXTURE_2D_MULTISAMPLE;
         case "2DMSArray" -> GL_TEXTURE_2D_MULTISAMPLE_ARRAY;
         default -> GL_TEXTURE_2D;
      };
   }

   public static char componentOf(String glslType) {
      return glslType.startsWith("i") && !glslType.startsWith("image") ? 'i' : glslType.startsWith("u") ? 'u' : 'f';
   }

   public static boolean needsTypedDescriptor(String glslType) {
      return targetOf(glslType) != GL_TEXTURE_2D || componentOf(glslType) != 'f';
   }

   public static boolean isCubeFace(int target) {
      return target >= GL_TEXTURE_CUBE_MAP_POSITIVE_X && target <= GL_TEXTURE_CUBE_MAP_NEGATIVE_Z;
   }

   public static int fullMipCount(int width, int height, int depth) {
      int size = Math.max(Math.max(width, height), Math.max(depth, 1));
      return 32 - Integer.numberOfLeadingZeros(Math.max(1, size));
   }

   public void specify(int level, int internalFormat, int width, int height, int depth, int layers) {
      if (level != 0 || this.immutable) {
         return;
      }

      this.allocate(vulkanFormat(internalFormat), width, height, depth, layers, fullMipCount(width, this.target == GL_TEXTURE_1D_ARRAY ? 1 : height, depth), 1);
   }

   public void storage(int levels, int internalFormat, int width, int height, int depth, int layers, int samples) {
      this.immutable = false;
      this.allocate(vulkanFormat(internalFormat), width, height, depth, layers, levels, samples);
      this.immutable = true;
   }

   public static char kindOf(int vkFormat) {
      return switch (vkFormat) {
         case VK_FORMAT_R8_SINT, VK_FORMAT_R8G8_SINT, VK_FORMAT_R8G8B8A8_SINT, VK_FORMAT_R16_SINT, VK_FORMAT_R16G16_SINT,
              VK_FORMAT_R16G16B16A16_SINT, VK_FORMAT_R32_SINT, VK_FORMAT_R32G32_SINT, VK_FORMAT_R32G32B32A32_SINT -> 'i';
         case VK_FORMAT_R8_UINT, VK_FORMAT_R8G8_UINT, VK_FORMAT_R8G8B8A8_UINT, VK_FORMAT_R16_UINT, VK_FORMAT_R16G16_UINT,
              VK_FORMAT_R16G16B16A16_UINT, VK_FORMAT_R32_UINT, VK_FORMAT_R32G32_UINT, VK_FORMAT_R32G32B32A32_UINT,
              VK_FORMAT_A2B10G10R10_UINT_PACK32 -> 'u';
         default -> 'f';
      };
   }

   public static int vulkanFormat(int internalFormat) {
      return switch (internalFormat) {
         case 0x1908, 0x8058, 0x1907, 0x8051, 0x80E1, 4, 3 -> VK_FORMAT_R8G8B8A8_UNORM;
         case 0x8C43, 0x8C41 -> VK_FORMAT_R8G8B8A8_SRGB;
         case 0x1903, 0x8229, 1 -> VK_FORMAT_R8_UNORM;
         case 0x8227, 0x822B, 2 -> VK_FORMAT_R8G8_UNORM;
         case 0x822A -> VK_FORMAT_R16_UNORM;
         case 0x822C -> VK_FORMAT_R16G16_UNORM;
         case 0x805B -> VK_FORMAT_R16G16B16A16_UNORM;
         case 0x822D -> VK_FORMAT_R16_SFLOAT;
         case 0x822F -> VK_FORMAT_R16G16_SFLOAT;
         case 0x881A, 0x881B -> VK_FORMAT_R16G16B16A16_SFLOAT;
         case 0x822E -> VK_FORMAT_R32_SFLOAT;
         case 0x8230 -> VK_FORMAT_R32G32_SFLOAT;
         case 0x8814, 0x8815 -> VK_FORMAT_R32G32B32A32_SFLOAT;
         case 0x8C3A -> VK_FORMAT_B10G11R11_UFLOAT_PACK32;
         case 0x8059 -> VK_FORMAT_A2B10G10R10_UNORM_PACK32;
         case 0x8F94 -> VK_FORMAT_R8_SNORM;
         case 0x8F95 -> VK_FORMAT_R8G8_SNORM;
         case 0x8F97, 0x8F96 -> VK_FORMAT_R8G8B8A8_SNORM;
         case 0x8231 -> VK_FORMAT_R8_SINT;
         case 0x8232 -> VK_FORMAT_R8_UINT;
         case 0x8233 -> VK_FORMAT_R16_SINT;
         case 0x8234 -> VK_FORMAT_R16_UINT;
         case 0x8235 -> VK_FORMAT_R32_SINT;
         case 0x8236 -> VK_FORMAT_R32_UINT;
         case 0x8237 -> VK_FORMAT_R8G8_SINT;
         case 0x8238 -> VK_FORMAT_R8G8_UINT;
         case 0x8239 -> VK_FORMAT_R16G16_SINT;
         case 0x823A -> VK_FORMAT_R16G16_UINT;
         case 0x823B -> VK_FORMAT_R32G32_SINT;
         case 0x823C -> VK_FORMAT_R32G32_UINT;
         case 0x8D8E, 0x8D8F -> VK_FORMAT_R8G8B8A8_SINT;
         case 0x8D7C, 0x8D7D -> VK_FORMAT_R8G8B8A8_UINT;
         case 0x8D88, 0x8D89 -> VK_FORMAT_R16G16B16A16_SINT;
         case 0x8D76, 0x8D77 -> VK_FORMAT_R16G16B16A16_UINT;
         case 0x8D82, 0x8D83 -> VK_FORMAT_R32G32B32A32_SINT;
         case 0x8D70, 0x8D71 -> VK_FORMAT_R32G32B32A32_UINT;
         case 0x906F -> VK_FORMAT_A2B10G10R10_UINT_PACK32;
         case 0x81A5 -> VK_FORMAT_D16_UNORM;
         case 0x1902, 0x81A6, 0x81A7, 0x8CAC -> VK_FORMAT_D32_SFLOAT;
         default -> VK_FORMAT_R8G8B8A8_UNORM;
      };
   }

   public static int texelBytes(int vkFormat) {
      return switch (vkFormat) {
         case VK_FORMAT_R8_UNORM, VK_FORMAT_R8_SNORM, VK_FORMAT_R8_SINT, VK_FORMAT_R8_UINT -> 1;
         case VK_FORMAT_R8G8_UNORM, VK_FORMAT_R8G8_SNORM, VK_FORMAT_R8G8_SINT, VK_FORMAT_R8G8_UINT, VK_FORMAT_R16_UNORM,
              VK_FORMAT_R16_SFLOAT, VK_FORMAT_R16_SINT, VK_FORMAT_R16_UINT, VK_FORMAT_D16_UNORM -> 2;
         case VK_FORMAT_R16G16B16A16_UNORM, VK_FORMAT_R16G16B16A16_SFLOAT, VK_FORMAT_R16G16B16A16_SINT, VK_FORMAT_R16G16B16A16_UINT,
              VK_FORMAT_R32G32_SFLOAT, VK_FORMAT_R32G32_SINT, VK_FORMAT_R32G32_UINT -> 8;
         case VK_FORMAT_R32G32B32A32_SFLOAT, VK_FORMAT_R32G32B32A32_SINT, VK_FORMAT_R32G32B32A32_UINT -> 16;
         default -> 4;
      };
   }

   public static int components(int vkFormat) {
      return switch (vkFormat) {
         case VK_FORMAT_R8_UNORM, VK_FORMAT_R8_SNORM, VK_FORMAT_R8_SINT, VK_FORMAT_R8_UINT, VK_FORMAT_R16_UNORM, VK_FORMAT_R16_SFLOAT,
              VK_FORMAT_R16_SINT, VK_FORMAT_R16_UINT, VK_FORMAT_R32_SFLOAT, VK_FORMAT_R32_SINT, VK_FORMAT_R32_UINT, VK_FORMAT_D16_UNORM,
              VK_FORMAT_D32_SFLOAT -> 1;
         case VK_FORMAT_R8G8_UNORM, VK_FORMAT_R8G8_SNORM, VK_FORMAT_R8G8_SINT, VK_FORMAT_R8G8_UINT, VK_FORMAT_R16G16_UNORM,
              VK_FORMAT_R16G16_SFLOAT, VK_FORMAT_R16G16_SINT, VK_FORMAT_R16G16_UINT, VK_FORMAT_R32G32_SFLOAT, VK_FORMAT_R32G32_SINT,
              VK_FORMAT_R32G32_UINT -> 2;
         case VK_FORMAT_B10G11R11_UFLOAT_PACK32, VK_FORMAT_A2B10G10R10_UNORM_PACK32, VK_FORMAT_A2B10G10R10_UINT_PACK32 -> 0;
         default -> 4;
      };
   }

   static int glComponents(int format) {
      return switch (format) {
         case 0x1903, 0x1904, 0x1905, 0x1906, 0x8D94, 0x8D95, 0x8D96, 0x1902, 0x1909 -> 1;
         case 0x8227, 0x8228, 0x190A -> 2;
         case 0x1907, 0x80E0, 0x8D98, 0x8D9A -> 3;
         default -> 4;
      };
   }

   static int glTypeBytes(int type) {
      return switch (type) {
         case 0x1400, 0x1401 -> 1;
         case 0x1402, 0x1403, 0x140B -> 2;
         case 0x8367 -> 1;
         case 0x8035, 0x8368, 0x8C3B, 0x84FA -> 0;
         default -> 4;
      };
   }

   public static int sourceBytes(int width, int height, int depth, int format, int type) {
      int typeBytes = glTypeBytes(type);
      int pixel = typeBytes == 0 ? 4 : glComponents(format) * typeBytes;
      return Math.max(0, width) * Math.max(1, height) * Math.max(1, depth) * pixel;
   }

   public final void allocate(int format, int width, int height, int depth, int layers, int levels, int samples) {
      if (this.image != 0L && this.vkFormat == format && this.width == width && this.height == height && this.depth == depth
         && this.layers == layers && this.levels >= levels && this.samples == samples) {
         return;
      }

      this.free();
      this.vkFormat = format;
      this.width = Math.max(1, width);
      this.height = Math.max(1, height);
      this.depth = Math.max(1, depth);
      this.layers = Math.max(1, layers);
      this.levels = samples > 1 ? 1 : Math.max(1, levels);
      this.samples = samples;
      boolean depthFormat = format == VK_FORMAT_D16_UNORM || format == VK_FORMAT_D32_SFLOAT;
      int aspect = depthFormat ? VK_IMAGE_ASPECT_DEPTH_BIT : VK_IMAGE_ASPECT_COLOR_BIT;
      try (MemoryStack stack = MemoryStack.stackPush()) {
         int imageType = switch (this.target) {
            case GL_TEXTURE_1D, GL_TEXTURE_1D_ARRAY -> VK_IMAGE_TYPE_1D;
            case GL_TEXTURE_3D -> VK_IMAGE_TYPE_3D;
            default -> VK_IMAGE_TYPE_2D;
         };
         int usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
         boolean attachment = this.target != GL_TEXTURE_BUFFER && this.host().attachmentFormat(format, depthFormat);
         if (attachment) {
            usage |= depthFormat ? VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT : VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
         }
         if (!depthFormat && samples == 1 && this.host().storageFormat(format)) {
            usage |= VK_IMAGE_USAGE_STORAGE_BIT;
         }

         this.usage = usage;
         VkImageCreateInfo info = VkImageCreateInfo.calloc(stack)
            .sType$Default()
            .imageType(imageType)
            .format(format)
            .mipLevels(this.levels)
            .arrayLayers(this.layers)
            .samples(samples)
            .tiling(VK_IMAGE_TILING_OPTIMAL)
            .usage(usage)
            .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
            .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
            .flags(this.target == GL_TEXTURE_CUBE_MAP || this.target == GL_TEXTURE_CUBE_MAP_ARRAY ? VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT
               : this.target == GL_TEXTURE_3D && attachment ? 0x20 : 0);
         info.extent().set(this.width, imageType == VK_IMAGE_TYPE_1D ? 1 : this.height, imageType == VK_IMAGE_TYPE_3D ? this.depth : 1);
         VmaAllocationCreateInfo alloc = VmaAllocationCreateInfo.calloc(stack).usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE);
         LongBuffer pImage = stack.mallocLong(1);
         PointerBuffer pAllocation = stack.mallocPointer(1);
         int result = Vma.vmaCreateImage(this.host().allocator(), info, alloc, pImage, pAllocation, null);
         if (result != VK_SUCCESS) {
            throw new IllegalStateException("could not create a " + Integer.toHexString(this.target) + " texture: " + result);
         }

         this.image = pImage.get(0);
         this.allocation = pAllocation.get(0);
         int viewType = switch (this.target) {
            case GL_TEXTURE_1D -> VK_IMAGE_VIEW_TYPE_1D;
            case GL_TEXTURE_1D_ARRAY -> VK_IMAGE_VIEW_TYPE_1D_ARRAY;
            case GL_TEXTURE_3D -> VK_IMAGE_VIEW_TYPE_3D;
            case GL_TEXTURE_CUBE_MAP -> VK_IMAGE_VIEW_TYPE_CUBE;
            case GL_TEXTURE_CUBE_MAP_ARRAY -> VK_IMAGE_VIEW_TYPE_CUBE_ARRAY;
            case GL_TEXTURE_2D_ARRAY, GL_TEXTURE_2D_MULTISAMPLE_ARRAY -> VK_IMAGE_VIEW_TYPE_2D_ARRAY;
            default -> VK_IMAGE_VIEW_TYPE_2D;
         };
         VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack).sType$Default().image(this.image).viewType(viewType).format(format);
         viewInfo.subresourceRange().aspectMask(aspect).baseMipLevel(0).levelCount(this.levels).baseArrayLayer(0).layerCount(this.layers);
         LongBuffer pView = stack.mallocLong(1);
         vkCreateImageView(this.host().device(), viewInfo, null, pView);
         this.view = pView.get(0);
      }

      this.layout = VK_IMAGE_LAYOUT_UNDEFINED;
      this.onAllocated();
      this.transitionAll(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
   }

   public void createBufferView(long buffer, long offset, long size) {
      this.freeBufferView();
      try (MemoryStack stack = MemoryStack.stackPush()) {
         VkBufferViewCreateInfo info = VkBufferViewCreateInfo.calloc(stack).sType$Default().buffer(buffer).format(this.vkFormat)
            .offset(offset).range(size);
         LongBuffer pView = stack.mallocLong(1);
         int result = vkCreateBufferView(this.host().device(), info, null, pView);
         if (result != VK_SUCCESS) {
            throw new IllegalStateException("could not create a texture buffer view: " + result);
         }
         this.bufferView = pView.get(0);
      }
   }

   public void texelBuffer(int internalFormat, long buffer, long bufferSize, long offset, long size) {
      this.vkFormat = vulkanFormat(internalFormat);
      if (buffer == 0L) {
         this.freeBufferView();
         return;
      }

      long range = size > 0 ? size : bufferSize - offset;
      range -= range % texelBytes(this.vkFormat);
      if (range > 0) {
         this.createBufferView(buffer, offset, range);
      }
   }

   public void upload(int level, int x, int y, int z, int width, int height, int depth, int format, int type, ByteBuffer pixels) {
      if (this.image == 0L || pixels == null || level >= this.levels) {
         return;
      }

      ByteBuffer converted = this.convert(width, height, depth, format, type, pixels);
      if (converted == null) {
         return;
      }

      try (MemoryStack stack = MemoryStack.stackPush()) {
         VkBufferCreateInfo bufferInfo = VkBufferCreateInfo.calloc(stack).sType$Default().size(converted.remaining())
            .usage(VK_BUFFER_USAGE_TRANSFER_SRC_BIT).sharingMode(VK_SHARING_MODE_EXCLUSIVE);
         VmaAllocationCreateInfo alloc = VmaAllocationCreateInfo.calloc(stack).usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_HOST)
            .flags(Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT);
         LongBuffer pBuffer = stack.mallocLong(1);
         PointerBuffer pAllocation = stack.mallocPointer(1);
         Vma.vmaCreateBuffer(this.host().allocator(), bufferInfo, alloc, pBuffer, pAllocation, null);
         PointerBuffer mapped = stack.mallocPointer(1);
         Vma.vmaMapMemory(this.host().allocator(), pAllocation.get(0), mapped);
         MemoryUtil.memCopy(MemoryUtil.memAddress(converted), mapped.get(0), converted.remaining());
         Vma.vmaUnmapMemory(this.host().allocator(), pAllocation.get(0));
         boolean threeD = this.target == GL_TEXTURE_3D;
         boolean oneDArray = this.target == GL_TEXTURE_1D_ARRAY;
         VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack);
         region.get(0).bufferOffset(0).bufferRowLength(0).bufferImageHeight(0);
         region.get(0).imageSubresource().aspectMask(this.aspect()).mipLevel(level)
            .baseArrayLayer(threeD ? 0 : oneDArray ? y : z).layerCount(threeD ? 1 : oneDArray ? height : depth);
         region.get(0).imageOffset().set(x, oneDArray ? 0 : y, threeD ? z : 0);
         region.get(0).imageExtent().set(width, oneDArray ? 1 : height, threeD ? depth : 1);
         VkCommandBuffer cmd = this.host().begin(stack);
         this.barrier(stack, cmd, this.layout(), VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
         vkCmdCopyBufferToImage(cmd, pBuffer.get(0), this.image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);
         this.barrier(stack, cmd, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
         this.host().submit(stack, cmd, pBuffer.get(0), pAllocation.get(0));
      } finally {
         if (converted != pixels) {
            MemoryUtil.memFree(converted);
         }
      }
   }

   protected ByteBuffer convert(int width, int height, int depth, int format, int type, ByteBuffer pixels) {
      int texel = texelBytes(this.vkFormat);
      int count = Math.max(1, width) * Math.max(1, height) * Math.max(1, depth);
      int sourceComponents = glComponents(format);
      int targetComponents = components(this.vkFormat);
      int typeBytes = glTypeBytes(type);
      if (this.isDepth() && typeBytes != 0 && type != (texel == 2 ? 0x1403 : 0x1406)) {
         return pixels.remaining() < (long)count * typeBytes ? null : convertDepth(MemoryUtil.memAddress(pixels), type, typeBytes, texel, count);
      }
      if (typeBytes == 0 || targetComponents == 0 || sourceComponents * typeBytes == texel && format != 0x80E1 && format != 0x80E0) {
         return pixels.remaining() >= (long)count * texel ? pixels : null;
      }

      if (typeBytes * targetComponents != texel || pixels.remaining() < (long)count * sourceComponents * typeBytes) {
         return null;
      }

      ByteBuffer out = MemoryUtil.memCalloc(count * texel);
      long src = MemoryUtil.memAddress(pixels);
      long dst = MemoryUtil.memAddress(out);
      boolean swap = format == 0x80E1 || format == 0x80E0;
      for (int i = 0; i < count; i++) {
         for (int c = 0; c < targetComponents; c++) {
            int from = swap && c < 3 ? 2 - c : c;
            long target = dst + (long)i * texel + (long)c * typeBytes;
            if (from < sourceComponents) {
               MemoryUtil.memCopy(src + ((long)i * sourceComponents + from) * typeBytes, target, typeBytes);
            } else if (c == 3) {
               fillOne(target, typeBytes, type);
            }
         }
      }

      return out;
   }

   private static ByteBuffer convertDepth(long source, int type, int typeBytes, int texel, int count) {
      ByteBuffer out = MemoryUtil.memAlloc(count * texel);
      for (int i = 0; i < count; i++) {
         long at = source + (long)i * typeBytes;
         double value = switch (type) {
            case 0x1401 -> (MemoryUtil.memGetByte(at) & 0xFF) / 255.0;
            case 0x1403 -> (MemoryUtil.memGetShort(at) & 0xFFFF) / 65535.0;
            case 0x1405 -> (MemoryUtil.memGetInt(at) & 0xFFFFFFFFL) / 4294967295.0;
            case 0x1400 -> MemoryUtil.memGetByte(at) / 127.0;
            case 0x1402 -> MemoryUtil.memGetShort(at) / 32767.0;
            case 0x1404 -> MemoryUtil.memGetInt(at) / 2147483647.0;
            case 0x140B -> Float.float16ToFloat(MemoryUtil.memGetShort(at));
            default -> MemoryUtil.memGetFloat(at);
         };
         value = Math.clamp(value, 0.0, 1.0);
         if (texel == 2) {
            out.putShort(i * 2, (short)Math.round(value * 65535.0));
         } else {
            out.putFloat(i * 4, (float)value);
         }
      }

      return out;
   }

   private static void fillOne(long address, int bytes, int type) {
      switch (type) {
         case 0x1406 -> MemoryUtil.memPutFloat(address, 1.0F);
         case 0x140B -> MemoryUtil.memPutShort(address, (short)0x3C00);
         default -> {
            for (int b = 0; b < bytes; b++) {
               MemoryUtil.memPutByte(address + b, (byte)(type == 0x1401 || type == 0x1403 || type == 0x1405 ? 0xFF : (b == bytes - 1 ? 0x7F : 0xFF)));
            }
         }
      }
   }

   public void generateMipmaps() {
      if (this.image == 0L || this.levels < 2 || this.samples > 1) {
         return;
      }

      boolean threeD = this.target == GL_TEXTURE_3D;
      boolean oneD = this.target == GL_TEXTURE_1D || this.target == GL_TEXTURE_1D_ARRAY;
      int filter = kindOf(this.vkFormat) == 'f' && this.aspect() == VK_IMAGE_ASPECT_COLOR_BIT ? VK_FILTER_LINEAR : VK_FILTER_NEAREST;
      try (MemoryStack stack = MemoryStack.stackPush()) {
         VkCommandBuffer cmd = this.host().begin(stack);
         this.barrier(stack, cmd, this.layout(), VK_IMAGE_LAYOUT_GENERAL);
         int w = this.width;
         int h = oneD ? 1 : this.height;
         int d = threeD ? this.depth : 1;
         for (int level = 1; level < this.levels; level++) {
            int nw = Math.max(1, w / 2);
            int nh = Math.max(1, h / 2);
            int nd = Math.max(1, d / 2);
            VkImageBlit.Buffer blit = VkImageBlit.calloc(1, stack);
            blit.get(0).srcSubresource().aspectMask(this.aspect()).mipLevel(level - 1).baseArrayLayer(0).layerCount(this.layers);
            blit.get(0).srcOffsets(0).set(0, 0, 0);
            blit.get(0).srcOffsets(1).set(w, h, d);
            blit.get(0).dstSubresource().aspectMask(this.aspect()).mipLevel(level).baseArrayLayer(0).layerCount(this.layers);
            blit.get(0).dstOffsets(0).set(0, 0, 0);
            blit.get(0).dstOffsets(1).set(nw, nh, nd);
            vkCmdBlitImage(cmd, this.image, VK_IMAGE_LAYOUT_GENERAL, this.image, VK_IMAGE_LAYOUT_GENERAL, blit, filter);
            VkMemoryBarrier.Buffer memory = VkMemoryBarrier.calloc(1, stack).sType$Default()
               .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, memory, null, null);
            w = nw;
            h = nh;
            d = nd;
         }

         this.barrier(stack, cmd, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
         this.host().submit(stack, cmd, 0L, 0L);
      }
   }

   protected int aspect() {
      return this.vkFormat == VK_FORMAT_D16_UNORM || this.vkFormat == VK_FORMAT_D32_SFLOAT ? VK_IMAGE_ASPECT_DEPTH_BIT : VK_IMAGE_ASPECT_COLOR_BIT;
   }

   protected void transitionAll(int layout) {
      try (MemoryStack stack = MemoryStack.stackPush()) {
         VkCommandBuffer cmd = this.host().begin(stack);
         this.barrier(stack, cmd, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
         org.lwjgl.vulkan.VkImageSubresourceRange.Buffer range = org.lwjgl.vulkan.VkImageSubresourceRange.calloc(1, stack)
            .aspectMask(this.aspect()).baseMipLevel(0).levelCount(VK_REMAINING_MIP_LEVELS).baseArrayLayer(0).layerCount(VK_REMAINING_ARRAY_LAYERS);
         if (this.aspect() == VK_IMAGE_ASPECT_COLOR_BIT) {
            vkCmdClearColorImage(cmd, this.image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, org.lwjgl.vulkan.VkClearColorValue.calloc(stack), range);
         } else {
            vkCmdClearDepthStencilImage(cmd, this.image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, org.lwjgl.vulkan.VkClearDepthStencilValue.calloc(stack), range);
         }
         this.barrier(stack, cmd, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, layout);
         this.host().submit(stack, cmd, 0L, 0L);
      }
   }

   protected void barrier(MemoryStack stack, VkCommandBuffer cmd, int from, int to) {
      VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack).sType$Default().oldLayout(from).newLayout(to)
         .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).image(this.image)
         .srcAccessMask(VK_ACCESS_MEMORY_WRITE_BIT).dstAccessMask(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT);
      barrier.subresourceRange().aspectMask(this.aspect()).baseMipLevel(0).levelCount(VK_REMAINING_MIP_LEVELS).baseArrayLayer(0)
         .layerCount(VK_REMAINING_ARRAY_LAYERS);
      vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, null, null, barrier);
      this.setLayout(to);
   }

   private final java.util.Map<Long, Long> layerViews = new java.util.HashMap<>();

   public long layerView(int level, int layer) {
      if (this.image == 0L) {
         return 0L;
      }

      int clampedLevel = Math.max(0, Math.min(level, this.levels - 1));
      int clampedLayer = Math.max(0, Math.min(layer, (this.target == GL_TEXTURE_3D ? Math.max(1, this.depth >> clampedLevel) : this.layers) - 1));
      long key = (long)clampedLevel << 32 | clampedLayer;
      Long cached = this.layerViews.get(key);
      if (cached != null) {
         return cached;
      }

      try (MemoryStack stack = MemoryStack.stackPush()) {
         int viewType = this.target == GL_TEXTURE_1D || this.target == GL_TEXTURE_1D_ARRAY ? VK_IMAGE_VIEW_TYPE_1D : VK_IMAGE_VIEW_TYPE_2D;
         VkImageViewCreateInfo info = VkImageViewCreateInfo.calloc(stack).sType$Default().image(this.image).viewType(viewType).format(this.vkFormat);
         info.subresourceRange().aspectMask(this.aspect()).baseMipLevel(clampedLevel).levelCount(1).baseArrayLayer(clampedLayer).layerCount(1);
         LongBuffer pView = stack.mallocLong(1);
         int result = vkCreateImageView(this.host().device(), info, null, pView);
         if (result != VK_SUCCESS) {
            throw new IllegalStateException("could not create a layer view: " + result);
         }
         this.layerViews.put(key, pView.get(0));
         return pView.get(0);
      }
   }

   public static final int LAYERED = Integer.MIN_VALUE;

   public int layerCount(int level) {
      return this.target == GL_TEXTURE_3D ? Math.max(1, this.depth >> Math.max(0, level)) : this.layers;
   }

   public long layeredView(int level) {
      if (this.image == 0L) {
         return 0L;
      }

      int clampedLevel = Math.max(0, Math.min(level, this.levels - 1));
      long key = (long)clampedLevel << 32 | 0xFFFFFFFFL;
      Long cached = this.layerViews.get(key);
      if (cached != null) {
         return cached;
      }

      try (MemoryStack stack = MemoryStack.stackPush()) {
         int viewType = this.target == GL_TEXTURE_1D || this.target == GL_TEXTURE_1D_ARRAY ? VK_IMAGE_VIEW_TYPE_1D_ARRAY : VK_IMAGE_VIEW_TYPE_2D_ARRAY;
         VkImageViewCreateInfo info = VkImageViewCreateInfo.calloc(stack).sType$Default().image(this.image).viewType(viewType).format(this.vkFormat);
         info.subresourceRange().aspectMask(this.aspect()).baseMipLevel(clampedLevel).levelCount(1).baseArrayLayer(0).layerCount(this.layerCount(clampedLevel));
         LongBuffer pView = stack.mallocLong(1);
         int result = vkCreateImageView(this.host().device(), info, null, pView);
         if (result != VK_SUCCESS) {
            throw new IllegalStateException("could not create a layered view: " + result);
         }
         this.layerViews.put(key, pView.get(0));
         return pView.get(0);
      }
   }

   public int samples() {
      return this.samples;
   }

   public int levelWidth(int level) {
      return Math.max(1, this.width >> Math.max(0, level));
   }

   public int levelHeight(int level) {
      return this.target == GL_TEXTURE_1D || this.target == GL_TEXTURE_1D_ARRAY ? 1 : Math.max(1, this.height >> Math.max(0, level));
   }

   public boolean isDepth() {
      return this.aspect() != VK_IMAGE_ASPECT_COLOR_BIT;
   }

   protected void freeBufferView() {
      if (this.bufferView != 0L) {
         long view = this.bufferView;
         VkDevice device = this.host().device();
         this.host().defer(() -> vkDestroyBufferView(device, view, null));
         this.bufferView = 0L;
      }
   }

   protected void free() {
      this.freeBufferView();
      if (this.image != 0L) {
         long image = this.image;
         long allocation = this.allocation;
         long view = this.view;
         long[] layers = this.layerViews.values().stream().mapToLong(Long::longValue).toArray();
         this.layerViews.clear();
         VkDevice device = this.host().device();
         long allocator = this.host().allocator();
         this.host().defer(() -> {
            for (long layer : layers) {
               vkDestroyImageView(device, layer, null);
            }
            vkDestroyImageView(device, view, null);
            Vma.vmaDestroyImage(allocator, image, allocation);
         });
         this.image = 0L;
         this.view = 0L;
         this.onFreed();
      }
   }

   public void ensureLayout(int layout) {
      if (this.image == 0L || this.layout() == layout) {
         return;
      }

      try (MemoryStack stack = MemoryStack.stackPush()) {
         VkCommandBuffer cmd = this.host().begin(stack);
         this.barrier(stack, cmd, this.layout(), layout);
         this.host().submit(stack, cmd, 0L, 0L);
      }
   }

   public int format() {
      return this.vkFormat;
   }

   public long imageView() {
      return this.view;
   }

   public long bufferView() {
      return this.bufferView;
   }

   public long image() {
      return this.image;
   }

   public int usage() {
      return this.usage;
   }

   public int width() {
      return this.width;
   }

   public int height() {
      return this.height;
   }

   public int depth() {
      return this.depth;
   }

   public int layers() {
      return this.layers;
   }

   public int levels() {
      return this.levels;
   }
}
