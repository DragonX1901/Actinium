package net.actinium.interop;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public final class ActiniumGLState {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/GLState");

    public static final int MAX_TEXTURE_UNITS = 32;
    public static final int MAX_VERTEX_ATTRIBS = 16;

    private static final ActiniumGLState INSTANCE = new ActiniumGLState();

    public static ActiniumGLState get() {
        return INSTANCE;
    }

    private final AtomicInteger nextName = new AtomicInteger(1);
    private final Map<Integer, GLTexture> textures = new HashMap<>();
    private final Map<Integer, GLBuffer> buffers = new HashMap<>();
    private final Map<Integer, GLVertexArray> vertexArrays = new HashMap<>();
    private final Map<Integer, GLProgram> programs = new HashMap<>();
    private final Map<Integer, GLShader> shaders = new HashMap<>();
    private final Map<Integer, GLFramebuffer> framebuffers = new HashMap<>();

    private int activeTextureUnit = 0;
    private final int[] boundTexture2D = new int[MAX_TEXTURE_UNITS];
    private int boundArrayBuffer = 0;
    private int boundElementArrayBuffer = 0;
    private int boundUniformBuffer = 0;
    private int boundVertexArray = 0;
    private int boundProgram = 0;
    private int boundDrawFramebuffer = 0;
    private int boundReadFramebuffer = 0;

    private boolean blendEnabled = false;
    private int blendSrcRgb = GLConstants.GL_ONE;
    private int blendDstRgb = GLConstants.GL_ZERO;
    private int blendSrcAlpha = GLConstants.GL_ONE;
    private int blendDstAlpha = GLConstants.GL_ZERO;
    private int blendEquation = GLConstants.GL_FUNC_ADD;

    private boolean depthTestEnabled = false;
    private boolean depthWriteEnabled = true;
    private int depthFunc = GLConstants.GL_LESS;

    private boolean cullEnabled = false;
    private int cullFace = GLConstants.GL_BACK;
    private int frontFace = GLConstants.GL_CCW;

    private boolean scissorEnabled = false;
    private final int[] scissorBox = new int[4];
    private final int[] viewport = new int[4];

    private final boolean[] colorMask = {true, true, true, true};
    private final float[] clearColor = new float[4];
    private float clearDepth = 1.0f;
    private float lineWidth = 1.0f;
    private int polygonMode = GLConstants.GL_FILL;
    private int blendEquationAlpha = GLConstants.GL_FUNC_ADD;
    private final float[] blendColour = new float[4];
    private final float[] depthRange = {0.0f, 1.0f};
    private final boolean[] offsetEnabled = new boolean[3];
    private float offsetFactor;
    private float offsetUnits;
    private boolean logicOpEnabled;
    private int logicOp = 0x1503;
    private boolean depthClampEnabled;
    private boolean restartEnabled;
    private boolean restartFixed;
    private int restartIndex;
    private boolean rasterizerDiscard;
    private boolean stencilEnabled;
    private int clearStencil;
    private final StencilFace stencilFront = new StencilFace();
    private final StencilFace stencilBack = new StencilFace();
    private StencilOps stencilOps;
    private int stencilRevision;

    private int generation = 0;

    private final MatrixStack modelView = new MatrixStack();
    private final MatrixStack projection = new MatrixStack();
    private final MatrixStack[] textureMatrices = new MatrixStack[MAX_TEXTURE_UNITS];
    private int matrixMode = GLConstants.GL_MODELVIEW;

    private final float[] fogColor = new float[4];
    private float fogStart = 0.0f;
    private float fogEnd = 1.0f;
    private float fogDensity = 1.0f;

    static final class StencilFace {
        int func = GLConstants.GL_ALWAYS;
        int reference;
        int readMask = -1;
        int writeMask = -1;
        int fail = 0x1E00;
        int depthFail = 0x1E00;
        int pass = 0x1E00;
    }

    record StencilOps(int frontFunc, int frontFail, int frontDepthFail, int frontPass,
                      int backFunc, int backFail, int backDepthFail, int backPass) {
    }

    private ActiniumGLState() {
        Arrays.fill(boundTexture2D, 0);
        for (int i = 0; i < textureMatrices.length; i++) {
            textureMatrices[i] = new MatrixStack();
        }
    }

    public static final class MatrixStack {
        private final Deque<float[]> saved = new ArrayDeque<>();
        private float[] current = identity();

        public float[] current() {
            return current;
        }

        public void loadIdentity() {
            current = identity();
        }

        public void load(float[] values) {
            System.arraycopy(values, 0, current, 0, 16);
        }

        public void multiply(float[] right) {
            current = multiply(current, right);
        }

        public void push() {
            saved.push(current.clone());
        }

        public void pop() {
            float[] restored = saved.poll();
            if (restored != null) {
                current = restored;
            }
        }

        public static float[] identity() {
            return new float[]{1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
        }

        public static float[] multiply(float[] left, float[] right) {
            float[] out = new float[16];
            for (int column = 0; column < 4; column++) {
                for (int row = 0; row < 4; row++) {
                    float sum = 0.0f;
                    for (int i = 0; i < 4; i++) {
                        sum += left[i * 4 + row] * right[column * 4 + i];
                    }
                    out[column * 4 + row] = sum;
                }
            }
            return out;
        }
    }

    public static final class GLTexture {
        public final int name;
        public long vkImage;
        public long vkImageView;
        public long vkSampler;
        public long allocation;
        public int width;
        public int height;
        public int internalFormat;
        public int minFilter = GLConstants.GL_NEAREST_MIPMAP_LINEAR;
        public int magFilter = GLConstants.GL_LINEAR;
        public int wrapS = GLConstants.GL_REPEAT;
        public int wrapT = GLConstants.GL_REPEAT;
        public int wrapR = GLConstants.GL_REPEAT;
        public int border = org.lwjgl.vulkan.VK10.VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK;

        public int currentLayout;
        public boolean storageCapable;
        public boolean storageGeneral;
        public boolean borrowed;
        public int baseLayer;
        public int baseLevel;
        int slice;
        boolean volume;
        public int layers = 1;
        public int samples = 1;
        public int mipLevels = 1;
        public boolean mipmapped;
        public long attachmentView;
        public int definedLevels = 1;
        public int maxLevel = 1000;
        float samplerLod = -1.0f;
        long usedEpoch = -1L;
        TypedTextures.Texture owner;
        GLTexture parent;
        final Map<Integer, GLTexture> levelTextures = new HashMap<>();

        void markUsed() {
            usedEpoch = TransferQueue.epoch();
            if (parent != null) {
                parent.usedEpoch = usedEpoch;
            }
            if (owner != null) {
                owner.usedEpoch = usedEpoch;
            }
        }

        GLTexture(int name) {
            this.name = name;
        }
    }

    public static final class GLBuffer {
        public final int name;
        public long vkBuffer;
        public long allocation;
        public long size;
        public int usageHint;
        public ByteBuffer mapped;

        public boolean persistentlyMapped;
        public boolean readable;
        public long mapAddress;
        public long mapOffset;
        public long mapLength;
        public boolean mapTemporary;
        public int mapAccess;
        int extraUsage;
        boolean blank;
        long usedEpoch = Long.MIN_VALUE / 2;
        long stagedEpoch = Long.MIN_VALUE / 2;
        long revision;

        void markUsed() {
            usedEpoch = TransferQueue.epoch();
        }

        GLBuffer(int name) {
            this.name = name;
        }
    }

    public static final class GLVertexArray {
        public final int name;
        public final VertexAttrib[] attribs = new VertexAttrib[MAX_VERTEX_ATTRIBS];
        public final String[] elementNames = new String[MAX_VERTEX_ATTRIBS];
        public int elementBuffer = 0;

        GLVertexArray(int name) {
            this.name = name;
        }
    }

    public static final class VertexAttrib {
        public boolean enabled;
        public int buffer;
        public int size;
        public int type;
        public boolean normalized;
        public int stride;
        public long offset;
        public int divisor;

        int effectiveStride() {
            if (stride != 0) {
                return stride;
            }
            int bytes = switch (type) {
                case GLConstants.GL_BYTE, GLConstants.GL_UNSIGNED_BYTE -> 1;
                case GLConstants.GL_SHORT, GLConstants.GL_UNSIGNED_SHORT -> 2;
                default -> 4;
            };
            return Math.clamp(size, 1, 4) * bytes;
        }

        boolean sharesBinding(VertexAttrib other) {
            return buffer == other.buffer && divisor == other.divisor && effectiveStride() == other.effectiveStride();
        }
    }

    public static final class GLShader {
        public final int name;
        public final int type;
        public String source = "";
        public boolean compiled;
        public String infoLog = "";
        public boolean deleted;

        GLShader(int name, int type) {
            this.name = name;
            this.type = type;
        }
    }

    public static final class GLProgram {
        public final int name;
        public long vertexModule;
        public long fragmentModule;
        public long geometryModule;
        public boolean compute;
        public boolean translated;
        public long computePipeline;
        public long descriptorSetLayout;
        public long pipelineLayout;

        public ByteBuffer uniformStaging;
        public boolean uniformsDirty;
        ByteBuffer uniformShadow;
        int uniformOffset = -1;
        int uniformEpoch = -1;
        long cachedSet;
        int cachedSetEpoch = -1;
        int cachedSetUniformOffset = -1;
        long cachedSetUniformBuffer;
        public int dynamicOffset = -1;
        long[] boundViews = new long[0];
        long[] boundSamplers = new long[0];
        int[] boundBindings = new int[0];
        boolean[] boundGeneral = new boolean[0];
        long[] boundResources = new long[0];
        long[] resolvedResources = new long[0];
        public final Map<String, Integer> uniformOffsets = new HashMap<>();

        public final List<Integer> attachedShaders = new ArrayList<>();
        public final Map<String, Integer> boundAttributes = new LinkedHashMap<>();
        public final Map<String, Integer> boundOutputs = new LinkedHashMap<>();
        public final Map<String, Integer> attributeLocations = new LinkedHashMap<>();
        public final Map<String, Integer> samplerBindings = new LinkedHashMap<>();
        public final Map<Integer, String> samplerTypes = new java.util.HashMap<>();
        public final Map<String, Integer> builtinUniforms = new LinkedHashMap<>();
        public final Map<Integer, String> vertexInputKinds = new LinkedHashMap<>();
        public final Map<Integer, String> vertexInputSemantics = new LinkedHashMap<>();
        public final List<int[]> uniformLayout = new ArrayList<>();
        public final Map<String, int[]> uniformArrays = new HashMap<>();
        public final List<int[]> bufferDescriptors = new ArrayList<>();
        public final List<int[]> imageDescriptors = new ArrayList<>();
        public final Map<String, Integer> imageLocations = new HashMap<>();
        public final List<String> uniformBlockNames = new ArrayList<>();
        public final List<String> storageBlockNames = new ArrayList<>();
        public final List<Integer> uniformBlockSizes = new ArrayList<>();
        public int[] uniformBlockPoints = new int[0];
        public int[] storageBlockPoints = new int[0];
        public int[] imageUnits = new int[0];
        public int[] samplerUnits = new int[0];
        public boolean linked;
        public String infoLog = "";
        ShaderConverter.Pending pending;
        public String[] feedbackVaryings = new String[0];
        public boolean feedbackSeparate;
        int[] feedbackStrides = new int[0];
        int[] feedbackStreams = new int[0];
        List<int[]> movedLocations;

        GLProgram(int name) {
            this.name = name;
        }
    }

    public static final class GLFramebuffer {
        public final int name;
        public int colorTexture;
        public final int[] extraColorTextures = new int[7];
        public int[] drawBuffers = {GLConstants.GL_COLOR_ATTACHMENT0};
        public int readBuffer = GLConstants.GL_COLOR_ATTACHMENT0;
        public int depthTexture;
        public long vkRenderPass;
        public long vkFramebuffer;
        public final long[] colorAttachments = new long[8];
        public long depthAttachment;
        public int width;
        public int height;

        GLFramebuffer(int name) {
            this.name = name;
        }
    }

    public int genTexture() {
        int name = nextName.getAndIncrement();
        textures.put(name, new GLTexture(name));
        return name;
    }

    public int genBuffer() {
        int name = nextName.getAndIncrement();
        buffers.put(name, new GLBuffer(name));
        return name;
    }

    public int genVertexArray() {
        int name = nextName.getAndIncrement();
        vertexArrays.put(name, new GLVertexArray(name));
        return name;
    }

    public int genFramebuffer() {
        int name = nextName.getAndIncrement();
        framebuffers.put(name, new GLFramebuffer(name));
        return name;
    }

    public void deleteFramebuffer(int name) {
        framebuffers.remove(name);
        if (boundDrawFramebuffer == name) {
            boundDrawFramebuffer = 0;
        }
        if (boundReadFramebuffer == name) {
            boundReadFramebuffer = 0;
        }
        generation++;
    }

    public void vertexAttribDivisor(int index, int divisor) {
        if (outOfRange(index, "glVertexAttribDivisor")) {
            return;
        }
        GLVertexArray vao = vertexArrays.get(boundVertexArray);
        if (vao == null) {
            return;
        }
        VertexAttrib attrib = vao.attribs[index] != null ? vao.attribs[index] : (vao.attribs[index] = new VertexAttrib());
        attrib.divisor = divisor;
        generation++;
    }

    public int createShader(int type) {
        int name = nextName.getAndIncrement();
        shaders.put(name, new GLShader(name, type));
        return name;
    }

    public int createProgram() {
        int name = nextName.getAndIncrement();
        programs.put(name, new GLProgram(name));
        return name;
    }

    public GLBuffer deleteBuffer(int name) {
        GLBuffer buffer = buffers.remove(name);
        if (buffer == null) {
            return null;
        }
        if (boundArrayBuffer == name) {
            boundArrayBuffer = 0;
        }
        if (boundElementArrayBuffer == name) {
            boundElementArrayBuffer = 0;
        }
        if (boundUniformBuffer == name) {
            boundUniformBuffer = 0;
        }
        boundOtherBuffers.values().removeIf(bound -> bound == name);
        return buffer;
    }

    public void deleteVertexArray(int name) {
        if (name != 0 && vertexArrays.remove(name) != null && boundVertexArray == name) {
            boundVertexArray = 0;
        }
    }

    public GLTexture deleteTexture(int name) {
        GLTexture texture = textures.remove(name);
        if (texture == null) {
            return null;
        }
        for (int unit = 0; unit < boundTexture2D.length; unit++) {
            if (boundTexture2D[unit] == name) {
                boundTexture2D[unit] = 0;
            }
        }
        for (int unit = 0; unit < imageUnitTextures.length; unit++) {
            if (imageUnitTextures[unit] == name) {
                imageUnitTextures[unit] = 0;
            }
        }
        return texture;
    }

    private final Map<Integer, GLTexture> samplerObjects = new HashMap<>();
    private final int[] boundSamplerObjects = new int[MAX_TEXTURE_UNITS];
    private int nextSamplerName = 1;

    public int genSampler() {
        int name = nextSamplerName++;
        GLTexture sampler = new GLTexture(-name);
        sampler.minFilter = GLConstants.GL_NEAREST_MIPMAP_LINEAR;
        samplerObjects.put(name, sampler);
        return name;
    }

    public void deleteSampler(int name) {
        if (samplerObjects.remove(name) != null) {
            for (int unit = 0; unit < boundSamplerObjects.length; unit++) {
                if (boundSamplerObjects[unit] == name) {
                    boundSamplerObjects[unit] = 0;
                }
            }
        }
    }

    public void bindSampler(int unit, int name) {
        if (unit >= 0 && unit < boundSamplerObjects.length) {
            boundSamplerObjects[unit] = name;
        }
    }

    public GLTexture samplerObject(int name) {
        return samplerObjects.get(name);
    }

    public GLTexture boundSamplerObject(int unit) {
        return unit >= 0 && unit < boundSamplerObjects.length && boundSamplerObjects[unit] != 0
                ? samplerObjects.get(boundSamplerObjects[unit]) : null;
    }

    public java.util.List<GLTexture> allTextures() {
        return new ArrayList<>(textures.values());
    }

    public GLTexture texture(int name) {
        return textures.get(name);
    }

    public GLBuffer buffer(int name) {
        return buffers.get(name);
    }

    public GLVertexArray vertexArray(int name) {
        return vertexArrays.get(name);
    }

    public GLProgram program(int name) {
        return programs.get(name);
    }

    public GLShader shader(int name) {
        return shaders.get(name);
    }

    public void deleteShader(int name) {
        GLShader shader = shaders.get(name);
        if (shader != null) {
            shader.deleted = true;
            releaseShader(name);
        }
    }

    public void releaseShader(int name) {
        GLShader shader = shaders.get(name);
        if (shader == null || !shader.deleted) {
            return;
        }
        for (GLProgram program : programs.values()) {
            if (program.attachedShaders.contains(name)) {
                return;
            }
        }
        shaders.remove(name);
    }

    public void removeProgram(int name) {
        GLProgram program = programs.remove(name);
        if (program != null) {
            for (int shader : program.attachedShaders) {
                releaseShader(shader);
            }
        }
        if (boundProgram == name) {
            boundProgram = 0;
            generation++;
        }
    }

    public GLFramebuffer framebuffer(int name) {
        return framebuffers.get(name);
    }

    public void activeTexture(int unit) {
        int index = unit - GLConstants.GL_TEXTURE0;
        if (index < 0 || index >= MAX_TEXTURE_UNITS) {
            LOGGER.warn("glActiveTexture({}) out of range, ignoring", unit);
            return;
        }
        activeTextureUnit = index;
    }

    public void bindTexture(int target, int name) {
        if (target != GLConstants.GL_TEXTURE_2D) {
            LOGGER.debug("bindTexture on non-2D target 0x{}", Integer.toHexString(target));
        }
        if (boundTexture2D[activeTextureUnit] != name) {
            boundTexture2D[activeTextureUnit] = name;
            generation++;
        }
    }

    public void bindBuffer(int target, int name) {
        switch (target) {
            case GLConstants.GL_ARRAY_BUFFER -> boundArrayBuffer = name;
            case GLConstants.GL_ELEMENT_ARRAY_BUFFER -> {
                boundElementArrayBuffer = name;
                GLVertexArray vao = vertexArrays.get(boundVertexArray);
                if (vao != null) {
                    vao.elementBuffer = name;
                }
            }
            case GLConstants.GL_UNIFORM_BUFFER -> boundUniformBuffer = name;
            default -> boundOtherBuffers.put(target, name);
        }
    }

    private final Map<Integer, Integer> boundOtherBuffers = new HashMap<>();
    private final Map<Integer, long[][]> indexedBuffers = new HashMap<>();
    private final int[] imageUnitTextures = new int[16];
    private final int[] imageUnitLevels = new int[16];

    public int boundBuffer(int target) {
        return switch (target) {
            case GLConstants.GL_ARRAY_BUFFER -> boundArrayBuffer;
            case GLConstants.GL_ELEMENT_ARRAY_BUFFER -> boundElementArrayBuffer;
            case GLConstants.GL_UNIFORM_BUFFER -> boundUniformBuffer;
            default -> boundOtherBuffers.getOrDefault(target, 0);
        };
    }

    public void bindBufferRange(int target, int index, int name, long offset, long size) {
        if (index < 0 || index >= 96) {
            return;
        }
        bindBuffer(target, name);
        if (target == TransformFeedback.GL_TRANSFORM_FEEDBACK_BUFFER) {
            TransformFeedback.bindBuffer(index, name, offset, size);
            return;
        }
        indexedBuffers.computeIfAbsent(target, t -> new long[96][])[index] = name == 0 ? null : new long[]{name, offset, size};
    }

    public long[] indexedBuffer(int target, int index) {
        long[][] bindings = indexedBuffers.get(target);
        return bindings == null || index < 0 || index >= bindings.length ? null : bindings[index];
    }

    public void bindImageTexture(int unit, int texture, int level) {
        if (unit >= 0 && unit < imageUnitTextures.length) {
            imageUnitTextures[unit] = texture;
            imageUnitLevels[unit] = level;
        }
    }

    public int imageUnitTexture(int unit) {
        return unit >= 0 && unit < imageUnitTextures.length ? imageUnitTextures[unit] : 0;
    }

    public void bindVertexArray(int name) {
        if (boundVertexArray != name) {
            boundVertexArray = name;
            GLVertexArray vao = vertexArrays.get(name);
            boundElementArrayBuffer = vao != null ? vao.elementBuffer : 0;
            generation++;
        }
    }

    public void useProgram(int name) {
        if (boundProgram != name) {
            boundProgram = name;
            generation++;
        }
    }

    public void bindFramebuffer(int target, int name) {
        switch (target) {
            case GLConstants.GL_FRAMEBUFFER -> {
                boundDrawFramebuffer = name;
                boundReadFramebuffer = name;
            }
            case GLConstants.GL_DRAW_FRAMEBUFFER -> boundDrawFramebuffer = name;
            case GLConstants.GL_READ_FRAMEBUFFER -> boundReadFramebuffer = name;
            default -> { }
        }
        generation++;
    }

    public void enable(int cap) {
        setCap(cap, true);
    }

    public void disable(int cap) {
        setCap(cap, false);
    }

    private final int[] bufferBlend = {-1, -1, -1, -1, -1, -1, -1, -1};
    private final int[][] bufferFunc = new int[8][];
    private final int[] bufferMask = {-1, -1, -1, -1, -1, -1, -1, -1};
    private boolean bufferOverrides;

    public void enablei(int cap, int index, boolean on) {
        if (cap != GLConstants.GL_BLEND || index < 0 || index >= 8) {
            return;
        }
        bufferBlend[index] = on ? 1 : 0;
        bufferOverrides = true;
        generation++;
    }

    public void blendFuncSeparatei(int index, int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        if (index < 0 || index >= 8) {
            return;
        }
        bufferFunc[index] = new int[]{srcRgb, dstRgb, srcAlpha, dstAlpha};
        bufferOverrides = true;
        generation++;
    }

    public void colorMaski(int index, boolean r, boolean g, boolean b, boolean a) {
        if (index < 0 || index >= 8) {
            return;
        }
        bufferMask[index] = (r ? 1 : 0) | (g ? 2 : 0) | (b ? 4 : 0) | (a ? 8 : 0);
        bufferOverrides = true;
        generation++;
    }

    private java.util.List<Integer> bufferState() {
        if (!bufferOverrides) {
            return null;
        }
        java.util.List<Integer> list = new java.util.ArrayList<>(48);
        for (int i = 0; i < 8; i++) {
            list.add(bufferBlend[i]);
            list.add(bufferMask[i]);
            int[] func = bufferFunc[i];
            for (int j = 0; j < 4; j++) {
                list.add(func == null ? -1 : func[j]);
            }
        }
        return java.util.List.copyOf(list);
    }

    private void setCap(int cap, boolean on) {
        switch (cap) {
            case GLConstants.GL_BLEND -> {
                blendEnabled = on;
                java.util.Arrays.fill(bufferBlend, -1);
            }
            case GLConstants.GL_DEPTH_TEST -> depthTestEnabled = on;
            case GLConstants.GL_CULL_FACE -> cullEnabled = on;
            case GLConstants.GL_SCISSOR_TEST -> scissorEnabled = on;
            case 0x0B90 -> stencilEnabled = on;
            case 0x2A01 -> offsetEnabled[0] = on;
            case 0x2A02 -> offsetEnabled[1] = on;
            case 0x8037 -> offsetEnabled[2] = on;
            case 0x0BF2 -> logicOpEnabled = on;
            case 0x864F -> depthClampEnabled = on;
            case 0x8F9D -> restartEnabled = on;
            case 0x8D69 -> restartFixed = on;
            case 0x8C89 -> rasterizerDiscard = on;
            default -> {
                LOGGER.debug("Ignoring glEnable/Disable(0x{})", Integer.toHexString(cap));
                return;
            }
        }
        generation++;
    }

    public void blendFuncSeparate(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        java.util.Arrays.fill(bufferFunc, null);
        blendSrcRgb = srcRgb;
        blendDstRgb = dstRgb;
        blendSrcAlpha = srcAlpha;
        blendDstAlpha = dstAlpha;
        generation++;
    }

    public void blendEquation(int mode) {
        blendEquationSeparate(mode, mode);
    }

    public void blendEquationSeparate(int rgb, int alpha) {
        blendEquation = rgb;
        blendEquationAlpha = alpha;
        generation++;
    }

    public void blendColour(float r, float g, float b, float a) {
        blendColour[0] = r;
        blendColour[1] = g;
        blendColour[2] = b;
        blendColour[3] = a;
    }

    float[] blendColour() {
        return blendColour;
    }

    public void depthRange(float near, float far) {
        depthRange[0] = Math.clamp(near, 0.0f, 1.0f);
        depthRange[1] = Math.clamp(far, 0.0f, 1.0f);
    }

    float[] depthRange() {
        return depthRange;
    }

    public void polygonOffset(float factor, float units) {
        offsetFactor = factor;
        offsetUnits = units;
    }

    boolean polygonOffsetEnabled() {
        return offsetEnabled[polygonMode == GLConstants.GL_POINT ? 0 : polygonMode == GLConstants.GL_LINE ? 1 : 2];
    }

    float offsetFactor() {
        return offsetFactor;
    }

    float offsetUnits() {
        return offsetUnits;
    }

    public void logicOp(int op) {
        logicOp = op;
        generation++;
    }

    public void primitiveRestartIndex(int index) {
        restartIndex = index;
        generation++;
    }

    boolean rasterizerDiscard() {
        return rasterizerDiscard;
    }

    int restartIndex() {
        return restartIndex;
    }

    boolean restartEnabled() {
        return restartFixed || restartEnabled;
    }

    boolean customRestart() {
        return restartEnabled && !restartFixed;
    }

    public void stencilFunc(int face, int func, int reference, int mask) {
        for (StencilFace side : sides(face)) {
            side.func = func;
            side.reference = reference & 0xFF;
            side.readMask = mask;
        }
        stencilChanged();
    }

    public void stencilOp(int face, int fail, int depthFail, int pass) {
        for (StencilFace side : sides(face)) {
            side.fail = fail;
            side.depthFail = depthFail;
            side.pass = pass;
        }
        stencilChanged();
    }

    public void stencilMask(int face, int mask) {
        for (StencilFace side : sides(face)) {
            side.writeMask = mask;
        }
        stencilChanged();
    }

    private StencilFace[] sides(int face) {
        return switch (face) {
            case GLConstants.GL_FRONT -> new StencilFace[]{stencilFront};
            case GLConstants.GL_BACK -> new StencilFace[]{stencilBack};
            default -> new StencilFace[]{stencilFront, stencilBack};
        };
    }

    private void stencilChanged() {
        stencilOps = null;
        stencilRevision++;
        generation++;
    }

    private StencilOps stencilOps() {
        if (!stencilEnabled) {
            return null;
        }
        if (stencilOps == null) {
            stencilOps = new StencilOps(stencilFront.func, stencilFront.fail, stencilFront.depthFail, stencilFront.pass,
                    stencilBack.func, stencilBack.fail, stencilBack.depthFail, stencilBack.pass);
        }
        return stencilOps;
    }

    boolean stencilEnabled() {
        return stencilEnabled;
    }

    int stencilRevision() {
        return stencilRevision;
    }

    StencilFace stencilFront() {
        return stencilFront;
    }

    StencilFace stencilBack() {
        return stencilBack;
    }

    public void clearStencil(int value) {
        clearStencil = value & 0xFF;
    }

    int clearStencil() {
        return clearStencil;
    }

    public boolean capability(int cap) {
        return switch (cap) {
            case GLConstants.GL_BLEND -> blendEnabled;
            case GLConstants.GL_DEPTH_TEST -> depthTestEnabled;
            case GLConstants.GL_CULL_FACE -> cullEnabled;
            case GLConstants.GL_SCISSOR_TEST -> scissorEnabled;
            case 0x0B90 -> stencilEnabled;
            case 0x2A01 -> offsetEnabled[0];
            case 0x2A02 -> offsetEnabled[1];
            case 0x8037 -> offsetEnabled[2];
            case 0x0BF2 -> logicOpEnabled;
            case 0x864F -> depthClampEnabled;
            case 0x8F9D -> restartEnabled;
            case 0x8D69 -> restartFixed;
            case 0x8C89 -> rasterizerDiscard;
            default -> false;
        };
    }

    public void depthFunc(int func) {
        depthFunc = func;
        generation++;
    }

    public void depthMask(boolean write) {
        depthWriteEnabled = write;
        generation++;
    }

    public void colorMask(boolean r, boolean g, boolean b, boolean a) {
        java.util.Arrays.fill(bufferMask, -1);
        colorMask[0] = r;
        colorMask[1] = g;
        colorMask[2] = b;
        colorMask[3] = a;
        generation++;
    }

    public void cullFace(int face) {
        cullFace = face;
        generation++;
    }

    public void frontFace(int dir) {
        frontFace = dir;
        generation++;
    }

    public void polygonMode(int mode) {
        polygonMode = mode;
        generation++;
    }

    public void lineWidth(float w) {
        lineWidth = w;

    }

    public void viewport(int x, int y, int w, int h) {
        viewport[0] = x;
        viewport[1] = y;
        viewport[2] = w;
        viewport[3] = h;

    }

    public void scissor(int x, int y, int w, int h) {
        scissorBox[0] = x;
        scissorBox[1] = y;
        scissorBox[2] = w;
        scissorBox[3] = h;

    }

    public void clearColor(float r, float g, float b, float a) {
        clearColor[0] = r;
        clearColor[1] = g;
        clearColor[2] = b;
        clearColor[3] = a;
    }

    public void clearDepth(float d) {
        clearDepth = Math.max(0.0f, Math.min(1.0f, d));
    }

    public float clearDepth() {
        return clearDepth;
    }

    public int colourMask(int attachment) {
        int mask = attachment < bufferMask.length ? bufferMask[attachment] : -1;
        return mask >= 0 ? mask : packColorMask();
    }

    public void recordElementNames(List<String> names) {
        GLVertexArray vao = vertexArrays.get(boundVertexArray);
        if (vao == null) {
            return;
        }
        Arrays.fill(vao.elementNames, null);
        for (int i = 0; i < Math.min(names.size(), vao.elementNames.length); i++) {
            vao.elementNames[i] = names.get(i);
        }
    }

    public void vertexAttribPointer(int index, int size, int type, boolean normalized, int stride, long offset) {
        if (outOfRange(index, "glVertexAttribPointer")) {
            return;
        }
        GLVertexArray vao = vertexArrays.get(boundVertexArray);
        if (vao == null) {
            LOGGER.warn("glVertexAttribPointer with no VAO bound; call ignored");
            return;
        }
        VertexAttrib attrib = vao.attribs[index] != null ? vao.attribs[index] : (vao.attribs[index] = new VertexAttrib());
        attrib.buffer = boundArrayBuffer;
        attrib.size = size;
        attrib.type = type;
        attrib.normalized = normalized;
        attrib.stride = stride;
        attrib.offset = offset;
        generation++;
    }

    public void enableVertexAttribArray(int index, boolean enabled) {
        if (outOfRange(index, "glEnableVertexAttribArray")) {
            return;
        }
        GLVertexArray vao = vertexArrays.get(boundVertexArray);
        if (vao == null) {
            return;
        }
        VertexAttrib attrib = vao.attribs[index] != null ? vao.attribs[index] : (vao.attribs[index] = new VertexAttrib());
        attrib.enabled = enabled;
        generation++;
    }

    private boolean outOfRange(int index, String call) {
        if (index >= 0 && index < MAX_VERTEX_ATTRIBS) {
            return false;
        }
        LOGGER.warn("{}(index={}) out of range; ignored as GL_INVALID_VALUE would be", call, index);
        return true;
    }

    public void destroyObjects(net.actinium.backend.VulkanBackend backend) {
        TransferQueue.flush(backend);
        org.lwjgl.vulkan.VK10.vkDeviceWaitIdle(backend.device());
        for (GLProgram program : new ArrayList<>(programs.values())) {
            ShaderConverter.destroy(program);
        }
        programs.clear();
        shaders.clear();

        for (GLTexture texture : textures.values()) {
            if (texture.borrowed && texture.parent == null) {
                continue;
            }
            if (texture.attachmentView != 0L) {
                org.lwjgl.vulkan.VK10.vkDestroyImageView(backend.device(), texture.attachmentView, null);
            }
            if (texture.vkImageView != 0L) {
                org.lwjgl.vulkan.VK10.vkDestroyImageView(backend.device(), texture.vkImageView, null);
            }
            if (texture.vkImage != 0L && !texture.borrowed) {
                org.lwjgl.util.vma.Vma.vmaDestroyImage(backend.allocator(), texture.vkImage, texture.allocation);
            }
        }
        textures.clear();

        for (GLBuffer buffer : buffers.values()) {
            if (buffer.vkBuffer != 0L) {
                org.lwjgl.util.vma.Vma.vmaDestroyBuffer(backend.allocator(), buffer.vkBuffer, buffer.allocation);
            }
            buffer.mapped = null;
        }
        buffers.clear();
        vertexArrays.clear();

        for (GLFramebuffer framebuffer : framebuffers.values()) {
            if (framebuffer.vkFramebuffer != 0L) {
                org.lwjgl.vulkan.VK10.vkDestroyFramebuffer(backend.device(), framebuffer.vkFramebuffer, null);
            }
            if (framebuffer.vkRenderPass != 0L) {
                org.lwjgl.vulkan.VK10.vkDestroyRenderPass(backend.device(), framebuffer.vkRenderPass, null);
            }
        }
        framebuffers.clear();

        Arrays.fill(boundTexture2D, 0);
        boundArrayBuffer = 0;
        boundElementArrayBuffer = 0;
        boundUniformBuffer = 0;
        boundVertexArray = 0;
        boundProgram = 0;
        boundDrawFramebuffer = 0;
        boundReadFramebuffer = 0;
        generation++;
    }

    public void matrixMode(int mode) {
        matrixMode = mode;
    }

    public MatrixStack currentMatrix() {
        return switch (matrixMode) {
            case GLConstants.GL_PROJECTION -> projection;
            case GLConstants.GL_TEXTURE -> textureMatrices[activeTextureUnit];
            default -> modelView;
        };
    }

    public MatrixStack modelViewMatrix() {
        return modelView;
    }

    public MatrixStack projectionMatrix() {
        return projection;
    }

    public MatrixStack textureMatrix(int unit) {
        return textureMatrices[Math.clamp(unit, 0, MAX_TEXTURE_UNITS - 1)];
    }

    public void fog(int parameter, float value) {
        switch (parameter) {
            case GLConstants.GL_FOG_START -> fogStart = value;
            case GLConstants.GL_FOG_END -> fogEnd = value;
            case GLConstants.GL_FOG_DENSITY -> fogDensity = value;
            default -> LOGGER.debug("Ignoring glFog parameter 0x{}", Integer.toHexString(parameter));
        }
    }

    public void fogColor(float r, float g, float b, float a) {
        fogColor[0] = r;
        fogColor[1] = g;
        fogColor[2] = b;
        fogColor[3] = a;
    }

    public float[] fogColor() {
        return fogColor;
    }

    public float fogStart() {
        return fogStart;
    }

    public float fogEnd() {
        return fogEnd;
    }

    public float fogDensity() {
        return fogDensity;
    }

    public int activeTextureUnit() {
        return activeTextureUnit;
    }

    public int boundTexture(int unit) {
        return boundTexture2D[unit];
    }

    public int boundArrayBuffer() {
        return boundArrayBuffer;
    }

    public int boundElementArrayBuffer() {
        return boundElementArrayBuffer;
    }

    public int boundUniformBuffer() {
        return boundUniformBuffer;
    }

    public int boundVertexArray() {
        return boundVertexArray;
    }

    public int boundProgram() {
        return boundProgram;
    }

    public int boundReadFramebuffer() {
        return boundReadFramebuffer;
    }

    public int boundDrawFramebuffer() {
        return boundDrawFramebuffer;
    }

    public int[] query(int name) {
        return switch (name) {
            case 0x0BE1, 0x80C9 -> new int[]{blendSrcRgb};
            case 0x0BE0, 0x80C8 -> new int[]{blendDstRgb};
            case 0x80CB -> new int[]{blendSrcAlpha};
            case 0x80CA -> new int[]{blendDstAlpha};
            case 0x8009 -> new int[]{blendEquation};
            case 0x883D -> new int[]{blendEquationAlpha};
            case 0x0B74 -> new int[]{depthFunc};
            case 0x0B72 -> new int[]{depthWriteEnabled ? 1 : 0};
            case 0x0B71 -> new int[]{depthTestEnabled ? 1 : 0};
            case 0x0BE2 -> new int[]{blendEnabled ? 1 : 0};
            case 0x0B44 -> new int[]{cullEnabled ? 1 : 0};
            case 0x0B45 -> new int[]{cullFace};
            case 0x0C11 -> new int[]{scissorEnabled ? 1 : 0};
            case 0x0B40 -> new int[]{polygonMode};
            case 0x0C10 -> scissorBox.clone();
            case 0x0BA2 -> viewport.clone();
            case 0x0C23 -> new int[]{colorMask[0] ? 1 : 0, colorMask[1] ? 1 : 0, colorMask[2] ? 1 : 0, colorMask[3] ? 1 : 0};
            default -> null;
        };
    }

    public float[] queryFloats(int name) {
        return switch (name) {
            case 0x0C22 -> clearColor.clone();
            case 0x0B73 -> new float[]{clearDepth};
            case 0x8005 -> blendColour.clone();
            case 0x0B70 -> depthRange.clone();
            default -> null;
        };
    }

    public boolean blendEnabled() {
        return blendEnabled;
    }

    public boolean depthTestEnabled() {
        return depthTestEnabled;
    }

    public boolean depthWriteEnabled() {
        return depthWriteEnabled;
    }

    public boolean cullEnabled() {
        return cullEnabled;
    }

    public boolean scissorEnabled() {
        return scissorEnabled;
    }

    public int[] viewportBox() {
        return viewport;
    }

    public int[] scissorBox() {
        return scissorBox;
    }

    public float lineWidth() {
        return lineWidth;
    }

    public int generation() {
        return generation;
    }

    public PipelineKey pipelineKey(int glPrimitiveTopology) {
        return new PipelineKey(
                boundProgram,
                FramebufferCache.signature(this, boundDrawFramebuffer),
                glPrimitiveTopology,
                blendEnabled, blendSrcRgb, blendDstRgb, blendSrcAlpha, blendDstAlpha, blendEquation,
                depthTestEnabled, depthWriteEnabled, depthFunc,
                cullEnabled, cullFace, frontFace, polygonMode,
                packColorMask(),
                vertexLayoutHash(),
                bufferState(),
                blendEquationAlpha,
                stencilOps(),
                logicOpEnabled ? logicOp : -1,
                polygonOffsetEnabled(),
                depthClampEnabled,
                restartEnabled(),
                rasterizerDiscard);
    }

    private int packColorMask() {
        return (colorMask[0] ? 1 : 0) | (colorMask[1] ? 2 : 0) | (colorMask[2] ? 4 : 0) | (colorMask[3] ? 8 : 0);
    }

    private int vertexLayoutHash() {
        GLVertexArray vao = vertexArrays.get(boundVertexArray);
        if (vao == null) {
            return 0;
        }
        int hash = 1;
        VertexAttrib[] buffers = new VertexAttrib[vao.attribs.length];
        int distinct = 0;
        for (int index = 0; index < vao.attribs.length; index++) {
            VertexAttrib a = vao.attribs[index];
            if (a == null || !a.enabled) {
                hash = hash * 31;
                continue;
            }

            int binding = -1;
            for (int i = 0; i < distinct; i++) {
                if (buffers[i].sharesBinding(a)) {
                    binding = i;
                    break;
                }
            }
            if (binding < 0) {
                binding = distinct;
                buffers[distinct++] = a;
            }

            hash = hash * 31 + binding;
            hash = hash * 31 + java.util.Objects.hashCode(vao.elementNames[index]);
            hash = hash * 31 + a.size;
            hash = hash * 31 + a.type;
            hash = hash * 31 + a.stride;
            hash = hash * 31 + Long.hashCode(a.offset);
            hash = hash * 31 + (a.normalized ? 1 : 0);
            hash = hash * 31 + a.divisor;
        }
        return hash;
    }

    public record PipelineKey(
            int program, int framebuffer, int topology,
            boolean blend, int blendSrcRgb, int blendDstRgb, int blendSrcAlpha, int blendDstAlpha, int blendEq,
            boolean depthTest, boolean depthWrite, int depthFunc,
            boolean cull, int cullFace, int frontFace, int polygonMode,
            int colorMask, int vertexLayout, java.util.List<Integer> bufferState,
            int blendEqAlpha, StencilOps stencil, int logicOp, boolean depthBias, boolean depthClamp, boolean restart,
            boolean discard) {
    }
}
