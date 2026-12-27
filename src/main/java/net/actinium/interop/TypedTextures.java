package net.actinium.interop;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;
import net.actinium.backend.VulkanBackend;
import net.vulkanmod.gl.TypedImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkSamplerCreateInfo;

import static org.lwjgl.vulkan.VK10.*;

final class TypedTextures {
    private static final int UNITS = 32;
    private static final int GL_TEXTURE_CUBE_MAP_POSITIVE_X = 0x8515;
    private static final Int2ObjectOpenHashMap<Texture> TEXTURES = new Int2ObjectOpenHashMap<>();
    private static final Int2ObjectOpenHashMap<int[]> BOUND = new Int2ObjectOpenHashMap<>();
    private static final Int2ObjectOpenHashMap<Texture> DUMMIES = new Int2ObjectOpenHashMap<>();
    private static final Map<Integer, Long> SAMPLERS = new HashMap<>();
    private static final Host HOST = new Host();
    private static ActiniumGLState.GLBuffer dummyTexels;
    private static Texture subject;

    private TypedTextures() {
    }

    static final class Texture extends TypedImage {
        final int id;
        boolean linear = true;
        boolean mipmapped;
        boolean clamp;
        boolean general;
        long usedEpoch = -1L;
        private ActiniumGLState.GLBuffer texels;
        private long viewedBuffer;
        private int texelFormat;
        private long texelOffset;
        private long texelSize;

        Texture(int id, int target) {
            super(target);
            this.id = id;
        }

        @Override
        protected TypedImage.Host host() {
            return HOST;
        }

        @Override
        public void upload(int level, int x, int y, int z, int width, int height, int depth, int format, int type, ByteBuffer pixels) {
            subject = this;
            try {
                super.upload(level, x, y, z, width, height, depth, format, type, pixels);
                if (this.general) {
                    this.ensureLayout(VK_IMAGE_LAYOUT_GENERAL);
                }
            } finally {
                subject = null;
            }
        }

        @Override
        public void generateMipmaps() {
            subject = this;
            try {
                super.generateMipmaps();
                if (this.general) {
                    this.ensureLayout(VK_IMAGE_LAYOUT_GENERAL);
                }
            } finally {
                subject = null;
            }
        }

        void attachTexels(int internalFormat, ActiniumGLState.GLBuffer buffer, long offset, long size) {
            this.texels = buffer;
            this.texelFormat = internalFormat;
            this.texelOffset = offset;
            this.texelSize = size;
            this.viewTexels();
        }

        void useTexels() {
            if (this.texels == null) {
                return;
            }
            if (this.viewedBuffer != this.texels.vkBuffer) {
                this.viewTexels();
            }
            this.texels.markUsed();
        }

        private void viewTexels() {
            this.viewedBuffer = this.texels != null ? this.texels.vkBuffer : 0L;
            this.texelBuffer(this.texelFormat, this.viewedBuffer, this.texels != null ? this.texels.size : 0L, this.texelOffset, this.texelSize);
        }

        long sampler() {
            boolean integer = kindOf(this.vkFormat) != 'f';
            boolean filter = this.linear && !integer;
            int maxLod = this.mipmapped ? this.levels - 1 : 0;
            int key = (filter ? 1 : 0) | (this.clamp ? 2 : 0) | (maxLod << 2);
            return SAMPLERS.computeIfAbsent(key, k -> createSampler(filter, this.clamp, maxLod));
        }

        void parameter(int name, int value) {
            switch (name) {
                case 0x2801 -> {
                    this.linear = value == 0x2601 || value == 0x2703 || value == 0x2701;
                    this.mipmapped = value >= 0x2700 && value <= 0x2703;
                }
                case 0x2800 -> this.linear = value == 0x2601;
                case 0x2802, 0x2803, 0x8072 -> this.clamp = value == 0x812F || value == 0x812D;
                default -> {
                }
            }
        }

        boolean oneDimensional() {
            return this.target == GL_TEXTURE_1D || this.target == GL_TEXTURE_1D_ARRAY;
        }

        void prepareTransfer(boolean inFrame) {
            if (inFrame) {
                this.usedEpoch = TransferQueue.epoch();
            }
            subject = this;
            try {
                this.general = true;
                this.ensureLayout(VK_IMAGE_LAYOUT_GENERAL);
            } finally {
                subject = null;
            }
        }

        private final Map<Long, Integer> attachments = new HashMap<>();

        int attachmentTexture(int level, int layer) {
            if (this.image() == 0L) {
                return 0;
            }
            long key = (long) level << 32 | (layer & 0xFFFFFFFFL);
            Integer existing = this.attachments.get(key);
            ActiniumGLState state = ActiniumGLState.get();
            if (existing != null && state.texture(existing) != null) {
                return existing;
            }
            int name = state.genTexture();
            ActiniumGLState.GLTexture texture = state.texture(name);
            texture.borrowed = true;
            texture.owner = this;
            texture.vkImage = this.image();
            boolean layered = layer == TypedImage.LAYERED;
            texture.vkImageView = layered ? this.layeredView(level) : this.layerView(level, layer);
            texture.samples = this.samples();
            texture.layers = layered ? this.layerCount(Math.max(0, Math.min(level, this.levels() - 1))) : 1;
            texture.width = this.levelWidth(level);
            texture.height = this.levelHeight(level);
            texture.internalFormat = this.format();
            texture.baseLevel = Math.max(0, Math.min(level, this.levels() - 1));
            texture.volume = this.target == GL_TEXTURE_3D;
            texture.baseLayer = layered || texture.volume ? 0 : layer;
            texture.slice = layered || !texture.volume ? 0 : layer;
            this.general = true;
            this.ensureLayout(VK_IMAGE_LAYOUT_GENERAL);
            texture.currentLayout = VK_IMAGE_LAYOUT_GENERAL;
            texture.storageGeneral = true;
            this.attachments.put(key, name);
            return name;
        }

        @Override
        protected void onFreed() {
            ActiniumGLState state = ActiniumGLState.get();
            for (int name : this.attachments.values()) {
                ActiniumGLState.GLTexture texture = state.deleteTexture(name);
                if (texture != null) {
                    FramebufferCache.forgetView(texture.vkImageView);
                }
            }
            this.attachments.clear();
            this.usedEpoch = -1L;
        }

        void release() {
            this.free();
        }
    }

    private static long createSampler(boolean linear, boolean clamp, int maxLod) {
        VulkanBackend ctx = VulkanBackend.require();
        int address = clamp ? VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE : VK_SAMPLER_ADDRESS_MODE_REPEAT;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSamplerCreateInfo info = VkSamplerCreateInfo.calloc(stack).sType$Default()
                    .magFilter(linear ? VK_FILTER_LINEAR : VK_FILTER_NEAREST)
                    .minFilter(linear ? VK_FILTER_LINEAR : VK_FILTER_NEAREST)
                    .mipmapMode(linear ? VK_SAMPLER_MIPMAP_MODE_LINEAR : VK_SAMPLER_MIPMAP_MODE_NEAREST)
                    .addressModeU(address).addressModeV(address).addressModeW(address)
                    .maxAnisotropy(1.0f).minLod(0.0f).maxLod(maxLod)
                    .borderColor(VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK);
            LongBuffer pSampler = stack.mallocLong(1);
            vkCreateSampler(ctx.device(), info, null, pSampler);
            return pSampler.get(0);
        }
    }

    static void destroy(VulkanBackend ctx) {
        for (long sampler : SAMPLERS.values()) {
            vkDestroySampler(ctx.device(), sampler, null);
        }
        SAMPLERS.clear();
    }

    private static int activeUnit() {
        return ActiniumGLState.get().activeTextureUnit();
    }

    static boolean handles(int target) {
        return TypedImage.isTyped(target) || TypedImage.isCubeFace(target);
    }

    static boolean isInteger(int internalFormat) {
        return TypedImage.kindOf(TypedImage.vulkanFormat(internalFormat)) != 'f';
    }

    static void bind(int target, int id) {
        int unit = activeUnit();
        int[] slots = BOUND.computeIfAbsent(target, t -> new int[UNITS]);
        if (unit >= 0 && unit < UNITS) {
            slots[unit] = id;
        }
        if (id != 0 && TypedImage.isTyped(target)) {
            ensure(target, id);
        }
    }

    static Texture ensure(int target, int id) {
        Texture texture = TEXTURES.get(id);
        if (texture == null || texture.target != target && texture.image() == 0L && texture.bufferView() == 0L) {
            if (texture != null) {
                texture.release();
            }
            texture = new Texture(id, target);
            TEXTURES.put(id, texture);
        }
        return texture;
    }

    static void delete(int id) {
        Texture texture = TEXTURES.remove(id);
        if (texture != null) {
            texture.release();
        }
    }

    static Texture bound(int target) {
        return bound(TypedImage.isCubeFace(target) ? TypedImage.GL_TEXTURE_CUBE_MAP : target, activeUnit());
    }

    static Texture bound(int target, int unit) {
        if (target == TypedImage.GL_TEXTURE_2D) {
            int id = unit >= 0 && unit < UNITS ? ActiniumGLState.get().boundTexture(unit) : 0;
            return id != 0 ? TEXTURES.get(id) : null;
        }
        int[] slots = BOUND.get(target);
        if (slots == null || unit < 0 || unit >= UNITS || slots[unit] == 0) {
            return null;
        }
        return TEXTURES.get(slots[unit]);
    }

    static Texture sampled(int target, int unit, char kind) {
        Texture texture = bound(target, unit);
        if (texture != null && texture.target == target && texture.imageView() != 0L && TypedImage.kindOf(texture.format()) == kind) {
            texture.ensureLayout(texture.general ? VK_IMAGE_LAYOUT_GENERAL : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            texture.usedEpoch = TransferQueue.epoch();
            return texture;
        }
        Texture dummy = dummy(target, kind);
        dummy.ensureLayout(dummy.general ? VK_IMAGE_LAYOUT_GENERAL : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        return dummy;
    }

    static long texelView(int unit, char kind) {
        Texture texture = bound(TypedImage.GL_TEXTURE_BUFFER, unit);
        if (texture != null) {
            texture.useTexels();
        }
        if (texture != null && texture.bufferView() != 0L && TypedImage.kindOf(texture.format()) == kind) {
            return texture.bufferView();
        }
        return dummy(TypedImage.GL_TEXTURE_BUFFER, kind).bufferView();
    }

    static Texture storage(int id, int target, char kind) {
        Texture texture = id != 0 ? TEXTURES.get(id) : null;
        if (texture == null || texture.target != target || texture.imageView() == 0L || TypedImage.kindOf(texture.format()) != kind
                || (texture.usage() & VK_IMAGE_USAGE_STORAGE_BIT) == 0) {
            texture = dummy(target, kind);
        }
        texture.general = true;
        texture.ensureLayout(VK_IMAGE_LAYOUT_GENERAL);
        texture.usedEpoch = TransferQueue.epoch();
        return texture;
    }

    static long storageTexelView(int id, char kind) {
        Texture texture = id != 0 ? TEXTURES.get(id) : null;
        if (texture != null) {
            texture.useTexels();
        }
        if (texture != null && texture.target == TypedImage.GL_TEXTURE_BUFFER && texture.bufferView() != 0L
                && TypedImage.kindOf(texture.format()) == kind) {
            return texture.bufferView();
        }
        return dummy(TypedImage.GL_TEXTURE_BUFFER, kind).bufferView();
    }

    private static Texture dummy(int target, char kind) {
        int key = target * 4 + kind;
        Texture dummy = DUMMIES.get(key);
        if (dummy == null) {
            dummy = new Texture(-1, target);
            int format = switch (kind) {
                case 'i' -> 0x8D8E;
                case 'u' -> 0x8D7C;
                default -> 0x8058;
            };
            if (target == TypedImage.GL_TEXTURE_BUFFER) {
                VulkanBackend ctx = VulkanBackend.require();
                if (dummyTexels == null) {
                    dummyTexels = new ActiniumGLState.GLBuffer(-2);
                    ByteBuffer zeros = MemoryUtil.memCalloc(256);
                    try {
                        BufferUploader.upload(ctx, dummyTexels, zeros, false);
                    } finally {
                        MemoryUtil.memFree(zeros);
                    }
                }
                dummy.texelBuffer(format, dummyTexels.vkBuffer, dummyTexels.size, 0, 0);
            } else {
                int layers = target == TypedImage.GL_TEXTURE_CUBE_MAP || target == TypedImage.GL_TEXTURE_CUBE_MAP_ARRAY ? 6 : 1;
                boolean multisampled = target == TypedImage.GL_TEXTURE_2D_MULTISAMPLE || target == TypedImage.GL_TEXTURE_2D_MULTISAMPLE_ARRAY;
                dummy.allocate(TypedImage.vulkanFormat(format), 1, 1, 1, layers, 1, multisampled ? 4 : 1);
            }
            DUMMIES.put(key, dummy);
        }
        return dummy;
    }

    static Texture integer2D(int internalFormat) {
        int id = ActiniumGLState.get().boundTexture(activeUnit());
        if (id == 0 || !isInteger(internalFormat)) {
            return null;
        }
        return ensure(TypedImage.GL_TEXTURE_2D, id);
    }

    static Texture existing2D() {
        int id = ActiniumGLState.get().boundTexture(activeUnit());
        Texture texture = id != 0 ? TEXTURES.get(id) : null;
        return texture != null && texture.target == TypedImage.GL_TEXTURE_2D ? texture : null;
    }

    static Texture find(int id) {
        Texture texture = TEXTURES.get(id);
        return texture == null || texture.image() == 0L ? null : texture;
    }

    static Texture specified(int target) {
        Texture texture = handles(target) ? bound(target) : existing2D();
        return texture == null || texture.image() == 0L ? null : texture;
    }

    static int faceOf(int target) {
        return TypedImage.isCubeFace(target) ? target - GL_TEXTURE_CUBE_MAP_POSITIVE_X : 0;
    }

    static int attachment(int textureTarget, int texture, int level, int layer) {
        Texture typed = texture != 0 ? TEXTURES.get(texture) : null;
        if (typed == null || typed.image() == 0L) {
            return -1;
        }
        int resolved = layer >= 0 || layer == TypedImage.LAYERED ? layer
                : TypedImage.isCubeFace(textureTarget) ? textureTarget - GL_TEXTURE_CUBE_MAP_POSITIVE_X : 0;
        return typed.attachmentTexture(level, resolved);
    }

    static void texImage1D(int target, int level, int internalFormat, int width, int format, int type, long pixels) {
        Texture texture = bound(target);
        if (texture != null) {
            texture.specify(level, internalFormat, width, 1, 1, 1);
            upload(texture, level, 0, 0, 0, width, 1, 1, format, type, pixels);
        }
    }

    static void texSubImage1D(int target, int level, int x, int width, int format, int type, long pixels) {
        Texture texture = bound(target);
        if (texture != null) {
            upload(texture, level, x, 0, 0, width, 1, 1, format, type, pixels);
        }
    }

    static void texImage2D(Texture texture, int target, int level, int internalFormat, int width, int height, int format, int type, long pixels) {
        if (TypedImage.isCubeFace(target)) {
            texture.specify(level, internalFormat, width, height, 1, 6);
            upload(texture, level, 0, 0, target - GL_TEXTURE_CUBE_MAP_POSITIVE_X, width, height, 1, format, type, pixels);
        } else if (target == TypedImage.GL_TEXTURE_1D_ARRAY) {
            texture.specify(level, internalFormat, width, 1, 1, height);
            upload(texture, level, 0, 0, 0, width, height, 1, format, type, pixels);
        } else {
            texture.specify(level, internalFormat, width, height, 1, 1);
            upload(texture, level, 0, 0, 0, width, height, 1, format, type, pixels);
        }
    }

    static void texSubImage2D(Texture texture, int target, int level, int x, int y, int width, int height, int format, int type, long pixels) {
        int layer = TypedImage.isCubeFace(target) ? target - GL_TEXTURE_CUBE_MAP_POSITIVE_X : 0;
        upload(texture, level, x, y, layer, width, height, 1, format, type, pixels);
    }

    static void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int format, int type, long pixels) {
        Texture texture = bound(target);
        if (texture == null) {
            return;
        }
        if (target == TypedImage.GL_TEXTURE_3D) {
            texture.specify(level, internalFormat, width, height, depth, 1);
        } else {
            texture.specify(level, internalFormat, width, height, 1, depth);
        }
        upload(texture, level, 0, 0, 0, width, height, depth, format, type, pixels);
    }

    static void texSubImage3D(int target, int level, int x, int y, int z, int width, int height, int depth, int format, int type, long pixels) {
        Texture texture = bound(target);
        if (texture != null) {
            upload(texture, level, x, y, z, width, height, depth, format, type, pixels);
        }
    }

    static void texStorage(int target, int levels, int internalFormat, int width, int height, int depth) {
        Texture texture = bound(target);
        if (texture == null) {
            return;
        }
        switch (target) {
            case TypedImage.GL_TEXTURE_3D -> texture.storage(levels, internalFormat, width, height, depth, 1, 1);
            case TypedImage.GL_TEXTURE_CUBE_MAP -> texture.storage(levels, internalFormat, width, height, 1, 6, 1);
            case TypedImage.GL_TEXTURE_1D_ARRAY -> texture.storage(levels, internalFormat, width, 1, 1, height, 1);
            default -> texture.storage(levels, internalFormat, width, height, 1, depth, 1);
        }
    }

    static void texStorageMultisample(int target, int samples, int internalFormat, int width, int height, int depth) {
        Texture texture = bound(target);
        if (texture != null) {
            int count = 1;
            while (count < samples && count < 8) {
                count <<= 1;
            }
            texture.storage(1, internalFormat, width, height, 1, Math.max(1, depth), count);
        }
    }

    static void texBuffer(int internalFormat, int bufferName, long offset, long size) {
        Texture texture = bound(TypedImage.GL_TEXTURE_BUFFER);
        if (texture == null) {
            return;
        }
        texture.attachTexels(internalFormat, ActiniumGLState.get().buffer(bufferName), offset, size);
    }

    static boolean parameter(int target, int name, int value) {
        Texture texture = target == TypedImage.GL_TEXTURE_2D ? existing2D() : bound(target);
        if (texture == null) {
            return false;
        }
        texture.parameter(name, value);
        return true;
    }

    static void generateMipmap(int target) {
        Texture texture = target == TypedImage.GL_TEXTURE_2D ? existing2D() : bound(target);
        if (texture != null) {
            texture.generateMipmaps();
        }
    }

    private static void upload(Texture texture, int level, int x, int y, int z, int width, int height, int depth,
                               int format, int type, long pixels) {
        if (width <= 0 || height <= 0 || depth <= 0 || pixels == 0L) {
            return;
        }

        int pixel = GLPixelConverter.bytesPerPixel(format, type);
        int stride = GLPixelConverter.rowStride(width, format, type);
        int start = GLPixelConverter.startOffset(width, format, type);
        int row = width * pixel;
        ByteBuffer packed = MemoryUtil.memAlloc(row * height * depth);
        try {
            long dst = MemoryUtil.memAddress(packed);
            for (int slice = 0; slice < depth; slice++) {
                for (int r = 0; r < height; r++) {
                    MemoryUtil.memCopy(pixels + start + ((long) slice * height + r) * stride, dst + ((long) slice * height + r) * row, row);
                }
            }
            texture.upload(level, x, y, z, width, height, depth, format, type, packed);
        } finally {
            MemoryUtil.memFree(packed);
        }
    }

    private static final class Host implements TypedImage.Host {
        @Override
        public VkDevice device() {
            return VulkanBackend.require().device();
        }

        @Override
        public long allocator() {
            return VulkanBackend.require().allocator();
        }

        @Override
        public VkCommandBuffer begin(MemoryStack stack) {
            return TransferQueue.begin(VulkanBackend.require(), subject != null ? subject.usedEpoch : -1L);
        }

        @Override
        public void submit(MemoryStack stack, VkCommandBuffer cmd, long staging, long stagingAllocation) {
            TransferQueue.submitAndRetire(VulkanBackend.require(), cmd, staging, stagingAllocation);
        }

        @Override
        public void defer(Runnable destroy) {
            DeferredDestroy.run(destroy);
        }

        @Override
        public boolean storageFormat(int vkFormat) {
            return TextureUploader.storageSupported(VulkanBackend.require(), vkFormat);
        }

        @Override
        public boolean attachmentFormat(int vkFormat, boolean depth) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                org.lwjgl.vulkan.VkFormatProperties properties = org.lwjgl.vulkan.VkFormatProperties.calloc(stack);
                vkGetPhysicalDeviceFormatProperties(VulkanBackend.require().physicalDevice(), vkFormat, properties);
                int feature = depth ? VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT : VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT;
                return (properties.optimalTilingFeatures() & feature) != 0;
            }
        }
    }
}
