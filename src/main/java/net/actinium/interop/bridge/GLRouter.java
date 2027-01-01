package net.actinium.interop.bridge;

import net.actinium.interop.ActiniumGL;
import net.actinium.interop.ActiniumGLState;
import net.actinium.interop.ConditionalRender;
import com.mojang.blaze3d.platform.GlStateManager;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.Object2IntLinkedOpenHashMap;
import net.actinium.interop.GLFormats;
import net.actinium.interop.GLPixelConverter;
import net.actinium.interop.PixelTransfer;
import net.actinium.interop.GpuQueries;
import net.actinium.interop.TransformFeedback;
import net.vulkanmod.gl.GlSamplers;
import net.vulkanmod.gl.VkGlBuffer;
import net.vulkanmod.gl.VkGlFramebuffer;
import net.vulkanmod.gl.VkGlProgram;
import net.vulkanmod.gl.VkGlShader;
import net.vulkanmod.gl.VkGlVertexArray;
import net.vulkanmod.gl.VkGlTexture;
import net.vulkanmod.vulkan.VRenderSystem;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.APIUtil;
import org.lwjgl.system.CallbackI;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Pointer;
import org.lwjgl.system.libffi.FFICIF;
import org.lwjgl.system.libffi.FFIType;
import org.lwjgl.vulkan.VK10;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.lwjgl.system.libffi.LibFFI.ffi_type_double;
import static org.lwjgl.system.libffi.LibFFI.ffi_type_float;
import static org.lwjgl.system.libffi.LibFFI.ffi_type_pointer;
import static org.lwjgl.system.libffi.LibFFI.ffi_type_sint32;
import static org.lwjgl.system.libffi.LibFFI.ffi_type_uint32;
import static org.lwjgl.system.libffi.LibFFI.ffi_type_uint8;
import static org.lwjgl.system.libffi.LibFFI.ffi_type_void;

public final class GLRouter {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/GLRouter");

    private static final int GL_VIEWPORT = 0x0BA2;
    private static final int GL_SCISSOR_BOX = 0x0C10;
    private static final int GL_POLYGON_OFFSET_FILL = 0x8037;
    private static final int GL_COLOR_LOGIC_OP = 0x0BF2;
    private static final int GL_FRONT_AND_BACK = 0x0408;
    private static final int GL_COLOR = 0x1800;
    private static final int GL_CURRENT_QUERY = 0x8865;
    private static final int GL_TIMESTAMP = 0x8E28;
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE_RECTANGLE = 0x84F5;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_RGBA8 = 0x8058;
    private static final int GL_R16 = 0x822A;
    private static final int GL_RG16 = 0x822C;
    private static final int GL_RGB16 = 0x8054;
    private static final int GL_RGBA16 = 0x805B;
    private static final int GL_R16F = 0x822D;
    private static final int GL_RG16F = 0x822F;
    private static final int GL_RGB16F = 0x881B;
    private static final int GL_RGBA16F = 0x881A;
    private static final int GL_R32F = 0x822E;
    private static final int GL_RG32F = 0x8230;
    private static final int GL_RGB32F = 0x8815;
    private static final int GL_RGBA32F = 0x8814;
    private static final int GL_RGB10_A2 = 0x8059;
    private static final int GL_R11F_G11F_B10F = 0x8C3A;
    private static final int GL_RGB9_E5 = 0x8C3D;
    private static final int GL_TEXTURE_BINDING_2D = 0x8069;
    private static final int GL_ACTIVE_TEXTURE = 0x84E0;
    private static final int GL_TEXTURE0 = 0x84C0;
    private static final int GL_DRAW_FRAMEBUFFER_BINDING = 0x8CA6;
    private static final int GL_READ_FRAMEBUFFER_BINDING = 0x8CAA;
    private static final int GL_PIXEL_UNPACK_BUFFER = 0x88EC;
    private static final int GL_PIXEL_UNPACK_BUFFER_BINDING = 0x88EF;
    private static final int GL_PIXEL_PACK_BUFFER = 0x88EB;
    private static final int GL_PIXEL_PACK_BUFFER_BINDING = 0x88ED;
    private static final int GL_BGRA = 0x80E1;
    private static final int GL_UNSIGNED_INT_8_8_8_8 = 0x8035;
    private static final int GL_UNSIGNED_INT_8_8_8_8_REV = 0x8367;
    private static final int GL_TEXTURE_INTERNAL_FORMAT = 0x1003;
    private static final int GL_TEXTURE_COMPRESSED_IMAGE_SIZE = 0x86A0;
    private static final int GL_TEXTURE_COMPRESSED = 0x86A1;
    private static final Set<Integer> DEPTH_FORMATS = Set.of(0x1902, 0x81A5, 0x81A6, 0x81A7, 0x8CAC, 0x84F9, 0x88F0, 0x8CAD);

    private static final List<Route> ROUTES = new ArrayList<>();
    private static final Int2IntOpenHashMap DRIVER_NAMES = new Int2IntOpenHashMap();
    private static final Set<String> FAILED = new HashSet<>();
    private static final LongArrayList DRIVER_TABLE = new LongArrayList();
    private static Object2IntLinkedOpenHashMap<String> slots;

    private static long genTextures;
    private static long deleteTextures;
    private static long bindTexture;
    private static long activeTexture;
    private static long texImage2D;
    private static long texSubImage2D;
    private static long texParameteri;
    private static long texParameterf;
    private static long generateMipmap;
    private static long pixelStorei;
    private static long getIntegerv;
    private static long getBooleanv;
    private static long getFloatv;
    private static long getError;
    private static final int GL_VIDMEM_TOTAL_NVX = 0x9048;
    private static final int GL_VIDMEM_AVAILABLE_NVX = 0x9049;
    private static final long DRIVER_QUERY_INTERVAL = 1_000_000_000L;
    private static final int[] vidmem = new int[2];
    private static final long[] vidmemTime = new long[2];
    private static long errorDrainTime;
    private static long getTexLevelParameteriv;
    private static long getTexImage;
    private static long compressedTexImage2D;
    private static long enable;
    private static long getIntegeri;
    private static long disable;
    private static long isEnabled;
    private static long scissor;
    private static long bindFramebuffer;
    private static long blitFramebuffer;
    private static final int GL_SCISSOR_TEST = 0x0C11;
    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_DEPTH_TEST = 0x0B71;
    private static final int GL_CULL_FACE = 0x0B44;
    private static final int GL_READ_FRAMEBUFFER = 0x8CA8;
    private static boolean scissorTest;
    private static final int[] scissorBox = new int[4];
    private static boolean readRouted = true;
    private static boolean drawRouted = true;

    private static boolean installed;
    private static boolean shaderRouting;
    private static boolean typedTargets;
    private static int stagedUploads;
    private static boolean reportedCompressed;

    private GLRouter() {
    }

    @FunctionalInterface
    private interface Handler {
        void call(long ret, long args);
    }

    private record Route(Field field, int slot, long driver, long stub) {
    }

    private record Stub(String name, FFICIF cif, Handler handler) implements CallbackI {
        @Override
        public FFICIF getCallInterface() {
            return this.cif;
        }

        @Override
        public void callback(long ret, long args) {
            try {
                this.handler.call(ret, args);
            } catch (Throwable t) {
                failed(this.name, t);
            }
        }
    }

    public static synchronized boolean install(GLCapabilities capabilities) {
        if (installed) {
            return true;
        }

        if (net.actinium.ActiniumMixinPlugin.rendererMode()) {
            try {
                installRendererRoutes(capabilities);
                applyRoutes(capabilities);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                LOGGER.warn("Could not route OpenGL calls into Actinium's renderer; they stay in the hidden context", e);
                restore(capabilities);
                return false;
            }
            installed = true;
            LOGGER.info("Routing {} OpenGL entry points into Actinium's renderer: textures, buffers, vertex arrays, state, "
                    + "shaders, programs, uniforms, framebuffers and draws that mods make through LWJGL directly", ROUTES.size());
            return true;
        }

        try {
            typedTargets = GLContextBridge.setting("glShaderRouting", true);
            genTextures = prepare(capabilities, "glGenTextures", (ret, args) -> genTextures(i(args, 0), p(args, 1)),
                    ffi_type_void, ffi_type_sint32, ffi_type_pointer);
            deleteTextures = prepare(capabilities, "glDeleteTextures", (ret, args) -> deleteTextures(i(args, 0), p(args, 1)),
                    ffi_type_void, ffi_type_sint32, ffi_type_pointer);
            bindTexture = prepare(capabilities, "glBindTexture", (ret, args) -> bindTexture(i(args, 0), i(args, 1)),
                    ffi_type_void, ffi_type_uint32, ffi_type_uint32);
            activeTexture = prepare(capabilities, "glActiveTexture", (ret, args) -> activeTexture(i(args, 0)),
                    ffi_type_void, ffi_type_uint32);
            texImage2D = prepare(capabilities, "glTexImage2D",
                    (ret, args) -> texImage2D(i(args, 0), i(args, 1), i(args, 2), i(args, 3), i(args, 4), i(args, 5),
                            i(args, 6), i(args, 7), p(args, 8)),
                    ffi_type_void, ffi_type_uint32, ffi_type_sint32, ffi_type_sint32, ffi_type_sint32, ffi_type_sint32,
                    ffi_type_sint32, ffi_type_uint32, ffi_type_uint32, ffi_type_pointer);
            texSubImage2D = prepare(capabilities, "glTexSubImage2D",
                    (ret, args) -> texSubImage2D(i(args, 0), i(args, 1), i(args, 2), i(args, 3), i(args, 4), i(args, 5),
                            i(args, 6), i(args, 7), p(args, 8)),
                    ffi_type_void, ffi_type_uint32, ffi_type_sint32, ffi_type_sint32, ffi_type_sint32, ffi_type_sint32,
                    ffi_type_sint32, ffi_type_uint32, ffi_type_uint32, ffi_type_pointer);
            texParameteri = prepare(capabilities, "glTexParameteri", (ret, args) -> texParameteri(i(args, 0), i(args, 1), i(args, 2)),
                    ffi_type_void, ffi_type_uint32, ffi_type_uint32, ffi_type_sint32);
            texParameterf = prepare(capabilities, "glTexParameterf", (ret, args) -> texParameterf(i(args, 0), i(args, 1), f(args, 2)),
                    ffi_type_void, ffi_type_uint32, ffi_type_uint32, ffi_type_float);
            generateMipmap = prepare(capabilities, "glGenerateMipmap", (ret, args) -> generateMipmap(i(args, 0)),
                    ffi_type_void, ffi_type_uint32);
            pixelStorei = prepare(capabilities, "glPixelStorei", (ret, args) -> pixelStorei(i(args, 0), i(args, 1)),
                    ffi_type_void, ffi_type_uint32, ffi_type_sint32);
            getIntegerv = prepare(capabilities, "glGetIntegerv", (ret, args) -> getIntegerv(i(args, 0), p(args, 1)),
                    ffi_type_void, ffi_type_uint32, ffi_type_pointer);
            getError = prepare(capabilities, "glGetError", (ret, args) -> APIUtil.apiClosureRet(ret, getError()),
                    ffi_type_uint32);
            getTexLevelParameteriv = prepare(capabilities, "glGetTexLevelParameteriv",
                    (ret, args) -> getTexLevelParameteriv(i(args, 0), i(args, 1), i(args, 2), p(args, 3)),
                    ffi_type_void, ffi_type_uint32, ffi_type_sint32, ffi_type_uint32, ffi_type_pointer);
            getTexImage = prepare(capabilities, "glGetTexImage",
                    (ret, args) -> getTexImage(i(args, 0), i(args, 1), i(args, 2), i(args, 3), p(args, 4)),
                    ffi_type_void, ffi_type_uint32, ffi_type_sint32, ffi_type_uint32, ffi_type_uint32, ffi_type_pointer);
            compressedTexImage2D = prepare(capabilities, "glCompressedTexImage2D",
                    (ret, args) -> compressedTexImage2D(i(args, 0), i(args, 1), i(args, 2), i(args, 3), i(args, 4), i(args, 5),
                            i(args, 6), p(args, 7)),
                    ffi_type_void, ffi_type_uint32, ffi_type_sint32, ffi_type_uint32, ffi_type_sint32, ffi_type_sint32,
                    ffi_type_sint32, ffi_type_sint32, ffi_type_pointer);
            enable = prepare(capabilities, "glEnable", (ret, args) -> setCapability(i(args, 0), true),
                    ffi_type_void, ffi_type_uint32);
            disable = prepare(capabilities, "glDisable", (ret, args) -> setCapability(i(args, 0), false),
                    ffi_type_void, ffi_type_uint32);
            isEnabled = prepare(capabilities, "glIsEnabled", (ret, args) -> APIUtil.apiClosureRetP(ret, isCapabilityEnabled(i(args, 0)) ? 1L : 0L),
                    ffi_type_uint8, ffi_type_uint32);
            scissor = prepare(capabilities, "glScissor", (ret, args) -> scissor(i(args, 0), i(args, 1), i(args, 2), i(args, 3)),
                    ffi_type_void, ffi_type_sint32, ffi_type_sint32, ffi_type_sint32, ffi_type_sint32);
            bindFramebuffer = prepare(capabilities, "glBindFramebuffer", (ret, args) -> bindFramebuffer(i(args, 0), i(args, 1)),
                    ffi_type_void, ffi_type_uint32, ffi_type_uint32);
            blitFramebuffer = prepare(capabilities, "glBlitFramebuffer",
                    (ret, args) -> blitFramebuffer(i(args, 0), i(args, 1), i(args, 2), i(args, 3), i(args, 4), i(args, 5),
                            i(args, 6), i(args, 7), i(args, 8), i(args, 9)),
                    ffi_type_void, ffi_type_sint32, ffi_type_sint32, ffi_type_sint32, ffi_type_sint32, ffi_type_sint32,
                    ffi_type_sint32, ffi_type_sint32, ffi_type_sint32, ffi_type_uint32, ffi_type_uint32);
            prepare(capabilities, "glClear", (ret, args) -> VRenderSystem.clear(i(args, 0)),
                    ffi_type_void, ffi_type_uint32);
            prepare(capabilities, "glClearColor", (ret, args) -> VRenderSystem.setClearColor(f(args, 0), f(args, 1), f(args, 2), f(args, 3)),
                    ffi_type_void, ffi_type_float, ffi_type_float, ffi_type_float, ffi_type_float);
            prepare(capabilities, "glClearDepth", (ret, args) -> VRenderSystem.clearDepth(d(args, 0)),
                    ffi_type_void, ffi_type_double);

            if (typedTargets) {
                installTypedTextureRoutes(capabilities);
            }

            if (GLContextBridge.setting("glShaderRouting", true)) {
                installShaderRoutes(capabilities);
                installDirectAccessRoutes(capabilities);
                installStateRoutes(capabilities);
                installObjectRoutes(capabilities, false);
                shaderRouting = true;
            }

            applyRoutes(capabilities);
            hideCapabilities(capabilities, UNSERVED);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LOGGER.warn("Could not route OpenGL texture calls into the renderer; they stay in the hidden context", e);
            restore(capabilities);
            return false;
        }

        installed = true;
        LOGGER.info("Routing {} OpenGL entry points into the Vulkan renderer: 2D textures, readback, clears and error "
                + "queries, scissor and blend/depth/cull switches, framebuffer binds and blits{} that mods make through "
                + "LWJGL directly now reach the same objects as GlStateManager's. "
                + "Other texture targets stay in the hidden context.", ROUTES.size(),
                shaderRouting ? ", plus shaders, programs, uniforms, buffers, vertex arrays, image units and draws" : "");
        return true;
    }

    private static void installTypedTextureRoutes(GLCapabilities c) throws ReflectiveOperationException {
        FFIType v = ffi_type_void;
        FFIType u = ffi_type_uint32;
        FFIType s = ffi_type_sint32;
        FFIType ptr = ffi_type_pointer;
        prepare(c, "glTexImage1D", (ret, a) -> GLTextureTargets.texImage1D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 5), i(a, 6), p(a, 7)),
                v, u, s, s, s, s, u, u, ptr);
        prepare(c, "glTexSubImage1D", (ret, a) -> GLTextureTargets.texSubImage1D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5), p(a, 6)),
                v, u, s, s, s, u, u, ptr);
        prepare(c, "glTexImage3D", (ret, a) -> GLTextureTargets.texImage3D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5), i(a, 7), i(a, 8), p(a, 9)),
                v, u, s, s, s, s, s, s, u, u, ptr);
        prepare(c, "glTexSubImage3D", (ret, a) -> GLTextureTargets.texSubImage3D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5), i(a, 6), i(a, 7),
                i(a, 8), i(a, 9), p(a, 10)), v, u, s, s, s, s, s, s, s, u, u, ptr);
        prepare(c, "glTexStorage1D", (ret, a) -> texStorage(i(a, 0), i(a, 1), i(a, 2), i(a, 3), 1, 1), v, u, s, u, s);
        prepare(c, "glTexStorage2D", (ret, a) -> texStorage(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), 1), v, u, s, u, s, s);
        prepare(c, "glTexStorage3D", (ret, a) -> texStorage(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5)), v, u, s, u, s, s, s);
        prepare(c, "glTexImage2DMultisample", (ret, a) -> GLTextureTargets.texStorageMultisample(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), 1),
                v, u, s, s, s, s, ffi_type_uint8);
        prepare(c, "glTexStorage2DMultisample", (ret, a) -> GLTextureTargets.texStorageMultisample(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), 1),
                v, u, s, u, s, s, ffi_type_uint8);
        prepare(c, "glTexImage3DMultisample", (ret, a) -> GLTextureTargets.texStorageMultisample(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5)),
                v, u, s, s, s, s, s, ffi_type_uint8);
        prepare(c, "glTexStorage3DMultisample", (ret, a) -> GLTextureTargets.texStorageMultisample(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5)),
                v, u, s, u, s, s, s, ffi_type_uint8);
        prepare(c, "glDrawBuffers", (ret, a) -> GLTextureTargets.drawBuffers(i(a, 0), p(a, 1)), v, s, ptr);
        prepare(c, "glDrawBuffer", (ret, a) -> GLTextureTargets.drawBuffer(i(a, 0)), v, u);
        prepare(c, "glFramebufferTexture2D", (ret, a) -> GLTextureTargets.attach(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), -1), v, u, u, u, u, s);
        prepare(c, "glFramebufferTexture1D", (ret, a) -> GLTextureTargets.attach(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), 0), v, u, u, u, u, s);
        prepare(c, "glFramebufferTexture3D", (ret, a) -> GLTextureTargets.attach(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5)), v, u, u, u, u, s, s);
        prepare(c, "glFramebufferTexture", (ret, a) -> GLTextureTargets.attach(i(a, 0), i(a, 1), 0, i(a, 2), i(a, 3), net.vulkanmod.gl.TypedImage.LAYERED), v, u, u, u, s);
        prepare(c, "glFramebufferTextureLayer", (ret, a) -> GLTextureTargets.attach(i(a, 0), i(a, 1), 0, i(a, 2), i(a, 3), i(a, 4)), v, u, u, u, s, s);
        prepare(c, "glTexBuffer", (ret, a) -> GLTextureTargets.texBuffer(i(a, 1), i(a, 2), 0L, 0L), v, u, u, u);
        prepare(c, "glTexBufferRange", (ret, a) -> GLTextureTargets.texBuffer(i(a, 1), i(a, 2), p(a, 3), p(a, 4)), v, u, u, u, ptr, ptr);
    }

    private static void texStorage(int target, int levels, int internalFormat, int width, int height, int depth) {
        if (target == GL_TEXTURE_RECTANGLE) {
            target = GL_TEXTURE_2D;
        }

        if (GLTextureTargets.handles(target)) {
            GLTextureTargets.texStorage(target, levels, internalFormat, width, height, depth);
            return;
        }

        if (target == GL_TEXTURE_2D) {
            int w = width;
            int h = height;
            for (int level = 0; level < Math.max(1, levels); level++) {
                texImage2D(target, level, internalFormat, w, h, 0, GLTextureTargets.isInteger(internalFormat) ? 0x8D99 : 0x1908,
                        GLTextureTargets.isInteger(internalFormat) ? 0x1404 : 0x1401, 0L);
                w = Math.max(1, w / 2);
                h = Math.max(1, h / 2);
            }
        }
    }

    private static int pixelBytes(int width, int height, int format, int type) {
        if (width <= 0 || height <= 0) {
            return 0;
        }
        return net.actinium.interop.GLPixelConverter.startOffset(width, format, type)
                + (height - 1) * net.actinium.interop.GLPixelConverter.rowStride(width, format, type)
                + width * net.actinium.interop.GLPixelConverter.bytesPerPixel(format, type);
    }

    private static ByteBuffer pixels(long pointer, int width, int height, int format, int type) {
        long address = net.actinium.interop.ActiniumGL.unpackPointer(pointer);
        return address == 0L ? null : MemoryUtil.memByteBuffer(address, pixelBytes(width, height, format, type));
    }

    private static long unpack(long pointer) {
        return net.actinium.interop.ActiniumGL.unpackPointer(pointer);
    }

    private static void installRendererRoutes(GLCapabilities c) throws ReflectiveOperationException {
        FFIType v = ffi_type_void;
        FFIType u = ffi_type_uint32;
        FFIType s = ffi_type_sint32;
        FFIType p = ffi_type_pointer;
        FFIType fl = ffi_type_float;
        FFIType b = ffi_type_uint8;
        prepare(c, "glGenTextures", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                MemoryUtil.memPutInt(p(a, 1) + n * 4L, net.actinium.interop.ActiniumGL.glGenTextures());
            }
        }, v, s, p);
        prepare(c, "glDeleteTextures", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                net.actinium.interop.ActiniumGL.glDeleteTexture(MemoryUtil.memGetInt(p(a, 1) + n * 4L));
            }
        }, v, s, p);
        prepare(c, "glBindTexture", (ret, a) -> net.actinium.interop.ActiniumGL.glBindTexture(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glActiveTexture", (ret, a) -> net.actinium.interop.ActiniumGL.glActiveTexture(i(a, 0)), v, u);
        prepare(c, "glTexParameteri", (ret, a) -> net.actinium.interop.ActiniumGL.glTexParameteri(i(a, 0), i(a, 1), i(a, 2)), v, u, u, s);
        prepare(c, "glTexParameterfv", (ret, a) -> net.actinium.interop.ActiniumGL.glTexParameterfv(i(a, 0), i(a, 1), new float[]{
                MemoryUtil.memGetFloat(p(a, 2)), i(a, 1) == 0x1004 ? MemoryUtil.memGetFloat(p(a, 2) + 4) : 0f,
                i(a, 1) == 0x1004 ? MemoryUtil.memGetFloat(p(a, 2) + 8) : 0f, i(a, 1) == 0x1004 ? MemoryUtil.memGetFloat(p(a, 2) + 12) : 0f}), v, u, u, p);
        prepare(c, "glTexParameteriv", (ret, a) -> net.actinium.interop.ActiniumGL.glTexParameterfv(i(a, 0), i(a, 1), new float[]{
                MemoryUtil.memGetInt(p(a, 2)), i(a, 1) == 0x1004 ? MemoryUtil.memGetInt(p(a, 2) + 4) : 0,
                i(a, 1) == 0x1004 ? MemoryUtil.memGetInt(p(a, 2) + 8) : 0, i(a, 1) == 0x1004 ? MemoryUtil.memGetInt(p(a, 2) + 12) : 0}), v, u, u, p);
        prepare(c, "glTexImage2D", (ret, a) -> net.actinium.interop.ActiniumGL.glTexImage2D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5), i(a, 6), i(a, 7),
                pixels(p(a, 8), i(a, 3), i(a, 4), i(a, 6), i(a, 7))),
                v, u, s, s, s, s, s, u, u, p);
        prepare(c, "glTexSubImage2D", (ret, a) -> {
            ByteBuffer data = pixels(p(a, 8), i(a, 4), i(a, 5), i(a, 6), i(a, 7));
            if (data != null) {
                net.actinium.interop.ActiniumGL.glTexSubImage2D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5), i(a, 6), i(a, 7), data);
            }
        }, v, u, s, s, s, s, s, u, u, p);
        prepare(c, "glTexParameterf", (ret, a) -> net.actinium.interop.ActiniumGL.glTexParameteri(i(a, 0), i(a, 1), (int) f(a, 2)), v, u, u, fl);
        prepare(c, "glGenerateMipmap", (ret, a) -> net.actinium.interop.ActiniumGL.glGenerateMipmap(i(a, 0)), v, u);
        prepare(c, "glPixelStorei", (ret, a) -> net.actinium.interop.ActiniumGL.glPixelStorei(i(a, 0), i(a, 1)), v, u, s);
        prepare(c, "glTexImage1D", (ret, a) -> net.actinium.interop.ActiniumGL.glTexImage1D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 5), i(a, 6), unpack(p(a, 7))),
                v, u, s, s, s, s, u, u, p);
        prepare(c, "glTexSubImage1D", (ret, a) -> net.actinium.interop.ActiniumGL.glTexSubImage1D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5), unpack(p(a, 6))),
                v, u, s, s, s, u, u, p);
        prepare(c, "glTexImage3D", (ret, a) -> net.actinium.interop.ActiniumGL.glTexImage3D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5), i(a, 7), i(a, 8), unpack(p(a, 9))),
                v, u, s, s, s, s, s, s, u, u, p);
        prepare(c, "glTexSubImage3D", (ret, a) -> net.actinium.interop.ActiniumGL.glTexSubImage3D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5), i(a, 6), i(a, 7),
                i(a, 8), i(a, 9), unpack(p(a, 10))), v, u, s, s, s, s, s, s, s, u, u, p);
        prepare(c, "glTexStorage1D", (ret, a) -> net.actinium.interop.ActiniumGL.glTexStorage(i(a, 0), i(a, 1), i(a, 2), i(a, 3), 1, 1), v, u, s, u, s);
        prepare(c, "glTexStorage2D", (ret, a) -> net.actinium.interop.ActiniumGL.glTexStorage(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), 1), v, u, s, u, s, s);
        prepare(c, "glTexStorage3D", (ret, a) -> net.actinium.interop.ActiniumGL.glTexStorage(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5)), v, u, s, u, s, s, s);
        prepare(c, "glTexImage2DMultisample", (ret, a) -> net.actinium.interop.ActiniumGL.glTexStorageMultisample(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), 1),
                v, u, s, s, s, s, b);
        prepare(c, "glTexStorage2DMultisample", (ret, a) -> net.actinium.interop.ActiniumGL.glTexStorageMultisample(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), 1),
                v, u, s, u, s, s, b);
        prepare(c, "glTexImage3DMultisample", (ret, a) -> net.actinium.interop.ActiniumGL.glTexStorageMultisample(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5)),
                v, u, s, s, s, s, s, b);
        prepare(c, "glTexStorage3DMultisample", (ret, a) -> net.actinium.interop.ActiniumGL.glTexStorageMultisample(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5)),
                v, u, s, u, s, s, s, b);
        prepare(c, "glTexBuffer", (ret, a) -> net.actinium.interop.ActiniumGL.glTexBuffer(i(a, 1), i(a, 2), 0L, 0L), v, u, u, u);
        prepare(c, "glTexBufferRange", (ret, a) -> net.actinium.interop.ActiniumGL.glTexBuffer(i(a, 1), i(a, 2), p(a, 3), p(a, 4)), v, u, u, u, p, p);
        prepare(c, "glGenBuffers", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                MemoryUtil.memPutInt(p(a, 1) + n * 4L, net.actinium.interop.ActiniumGL.glGenBuffers());
            }
        }, v, s, p);
        prepare(c, "glBindBuffer", (ret, a) -> net.actinium.interop.ActiniumGL.glBindBuffer(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glBufferData", (ret, a) -> {
            if (p(a, 2) != 0L) {
                net.actinium.interop.ActiniumGL.glBufferData(i(a, 0), MemoryUtil.memByteBuffer(p(a, 2), (int) p(a, 1)), i(a, 3));
                return;
            }
            net.actinium.interop.ActiniumGL.glBufferData(i(a, 0), p(a, 1), i(a, 3));
        }, v, u, p, p, u);
        prepare(c, "glBufferSubData", (ret, a) -> net.actinium.interop.ActiniumGL.glBufferSubData(i(a, 0), p(a, 1), MemoryUtil.memByteBuffer(p(a, 3), (int) p(a, 2))), v, u, p, p, p);
        prepare(c, "glGenVertexArrays", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                MemoryUtil.memPutInt(p(a, 1) + n * 4L, net.actinium.interop.ActiniumGL.glGenVertexArrays());
            }
        }, v, s, p);
        prepare(c, "glBindVertexArray", (ret, a) -> net.actinium.interop.ActiniumGL.glBindVertexArray(i(a, 0)), v, u);
        prepare(c, "glVertexAttribPointer", (ret, a) -> net.actinium.interop.ActiniumGL.glVertexAttribPointer(i(a, 0), i(a, 1), i(a, 2), (i(a, 3) & 0xFF) != 0, i(a, 4), p(a, 5)), v, u, s, u, b, s, p);
        prepare(c, "glEnableVertexAttribArray", (ret, a) -> net.actinium.interop.ActiniumGL.glEnableVertexAttribArray(i(a, 0)), v, u);
        prepare(c, "glDisableVertexAttribArray", (ret, a) -> net.actinium.interop.ActiniumGL.glDisableVertexAttribArray(i(a, 0)), v, u);
        prepare(c, "glEnable", (ret, a) -> net.actinium.interop.ActiniumGL.glEnable(i(a, 0)), v, u);
        prepare(c, "glDisable", (ret, a) -> net.actinium.interop.ActiniumGL.glDisable(i(a, 0)), v, u);
        prepare(c, "glBlendFunc", (ret, a) -> net.actinium.interop.ActiniumGL.glBlendFunc(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glBlendFuncSeparate", (ret, a) -> net.actinium.interop.ActiniumGL.glBlendFuncSeparate(i(a, 0), i(a, 1), i(a, 2), i(a, 3)), v, u, u, u, u);
        prepare(c, "glDepthFunc", (ret, a) -> net.actinium.interop.ActiniumGL.glDepthFunc(i(a, 0)), v, u);
        prepare(c, "glDepthMask", (ret, a) -> net.actinium.interop.ActiniumGL.glDepthMask((i(a, 0) & 0xFF) != 0), v, b);
        prepare(c, "glColorMask", (ret, a) -> net.actinium.interop.ActiniumGL.glColorMask((i(a, 0) & 0xFF) != 0, (i(a, 1) & 0xFF) != 0, (i(a, 2) & 0xFF) != 0, (i(a, 3) & 0xFF) != 0), v, b, b, b, b);
        prepare(c, "glCullFace", (ret, a) -> net.actinium.interop.ActiniumGL.glCullFace(i(a, 0)), v, u);
        prepare(c, "glViewport", (ret, a) -> net.actinium.interop.ActiniumGL.glViewport(i(a, 0), i(a, 1), i(a, 2), i(a, 3)), v, s, s, s, s);
        prepare(c, "glScissor", (ret, a) -> net.actinium.interop.ActiniumGL.glScissor(i(a, 0), i(a, 1), i(a, 2), i(a, 3)), v, s, s, s, s);
        prepare(c, "glCreateShader", (ret, a) -> APIUtil.apiClosureRet(ret, net.actinium.interop.ActiniumGL.glCreateShader(i(a, 0))), u, u);
        prepare(c, "glShaderSource", (ret, a) -> {
            StringBuilder source = new StringBuilder();
            for (int n = 0; n < i(a, 1); n++) {
                long text = MemoryUtil.memGetAddress(p(a, 2) + (long) n * Pointer.POINTER_SIZE);
                int length = p(a, 3) == 0L ? -1 : MemoryUtil.memGetInt(p(a, 3) + n * 4L);
                if (text != 0L) {
                    source.append(length < 0 ? MemoryUtil.memUTF8(text) : MemoryUtil.memUTF8(text, length));
                }
            }
            net.actinium.interop.ActiniumGL.glShaderSource(i(a, 0), source);
        }, v, u, s, p, p);
        prepare(c, "glCompileShader", (ret, a) -> net.actinium.interop.ActiniumGL.glCompileShader(i(a, 0)), v, u);
        prepare(c, "glGetShaderiv", (ret, a) -> MemoryUtil.memPutInt(p(a, 2), net.actinium.interop.ActiniumGL.glGetShaderi(i(a, 0), i(a, 1))), v, u, u, p);
        prepare(c, "glGetShaderInfoLog", (ret, a) -> GLShaderRoutes.writeLog(net.actinium.interop.ActiniumGL.glGetShaderInfoLog(i(a, 0)), i(a, 1), p(a, 2), p(a, 3)), v, u, s, p, p);
        prepare(c, "glDeleteShader", (ret, a) -> net.actinium.interop.ActiniumGL.glDeleteShader(i(a, 0)), v, u);
        prepare(c, "glCreateProgram", (ret, a) -> APIUtil.apiClosureRet(ret, net.actinium.interop.ActiniumGL.glCreateProgram()), u);
        prepare(c, "glAttachShader", (ret, a) -> net.actinium.interop.ActiniumGL.glAttachShader(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glDetachShader", (ret, a) -> net.actinium.interop.ActiniumGL.glDetachShader(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glBindAttribLocation", (ret, a) -> net.actinium.interop.ActiniumGL.glBindAttribLocation(i(a, 0), i(a, 1), MemoryUtil.memUTF8(p(a, 2))), v, u, u, p);
        prepare(c, "glLinkProgram", (ret, a) -> net.actinium.interop.ActiniumGL.glLinkProgram(i(a, 0)), v, u);
        prepare(c, "glValidateProgram", (ret, a) -> net.actinium.interop.ActiniumGL.glValidateProgram(i(a, 0)), v, u);
        prepare(c, "glGetProgramiv", (ret, a) -> MemoryUtil.memPutInt(p(a, 2), net.actinium.interop.ActiniumGL.glGetProgrami(i(a, 0), i(a, 1))), v, u, u, p);
        prepare(c, "glGetProgramInfoLog", (ret, a) -> GLShaderRoutes.writeLog(net.actinium.interop.ActiniumGL.glGetProgramInfoLog(i(a, 0)), i(a, 1), p(a, 2), p(a, 3)), v, u, s, p, p);
        prepare(c, "glDeleteProgram", (ret, a) -> net.actinium.interop.ActiniumGL.glDeleteProgram(i(a, 0)), v, u);
        prepare(c, "glGetUniformLocation", (ret, a) -> APIUtil.apiClosureRet(ret, net.actinium.interop.ActiniumGL.glGetUniformLocation(i(a, 0), MemoryUtil.memUTF8(p(a, 1)))), s, u, p);
        prepare(c, "glGetAttribLocation", (ret, a) -> APIUtil.apiClosureRet(ret, net.actinium.interop.ActiniumGL.glGetAttribLocation(i(a, 0), MemoryUtil.memUTF8(p(a, 1)))), s, u, p);
        prepare(c, "glUseProgram", (ret, a) -> net.actinium.interop.ActiniumGL.glUseProgram(i(a, 0)), v, u);
        prepare(c, "glUniform1i", (ret, a) -> net.actinium.interop.ActiniumGL.glUniform1i(i(a, 0), i(a, 1)), v, s, s);
        prepare(c, "glUniform1f", (ret, a) -> net.actinium.interop.ActiniumGL.glUniform1f(i(a, 0), f(a, 1)), v, s, fl);
        prepare(c, "glUniform2f", (ret, a) -> net.actinium.interop.ActiniumGL.glUniform2f(i(a, 0), f(a, 1), f(a, 2)), v, s, fl, fl);
        prepare(c, "glUniform3f", (ret, a) -> net.actinium.interop.ActiniumGL.glUniform3f(i(a, 0), f(a, 1), f(a, 2), f(a, 3)), v, s, fl, fl, fl);
        prepare(c, "glUniform4f", (ret, a) -> net.actinium.interop.ActiniumGL.glUniform4f(i(a, 0), f(a, 1), f(a, 2), f(a, 3), f(a, 4)), v, s, fl, fl, fl, fl);
        prepare(c, "glUniform2i", (ret, a) -> net.actinium.interop.ActiniumGL.glUniform1iv(i(a, 0), java.nio.IntBuffer.wrap(new int[]{i(a, 1), i(a, 2)})), v, s, s, s);
        prepare(c, "glUniform3i", (ret, a) -> net.actinium.interop.ActiniumGL.glUniform1iv(i(a, 0), java.nio.IntBuffer.wrap(new int[]{i(a, 1), i(a, 2), i(a, 3)})), v, s, s, s, s);
        prepare(c, "glUniform4i", (ret, a) -> net.actinium.interop.ActiniumGL.glUniform1iv(i(a, 0), java.nio.IntBuffer.wrap(new int[]{i(a, 1), i(a, 2), i(a, 3), i(a, 4)})), v, s, s, s, s, s);
        for (int n = 1; n <= 4; n++) {
            int components = n;
            prepare(c, "glUniform" + n + "fv", (ret, a) -> net.actinium.interop.ActiniumGL.glUniform1fv(i(a, 0), MemoryUtil.memFloatBuffer(p(a, 2), i(a, 1) * components)), v, s, s, p);
            prepare(c, "glUniform" + n + "iv", (ret, a) -> net.actinium.interop.ActiniumGL.glUniform1iv(i(a, 0), MemoryUtil.memIntBuffer(p(a, 2), i(a, 1) * components)), v, s, s, p);
            prepare(c, "glUniform" + n + "uiv", (ret, a) -> net.actinium.interop.ActiniumGL.glUniform1iv(i(a, 0), MemoryUtil.memIntBuffer(p(a, 2), i(a, 1) * components)), v, s, s, p);
        }
        prepare(c, "glUniform1ui", (ret, a) -> net.actinium.interop.ActiniumGL.glUniform1iv(i(a, 0), java.nio.IntBuffer.wrap(new int[]{i(a, 1)})), v, s, u);
        prepare(c, "glUniform2ui", (ret, a) -> net.actinium.interop.ActiniumGL.glUniform1iv(i(a, 0), java.nio.IntBuffer.wrap(new int[]{i(a, 1), i(a, 2)})), v, s, u, u);
        prepare(c, "glUniform3ui", (ret, a) -> net.actinium.interop.ActiniumGL.glUniform1iv(i(a, 0), java.nio.IntBuffer.wrap(new int[]{i(a, 1), i(a, 2), i(a, 3)})), v, s, u, u, u);
        prepare(c, "glUniform4ui", (ret, a) -> net.actinium.interop.ActiniumGL.glUniform1iv(i(a, 0), java.nio.IntBuffer.wrap(new int[]{i(a, 1), i(a, 2), i(a, 3), i(a, 4)})), v, s, u, u, u, u);
        prepare(c, "glUniformMatrix2fv", (ret, a) -> net.actinium.interop.ActiniumGL.glUniformMatrix2fv(i(a, 0), (i(a, 2) & 0xFF) != 0, MemoryUtil.memFloatBuffer(p(a, 3), i(a, 1) * 4)), v, s, s, b, p);
        prepare(c, "glUniformMatrix3fv", (ret, a) -> net.actinium.interop.ActiniumGL.glUniformMatrix3fv(i(a, 0), (i(a, 2) & 0xFF) != 0, MemoryUtil.memFloatBuffer(p(a, 3), i(a, 1) * 9)), v, s, s, b, p);
        prepare(c, "glUniformMatrix4fv", (ret, a) -> net.actinium.interop.ActiniumGL.glUniformMatrix4fv(i(a, 0), (i(a, 2) & 0xFF) != 0, MemoryUtil.memFloatBuffer(p(a, 3), i(a, 1) * 16)), v, s, s, b, p);
        prepare(c, "glGenFramebuffers", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                MemoryUtil.memPutInt(p(a, 1) + n * 4L, net.actinium.renderer.GlEmulation.genFramebuffer());
            }
        }, v, s, p);
        prepare(c, "glClear", (ret, a) -> net.actinium.renderer.GlEmulation.clear(i(a, 0)), v, u);
        prepare(c, "glClearColor", (ret, a) -> net.actinium.renderer.GlEmulation.clearColor(f(a, 0), f(a, 1), f(a, 2), f(a, 3)), v, fl, fl, fl, fl);
        prepare(c, "glClearDepth", (ret, a) -> net.actinium.renderer.GlEmulation.clearDepth(d(a, 0)), v, ffi_type_double);
        prepare(c, "glClearDepthf", (ret, a) -> net.actinium.renderer.GlEmulation.clearDepth(f(a, 0)), v, fl);
        prepare(c, "glBlendEquation", (ret, a) -> net.actinium.renderer.GlEmulation.blendEquation(i(a, 0)), v, u);
        prepare(c, "glPolygonMode", (ret, a) -> net.actinium.renderer.GlEmulation.polygonMode(i(a, 1)), v, u, u);
        prepare(c, "glBindFramebuffer", (ret, a) -> net.actinium.interop.ActiniumGL.glBindFramebuffer(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glFramebufferTexture2D", (ret, a) -> net.actinium.interop.ActiniumGL.glFramebufferTexture2D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4)), v, u, u, u, u, s);
        prepare(c, "glDrawBuffers", (ret, a) -> net.actinium.interop.ActiniumGL.glDrawBuffers(GLTextureTargets.readBuffers(i(a, 0), p(a, 1))), v, s, p);
        prepare(c, "glDrawBuffer", (ret, a) -> {
            int buffer = i(a, 0);
            if (buffer == 0 || buffer >= 0x8CE0 && buffer <= 0x8CE7) {
                net.actinium.interop.ActiniumGL.glDrawBuffers(buffer == 0 ? new int[0] : new int[]{buffer});
            }
        }, v, u);
        prepare(c, "glBlitFramebuffer", (ret, a) -> net.actinium.interop.ActiniumGL.glBlitFramebuffer(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5),
                i(a, 6), i(a, 7), i(a, 8), i(a, 9)), v, s, s, s, s, s, s, s, s, u, u);
        prepare(c, "glFramebufferTexture1D", (ret, a) -> net.actinium.interop.ActiniumGL.glFramebufferTextureLayer(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), 0), v, u, u, u, u, s);
        prepare(c, "glFramebufferTexture3D", (ret, a) -> net.actinium.interop.ActiniumGL.glFramebufferTextureLayer(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5)), v, u, u, u, u, s, s);
        prepare(c, "glFramebufferTexture", (ret, a) -> net.actinium.interop.ActiniumGL.glFramebufferTextureLayer(i(a, 0), i(a, 1), 0, i(a, 2), i(a, 3), net.vulkanmod.gl.TypedImage.LAYERED), v, u, u, u, s);
        prepare(c, "glFramebufferTextureLayer", (ret, a) -> net.actinium.interop.ActiniumGL.glFramebufferTextureLayer(i(a, 0), i(a, 1), 0, i(a, 2), i(a, 3), i(a, 4)), v, u, u, u, s, s);
        prepare(c, "glDrawArrays", (ret, a) -> net.actinium.interop.ActiniumGL.glDrawArrays(i(a, 0), i(a, 1), i(a, 2)), v, u, s, s);
        prepare(c, "glDrawElements", (ret, a) -> net.actinium.interop.ActiniumGL.glDrawElements(i(a, 0), i(a, 1), i(a, 2), p(a, 3)), v, u, s, u, p);
        prepare(c, "glDrawElementsInstanced", (ret, a) -> net.actinium.interop.ActiniumGL.glDrawElementsInstanced(i(a, 0), i(a, 1), i(a, 2), p(a, 3), i(a, 4)), v, u, s, u, p, s);
        prepare(c, "glBindBufferBase", (ret, a) -> net.actinium.interop.ActiniumGL.glBindBufferRange(i(a, 0), i(a, 1), i(a, 2), 0L, 0L), v, u, u, u);
        prepare(c, "glBindBufferRange", (ret, a) -> net.actinium.interop.ActiniumGL.glBindBufferRange(i(a, 0), i(a, 1), i(a, 2), p(a, 3), p(a, 4)), v, u, u, u, p, p);
        prepare(c, "glBindImageTexture", (ret, a) -> net.actinium.interop.ActiniumGL.glBindImageTexture(i(a, 0), i(a, 1), i(a, 2)), v, u, u, s, b, s, u, u);
        prepare(c, "glGetBufferSubData", (ret, a) -> net.actinium.interop.ActiniumGL.glGetBufferSubData(i(a, 0), p(a, 1), MemoryUtil.memByteBuffer(p(a, 3), (int) p(a, 2))), v, u, p, p, p);
        prepare(c, "glGetUniformBlockIndex", (ret, a) -> {
            int index = net.actinium.interop.ActiniumGL.glGetBlockIndex(i(a, 0), MemoryUtil.memUTF8(p(a, 1)), false);
            APIUtil.apiClosureRet(ret, index < 0 ? 0xFFFFFFFF : index);
        }, u, u, p);
        prepare(c, "glUniformBlockBinding", (ret, a) -> net.actinium.interop.ActiniumGL.glBlockBinding(i(a, 0), i(a, 1), i(a, 2), false), v, u, u, u);
        prepare(c, "glShaderStorageBlockBinding", (ret, a) -> net.actinium.interop.ActiniumGL.glBlockBinding(i(a, 0), i(a, 1), i(a, 2), true), v, u, u, u);
        prepare(c, "glGetActiveUniformBlockiv", (ret, a) -> {
            if (i(a, 2) == 0x8A40) {
                MemoryUtil.memPutInt(p(a, 3), net.actinium.interop.ActiniumGL.glUniformBlockSize(i(a, 0), i(a, 1)));
            } else {
                MemoryUtil.memPutInt(p(a, 3), 0);
            }
        }, v, u, u, u, p);
        prepare(c, "glGetProgramResourceIndex", (ret, a) -> {
            int index = i(a, 1) == 0x92E6 || i(a, 1) == 0x92E2
                    ? net.actinium.interop.ActiniumGL.glGetBlockIndex(i(a, 0), MemoryUtil.memUTF8(p(a, 2)), i(a, 1) == 0x92E6) : -1;
            APIUtil.apiClosureRet(ret, index < 0 ? 0xFFFFFFFF : index);
        }, u, u, u, p);
        prepare(c, "glMemoryBarrier", (ret, a) -> { }, v, u);
        prepare(c, "glGetError", (ret, a) -> APIUtil.apiClosureRet(ret, net.actinium.interop.ActiniumGL.glGetError()), u);
        installRendererBufferRoutes(c);
        installRendererStateRoutes(c);
        installRendererDrawRoutes(c);
        installObjectRoutes(c, true);
        reportUnroutedCalls(c);
    }

    private static long syncCounter;

    private static void installRendererBufferRoutes(GLCapabilities c) throws ReflectiveOperationException {
        FFIType v = ffi_type_void;
        FFIType u = ffi_type_uint32;
        FFIType s = ffi_type_sint32;
        FFIType p = ffi_type_pointer;
        FFIType b = ffi_type_uint8;
        FFIType w = org.lwjgl.system.libffi.LibFFI.ffi_type_uint64;
        FFIType fl = ffi_type_float;
        prepare(c, "glDeleteBuffers", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                net.actinium.interop.ActiniumGL.glDeleteBuffer(MemoryUtil.memGetInt(p(a, 1) + n * 4L));
            }
        }, v, s, p);
        prepare(c, "glDeleteVertexArrays", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                net.actinium.interop.ActiniumGL.glDeleteVertexArray(MemoryUtil.memGetInt(p(a, 1) + n * 4L));
            }
        }, v, s, p);
        prepare(c, "glBufferStorage", (ret, a) -> net.actinium.interop.ActiniumGL.glBufferStorage(i(a, 0), p(a, 1), p(a, 2), i(a, 3)), v, u, p, p, u);
        prepare(c, "glCopyBufferSubData", (ret, a) -> net.actinium.interop.ActiniumGL.glCopyBufferSubData(i(a, 0), i(a, 1), p(a, 2), p(a, 3), p(a, 4)), v, u, u, p, p, p);
        prepare(c, "glMapBufferRange", (ret, a) -> APIUtil.apiClosureRetP(ret, net.actinium.interop.ActiniumGL.glMapBufferRange(i(a, 0), p(a, 1), p(a, 2), i(a, 3))), p, u, p, p, u);
        prepare(c, "glMapBuffer", (ret, a) -> APIUtil.apiClosureRetP(ret, net.actinium.interop.ActiniumGL.glMapBuffer(i(a, 0), i(a, 1))), p, u, u);
        prepare(c, "glFlushMappedBufferRange", (ret, a) -> net.actinium.interop.ActiniumGL.glFlushMappedBufferRange(i(a, 0), p(a, 1), p(a, 2)), v, u, p, p);
        prepare(c, "glUnmapBuffer", (ret, a) -> APIUtil.apiClosureRetP(ret, net.actinium.interop.ActiniumGL.glUnmapBuffer(i(a, 0)) ? 1L : 0L), b, u);
        prepare(c, "glDrawElementsBaseVertex", (ret, a) -> net.actinium.interop.ActiniumGL.glDrawElementsBaseVertex(i(a, 0), i(a, 1), i(a, 2), p(a, 3), i(a, 4)), v, u, s, u, p, s);
        prepare(c, "glMultiDrawElementsBaseVertex", (ret, a) -> net.actinium.interop.ActiniumGL.glMultiDrawElementsBaseVertex(i(a, 0), p(a, 1), i(a, 2), p(a, 3), i(a, 4), p(a, 5)), v, u, p, u, p, s, p);
        prepare(c, "glVertexAttribIPointer", (ret, a) -> net.actinium.interop.ActiniumGL.glVertexAttribPointer(i(a, 0), i(a, 1), i(a, 2), false, i(a, 3), p(a, 4)), v, u, s, u, s, p);
        prepare(c, "glFenceSync", (ret, a) -> APIUtil.apiClosureRetP(ret, ++syncCounter), p, u, u);
        prepare(c, "glClientWaitSync", (ret, a) -> APIUtil.apiClosureRet(ret, 0x911A), u, p, u, w);
        prepare(c, "glWaitSync", (ret, a) -> { }, v, p, u, w);
        prepare(c, "glDeleteSync", (ret, a) -> { }, v, p);
        prepare(c, "glIsSync", (ret, a) -> APIUtil.apiClosureRetP(ret, p(a, 0) != 0L ? 1L : 0L), b, p);
        prepare(c, "glGetSynciv", (ret, a) -> {
            if (i(a, 2) > 0 && p(a, 4) != 0L) {
                int value = switch (i(a, 1)) {
                    case 0x9112 -> 0x9116;
                    case 0x9113 -> 0x9117;
                    case 0x9115 -> 0;
                    default -> 0x9119;
                };
                MemoryUtil.memPutInt(p(a, 4), value);
                if (p(a, 3) != 0L) {
                    MemoryUtil.memPutInt(p(a, 3), 1);
                }
            }
        }, v, p, u, s, p, p);
        prepare(c, "glGenSamplers", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                MemoryUtil.memPutInt(p(a, 1) + n * 4L, net.actinium.interop.ActiniumGL.glGenSampler());
            }
        }, v, s, p);
        prepare(c, "glCreateSamplers", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                MemoryUtil.memPutInt(p(a, 1) + n * 4L, net.actinium.interop.ActiniumGL.glGenSampler());
            }
        }, v, s, p);
        prepare(c, "glDeleteSamplers", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                net.actinium.interop.ActiniumGL.glDeleteSampler(MemoryUtil.memGetInt(p(a, 1) + n * 4L));
            }
        }, v, s, p);
        prepare(c, "glBindSampler", (ret, a) -> net.actinium.interop.ActiniumGL.glBindSampler(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glBindSamplers", (ret, a) -> {
            for (int n = 0; n < i(a, 1); n++) {
                net.actinium.interop.ActiniumGL.glBindSampler(i(a, 0) + n, p(a, 2) == 0L ? 0 : MemoryUtil.memGetInt(p(a, 2) + n * 4L));
            }
        }, v, u, s, p);
        prepare(c, "glSamplerParameteri", (ret, a) -> net.actinium.interop.ActiniumGL.glSamplerParameter(i(a, 0), i(a, 1), new float[]{i(a, 2), 0, 0, 0}), v, u, u, s);
        prepare(c, "glSamplerParameterf", (ret, a) -> net.actinium.interop.ActiniumGL.glSamplerParameter(i(a, 0), i(a, 1), new float[]{f(a, 2), 0, 0, 0}), v, u, u, fl);
        prepare(c, "glSamplerParameterfv", (ret, a) -> net.actinium.interop.ActiniumGL.glSamplerParameter(i(a, 0), i(a, 1), new float[]{
                MemoryUtil.memGetFloat(p(a, 2)), i(a, 1) == 0x1004 ? MemoryUtil.memGetFloat(p(a, 2) + 4) : 0f,
                i(a, 1) == 0x1004 ? MemoryUtil.memGetFloat(p(a, 2) + 8) : 0f, i(a, 1) == 0x1004 ? MemoryUtil.memGetFloat(p(a, 2) + 12) : 0f}), v, u, u, p);
        prepare(c, "glSamplerParameteriv", (ret, a) -> net.actinium.interop.ActiniumGL.glSamplerParameter(i(a, 0), i(a, 1), new float[]{
                MemoryUtil.memGetInt(p(a, 2)), i(a, 1) == 0x1004 ? MemoryUtil.memGetInt(p(a, 2) + 4) : 0,
                i(a, 1) == 0x1004 ? MemoryUtil.memGetInt(p(a, 2) + 8) : 0, i(a, 1) == 0x1004 ? MemoryUtil.memGetInt(p(a, 2) + 12) : 0}), v, u, u, p);
        prepare(c, "glDispatchCompute", (ret, a) -> net.actinium.interop.ActiniumGL.glDispatchCompute(i(a, 0), i(a, 1), i(a, 2)), v, u, u, u);
        prepare(c, "glDispatchComputeIndirect", (ret, a) -> net.actinium.interop.ActiniumGL.glDispatchComputeIndirect(p(a, 0)), v, p);
        prepare(c, "glEnablei", (ret, a) -> net.actinium.interop.ActiniumGL.glEnablei(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glDisablei", (ret, a) -> net.actinium.interop.ActiniumGL.glDisablei(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glBlendFuncSeparatei", (ret, a) -> net.actinium.interop.ActiniumGL.glBlendFuncSeparatei(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4)), v, u, u, u, u, u);
        prepare(c, "glBlendFunci", (ret, a) -> net.actinium.interop.ActiniumGL.glBlendFuncSeparatei(i(a, 0), i(a, 1), i(a, 2), i(a, 1), i(a, 2)), v, u, u, u);
        prepare(c, "glBlendFuncSeparateiARB", (ret, a) -> net.actinium.interop.ActiniumGL.glBlendFuncSeparatei(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4)), v, u, u, u, u, u);
        prepare(c, "glColorMaski", (ret, a) -> net.actinium.interop.ActiniumGL.glColorMaski(i(a, 0), (i(a, 1) & 0xFF) != 0, (i(a, 2) & 0xFF) != 0,
                (i(a, 3) & 0xFF) != 0, (i(a, 4) & 0xFF) != 0), v, u, b, b, b, b);
        prepare(c, "glCopyImageSubData", (ret, a) -> net.actinium.interop.ActiniumGL.glCopyImageSubData(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5),
                i(a, 6), i(a, 7), i(a, 8), i(a, 9), i(a, 10), i(a, 11), i(a, 12), i(a, 13), i(a, 14)), v, u, u, s, s, s, s, u, u, s, s, s, s, s, s, s);
        prepare(c, "glCopyTexSubImage2D", (ret, a) -> net.actinium.interop.ActiniumGL.glCopyTexSubImage2D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5), i(a, 6), i(a, 7)),
                v, u, s, s, s, s, s, s, s);
        prepare(c, "glReadBuffer", (ret, a) -> net.actinium.interop.ActiniumGL.glReadBuffer(i(a, 0)), v, u);
        prepare(c, "glCheckFramebufferStatus", (ret, a) -> APIUtil.apiClosureRet(ret, 0x8CD5), u, u);
        getIntegerv = prepare(c, "glGetIntegerv", (ret, a) -> writeIntegers(i(a, 0), ActiniumGL.stateIntegers(i(a, 0)), p(a, 1)), v, u, p);
        getBooleanv = prepare(c, "glGetBooleanv", (ret, a) -> writeBooleans(i(a, 0), ActiniumGL.stateIntegers(i(a, 0)), p(a, 1)), v, u, p);
        getFloatv = prepare(c, "glGetFloatv", (ret, a) -> writeFloats(i(a, 0), ActiniumGL.stateFloats(i(a, 0)), p(a, 1)), v, u, p);
        hideCapabilities(c, "OpenGL45", "OpenGL46", "GL_ARB_direct_state_access");
    }

    private static void installRendererStateRoutes(GLCapabilities c) throws ReflectiveOperationException {
        FFIType v = ffi_type_void;
        FFIType u = ffi_type_uint32;
        FFIType s = ffi_type_sint32;
        FFIType p = ffi_type_pointer;
        FFIType b = ffi_type_uint8;
        FFIType fl = ffi_type_float;
        FFIType db = ffi_type_double;
        ActiniumGLState state = ActiniumGLState.get();
        prepare(c, "glIsEnabled", (ret, a) -> APIUtil.apiClosureRetP(ret, state.capability(i(a, 0)) ? 1L : 0L), b, u);
        prepare(c, "glPolygonOffset", (ret, a) -> state.polygonOffset(f(a, 0), f(a, 1)), v, fl, fl);
        prepare(c, "glStencilFunc", (ret, a) -> state.stencilFunc(GL_FRONT_AND_BACK, i(a, 0), i(a, 1), i(a, 2)), v, u, s, u);
        prepare(c, "glStencilFuncSeparate", (ret, a) -> state.stencilFunc(i(a, 0), i(a, 1), i(a, 2), i(a, 3)), v, u, u, s, u);
        prepare(c, "glStencilOp", (ret, a) -> state.stencilOp(GL_FRONT_AND_BACK, i(a, 0), i(a, 1), i(a, 2)), v, u, u, u);
        prepare(c, "glStencilOpSeparate", (ret, a) -> state.stencilOp(i(a, 0), i(a, 1), i(a, 2), i(a, 3)), v, u, u, u, u);
        prepare(c, "glStencilMask", (ret, a) -> state.stencilMask(GL_FRONT_AND_BACK, i(a, 0)), v, u);
        prepare(c, "glStencilMaskSeparate", (ret, a) -> state.stencilMask(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glClearStencil", (ret, a) -> state.clearStencil(i(a, 0)), v, s);
        prepare(c, "glLineWidth", (ret, a) -> state.lineWidth(f(a, 0)), v, fl);
        prepare(c, "glLogicOp", (ret, a) -> state.logicOp(i(a, 0)), v, u);
        prepare(c, "glFrontFace", (ret, a) -> state.frontFace(i(a, 0)), v, u);
        prepare(c, "glBlendEquationSeparate", (ret, a) -> state.blendEquationSeparate(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glBlendColor", (ret, a) -> state.blendColour(f(a, 0), f(a, 1), f(a, 2), f(a, 3)), v, fl, fl, fl, fl);
        prepare(c, "glDepthRange", (ret, a) -> state.depthRange((float) d(a, 0), (float) d(a, 1)), v, db, db);
        prepare(c, "glDepthRangef", (ret, a) -> state.depthRange(f(a, 0), f(a, 1)), v, fl, fl);
        prepare(c, "glPrimitiveRestartIndex", (ret, a) -> state.primitiveRestartIndex(i(a, 0)), v, u);
        prepare(c, "glVertexAttribDivisor", (ret, a) -> state.vertexAttribDivisor(i(a, 0), i(a, 1)), v, u, u);
        for (String name : new String[]{"glClearBufferfv", "glClearBufferiv", "glClearBufferuiv"}) {
            prepare(c, name, (ret, a) -> {
                int[] bits = new int[4];
                for (int n = 0; n < (i(a, 0) == GL_COLOR ? 4 : 1); n++) {
                    bits[n] = MemoryUtil.memGetInt(p(a, 2) + n * 4L);
                }
                ActiniumGL.glClearBuffer(i(a, 0), i(a, 1), bits);
            }, v, u, s, p);
        }
        prepare(c, "glClearBufferfi", (ret, a) -> ActiniumGL.glClearBufferfi(f(a, 2), i(a, 3)), v, u, s, fl, s);
        prepare(c, "glReadPixels", (ret, a) -> ActiniumGL.glReadPixels(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5), p(a, 6)), v, s, s, s, s, u, u, p);
        prepare(c, "glGetTexImage", (ret, a) -> ActiniumGL.glGetTexImage(i(a, 0), i(a, 1), i(a, 2), i(a, 3), p(a, 4)), v, u, s, u, u, p);
        prepare(c, "glGetTexLevelParameteriv", (ret, a) -> MemoryUtil.memPutInt(p(a, 3), ActiniumGL.glGetTexLevelParameter(i(a, 0), i(a, 1), i(a, 2))), v, u, s, u, p);
        prepare(c, "glCopyTexImage1D", (ret, a) -> ActiniumGL.glCopyTexImage1D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5)), v, u, s, u, s, s, s, s);
        prepare(c, "glCopyTexSubImage1D", (ret, a) -> ActiniumGL.glCopyTexSubImage1D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5)), v, u, s, s, s, s, s);
        prepare(c, "glCopyTexSubImage3D", (ret, a) -> ActiniumGL.glCopyTexSubImage3D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5), i(a, 6), i(a, 7), i(a, 8)),
                v, u, s, s, s, s, s, s, s, s);
        prepare(c, "glCopyTexImage2D", (ret, a) -> ActiniumGL.glCopyTexImage2D(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5), i(a, 6)),
                v, u, s, u, s, s, s, s, s);
        prepare(c, "glDeleteFramebuffers", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                ActiniumGL.glDeleteFramebuffer(MemoryUtil.memGetInt(p(a, 1) + n * 4L));
            }
        }, v, s, p);
        prepare(c, "glGenRenderbuffers", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                MemoryUtil.memPutInt(p(a, 1) + n * 4L, ActiniumGL.glGenTextures());
            }
        }, v, s, p);
        prepare(c, "glDeleteRenderbuffers", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                ActiniumGL.glDeleteTexture(MemoryUtil.memGetInt(p(a, 1) + n * 4L));
            }
        }, v, s, p);
        prepare(c, "glBindRenderbuffer", (ret, a) -> ActiniumGL.glBindRenderbuffer(i(a, 1)), v, u, u);
        prepare(c, "glGetRenderbufferParameteriv", (ret, a) -> MemoryUtil.memPutInt(p(a, 2), ActiniumGL.glGetRenderbufferParameter(i(a, 1))), v, u, u, p);
        prepare(c, "glRenderbufferStorage", (ret, a) -> ActiniumGL.glRenderbufferStorage(1, i(a, 1), i(a, 2), i(a, 3)), v, u, u, s, s);
        prepare(c, "glRenderbufferStorageMultisample", (ret, a) -> ActiniumGL.glRenderbufferStorage(i(a, 1), i(a, 2), i(a, 3), i(a, 4)), v, u, s, u, s, s);
        prepare(c, "glFramebufferRenderbuffer", (ret, a) -> ActiniumGL.glFramebufferRenderbuffer(i(a, 0), i(a, 1), i(a, 3)), v, u, u, u, u);
        installQueryRoutes(c);
        installFeedbackRoutes(c);
    }

    private static void installQueryRoutes(GLCapabilities c) throws ReflectiveOperationException {
        FFIType v = ffi_type_void;
        FFIType u = ffi_type_uint32;
        FFIType s = ffi_type_sint32;
        FFIType p = ffi_type_pointer;
        prepare(c, "glGenQueries", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                MemoryUtil.memPutInt(p(a, 1) + n * 4L, GpuQueries.gen());
            }
        }, v, s, p);
        prepare(c, "glDeleteQueries", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                GpuQueries.delete(MemoryUtil.memGetInt(p(a, 1) + n * 4L));
            }
        }, v, s, p);
        prepare(c, "glIsQuery", (ret, a) -> APIUtil.apiClosureRetP(ret, GpuQueries.exists(i(a, 0)) ? 1L : 0L), ffi_type_uint8, u);
        prepare(c, "glBeginQuery", (ret, a) -> GpuQueries.begin(i(a, 0), 0, i(a, 1)), v, u, u);
        prepare(c, "glEndQuery", (ret, a) -> GpuQueries.end(i(a, 0), 0), v, u);
        prepare(c, "glBeginQueryIndexed", (ret, a) -> GpuQueries.begin(i(a, 0), i(a, 1), i(a, 2)), v, u, u, u);
        prepare(c, "glEndQueryIndexed", (ret, a) -> GpuQueries.end(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glQueryCounter", (ret, a) -> GpuQueries.counter(i(a, 0)), v, u, u);
        prepare(c, "glGetQueryiv", (ret, a) -> MemoryUtil.memPutInt(p(a, 2), i(a, 1) == GL_CURRENT_QUERY ? GpuQueries.current(i(a, 0), 0) : 64), v, u, u, p);
        prepare(c, "glGetQueryIndexediv", (ret, a) -> MemoryUtil.memPutInt(p(a, 3), i(a, 2) == GL_CURRENT_QUERY ? GpuQueries.current(i(a, 0), i(a, 1)) : 64), v, u, u, u, p);
        for (String name : new String[]{"glGetQueryObjectiv", "glGetQueryObjectuiv"}) {
            prepare(c, name, (ret, a) -> ActiniumGL.glGetQueryObject(i(a, 0), i(a, 1), p(a, 2), false), v, u, u, p);
        }
        for (String name : new String[]{"glGetQueryObjecti64v", "glGetQueryObjectui64v"}) {
            prepare(c, name, (ret, a) -> ActiniumGL.glGetQueryObject(i(a, 0), i(a, 1), p(a, 2), true), v, u, u, p);
        }
        prepare(c, "glBeginConditionalRender", (ret, a) -> ConditionalRender.begin(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glEndConditionalRender", (ret, a) -> ConditionalRender.end(), v);
        long driverGetInteger64v = c.glGetInteger64v;
        prepare(c, "glGetInteger64v", (ret, a) -> {
            if (i(a, 0) == GL_TIMESTAMP) {
                MemoryUtil.memPutLong(p(a, 1), GpuQueries.now());
            } else {
                JNI.callPV(i(a, 0), p(a, 1), driverGetInteger64v);
            }
        }, v, u, p);
    }

    private static void installFeedbackRoutes(GLCapabilities c) throws ReflectiveOperationException {
        FFIType v = ffi_type_void;
        FFIType u = ffi_type_uint32;
        FFIType s = ffi_type_sint32;
        FFIType p = ffi_type_pointer;
        prepare(c, "glTransformFeedbackVaryings", (ret, a) -> {
            String[] varyings = new String[i(a, 1)];
            for (int n = 0; n < varyings.length; n++) {
                varyings[n] = MemoryUtil.memUTF8(MemoryUtil.memGetAddress(p(a, 2) + (long) n * Pointer.POINTER_SIZE));
            }
            ActiniumGL.glTransformFeedbackVaryings(i(a, 0), varyings, i(a, 3));
        }, v, u, s, p, u);
        prepare(c, "glGenTransformFeedbacks", (ret, a) -> genFeedbacks(i(a, 0), p(a, 1)), v, s, p);
        prepare(c, "glCreateTransformFeedbacks", (ret, a) -> genFeedbacks(i(a, 0), p(a, 1)), v, s, p);
        prepare(c, "glDeleteTransformFeedbacks", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                TransformFeedback.delete(MemoryUtil.memGetInt(p(a, 1) + n * 4L));
            }
        }, v, s, p);
        prepare(c, "glIsTransformFeedback", (ret, a) -> APIUtil.apiClosureRetP(ret, TransformFeedback.exists(i(a, 0)) ? 1L : 0L), ffi_type_uint8, u);
        prepare(c, "glBindTransformFeedback", (ret, a) -> TransformFeedback.bind(i(a, 1)), v, u, u);
        prepare(c, "glBeginTransformFeedback", (ret, a) -> TransformFeedback.begin(), v, u);
        prepare(c, "glEndTransformFeedback", (ret, a) -> TransformFeedback.end(), v);
        prepare(c, "glPauseTransformFeedback", (ret, a) -> TransformFeedback.pause(), v);
        prepare(c, "glResumeTransformFeedback", (ret, a) -> TransformFeedback.resume(), v);
        prepare(c, "glDrawTransformFeedback", (ret, a) -> TransformFeedback.draw(i(a, 0), i(a, 1), 0, 1), v, u, u);
        prepare(c, "glDrawTransformFeedbackInstanced", (ret, a) -> TransformFeedback.draw(i(a, 0), i(a, 1), 0, i(a, 2)), v, u, u, s);
        prepare(c, "glDrawTransformFeedbackStream", (ret, a) -> TransformFeedback.draw(i(a, 0), i(a, 1), i(a, 2), 1), v, u, u, u);
        prepare(c, "glDrawTransformFeedbackStreamInstanced", (ret, a) -> TransformFeedback.draw(i(a, 0), i(a, 1), i(a, 2), i(a, 3)), v, u, u, u, s);
    }

    private static void genFeedbacks(int count, long names) {
        for (int n = 0; n < count; n++) {
            MemoryUtil.memPutInt(names + n * 4L, TransformFeedback.gen());
        }
    }

    private static void installRendererDrawRoutes(GLCapabilities c) throws ReflectiveOperationException {
        FFIType v = ffi_type_void;
        FFIType u = ffi_type_uint32;
        FFIType s = ffi_type_sint32;
        FFIType p = ffi_type_pointer;
        FFIType b = ffi_type_uint8;
        FFIType fl = ffi_type_float;
        prepare(c, "glDrawArraysInstanced", (ret, a) -> ActiniumGL.glDrawArraysInstanced(i(a, 0), i(a, 1), i(a, 2), i(a, 3), 0), v, u, s, s, s);
        prepare(c, "glDrawArraysInstancedBaseInstance", (ret, a) -> ActiniumGL.glDrawArraysInstanced(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4)), v, u, s, s, s, u);
        prepare(c, "glDrawElementsInstancedBaseVertex", (ret, a) -> ActiniumGL.glDrawElementsInstanced(i(a, 0), i(a, 1), i(a, 2), p(a, 3), i(a, 4), i(a, 5), 0),
                v, u, s, u, p, s, s);
        prepare(c, "glDrawElementsInstancedBaseInstance", (ret, a) -> ActiniumGL.glDrawElementsInstanced(i(a, 0), i(a, 1), i(a, 2), p(a, 3), i(a, 4), 0, i(a, 5)),
                v, u, s, u, p, s, u);
        prepare(c, "glDrawElementsInstancedBaseVertexBaseInstance",
                (ret, a) -> ActiniumGL.glDrawElementsInstanced(i(a, 0), i(a, 1), i(a, 2), p(a, 3), i(a, 4), i(a, 5), i(a, 6)), v, u, s, u, p, s, s, u);
        prepare(c, "glDrawRangeElements", (ret, a) -> ActiniumGL.glDrawElements(i(a, 0), i(a, 3), i(a, 4), p(a, 5)), v, u, u, u, s, u, p);
        prepare(c, "glDrawRangeElementsBaseVertex", (ret, a) -> ActiniumGL.glDrawElementsBaseVertex(i(a, 0), i(a, 3), i(a, 4), p(a, 5), i(a, 6)),
                v, u, u, u, s, u, p, s);
        prepare(c, "glMultiDrawArrays", (ret, a) -> ActiniumGL.glMultiDrawArrays(i(a, 0), p(a, 1), p(a, 2), i(a, 3)), v, u, p, p, s);
        prepare(c, "glMultiDrawElements", (ret, a) -> ActiniumGL.glMultiDrawElementsBaseVertex(i(a, 0), p(a, 1), i(a, 2), p(a, 3), i(a, 4), 0L), v, u, p, u, p, s);
        prepare(c, "glDrawArraysIndirect", (ret, a) -> ActiniumGL.glDrawIndirect(i(a, 0), 0, p(a, 1), 1, 0), v, u, p);
        prepare(c, "glDrawElementsIndirect", (ret, a) -> ActiniumGL.glDrawIndirect(i(a, 0), i(a, 1), p(a, 2), 1, 0), v, u, u, p);
        prepare(c, "glMultiDrawArraysIndirect", (ret, a) -> ActiniumGL.glDrawIndirect(i(a, 0), 0, p(a, 1), i(a, 2), i(a, 3)), v, u, p, s, s);
        prepare(c, "glMultiDrawElementsIndirect", (ret, a) -> ActiniumGL.glDrawIndirect(i(a, 0), i(a, 1), p(a, 2), i(a, 3), i(a, 4)), v, u, u, p, s, s);

        prepare(c, "glProgramUniform1i", (ret, a) -> ActiniumGL.withProgram(i(a, 0), () -> ActiniumGL.glUniform1i(i(a, 1), i(a, 2))), v, u, s, s);
        prepare(c, "glProgramUniform1f", (ret, a) -> ActiniumGL.withProgram(i(a, 0), () -> ActiniumGL.glUniform1f(i(a, 1), f(a, 2))), v, u, s, fl);
        prepare(c, "glProgramUniform2f", (ret, a) -> ActiniumGL.withProgram(i(a, 0), () -> ActiniumGL.glUniform2f(i(a, 1), f(a, 2), f(a, 3))), v, u, s, fl, fl);
        prepare(c, "glProgramUniform3f", (ret, a) -> ActiniumGL.withProgram(i(a, 0), () -> ActiniumGL.glUniform3f(i(a, 1), f(a, 2), f(a, 3), f(a, 4))),
                v, u, s, fl, fl, fl);
        prepare(c, "glProgramUniform4f", (ret, a) -> ActiniumGL.withProgram(i(a, 0), () -> ActiniumGL.glUniform4f(i(a, 1), f(a, 2), f(a, 3), f(a, 4), f(a, 5))),
                v, u, s, fl, fl, fl, fl);
        for (int n = 1; n <= 4; n++) {
            int components = n;
            prepare(c, "glProgramUniform" + n + "fv", (ret, a) -> ActiniumGL.withProgram(i(a, 0),
                    () -> ActiniumGL.glUniform1fv(i(a, 1), MemoryUtil.memFloatBuffer(p(a, 3), i(a, 2) * components))), v, u, s, s, p);
            prepare(c, "glProgramUniform" + n + "iv", (ret, a) -> ActiniumGL.withProgram(i(a, 0),
                    () -> ActiniumGL.glUniform1iv(i(a, 1), MemoryUtil.memIntBuffer(p(a, 3), i(a, 2) * components))), v, u, s, s, p);
        }
        prepare(c, "glProgramUniformMatrix3fv", (ret, a) -> ActiniumGL.withProgram(i(a, 0), () -> ActiniumGL.glUniformMatrix3fv(i(a, 1),
                (i(a, 3) & 0xFF) != 0, MemoryUtil.memFloatBuffer(p(a, 4), i(a, 2) * 9))), v, u, s, s, b, p);
        prepare(c, "glProgramUniformMatrix4fv", (ret, a) -> ActiniumGL.withProgram(i(a, 0), () -> ActiniumGL.glUniformMatrix4fv(i(a, 1),
                (i(a, 3) & 0xFF) != 0, MemoryUtil.memFloatBuffer(p(a, 4), i(a, 2) * 16))), v, u, s, s, b, p);
    }

    private static final java.util.regex.Pattern EFFECTIVE_CALL = java.util.regex.Pattern.compile(
            "gl(Draw|MultiDraw|Clear|Tex|CompressedTex|Copy|Blit|Bind|Uniform|ProgramUniform|Vertex|Named|Begin|End|Framebuffer"
                    + "|Texture|Blend|Invalidate|Patch|Clip|Viewport|Scissor|Sample|Memory|Transform|Dispatch|Use).*");
    private static final Set<String> HARMLESS_CALLS = Set.of("glInvalidateFramebuffer", "glInvalidateSubFramebuffer", "glInvalidateTexImage",
            "glInvalidateTexSubImage", "glInvalidateBufferData", "glInvalidateBufferSubData", "glTextureBarrier", "glMemoryBarrierByRegion",
            "glBeginConditionalRender", "glEndConditionalRender");

    private static void reportUnroutedCalls(GLCapabilities c) throws ReflectiveOperationException {
        Set<String> routed = new HashSet<>();
        for (Route route : ROUTES) {
            routed.add(route.field().getName());
        }
        for (Field field : GLCapabilities.class.getFields()) {
            String name = field.getName();
            if (field.getType() != long.class || routed.contains(name) || !EFFECTIVE_CALL.matcher(name).matches()) {
                continue;
            }
            boolean harmless = HARMLESS_CALLS.contains(name);
            prepare(c, name, (ret, a) -> {
                if (!harmless) {
                    ActiniumGL.reportOnce(name);
                }
            }, ffi_type_void);
        }
    }

    private static void hideCapabilities(GLCapabilities capabilities, String... names) {
        for (String name : names) {
            try {
                Field field = GLCapabilities.class.getField(name);
                field.setAccessible(true);
                field.setBoolean(capabilities, false);
            } catch (ReflectiveOperationException | RuntimeException e) {
                LOGGER.warn("Could not hide {} from mods; they may take a path the renderer does not support", name, e);
            }
        }
        LOGGER.info("Hidden from mods so they use calls the renderer translates: {}", String.join(", ", names));
    }

    private static void installStateRoutes(GLCapabilities c) throws ReflectiveOperationException {
        FFIType v = ffi_type_void;
        FFIType u = ffi_type_uint32;
        FFIType s = ffi_type_sint32;
        FFIType p = ffi_type_pointer;
        FFIType fl = ffi_type_float;
        FFIType b = ffi_type_uint8;
        prepare(c, "glBlendFunc", (ret, a) -> GlStateManager._blendFunc(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glBlendFuncSeparate", (ret, a) -> GlStateManager._blendFuncSeparate(i(a, 0), i(a, 1), i(a, 2), i(a, 3)), v, u, u, u, u);
        prepare(c, "glBlendEquation", (ret, a) -> GlStateManager._blendEquation(i(a, 0)), v, u);
        prepare(c, "glBlendEquationSeparate", (ret, a) -> GlStateManager._blendEquation(i(a, 0)), v, u, u);
        prepare(c, "glDepthFunc", (ret, a) -> GlStateManager._depthFunc(i(a, 0)), v, u);
        prepare(c, "glDepthMask", (ret, a) -> GlStateManager._depthMask((i(a, 0) & 0xFF) != 0), v, b);
        prepare(c, "glColorMask", (ret, a) -> GlStateManager._colorMask((i(a, 0) & 0xFF) != 0, (i(a, 1) & 0xFF) != 0, (i(a, 2) & 0xFF) != 0, (i(a, 3) & 0xFF) != 0), v, b, b, b, b);
        prepare(c, "glPolygonMode", (ret, a) -> GlStateManager._polygonMode(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glPolygonOffset", (ret, a) -> GlStateManager._polygonOffset(f(a, 0), f(a, 1)), v, fl, fl);
        prepare(c, "glLogicOp", (ret, a) -> GlStateManager._logicOp(i(a, 0)), v, u);
        prepare(c, "glLineWidth", (ret, a) -> VRenderSystem.setLineWidth(f(a, 0)), v, fl);
        prepare(c, "glClearDepthf", (ret, a) -> VRenderSystem.clearDepth(f(a, 0)), v, fl);
        prepare(c, "glClearBufferfv", (ret, a) -> GLStateRoutes.clearBuffer(i(a, 0), i(a, 1), p(a, 2)), v, u, s, p);
        prepare(c, "glClearBufferfi", (ret, a) -> GLStateRoutes.clearDepth(f(a, 2)), v, u, s, fl, s);
        prepare(c, "glViewport", (ret, a) -> VkGlFramebuffer.viewport(i(a, 0), i(a, 1), i(a, 2), i(a, 3)), v, s, s, s, s);
        getBooleanv = prepare(c, "glGetBooleanv", (ret, a) -> writeBooleans(i(a, 0), GLStateRoutes.query(i(a, 0)), p(a, 1)), v, u, p);
        getFloatv = prepare(c, "glGetFloatv", (ret, a) -> writeFloats(i(a, 0), GLStateRoutes.queryFloats(i(a, 0)), p(a, 1)), v, u, p);
        prepare(c, "glGenFramebuffers", (ret, a) -> GLStateRoutes.genFramebuffers(i(a, 0), p(a, 1)), v, s, p);
        prepare(c, "glDeleteFramebuffers", (ret, a) -> GLStateRoutes.deleteFramebuffers(i(a, 0), p(a, 1)), v, s, p);
        prepare(c, "glCheckFramebufferStatus", (ret, a) -> APIUtil.apiClosureRet(ret, VkGlFramebuffer.glCheckFramebufferStatus(i(a, 0))), u, u);
        prepare(c, "glGenRenderbuffers", (ret, a) -> GLStateRoutes.genRenderbuffers(i(a, 0), p(a, 1)), v, s, p);
        prepare(c, "glDeleteRenderbuffers", (ret, a) -> GLStateRoutes.deleteRenderbuffers(i(a, 0), p(a, 1)), v, s, p);
        prepare(c, "glBindRenderbuffer", (ret, a) -> GlStateManager._glBindRenderbuffer(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glRenderbufferStorage", (ret, a) -> GlStateManager._glRenderbufferStorage(i(a, 0), i(a, 1), i(a, 2), i(a, 3)), v, u, u, s, s);
        prepare(c, "glRenderbufferStorageMultisample", (ret, a) -> GlStateManager._glRenderbufferStorage(i(a, 0), i(a, 2), i(a, 3), i(a, 4)), v, u, s, u, s, s);
        prepare(c, "glFramebufferRenderbuffer", (ret, a) -> GLStateRoutes.framebufferRenderbuffer(i(a, 0), i(a, 1), i(a, 3)), v, u, u, u, u);
        prepare(c, "glReadBuffer", (ret, a) -> { }, v, u);
        prepare(c, "glReadPixels", (ret, a) -> GLStateRoutes.readPixels(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5), p(a, 6)), v, s, s, s, s, u, u, p);
        prepare(c, "glCopyTexImage2D", (ret, a) -> GLStateRoutes.copyTexImage(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5), i(a, 6)), v, u, s, u, s, s, s, s, s);
        prepare(c, "glCopyTexSubImage2D", (ret, a) -> GLStateRoutes.copyTexSubImage(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4), i(a, 5), i(a, 6), i(a, 7)), v, u, s, s, s, s, s, s, s);
        prepare(c, "glVertexAttribDivisor", (ret, a) -> VkGlVertexArray.divisor(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glDrawArraysInstanced", (ret, a) -> VkGlVertexArray.drawArrays(i(a, 0), i(a, 1), i(a, 2), i(a, 3)), v, u, s, s, s);
        prepare(c, "glDrawElementsInstanced", (ret, a) -> VkGlVertexArray.drawElements(i(a, 0), i(a, 1), i(a, 2), p(a, 3), 0, i(a, 4)), v, u, s, u, p, s);
        prepare(c, "glDrawElementsInstancedBaseVertex", (ret, a) -> VkGlVertexArray.drawElements(i(a, 0), i(a, 1), i(a, 2), p(a, 3), i(a, 5), i(a, 4)), v, u, s, u, p, s, s);
        prepare(c, "glDrawElementsBaseVertex", (ret, a) -> VkGlVertexArray.drawElements(i(a, 0), i(a, 1), i(a, 2), p(a, 3), i(a, 4), 1), v, u, s, u, p, s);
        prepare(c, "glDrawRangeElements", (ret, a) -> VkGlVertexArray.drawElements(i(a, 0), i(a, 3), i(a, 4), p(a, 5)), v, u, u, u, s, u, p);
        prepare(c, "glDrawRangeElementsBaseVertex", (ret, a) -> VkGlVertexArray.drawElements(i(a, 0), i(a, 3), i(a, 4), p(a, 5), i(a, 6), 1), v, u, u, u, s, u, p, s);
        prepare(c, "glMultiDrawArrays", (ret, a) -> GLStateRoutes.multiDrawArrays(i(a, 0), p(a, 1), p(a, 2), i(a, 3)), v, u, p, p, s);
        prepare(c, "glMultiDrawElements", (ret, a) -> GLStateRoutes.multiDrawElements(i(a, 0), p(a, 1), i(a, 2), p(a, 3), i(a, 4), 0L), v, u, p, u, p, s);
        prepare(c, "glMultiDrawElementsBaseVertex", (ret, a) -> GLStateRoutes.multiDrawElements(i(a, 0), p(a, 1), i(a, 2), p(a, 3), i(a, 4), p(a, 5)), v, u, p, u, p, s, p);
    }

    private static void installDirectAccessRoutes(GLCapabilities c) throws ReflectiveOperationException {
        FFIType v = ffi_type_void;
        FFIType u = ffi_type_uint32;
        FFIType s = ffi_type_sint32;
        FFIType p = ffi_type_pointer;
        FFIType b = ffi_type_uint8;
        prepare(c, "glCreateBuffers", (ret, a) -> GLShaderRoutes.genBuffers(i(a, 0), p(a, 1)), v, s, p);
        prepare(c, "glNamedBufferData", (ret, a) -> GLShaderRoutes.namedBufferData(i(a, 0), p(a, 1), p(a, 2)), v, u, p, p, u);
        prepare(c, "glNamedBufferStorage", (ret, a) -> GLShaderRoutes.namedBufferData(i(a, 0), p(a, 1), p(a, 2)), v, u, p, p, u);
        prepare(c, "glBufferStorage", (ret, a) -> GLShaderRoutes.namedBufferData(VkGlBuffer.boundId(i(a, 0)), p(a, 1), p(a, 2)), v, u, p, p, u);
        prepare(c, "glNamedBufferSubData", (ret, a) -> GLShaderRoutes.namedBufferSubData(i(a, 0), p(a, 1), p(a, 2), p(a, 3)), v, u, p, p, p);
        prepare(c, "glGetNamedBufferSubData", (ret, a) -> GLShaderRoutes.getBufferSubData(i(a, 0), p(a, 1), p(a, 2), p(a, 3)), v, u, p, p, p);
        prepare(c, "glCopyBufferSubData", (ret, a) -> GLShaderRoutes.copyBufferSubData(VkGlBuffer.boundId(i(a, 0)), VkGlBuffer.boundId(i(a, 1)), p(a, 2), p(a, 3), p(a, 4)), v, u, u, p, p, p);
        prepare(c, "glCopyNamedBufferSubData", (ret, a) -> GLShaderRoutes.copyBufferSubData(i(a, 0), i(a, 1), p(a, 2), p(a, 3), p(a, 4)), v, u, u, p, p, p);
        prepare(c, "glMapNamedBuffer", (ret, a) -> APIUtil.apiClosureRetP(ret, GLShaderRoutes.mapBuffer(i(a, 0), i(a, 1))), p, u, u);
        prepare(c, "glMapNamedBufferRange", (ret, a) -> APIUtil.apiClosureRetP(ret, GLShaderRoutes.mapBufferRange(i(a, 0), p(a, 1), i(a, 3))), p, u, p, p, u);
        prepare(c, "glFlushMappedNamedBufferRange", (ret, a) -> { }, v, u, p, p);
        prepare(c, "glUnmapNamedBuffer", (ret, a) -> {
            GLShaderRoutes.unmapBuffer(i(a, 0));
            APIUtil.apiClosureRetP(ret, 1L);
        }, b, u);
        prepare(c, "glCreateVertexArrays", (ret, a) -> GLShaderRoutes.genVertexArrays(i(a, 0), p(a, 1)), v, s, p);
        prepare(c, "glVertexArrayElementBuffer", (ret, a) -> VkGlVertexArray.elementBuffer(VkGlVertexArray.get(i(a, 0)), i(a, 1)), v, u, u);
        prepare(c, "glEnableVertexArrayAttrib", (ret, a) -> VkGlVertexArray.enable(VkGlVertexArray.get(i(a, 0)), i(a, 1), true), v, u, u);
        prepare(c, "glDisableVertexArrayAttrib", (ret, a) -> VkGlVertexArray.enable(VkGlVertexArray.get(i(a, 0)), i(a, 1), false), v, u, u);
        prepare(c, "glVertexArrayVertexBuffer", (ret, a) -> VkGlVertexArray.vertexBuffer(VkGlVertexArray.get(i(a, 0)), i(a, 1), i(a, 2), p(a, 3), i(a, 4)), v, u, u, u, p, s);
        prepare(c, "glVertexArrayVertexBuffers", (ret, a) -> GLShaderRoutes.vertexBuffers(VkGlVertexArray.get(i(a, 0)), i(a, 1), i(a, 2), p(a, 3), p(a, 4), p(a, 5)), v, u, u, s, p, p, p);
        prepare(c, "glVertexArrayAttribFormat", (ret, a) -> VkGlVertexArray.format(VkGlVertexArray.get(i(a, 0)), i(a, 1), i(a, 2), i(a, 3), (i(a, 4) & 0xFF) != 0, false, i(a, 5)), v, u, u, s, u, b, u);
        prepare(c, "glVertexArrayAttribIFormat", (ret, a) -> VkGlVertexArray.format(VkGlVertexArray.get(i(a, 0)), i(a, 1), i(a, 2), i(a, 3), false, true, i(a, 4)), v, u, u, s, u, u);
        prepare(c, "glVertexArrayAttribBinding", (ret, a) -> VkGlVertexArray.attributeBinding(VkGlVertexArray.get(i(a, 0)), i(a, 1), i(a, 2)), v, u, u, u);
        prepare(c, "glVertexArrayBindingDivisor", (ret, a) -> VkGlVertexArray.bindingDivisor(VkGlVertexArray.get(i(a, 0)), i(a, 1), i(a, 2)), v, u, u, u);
        prepare(c, "glBindVertexBuffer", (ret, a) -> VkGlVertexArray.vertexBuffer(VkGlVertexArray.current(), i(a, 0), i(a, 1), p(a, 2), i(a, 3)), v, u, u, p, s);
        prepare(c, "glBindVertexBuffers", (ret, a) -> GLShaderRoutes.vertexBuffers(VkGlVertexArray.current(), i(a, 0), i(a, 1), p(a, 2), p(a, 3), p(a, 4)), v, u, s, p, p, p);
        prepare(c, "glVertexAttribFormat", (ret, a) -> VkGlVertexArray.format(VkGlVertexArray.current(), i(a, 0), i(a, 1), i(a, 2), (i(a, 3) & 0xFF) != 0, false, i(a, 4)), v, u, s, u, b, u);
        prepare(c, "glVertexAttribIFormat", (ret, a) -> VkGlVertexArray.format(VkGlVertexArray.current(), i(a, 0), i(a, 1), i(a, 2), false, true, i(a, 3)), v, u, s, u, u);
        prepare(c, "glVertexAttribBinding", (ret, a) -> VkGlVertexArray.attributeBinding(VkGlVertexArray.current(), i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glVertexBindingDivisor", (ret, a) -> VkGlVertexArray.bindingDivisor(VkGlVertexArray.current(), i(a, 0), i(a, 1)), v, u, u);
    }

    private static void writeIntegers(int name, int[] values, long out) {
        if (values == null) {
            JNI.callPV(name, out, getIntegerv);
            return;
        }
        for (int n = 0; n < values.length; n++) {
            MemoryUtil.memPutInt(out + 4L * n, values[n]);
        }
    }

    private static void writeBooleans(int name, int[] values, long out) {
        if (values == null) {
            JNI.callPV(name, out, getBooleanv);
            return;
        }
        for (int n = 0; n < values.length; n++) {
            MemoryUtil.memPutByte(out + n, (byte) (values[n] != 0 ? 1 : 0));
        }
    }

    private static void writeFloats(int name, float[] values, long out) {
        if (values == null) {
            JNI.callPV(name, out, getFloatv);
            return;
        }
        for (int n = 0; n < values.length; n++) {
            MemoryUtil.memPutFloat(out + 4L * n, values[n]);
        }
    }

    private static void installObjectRoutes(GLCapabilities c, boolean renderer) throws ReflectiveOperationException {
        FFIType v = ffi_type_void;
        FFIType u = ffi_type_uint32;
        FFIType s = ffi_type_sint32;
        FFIType p = ffi_type_pointer;
        FFIType b = ffi_type_uint8;
        FFIType fl = ffi_type_float;
        GLObjectRoutes.renderer = renderer;
        prepare(c, "glGetBufferParameteriv", (ret, a) -> MemoryUtil.memPutInt(p(a, 2), (int) GLObjectRoutes.bufferParameter(GLObjectRoutes.boundBuffer(i(a, 0)), i(a, 1))), v, u, u, p);
        prepare(c, "glGetBufferParameteri64v", (ret, a) -> MemoryUtil.memPutLong(p(a, 2), GLObjectRoutes.bufferParameter(GLObjectRoutes.boundBuffer(i(a, 0)), i(a, 1))), v, u, u, p);
        prepare(c, "glGetNamedBufferParameteriv", (ret, a) -> MemoryUtil.memPutInt(p(a, 2), (int) GLObjectRoutes.bufferParameter(i(a, 0), i(a, 1))), v, u, u, p);
        prepare(c, "glGetNamedBufferParameteri64v", (ret, a) -> MemoryUtil.memPutLong(p(a, 2), GLObjectRoutes.bufferParameter(i(a, 0), i(a, 1))), v, u, u, p);
        prepare(c, "glGetBufferPointerv", (ret, a) -> MemoryUtil.memPutAddress(p(a, 2), GLObjectRoutes.bufferPointer(GLObjectRoutes.boundBuffer(i(a, 0)))), v, u, u, p);
        prepare(c, "glIsTexture", (ret, a) -> APIUtil.apiClosureRetP(ret, GLObjectRoutes.isTexture(i(a, 0)) ? 1L : 0L), b, u);
        prepare(c, "glIsFramebuffer", (ret, a) -> APIUtil.apiClosureRetP(ret, GLObjectRoutes.isFramebuffer(i(a, 0)) ? 1L : 0L), b, u);
        prepare(c, "glIsRenderbuffer", (ret, a) -> APIUtil.apiClosureRetP(ret, GLObjectRoutes.isRenderbuffer(i(a, 0)) ? 1L : 0L), b, u);
        prepare(c, "glGetRenderbufferParameteriv", (ret, a) -> MemoryUtil.memPutInt(p(a, 2), GLObjectRoutes.renderbufferParameter(i(a, 1))), v, u, u, p);
        prepare(c, "glGetFramebufferAttachmentParameteriv", (ret, a) -> MemoryUtil.memPutInt(p(a, 3), GLObjectRoutes.attachmentParameter(i(a, 0), i(a, 1), i(a, 2))), v, u, u, u, p);
        prepare(c, "glGetTexParameteriv", (ret, a) -> MemoryUtil.memPutInt(p(a, 2), (int) GLObjectRoutes.textureParameter(i(a, 0), i(a, 1))), v, u, u, p);
        prepare(c, "glGetTexParameterfv", (ret, a) -> MemoryUtil.memPutFloat(p(a, 2), GLObjectRoutes.textureParameter(i(a, 0), i(a, 1))), v, u, u, p);
        prepare(c, "glBindFragDataLocation", (ret, a) -> GLObjectRoutes.bindFragData(i(a, 0), i(a, 1), p(a, 2)), v, u, u, p);
        prepare(c, "glGetFragDataLocation", (ret, a) -> APIUtil.apiClosureRet(ret, GLObjectRoutes.fragDataLocation(i(a, 0), p(a, 1))), s, u, p);
        prepare(c, "glGetAttachedShaders", (ret, a) -> GLObjectRoutes.attachedShaders(i(a, 0), i(a, 1), p(a, 2), p(a, 3)), v, u, s, p, p);
        prepare(c, "glGetShaderSource", (ret, a) -> GLShaderRoutes.writeLog(GLObjectRoutes.shaderSource(i(a, 0)), i(a, 1), p(a, 2), p(a, 3)), v, u, s, p, p);
        if (renderer) {
            return;
        }

        prepare(c, "glGetUniformuiv", (ret, a) -> GLShaderRoutes.getUniform(i(a, 0), i(a, 1), p(a, 2), false), v, u, s, p);
        prepare(c, "glTexParameteriv", (ret, a) -> texParameteri(i(a, 0), i(a, 1), MemoryUtil.memGetInt(p(a, 2))), v, u, u, p);
        prepare(c, "glTexParameterfv", (ret, a) -> texParameterf(i(a, 0), i(a, 1), MemoryUtil.memGetFloat(p(a, 2))), v, u, u, p);
        prepare(c, "glCullFace", (ret, a) -> VRenderSystem.cullFace(i(a, 0)), v, u);
        prepare(c, "glFrontFace", (ret, a) -> VRenderSystem.frontFace(i(a, 0)), v, u);
        for (String name : new String[]{"glClearBufferiv", "glClearBufferuiv"}) {
            prepare(c, name, (ret, a) -> GLStateRoutes.clearBuffer(i(a, 0), i(a, 1), p(a, 2)), v, u, s, p);
        }

        for (String name : new String[]{"glGenSamplers", "glCreateSamplers"}) {
            prepare(c, name, (ret, a) -> {
                for (int n = 0; n < i(a, 0); n++) {
                    MemoryUtil.memPutInt(p(a, 1) + n * 4L, GlSamplers.gen());
                }
            }, v, s, p);
        }
        prepare(c, "glDeleteSamplers", (ret, a) -> {
            for (int n = 0; n < i(a, 0); n++) {
                GlSamplers.delete(MemoryUtil.memGetInt(p(a, 1) + n * 4L));
            }
        }, v, s, p);
        prepare(c, "glIsSampler", (ret, a) -> APIUtil.apiClosureRetP(ret, GlSamplers.exists(i(a, 0)) ? 1L : 0L), b, u);
        prepare(c, "glBindSampler", (ret, a) -> GlSamplers.bind(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glBindSamplers", (ret, a) -> GLObjectRoutes.bindSamplers(i(a, 0), i(a, 1), p(a, 2)), v, u, s, p);
        prepare(c, "glSamplerParameteri", (ret, a) -> GlSamplers.parameter(i(a, 0), i(a, 1), i(a, 2)), v, u, u, s);
        prepare(c, "glSamplerParameterf", (ret, a) -> GlSamplers.parameter(i(a, 0), i(a, 1), (int) f(a, 2)), v, u, u, fl);
        prepare(c, "glSamplerParameterfv", (ret, a) -> GlSamplers.parameter(i(a, 0), i(a, 1), (int) MemoryUtil.memGetFloat(p(a, 2))), v, u, u, p);
        prepare(c, "glGetSamplerParameterfv", (ret, a) -> MemoryUtil.memPutFloat(p(a, 2), GlSamplers.parameter(i(a, 0), i(a, 1))), v, u, u, p);
        for (String suffix : new String[]{"iv", "Iiv", "Iuiv"}) {
            prepare(c, "glSamplerParameter" + suffix, (ret, a) -> GlSamplers.parameter(i(a, 0), i(a, 1), MemoryUtil.memGetInt(p(a, 2))), v, u, u, p);
            prepare(c, "glGetSamplerParameter" + suffix, (ret, a) -> MemoryUtil.memPutInt(p(a, 2), GlSamplers.parameter(i(a, 0), i(a, 1))), v, u, u, p);
        }
    }

    private static void installShaderRoutes(GLCapabilities c) throws ReflectiveOperationException {
        FFIType v = ffi_type_void;
        FFIType u = ffi_type_uint32;
        FFIType s = ffi_type_sint32;
        FFIType p = ffi_type_pointer;
        FFIType fl = ffi_type_float;
        FFIType b = ffi_type_uint8;
        prepare(c, "glCreateShader", (ret, a) -> APIUtil.apiClosureRet(ret, GLShaderRoutes.createShader(i(a, 0))), u, u);
        prepare(c, "glShaderSource", (ret, a) -> GLShaderRoutes.shaderSource(i(a, 0), i(a, 1), p(a, 2), p(a, 3)), v, u, s, p, p);
        prepare(c, "glCompileShader", (ret, a) -> VkGlShader.glCompileShader(i(a, 0)), v, u);
        prepare(c, "glDeleteShader", (ret, a) -> VkGlShader.glDeleteShader(i(a, 0)), v, u);
        prepare(c, "glIsShader", (ret, a) -> APIUtil.apiClosureRetP(ret, VkGlShader.exists(i(a, 0)) ? 1L : 0L), b, u);
        prepare(c, "glGetShaderiv", (ret, a) -> GLShaderRoutes.getShaderiv(i(a, 0), i(a, 1), p(a, 2)), v, u, u, p);
        prepare(c, "glGetShaderInfoLog", (ret, a) -> GLShaderRoutes.writeLog(VkGlShader.glGetShaderInfoLog(i(a, 0), 0), i(a, 1), p(a, 2), p(a, 3)), v, u, s, p, p);
        prepare(c, "glCreateProgram", (ret, a) -> APIUtil.apiClosureRet(ret, VkGlProgram.genProgramId()), u);
        prepare(c, "glDeleteProgram", (ret, a) -> VkGlProgram.glDeleteProgram(i(a, 0)), v, u);
        prepare(c, "glIsProgram", (ret, a) -> APIUtil.apiClosureRetP(ret, VkGlProgram.exists(i(a, 0)) ? 1L : 0L), b, u);
        prepare(c, "glAttachShader", (ret, a) -> VkGlProgram.glAttachShader(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glDetachShader", (ret, a) -> VkGlProgram.glDetachShader(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glLinkProgram", (ret, a) -> VkGlProgram.glLinkProgram(i(a, 0)), v, u);
        prepare(c, "glValidateProgram", (ret, a) -> { }, v, u);
        prepare(c, "glUseProgram", (ret, a) -> GlStateManager._glUseProgram(i(a, 0)), v, u);
        prepare(c, "glGetProgramiv", (ret, a) -> GLShaderRoutes.getProgramiv(i(a, 0), i(a, 1), p(a, 2)), v, u, u, p);
        prepare(c, "glGetProgramInfoLog", (ret, a) -> GLShaderRoutes.writeLog(VkGlProgram.glGetProgramInfoLog(i(a, 0), 0), i(a, 1), p(a, 2), p(a, 3)), v, u, s, p, p);
        prepare(c, "glGetUniformLocation", (ret, a) -> APIUtil.apiClosureRet(ret, GLShaderRoutes.location(i(a, 0), p(a, 1), true)), s, u, p);
        prepare(c, "glGetAttribLocation", (ret, a) -> APIUtil.apiClosureRet(ret, GLShaderRoutes.location(i(a, 0), p(a, 1), false)), s, u, p);
        prepare(c, "glBindAttribLocation", (ret, a) -> GLShaderRoutes.bindAttribLocation(i(a, 0), i(a, 1), p(a, 2)), v, u, u, p);
        prepare(c, "glGetActiveUniform", (ret, a) -> GLShaderRoutes.activeVariable(i(a, 0), i(a, 1), i(a, 2), p(a, 3), p(a, 4), p(a, 5), p(a, 6), true), v, u, u, s, p, p, p, p);
        prepare(c, "glGetActiveAttrib", (ret, a) -> GLShaderRoutes.activeVariable(i(a, 0), i(a, 1), i(a, 2), p(a, 3), p(a, 4), p(a, 5), p(a, 6), false), v, u, u, s, p, p, p, p);
        prepare(c, "glGetUniformfv", (ret, a) -> GLShaderRoutes.getUniform(i(a, 0), i(a, 1), p(a, 2), true), v, u, s, p);
        prepare(c, "glGetUniformiv", (ret, a) -> GLShaderRoutes.getUniform(i(a, 0), i(a, 1), p(a, 2), false), v, u, s, p);
        prepare(c, "glUniform1f", (ret, a) -> GLShaderRoutes.uniformScalars(VkGlProgram.getBoundConverter(), i(a, 0), f(a, 1)), v, s, fl);
        prepare(c, "glUniform2f", (ret, a) -> GLShaderRoutes.uniformScalars(VkGlProgram.getBoundConverter(), i(a, 0), f(a, 1), f(a, 2)), v, s, fl, fl);
        prepare(c, "glUniform3f", (ret, a) -> GLShaderRoutes.uniformScalars(VkGlProgram.getBoundConverter(), i(a, 0), f(a, 1), f(a, 2), f(a, 3)), v, s, fl, fl, fl);
        prepare(c, "glUniform4f", (ret, a) -> GLShaderRoutes.uniformScalars(VkGlProgram.getBoundConverter(), i(a, 0), f(a, 1), f(a, 2), f(a, 3), f(a, 4)), v, s, fl, fl, fl, fl);
        prepare(c, "glUniform1i", (ret, a) -> GLShaderRoutes.uniformIntegers(VkGlProgram.getBoundConverter(), i(a, 0), i(a, 1)), v, s, s);
        prepare(c, "glUniform2i", (ret, a) -> GLShaderRoutes.uniformIntegers(VkGlProgram.getBoundConverter(), i(a, 0), i(a, 1), i(a, 2)), v, s, s, s);
        prepare(c, "glUniform3i", (ret, a) -> GLShaderRoutes.uniformIntegers(VkGlProgram.getBoundConverter(), i(a, 0), i(a, 1), i(a, 2), i(a, 3)), v, s, s, s, s);
        prepare(c, "glUniform4i", (ret, a) -> GLShaderRoutes.uniformIntegers(VkGlProgram.getBoundConverter(), i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4)), v, s, s, s, s, s);
        prepare(c, "glUniform1ui", (ret, a) -> GLShaderRoutes.uniformIntegers(VkGlProgram.getBoundConverter(), i(a, 0), i(a, 1)), v, s, u);
        prepare(c, "glUniform2ui", (ret, a) -> GLShaderRoutes.uniformIntegers(VkGlProgram.getBoundConverter(), i(a, 0), i(a, 1), i(a, 2)), v, s, u, u);
        prepare(c, "glUniform3ui", (ret, a) -> GLShaderRoutes.uniformIntegers(VkGlProgram.getBoundConverter(), i(a, 0), i(a, 1), i(a, 2), i(a, 3)), v, s, u, u, u);
        prepare(c, "glUniform4ui", (ret, a) -> GLShaderRoutes.uniformIntegers(VkGlProgram.getBoundConverter(), i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4)), v, s, u, u, u, u);
        for (int n = 1; n <= 4; n++) {
            int components = n;
            prepare(c, "glUniform" + n + "fv", (ret, a) -> GLShaderRoutes.uniformFloats(VkGlProgram.getBoundConverter(), i(a, 0), i(a, 1), components, p(a, 2)), v, s, s, p);
            prepare(c, "glUniform" + n + "iv", (ret, a) -> GLShaderRoutes.uniformInts(VkGlProgram.getBoundConverter(), i(a, 0), i(a, 1), components, p(a, 2)), v, s, s, p);
            prepare(c, "glUniform" + n + "uiv", (ret, a) -> GLShaderRoutes.uniformInts(VkGlProgram.getBoundConverter(), i(a, 0), i(a, 1), components, p(a, 2)), v, s, s, p);
            prepare(c, "glProgramUniform" + n + "fv", (ret, a) -> GLShaderRoutes.uniformFloats(GLShaderRoutes.converter(i(a, 0)), i(a, 1), i(a, 2), components, p(a, 3)), v, u, s, s, p);
            prepare(c, "glProgramUniform" + n + "iv", (ret, a) -> GLShaderRoutes.uniformInts(GLShaderRoutes.converter(i(a, 0)), i(a, 1), i(a, 2), components, p(a, 3)), v, u, s, s, p);
            prepare(c, "glProgramUniform" + n + "uiv", (ret, a) -> GLShaderRoutes.uniformInts(GLShaderRoutes.converter(i(a, 0)), i(a, 1), i(a, 2), components, p(a, 3)), v, u, s, s, p);
            FFIType[] floats = new FFIType[n + 2];
            FFIType[] integers = new FFIType[n + 2];
            Arrays.fill(floats, fl);
            Arrays.fill(integers, s);
            floats[0] = integers[0] = u;
            floats[1] = s;
            prepare(c, "glProgramUniform" + n + "f", (ret, a) -> {
                float[] values = new float[components];
                for (int k = 0; k < components; k++) {
                    values[k] = f(a, k + 2);
                }
                GLShaderRoutes.uniformScalars(GLShaderRoutes.converter(i(a, 0)), i(a, 1), values);
            }, v, floats);
            for (String suffix : new String[]{"i", "ui"}) {
                prepare(c, "glProgramUniform" + n + suffix, (ret, a) -> {
                    int[] values = new int[components];
                    for (int k = 0; k < components; k++) {
                        values[k] = i(a, k + 2);
                    }
                    GLShaderRoutes.uniformIntegers(GLShaderRoutes.converter(i(a, 0)), i(a, 1), values);
                }, v, integers);
            }
        }
        int[][] matrices = {{2, 2}, {3, 3}, {4, 4}, {2, 3}, {3, 2}, {2, 4}, {4, 2}, {3, 4}, {4, 3}};
        for (int[] m : matrices) {
            String suffix = m[0] == m[1] ? Integer.toString(m[0]) : m[0] + "x" + m[1];
            int columns = m[0];
            int rows = m[1];
            prepare(c, "glUniformMatrix" + suffix + "fv", (ret, a) -> GLShaderRoutes.uniformMatrix(VkGlProgram.getBoundConverter(), i(a, 0), i(a, 1), columns, rows, (i(a, 2) & 0xFF) != 0, p(a, 3)), v, s, s, b, p);
            prepare(c, "glProgramUniformMatrix" + suffix + "fv", (ret, a) -> GLShaderRoutes.uniformMatrix(GLShaderRoutes.converter(i(a, 0)), i(a, 1), i(a, 2), columns, rows, (i(a, 3) & 0xFF) != 0, p(a, 4)), v, u, s, s, b, p);
        }
        prepare(c, "glGenVertexArrays", (ret, a) -> GLShaderRoutes.genVertexArrays(i(a, 0), p(a, 1)), v, s, p);
        prepare(c, "glDeleteVertexArrays", (ret, a) -> GLShaderRoutes.deleteVertexArrays(i(a, 0), p(a, 1)), v, s, p);
        prepare(c, "glBindVertexArray", (ret, a) -> VkGlVertexArray.bind(i(a, 0)), v, u);
        prepare(c, "glIsVertexArray", (ret, a) -> APIUtil.apiClosureRetP(ret, VkGlVertexArray.exists(i(a, 0)) ? 1L : 0L), b, u);
        prepare(c, "glEnableVertexAttribArray", (ret, a) -> VkGlVertexArray.enable(i(a, 0), true), v, u);
        prepare(c, "glDisableVertexAttribArray", (ret, a) -> VkGlVertexArray.enable(i(a, 0), false), v, u);
        prepare(c, "glVertexAttribPointer", (ret, a) -> VkGlVertexArray.pointer(i(a, 0), i(a, 1), i(a, 2), (i(a, 3) & 0xFF) != 0, i(a, 4), p(a, 5), false), v, u, s, u, b, s, p);
        prepare(c, "glVertexAttribIPointer", (ret, a) -> VkGlVertexArray.pointer(i(a, 0), i(a, 1), i(a, 2), false, i(a, 3), p(a, 4), true), v, u, s, u, s, p);
        prepare(c, "glGenBuffers", (ret, a) -> GLShaderRoutes.genBuffers(i(a, 0), p(a, 1)), v, s, p);
        prepare(c, "glDeleteBuffers", (ret, a) -> GLShaderRoutes.deleteBuffers(i(a, 0), p(a, 1)), v, s, p);
        prepare(c, "glIsBuffer", (ret, a) -> APIUtil.apiClosureRetP(ret, VkGlBuffer.exists(i(a, 0)) ? 1L : 0L), b, u);
        prepare(c, "glBindBuffer", (ret, a) -> GlStateManager._glBindBuffer(i(a, 0), i(a, 1)), v, u, u);
        prepare(c, "glBufferData", (ret, a) -> GLShaderRoutes.bufferData(i(a, 0), p(a, 1), p(a, 2), i(a, 3)), v, u, p, p, u);
        prepare(c, "glBufferSubData", (ret, a) -> GLShaderRoutes.bufferSubData(i(a, 0), p(a, 1), p(a, 2), p(a, 3)), v, u, p, p, p);
        prepare(c, "glGetBufferSubData", (ret, a) -> GLShaderRoutes.getBufferSubData(VkGlBuffer.boundId(i(a, 0)), p(a, 1), p(a, 2), p(a, 3)), v, u, p, p, p);
        prepare(c, "glMapBuffer", (ret, a) -> APIUtil.apiClosureRetP(ret, GLShaderRoutes.mapBuffer(VkGlBuffer.boundId(i(a, 0)), i(a, 1))), p, u, u);
        prepare(c, "glMapBufferRange", (ret, a) -> APIUtil.apiClosureRetP(ret, GLShaderRoutes.mapBufferRange(VkGlBuffer.boundId(i(a, 0)), p(a, 1), i(a, 3))), p, u, p, p, u);
        prepare(c, "glFlushMappedBufferRange", (ret, a) -> { }, v, u, p, p);
        prepare(c, "glUnmapBuffer", (ret, a) -> {
            GLShaderRoutes.unmapBuffer(VkGlBuffer.boundId(i(a, 0)));
            APIUtil.apiClosureRetP(ret, 1L);
        }, b, u);
        prepare(c, "glBindBufferBase", (ret, a) -> GLShaderRoutes.bindBufferRange(i(a, 0), i(a, 1), i(a, 2), 0L, 0L), v, u, u, u);
        prepare(c, "glBindBufferRange", (ret, a) -> GLShaderRoutes.bindBufferRange(i(a, 0), i(a, 1), i(a, 2), p(a, 3), p(a, 4)), v, u, u, u, p, p);
        prepare(c, "glGetUniformBlockIndex", (ret, a) -> APIUtil.apiClosureRet(ret, GLShaderRoutes.blockIndex(i(a, 0), p(a, 1), false)), u, u, p);
        prepare(c, "glUniformBlockBinding", (ret, a) -> GLShaderRoutes.blockBinding(i(a, 0), i(a, 1), i(a, 2), false), v, u, u, u);
        prepare(c, "glGetActiveUniformBlockiv", (ret, a) -> GLShaderRoutes.activeBlockiv(i(a, 0), i(a, 1), i(a, 2), p(a, 3)), v, u, u, u, p);
        prepare(c, "glGetActiveUniformBlockName", (ret, a) -> GLShaderRoutes.activeBlockName(i(a, 0), i(a, 1), i(a, 2), p(a, 3), p(a, 4)), v, u, u, s, p, p);
        prepare(c, "glGetProgramResourceIndex", (ret, a) -> APIUtil.apiClosureRet(ret, GLShaderRoutes.resourceIndex(i(a, 0), i(a, 1), p(a, 2))), u, u, u, p);
        prepare(c, "glGetProgramInterfaceiv", (ret, a) -> GLShaderRoutes.programInterface(i(a, 0), i(a, 1), i(a, 2), p(a, 3)), v, u, u, u, p);
        prepare(c, "glGetProgramResourceName", (ret, a) -> GLShaderRoutes.resourceName(i(a, 0), i(a, 1), i(a, 2), i(a, 3), p(a, 4), p(a, 5)), v, u, u, u, s, p, p);
        prepare(c, "glGetProgramResourceiv", (ret, a) -> GLShaderRoutes.resourceProperties(i(a, 0), i(a, 1), i(a, 2), i(a, 3), p(a, 4), i(a, 5), p(a, 6), p(a, 7)),
                v, u, u, u, s, p, s, p, p);
        prepare(c, "glGetProgramResourceLocation", (ret, a) -> APIUtil.apiClosureRet(ret, GLShaderRoutes.resourceLocation(i(a, 0), i(a, 1), p(a, 2))), s, u, u, p);
        prepare(c, "glGetActiveUniformsiv", (ret, a) -> GLShaderRoutes.activeUniforms(i(a, 0), i(a, 1), p(a, 2), i(a, 3), p(a, 4)), v, u, s, p, u, p);
        prepare(c, "glGetActiveUniformName", (ret, a) -> GLShaderRoutes.activeUniformName(i(a, 0), i(a, 1), i(a, 2), p(a, 3), p(a, 4)), v, u, u, s, p, p);
        prepare(c, "glGetUniformIndices", (ret, a) -> GLShaderRoutes.uniformIndices(i(a, 0), i(a, 1), p(a, 2), p(a, 3)), v, u, s, p, p);
        prepare(c, "glShaderStorageBlockBinding", (ret, a) -> GLShaderRoutes.blockBinding(i(a, 0), i(a, 1), i(a, 2), true), v, u, u, u);
        prepare(c, "glBindImageTexture", (ret, a) -> net.vulkanmod.gl.GlImageUnits.bind(i(a, 0), i(a, 1), i(a, 2)), v, u, u, s, b, s, u, u);
        prepare(c, "glMemoryBarrier", (ret, a) -> { }, v, u);
        prepare(c, "glDispatchCompute", (ret, a) -> GLShaderRoutes.dispatch(i(a, 0), i(a, 1), i(a, 2)), v, u, u, u);
        prepare(c, "glDispatchComputeIndirect", (ret, a) -> GLShaderRoutes.dispatchIndirect(p(a, 0)), v, p);
        getIntegeri = prepare(c, "glGetIntegeri_v", (ret, a) -> {
            int[] values = GLShaderRoutes.indexedQuery(i(a, 0), i(a, 1));
            if (values != null) {
                MemoryUtil.memPutInt(p(a, 2), values[0]);
            } else if (getIntegeri != 0L) {
                JNI.callPV(i(a, 0), i(a, 1), p(a, 2), getIntegeri);
            }
        }, v, u, u, p);
        prepare(c, "glEnablei", (ret, a) -> GLShaderRoutes.enableIndexed(i(a, 0), i(a, 1), true), v, u, u);
        prepare(c, "glDisablei", (ret, a) -> GLShaderRoutes.enableIndexed(i(a, 0), i(a, 1), false), v, u, u);
        for (String suffix : new String[]{"i", "iARB"}) {
            prepare(c, "glBlendFunc" + suffix, (ret, a) -> GLShaderRoutes.blendFuncIndexed(i(a, 0), i(a, 1), i(a, 2), i(a, 1), i(a, 2)), v, u, u, u);
            prepare(c, "glBlendFuncSeparate" + suffix, (ret, a) -> GLShaderRoutes.blendFuncIndexed(i(a, 0), i(a, 1), i(a, 2), i(a, 3), i(a, 4)), v, u, u, u, u, u);
            prepare(c, "glBlendEquation" + suffix, (ret, a) -> GLShaderRoutes.blendEquationIndexed(i(a, 0), i(a, 1)), v, u, u);
            prepare(c, "glBlendEquationSeparate" + suffix, (ret, a) -> GLShaderRoutes.blendEquationIndexed(i(a, 0), i(a, 1)), v, u, u, u);
        }
        prepare(c, "glDrawArrays", (ret, a) -> VkGlVertexArray.drawArrays(i(a, 0), i(a, 1), i(a, 2)), v, u, s, s);
        prepare(c, "glDrawElements", (ret, a) -> VkGlVertexArray.drawElements(i(a, 0), i(a, 1), i(a, 2), p(a, 3)), v, u, s, u, p);
    }

    private static final String[] UNSERVED = {"OpenGL40", "OpenGL41", "OpenGL42", "OpenGL43", "OpenGL44", "OpenGL45", "OpenGL46",
            "GL_ARB_direct_state_access", "GL_EXT_direct_state_access", "GL_ARB_clear_texture", "GL_ARB_clear_buffer_object",
            "GL_ARB_multi_bind", "GL_ARB_tessellation_shader", "GL_ARB_draw_indirect", "GL_ARB_multi_draw_indirect",
            "GL_ARB_separate_shader_objects", "GL_ARB_transform_feedback2", "GL_ARB_transform_feedback3", "GL_ARB_copy_image",
            "GL_ARB_sparse_buffer", "GL_ARB_sparse_texture", "GL_ARB_bindless_texture", "GL_ARB_vertex_attrib_binding", "GL_ARB_texture_view",
            "GL_ARB_buffer_storage", "GL_ARB_base_instance", "GL_NV_draw_texture", "GL_NV_mesh_shader", "GL_ARB_gpu_shader_int64",
            "GL_ARB_vertex_attrib_64bit"};

    private static void applyRoutes(GLCapabilities capabilities) throws ReflectiveOperationException {
        PointerBuffer table = capabilities.getAddressBuffer();
        for (int slot = 0; slot < table.capacity(); slot++) {
            DRIVER_TABLE.add(table.get(slot));
        }

        for (Route route : ROUTES) {
            route.field().setAccessible(true);
            route.field().setLong(capabilities, route.stub());
            if (route.slot() >= 0) {
                table.put(route.slot(), route.stub());
            }
            for (int i = 0; route.driver() != 0L && i < table.capacity(); i++) {
                if (table.get(i) == route.driver()) {
                    table.put(i, route.stub());
                }
            }
        }

        ignoreMissingFunctions(capabilities, table);
    }

    private static void ignoreMissingFunctions(GLCapabilities capabilities, PointerBuffer table) throws ReflectiveOperationException {
        long ignore = new MissingFunction(APIUtil.apiCreateCIF(APIUtil.apiStdcall(), ffi_type_pointer)).address();
        int missing = 0;
        for (String name : slots(capabilities).keySet()) {
            if (GLCapabilities.class.getField(name).getLong(capabilities) == 0L) {
                table.put(slots(capabilities).getInt(name), ignore);
                missing++;
            }
        }
        LOGGER.debug("{} OpenGL functions are missing from this driver; calls to them are ignored", missing);
    }

    private static Object2IntLinkedOpenHashMap<String> slots(GLCapabilities capabilities) throws ReflectiveOperationException {
        if (slots != null) {
            return slots;
        }

        PointerBuffer table = capabilities.getAddressBuffer();
        Object2IntLinkedOpenHashMap<String> found = new Object2IntLinkedOpenHashMap<>();
        found.defaultReturnValue(-1);
        for (Field field : GLCapabilities.class.getDeclaredFields()) {
            if (field.getType() == long.class && field.getName().startsWith("gl")) {
                int slot = found.size();
                long driver = field.getLong(capabilities);
                if (slot >= table.capacity() || driver != 0L && table.get(slot) != driver) {
                    LOGGER.warn("LWJGL orders its OpenGL functions differently here ({}); functions this driver lacks stay unavailable", field.getName());
                    found.clear();
                    break;
                }
                found.put(field.getName(), slot);
            }
        }
        slots = found;
        return found;
    }

    private record MissingFunction(FFICIF cif) implements CallbackI {
        @Override
        public FFICIF getCallInterface() {
            return this.cif;
        }

        @Override
        public void callback(long ret, long args) {
            String name = StackWalker.getInstance().walk(frames -> frames
                    .filter(frame -> frame.getClassName().startsWith("org.lwjgl.opengl."))
                    .map(StackWalker.StackFrame::getMethodName).findFirst().orElse("an OpenGL function"));
            if (FAILED.add(name)) {
                LOGGER.warn("Ignored {}: this graphics driver does not provide it and the renderer does not translate it", name);
            }
            APIUtil.apiClosureRetP(ret, 0L);
        }
    }

    private static void restore(GLCapabilities capabilities) {
        PointerBuffer table = capabilities.getAddressBuffer();
        for (Route route : ROUTES) {
            try {
                route.field().setAccessible(true);
                route.field().setLong(capabilities, route.driver());
            } catch (ReflectiveOperationException | RuntimeException e) {
                LOGGER.debug("Could not restore {}", route.field().getName(), e);
            }
        }
        for (int slot = 0; slot < DRIVER_TABLE.size(); slot++) {
            table.put(slot, DRIVER_TABLE.getLong(slot));
        }
        DRIVER_TABLE.clear();
        ROUTES.clear();
    }

    private static long prepare(GLCapabilities capabilities, String name, Handler handler, FFIType returnType, FFIType... arguments)
            throws ReflectiveOperationException {
        Field field = GLCapabilities.class.getField(name);
        long driver = field.getLong(capabilities);
        int slot = slots(capabilities).getInt(name);
        if (driver == 0L && slot < 0) {
            return 0L;
        }

        FFICIF cif = APIUtil.apiCreateCIF(APIUtil.apiStdcall(), returnType, arguments);
        long stub = new Stub(name, cif, handler).address();
        ROUTES.add(new Route(field, slot, driver, stub));
        return driver;
    }

    private static long arg(long args, int index) {
        return MemoryUtil.memGetAddress(args + (long) index * Pointer.POINTER_SIZE);
    }

    private static int i(long args, int index) {
        return MemoryUtil.memGetInt(arg(args, index));
    }

    private static float f(long args, int index) {
        return MemoryUtil.memGetFloat(arg(args, index));
    }

    private static double d(long args, int index) {
        return MemoryUtil.memGetDouble(arg(args, index));
    }

    private static long p(long args, int index) {
        return MemoryUtil.memGetAddress(arg(args, index));
    }

    private static void failed(String name, Throwable t) {
        if (FAILED.add(name)) {
            LOGGER.warn("Routed {} failed; the call was dropped. Later failures of {} are not logged.", name, name, t);
        }
    }

    private static void setCapability(int capability, boolean on) {
        switch (capability) {
            case GL_SCISSOR_TEST -> {
                scissorTest = on;
                if (on) {
                    GlStateManager._scissorBox(scissorBox[0], scissorBox[1], scissorBox[2], scissorBox[3]);
                } else {
                    GlStateManager._disableScissorTest();
                }
            }
            case GL_BLEND -> {
                if (on) {
                    GlStateManager._enableBlend();
                } else {
                    GlStateManager._disableBlend();
                }
            }
            case GL_DEPTH_TEST -> {
                if (on) {
                    GlStateManager._enableDepthTest();
                } else {
                    GlStateManager._disableDepthTest();
                }
            }
            case GL_CULL_FACE -> {
                if (on) {
                    GlStateManager._enableCull();
                } else {
                    GlStateManager._disableCull();
                }
            }
            case GL_POLYGON_OFFSET_FILL -> {
                if (on) {
                    GlStateManager._enablePolygonOffset();
                } else {
                    GlStateManager._disablePolygonOffset();
                }
            }
            case GL_COLOR_LOGIC_OP -> {
                if (on) {
                    GlStateManager._enableColorLogicOp();
                } else {
                    GlStateManager._disableColorLogicOp();
                }
            }
            default -> JNI.callV(capability, on ? enable : disable);
        }
    }

    private static boolean isCapabilityEnabled(int capability) {
        return switch (capability) {
            case GL_SCISSOR_TEST -> scissorTest;
            case GL_BLEND -> GlStateManager.BLEND.mode.enabled;
            case GL_DEPTH_TEST -> GlStateManager.DEPTH.mode.enabled;
            case GL_CULL_FACE -> VRenderSystem.cull;
            case GL_POLYGON_OFFSET_FILL -> VRenderSystem.isPolygonOffsetEnabled();
            case GL_COLOR_LOGIC_OP -> VRenderSystem.logicOp;
            default -> JNI.callZ(capability, isEnabled);
        };
    }

    private static void scissor(int x, int y, int width, int height) {
        scissorBox[0] = x;
        scissorBox[1] = y;
        scissorBox[2] = width;
        scissorBox[3] = height;
        if (scissorTest) {
            GlStateManager._scissorBox(x, y, width, height);
        }
    }

    private static void bindFramebuffer(int target, int name) {
        boolean routed = VkGlFramebuffer.isKnown(name);
        if (target != GL_READ_FRAMEBUFFER) {
            drawRouted = routed;
        }
        if (target != 0x8CA9) {
            readRouted = routed;
        }

        if (routed) {
            GlStateManager._glBindFramebuffer(target, name);
        } else {
            JNI.callV(target, name, bindFramebuffer);
        }
    }

    private static void blitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1,
                                        int mask, int filter) {
        if (readRouted && drawRouted) {
            VkGlFramebuffer.glBlitFramebuffer(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
        } else {
            JNI.callV(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter, blitFramebuffer);
        }
    }

    private static void genTextures(int count, long names) {
        for (int i = 0; i < count; i++) {
            MemoryUtil.memPutInt(names + 4L * i, VkGlTexture.genTextureId());
        }
    }

    private static void deleteTextures(int count, long names) {
        for (int i = 0; i < count; i++) {
            int name = MemoryUtil.memGetInt(names + 4L * i);
            if (name == 0) {
                continue;
            }

            int driverName = DRIVER_NAMES.remove(name);
            if (driverName != 0) {
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    JNI.callPV(1, MemoryUtil.memAddress(stack.ints(driverName)), deleteTextures);
                }
            }

            VkGlTexture.glDeleteTextures(name);
        }
    }

    private static int driverName(int name) {
        if (name == 0) {
            return 0;
        }

        int driverName = DRIVER_NAMES.get(name);
        if (driverName == 0) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                long out = MemoryUtil.memAddress(stack.ints(0));
                JNI.callPV(1, out, genTextures);
                driverName = MemoryUtil.memGetInt(out);
            }
            DRIVER_NAMES.put(name, driverName);
        }

        return driverName;
    }

    private static void bindTexture(int target, int name) {
        if (target == GL_TEXTURE_2D || typedTargets && target == GL_TEXTURE_RECTANGLE) {
            VkGlTexture.bindTexture(name);
        } else if (typedTargets && GLTextureTargets.handles(target)) {
            GLTextureTargets.bind(target, name);
        } else {
            JNI.callV(target, driverName(name), bindTexture);
        }
    }

    private static void activeTexture(int unit) {
        VkGlTexture.activeTexture(unit);
        JNI.callV(unit, activeTexture);
    }

    private static void texImage2D(int target, int level, int internalFormat, int width, int height, int border,
                                   int format, int type, long pixels) {
        if (typedTargets && target == GL_TEXTURE_RECTANGLE) {
            target = GL_TEXTURE_2D;
        }

        if (typedTargets && GLTextureTargets.handles(target)) {
            GLTextureTargets.texImage2D(target, level, internalFormat, width, height, format, type, pixels);
            return;
        }

        if (target != GL_TEXTURE_2D) {
            JNI.callPV(target, level, internalFormat, width, height, border, format, type, pixels, texImage2D);
            return;
        }

        if (typedTargets) {
            net.vulkanmod.gl.GlTypedTexture integer = GLTextureTargets.integer2D(internalFormat);
            if (integer != null) {
                GLTextureTargets.texImage2D(integer, target, level, internalFormat, width, height, format, type, pixels);
                return;
            }
        }

        if (DEPTH_FORMATS.contains(internalFormat)) {
            VkGlTexture.texImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
            return;
        }

        VkGlTexture.texImage2D(target, level, storedFormat(internalFormat), width, height, border, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
        upload(level, 0, 0, width, height, format, type, pixels);
    }

    private static int storedFormat(int internalFormat) {
        return switch (internalFormat) {
            case GL_R16, GL_RG16, GL_RGBA16, GL_R16F, GL_RG16F, GL_RGB16F, GL_RGBA16F, GL_R32F, GL_RG32F, GL_RGB32F, GL_RGBA32F -> internalFormat;
            case GL_RGB16, GL_RGB10_A2 -> GL_RGBA16;
            case GL_R11F_G11F_B10F, GL_RGB9_E5 -> GL_RGBA16F;
            default -> GL_RGBA8;
        };
    }

    private static void texSubImage2D(int target, int level, int xOffset, int yOffset, int width, int height,
                                      int format, int type, long pixels) {
        if (typedTargets && target == GL_TEXTURE_RECTANGLE) {
            target = GL_TEXTURE_2D;
        }

        if (typedTargets && GLTextureTargets.handles(target)) {
            GLTextureTargets.texSubImage2D(target, level, xOffset, yOffset, width, height, format, type, pixels);
            return;
        }

        if (target != GL_TEXTURE_2D) {
            JNI.callPV(target, level, xOffset, yOffset, width, height, format, type, pixels, texSubImage2D);
            return;
        }

        if (typedTargets) {
            net.vulkanmod.gl.GlTypedTexture integer = GLTextureTargets.existing2D();
            if (integer != null) {
                GLTextureTargets.texSubImage2D(integer, target, level, xOffset, yOffset, width, height, format, type, pixels);
                return;
            }
        }

        upload(level, xOffset, yOffset, width, height, format, type, pixels);
    }

    private static void upload(int level, int xOffset, int yOffset, int width, int height, int format, int type, long pixels) {
        if (width <= 0 || height <= 0) {
            return;
        }

        if (VkGlBuffer.getPixelUnpackBufferBound() != null) {
            VkGlTexture.texSubImage2D(GL_TEXTURE_2D, level, xOffset, yOffset, width, height, format, type, pixels);
            return;
        }

        ByteBuffer staged = null;
        long source = pixels;
        if (driverInteger(GL_PIXEL_UNPACK_BUFFER_BINDING) != 0) {
            int size = GLPixelConverter.startOffset(width, format, type)
                    + (height - 1) * GLPixelConverter.rowStride(width, format, type)
                    + width * GLPixelConverter.bytesPerPixel(format, type);
            staged = MemoryUtil.memAlloc(size);
            GL15C.nglGetBufferSubData(GL_PIXEL_UNPACK_BUFFER, pixels, size, MemoryUtil.memAddress(staged));
            source = MemoryUtil.memAddress(staged);
            if (stagedUploads++ == 0) {
                LOGGER.info("Read a texture upload back from a pixel unpack buffer in the hidden context. Buffers a mod "
                        + "creates through LWJGL stay there; only the texture moves to the renderer.");
            }
        }

        try {
            if (source != 0L && !storedAsBytes(VkGlTexture.getBoundTexture())) {
                VkGlTexture.texSubImage2D(GL_TEXTURE_2D, level, xOffset, yOffset, width, height, format, type, source);
            } else if (source != 0L) {
                VkGlTexture.texSubImage2DPacked(level, xOffset, yOffset, width, height,
                        GLPixelConverter.toRGBA8(source, width, height, format, type));
            }
        } finally {
            if (staged != null) {
                MemoryUtil.memFree(staged);
            }
        }
    }

    private static boolean storedAsBytes(VkGlTexture texture) {
        if (texture == null || texture.getVulkanImage() == null) {
            return true;
        }

        int format = texture.getVulkanImage().format;
        return format == VK10.VK_FORMAT_R8G8B8A8_UNORM || format == VK10.VK_FORMAT_B8G8R8A8_UNORM;
    }

    private static void texParameteri(int target, int name, int value) {
        if (typedTargets && target == GL_TEXTURE_RECTANGLE) {
            target = GL_TEXTURE_2D;
        }

        if (typedTargets && (target == GL_TEXTURE_2D || GLTextureTargets.handles(target))) {
            GLTextureTargets.parameter(target, name, value);
        }

        if (target == GL_TEXTURE_2D) {
            VkGlTexture.texParameteri(target, name, value);
        } else if (typedTargets && GLTextureTargets.handles(target)) {
            return;
        } else {
            JNI.callV(target, name, value, texParameteri);
        }
    }

    private static void texParameterf(int target, int name, float value) {
        if (typedTargets && target == GL_TEXTURE_RECTANGLE) {
            target = GL_TEXTURE_2D;
        }

        if (typedTargets && (target == GL_TEXTURE_2D || GLTextureTargets.handles(target))) {
            GLTextureTargets.parameter(target, name, (int) value);
            if (target != GL_TEXTURE_2D) {
                return;
            }
        }

        if (target != GL_TEXTURE_2D) {
            JNI.callV(target, name, value, texParameterf);
            return;
        }

        switch (name) {
            case 0x2800, 0x2801, 0x2802, 0x2803, 0x813B, 0x813D -> VkGlTexture.texParameteri(target, name, (int) value);
            default -> {
            }
        }
    }

    private static void generateMipmap(int target) {
        if (typedTargets && (target == GL_TEXTURE_2D || GLTextureTargets.handles(target))) {
            GLTextureTargets.generateMipmap(target);
            if (target != GL_TEXTURE_2D) {
                return;
            }
        }

        if (target == GL_TEXTURE_2D) {
            VkGlTexture.generateMipmap(target);
        } else {
            JNI.callV(target, generateMipmap);
        }
    }

    private static void pixelStorei(int name, int value) {
        VkGlTexture.pixelStoreI(name, value);
        JNI.callV(name, value, pixelStorei);
    }

    private static int driverInteger(int name) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long out = MemoryUtil.memAddress(stack.ints(0));
            JNI.callPV(name, out, getIntegerv);
            return MemoryUtil.memGetInt(out);
        }
    }

    private static void getIntegerv(int name, long out) {
        if (shaderRouting && GLShaderRoutes.handlesQuery(name)) {
            MemoryUtil.memPutInt(out, GLShaderRoutes.query(name));
            return;
        }

        switch (name) {
            case GL_TEXTURE_BINDING_2D -> MemoryUtil.memPutInt(out, VkGlTexture.getBoundTextureId());
            case GL_ACTIVE_TEXTURE -> MemoryUtil.memPutInt(out, GL_TEXTURE0 + VkGlTexture.getActiveTexture());
            case GL_VIEWPORT -> {
                int height = GlStateManager.Viewport.height();
                MemoryUtil.memPutInt(out, GlStateManager.Viewport.x());
                MemoryUtil.memPutInt(out + 4, VkGlFramebuffer.viewportY());
                MemoryUtil.memPutInt(out + 8, GlStateManager.Viewport.width());
                MemoryUtil.memPutInt(out + 12, Math.abs(height));
            }
            case GL_SCISSOR_BOX -> {
                for (int n = 0; n < 4; n++) {
                    MemoryUtil.memPutInt(out + 4L * n, scissorBox[n]);
                }
            }
            case GL_DRAW_FRAMEBUFFER_BINDING, GL_READ_FRAMEBUFFER_BINDING -> {
                VkGlFramebuffer framebuffer = VkGlFramebuffer.getBoundFramebuffer();
                MemoryUtil.memPutInt(out, framebuffer != null ? framebuffer.id : 0);
            }
            case GL_VIDMEM_TOTAL_NVX, GL_VIDMEM_AVAILABLE_NVX -> {
                int slot = name - GL_VIDMEM_TOTAL_NVX;
                long now = System.nanoTime();
                if (vidmemTime[slot] == 0L || now - vidmemTime[slot] > DRIVER_QUERY_INTERVAL) {
                    JNI.callPV(name, out, getIntegerv);
                    vidmem[slot] = MemoryUtil.memGetInt(out);
                    vidmemTime[slot] = now;
                } else {
                    MemoryUtil.memPutInt(out, vidmem[slot]);
                }
            }
            default -> writeIntegers(name, shaderRouting ? GLStateRoutes.query(name) : null, out);
        }
    }

    private static int getError() {
        long now = System.nanoTime();
        if (errorDrainTime != 0L && now - errorDrainTime < DRIVER_QUERY_INTERVAL) {
            return 0;
        }

        errorDrainTime = now;
        for (int i = 0; i < 16; i++) {
            if (JNI.callI(getError) == 0) {
                break;
            }
        }

        return 0;
    }

    private static void getTexLevelParameteriv(int target, int level, int name, long out) {
        if (target != GL_TEXTURE_2D) {
            JNI.callPV(target, level, name, out, getTexLevelParameteriv);
            return;
        }

        MemoryUtil.memPutInt(out, 0);
        VkGlTexture texture = VkGlTexture.getBoundTexture();
        if (texture == null || texture.getVulkanImage() == null || name == GL_TEXTURE_COMPRESSED
                || name == GL_TEXTURE_COMPRESSED_IMAGE_SIZE) {
            return;
        }

        int format = texture.getVulkanImage().format;
        int sized = name == GL_TEXTURE_INTERNAL_FORMAT ? GLFormats.toSizedFormat(format) : 0;
        if (sized != 0) {
            MemoryUtil.memPutInt(out, sized);
        } else {
            MemoryUtil.memPutInt(out, VkGlTexture.getTexLevelParameter(target, level, name));
        }
    }

    private static void compressedTexImage2D(int target, int level, int internalFormat, int width, int height, int border,
                                             int size, long data) {
        if (target != GL_TEXTURE_2D) {
            JNI.callPV(target, level, internalFormat, width, height, border, size, data, compressedTexImage2D);
            return;
        }

        VkGlTexture.texImage2D(target, level, GL_RGBA8, width, height, border, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
        if (!reportedCompressed) {
            reportedCompressed = true;
            LOGGER.warn("A mod uploaded compressed texture data (format 0x{}). The renderer has no decoder for it, so "
                    + "the texture is allocated and left empty.", Integer.toHexString(internalFormat));
        }
    }

    private static void getTexImage(int target, int level, int format, int type, long pixels) {
        if (target != GL_TEXTURE_2D) {
            JNI.callPV(target, level, format, type, pixels, getTexImage);
            return;
        }

        VkGlTexture texture = VkGlTexture.getBoundTexture();
        if (texture == null || texture.getVulkanImage() == null) {
            return;
        }

        if (VkGlBuffer.getPixelPackBufferBound() != null || driverInteger(GL_PIXEL_PACK_BUFFER_BINDING) == 0) {
            VkGlTexture.getTexImage(texture.id, level, format, type, pixels);
            return;
        }

        int width = Math.max(1, texture.getVulkanImage().width >> level);
        int height = Math.max(1, texture.getVulkanImage().height >> level);
        long size = PixelTransfer.packedSize(width, height, format, type);
        ByteBuffer packed = MemoryUtil.memCalloc((int) size);
        try {
            VkGlTexture.getTexImage(texture.id, level, format, type, MemoryUtil.memAddress(packed));
            GL15C.nglBufferSubData(GL_PIXEL_PACK_BUFFER, pixels, size, MemoryUtil.memAddress(packed));
        } finally {
            MemoryUtil.memFree(packed);
        }
    }

}
