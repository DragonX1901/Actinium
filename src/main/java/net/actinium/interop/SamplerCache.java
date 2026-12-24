package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkSamplerCreateInfo;

import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.vulkan.VK10.*;

final class SamplerCache {
    private static final Map<LodKey, Long> CACHE = new HashMap<>();

    private SamplerCache() {
    }

    static void destroy(VulkanBackend ctx) {
        for (long sampler : CACHE.values()) {
            vkDestroySampler(ctx.device(), sampler, null);
        }
        CACHE.clear();
        for (long sampler : COMPARE.values()) {
            vkDestroySampler(ctx.device(), sampler, null);
        }
        COMPARE.clear();
    }

    private record LodKey(long base, float maxLod) {
    }

    private static float maxLod(int minFilter, ActiniumGLState.GLTexture image) {
        boolean mipmapped = minFilter >= 0x2700 && minFilter <= 0x2703;
        int top = mipmapped ? Math.min(image.maxLevel, Math.min(image.definedLevels, image.mipLevels) - 1) : 0;
        return top > 0 ? top : 0.25f;
    }

    static long forTexture(ActiniumGLState.GLTexture texture, ActiniumGLState.GLTexture image) {
        float maxLod = maxLod(texture.minFilter, image);
        if (texture.vkSampler != VK_NULL_HANDLE && texture.samplerLod == maxLod) {
            return texture.vkSampler;
        }
        texture.samplerLod = maxLod;
        LodKey key = new LodKey(key(texture), maxLod);
        Long existing = CACHE.get(key);
        if (existing != null) {
            texture.vkSampler = existing;
            return existing;
        }

        VulkanBackend ctx = VulkanBackend.require();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSamplerCreateInfo info = VkSamplerCreateInfo.calloc(stack)
                    .sType$Default()
                    .magFilter(filter(texture.magFilter))
                    .minFilter(filter(texture.minFilter))
                    .mipmapMode(maxLod < 1.0f ? VK_SAMPLER_MIPMAP_MODE_NEAREST : mipmapMode(texture.minFilter))
                    .addressModeU(addressMode(texture.wrapS))
                    .addressModeV(addressMode(texture.wrapT))
                    .addressModeW(addressMode(texture.wrapR))
                    .anisotropyEnable(false)
                    .maxAnisotropy(1.0f)
                    .compareEnable(false)
                    .minLod(0.0f)
                    .maxLod(maxLod)
                    .borderColor(texture.border)
                    .unnormalizedCoordinates(false);

            LongBuffer pSampler = stack.mallocLong(1);
            vkCreateSampler(ctx.device(), info, null, pSampler);
            long sampler = pSampler.get(0);
            CACHE.put(key, sampler);
            texture.vkSampler = sampler;
            return sampler;
        }
    }

    private static final Map<Long, Long> COMPARE = new HashMap<>();

    static long comparingFor(ActiniumGLState.GLTexture texture) {
        long key = key(texture);
        Long existing = COMPARE.get(key);
        if (existing != null) {
            return existing;
        }
        VulkanBackend ctx = VulkanBackend.require();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSamplerCreateInfo info = VkSamplerCreateInfo.calloc(stack)
                    .sType$Default()
                    .magFilter(filter(texture.magFilter))
                    .minFilter(filter(texture.minFilter))
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                    .addressModeU(addressMode(texture.wrapS))
                    .addressModeV(addressMode(texture.wrapT))
                    .addressModeW(addressMode(texture.wrapR))
                    .maxAnisotropy(1.0f)
                    .compareEnable(true)
                    .compareOp(VK_COMPARE_OP_LESS_OR_EQUAL)
                    .minLod(0.0f)
                    .maxLod(0.25f)
                    .borderColor(texture.border);
            LongBuffer pSampler = stack.mallocLong(1);
            vkCreateSampler(ctx.device(), info, null, pSampler);
            COMPARE.put(key, pSampler.get(0));
            return pSampler.get(0);
        }
    }

    private static long key(ActiniumGLState.GLTexture t) {
        return ((long) t.minFilter << 48) ^ ((long) t.magFilter << 32) ^ ((long) t.wrapS << 16) ^ t.wrapT
                ^ ((long) t.wrapR << 24) ^ ((long) t.border << 56);
    }

    private static int filter(int glFilter) {
        return switch (glFilter) {
            case GLConstants.GL_LINEAR,
                 GLConstants.GL_LINEAR_MIPMAP_NEAREST,
                 GLConstants.GL_LINEAR_MIPMAP_LINEAR -> VK_FILTER_LINEAR;
            default -> VK_FILTER_NEAREST;
        };
    }

    private static int mipmapMode(int glMinFilter) {
        return switch (glMinFilter) {
            case GLConstants.GL_NEAREST_MIPMAP_LINEAR,
                 GLConstants.GL_LINEAR_MIPMAP_LINEAR -> VK_SAMPLER_MIPMAP_MODE_LINEAR;
            default -> VK_SAMPLER_MIPMAP_MODE_NEAREST;
        };
    }

    private static int addressMode(int glWrap) {
        return switch (glWrap) {
            case GLConstants.GL_CLAMP_TO_EDGE, 0x2900 -> VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
            case 0x812D -> VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER;
            case GLConstants.GL_MIRRORED_REPEAT -> VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT;
            default -> VK_SAMPLER_ADDRESS_MODE_REPEAT;
        };
    }
}
