package net.actinium.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class GlslPatcher {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/GLSL");

    private static final Pattern VERSION =
            Pattern.compile("^[ \\t]*#version[ \\t]+\\d+([ \\t]+\\w+)?[ \\t]*$", Pattern.MULTILINE);
    private static final Pattern UNIFORM = Pattern.compile(
            "^\\s*(?:(?:highp|mediump|lowp|readonly|writeonly|coherent|volatile|restrict)\\s+)*"
                    + "(?:layout\\s*\\([^)]*\\)\\s*)?"
                    + "(?:(?:highp|mediump|lowp|readonly|writeonly|coherent|volatile|restrict)\\s+)*"
                    + "uniform\\s+(?:(?:highp|mediump|lowp|readonly|writeonly|coherent|volatile|restrict)\\s+)*"
                    + "(?<type>\\w+)\\s+(?<name>\\w+)\\s*(?<array>\\[\\s*\\d+\\s*])?"
                    + "(?:\\s*=\\s*(?<init>[^;]+))?\\s*;", Pattern.MULTILINE);
    private static final Pattern UNCONVERTED_BLOCK = Pattern.compile(
            "^[ \\t]*(?:layout[ \\t]*\\([^)]*\\)[ \\t]*)?(?:\\w+[ \\t]+)*(?:uniform|buffer)[ \\t]+\\w+[^\\n]*", Pattern.MULTILINE);
    private static final Pattern BUFFER_BLOCK = Pattern.compile(
            "^[ \\t]*(?:layout\\s*\\((?<layout>[^)]*)\\)\\s*)?(?<memory>(?:(?:coherent|volatile|restrict|readonly|writeonly)\\s+)*)"
                    + "(?<kind>uniform|buffer)\\s+(?<name>\\w+)\\s*\\{(?<body>[^}]*)}\\s*(?<instance>\\w+)?\\s*;", Pattern.MULTILINE);
    private static final Pattern BLOCK_BINDING = Pattern.compile("\\bbinding\\s*=\\s*(\\w+)");
    private static final Pattern BLOCK_MEMBER = Pattern.compile("(?:(?:highp|mediump|lowp)\\s+)?(\\w+)\\s+(\\w+\\s*(?:\\[[^]]*])?(?:\\s*,\\s*\\w+\\s*(?:\\[[^]]*])?)*)");
    private static final Pattern NAMED_SIZE = Pattern.compile(
            "(?<head>\\buniform\\s+(?:(?:highp|mediump|lowp)\\s+)?\\w+\\s+\\w+\\s*\\[\\s*)(?<size>[A-Za-z_]\\w*)(?=\\s*])");
    private static final Pattern NUMBER_DEFINITION = Pattern.compile(
            "^[ \\t]*(?:#[ \\t]*define[ \\t]+(\\w+)[ \\t]+(\\S[^\\n]*)|const[ \\t]+u?int[ \\t]+(\\w+)[ \\t]*=([^;\\n]*);)", Pattern.MULTILINE);
    private static final Pattern COMMENT = Pattern.compile("/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);
    private static final Pattern VARYING = Pattern.compile(
            "^[ \\t]*(?:(?:flat|smooth|noperspective|centroid|sample|precise|invariant)[ \\t]+)*"
                    + "(?<dir>in|out)[ \\t]+(?<type>\\w+)[ \\t]+(?<name>\\w+)[ \\t]*(?<array>\\[[^]]*])?[ \\t]*;[ \\t]*$");
    private static final Pattern LEGACY_TEXTURE = Pattern.compile("\\btexture(2D|3D|Cube)\\s*\\(");
    private static final Pattern LEGACY_TEXTURE_LOD =
            Pattern.compile("\\b(?:texture(?:1D|2D|3D|Cube|2DArray)|shadow2D)Lod\\s*\\(");
    private static final Pattern RESERVED_DECLARATION = Pattern.compile(
            "\\b(?:[iu]?sampler\\w+|vec[234]|ivec[234]|float|int|uint|bool|mat[234](?:x[234])?)[ \\t]+"
                    + "(?<name>texture|textureSize|textureLod|textureGrad|textureProj|sample)[ \\t]*[;,=\\[]");

    private static final Pattern LEGACY_TEXEL_FETCH =
            Pattern.compile("\\btexelFetch(?:1D|2D|3D|2DRect|Buffer)\\s*\\(");
    private static final Pattern LEGACY_SHADOW_PROJ =
            Pattern.compile("\\bshadow(?:1D|2D)Proj\\s*\\(");
    private static final Pattern LEGACY_TEXTURE_PROJ =
            Pattern.compile("\\btexture(?:1D|2D|3D)Proj\\s*\\(");
    private static final Pattern LEGACY_TEXTURE_GRAD =
            Pattern.compile("\\btexture(?:1D|2D|3D|Cube)Grad(?:ARB)?\\s*\\(");
    private static final Pattern LEGACY_SHADOW = Pattern.compile("\\bshadow2D\\s*\\(");

    private static final Pattern FTRANSFORM = Pattern.compile("\\bftransform\\s*\\(\\s*\\)");
    private static final Pattern USER_FTRANSFORM = Pattern.compile("\\bvec4\\s+ftransform\\s*\\(\\s*\\)\\s*\\{");
    private static final Pattern FOG_STATE =
            Pattern.compile("\\bgl_Fog\\s*\\.\\s*(color|start|end|density|scale)\\b");
    private static final Pattern PINNED_INPUT = Pattern.compile(
            "^[ \\t]*layout[ \\t]*\\([ \\t]*location[ \\t]*=[ \\t]*(?<location>\\d+)[ \\t]*\\)[ \\t]*"
                    + "(?:(?:flat|smooth|noperspective|centroid|sample)[ \\t]+)*in[ \\t]+"
                    + "(?<type>\\w+)[ \\t]+(?<name>\\w+)", Pattern.MULTILINE);

    private static final Pattern MULTI_DECLARATOR = Pattern.compile(
            "^(?<head>[ \\t]*(?:(?:flat|smooth|noperspective|centroid|sample|precise|invariant"
                    + "|highp|mediump|lowp)[ \\t]+)*(?:in|out|uniform|attribute|varying)[ \\t]+\\w+)"
                    + "[ \\t]+(?<names>\\w+[ \\t]*(?:\\[[^]]*])?(?:[ \\t]*,[ \\t]*\\w+[ \\t]*(?:\\[[^]]*])?)+)"
                    + "[ \\t]*;[ \\t]*$", Pattern.MULTILINE);
    private static final Pattern MAIN_FUNCTION = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void\\s*)?\\)");
    private static final Pattern FIXED_FUNCTION = Pattern.compile(
            "\\bgl_(LightSource|FrontMaterial|BackMaterial|LightModel|Fog(?!\\s*\\.)|ClipPlane|PointParameters"
                    + "|TextureEnvColor|EyePlane[STRQ]|ObjectPlane[STRQ]|FragDepthEXT)\\b");

    private static final String[] FIXED_FUNCTION_NAMES = {"gl_LightSource", "gl_FrontMaterial", "gl_BackMaterial", "gl_LightModel",
            "gl_Fog", "gl_ClipPlane", "gl_PointParameters", "gl_TextureEnvColor", "gl_EyePlane", "gl_ObjectPlane", "gl_FragDepthEXT"};
    private static final String[] LEGACY_LOOKUPS = {"shadow1D", "shadow2D", "texture1D", "texture2D", "texture3D", "textureCube"};

    private static final String INTERPOLATION =
            "(?:(?:flat|smooth|noperspective|centroid|sample|invariant|precise)[ \\t]+)*";
    private static final Pattern LEGACY_ATTRIBUTE =
            Pattern.compile("^([ \\t]*" + INTERPOLATION + ")attribute\\b", Pattern.MULTILINE);
    private static final Pattern LEGACY_VARYING =
            Pattern.compile("^([ \\t]*" + INTERPOLATION + ")varying\\b", Pattern.MULTILINE);
    private static final Pattern FRAG_DATA = Pattern.compile("\\bgl_FragData\\s*\\[\\s*(\\d+)\\s*]");
    private static final Pattern TEX_COORD = Pattern.compile("\\bgl_TexCoord\\b");

    private static final String PREFIX = "actinium_";

    private static final List<String> RESERVED_LATER = List.of(
            "sampler", "filter", "common", "partition", "active", "resource", "superp",
            "input", "output");

    private static final Pattern TEXTURE_NAME = Pattern.compile("texture\\s*[;,=\\[]");
    private static final Pattern SHADOWED_TEXTURE =
            Pattern.compile("\\b(?:uniform\\s+\\w+|in|out|attribute|varying)\\s+texture\\s*[;,=\\[]");

    private static final Map<String, String> LEGACY_MATRICES = Map.ofEntries(
            Map.entry("gl_ModelViewMatrix", "mat4"),
            Map.entry("gl_ModelViewMatrixInverse", "mat4"),
            Map.entry("gl_ModelViewMatrixTranspose", "mat4"),
            Map.entry("gl_ProjectionMatrix", "mat4"),
            Map.entry("gl_ProjectionMatrixInverse", "mat4"),
            Map.entry("gl_ProjectionMatrixTranspose", "mat4"),
            Map.entry("gl_ModelViewProjectionMatrix", "mat4"),
            Map.entry("gl_ModelViewProjectionMatrixInverse", "mat4"),
            Map.entry("gl_NormalMatrix", "mat3"));

    private static final Map<String, String[]> LEGACY_ATTRIBUTES = Map.of(
            "gl_Vertex", new String[]{"vec4", "0"},
            "gl_Color", new String[]{"vec4", "1"},
            "gl_Normal", new String[]{"vec3", "2"});

    private static final int TEXTURE_MATRIX_COUNT = 8;
    private static final int TEX_COORD_COUNT = 8;
    private static final int MULTI_TEX_COORD_LOCATION = 3;

    private static final Pattern SAMPLER_TYPE = Pattern.compile("[iu]?sampler(1D|2D|3D|Cube|Buffer|2DRect)\\w*");
    private static final Pattern IMAGE_TYPE = Pattern.compile("[iu]?image\\w+");

    public static final int UNIFORM_BINDING = 0;
    public static final int FIRST_SAMPLER_BINDING = 1;

    private static final int MAX_ATTRIBUTE_LOCATIONS = 32;

    public record Patched(String source, List<UniformMember> uniformBlock, List<String> samplers) {
    }

    public record UniformMember(String type, String name, int arraySize, int offsetBytes, int sizeBytes) {
    }

    public record Sampler(String type, String name, int binding, int count, boolean storage) {
    }

    public record BufferBlock(String name, boolean storage, int point, int size, int binding) {
    }

    public record ProgramInterface(List<UniformMember> uniformBlock, int uniformBlockSize, List<Sampler> samplers,
                                   List<BufferBlock> blocks,
                                   Map<String, Integer> attributes, Map<String, Integer> varyings,
                                   Map<String, Integer> fragmentOutputs, Map<String, double[]> defaults) {

        public Sampler sampler(String name) {
            for (Sampler s : samplers) {
                if (s.name().equals(name)) {
                    return s;
                }
            }
            return null;
        }

        BufferBlock block(String name) {
            for (BufferBlock block : blocks) {
                if (block.name().equals(name)) {
                    return block;
                }
            }
            return null;
        }
    }

    private record Declaration(String type, String name, String array) {
    }

    private GlslPatcher() {
    }

    public static Patched patch(String name, String source, ShaderCompiler.Stage stage) {
        Map<ShaderCompiler.Stage, String> single = new LinkedHashMap<>();
        single.put(stage, source);
        ProgramInterface iface = inspect(single, Map.of());

        List<String> samplerNames = new ArrayList<>();
        for (Sampler sampler : iface.samplers()) {
            samplerNames.add(sampler.name());
        }
        return new Patched(patch(name, source, stage, iface), iface.uniformBlock(), samplerNames);
    }

    public static String forceModernVersion(String source) {
        String normalised = source.indexOf('\r') < 0
                ? source : source.replace("\r\n", "\n").replace('\r', '\n');
        if (!normalised.endsWith("\n")) {
            normalised = normalised + "\n";
        }
        if (VERSION.matcher(normalised).find()) {
            return VERSION.matcher(normalised).replaceFirst("#version 450 core");
        }
        return "#version 450 core\n" + normalised;
    }

    private record Modern(ShaderCompiler.Stage stage, String source) {
    }

    private static final Map<Modern, String> MODERNISED = Collections.synchronizedMap(new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Modern, String> eldest) {
            return size() > 16;
        }
    });

    public static String modernise(String source, ShaderCompiler.Stage stage) {
        Modern key = new Modern(stage, source);
        String cached = MODERNISED.get(key);
        if (cached == null) {
            cached = rewrite(source, stage);
            MODERNISED.put(key, cached);
        }
        return cached;
    }

    private static String rewrite(String source, ShaderCompiler.Stage stage) {
        String normalised = source.indexOf('\r') < 0
                ? source : source.replace("\r\n", "\n").replace('\r', '\n');
        normalised = statementsPerLine(normalised);
        normalised = splitDeclarators(normalised);
        normalised = renameReserved(normalised);
        normalised = resolveSizes(normalised);
        if (!isLegacy(normalised)) {
            return normalised;
        }

        String out = USER_FTRANSFORM.matcher(normalised).find() ? normalised : FTRANSFORM.matcher(normalised)
                .replaceAll("(gl_ModelViewProjectionMatrix * gl_Vertex)");
        out = LEGACY_ATTRIBUTE.matcher(out).replaceAll("$1in");
        out = LEGACY_VARYING.matcher(out)
                .replaceAll(stage == ShaderCompiler.Stage.VERTEX ? "$1out" : "$1in");

        StringBuilder declarations = new StringBuilder();

        for (Map.Entry<String, String> matrix : new TreeMap<>(LEGACY_MATRICES).entrySet()) {
            if (!usesIdentifier(out, matrix.getKey())) {
                continue;
            }
            declarations.append("uniform ").append(matrix.getValue()).append(' ')
                    .append(PREFIX).append(matrix.getKey().substring(3)).append(";\n");
            out = replaceIdentifier(out, matrix.getKey(), PREFIX + matrix.getKey().substring(3));
        }

        Matcher fog = FOG_STATE.matcher(out);
        Map<String, String> fogFields = new TreeMap<>();
        while (fog.find()) {
            fogFields.put(fog.group(1), fog.group(1).equals("color") ? "vec4" : "float");
        }
        for (Map.Entry<String, String> field : fogFields.entrySet()) {
            declarations.append("uniform ").append(field.getValue()).append(' ').append(PREFIX)
                    .append("Fog").append(capitalise(field.getKey())).append(";\n");
        }
        if (!fogFields.isEmpty()) {
            out = FOG_STATE.matcher(out).replaceAll(matched ->
                    PREFIX + "Fog" + capitalise(matched.group(1)));
        }

        if (usesIdentifier(out, "gl_TextureMatrix")) {
            declarations.append("uniform mat4 ").append(PREFIX).append("TextureMatrix[")
                    .append(TEXTURE_MATRIX_COUNT).append("];\n");
            out = replaceIdentifier(out, "gl_TextureMatrix", PREFIX + "TextureMatrix");
        }

        if (stage == ShaderCompiler.Stage.VERTEX) {
            for (Map.Entry<String, String[]> attribute : new TreeMap<>(LEGACY_ATTRIBUTES).entrySet()) {
                if (!usesIdentifier(out, attribute.getKey())) {
                    continue;
                }
                String name = PREFIX + attribute.getKey().substring(3);
                declarations.append("layout(location = ").append(attribute.getValue()[1]).append(") in ")
                        .append(attribute.getValue()[0]).append(' ').append(name).append(";\n");
                out = replaceIdentifier(out, attribute.getKey(), name);
            }
            for (int unit = 0; unit < TEX_COORD_COUNT; unit++) {
                String legacy = "gl_MultiTexCoord" + unit;
                if (!usesIdentifier(out, legacy)) {
                    continue;
                }
                String name = PREFIX + "MultiTexCoord" + unit;
                declarations.append("layout(location = ").append(MULTI_TEX_COORD_LOCATION + unit)
                        .append(") in vec4 ").append(name).append(";\n");
                out = replaceIdentifier(out, legacy, name);
            }
        }

        boolean writesColour = usesIdentifier(out, "gl_FrontColor") || usesIdentifier(out, "gl_BackColor");
        boolean readsColour = stage == ShaderCompiler.Stage.FRAGMENT && usesIdentifier(out, "gl_Color");
        if (writesColour || readsColour) {
            declarations.append(stage == ShaderCompiler.Stage.VERTEX ? "out" : "in")
                    .append(" vec4 ").append(PREFIX).append("FrontColor;\n");
            out = replaceIdentifier(out, "gl_FrontColor", PREFIX + "FrontColor");
            out = replaceIdentifier(out, "gl_BackColor", PREFIX + "FrontColor");
            if (readsColour) {
                out = replaceIdentifier(out, "gl_Color", PREFIX + "FrontColor");
            }
        }

        if (usesIdentifier(out, "gl_FogFragCoord")) {
            declarations.append(stage == ShaderCompiler.Stage.VERTEX ? "out" : "in")
                    .append(" float ").append(PREFIX).append("FogFragCoord;\n");
            out = replaceIdentifier(out, "gl_FogFragCoord", PREFIX + "FogFragCoord");
        }

        if (TEX_COORD.matcher(out).find()) {
            declarations.append(stage == ShaderCompiler.Stage.VERTEX ? "out" : "in")
                    .append(" vec4 ").append(PREFIX).append("TexCoord[").append(TEX_COORD_COUNT).append("];\n");
            out = TEX_COORD.matcher(out).replaceAll(PREFIX + "TexCoord");
        }

        out = renameReserved(out);

        Matcher fragData = FRAG_DATA.matcher(out);
        int outputs = 0;
        while (fragData.find()) {
            outputs = Math.max(outputs, Integer.parseInt(fragData.group(1)) + 1);
        }
        if (outputs > 0) {
            declarations.append("out vec4 ").append(PREFIX).append("FragData[").append(outputs).append("];\n");
            out = FRAG_DATA.matcher(out).replaceAll(PREFIX + "FragData[$1]");
        }

        declarations.append(ShaderUniforms.declarations(out, stage == ShaderCompiler.Stage.VERTEX));
        return declarations.isEmpty() ? out : insertAfterVersion(out, declarations.toString());
    }

    private static String statementsPerLine(String source) {
        StringBuilder out = new StringBuilder(source.length() + 256);
        int depth = 0;
        boolean directive = false;

        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '\n') {
                directive = false;
                out.append(c);
                continue;
            }
            if (c == '/' && i + 1 < source.length() && (source.charAt(i + 1) == '/' || source.charAt(i + 1) == '*')) {
                boolean block = source.charAt(i + 1) == '*';
                int end = block ? source.indexOf("*/", i + 2) + 2 : source.indexOf('\n', i);
                end = end < i + 2 ? source.length() : end;
                out.append(source, i, end);
                i = end - 1;
                continue;
            }
            if (c == '#' && lineIsBlank(out)) {
                directive = true;
            }
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth = Math.max(0, depth - 1);
            }

            out.append(c);

            if (!directive && depth == 0 && (c == ';' || c == '{' || c == '}')
                    && i + 1 < source.length() && source.charAt(i + 1) != '\n') {
                out.append('\n');
            }
        }
        return out.toString();
    }

    private static String resolveSizes(String source) {
        Matcher named = NAMED_SIZE.matcher(source);
        if (!named.find()) {
            return source;
        }
        Map<String, Integer> numbers = numbers(source);
        return named.replaceAll(match -> {
            Integer size = numbers.get(match.group(2));
            return Matcher.quoteReplacement(match.group(1) + (size == null ? match.group(2) : size.toString()));
        });
    }

    private static Map<String, Integer> numbers(String source) {
        Map<String, Integer> numbers = new java.util.HashMap<>();
        java.util.Set<String> ambiguous = new java.util.HashSet<>();
        Matcher definition = NUMBER_DEFINITION.matcher(source);
        while (definition.find()) {
            boolean macro = definition.group(1) != null;
            String name = definition.group(macro ? 1 : 3);
            String text = COMMENT.matcher(definition.group(macro ? 2 : 4)).replaceAll("").strip();
            Integer value = text.matches("\\d{1,8}u?") ? Integer.valueOf(text.replace("u", "")) : null;
            if (value == null || numbers.containsKey(name) && !numbers.get(name).equals(value)) {
                ambiguous.add(name);
            } else {
                numbers.put(name, value);
            }
        }
        numbers.keySet().removeAll(ambiguous);
        return numbers;
    }

    private static boolean lineIsBlank(StringBuilder out) {
        for (int i = out.length() - 1; i >= 0; i--) {
            char c = out.charAt(i);
            if (c == '\n') {
                return true;
            }
            if (!Character.isWhitespace(c)) {
                return false;
            }
        }
        return true;
    }

    private static String renameReserved(String source) {
        boolean shadowedTexture = TEXTURE_NAME.matcher(source).find() && SHADOWED_TEXTURE.matcher(source).find();
        String[] lines = source.split("\n", -1);

        for (int i = 0; i < lines.length; i++) {
            if (lines[i].stripLeading().startsWith("#")) {
                continue;
            }
            String line = lines[i];
            for (String word : RESERVED_LATER) {
                if (line.contains(word)) {
                    line = replaceIdentifier(line, word, PREFIX + word);
                }
            }
            if (shadowedTexture && line.contains("texture")) {
                line = Pattern.compile("\\btexture\\b(?!\\s*\\()").matcher(line)
                        .replaceAll(PREFIX + "texture");
            }
            lines[i] = line;
        }
        return String.join("\n", lines);
    }

    private static String splitDeclarators(String source) {
        Matcher m = MULTI_DECLARATOR.matcher(source);
        if (!m.find()) {
            return source;
        }
        m.reset();

        StringBuilder out = new StringBuilder(source.length() + 128);
        int last = 0;
        while (m.find()) {
            out.append(source, last, m.start());
            String head = m.group("head");
            String[] names = m.group("names").split(",");
            for (int i = 0; i < names.length; i++) {
                if (i > 0) {
                    out.append('\n');
                }
                out.append(head).append(' ').append(names[i].strip()).append(';');
            }
            last = m.end();
        }
        out.append(source.substring(last));
        return out.toString();
    }

    private static String capitalise(String name) {
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static boolean isLegacy(String source) {
        return source.contains("attribute") && LEGACY_ATTRIBUTE.matcher(source).find()
                || source.contains("varying") && LEGACY_VARYING.matcher(source).find()
                || source.contains("gl_ModelView")
                || source.contains("gl_Projection")
                || source.contains("gl_NormalMatrix")
                || source.contains("gl_TextureMatrix")
                || source.contains("gl_TexCoord")
                || source.contains("gl_MultiTexCoord")
                || source.contains("gl_FragData")
                || source.contains("gl_FrontColor")
                || source.contains("gl_BackColor")
                || source.contains("gl_Vertex")
                || source.contains("gl_Normal")
                || source.contains("gl_Color")
                || source.contains("gl_Fog")
                || source.contains("gl_FogFragCoord")
                || source.contains("ftransform") && FTRANSFORM.matcher(source).find() && !USER_FTRANSFORM.matcher(source).find();
    }

    private static boolean usesIdentifier(String source, String identifier) {
        return source.contains(identifier) && word(identifier).matcher(source).find();
    }

    private static String replaceIdentifier(String source, String identifier, String replacement) {
        return source.contains(identifier) ? word(identifier).matcher(source).replaceAll(replacement) : source;
    }

    private static final Map<String, Pattern> WORDS = new java.util.concurrent.ConcurrentHashMap<>();

    private static Pattern word(String identifier) {
        return WORDS.computeIfAbsent(identifier, name -> Pattern.compile("\\b" + name + "\\b"));
    }

    public static ProgramInterface inspect(Map<ShaderCompiler.Stage, String> sources,
                                           Map<String, Integer> boundAttributes) {
        List<UniformMember> members = new ArrayList<>();
        List<Sampler> samplers = new ArrayList<>();
        Map<String, double[]> defaults = new LinkedHashMap<>();
        int offset = 0;

        for (Map.Entry<ShaderCompiler.Stage, String> entry : sources.entrySet()) {
            Matcher m = UNIFORM.matcher(modernise(entry.getValue(), entry.getKey()));
            while (m.find()) {
                String type = m.group("type");
                String name = m.group("name");
                String array = m.group("array");
                int count = arrayCount(array);

                boolean image = IMAGE_TYPE.matcher(type).matches();
                if (image || SAMPLER_TYPE.matcher(type).matches()) {
                    if (!declared(samplers, name)) {
                        samplers.add(new Sampler(type, name,
                                FIRST_SAMPLER_BINDING + samplers.size(), count, image));
                    }
                    continue;
                }
                if (member(members, name) != null) {
                    continue;
                }

                int elementSize = array == null ? std140Size(type) : align(std140Size(type), 16);
                int size = elementSize * count;
                offset = align(offset, std140Alignment(type));
                members.add(new UniformMember(type, name, count, offset, size));
                offset += size;

                if (m.group("init") != null) {
                    double[] initial = net.vulkanmod.gl.shader.GlslTranslator.constant(type, tokens(m.group("init")));
                    if (initial == null) {
                        throw new UnsupportedShaderException(name, "initialiser is not a constant");
                    }
                    defaults.put(name, initial);
                }
            }
        }

        List<BufferBlock> blocks = new ArrayList<>();
        for (Map.Entry<ShaderCompiler.Stage, String> entry : sources.entrySet()) {
            collectBlocks(modernise(entry.getValue(), entry.getKey()), FIRST_SAMPLER_BINDING + samplers.size(), blocks);
        }

        String vertex = sources.containsKey(ShaderCompiler.Stage.VERTEX)
                ? modernise(sources.get(ShaderCompiler.Stage.VERTEX), ShaderCompiler.Stage.VERTEX) : null;
        String fragment = sources.containsKey(ShaderCompiler.Stage.FRAGMENT)
                ? modernise(sources.get(ShaderCompiler.Stage.FRAGMENT), ShaderCompiler.Stage.FRAGMENT) : null;

        Map<String, Integer> attributes = new LinkedHashMap<>(boundAttributes);
        if (vertex != null) {
            Matcher pinned = PINNED_INPUT.matcher(vertex);
            while (pinned.find()) {
                attributes.put(pinned.group("name"), Integer.parseInt(pinned.group("location")));
            }
        }
        assignAttributes(declarations(vertex, "in"), attributes);

        Map<String, Integer> varyings = new LinkedHashMap<>();
        STRUCT_SLOTS.set(structSlots(vertex, fragment));
        try {
            assignSequential(declarations(vertex, "out"), varyings);
            assignSequential(declarations(fragment, "in"), varyings);
        } finally {
            STRUCT_SLOTS.remove();
        }

        Map<String, Integer> fragmentOutputs = new LinkedHashMap<>();
        assignSequential(declarations(fragment, "out"), fragmentOutputs);

        return new ProgramInterface(List.copyOf(members), align(offset, 16), List.copyOf(samplers), List.copyOf(blocks),
                Collections.unmodifiableMap(attributes), Collections.unmodifiableMap(varyings),
                Collections.unmodifiableMap(fragmentOutputs), Collections.unmodifiableMap(defaults));
    }

    private static void collectBlocks(String source, int firstBinding, List<BufferBlock> blocks) {
        if (!mentions(source, "uniform", "buffer")) {
            return;
        }
        Matcher m = BUFFER_BLOCK.matcher(source);
        Map<String, Integer> numbers = null;
        while (m.find()) {
            if (numbers == null) {
                numbers = numbers(source);
            }
            String name = m.group("name");
            boolean storage = m.group("kind").equals("buffer");
            int size = storage ? 0 : blockSize(m.group("body"), m.group("layout"), numbers);
            int existing = 0;
            while (existing < blocks.size() && !blocks.get(existing).name().equals(name)) {
                existing++;
            }
            if (existing < blocks.size()) {
                BufferBlock block = blocks.get(existing);
                if (block.storage() != storage) {
                    throw new UnsupportedShaderException(name, "is a uniform block in one stage and a storage block in another");
                }
                blocks.set(existing, new BufferBlock(name, storage, block.point(), Math.max(size, block.size()), block.binding()));
                continue;
            }
            int point = 0;
            Matcher binding = BLOCK_BINDING.matcher(m.group("layout") == null ? "" : m.group("layout"));
            if (binding.find()) {
                String value = binding.group(1);
                Integer number = value.matches("\\d{1,8}") ? Integer.valueOf(value) : numbers.get(value);
                if (number == null) {
                    throw new UnsupportedShaderException(name, "has the binding '" + value + "', which is not a plain number");
                }
                point = number;
            }
            blocks.add(new BufferBlock(name, storage, point, size, firstBinding + blocks.size()));
        }
    }

    private static int blockSize(String body, String layout, Map<String, Integer> numbers) {
        String members = COMMENT.matcher(body).replaceAll("");
        if (members.contains("#") || layout != null && layout.contains("row_major")) {
            return 0;
        }
        int offset = 0;
        for (String statement : members.split(";")) {
            if (statement.isBlank()) {
                continue;
            }
            Matcher member = BLOCK_MEMBER.matcher(statement.strip());
            if (!member.matches()) {
                return 0;
            }
            String type = member.group(1);
            int size;
            int alignment;
            try {
                size = type.endsWith("vec3") ? 12 : std140Size(type);
                alignment = std140Alignment(type);
            } catch (UnsupportedShaderException e) {
                return 0;
            }
            for (String declarator : member.group(2).split(",")) {
                int bracket = declarator.indexOf('[');
                if (bracket < 0) {
                    offset = align(offset, alignment) + size;
                    continue;
                }
                String length = declarator.substring(bracket + 1, declarator.indexOf(']')).strip();
                Integer count = length.matches("\\d{1,8}") ? Integer.valueOf(length) : numbers.get(length);
                if (count == null) {
                    return 0;
                }
                offset = align(offset, 16) + align(size, 16) * count;
            }
        }
        return align(offset, 16);
    }

    private static String bindBlocks(String source, ProgramInterface iface) {
        if (iface.blocks().isEmpty()) {
            return source;
        }
        StringBuilder out = new StringBuilder(source.length() + 64);
        Matcher m = BUFFER_BLOCK.matcher(source);
        int last = 0;
        while (m.find()) {
            String layout = m.group("layout") == null ? "" : m.group("layout");
            boolean storage = m.group("kind").equals("buffer");
            out.append(source, last, m.start())
                    .append("layout(").append(storage && !layout.contains("std140") ? "std430" : "std140")
                    .append(layout.contains("row_major") ? ", row_major" : "")
                    .append(", set = 0, binding = ").append(iface.block(m.group("name")).binding()).append(") ")
                    .append(m.group("memory"));
            out.append(source, m.start("kind"), m.end());
            last = m.end();
        }
        return out.append(source, last, source.length()).toString();
    }

    public static String patch(String name, String source, ShaderCompiler.Stage stage, ProgramInterface iface) {
        String modern = modernise(source, stage);
        if (mentions(modern, FIXED_FUNCTION_NAMES)) {
            Matcher ff = FIXED_FUNCTION.matcher(modern);
            if (ff.find()) {
                throw new UnsupportedShaderException(name,
                        "uses fixed-function built-in " + ff.group() + "; no SPIR-V equivalent exists");
            }
        }

        String out = VERSION.matcher(modern).replaceFirst("#version 450 core");
        if (!out.contains("#version")) {
            out = "#version 450 core\n" + out;
        }

        out = replaceUniforms(name, out, iface);
        if (!iface.uniformBlock().isEmpty()) {
            out = insertAfterVersion(out, uniformBlockSource(iface));
        }
        out = assignLocations(out, stage, iface);
        if (mentions(out, "texelFetch1D", "texelFetch2D", "texelFetch3D", "texelFetchBuffer")) {
            out = LEGACY_TEXEL_FETCH.matcher(out).replaceAll("texelFetch(");
        }
        if (mentions(out, LEGACY_LOOKUPS)) {
            out = LEGACY_SHADOW_PROJ.matcher(out).replaceAll("textureProj(");
            out = LEGACY_TEXTURE_LOD.matcher(out).replaceAll("textureLod(");
            out = LEGACY_TEXTURE_PROJ.matcher(out).replaceAll("textureProj(");
            out = LEGACY_TEXTURE_GRAD.matcher(out).replaceAll("textureGrad(");
            out = LEGACY_SHADOW.matcher(out).replaceAll("texture(");
            out = LEGACY_TEXTURE.matcher(out).replaceAll("texture(");
        }
        out = replaceIdentifier(out, "gl_VertexID", "gl_VertexIndex");
        out = replaceIdentifier(out, "gl_InstanceID", "gl_InstanceIndex");

        if (stage == ShaderCompiler.Stage.FRAGMENT && out.contains("gl_FragColor")) {
            out = insertAfterVersion(out, "layout(location = 0) out vec4 actiniumFragColor;\n");
            out = out.replace("gl_FragColor", "actiniumFragColor");
        }

        if (stage == ShaderCompiler.Stage.VERTEX && out.contains("gl_Position")) {
            out = remapDepthRange(out);
        }

        LOGGER.debug("Patched {}: {} UBO member(s), {} sampler(s)", name,
                iface.uniformBlock().size(), iface.samplers().size());
        return out;
    }

    public static String remapDepthRange(String source) {
        Matcher main = MAIN_FUNCTION.matcher(source);
        if (!main.find()) {
            return source;
        }
        return main.replaceFirst("void actiniumMain()")
                + "\nvoid main() {\n    actiniumMain();\n"
                + "    gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;\n}\n";
    }

    public static String remapGeometryDepth(String source) {
        return source.replaceAll("\\bEmitVertex\\s*\\(\\s*\\)",
                        "{ gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5; EmitVertex(); }")
                .replaceAll("\\bEmitStreamVertex\\s*\\(((?:[^()]|\\([^()]*\\))*)\\)",
                        "{ if (($1) == 0) gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5; EmitStreamVertex($1); }");
    }

    private static boolean mentions(String source, String... words) {
        for (String word : words) {
            if (source.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private static void rejectUnconverted(String name, String source, String keyword) {
        for (int at = source.indexOf(keyword); at >= 0; at = source.indexOf(keyword, at + 1)) {
            int end = source.indexOf('\n', at);
            Matcher line = UNCONVERTED_BLOCK.matcher(source.substring(source.lastIndexOf('\n', at) + 1, end < 0 ? source.length() : end));
            if (line.find()) {
                throw new UnsupportedShaderException(name, "declares '" + line.group().strip()
                        + "', which is an array of blocks or a uniform without a constant size");
            }
        }
    }

    private static String replaceUniforms(String label, String source, ProgramInterface iface) {
        java.util.Set<String> members = new java.util.HashSet<>();
        for (UniformMember member : iface.uniformBlock()) {
            members.add(member.name());
        }
        int spare = FIRST_SAMPLER_BINDING + iface.samplers().size() + iface.blocks().size();

        StringBuilder out = new StringBuilder(source.length());
        StringBuilder rest = new StringBuilder(source.length());
        Matcher m = UNIFORM.matcher(source);
        int last = 0;
        while (m.find()) {
            out.append(source, last, m.start());
            rest.append(source, last, m.start()).append('\n');
            String name = m.group("name");
            String type = m.group("type");
            Sampler sampler = iface.sampler(name);

            if (sampler != null) {
                out.append(sampler.storage() ? "writeonly " : "")
                        .append(samplerDeclaration(sampler.type(), sampler.name(),
                                sampler.binding(), sampler.count()));
            } else if (SAMPLER_TYPE.matcher(type).matches() || IMAGE_TYPE.matcher(type).matches()) {
                out.append(samplerDeclaration(type, name, spare++, arrayCount(m.group("array"))));
            } else if (!members.contains(name)) {
                out.append(source, m.start(), m.end());
            }
            last = m.end();
        }
        out.append(source, last, source.length());
        rest.append(source, last, source.length());
        String unconverted = iface.blocks().isEmpty() ? rest.toString() : BUFFER_BLOCK.matcher(rest).replaceAll("");
        rejectUnconverted(label, unconverted, "uniform");
        rejectUnconverted(label, unconverted, "buffer");
        return bindBlocks(out.toString(), iface);
    }

    private static String samplerDeclaration(String type, String name, int binding, int count) {
        return "layout(set = 0, binding = " + binding + ") uniform "
                + type + ' ' + name + (count > 1 ? "[" + count + "]" : "") + ';';
    }

    private static String uniformBlockSource(ProgramInterface iface) {
        StringBuilder block = new StringBuilder("layout(std140, set = 0, binding = ")
                .append(UNIFORM_BINDING).append(") uniform ActiniumUniforms {\n");
        for (UniformMember member : iface.uniformBlock()) {
            block.append("    layout(offset = ").append(member.offsetBytes()).append(") ").append(member.type()).append(' ').append(member.name())
                    .append(member.arraySize() > 1 ? "[" + member.arraySize() + "]" : "").append(";\n");
        }
        return block.append("};\n").toString();
    }

    private static String assignLocations(String source, ShaderCompiler.Stage stage, ProgramInterface iface) {
        Map<String, Integer> inputs = stage == ShaderCompiler.Stage.VERTEX
                ? iface.attributes() : iface.varyings();
        Map<String, Integer> outputs = stage == ShaderCompiler.Stage.VERTEX
                ? iface.varyings() : iface.fragmentOutputs();

        String[] lines = source.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.contains("layout") || line.contains("uniform")) {
                continue;
            }
            Matcher m = VARYING.matcher(line);
            if (!m.matches()) {
                continue;
            }
            Integer location = ("in".equals(m.group("dir")) ? inputs : outputs).get(m.group("name"));
            if (location == null) {
                continue;
            }
            lines[i] = "layout(location = " + location + ") " + line.stripLeading();
        }
        return String.join("\n", lines);
    }

    private static List<Declaration> declarations(String source, String direction) {
        if (source == null) {
            return List.of();
        }
        List<Declaration> found = new ArrayList<>();
        for (String line : source.split("\n", -1)) {
            if (line.contains("layout") || line.contains("uniform")) {
                continue;
            }
            Matcher m = VARYING.matcher(line);
            if (m.matches() && direction.equals(m.group("dir"))) {
                found.add(new Declaration(m.group("type"), m.group("name"), m.group("array")));
            }
        }
        return found;
    }

    private static void assignAttributes(List<Declaration> declarations, Map<String, Integer> locations) {
        boolean[] used = new boolean[MAX_ATTRIBUTE_LOCATIONS];
        for (int location : locations.values()) {
            mark(used, location, 1);
        }
        for (Declaration declaration : declarations) {
            Integer bound = locations.get(declaration.name());
            if (bound != null) {
                mark(used, bound, locationsConsumed(declaration));
            }
        }
        for (Declaration declaration : declarations) {
            if (locations.containsKey(declaration.name())) {
                continue;
            }
            int consumed = locationsConsumed(declaration);
            int location = firstFree(used, consumed);
            mark(used, location, consumed);
            locations.put(declaration.name(), location);
        }
    }

    private static void assignSequential(List<Declaration> declarations, Map<String, Integer> locations) {
        int next = 0;
        for (int location : locations.values()) {
            next = Math.max(next, location + 1);
        }
        for (Declaration declaration : declarations) {
            if (locations.containsKey(declaration.name())) {
                continue;
            }
            locations.put(declaration.name(), next);
            next += locationsConsumed(declaration);
        }
    }

    private static int firstFree(boolean[] used, int span) {
        for (int start = 0; start + span <= used.length; start++) {
            boolean free = true;
            for (int i = start; i < start + span; i++) {
                free &= !used[i];
            }
            if (free) {
                return start;
            }
        }
        throw new UnsupportedShaderException("vertex inputs",
                "needs more than " + MAX_ATTRIBUTE_LOCATIONS + " attribute locations");
    }

    private static void mark(boolean[] used, int start, int span) {
        for (int i = start; i < Math.min(used.length, start + span); i++) {
            used[i] = true;
        }
    }

    private static final ThreadLocal<Map<String, Integer>> STRUCT_SLOTS = new ThreadLocal<>();
    private static final Pattern STRUCT = Pattern.compile("struct\\s+(\\w+)\\s*\\{([^}]*)}");
    private static final Pattern MEMBER = Pattern.compile("(\\w+)\\s+([^;]+);");

    private static Map<String, Integer> structSlots(String... sources) {
        Map<String, Integer> slots = new java.util.HashMap<>();
        for (String source : sources) {
            if (source == null) {
                continue;
            }
            Matcher struct = STRUCT.matcher(source);
            while (struct.find()) {
                int total = 0;
                Matcher member = MEMBER.matcher(struct.group(2));
                while (member.find()) {
                    String type = member.group(1);
                    for (String declarator : member.group(2).split(",")) {
                        String array = declarator.contains("[") ? declarator.substring(declarator.indexOf('[')) : null;
                        total += typeSlots(type, slots) * arrayCount(array);
                    }
                }
                slots.put(struct.group(1), Math.max(1, total));
            }
        }
        return slots;
    }

    private static int typeSlots(String type, Map<String, Integer> structs) {
        if (structs != null && structs.containsKey(type)) {
            return structs.get(type);
        }
        if (type.startsWith("mat") || type.startsWith("dmat")) {
            String shape = type.substring(type.indexOf("mat") + 3);
            int columns = shape.isEmpty() ? 4 : shape.charAt(0) - '0';
            int rows = shape.contains("x") ? shape.charAt(shape.length() - 1) - '0' : columns;
            return columns * (type.startsWith("d") && rows > 2 ? 2 : 1);
        }
        if (type.equals("dvec3") || type.equals("dvec4")) {
            return 2;
        }
        return 1;
    }

    private static int locationsConsumed(Declaration declaration) {
        return typeSlots(declaration.type(), STRUCT_SLOTS.get()) * arrayCount(declaration.array());
    }

    private static int arrayCount(String array) {
        if (array == null) {
            return 1;
        }
        String digits = array.replaceAll("\\D+", "");
        return digits.isEmpty() ? 1 : Integer.parseInt(digits);
    }

    private static final Pattern TOKEN = Pattern.compile("\\.?\\d(?:[eE][+-]?|[\\w.])*|\\w+|\\S");

    private static List<String> tokens(String expression) {
        return TOKEN.matcher(expression).results().map(java.util.regex.MatchResult::group).toList();
    }

    private static boolean declared(List<Sampler> samplers, String name) {
        for (Sampler sampler : samplers) {
            if (sampler.name().equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static UniformMember member(List<UniformMember> members, String name) {
        for (UniformMember member : members) {
            if (member.name().equals(name)) {
                return member;
            }
        }
        return null;
    }

    private static String insertAfterVersion(String source, String insert) {
        int idx = source.indexOf('\n', source.indexOf("#version"));
        return source.substring(0, idx + 1) + insert + source.substring(idx + 1);
    }

    private static int align(int offset, int alignment) {
        return (offset + alignment - 1) & ~(alignment - 1);
    }

    private static int std140Alignment(String type) {
        return switch (type) {
            case "float", "int", "uint", "bool" -> 4;
            case "vec2", "ivec2", "uvec2", "bvec2" -> 8;
            default -> {
                if (std140Size(type) > 0) {
                    yield 16;
                }
                throw new UnsupportedShaderException(type, "unsupported uniform type in default block");
            }
        };
    }

    private static int std140Size(String type) {
        return switch (type) {
            case "float", "int", "uint", "bool" -> 4;
            case "vec2", "ivec2", "uvec2", "bvec2" -> 8;
            case "vec3", "ivec3", "uvec3", "bvec3", "vec4", "ivec4", "uvec4", "bvec4" -> 16;
            case "mat2", "mat2x2" -> 32;
            case "mat2x3", "mat2x4" -> 32;
            case "mat3", "mat3x3", "mat3x2", "mat3x4" -> 48;
            case "mat4", "mat4x4", "mat4x2", "mat4x3" -> 64;
            default -> throw new UnsupportedShaderException(type, "unsupported uniform type in default block");
        };
    }

    public static final class UnsupportedShaderException extends RuntimeException {
        public UnsupportedShaderException(String name, String reason) {
            super(name + ": " + reason);
        }
    }
}
