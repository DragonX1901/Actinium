package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import net.actinium.core.GlslPatcher;
import net.actinium.core.ShaderCompiler;
import net.vulkanmod.gl.shader.GlslTranslator;
import net.vulkanmod.gl.shader.InputLayout;
import net.vulkanmod.gl.shader.LegacyUniform;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.lwjgl.vulkan.VK10.*;

public final class ShaderConverter {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/ShaderConverter");

    private static final int SAMPLER_LOCATION_BASE = 1 << 24;
    private static final int RELINKED = 1 << 22;
    private static final int GL_SHADER_STORAGE_BUFFER = 0x90D2;

    private static final int SHADER_STAGES = VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT;

    private static net.actinium.core.SpirvCache diskCache;
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    private static final String BUILTIN_PREFIX = "actinium_";

    private static final int TEXTURE_MATRIX_COUNT = 8;

    private static ShaderCompiler compiler;

    private ShaderConverter() {
    }

    static void compile(ActiniumGLState.GLShader shader) {
        if (shader.source.isBlank()) {
            shader.compiled = false;
            shader.infoLog = "no source was given to glShaderSource";
            return;
        }
        if (stageOf(shader.type) == null) {
            shader.compiled = false;
            shader.infoLog = "shader type 0x" + Integer.toHexString(shader.type)
                    + " has no Vulkan equivalent in this layer";
            return;
        }
        shader.source = ShaderIncludes.process(shader.source);
        shader.compiled = true;
        shader.infoLog = "";
    }

    static boolean link(ActiniumGLState.GLProgram program) {
        ActiniumGLState state = ActiniumGLState.get();
        Map<ShaderCompiler.Stage, String> sources = new EnumMap<>(ShaderCompiler.Stage.class);

        for (int name : program.attachedShaders) {
            ActiniumGLState.GLShader shader = state.shader(name);
            if (shader == null) {
                continue;
            }
            ShaderCompiler.Stage stage = stageOf(shader.type);
            if (stage == null) {
                return fail(program, "shader " + name + " has unsupported type 0x"
                        + Integer.toHexString(shader.type));
            }
            if (!shader.compiled) {
                return fail(program, "shader " + name + " was not compiled: " + shader.infoLog);
            }
            sources.put(stage, stage == ShaderCompiler.Stage.FRAGMENT
                    ? net.vulkanmod.gl.shader.FragmentOutputs.bind(shader.source, program.boundOutputs) : shader.source);
        }

        program.feedbackStrides = new int[0];
        if (sources.containsKey(ShaderCompiler.Stage.VERTEX)) {
            sources.putIfAbsent(ShaderCompiler.Stage.FRAGMENT, EMPTY_FRAGMENT);
        }
        boolean compute = sources.size() == 1 && sources.containsKey(ShaderCompiler.Stage.COMPUTE);
        if (!compute && (!sources.containsKey(ShaderCompiler.Stage.VERTEX)
                || !sources.containsKey(ShaderCompiler.Stage.FRAGMENT))) {
            return fail(program, "needs both a vertex and a fragment shader attached");
        }

        VulkanBackend backend = VulkanBackend.get();
        if (backend == null) {
            return fail(program, "no Vulkan backend is available to hold the converted shaders");
        }

        if (compute) {
            try {
                linkTranslated(program, sources, backend);
                return true;
            } catch (RuntimeException e) {
                return fail(program, e.getMessage());
            }
        }

        String patcherError = null;
        if (!sources.containsKey(ShaderCompiler.Stage.GEOMETRY)) {
            try {
                linkPatched(program, sources, backend);
                return true;
            } catch (RuntimeException e) {
                patcherError = e.getMessage();
            }
        }

        try {
            linkTranslated(program, sources, backend);
            if (patcherError != null) {
                LOGGER.info("Program {} needed the fallback GL converter: {}", program.name,
                        patcherError.lines().limit(2).collect(java.util.stream.Collectors.joining(" ")));
                LOGGER.debug("Program {} patcher output: {}", program.name, patcherError);
            }
            return true;
        } catch (RuntimeException e) {
            return fail(program, patcherError == null ? e.getMessage()
                    : patcherError + "; the fallback converter also failed: " + e.getMessage());
        }
    }

    private static final String EMPTY_FRAGMENT = "#version 150\nvoid main() {\n}\n";

    private static boolean captures(ActiniumGLState.GLProgram program) {
        return program.feedbackVaryings.length > 0 && net.actinium.core.VkContext.supportsTransformFeedback();
    }

    private static String captureVertex(ActiniumGLState.GLProgram program, String source) {
        if (!captures(program)) {
            return source;
        }
        FeedbackCapture.Captured captured = FeedbackCapture.vertex(source, program.feedbackVaryings, program.feedbackSeparate);
        program.feedbackStrides = captured.strides();
        program.feedbackStreams = captured.streams();
        return captured.source();
    }

    private static String captureGeometry(ActiniumGLState.GLProgram program, String source) {
        if (!captures(program)) {
            return source;
        }
        FeedbackCapture.Captured captured = FeedbackCapture.geometry(source, program.feedbackVaryings, program.feedbackSeparate);
        program.feedbackStrides = captured.strides();
        program.feedbackStreams = captured.streams();
        return captured.source();
    }

    private static void linkPatched(ActiniumGLState.GLProgram program, Map<ShaderCompiler.Stage, String> sources,
                                    VulkanBackend backend) {
        long vertexModule = VK_NULL_HANDLE;
        long fragmentModule = VK_NULL_HANDLE;
        try {
            ShaderCompiler shaderc = compiler();
            Converted converted = convert(program, sources);
            GlslPatcher.ProgramInterface iface = converted.iface();
            CompletableFuture<ByteBuffer> vertex = converted.vertex();
            CompletableFuture<ByteBuffer> fragment = converted.fragment();
            boolean ready = vertex.isDone() && fragment.isDone();
            if (ready) {
                vertexModule = shaderc.createModule(backend.device(), result(vertex));
                fragmentModule = shaderc.createModule(backend.device(), result(fragment));
            }

            release(backend.device(), program);

            program.translated = false;
            program.pending = ready ? null : new Pending(vertex, fragment, sources);
            program.vertexModule = vertexModule;
            program.fragmentModule = fragmentModule;
            program.attributeLocations.clear();
            program.attributeLocations.putAll(iface.attributes());
            program.uniformOffsets.clear();
            program.builtinUniforms.clear();
            recordLayout(program, iface.uniformBlock());
            for (GlslPatcher.UniformMember member : iface.uniformBlock()) {
                program.uniformOffsets.put(member.name(), member.offsetBytes());
                if (member.name().startsWith(BUILTIN_PREFIX)) {
                    program.builtinUniforms.put(member.name().substring(BUILTIN_PREFIX.length()),
                            member.offsetBytes());
                }
            }
            program.samplerBindings.clear();
            program.samplerTypes.clear();
            for (GlslPatcher.Sampler sampler : iface.samplers()) {
                program.samplerBindings.put(sampler.name(), sampler.binding());
                program.samplerTypes.put(sampler.binding(), sampler.type());
            }
            program.samplerUnits = new int[GlslPatcher.FIRST_SAMPLER_BINDING + iface.samplers().size()];

            if (!iface.uniformBlock().isEmpty()) {
                program.uniformStaging = MemoryUtil.memCalloc(iface.uniformBlockSize());
                applyDefaults(program, iface);
            }
            resetResources(program);
            recordBlocks(program, iface.blocks());
            createLayouts(backend.device(), program, iface, SHADER_STAGES);
            finishLink(program, iface.uniformBlock().size(), iface.uniformBlockSize(), iface.samplers().size(),
                    iface.attributes().size());
        } catch (RuntimeException e) {
            if (vertexModule != VK_NULL_HANDLE) {
                vkDestroyShaderModule(backend.device(), vertexModule, null);
            }
            if (fragmentModule != VK_NULL_HANDLE) {
                vkDestroyShaderModule(backend.device(), fragmentModule, null);
            }
            throw e;
        }
    }

    private record Converted(GlslPatcher.ProgramInterface iface, CompletableFuture<ByteBuffer> vertex,
                             CompletableFuture<ByteBuffer> fragment) {
    }

    private static Converted convert(ActiniumGLState.GLProgram program, Map<ShaderCompiler.Stage, String> sources) {
        net.actinium.core.SpirvCache disk = Boolean.getBoolean("actinium.shaderDebug") || captures(program) ? null : diskCache;
        String key = disk == null ? null : ConversionCache.key(sources, program.boundAttributes);
        ConversionCache.Conversion known = disk == null ? null : ConversionCache.load(disk, key);
        if (known != null) {
            ByteBuffer vertex = compiler().cached(known.vertexKey());
            ByteBuffer fragment = compiler().cached(known.fragmentKey());
            if (vertex != null && fragment != null) {
                program.vertexInputKinds.clear();
                program.vertexInputKinds.putAll(known.inputKinds());
                program.vertexInputSemantics.clear();
                program.vertexInputSemantics.putAll(known.inputSemantics());
                return new Converted(known.iface(), CompletableFuture.completedFuture(vertex), CompletableFuture.completedFuture(fragment));
            }
        }

        GlslPatcher.ProgramInterface iface = GlslPatcher.inspect(sources, program.boundAttributes);
        for (GlslPatcher.Sampler sampler : iface.samplers()) {
            if (sampler.storage()) {
                throw new IllegalStateException("declares the storage image '" + sampler.name()
                        + "', which needs glBindImageTexture; this layer has no image units");
            }
        }
        String label = "program" + program.name;
        String vertex = GlslPatcher.patch(label + ".vertex", sources.get(ShaderCompiler.Stage.VERTEX), ShaderCompiler.Stage.VERTEX, iface);
        String fragment = GlslPatcher.patch(label + ".fragment", sources.get(ShaderCompiler.Stage.FRAGMENT), ShaderCompiler.Stage.FRAGMENT, iface);
        vertex = captureVertex(program, vertex);
        recordInputs(program, vertex);
        recordPatchedSemantics(program, sources.get(ShaderCompiler.Stage.VERTEX), iface.attributes());
        if (disk != null) {
            ConversionCache.Conversion conversion = new ConversionCache.Conversion(iface,
                    ShaderCompiler.key(vertex, ShaderCompiler.Stage.VERTEX), ShaderCompiler.key(fragment, ShaderCompiler.Stage.FRAGMENT),
                    Map.copyOf(program.vertexInputKinds), Map.copyOf(program.vertexInputSemantics));
            COMPILERS.execute(() -> ConversionCache.store(disk, key, conversion));
        }
        return new Converted(iface, compileLater(label + ".vertex", vertex, ShaderCompiler.Stage.VERTEX),
                compileLater(label + ".fragment", fragment, ShaderCompiler.Stage.FRAGMENT));
    }

    record Pending(CompletableFuture<ByteBuffer> vertex, CompletableFuture<ByteBuffer> fragment,
                   Map<ShaderCompiler.Stage, String> sources) {
    }

    private static final int COMPILER_THREADS = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 8);
    private static final ExecutorService COMPILERS = Executors.newFixedThreadPool(COMPILER_THREADS, task -> {
        Thread thread = new Thread(task, "Actinium shader compiler");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });

    private static CompletableFuture<ByteBuffer> compileLater(String label, String source, ShaderCompiler.Stage stage) {
        ShaderCompiler shaderc = compiler();
        ByteBuffer cached = shaderc.cached(ShaderCompiler.key(source, stage));
        return cached != null ? CompletableFuture.completedFuture(cached)
                : CompletableFuture.supplyAsync(() -> shaderc.compile(label, source, stage), COMPILERS);
    }

    private static ByteBuffer result(CompletableFuture<ByteBuffer> compiled) {
        try {
            return compiled.join();
        } catch (CompletionException e) {
            throw e.getCause() instanceof RuntimeException cause ? cause : e;
        }
    }

    static boolean finish(ActiniumGLState.GLProgram program) {
        if (program == null || program.pending == null) {
            return program == null || program.vertexModule != VK_NULL_HANDLE;
        }
        Pending pending = program.pending;
        program.pending = null;
        VulkanBackend backend = VulkanBackend.require();
        try {
            ByteBuffer vertex = result(pending.vertex());
            ByteBuffer fragment = result(pending.fragment());
            program.vertexModule = compiler().createModule(backend.device(), vertex);
            program.fragmentModule = compiler().createModule(backend.device(), fragment);
            return true;
        } catch (RuntimeException e) {
            return relink(program, pending.sources(), backend, e);
        }
    }

    private static boolean relink(ActiniumGLState.GLProgram program, Map<ShaderCompiler.Stage, String> sources,
                                  VulkanBackend backend, RuntimeException reason) {
        Map<String, Integer> offsets = new java.util.HashMap<>(program.uniformOffsets);
        Map<String, Integer> samplers = new java.util.HashMap<>(program.samplerBindings);
        List<int[]> layout = new ArrayList<>(program.uniformLayout);
        int[] units = program.samplerUnits;
        List<String> uniformBlocks = List.copyOf(program.uniformBlockNames);
        List<String> storageBlocks = List.copyOf(program.storageBlockNames);
        int[] uniformPoints = program.uniformBlockPoints;
        int[] storagePoints = program.storageBlockPoints;
        ByteBuffer values = program.uniformStaging;
        program.uniformStaging = null;
        try {
            linkTranslated(program, sources, backend);
        } catch (RuntimeException e) {
            fail(program, reason.getMessage() + "; the fallback converter also failed: " + e.getMessage());
            LOGGER.error("Program {} cannot be drawn: {}", program.name, program.infoLog);
            MemoryUtil.memFree(values);
            return false;
        }
        LOGGER.info("Program {} needed the fallback GL converter after compiling: {}", program.name,
                reason.getMessage().lines().limit(2).collect(java.util.stream.Collectors.joining(" ")));

        List<int[]> moved = new ArrayList<>();
        offsets.forEach((name, from) -> {
            Integer to = program.uniformOffsets.get(name);
            int[] before = layout.stream().filter(member -> member[0] == from).findFirst().orElse(null);
            if (to == null || before == null || program.uniformStaging == null) {
                return;
            }
            int size = Math.min(before[3], memberAt(program, to)[3]);
            MemoryUtil.memCopy(MemoryUtil.memAddress0(values) + from, MemoryUtil.memAddress0(program.uniformStaging) + to, size);
            moved.add(new int[]{from, size, to});
        });
        samplers.forEach((name, from) -> {
            Integer to = program.samplerBindings.get(name);
            if (to != null) {
                program.samplerUnits[to] = units[from];
                moved.add(new int[]{SAMPLER_LOCATION_BASE + from, 1, SAMPLER_LOCATION_BASE + to});
            }
        });
        program.uniformBlockPoints = keepBlocks(program, uniformBlocks, uniformPoints, program.uniformBlockNames, program.uniformBlockSizes,
                program.uniformBlockPoints, GLConstants.GL_UNIFORM_BUFFER);
        program.storageBlockPoints = keepBlocks(program, storageBlocks, storagePoints, program.storageBlockNames, null,
                program.storageBlockPoints, GL_SHADER_STORAGE_BUFFER);
        program.movedLocations = moved;
        program.uniformsDirty = true;
        MemoryUtil.memFree(values);
        return true;
    }

    private static int[] keepBlocks(ActiniumGLState.GLProgram program, List<String> before, int[] pointsBefore,
                                    List<String> names, List<Integer> sizes, int[] points, int target) {
        List<String> order = new ArrayList<>(before);
        for (String name : names) {
            if (!order.contains(name)) {
                order.add(name);
            }
        }
        int[] kept = java.util.Arrays.copyOf(pointsBefore, order.size());
        for (int i = before.size(); i < kept.length; i++) {
            kept[i] = points[names.indexOf(order.get(i))];
        }
        for (int[] descriptor : program.bufferDescriptors) {
            if (descriptor[2] == target && descriptor[4] == 0) {
                descriptor[3] = order.indexOf(names.get(descriptor[3]));
            }
        }
        if (sizes != null) {
            List<Integer> moved = order.stream().map(name -> names.contains(name) ? sizes.get(names.indexOf(name)) : 0).toList();
            sizes.clear();
            sizes.addAll(moved);
        }
        names.clear();
        names.addAll(order);
        return kept;
    }

    private static int currentLocation(ActiniumGLState.GLProgram program, int location) {
        if (program.movedLocations == null || location < 0) {
            return location;
        }
        if ((location & RELINKED) != 0) {
            return location & ~RELINKED;
        }
        for (int[] range : program.movedLocations) {
            if (location >= range[0] && location < range[0] + range[1]) {
                return range[2] + location - range[0];
            }
        }
        return -1;
    }

    private static final Map<String, Integer> RENDERER_LEGACY_LOCATIONS = Map.ofEntries(
            Map.entry("vk_Vertex", 0), Map.entry("vk_Color", 1), Map.entry("vk_Normal", 2),
            Map.entry("vk_MultiTexCoord0", 3), Map.entry("vk_MultiTexCoord1", 4), Map.entry("vk_MultiTexCoord2", 5),
            Map.entry("vk_MultiTexCoord3", 6), Map.entry("vk_MultiTexCoord4", 7), Map.entry("vk_MultiTexCoord5", 8),
            Map.entry("vk_MultiTexCoord6", 9), Map.entry("vk_MultiTexCoord7", 10), Map.entry("vk_SecondaryColor", 11),
            Map.entry("vk_FogCoord", 12));

    private static void linkTranslated(ActiniumGLState.GLProgram program, Map<ShaderCompiler.Stage, String> sources,
                                       VulkanBackend backend) {
        boolean compute = sources.containsKey(ShaderCompiler.Stage.COMPUTE);
        GlslTranslator.Options options = new GlslTranslator.Options(true, RENDERER_LEGACY_LOCATIONS);
        GlslTranslator translation = compute ? GlslTranslator.translateCompute(sources.get(ShaderCompiler.Stage.COMPUTE), options)
                : GlslTranslator.translate(sources.get(ShaderCompiler.Stage.VERTEX),
                sources.get(ShaderCompiler.Stage.GEOMETRY), sources.get(ShaderCompiler.Stage.FRAGMENT),
                program.boundAttributes, options);
        ShaderCompiler shaderc = compiler();
        String label = "program" + program.name;
        long vertexModule = VK_NULL_HANDLE;
        long fragmentModule = VK_NULL_HANDLE;
        long geometryModule = VK_NULL_HANDLE;
        try {
            if (compute) {
                vertexModule = shaderc.createModule(backend.device(),
                        shaderc.compile(label + ".compute", translation.computeSource(), ShaderCompiler.Stage.COMPUTE));
            } else {
                String vertexSource = translation.vertexSource((InputLayout) null);
                if (!translation.hasGeometry()) {
                    vertexSource = captureVertex(program, GlslPatcher.remapDepthRange(vertexSource));
                }
                CompletableFuture<ByteBuffer> vertex = compileLater(label + ".vertex", vertexSource, ShaderCompiler.Stage.VERTEX);
                CompletableFuture<ByteBuffer> fragment = compileLater(label + ".fragment", translation.fragmentSource(),
                        ShaderCompiler.Stage.FRAGMENT);
                if (translation.hasGeometry()) {
                    geometryModule = shaderc.createModule(backend.device(), shaderc.compile(label + ".geometry",
                            captureGeometry(program, GlslPatcher.remapGeometryDepth(translation.geometrySource())), ShaderCompiler.Stage.GEOMETRY));
                }
                vertexModule = shaderc.createModule(backend.device(), result(vertex));
                recordInputs(program, vertexSource);
                recordTranslatedSemantics(program, translation);
                fragmentModule = shaderc.createModule(backend.device(), result(fragment));
            }

            List<GlslPatcher.UniformMember> members = new ArrayList<>();
            Map<String, double[]> defaults = new LinkedHashMap<>();
            for (GlslTranslator.UniformInfo uniform : translation.uniforms()) {
                members.add(new GlslPatcher.UniformMember(uniform.type, uniform.name, Math.max(1, uniform.arraySize),
                        uniform.offset, uniform.layout.size()));
                if (uniform.defaults != null) {
                    defaults.put(uniform.name, uniform.defaults);
                }
            }

            for (LegacyUniform legacy : translation.legacyUniforms()) {
                members.add(new GlslPatcher.UniformMember(legacy.type, legacy.glslName, Math.max(1, legacy.arraySize),
                        translation.legacyOffset(legacy), legacy.layout().size()));
            }

            List<GlslPatcher.Sampler> samplers = new ArrayList<>();
            for (GlslTranslator.SamplerInfo sampler : translation.samplers()) {
                for (int i = 0; i < Math.max(1, sampler.arraySize); i++) {
                    samplers.add(new GlslPatcher.Sampler(sampler.type, sampler.arraySize > 0 ? sampler.name + "[" + i + "]" : sampler.name,
                            sampler.binding + i, 1, false));
                }
            }

            Map<String, Integer> attributes = new LinkedHashMap<>();
            for (String name : translation.attributeNames()) {
                attributes.put(name, translation.attributeLocation(name));
            }

            GlslPatcher.ProgramInterface iface = new GlslPatcher.ProgramInterface(List.copyOf(members),
                    Math.max(translation.uniformBlockSize(), members.isEmpty() ? 0 : 16), List.copyOf(samplers), List.of(),
                    attributes, Map.of(), Map.of(), defaults);

            release(backend.device(), program);
            program.vertexModule = vertexModule;
            program.fragmentModule = fragmentModule;
            program.geometryModule = geometryModule;
            program.attributeLocations.clear();
            program.attributeLocations.putAll(attributes);
            program.uniformOffsets.clear();
            program.builtinUniforms.clear();
            recordLayout(program, members);
            for (GlslTranslator.UniformInfo uniform : translation.uniforms()) {
                program.uniformOffsets.put(uniform.name, uniform.offset);
            }
            for (LegacyUniform legacy : translation.legacyUniforms()) {
                String builtin = rendererBuiltin(legacy);
                if (builtin != null) {
                    program.builtinUniforms.put(builtin, translation.legacyOffset(legacy));
                }
            }
            program.samplerBindings.clear();
            program.samplerTypes.clear();
            for (GlslTranslator.SamplerInfo sampler : translation.samplers()) {
                for (int i = 0; i < Math.max(1, sampler.arraySize); i++) {
                    program.samplerTypes.put(sampler.binding + i, sampler.type);
                }
                program.samplerBindings.put(sampler.name, sampler.binding);
                for (int i = 0; i < sampler.arraySize; i++) {
                    program.samplerBindings.put(sampler.name + "[" + i + "]", sampler.binding + i);
                }
            }
            program.samplerUnits = new int[translation.firstSamplerBinding() + translation.samplerBindingCount()];
            if (!members.isEmpty()) {
                program.uniformStaging = MemoryUtil.memCalloc(iface.uniformBlockSize());
                applyDefaults(program, iface);
            }

            int stages = compute ? VK_SHADER_STAGE_COMPUTE_BIT
                    : SHADER_STAGES | (geometryModule != VK_NULL_HANDLE ? VK_SHADER_STAGE_GEOMETRY_BIT : 0);
            program.compute = compute;
            program.translated = true;
            resetResources(program);
            recordResources(program, translation);
            createLayouts(backend.device(), program, iface, stages);
            for (String warning : translation.warnings()) {
                report(program, warning);
            }
            finishLink(program, members.size(), iface.uniformBlockSize(), samplers.size(), attributes.size());
        } catch (RuntimeException e) {
            for (long module : new long[]{vertexModule, fragmentModule, geometryModule}) {
                if (module != VK_NULL_HANDLE && module != program.vertexModule && module != program.fragmentModule
                        && module != program.geometryModule) {
                    vkDestroyShaderModule(backend.device(), module, null);
                }
            }
            throw e;
        }
    }

    private static final java.util.regex.Pattern VERTEX_INPUT = java.util.regex.Pattern.compile(
            "layout\\s*\\([^)]*\\blocation\\s*=\\s*(\\d+)[^)]*\\)\\s*(?:flat\\s+|smooth\\s+|noperspective\\s+)*in\\s+(\\w+)");

    private static void recordInputs(ActiniumGLState.GLProgram program, String vertexSource) {
        program.vertexInputKinds.clear();
        java.util.regex.Matcher matcher = VERTEX_INPUT.matcher(vertexSource);
        while (matcher.find()) {
            String type = matcher.group(2);
            String kind = type.startsWith("i") ? "i" : type.startsWith("u") ? "u" : "f";
            int slots = type.startsWith("mat") ? Character.getNumericValue(type.charAt(3)) : 1;
            for (int i = 0; i < Math.max(1, slots); i++) {
                program.vertexInputKinds.put(Integer.parseInt(matcher.group(1)) + i, kind);
            }
        }
    }

    private static final java.util.Set<String> ELEMENT_NAMES = java.util.Set.of("Position", "Color", "UV0", "UV1", "UV2", "Normal");
    private static final Map<String, String> LEGACY_SEMANTICS = Map.of(
            "vk_Vertex", "Position", "vk_Color", "Color", "vk_Normal", "Normal",
            "vk_MultiTexCoord0", "UV0", "vk_MultiTexCoord1", "UV1", "vk_MultiTexCoord2", "UV2");

    private static void recordPatchedSemantics(ActiniumGLState.GLProgram program, String source, Map<String, Integer> attributes) {
        program.vertexInputSemantics.clear();
        for (Map.Entry<String, Integer> attribute : attributes.entrySet()) {
            if (ELEMENT_NAMES.contains(attribute.getKey())) {
                program.vertexInputSemantics.put(attribute.getValue(), attribute.getKey());
            }
        }
        String[][] legacy = {{"gl_Vertex", "0", "Position"}, {"gl_Color", "1", "Color"}, {"gl_Normal", "2", "Normal"},
                {"gl_MultiTexCoord0", "3", "UV0"}, {"gl_MultiTexCoord1", "4", "UV1"}, {"gl_MultiTexCoord2", "5", "UV2"}};
        for (String[] entry : legacy) {
            if (source.contains(entry[0]) && java.util.regex.Pattern.compile("\\b" + entry[0] + "\\b").matcher(source).find()
                    || entry[0].equals("gl_Vertex") && source.contains("ftransform")) {
                program.vertexInputSemantics.putIfAbsent(Integer.parseInt(entry[1]), entry[2]);
            }
        }
    }

    private static void recordTranslatedSemantics(ActiniumGLState.GLProgram program, GlslTranslator translation) {
        program.vertexInputSemantics.clear();
        for (String name : translation.attributeNames()) {
            if (ELEMENT_NAMES.contains(name)) {
                program.vertexInputSemantics.put(translation.attributeLocation(name), name);
            }
        }
        for (Map.Entry<String, String> legacy : LEGACY_SEMANTICS.entrySet()) {
            Integer location = RENDERER_LEGACY_LOCATIONS.get(legacy.getKey());
            if (location != null && program.vertexInputKinds.containsKey(location)) {
                program.vertexInputSemantics.putIfAbsent(location, legacy.getValue());
            }
        }
    }

    private static String rendererBuiltin(LegacyUniform legacy) {
        return switch (legacy) {
            case MODEL_VIEW -> "ModelViewMatrix";
            case PROJECTION -> "ProjectionMatrix";
            case MVP -> "ModelViewProjectionMatrix";
            case NORMAL -> "NormalMatrix";
            case MODEL_VIEW_INVERSE -> "ModelViewMatrixInverse";
            case PROJECTION_INVERSE -> "ProjectionMatrixInverse";
            case MVP_INVERSE -> "ModelViewProjectionMatrixInverse";
            case MODEL_VIEW_TRANSPOSE -> "ModelViewMatrixTranspose";
            case PROJECTION_TRANSPOSE -> "ProjectionMatrixTranspose";
            case MVP_TRANSPOSE -> "ModelViewProjectionMatrixTranspose";
            case MODEL_VIEW_INVERSE_TRANSPOSE -> "ModelViewMatrixInverseTranspose";
            case PROJECTION_INVERSE_TRANSPOSE -> "ProjectionMatrixInverseTranspose";
            case MVP_INVERSE_TRANSPOSE -> "ModelViewProjectionMatrixInverseTranspose";
            case TEXTURE -> "TextureMatrix";
            case FOG_COLOR -> "FogColor";
            case FOG_START -> "FogStart";
            case FOG_END -> "FogEnd";
            case FOG_DENSITY -> "FogDensity";
            case FOG_SCALE -> "FogScale";
            case LIGHT0_DIRECTION -> "Light0Direction";
            case LIGHT1_DIRECTION -> "Light1Direction";
            case ORIENTATION -> throw new IllegalStateException("renderer programs are not converted with image orientation");
        };
    }

    private static void finishLink(ActiniumGLState.GLProgram program, int uniforms, int bytes, int samplers, int attributes) {
        program.linked = true;
        program.infoLog = "";
        ActiniumTranslator.get().invalidateProgram(program.name);
        LOGGER.info("Converted program {} to SPIR-V: {} uniform(s) in {} bytes, {} sampler(s), {} attribute(s)",
                program.name, uniforms, bytes, samplers, attributes);
    }

    static void destroy(ActiniumGLState.GLProgram program) {
        VulkanBackend backend = VulkanBackend.get();
        if (backend != null) {
            ActiniumTranslator.get().invalidateProgram(program.name);
            release(backend.device(), program);
        }
        program.linked = false;
    }

    static void refreshBuiltins(ActiniumGLState.GLProgram program) {
        if (program.uniformStaging == null || program.builtinUniforms.isEmpty()) {
            return;
        }
        ActiniumGLState state = ActiniumGLState.get();
        float[] modelView = ActiniumGLState.MatrixStack.multiply(minecraftMatrix(true), state.modelViewMatrix().current());
        float[] stackProjection = state.projectionMatrix().current();
        float[] projection = java.util.Arrays.equals(stackProjection, ActiniumGLState.MatrixStack.identity())
                ? minecraftMatrix(false) : stackProjection;

        writeMatrix4(program, "ModelViewMatrix", modelView);
        writeMatrix4(program, "ProjectionMatrix", projection);
        writeMatrix4(program, "ModelViewProjectionMatrix",
                ActiniumGLState.MatrixStack.multiply(projection, modelView));

        if (program.builtinUniforms.containsKey("ModelViewMatrixInverse")
                || program.builtinUniforms.containsKey("NormalMatrix")) {
            float[] inverse = invert(modelView);
            writeMatrix4(program, "ModelViewMatrixInverse", inverse);
            writeMatrix3(program, "NormalMatrix", normalMatrix(inverse));
        }
        if (program.builtinUniforms.containsKey("ProjectionMatrixInverse")) {
            writeMatrix4(program, "ProjectionMatrixInverse", invert(projection));
        }
        if (program.builtinUniforms.containsKey("ModelViewProjectionMatrixInverse")) {
            writeMatrix4(program, "ModelViewProjectionMatrixInverse",
                    invert(ActiniumGLState.MatrixStack.multiply(projection, modelView)));
        }
        writeMatrix4(program, "ModelViewMatrixTranspose", transpose(modelView));
        writeMatrix4(program, "ProjectionMatrixTranspose", transpose(projection));
        if (program.builtinUniforms.containsKey("ModelViewProjectionMatrixTranspose")
                || program.builtinUniforms.containsKey("ModelViewProjectionMatrixInverseTranspose")) {
            float[] mvp = ActiniumGLState.MatrixStack.multiply(projection, modelView);
            writeMatrix4(program, "ModelViewProjectionMatrixTranspose", transpose(mvp));
            writeMatrix4(program, "ModelViewProjectionMatrixInverseTranspose", transpose(invert(mvp)));
        }
        if (program.builtinUniforms.containsKey("ModelViewMatrixInverseTranspose")) {
            writeMatrix4(program, "ModelViewMatrixInverseTranspose", transpose(invert(modelView)));
        }
        if (program.builtinUniforms.containsKey("ProjectionMatrixInverseTranspose")) {
            writeMatrix4(program, "ProjectionMatrixInverseTranspose", transpose(invert(projection)));
        }
        writeVector3(program, "Light0Direction", LIGHT0_DIRECTION);
        writeVector3(program, "Light1Direction", LIGHT1_DIRECTION);

        Integer textureMatrix = program.builtinUniforms.get("TextureMatrix");
        if (textureMatrix != null) {
            for (int unit = 0; unit < TEXTURE_MATRIX_COUNT; unit++) {
                putMatrix4(program.uniformStaging, textureMatrix + unit * 64,
                        state.textureMatrix(unit).current());
            }
        }

        Integer fogColor = program.builtinUniforms.get("FogColor");
        if (fogColor != null) {
            float[] colour = state.fogColor();
            for (int i = 0; i < 4; i++) {
                program.uniformStaging.putFloat(fogColor + i * Float.BYTES, colour[i]);
            }
        }
        writeFloat(program, "FogStart", state.fogStart());
        writeFloat(program, "FogEnd", state.fogEnd());
        writeFloat(program, "FogDensity", state.fogDensity());
        writeFloat(program, "FogScale", state.fogEnd() == state.fogStart()
                ? 0.0f : 1.0f / (state.fogEnd() - state.fogStart()));
        program.uniformsDirty = true;
    }

    private static float[] minecraftMatrix(boolean modelView) {
        float[] out = new float[16];
        try {
            (modelView ? com.mojang.blaze3d.systems.RenderSystem.getModelViewMatrix()
                    : com.mojang.blaze3d.systems.RenderSystem.getProjectionMatrix()).get(out);
        } catch (RuntimeException | LinkageError e) {
            return ActiniumGLState.MatrixStack.identity();
        }
        return out;
    }

    private static void writeMatrix4(ActiniumGLState.GLProgram program, String name, float[] matrix) {
        Integer offset = program.builtinUniforms.get(name);
        if (offset != null) {
            putMatrix4(program.uniformStaging, offset, matrix);
        }
    }

    private static void writeMatrix3(ActiniumGLState.GLProgram program, String name, float[] matrix) {
        Integer offset = program.builtinUniforms.get(name);
        if (offset == null) {
            return;
        }
        for (int column = 0; column < 3; column++) {
            for (int row = 0; row < 3; row++) {
                program.uniformStaging.putFloat(offset + column * 16 + row * Float.BYTES,
                        matrix[column * 3 + row]);
            }
        }
    }

    private static final float[] LIGHT0_DIRECTION = normalize(0.2F, 1.0F, -0.7F);
    private static final float[] LIGHT1_DIRECTION = normalize(-0.2F, 1.0F, 0.7F);

    private static float[] normalize(float x, float y, float z) {
        float length = (float) Math.sqrt(x * x + y * y + z * z);
        return new float[]{x / length, y / length, z / length};
    }

    private static void writeVector3(ActiniumGLState.GLProgram program, String name, float[] value) {
        Integer offset = program.builtinUniforms.get(name);
        if (offset != null) {
            for (int i = 0; i < 3; i++) {
                program.uniformStaging.putFloat(offset + i * Float.BYTES, value[i]);
            }
        }
    }

    private static void writeFloat(ActiniumGLState.GLProgram program, String name, float value) {
        Integer offset = program.builtinUniforms.get(name);
        if (offset != null) {
            program.uniformStaging.putFloat(offset, value);
        }
    }

    private static void putMatrix4(ByteBuffer staging, int offset, float[] matrix) {
        for (int i = 0; i < 16; i++) {
            staging.putFloat(offset + i * Float.BYTES, matrix[i]);
        }
    }

    private static float[] transpose(float[] m) {
        float[] out = new float[16];
        for (int column = 0; column < 4; column++) {
            for (int row = 0; row < 4; row++) {
                out[row * 4 + column] = m[column * 4 + row];
            }
        }
        return out;
    }

    private static float[] normalMatrix(float[] modelViewInverse) {
        float[] out = new float[9];
        for (int column = 0; column < 3; column++) {
            for (int row = 0; row < 3; row++) {
                out[column * 3 + row] = modelViewInverse[row * 4 + column];
            }
        }
        return out;
    }

    private static float[] invert(float[] m) {
        float[] out = new float[16];
        out[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15]
                + m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10];
        out[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15]
                - m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10];
        out[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15]
                + m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9];
        out[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14]
                - m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9];
        out[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15]
                - m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10];
        out[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15]
                + m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10];
        out[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15]
                - m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9];
        out[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14]
                + m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9];
        out[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15]
                + m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6];
        out[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15]
                - m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6];
        out[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15]
                + m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5];
        out[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14]
                - m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5];
        out[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11]
                - m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6];
        out[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11]
                + m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6];
        out[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11]
                - m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5];
        out[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10]
                + m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5];

        float determinant = m[0] * out[0] + m[1] * out[4] + m[2] * out[8] + m[3] * out[12];
        if (determinant == 0.0f) {
            return ActiniumGLState.MatrixStack.identity();
        }
        float scale = 1.0f / determinant;
        for (int i = 0; i < 16; i++) {
            out[i] *= scale;
        }
        return out;
    }

    private static final String TRACE = System.getProperty("actinium.traceUniform");
    private static final java.util.Set<String> TRACE_SEEN = java.util.concurrent.ConcurrentHashMap.newKeySet();

    static int uniformLocation(ActiniumGLState.GLProgram program, String name) {
        Integer image = program.imageLocations.get(name);
        if (image != null) {
            return image;
        }
        int location = valueLocation(program, name);
        return location < 0 || program.movedLocations == null ? location : location | RELINKED;
    }

    private static int valueLocation(ActiniumGLState.GLProgram program, String name) {
        Integer binding = program.samplerBindings.get(name);
        if (binding != null) {
            return SAMPLER_LOCATION_BASE + binding;
        }
        Integer offset = program.uniformOffsets.get(name);
        if (offset != null) {
            return offset;
        }
        if (name.endsWith("]") && name.indexOf('[') > 0) {
            String base = name.substring(0, name.indexOf('['));
            int[] array = program.uniformArrays.get(base);
            try {
                int element = Integer.parseInt(name.substring(name.indexOf('[') + 1, name.length() - 1).trim());
                if (array != null && element >= 0 && element < array[1]) {
                    return array[0] + element * array[2];
                }
                if (element == 0 && program.uniformOffsets.containsKey(base)) {
                    return program.uniformOffsets.get(base);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return -1;
    }

    private static void recordLayout(ActiniumGLState.GLProgram program, List<GlslPatcher.UniformMember> members) {
        program.uniformLayout.clear();
        program.uniformArrays.clear();
        for (GlslPatcher.UniformMember member : members) {
            int rows = rows(member.type());
            int columns = columns(member.type());
            int count = Math.max(1, member.arraySize());
            program.uniformLayout.add(new int[]{member.offsetBytes(), rows, columns * count, member.sizeBytes()});
            if (member.arraySize() > 1) {
                program.uniformArrays.put(member.name(), new int[]{member.offsetBytes(), member.arraySize(), columns * 16});
            }
        }
    }

    private static int rows(String type) {
        if (type.startsWith("mat") || type.startsWith("dmat")) {
            String dims = type.substring(type.indexOf("mat") + 3);
            return Character.getNumericValue(dims.charAt(dims.length() - 1));
        }
        if (type.contains("vec")) {
            return Character.getNumericValue(type.charAt(type.length() - 1));
        }
        return 1;
    }

    private static int columns(String type) {
        if (type.startsWith("mat") || type.startsWith("dmat")) {
            return Character.getNumericValue(type.substring(type.indexOf("mat") + 3).charAt(0));
        }
        return 1;
    }

    private static int[] memberAt(ActiniumGLState.GLProgram program, int location) {
        for (int[] member : program.uniformLayout) {
            if (location >= member[0] && location < member[0] + member[3]) {
                return member;
            }
        }
        return null;
    }

    private static int address(int[] member, int location, int index) {
        if (member == null) {
            return location + index * 4;
        }
        int rows = member[1];
        if (member[2] == 1) {
            return index < rows ? location + index * 4 : -1;
        }
        int startSlot = (location - member[0]) / 16;
        int slot = startSlot + index / rows;
        if (slot >= member[2]) {
            return -1;
        }
        return member[0] + slot * 16 + (index % rows) * 4;
    }

    static int attributeLocation(ActiniumGLState.GLProgram program, String name) {
        Integer location = program.attributeLocations.get(name);
        return location == null ? -1 : location;
    }

    static boolean isSamplerLocation(int location) {
        return location >= SAMPLER_LOCATION_BASE;
    }

    static void setSamplerUnit(ActiniumGLState.GLProgram program, int location, int unit) {
        int binding = currentLocation(program, location) - SAMPLER_LOCATION_BASE;
        if (binding < 0 || binding >= program.samplerUnits.length) {
            return;
        }
        if (unit < 0 || unit >= ActiniumGLState.MAX_TEXTURE_UNITS) {
            report(program, "sampler bound to texture unit " + unit + ", which is out of range");
            return;
        }
        program.samplerUnits[binding] = unit;
    }

    static void writeInts(ActiniumGLState.GLProgram program, int location, int... values) {
        writeInts(program, location, IntBuffer.wrap(values));
    }

    static void writeFloats(ActiniumGLState.GLProgram program, int location, float... values) {
        writeFloats(program, location, FloatBuffer.wrap(values));
    }

    static void writeFloats(ActiniumGLState.GLProgram program, int requested, FloatBuffer values) {
        int location = currentLocation(program, requested);
        ByteBuffer staging = staging(program, location, Float.BYTES);
        if (staging == null) {
            return;
        }
        int[] member = memberAt(program, location);
        for (int i = 0; i < values.remaining(); i++) {
            int address = address(member, location, i);
            if (address < 0 || address + Float.BYTES > staging.capacity()) {
                break;
            }
            staging.putFloat(address, values.get(values.position() + i));
        }
        program.uniformsDirty = true;
    }

    static void writeInts(ActiniumGLState.GLProgram program, int requested, IntBuffer values) {
        int location = currentLocation(program, requested);
        if (TRACE != null && TRACE_SEEN.size() < 64) {
            Integer at = program.uniformOffsets.get(TRACE);
            if (at != null && at == location && TRACE_SEEN.add(program.name + ":" + values.get(values.position()) + ":" + values.get(values.limit() - 1))) {
                LOGGER.info("trace {} program {} = {}", TRACE, program.name, java.util.Arrays.toString(java.util.stream.IntStream.range(values.position(), values.limit()).map(values::get).toArray()));
            }
        }
        ByteBuffer staging = staging(program, location, Integer.BYTES);
        if (staging == null) {
            return;
        }
        int[] member = memberAt(program, location);
        for (int i = 0; i < values.remaining(); i++) {
            int address = address(member, location, i);
            if (address < 0 || address + Integer.BYTES > staging.capacity()) {
                break;
            }
            staging.putInt(address, values.get(values.position() + i));
        }
        program.uniformsDirty = true;
    }

    private static ByteBuffer staging(ActiniumGLState.GLProgram program, int location, int bytes) {
        if (location < 0) {
            return null;
        }
        ByteBuffer staging = program.uniformStaging;
        if (staging == null) {
            report(program, "a uniform was set on a program with no uniform block");
            return null;
        }
        if (location + bytes > staging.capacity()) {
            report(program, "uniform write of " + bytes + " byte(s) at offset " + location
                    + " runs past the " + staging.capacity() + " byte uniform block");
            return null;
        }
        return staging;
    }

    private static void applyDefaults(ActiniumGLState.GLProgram program, GlslPatcher.ProgramInterface iface) {
        for (GlslPatcher.UniformMember member : iface.uniformBlock()) {
            double[] values = iface.defaults().get(member.name());
            if (values == null || member.arraySize() > 1) {
                continue;
            }
            boolean integer = !member.type().startsWith("vec") && !member.type().startsWith("mat") && !member.type().equals("float");
            int[] slot = memberAt(program, member.offsetBytes());
            for (int i = 0; i < values.length; i++) {
                int address = address(slot, member.offsetBytes(), i);
                if (address < 0 || address + Integer.BYTES > program.uniformStaging.capacity()) {
                    break;
                }
                if (integer) {
                    program.uniformStaging.putInt(address, (int) (long) values[i]);
                } else {
                    program.uniformStaging.putFloat(address, (float) values[i]);
                }
            }
        }
    }

    private static final int IMAGE_LOCATION_BASE = 1 << 23;

    private static void resetResources(ActiniumGLState.GLProgram program) {
        program.bufferDescriptors.clear();
        program.imageDescriptors.clear();
        program.imageLocations.clear();
        program.uniformBlockNames.clear();
        program.storageBlockNames.clear();
        program.uniformBlockSizes.clear();
        program.uniformBlockPoints = new int[0];
        program.storageBlockPoints = new int[0];
        program.imageUnits = new int[0];
    }

    private static void recordBlocks(ActiniumGLState.GLProgram program, List<GlslPatcher.BufferBlock> blocks) {
        List<GlslPatcher.BufferBlock> uniformBlocks = blocks.stream().filter(block -> !block.storage()).toList();
        List<GlslPatcher.BufferBlock> storageBlocks = blocks.stream().filter(GlslPatcher.BufferBlock::storage).toList();
        for (GlslPatcher.BufferBlock block : uniformBlocks) {
            program.bufferDescriptors.add(new int[]{block.binding(), VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, GLConstants.GL_UNIFORM_BUFFER,
                    program.uniformBlockNames.size(), 0});
            program.uniformBlockNames.add(block.name());
            program.uniformBlockSizes.add(block.size());
        }
        for (GlslPatcher.BufferBlock block : storageBlocks) {
            program.bufferDescriptors.add(new int[]{block.binding(), VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, GL_SHADER_STORAGE_BUFFER,
                    program.storageBlockNames.size(), 0});
            program.storageBlockNames.add(block.name());
        }
        program.uniformBlockPoints = uniformBlocks.stream().mapToInt(GlslPatcher.BufferBlock::point).toArray();
        program.storageBlockPoints = storageBlocks.stream().mapToInt(GlslPatcher.BufferBlock::point).toArray();
    }

    private static void recordResources(ActiniumGLState.GLProgram program, GlslTranslator translation) {
        List<GlslTranslator.BufferBlock> uniformBlocks = new ArrayList<>();
        List<GlslTranslator.BufferBlock> storageBlocks = new ArrayList<>();
        for (GlslTranslator.BufferBlock block : translation.blocks()) {
            (block.storage ? storageBlocks : uniformBlocks).add(block);
        }
        program.uniformBlockPoints = new int[uniformBlocks.size()];
        for (int i = 0; i < uniformBlocks.size(); i++) {
            GlslTranslator.BufferBlock block = uniformBlocks.get(i);
            program.uniformBlockNames.add(block.name);
            program.uniformBlockSizes.add(block.dataSize);
            program.uniformBlockPoints[i] = Math.max(0, block.explicitBinding);
            program.bufferDescriptors.add(new int[]{block.binding, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, GLConstants.GL_UNIFORM_BUFFER, i, 0});
        }
        program.storageBlockPoints = new int[storageBlocks.size()];
        for (int i = 0; i < storageBlocks.size(); i++) {
            GlslTranslator.BufferBlock block = storageBlocks.get(i);
            program.storageBlockNames.add(block.name);
            program.storageBlockPoints[i] = Math.max(0, block.explicitBinding);
            program.bufferDescriptors.add(new int[]{block.binding, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, GL_SHADER_STORAGE_BUFFER, i, 0});
        }
        for (GlslTranslator.BufferBlock block : translation.atomicBlocks()) {
            program.bufferDescriptors.add(new int[]{block.binding, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 0x92C0, block.explicitBinding, 1});
        }
        int elements = 0;
        for (GlslTranslator.ImageInfo image : translation.images()) {
            elements += Math.max(1, image.arraySize);
        }
        program.imageUnits = new int[elements];
        int element = 0;
        for (GlslTranslator.ImageInfo image : translation.images()) {
            for (int e = 0; e < Math.max(1, image.arraySize); e++) {
                program.imageUnits[element] = image.explicitUnit >= 0 ? image.explicitUnit + e : 0;
                program.imageDescriptors.add(new int[]{image.binding + e, element, net.vulkanmod.gl.TypedImage.targetOf(image.type),
                        net.vulkanmod.gl.TypedImage.componentOf(image.type)});
                program.imageLocations.put(image.arraySize > 0 ? image.name + "[" + e + "]" : image.name, IMAGE_LOCATION_BASE + element);
                if (e == 0) {
                    program.imageLocations.putIfAbsent(image.name, IMAGE_LOCATION_BASE + element);
                }
                element++;
            }
        }
    }

    static boolean isImageLocation(int location) {
        return location >= IMAGE_LOCATION_BASE && location < SAMPLER_LOCATION_BASE;
    }

    static void setImageUnit(ActiniumGLState.GLProgram program, int location, int unit) {
        int element = location - IMAGE_LOCATION_BASE;
        if (element >= 0 && element < program.imageUnits.length && unit >= 0 && unit < 16) {
            program.imageUnits[element] = unit;
        }
    }

    private static void createLayouts(VkDevice device, ActiniumGLState.GLProgram program,
                                      GlslPatcher.ProgramInterface iface, int shaderStages) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            boolean hasUniforms = !iface.uniformBlock().isEmpty();
            int count = (hasUniforms ? 1 : 0) + iface.samplers().size() + program.bufferDescriptors.size() + program.imageDescriptors.size();

            VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(count, stack);
            int index = 0;
            if (hasUniforms) {
                bindings.get(index++)
                        .binding(GlslPatcher.UNIFORM_BINDING)
                        .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC)
                        .descriptorCount(1)
                        .stageFlags(shaderStages);
            }
            for (GlslPatcher.Sampler sampler : iface.samplers()) {
                bindings.get(index++)
                        .binding(sampler.binding())
                        .descriptorType(sampler.storage()
                                ? VK_DESCRIPTOR_TYPE_STORAGE_IMAGE
                                : net.vulkanmod.gl.TypedImage.targetOf(sampler.type()) == net.vulkanmod.gl.TypedImage.GL_TEXTURE_BUFFER
                                ? VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER
                                : VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(sampler.count())
                        .stageFlags(shaderStages);
            }
            for (int[] buffer : program.bufferDescriptors) {
                bindings.get(index++).binding(buffer[0]).descriptorType(buffer[1]).descriptorCount(1).stageFlags(shaderStages);
            }
            for (int[] image : program.imageDescriptors) {
                bindings.get(index++).binding(image[0]).descriptorType(image[2] == net.vulkanmod.gl.TypedImage.GL_TEXTURE_BUFFER
                        ? VK_DESCRIPTOR_TYPE_STORAGE_TEXEL_BUFFER : VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(1).stageFlags(shaderStages);
            }

            VkDescriptorSetLayoutCreateInfo setInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                    .sType$Default()
                    .pBindings(count == 0 ? null : bindings);
            LongBuffer pSetLayout = stack.mallocLong(1);
            int result = vkCreateDescriptorSetLayout(device, setInfo, null, pSetLayout);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("vkCreateDescriptorSetLayout: "
                        + net.actinium.core.VkResults.describe(result));
            }
            program.descriptorSetLayout = pSetLayout.get(0);

            VkPipelineLayoutCreateInfo layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType$Default()
                    .pSetLayouts(stack.longs(program.descriptorSetLayout));
            LongBuffer pLayout = stack.mallocLong(1);
            result = vkCreatePipelineLayout(device, layoutInfo, null, pLayout);
            if (result != VK_SUCCESS) {
                vkDestroyDescriptorSetLayout(device, program.descriptorSetLayout, null);
                program.descriptorSetLayout = VK_NULL_HANDLE;
                throw new IllegalStateException("vkCreatePipelineLayout: "
                        + net.actinium.core.VkResults.describe(result));
            }
            program.pipelineLayout = pLayout.get(0);
        }
    }

    private static void release(VkDevice device, ActiniumGLState.GLProgram program) {
        program.pending = null;
        program.movedLocations = null;
        if (program.geometryModule != VK_NULL_HANDLE) {
            vkDeviceWaitIdle(device);
            vkDestroyShaderModule(device, program.geometryModule, null);
            program.geometryModule = VK_NULL_HANDLE;
        }
        if (program.vertexModule == VK_NULL_HANDLE && program.fragmentModule == VK_NULL_HANDLE
                && program.pipelineLayout == VK_NULL_HANDLE && program.uniformStaging == null) {
            return;
        }
        vkDeviceWaitIdle(device);

        if (program.computePipeline != VK_NULL_HANDLE) {
            vkDestroyPipeline(device, program.computePipeline, null);
            program.computePipeline = VK_NULL_HANDLE;
        }
        if (program.vertexModule != VK_NULL_HANDLE) {
            vkDestroyShaderModule(device, program.vertexModule, null);
            program.vertexModule = VK_NULL_HANDLE;
        }
        if (program.fragmentModule != VK_NULL_HANDLE) {
            vkDestroyShaderModule(device, program.fragmentModule, null);
            program.fragmentModule = VK_NULL_HANDLE;
        }
        if (program.pipelineLayout != VK_NULL_HANDLE) {
            vkDestroyPipelineLayout(device, program.pipelineLayout, null);
            program.pipelineLayout = VK_NULL_HANDLE;
        }
        if (program.descriptorSetLayout != VK_NULL_HANDLE) {
            vkDestroyDescriptorSetLayout(device, program.descriptorSetLayout, null);
            program.descriptorSetLayout = VK_NULL_HANDLE;
        }
        if (program.uniformStaging != null) {
            MemoryUtil.memFree(program.uniformStaging);
            program.uniformStaging = null;
        }
        DescriptorAllocator.forget(program);
    }

    private static boolean fail(ActiniumGLState.GLProgram program, String reason) {
        program.linked = false;
        program.infoLog = reason == null ? "shader conversion failed" : reason;
        LOGGER.warn("Program {} did not convert: {}", program.name, program.infoLog);
        return false;
    }

    private static void report(ActiniumGLState.GLProgram program, String message) {
        if (REPORTED.add(program.name + ": " + message)) {
            LOGGER.warn("Program {}: {}", program.name, message);
        }
    }

    public static void useDiskCache(java.nio.file.Path directory) {
        diskCache = net.actinium.core.SpirvCache.open(directory);
    }

    static ShaderCompiler compiler() {
        if (compiler == null) {
            compiler = new ShaderCompiler(!Boolean.getBoolean("actinium.shaderDebug"), diskCache);
        }
        return compiler;
    }

    private static ShaderCompiler.Stage stageOf(int glType) {
        return switch (glType) {
            case GLConstants.GL_VERTEX_SHADER -> ShaderCompiler.Stage.VERTEX;
            case GLConstants.GL_FRAGMENT_SHADER -> ShaderCompiler.Stage.FRAGMENT;
            case GLConstants.GL_COMPUTE_SHADER -> ShaderCompiler.Stage.COMPUTE;
            case GLConstants.GL_GEOMETRY_SHADER -> ShaderCompiler.Stage.GEOMETRY;
            default -> null;
        };
    }
}
