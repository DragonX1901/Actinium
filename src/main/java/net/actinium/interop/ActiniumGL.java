package net.actinium.interop;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.concurrent.atomic.AtomicLong;

public final class ActiniumGL {
    private static final int GL_INVALID_VALUE = 0x0501;
    private static final int GL_INVALID_OPERATION = 0x0502;
    private static int error;
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/GL");

    private static final int MAP_READ = 0x1;
    private static final int MAP_WRITE = 0x2;
    private static final int MAP_INVALIDATE_RANGE = 0x4;
    private static final int MAP_INVALIDATE_BUFFER = 0x8;
    private static final int MAP_FLUSH_EXPLICIT = 0x10;
    private static final int MAP_UNSYNCHRONIZED = 0x20;
    private static final int MAP_PERSISTENT = 0x40;

    private static final AtomicLong UNSUPPORTED_CALLS = new AtomicLong();

    private ActiniumGL() {
    }

    private static ActiniumGLState state() {
        return ActiniumGLState.get();
    }

    private static ActiniumTranslator translator() {
        return ActiniumTranslator.get();
    }

    public static void glBindTexture(int target, int texture) {
        if (TypedTextures.handles(target)) {
            TypedTextures.bind(target, texture);
            return;
        }
        state().bindTexture(target == 0x84F5 ? GLConstants.GL_TEXTURE_2D : target, texture);
    }

    public static void glTexImage1D(int target, int level, int internalFormat, int width, int format, int type, long pixels) {
        TypedTextures.texImage1D(target, level, internalFormat, width, format, type, pixels);
    }

    public static void glTexSubImage1D(int target, int level, int x, int width, int format, int type, long pixels) {
        TypedTextures.texSubImage1D(target, level, x, width, format, type, pixels);
    }

    public static void glTexImage3D(int target, int level, int internalFormat, int width, int height, int depth, int format, int type, long pixels) {
        TypedTextures.texImage3D(target, level, internalFormat, width, height, depth, format, type, pixels);
    }

    public static void glTexSubImage3D(int target, int level, int x, int y, int z, int width, int height, int depth, int format, int type, long pixels) {
        TypedTextures.texSubImage3D(target, level, x, y, z, width, height, depth, format, type, pixels);
    }

    public static void glTexStorage(int target, int levels, int internalFormat, int width, int height, int depth) {
        if (TypedTextures.handles(target)) {
            TypedTextures.texStorage(target, levels, internalFormat, width, height, depth);
            return;
        }
        int w = width;
        int h = height;
        boolean integer = TypedTextures.isInteger(internalFormat);
        for (int level = 0; level < Math.max(1, levels); level++) {
            glTexImage2D(GLConstants.GL_TEXTURE_2D, level, internalFormat, w, h, 0, integer ? 0x8D99 : 0x1908, integer ? 0x1404 : 0x1401, null);
            w = Math.max(1, w / 2);
            h = Math.max(1, h / 2);
        }
    }

    public static void glTexStorageMultisample(int target, int samples, int internalFormat, int width, int height, int depth) {
        TypedTextures.texStorageMultisample(target, samples, internalFormat, width, height, depth);
    }

    public static void glTexBuffer(int internalFormat, int buffer, long offset, long size) {
        TypedTextures.texBuffer(internalFormat, buffer, offset, size);
    }

    public static void glGenerateMipmap(int target) {
        int resolved = target == 0x84F5 ? GLConstants.GL_TEXTURE_2D : target;
        TypedTextures.generateMipmap(resolved);
        if (resolved == GLConstants.GL_TEXTURE_2D && TypedTextures.existing2D() == null) {
            ActiniumGLState.GLTexture texture = state().texture(state().boundTexture(state().activeTextureUnit()));
            if (texture != null && !texture.borrowed) {
                translator().generateMipmaps(texture);
            }
        }
    }

    public static void glActiveTexture(int unit) {
        state().activeTexture(unit);
    }

    public static void glDeleteBuffer(int name) {
        ActiniumGLState.GLBuffer buffer = state().deleteBuffer(name);
        net.actinium.backend.VulkanBackend backend = net.actinium.backend.VulkanBackend.get();
        if (buffer != null && backend != null) {
            if (buffer.mapTemporary && buffer.mapAddress != 0L) {
                org.lwjgl.system.MemoryUtil.nmemFree(buffer.mapAddress);
            }
            BufferUploader.destroy(backend, buffer);
            IndexExpander.forget(backend, name);
        }
    }

    public static void glDeleteVertexArray(int name) {
        state().deleteVertexArray(name);
    }

    public static void glBufferStorage(int target, long size, long data, int flags) {
        ActiniumGLState.GLBuffer buffer = state().buffer(state().boundBuffer(target));
        if (buffer == null || size <= 0) {
            return;
        }
        buffer.readable |= (flags & 0x1) != 0 || target == GLConstants.GL_UNIFORM_BUFFER || target == 0x90D2 || target == 0x92C0;
        boolean mapped = (flags & (0x1 | 0x2 | 0x40)) != 0;
        ByteBuffer contents = data != 0L ? org.lwjgl.system.MemoryUtil.memByteBuffer(data, (int) size) : org.lwjgl.system.MemoryUtil.memCalloc((int) size);
        try {
            translator().uploadBuffer(buffer, contents, mapped || buffer.readable ? GLConstants.GL_DYNAMIC_DRAW : GLConstants.GL_STATIC_DRAW);
        } finally {
            if (data == 0L) {
                org.lwjgl.system.MemoryUtil.memFree(contents);
            }
        }
    }

    public static void glCopyBufferSubData(int readTarget, int writeTarget, long readOffset, long writeOffset, long size) {
        ActiniumGLState.GLBuffer source = state().buffer(state().boundBuffer(readTarget));
        ActiniumGLState.GLBuffer destination = state().buffer(state().boundBuffer(writeTarget));
        if (source == null || destination == null) {
            return;
        }
        translator().copyBuffer(source, destination, readOffset, writeOffset, size);
    }

    public static long glMapBufferRange(int target, long offset, long length, int access) {
        ActiniumGLState.GLBuffer buffer = state().buffer(state().boundBuffer(target));
        net.actinium.backend.VulkanBackend backend = net.actinium.backend.VulkanBackend.get();
        if (buffer == null || backend == null || buffer.vkBuffer == 0L || offset < 0 || length <= 0 || offset + length > buffer.size) {
            return 0L;
        }
        long base = BufferUploader.mappedAddress(backend, buffer);
        boolean reads = (access & MAP_READ) != 0;
        boolean discards = buffer.blank || (access & (MAP_INVALIDATE_RANGE | MAP_INVALIDATE_BUFFER)) != 0;
        boolean waits = (access & (MAP_UNSYNCHRONIZED | MAP_PERSISTENT)) == 0 && BufferUploader.busy(buffer);
        if (base != 0L && (reads || !waits || !discards)) {
            if (reads || waits) {
                translator().flushForReadback();
                TransferQueue.finish(backend);
                BufferUploader.invalidate(backend, buffer, offset, length);
            }
            buffer.mapAddress = base + offset;
            buffer.mapTemporary = false;
        } else {
            buffer.mapAddress = org.lwjgl.system.MemoryUtil.nmemCalloc(1, length);
            buffer.mapTemporary = true;
            if (!discards) {
                translator().flushForReadback();
                BufferUploader.read(backend, buffer, offset,
                        org.lwjgl.system.MemoryUtil.memByteBuffer(buffer.mapAddress, (int) length));
            }
        }
        buffer.mapAccess = access;
        buffer.mapOffset = offset;
        buffer.mapLength = length;
        return buffer.mapAddress;
    }

    public static long glMapBuffer(int target, int access) {
        ActiniumGLState.GLBuffer buffer = state().buffer(state().boundBuffer(target));
        if (buffer == null) {
            return 0L;
        }
        int rangeAccess = access == 0x88B8 ? 0x1 : access == 0x88B9 ? 0x2 : 0x3;
        return glMapBufferRange(target, 0, buffer.size, rangeAccess);
    }

    public static void glFlushMappedBufferRange(int target, long offset, long length) {
        ActiniumGLState.GLBuffer buffer = state().buffer(state().boundBuffer(target));
        net.actinium.backend.VulkanBackend backend = net.actinium.backend.VulkanBackend.get();
        if (buffer == null || backend == null || buffer.mapAddress == 0L) {
            return;
        }
        if (buffer.mapTemporary) {
            translator().updateBuffer(buffer, buffer.mapOffset + offset,
                    org.lwjgl.system.MemoryUtil.memByteBuffer(buffer.mapAddress + offset, (int) length));
        } else {
            BufferUploader.flush(backend, buffer, buffer.mapOffset + offset, length);
        }
    }

    public static boolean glUnmapBuffer(int target) {
        ActiniumGLState.GLBuffer buffer = state().buffer(state().boundBuffer(target));
        net.actinium.backend.VulkanBackend backend = net.actinium.backend.VulkanBackend.get();
        if (buffer == null || buffer.mapAddress == 0L) {
            return false;
        }
        if (buffer.mapTemporary) {
            if ((buffer.mapAccess & (MAP_WRITE | MAP_FLUSH_EXPLICIT)) == MAP_WRITE) {
                translator().updateBuffer(buffer, buffer.mapOffset,
                        org.lwjgl.system.MemoryUtil.memByteBuffer(buffer.mapAddress, (int) buffer.mapLength));
            }
            org.lwjgl.system.MemoryUtil.nmemFree(buffer.mapAddress);
        } else if (backend != null) {
            BufferUploader.flush(backend, buffer, buffer.mapOffset, buffer.mapLength);
            if ((buffer.mapAccess & MAP_WRITE) != 0) {
                buffer.blank = false;
                buffer.revision++;
            }
        }
        buffer.mapAddress = 0L;
        buffer.mapTemporary = false;
        return true;
    }

    public static void glDrawElementsBaseVertex(int mode, int count, int type, long indices, int baseVertex) {
        translator().drawElementsBaseVertex(mode, count, type, indices, baseVertex);
    }

    public static void glMultiDrawElementsBaseVertex(int mode, long counts, int type, long indices, int drawCount, long baseVertices) {
        translator().multiDrawElementsBaseVertex(mode, counts, type, indices, drawCount, baseVertices);
    }

    public static int[] stateIntegers(int name) {
        Integer single = stateInteger(name);
        return single != null ? new int[]{single} : state().query(name);
    }

    public static float[] stateFloats(int name) {
        float[] floats = state().queryFloats(name);
        int[] values = floats != null ? null : stateIntegers(name);
        if (values == null) {
            return floats;
        }
        floats = new float[values.length];
        for (int i = 0; i < values.length; i++) {
            floats[i] = values[i];
        }
        return floats;
    }

    public static Integer stateInteger(int name) {
        ActiniumGLState state = state();
        return switch (name) {
            case 0x8069 -> state.boundTexture(state.activeTextureUnit());
            case 0x84E0 -> 0x84C0 + state.activeTextureUnit();
            case 0x8B8D -> state.boundProgram();
            case 0x8CA6 -> state.boundDrawFramebuffer();
            case 0x8CAA -> state.boundReadFramebuffer();
            case 0x8894 -> state.boundArrayBuffer();
            case 0x8895 -> state.boundElementArrayBuffer();
            case 0x8A28 -> state.boundUniformBuffer();
            case 0x85B5 -> state.boundVertexArray();
            case 0x8CA7 -> boundRenderbuffer;
            case 0x8E25 -> TransformFeedback.boundName();
            case 0x8D57 -> TextureUploader.supportedSamples(net.actinium.backend.VulkanBackend.require(), org.lwjgl.vulkan.VK10.VK_FORMAT_R8G8B8A8_UNORM, 64);
            default -> null;
        };
    }

    public static void glBlitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        translator().blitFramebuffer(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    public static void glDrawBuffers(int[] buffers) {
        ActiniumGLState.GLFramebuffer framebuffer = state().framebuffer(state().boundDrawFramebuffer());
        if (framebuffer == null || java.util.Arrays.equals(framebuffer.drawBuffers, buffers)) {
            return;
        }
        translator().framebufferChanged(state().boundDrawFramebuffer());
        framebuffer.drawBuffers = buffers.clone();
    }

    public static void glCopyImageSubData(int sourceName, int sourceTarget, int sourceLevel, int sourceX, int sourceY, int sourceZ,
                                          int destinationName, int destinationTarget, int destinationLevel, int destinationX,
                                          int destinationY, int destinationZ, int width, int height, int depth) {
        FramebufferCache.CopySide source = copySide(sourceName, sourceLevel);
        FramebufferCache.CopySide destination = copySide(destinationName, destinationLevel);
        if (source == null || destination == null) {
            return;
        }
        if (translator().copyTexels(source, sourceX, sourceY, sourceZ, destination, destinationX, destinationY, destinationZ, width, height, depth)) {
            return;
        }
        if (source.plain() != null && destination.plain() != null) {
            translator().copyImage(source.plain(), sourceLevel, destination.plain(), destinationLevel, sourceX, sourceY,
                    destinationX, destinationY, width, height);
        } else {
            raise(source.holds() && destination.holds() ? GL_INVALID_OPERATION : GL_INVALID_VALUE);
        }
    }

    private static FramebufferCache.CopySide copySide(int name, int level) {
        ActiniumGLState.GLTexture plain = state().texture(name);
        if (plain != null && plain.vkImage != 0L) {
            return new FramebufferCache.CopySide(plain, null, level);
        }
        TypedTextures.Texture typed = TypedTextures.find(name);
        return typed == null ? null : new FramebufferCache.CopySide(null, typed, level);
    }

    public static void glCopyTexSubImage1D(int target, int level, int destinationX, int x, int y, int width) {
        copyToTexture(target, level, 0, destinationX, 0, x, y, width, 1);
    }

    public static void glCopyTexSubImage2D(int target, int level, int destinationX, int destinationY, int x, int y, int width, int height) {
        if (target == net.vulkanmod.gl.TypedImage.GL_TEXTURE_1D_ARRAY) {
            for (int row = 0; row < height; row++) {
                copyToTexture(target, level, destinationY + row, destinationX, 0, x, y + row, width, 1);
            }
            return;
        }
        copyToTexture(target, level, TypedTextures.faceOf(target), destinationX, destinationY, x, y, width, height);
    }

    public static void glCopyTexSubImage3D(int target, int level, int destinationX, int destinationY, int layer, int x, int y, int width, int height) {
        copyToTexture(target, level, layer, destinationX, destinationY, x, y, width, height);
    }

    private static void copyToTexture(int target, int level, int layer, int destinationX, int destinationY, int x, int y, int width, int height) {
        TypedTextures.Texture typed = TypedTextures.specified(target);
        ActiniumGLState.GLTexture destination;
        if (typed != null) {
            if (level < 0 || level >= typed.levels() || layer < 0 || layer >= typed.layerCount(level)) {
                return;
            }
            destination = state().texture(typed.attachmentTexture(level, layer));
            level = 0;
        } else {
            destination = TypedTextures.handles(target) ? null : state().texture(state().boundTexture(state().activeTextureUnit()));
        }
        if (destination == null) {
            return;
        }
        boolean depth = TextureUploader.isDepth(destination.internalFormat);
        ActiniumGLState.GLFramebuffer read = state().framebuffer(state().boundReadFramebuffer());
        if (read == null && !depth) {
            if (PixelCodec.integer(destination.internalFormat)) {
                raise(GL_INVALID_OPERATION);
                return;
            }
            translator().copyScreen(destination, level, x, y, destinationX, destinationY, width, height);
            return;
        }
        ActiniumGLState.GLTexture source = FramebufferCache.readSource(read, depth);
        if (source != null && !depth && !FramebufferCache.sameKind(source, destination)) {
            raise(GL_INVALID_OPERATION);
            return;
        }
        translator().copyImage(source, 0, destination, level, x, y, destinationX, destinationY, width, height);
    }

    public static void glReadBuffer(int buffer) {
        ActiniumGLState.GLFramebuffer framebuffer = state().framebuffer(state().boundReadFramebuffer());
        if (framebuffer != null) {
            framebuffer.readBuffer = buffer;
        }
    }

    public static void glDispatchCompute(int x, int y, int z) {
        translator().dispatchCompute(x, y, z);
    }

    public static void glDispatchComputeIndirect(long offset) {
        ActiniumGLState.GLBuffer buffer = state().buffer(state().boundBuffer(0x90EE));
        if (buffer == null || buffer.vkBuffer == 0L) {
            return;
        }
        translator().dispatchComputeIndirect(buffer, offset);
    }

    public static void glDeleteTexture(int name) {
        if (name == 0) {
            return;
        }
        TypedTextures.delete(name);
        ActiniumGLState.GLTexture texture = state().deleteTexture(name);
        if (texture == null) {
            return;
        }
        for (ActiniumGLState.GLTexture level : texture.levelTextures.values()) {
            state().deleteTexture(level.name);
            TextureUploader.release(level);
        }
        texture.levelTextures.clear();
        TextureUploader.release(texture);
    }

    public static int glGenTextures() {
        return state().genTexture();
    }

    public static void glTexParameteri(int target, int pname, int param) {
        if (target == 0x84F5) {
            target = GLConstants.GL_TEXTURE_2D;
        }
        if (TypedTextures.handles(target)) {
            TypedTextures.parameter(target, pname, param);
            return;
        }
        TypedTextures.parameter(target, pname, param);
        ActiniumGLState.GLTexture tex = state().texture(state().boundTexture(state().activeTextureUnit()));
        if (tex == null) {
            return;
        }
        switch (pname) {
            case 0x2801 -> tex.minFilter = param;
            case 0x2800 -> tex.magFilter = param;
            case 0x2802 -> tex.wrapS = param;
            case 0x2803 -> tex.wrapT = param;
            case 0x8072 -> tex.wrapR = param;
            case 0x813D -> tex.maxLevel = Math.max(0, param);
            default -> LOGGER.debug("glTexParameteri pname 0x{} ignored", Integer.toHexString(pname));
        }

        translator().invalidateSampler(tex);
    }

    public static int glGenSampler() {
        return state().genSampler();
    }

    public static void glDeleteSampler(int name) {
        state().deleteSampler(name);
    }

    public static void glBindSampler(int unit, int name) {
        state().bindSampler(unit, name);
    }

    public static void glSamplerParameter(int name, int pname, float[] values) {
        ActiniumGLState.GLTexture sampler = state().samplerObject(name);
        if (sampler == null) {
            return;
        }
        int param = (int) values[0];
        switch (pname) {
            case 0x2801 -> sampler.minFilter = param;
            case 0x2800 -> sampler.magFilter = param;
            case 0x2802 -> sampler.wrapS = param;
            case 0x2803 -> sampler.wrapT = param;
            case 0x8072 -> sampler.wrapR = param;
            case 0x1004 -> {
                boolean opaque = values[3] >= 0.5f;
                boolean white = values[0] >= 0.5f && values[1] >= 0.5f && values[2] >= 0.5f;
                sampler.border = !opaque ? org.lwjgl.vulkan.VK10.VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK
                        : white ? org.lwjgl.vulkan.VK10.VK_BORDER_COLOR_FLOAT_OPAQUE_WHITE : org.lwjgl.vulkan.VK10.VK_BORDER_COLOR_FLOAT_OPAQUE_BLACK;
            }
            default -> {
                return;
            }
        }
        sampler.vkSampler = 0L;
    }

    public static void glTexParameterfv(int target, int pname, float[] values) {
        if (pname != 0x1004) {
            glTexParameteri(target, pname, (int) values[0]);
            return;
        }
        ActiniumGLState.GLTexture tex = state().texture(state().boundTexture(state().activeTextureUnit()));
        if (tex == null) {
            return;
        }
        boolean opaque = values[3] >= 0.5f;
        boolean white = values[0] >= 0.5f && values[1] >= 0.5f && values[2] >= 0.5f;
        tex.border = !opaque ? org.lwjgl.vulkan.VK10.VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK
                : white ? org.lwjgl.vulkan.VK10.VK_BORDER_COLOR_FLOAT_OPAQUE_WHITE : org.lwjgl.vulkan.VK10.VK_BORDER_COLOR_FLOAT_OPAQUE_BLACK;
        translator().invalidateSampler(tex);
    }

    public static void glTexImage2D(int target, int level, int internalFormat, int width, int height,
                                    int border, int format, int type, ByteBuffer pixels) {
        long address = pixels != null ? org.lwjgl.system.MemoryUtil.memAddress(pixels) : 0L;
        if (TypedTextures.handles(target)) {
            TypedTextures.Texture typed = TypedTextures.bound(target);
            if (typed != null) {
                TypedTextures.texImage2D(typed, target, level, internalFormat, width, height, format, type, address);
            }
            return;
        }
        TypedTextures.Texture integer = TypedTextures.integer2D(internalFormat);
        if (integer != null) {
            TypedTextures.texImage2D(integer, GLConstants.GL_TEXTURE_2D, level, internalFormat, width, height, format, type, address);
            return;
        }
        ActiniumGLState.GLTexture tex = state().texture(state().boundTexture(state().activeTextureUnit()));
        if (tex == null) {
            LOGGER.warn("glTexImage2D with no texture bound");
            return;
        }
        translator().uploadTexture(tex, level, internalFormat, width, height, format, type, pixels);
    }

    public static void glTexSubImage2D(int target, int level, int xOffset, int yOffset,
                                       int width, int height, int format, int type,
                                       ByteBuffer pixels) {
        long address = pixels != null ? org.lwjgl.system.MemoryUtil.memAddress(pixels) : 0L;
        TypedTextures.Texture typed = TypedTextures.handles(target) ? TypedTextures.bound(target) : TypedTextures.existing2D();
        if (TypedTextures.handles(target) || typed != null) {
            if (typed != null) {
                TypedTextures.texSubImage2D(typed, target, level, xOffset, yOffset, width, height, format, type, address);
            }
            return;
        }
        ActiniumGLState.GLTexture tex = state().texture(state().boundTexture(state().activeTextureUnit()));
        if (tex == null) {
            LOGGER.warn("glTexSubImage2D with no texture bound");
            return;
        }
        translator().uploadTextureRegion(tex, level, xOffset, yOffset, width, height, format, type, pixels);
    }

    public static int glGenBuffers() {
        return state().genBuffer();
    }

    public static void glBindBuffer(int target, int buffer) {
        state().bindBuffer(target, buffer);
    }

    public static void glBufferData(int target, ByteBuffer data, int usage) {
        int name = state().boundBuffer(target);
        ActiniumGLState.GLBuffer buf = state().buffer(name);
        if (buf == null) {
            LOGGER.warn("glBufferData with no buffer bound to 0x{}", Integer.toHexString(target));
            return;
        }
        buf.readable |= target == GLConstants.GL_UNIFORM_BUFFER || target == 0x90D2 || target == 0x92C0;
        buf.blank = false;
        translator().uploadBuffer(buf, data, buf.readable ? GLConstants.GL_DYNAMIC_DRAW : usage);
    }

    public static void glBufferData(int target, long size, int usage) {
        ByteBuffer zeros = org.lwjgl.system.MemoryUtil.memCalloc((int) Math.max(1L, size));
        try {
            glBufferData(target, zeros, usage);
        } finally {
            org.lwjgl.system.MemoryUtil.memFree(zeros);
        }
        ActiniumGLState.GLBuffer buffer = state().buffer(state().boundBuffer(target));
        if (buffer != null) {
            buffer.blank = true;
        }
    }

    public static void glBindBufferRange(int target, int index, int buffer, long offset, long size) {
        state().bindBufferRange(target, index, buffer, offset, size);
    }

    public static void glBindImageTexture(int unit, int texture, int level) {
        state().bindImageTexture(unit, texture, level);
    }

    public static void glGetBufferSubData(int target, long offset, ByteBuffer out) {
        ActiniumGLState.GLBuffer buf = state().buffer(state().boundBuffer(target));
        net.actinium.backend.VulkanBackend backend = net.actinium.backend.VulkanBackend.get();
        if (buf == null || backend == null) {
            return;
        }
        translator().flushForReadback();
        BufferUploader.read(backend, buf, offset, out);
    }

    public static int glGetBlockIndex(int program, CharSequence name, boolean storage) {
        ActiniumGLState.GLProgram object = state().program(program);
        if (object == null) {
            return -1;
        }
        return (storage ? object.storageBlockNames : object.uniformBlockNames).indexOf(name.toString());
    }

    public static void glBlockBinding(int program, int index, int binding, boolean storage) {
        ActiniumGLState.GLProgram object = state().program(program);
        if (object == null) {
            return;
        }
        int[] points = storage ? object.storageBlockPoints : object.uniformBlockPoints;
        if (index >= 0 && index < points.length) {
            points[index] = binding;
        }
    }

    public static int glUniformBlockSize(int program, int index) {
        ActiniumGLState.GLProgram object = state().program(program);
        return object == null || index < 0 || index >= object.uniformBlockSizes.size() ? 0 : object.uniformBlockSizes.get(index);
    }

    public static void glBufferSubData(int target, long offset, ByteBuffer data) {
        int name = state().boundBuffer(target);
        ActiniumGLState.GLBuffer buf = state().buffer(name);
        if (buf != null) {
            translator().updateBuffer(buf, offset, data);
        }
    }

    public static int glGenVertexArrays() {
        return state().genVertexArray();
    }

    public static void glBindVertexArray(int array) {
        state().bindVertexArray(array);
    }

    public static void glVertexAttribPointer(int index, int size, int type, boolean normalized,
                                             int stride, long pointer) {
        state().vertexAttribPointer(index, size, type, normalized, stride, pointer);
    }

    public static void glEnableVertexAttribArray(int index) {
        state().enableVertexAttribArray(index, true);
    }

    public static void glDisableVertexAttribArray(int index) {
        state().enableVertexAttribArray(index, false);
    }

    public static void glEnablei(int cap, int index) {
        state().enablei(cap, index, true);
    }

    public static void glDisablei(int cap, int index) {
        state().enablei(cap, index, false);
    }

    public static void glBlendFuncSeparatei(int index, int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        state().blendFuncSeparatei(index, srcRgb, dstRgb, srcAlpha, dstAlpha);
    }

    public static void glColorMaski(int index, boolean r, boolean g, boolean b, boolean a) {
        state().colorMaski(index, r, g, b, a);
    }

    public static void glEnable(int cap) {
        state().enable(cap);
    }

    public static void glDisable(int cap) {
        state().disable(cap);
    }

    public static void glBlendFunc(int src, int dst) {
        state().blendFuncSeparate(src, dst, src, dst);
    }

    public static void glBlendFuncSeparate(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        state().blendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
    }

    public static void glDepthFunc(int func) {
        state().depthFunc(func);
    }

    public static void glDepthMask(boolean flag) {
        state().depthMask(flag);
    }

    public static void glColorMask(boolean r, boolean g, boolean b, boolean a) {
        state().colorMask(r, g, b, a);
    }

    public static void glCullFace(int mode) {
        state().cullFace(mode);
    }

    public static void glViewport(int x, int y, int w, int h) {
        state().viewport(x, y, w, h);
    }

    public static void glScissor(int x, int y, int w, int h) {
        state().scissor(x, y, w, h);
    }

    public static int glCreateShader(int type) {
        return state().createShader(type);
    }

    public static void glShaderSource(int shader, CharSequence source) {
        ActiniumGLState.GLShader glShader = state().shader(shader);
        if (glShader == null) {
            LOGGER.warn("glShaderSource on unknown shader {}", shader);
            return;
        }
        glShader.source = source == null ? "" : source.toString();
        glShader.compiled = false;
    }

    public static void glShaderSource(int shader, CharSequence... sources) {
        StringBuilder joined = new StringBuilder();
        for (CharSequence source : sources) {
            joined.append(source);
        }
        glShaderSource(shader, joined);
    }

    public static void glCompileShader(int shader) {
        ActiniumGLState.GLShader glShader = state().shader(shader);
        if (glShader == null) {
            LOGGER.warn("glCompileShader on unknown shader {}", shader);
            return;
        }
        ShaderConverter.compile(glShader);
    }

    public static int glGetShaderi(int shader, int pname) {
        ActiniumGLState.GLShader glShader = state().shader(shader);
        if (glShader == null) {
            return 0;
        }
        return switch (pname) {
            case GLConstants.GL_COMPILE_STATUS -> glShader.compiled ? GLConstants.GL_TRUE : GLConstants.GL_FALSE;
            case GLConstants.GL_DELETE_STATUS -> glShader.deleted ? GLConstants.GL_TRUE : GLConstants.GL_FALSE;
            case GLConstants.GL_SHADER_TYPE -> glShader.type;
            case GLConstants.GL_INFO_LOG_LENGTH -> glShader.infoLog.isEmpty() ? 0 : glShader.infoLog.length() + 1;
            case 0x8B88 -> glShader.source.isEmpty() ? 0 : glShader.source.length() + 1;
            default -> 0;
        };
    }

    public static String glGetShaderInfoLog(int shader) {
        ActiniumGLState.GLShader glShader = state().shader(shader);
        return glShader == null ? "" : glShader.infoLog;
    }

    public static void glDeleteShader(int shader) {
        state().deleteShader(shader);
    }

    public static int glCreateProgram() {
        return state().createProgram();
    }

    public static void glAttachShader(int program, int shader) {
        ActiniumGLState.GLProgram glProgram = state().program(program);
        if (glProgram == null) {
            LOGGER.warn("glAttachShader on unknown program {}", program);
            return;
        }
        if (!glProgram.attachedShaders.contains(shader)) {
            glProgram.attachedShaders.add(shader);
        }
    }

    public static void glDetachShader(int program, int shader) {
        ActiniumGLState.GLProgram glProgram = state().program(program);
        if (glProgram != null) {
            glProgram.attachedShaders.remove(Integer.valueOf(shader));
            state().releaseShader(shader);
        }
    }

    public static void glBindAttribLocation(int program, int index, CharSequence name) {
        ActiniumGLState.GLProgram glProgram = state().program(program);
        if (glProgram != null && name != null) {
            glProgram.boundAttributes.put(name.toString(), index);
        }
    }

    public static void glLinkProgram(int program) {
        ActiniumGLState.GLProgram glProgram = state().program(program);
        if (glProgram == null) {
            LOGGER.warn("glLinkProgram on unknown program {}", program);
            return;
        }
        ShaderConverter.link(glProgram);
    }

    public static void glValidateProgram(int program) {
    }

    public static int glGetProgrami(int program, int pname) {
        ActiniumGLState.GLProgram glProgram = state().program(program);
        if (glProgram == null) {
            return 0;
        }
        return switch (pname) {
            case GLConstants.GL_LINK_STATUS, GLConstants.GL_VALIDATE_STATUS ->
                    glProgram.linked ? GLConstants.GL_TRUE : GLConstants.GL_FALSE;
            case GLConstants.GL_ATTACHED_SHADERS -> glProgram.attachedShaders.size();
            case GLConstants.GL_ACTIVE_UNIFORMS ->
                    glProgram.uniformOffsets.size() + glProgram.samplerBindings.size();
            case GLConstants.GL_ACTIVE_ATTRIBUTES -> glProgram.attributeLocations.size();
            case 0x8C83 -> glProgram.feedbackVaryings.length;
            case 0x8C7F -> glProgram.feedbackSeparate ? 0x8C8D : 0x8C8C;
            case GLConstants.GL_INFO_LOG_LENGTH -> glProgram.infoLog.isEmpty() ? 0 : glProgram.infoLog.length() + 1;
            default -> 0;
        };
    }

    public static String glGetProgramInfoLog(int program) {
        ActiniumGLState.GLProgram glProgram = state().program(program);
        return glProgram == null ? "" : glProgram.infoLog;
    }

    public static void glTransformFeedbackVaryings(int program, String[] varyings, int mode) {
        ActiniumGLState.GLProgram object = state().program(program);
        if (object != null) {
            object.feedbackVaryings = varyings;
            object.feedbackSeparate = mode == 0x8C8D;
        }
    }

    public static void glDeleteProgram(int program) {
        ActiniumGLState.GLProgram glProgram = state().program(program);
        if (glProgram == null) {
            return;
        }
        ShaderConverter.destroy(glProgram);
        state().removeProgram(program);
    }

    public static int glGetUniformLocation(int program, CharSequence name) {
        ActiniumGLState.GLProgram glProgram = state().program(program);
        if (glProgram == null || name == null) {
            return -1;
        }
        return ShaderConverter.uniformLocation(glProgram, name.toString());
    }

    public static int glGetAttribLocation(int program, CharSequence name) {
        ActiniumGLState.GLProgram glProgram = state().program(program);
        if (glProgram == null || name == null) {
            return -1;
        }
        return ShaderConverter.attributeLocation(glProgram, name.toString());
    }

    public static void glUniform1i(int location, int value) {
        ActiniumGLState.GLProgram program = boundProgram();
        if (program == null) {
            return;
        }
        if (ShaderConverter.isSamplerLocation(location)) {
            ShaderConverter.setSamplerUnit(program, location, value);
            return;
        }
        if (ShaderConverter.isImageLocation(location)) {
            ShaderConverter.setImageUnit(program, location, value);
            return;
        }
        ShaderConverter.writeInts(program, location, value);
    }

    public static void glUniform1f(int location, float value) {
        writeUniform(location, value);
    }

    public static void glUniform2f(int location, float x, float y) {
        writeUniform(location, x, y);
    }

    public static void glUniform3f(int location, float x, float y, float z) {
        writeUniform(location, x, y, z);
    }

    public static void glUniform4f(int location, float x, float y, float z, float w) {
        writeUniform(location, x, y, z, w);
    }

    public static void glUniform1fv(int location, FloatBuffer values) {
        writeUniform(location, values);
    }

    public static void glUniform2fv(int location, FloatBuffer values) {
        writeUniform(location, values);
    }

    public static void glUniform3fv(int location, FloatBuffer values) {
        writeUniform(location, values);
    }

    public static void glUniform4fv(int location, FloatBuffer values) {
        writeUniform(location, values);
    }

    public static void glUniform1iv(int location, IntBuffer values) {
        ActiniumGLState.GLProgram program = boundProgram();
        if (program != null) {
            ShaderConverter.writeInts(program, location, values);
        }
    }

    public static void glUniformMatrix2fv(int location, boolean transpose, FloatBuffer values) {
        writeMatrix(location, transpose, values, 2);
    }

    public static void glUniformMatrix3fv(int location, boolean transpose, FloatBuffer values) {
        writeMatrix(location, transpose, values, 3);
    }

    public static void glUniformMatrix4fv(int location, boolean transpose, FloatBuffer values) {
        writeMatrix(location, transpose, values, 4);
    }

    private static void writeUniform(int location, float... values) {
        ActiniumGLState.GLProgram program = boundProgram();
        if (program != null) {
            ShaderConverter.writeFloats(program, location, values);
        }
    }

    private static void writeUniform(int location, FloatBuffer values) {
        ActiniumGLState.GLProgram program = boundProgram();
        if (program != null) {
            ShaderConverter.writeFloats(program, location, values);
        }
    }

    private static void writeMatrix(int location, boolean transpose, FloatBuffer values, int size) {
        ActiniumGLState.GLProgram program = boundProgram();
        if (program == null) {
            return;
        }
        if (!transpose) {
            ShaderConverter.writeFloats(program, location, values);
            return;
        }
        float[] transposed = new float[size * size];
        for (int row = 0; row < size; row++) {
            for (int column = 0; column < size; column++) {
                transposed[column * size + row] = values.get(values.position() + row * size + column);
            }
        }
        ShaderConverter.writeFloats(program, location, transposed);
    }

    private static ActiniumGLState.GLProgram boundProgram() {
        ActiniumGLState.GLProgram program = state().program(state().boundProgram());
        if (program == null) {
            reportUnsupported("glUniform without a program bound");
        }
        return program;
    }

    public static void glUseProgram(int program) {
        state().useProgram(program);
    }

    public static void glBindFramebuffer(int target, int framebuffer) {
        translator().bindFramebuffer(framebuffer);
        state().bindFramebuffer(target, framebuffer);
    }

    public static void glFramebufferTextureLayer(int target, int attachment, int textureTarget, int texture, int level, int layer) {
        int typed = TypedTextures.attachment(textureTarget, texture, level, layer);
        glFramebufferTexture2D(target, attachment, GLConstants.GL_TEXTURE_2D, typed >= 0 ? typed : texture, typed >= 0 ? 0 : level);
    }

    public static void glFramebufferTexture2D(int target, int attachment, int textureTarget,
                                              int texture, int level) {
        int typed = TypedTextures.attachment(textureTarget, texture, level, -1);
        if (typed >= 0) {
            texture = typed;
        }
        ActiniumGLState.GLTexture plain = typed < 0 && level > 0 && texture != 0 ? state().texture(texture) : null;
        if (plain != null) {
            ActiniumGLState.GLTexture view = TextureUploader.levelAttachment(net.actinium.backend.VulkanBackend.require(), plain, level);
            texture = view == null ? 0 : view.name;
        }
        int name = target == GLConstants.GL_READ_FRAMEBUFFER ? state().boundReadFramebuffer() : state().boundDrawFramebuffer();
        ActiniumGLState.GLFramebuffer framebuffer = state().framebuffer(name);
        if (framebuffer != null) {
            translator().framebufferChanged(name);
        }
        if (framebuffer != null && attachment > GLConstants.GL_COLOR_ATTACHMENT0 && attachment <= GLConstants.GL_COLOR_ATTACHMENT0 + 7) {
            framebuffer.extraColorTextures[attachment - GLConstants.GL_COLOR_ATTACHMENT0 - 1] = texture;
        } else if (framebuffer != null && attachment == GLConstants.GL_COLOR_ATTACHMENT0) {
            framebuffer.colorTexture = texture;
        } else if (framebuffer != null && (attachment == 0x8D00 || attachment == 0x821A)) {
            framebuffer.depthTexture = texture;
        }
    }

    public static void glDrawArrays(int mode, int first, int count) {
        translator().drawArrays(mode, first, count);
    }

    public static void glDrawElements(int mode, int count, int type, long indices) {
        translator().drawElements(mode, count, type, indices);
    }

    public static void glDrawElementsInstanced(int mode, int count, int type, long indices, int instanceCount) {
        translator().drawElementsInstanced(mode, count, type, indices, instanceCount);
    }

    public static void glMatrixMode(int mode) {
        state().matrixMode(mode);
    }

    public static void glLoadIdentity() {
        state().currentMatrix().loadIdentity();
    }

    public static void glPushMatrix() {
        state().currentMatrix().push();
    }

    public static void glPopMatrix() {
        state().currentMatrix().pop();
    }

    public static void glLoadMatrixf(FloatBuffer matrix) {
        state().currentMatrix().load(read(matrix, 16));
    }

    public static void glLoadMatrixf(float[] matrix) {
        state().currentMatrix().load(matrix);
    }

    public static void glMultMatrixf(FloatBuffer matrix) {
        state().currentMatrix().multiply(read(matrix, 16));
    }

    public static void glMultMatrixf(float[] matrix) {
        state().currentMatrix().multiply(matrix);
    }

    public static void glTranslatef(float x, float y, float z) {
        state().currentMatrix().multiply(new float[]{
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                x, y, z, 1});
    }

    public static void glScalef(float x, float y, float z) {
        state().currentMatrix().multiply(new float[]{
                x, 0, 0, 0,
                0, y, 0, 0,
                0, 0, z, 0,
                0, 0, 0, 1});
    }

    public static void glRotatef(float angle, float x, float y, float z) {
        float length = (float) Math.sqrt(x * x + y * y + z * z);
        if (length == 0.0f) {
            return;
        }
        float nx = x / length;
        float ny = y / length;
        float nz = z / length;
        float radians = (float) Math.toRadians(angle);
        float c = (float) Math.cos(radians);
        float s = (float) Math.sin(radians);
        float ic = 1.0f - c;

        state().currentMatrix().multiply(new float[]{
                nx * nx * ic + c, ny * nx * ic + nz * s, nz * nx * ic - ny * s, 0,
                nx * ny * ic - nz * s, ny * ny * ic + c, nz * ny * ic + nx * s, 0,
                nx * nz * ic + ny * s, ny * nz * ic - nx * s, nz * nz * ic + c, 0,
                0, 0, 0, 1});
    }

    public static void glOrtho(double left, double right, double bottom, double top,
                               double near, double far) {
        float rl = (float) (right - left);
        float tb = (float) (top - bottom);
        float fn = (float) (far - near);
        state().currentMatrix().multiply(new float[]{
                2.0f / rl, 0, 0, 0,
                0, 2.0f / tb, 0, 0,
                0, 0, -2.0f / fn, 0,
                (float) -((right + left) / rl), (float) -((top + bottom) / tb),
                (float) -((far + near) / fn), 1});
    }

    public static void glFrustum(double left, double right, double bottom, double top,
                                 double near, double far) {
        float rl = (float) (right - left);
        float tb = (float) (top - bottom);
        float fn = (float) (far - near);
        state().currentMatrix().multiply(new float[]{
                (float) (2.0 * near) / rl, 0, 0, 0,
                0, (float) (2.0 * near) / tb, 0, 0,
                (float) ((right + left) / rl), (float) ((top + bottom) / tb),
                (float) -((far + near) / fn), -1,
                0, 0, (float) -((2.0 * far * near) / fn), 0});
    }

    public static void glFogf(int parameter, float value) {
        state().fog(parameter, value);
    }

    public static void glFogi(int parameter, int value) {
        state().fog(parameter, value);
    }

    public static void glFogfv(int parameter, FloatBuffer values) {
        if (parameter == GLConstants.GL_FOG_COLOR && values.remaining() >= 4) {
            int base = values.position();
            state().fogColor(values.get(base), values.get(base + 1),
                    values.get(base + 2), values.get(base + 3));
            return;
        }
        if (values.hasRemaining()) {
            state().fog(parameter, values.get(values.position()));
        }
    }

    public static void glVertexPointer(int size, int type, int stride, long pointer) {
        state().vertexAttribPointer(0, size, type, false, stride, pointer);
    }

    public static void glColorPointer(int size, int type, int stride, long pointer) {
        state().vertexAttribPointer(1, size, type, true, stride, pointer);
    }

    public static void glNormalPointer(int type, int stride, long pointer) {
        state().vertexAttribPointer(2, 3, type, true, stride, pointer);
    }

    public static void glTexCoordPointer(int size, int type, int stride, long pointer) {
        state().vertexAttribPointer(3 + state().activeTextureUnit(), size, type, false, stride, pointer);
    }

    public static void glEnableClientState(int cap) {
        clientState(cap, true);
    }

    public static void glDisableClientState(int cap) {
        clientState(cap, false);
    }

    private static void clientState(int cap, boolean enabled) {
        int index = switch (cap) {
            case GLConstants.GL_VERTEX_ARRAY -> 0;
            case GLConstants.GL_COLOR_ARRAY -> 1;
            case GLConstants.GL_NORMAL_ARRAY -> 2;
            case GLConstants.GL_TEXTURE_COORD_ARRAY -> 3 + state().activeTextureUnit();
            default -> -1;
        };
        if (index < 0) {
            LOGGER.debug("Ignoring client state 0x{}", Integer.toHexString(cap));
            return;
        }
        state().enableVertexAttribArray(index, enabled);
    }

    private static float[] read(FloatBuffer values, int count) {
        float[] out = new float[count];
        for (int i = 0; i < count && i < values.remaining(); i++) {
            out[i] = values.get(values.position() + i);
        }
        return out;
    }

    public static void glBegin(int mode) {
        reportUnsupported("glBegin");
    }

    public static void glEnd() {
        reportUnsupported("glEnd");
    }

    public static int glGenLists(int range) {
        reportUnsupported("glGenLists");
        return 0;
    }

    public static void glCallList(int list) {
        reportUnsupported("glCallList");
    }

    private static final java.util.Set<String> REPORTED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void raise(int code) {
        if (error == 0) {
            error = code;
        }
    }

    public static int glGetError() {
        int raised = error;
        error = 0;
        return raised;
    }

    public static void reportOnce(String call) {
        if (REPORTED.add(call)) {
            UNSUPPORTED_CALLS.incrementAndGet();
            LOGGER.warn("Not supported by the Vulkan renderer and ignored: {}", call);
        }
    }

    public static void glDrawArraysInstanced(int mode, int first, int count, int instances, int baseInstance) {
        translator().drawArrays(mode, first, count, instances, baseInstance);
    }

    public static void glDrawElementsInstanced(int mode, int count, int type, long indices, int instances, int baseVertex, int baseInstance) {
        translator().drawElements(mode, count, type, indices, instances, baseVertex, baseInstance);
    }

    public static void glMultiDrawArrays(int mode, long firsts, long counts, int drawCount) {
        for (int i = 0; i < drawCount; i++) {
            translator().drawArrays(mode, org.lwjgl.system.MemoryUtil.memGetInt(firsts + 4L * i),
                    org.lwjgl.system.MemoryUtil.memGetInt(counts + 4L * i));
        }
    }

    public static void glDrawIndirect(int mode, int type, long offset, int drawCount, int stride) {
        ActiniumGLState.GLBuffer commands = state().buffer(state().boundBuffer(0x8F3F));
        if (commands == null || commands.vkBuffer == 0L) {
            return;
        }
        translator().drawIndirect(mode, type, commands, offset, drawCount, stride);
    }

    public static void glClearBuffer(int kind, int index, int[] bits) {
        switch (kind) {
            case 0x1800 -> translator().clearColourBuffer(index, bits);
            case 0x1801 -> translator().clearDepthStencil(true, Math.clamp(Float.intBitsToFloat(bits[0]), 0.0f, 1.0f), false, 0);
            case 0x1802 -> translator().clearDepthStencil(false, 0.0f, true, bits[0] & 0xFF);
            default -> {
            }
        }
    }

    public static void glClearBufferfi(float depth, int stencil) {
        translator().clearDepthStencil(true, Math.clamp(depth, 0.0f, 1.0f), true, stencil & 0xFF);
    }

    public static void glPixelStorei(int name, int value) {
        GLPixelConverter.pixelStore(name, value);
        TextureReader.pixelStore(name, value);
    }

    public static void glGetTexImage(int target, int level, int format, int type, long pixels) {
        TypedTextures.Texture typed = TypedTextures.specified(target);
        if (typed != null) {
            boolean face = net.vulkanmod.gl.TypedImage.isCubeFace(target);
            boolean rows = target == net.vulkanmod.gl.TypedImage.GL_TEXTURE_1D_ARRAY;
            boolean images = !rows && !face && target != GLConstants.GL_TEXTURE_2D && target != net.vulkanmod.gl.TypedImage.GL_TEXTURE_1D;
            int first = TypedTextures.faceOf(target);
            int count = face ? 1 : typed.layerCount(level);
            int columns = typed.levelWidth(level);
            int lines = rows ? count : typed.levelHeight(level);
            long size = images ? TextureReader.packedSize(columns, lines, count, format, type) : TextureReader.packedSize(columns, lines, format, type);
            readPixels(size, format, type, pixels, "texture format " + typed.format(), out ->
                    TextureReader.readTyped(net.actinium.backend.VulkanBackend.require(), typed, level, first, count, images, format, type, out));
            return;
        }
        ActiniumGLState.GLTexture texture = TypedTextures.handles(target) ? null
                : state().texture(state().boundTexture(state().activeTextureUnit()));
        if (texture == null || texture.vkImage == 0L) {
            return;
        }
        int width = Math.max(1, texture.width >> level);
        int height = Math.max(1, texture.height >> level);
        readPixels(TextureReader.packedSize(width, height, format, type), format, type, pixels, "texture format " + texture.internalFormat, out ->
                TextureReader.read(net.actinium.backend.VulkanBackend.require(), texture, level, 0, 0, width, height, format, type, out));
    }

    public static void glReadPixels(int x, int y, int width, int height, int format, int type, long pixels) {
        ActiniumGLState.GLFramebuffer framebuffer = state().framebuffer(state().boundReadFramebuffer());
        boolean depth = format == GLPixelConverter.GL_DEPTH_COMPONENT;
        ActiniumGLState.GLTexture texture = FramebufferCache.readSource(framebuffer, depth);
        if (texture == null && (framebuffer != null || depth)) {
            reportOnce(depth ? "reading depth from a framebuffer without a depth texture" : "glReadPixels from an empty framebuffer");
            return;
        }
        if (width <= 0 || height <= 0) {
            return;
        }
        readPixels(TextureReader.packedSize(width, height, format, type), format, type, pixels, texture == null ? "the screen" : "texture format " + texture.internalFormat, out -> {
            net.actinium.backend.VulkanBackend backend = net.actinium.backend.VulkanBackend.require();
            return texture == null ? TextureReader.readScreen(backend, x, y, width, height, format, type, out)
                    : TextureReader.read(backend, texture, 0, x, y, width, height, format, type, out);
        });
    }

    private static void readPixels(long packedSize, int format, int type, long pixels, String source,
                                   java.util.function.LongPredicate reader) {
        if (net.actinium.backend.VulkanBackend.get() == null) {
            return;
        }
        ActiniumGLState.GLBuffer pack = state().buffer(state().boundBuffer(0x88EB));
        boolean read;
        if (pack == null) {
            read = pixels == 0L || reader.test(pixels);
        } else {
            int size = (int) Math.min(packedSize, pack.size - pixels);
            ByteBuffer packed = org.lwjgl.system.MemoryUtil.memCalloc((int) packedSize);
            try {
                read = reader.test(org.lwjgl.system.MemoryUtil.memAddress(packed));
                if (read && size > 0) {
                    translator().updateBuffer(pack, pixels, packed.limit(size));
                }
            } finally {
                org.lwjgl.system.MemoryUtil.memFree(packed);
            }
        }
        if (!read) {
            reportOnce("reading back " + source + " as 0x" + Integer.toHexString(format)
                    + "/0x" + Integer.toHexString(type));
        }
    }

    public static void glGetQueryObject(int name, int parameter, long out, boolean wide) {
        if (parameter == 0x9194 && !GpuQueries.available(name)) {
            return;
        }
        long value = parameter == 0x8867 ? (GpuQueries.available(name) ? 1L : 0L) : GpuQueries.result(name);
        ByteBuffer bytes = org.lwjgl.system.MemoryUtil.memAlloc(8);
        try {
            if (wide) {
                bytes.putLong(0, value);
            } else {
                bytes.putInt(0, (int) Math.min(Integer.MAX_VALUE, value)).limit(4);
            }
            ActiniumGLState.GLBuffer target = state().buffer(state().boundBuffer(0x9192));
            if (target != null) {
                translator().updateBuffer(target, out, bytes);
            } else {
                org.lwjgl.system.MemoryUtil.memCopy(org.lwjgl.system.MemoryUtil.memAddress(bytes), out, bytes.remaining());
            }
        } finally {
            org.lwjgl.system.MemoryUtil.memFree(bytes);
        }
    }

    private static ByteBuffer unpacked;

    public static long unpackPointer(long pixels) {
        ActiniumGLState.GLBuffer unpack = state().buffer(state().boundBuffer(0x88EC));
        net.actinium.backend.VulkanBackend backend = net.actinium.backend.VulkanBackend.get();
        if (unpack == null || backend == null) {
            return pixels;
        }
        int length = (int) (unpack.size - pixels);
        if (length <= 0) {
            return 0L;
        }
        if (unpacked == null || unpacked.capacity() < length) {
            org.lwjgl.system.MemoryUtil.memFree(unpacked);
            unpacked = org.lwjgl.system.MemoryUtil.memAlloc(length);
        }
        return BufferUploader.readBack(backend, unpack, pixels, unpacked.clear().limit(length))
                ? org.lwjgl.system.MemoryUtil.memAddress(unpacked) : 0L;
    }

    public static void glCopyTexImage2D(int target, int level, int internalFormat, int x, int y, int width, int height) {
        glTexImage2D(target, level, internalFormat, width, height, 0, GLPixelConverter.GL_RGBA, GLPixelConverter.GL_UNSIGNED_BYTE, null);
        glCopyTexSubImage2D(target, level, 0, 0, x, y, width, height);
    }

    public static void glDeleteFramebuffer(int name) {
        if (name == 0) {
            return;
        }
        translator().framebufferChanged(name);
        FramebufferCache.forget(name);
        state().deleteFramebuffer(name);
    }

    private static int boundRenderbuffer;

    public static void glBindRenderbuffer(int name) {
        boundRenderbuffer = name;
    }

    public static void glRenderbufferStorage(int samples, int internalFormat, int width, int height) {
        ActiniumGLState.GLTexture texture = state().texture(boundRenderbuffer);
        if (texture == null) {
            return;
        }
        if (width > 0 && height > 0) {
            TextureUploader.allocate(net.actinium.backend.VulkanBackend.require(), texture, internalFormat, width, height, samples);
        }
    }

    public static int glGetRenderbufferParameter(int name) {
        ActiniumGLState.GLTexture texture = state().texture(boundRenderbuffer);
        if (texture == null) {
            return 0;
        }
        return switch (name) {
            case 0x8D42 -> texture.width;
            case 0x8D43 -> texture.height;
            case 0x8CAB -> texture.samples > 1 ? texture.samples : 0;
            default -> 0;
        };
    }

    public static void glFramebufferRenderbuffer(int target, int attachment, int renderbuffer) {
        glFramebufferTexture2D(target, attachment, GLConstants.GL_TEXTURE_2D, renderbuffer, 0);
    }

    public static void glCopyTexImage1D(int target, int level, int internalFormat, int x, int y, int width) {
        TypedTextures.texImage1D(target, level, internalFormat, width, GLPixelConverter.GL_RGBA, GLPixelConverter.GL_UNSIGNED_BYTE, 0L);
        glCopyTexSubImage1D(target, level, 0, x, y, width);
    }

    public static int glGetTexLevelParameter(int target, int level, int name) {
        TypedTextures.Texture typed = TypedTextures.specified(target);
        if (typed != null) {
            boolean array = target == net.vulkanmod.gl.TypedImage.GL_TEXTURE_1D_ARRAY;
            if (level < 0 || level >= typed.levels()) {
                return 0;
            }
            return switch (name) {
                case 0x1000 -> typed.levelWidth(level);
                case 0x1001 -> array ? typed.layerCount(level) : typed.levelHeight(level);
                case 0x8071 -> array || net.vulkanmod.gl.TypedImage.isCubeFace(target) ? 1 : typed.layerCount(level);
                case 0x9106 -> typed.samples() > 1 ? typed.samples() : 0;
                default -> 0;
            };
        }
        ActiniumGLState.GLTexture texture = state().texture(state().boundTexture(state().activeTextureUnit()));
        if (texture == null) {
            return 0;
        }
        return switch (name) {
            case 0x1000 -> texture.width == 0 ? 0 : Math.max(1, texture.width >> level);
            case 0x1001 -> texture.height == 0 ? 0 : Math.max(1, texture.height >> level);
            case 0x8071 -> texture.width == 0 ? 0 : 1;
            case 0x1003 -> GLFormats.toSizedFormat(texture.internalFormat);
            default -> 0;
        };
    }

    public static void withProgram(int program, Runnable call) {
        int previous = state().boundProgram();
        state().useProgram(program);
        try {
            call.run();
        } finally {
            state().useProgram(previous);
        }
    }

    private static void reportUnsupported(String call) {
        long n = UNSUPPORTED_CALLS.incrementAndGet();
        if (n <= 8 || Long.bitCount(n) == 1) {
            LOGGER.warn("{} has no Vulkan translation (occurrence #{}). "
                    + "Switch actinium.interopMode to BRIDGE if a mod depends on it.", call, n);
        }
    }

    public static long unsupportedCallCount() {
        return UNSUPPORTED_CALLS.get();
    }
}
