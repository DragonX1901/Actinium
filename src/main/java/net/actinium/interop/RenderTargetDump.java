package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.vulkan.VK10.*;

final class RenderTargetDump {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/TargetDump");
    private static final boolean ENABLED = Boolean.getBoolean("actinium.dumpTargets");
    private static int frames;

    private record Pending(ActiniumGLState.GLTexture texture, long buffer, long allocation, int width, int height) {
    }

    private RenderTargetDump() {
    }

    static boolean due() {
        if (!ENABLED || ++frames % 30 != 0) {
            return false;
        }
        File trigger = new File("actinium-dumps/trigger");
        return trigger.exists() && trigger.delete();
    }

    static void dump(VulkanBackend ctx, VkCommandBuffer cmd, Iterable<ActiniumGLState.GLTexture> textures) {
        List<Pending> pending = new ArrayList<>();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            for (ActiniumGLState.GLTexture texture : textures) {
                int bytes = bytesPerPixel(texture.internalFormat);
                if (!texture.storageGeneral || texture.borrowed || texture.vkImage == VK_NULL_HANDLE || bytes == 0 || texture.width < 16) {
                    continue;
                }
                long size = (long) texture.width * texture.height * bytes;
                VkBufferCreateInfo info = VkBufferCreateInfo.calloc(stack).sType$Default().size(size)
                        .usage(VK_BUFFER_USAGE_TRANSFER_DST_BIT).sharingMode(VK_SHARING_MODE_EXCLUSIVE);
                VmaAllocationCreateInfo alloc = VmaAllocationCreateInfo.calloc(stack).usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_HOST)
                        .flags(Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_RANDOM_BIT);
                LongBuffer pBuffer = stack.mallocLong(1);
                PointerBuffer pAllocation = stack.mallocPointer(1);
                if (Vma.vmaCreateBuffer(ctx.allocator(), info, alloc, pBuffer, pAllocation, null) != VK_SUCCESS) {
                    continue;
                }
                VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack);
                region.imageSubresource().aspectMask(TextureUploader.aspect(texture.internalFormat) & VK_IMAGE_ASPECT_DEPTH_BIT);
                if (region.imageSubresource().aspectMask() == 0) {
                    region.imageSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT);
                }
                region.imageSubresource().mipLevel(0).baseArrayLayer(0).layerCount(1);
                region.imageExtent().set(texture.width, texture.height, 1);
                vkCmdCopyImageToBuffer(cmd, texture.vkImage, VK_IMAGE_LAYOUT_GENERAL, pBuffer.get(0), region);
                pending.add(new Pending(texture, pBuffer.get(0), pAllocation.get(0), texture.width, texture.height));
            }
        }
        ActiniumTranslator.get().flushForReadback();
        File dir = new File("actinium-dumps/targets");
        dir.mkdirs();
        for (Pending p : pending) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                PointerBuffer mapped = stack.mallocPointer(1);
                Vma.vmaMapMemory(ctx.allocator(), p.allocation(), mapped);
                Vma.vmaInvalidateAllocation(ctx.allocator(), p.allocation(), 0, VK_WHOLE_SIZE);
                byte[] raw = new byte[p.width() * p.height() * bytesPerPixel(p.texture().internalFormat)];
                MemoryUtil.memByteBuffer(mapped.get(0), raw.length).get(raw);
                java.nio.file.Files.write(new File(dir, "tex" + p.texture().name + "_fmt" + p.texture().internalFormat
                        + "_" + p.width() + "x" + p.height() + ".raw").toPath(), raw);
                BufferedImage image = toImage(mapped.get(0), p.width(), p.height(), p.texture().internalFormat);
                Vma.vmaUnmapMemory(ctx.allocator(), p.allocation());
                if (image != null) {
                    File file = new File(dir, "tex" + p.texture().name + "_fmt" + p.texture().internalFormat + ".png");
                    javax.imageio.ImageIO.write(image, "png", file);
                }
            } catch (Exception e) {
                LOGGER.warn("Could not dump texture {}", p.texture().name, e);
            } finally {
                Vma.vmaDestroyBuffer(ctx.allocator(), p.buffer(), p.allocation());
            }
        }
        LOGGER.info("Dumped {} render target(s) to {}", pending.size(), dir.getAbsolutePath());
    }

    private static int bytesPerPixel(int format) {
        return switch (format) {
            case VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_R8G8B8A8_SRGB, VK_FORMAT_B8G8R8A8_UNORM, VK_FORMAT_D32_SFLOAT, VK_FORMAT_R32_SFLOAT,
                 VK_FORMAT_A2B10G10R10_UNORM_PACK32, VK_FORMAT_B10G11R11_UFLOAT_PACK32, VK_FORMAT_R16G16_SFLOAT -> 4;
            case VK_FORMAT_R16G16B16A16_SFLOAT, VK_FORMAT_R32G32_SFLOAT -> 8;
            case VK_FORMAT_R32G32B32A32_SFLOAT -> 16;
            case VK_FORMAT_R8_UNORM -> 1;
            case VK_FORMAT_R8G8_UNORM, VK_FORMAT_R16_SFLOAT -> 2;
            default -> 0;
        };
    }

    private static int clamp(float value) {
        return Math.max(0, Math.min(255, Math.round(value * 255f)));
    }

    private static float half(short bits) {
        return Float.float16ToFloat(bits);
    }

    private static BufferedImage toImage(long address, int width, int height, int format) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        int bytes = bytesPerPixel(format);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                long p = address + ((long) y * width + x) * bytes;
                float r;
                float g;
                float b;
                switch (format) {
                    case VK_FORMAT_D32_SFLOAT, VK_FORMAT_R32_SFLOAT -> {
                        float d = MemoryUtil.memGetFloat(p);
                        float v = format == VK_FORMAT_D32_SFLOAT ? (float) Math.pow(d, 64) : d;
                        r = g = b = v;
                    }
                    case VK_FORMAT_R16G16B16A16_SFLOAT -> {
                        r = half(MemoryUtil.memGetShort(p));
                        g = half(MemoryUtil.memGetShort(p + 2));
                        b = half(MemoryUtil.memGetShort(p + 4));
                    }
                    case VK_FORMAT_R16G16_SFLOAT -> {
                        r = half(MemoryUtil.memGetShort(p));
                        g = half(MemoryUtil.memGetShort(p + 2));
                        b = 0;
                    }
                    case VK_FORMAT_R32G32B32A32_SFLOAT -> {
                        r = MemoryUtil.memGetFloat(p);
                        g = MemoryUtil.memGetFloat(p + 4);
                        b = MemoryUtil.memGetFloat(p + 8);
                    }
                    case VK_FORMAT_R32G32_SFLOAT -> {
                        r = MemoryUtil.memGetFloat(p);
                        g = MemoryUtil.memGetFloat(p + 4);
                        b = 0;
                    }
                    case VK_FORMAT_R8_UNORM -> r = g = b = (MemoryUtil.memGetByte(p) & 0xFF) / 255f;
                    case VK_FORMAT_R8G8_UNORM -> {
                        r = (MemoryUtil.memGetByte(p) & 0xFF) / 255f;
                        g = (MemoryUtil.memGetByte(p + 1) & 0xFF) / 255f;
                        b = 0;
                    }
                    case VK_FORMAT_R16_SFLOAT -> r = g = b = half(MemoryUtil.memGetShort(p));
                    case VK_FORMAT_B10G11R11_UFLOAT_PACK32, VK_FORMAT_A2B10G10R10_UNORM_PACK32 -> {
                        int v = MemoryUtil.memGetInt(p);
                        r = (v & 0x3FF) / 1023f;
                        g = ((v >>> 10) & 0x3FF) / 1023f;
                        b = ((v >>> 20) & 0x3FF) / 1023f;
                    }
                    default -> {
                        r = (MemoryUtil.memGetByte(p) & 0xFF) / 255f;
                        g = (MemoryUtil.memGetByte(p + 1) & 0xFF) / 255f;
                        b = (MemoryUtil.memGetByte(p + 2) & 0xFF) / 255f;
                    }
                }
                image.setRGB(x, height - 1 - y, clamp(r) << 16 | clamp(g) << 8 | clamp(b));
            }
        }
        return image;
    }
}
