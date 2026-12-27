package net.vulkanmod.gl.shader;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.vulkanmod.vulkan.shader.converter.Lexer;
import net.vulkanmod.vulkan.shader.converter.Token;
import net.vulkanmod.vulkan.shader.converter.Token.TokenType;

public final class GlslTranslator {
   private static final java.util.regex.Pattern USER_FTRANSFORM = java.util.regex.Pattern.compile("\\bvec4\\s+ftransform\\s*\\(\\s*\\)\\s*\\{");
   public static final int MAX_FRAG_DATA = 8;

   private static final Pattern LOCATION = Pattern.compile("\\blocation\\s*=\\s*(\\d+)");
   private static final Pattern VERSION = Pattern.compile("^\\s*(\\d+)\\s*(\\w+)?");
   private static final Pattern GEOMETRY_INPUT_LAYOUT = Pattern.compile("layout\\s*\\([^)]*\\)\\s*in\\s*;");
   private static final Pattern STREAM = Pattern.compile("\\bstream\\s*=\\s*(\\d+)");
   private static final Pattern GEOMETRY_OUTPUT_LAYOUT = Pattern.compile("layout\\s*\\([^)]*\\)\\s*out\\s*;");
   private static final Set<String> INTERPOLATION = Set.of("flat", "smooth", "noperspective", "centroid", "invariant", "precise");
   private static final Set<String> PRECISION = Set.of("lowp", "mediump", "highp");
   private static final Set<String> MEMBER_QUALIFIERS = Set.of("layout", "readonly", "writeonly", "coherent", "volatile", "restrict");
   private static final Set<String> STORAGE = Set.of("uniform", "in", "out", "attribute", "varying", "buffer");
   private static final Set<String> MEMORY = Set.of("coherent", "volatile", "restrict", "readonly", "writeonly");
   private static final Pattern BINDING = Pattern.compile("\\bbinding\\s*=\\s*(\\d+)");
   private static final Pattern OFFSET = Pattern.compile("\\boffset\\s*=\\s*(\\d+)");
   private static final Pattern IMAGE_FORMAT = Pattern.compile("\\b(rgba32f|rgba16f|rg32f|rg16f|r11f_g11f_b10f|r32f|r16f|rgba16|rgb10_a2|rgba8|rg16|rg8|r16|r8|rgba16_snorm|rgba8_snorm|rg16_snorm|rg8_snorm|r16_snorm|r8_snorm|rgba32i|rgba16i|rgba8i|rg32i|rg16i|rg8i|r32i|r16i|r8i|rgba32ui|rgba16ui|rgb10_a2ui|rgba8ui|rg32ui|rg16ui|rg8ui|r32ui|r16ui|r8ui)\\b");
   private static final Map<String, String> ATOMIC_COUNTER_FUNCTIONS = Map.ofEntries(
      Map.entry("atomicCounterAdd", "atomicAdd"),
      Map.entry("atomicCounterMin", "atomicMin"),
      Map.entry("atomicCounterMax", "atomicMax"),
      Map.entry("atomicCounterAnd", "atomicAnd"),
      Map.entry("atomicCounterOr", "atomicOr"),
      Map.entry("atomicCounterXor", "atomicXor"),
      Map.entry("atomicCounterExchange", "atomicExchange"),
      Map.entry("atomicCounterCompSwap", "atomicCompSwap")
   );
   private static final Set<String> ELEMENT_NAMES = Set.of("Position", "Color", "UV0", "UV1", "UV2", "Normal");
   private static final Set<String> COLLIDING = Set.of(
      "texture", "sample", "sampler", "input", "output", "filter", "common", "partition", "active", "buffer", "shared",
      "coherent", "volatile", "restrict", "readonly", "writeonly", "resource", "patch", "subroutine", "image", "precise",
      "inverse", "transpose", "round", "roundEven", "trunc", "isnan", "isinf", "sinh", "cosh", "tanh", "asinh", "acosh",
      "atanh", "modf", "determinant", "outerProduct", "textureSize", "texelFetch", "textureLod", "textureProj",
      "textureGrad", "textureOffset", "fma", "frexp", "ldexp", "bitCount", "findLSB", "findMSB", "floatBitsToInt",
      "intBitsToFloat", "floatBitsToUint", "uintBitsToFloat", "packHalf2x16", "unpackHalf2x16", "packUnorm2x16",
      "unpackUnorm2x16", "packUnorm4x8", "unpackUnorm4x8", "packSnorm4x8", "unpackSnorm4x8", "smooth", "flat",
      "noperspective", "centroid", "layout", "uint", "uvec2", "uvec3", "uvec4", "switch", "case", "default"
   );
   private static final Map<String, String> MACRO_FUNCTIONS = Map.ofEntries(
      Map.entry("texture2D", "texture"),
      Map.entry("texture2DProj", "textureProj"),
      Map.entry("texture2DLod", "textureLod"),
      Map.entry("texture2DLodEXT", "textureLod"),
      Map.entry("texture2DProjLod", "textureProjLod"),
      Map.entry("texture2DGrad", "textureGrad"),
      Map.entry("texture2DGradARB", "textureGrad"),
      Map.entry("texture2DGradEXT", "textureGrad")
   );
   private static final Map<String, String[]> LEGACY_ATTRIBUTES = Map.ofEntries(
      Map.entry("gl_Vertex", new String[]{"vk_Vertex", "vec4", "Position", "0"}),
      Map.entry("gl_Normal", new String[]{"vk_Normal", "vec3", "Normal", "2"}),
      Map.entry("gl_Color", new String[]{"vk_Color", "vec4", "Color", "3"}),
      Map.entry("gl_SecondaryColor", new String[]{"vk_SecondaryColor", "vec4", "", "4"}),
      Map.entry("gl_FogCoord", new String[]{"vk_FogCoord", "float", "", "5"}),
      Map.entry("gl_MultiTexCoord0", new String[]{"vk_MultiTexCoord0", "vec4", "UV0", "8"}),
      Map.entry("gl_MultiTexCoord1", new String[]{"vk_MultiTexCoord1", "vec4", "UV1", "9"}),
      Map.entry("gl_MultiTexCoord2", new String[]{"vk_MultiTexCoord2", "vec4", "UV2", "10"}),
      Map.entry("gl_MultiTexCoord3", new String[]{"vk_MultiTexCoord3", "vec4", "", "11"}),
      Map.entry("gl_MultiTexCoord4", new String[]{"vk_MultiTexCoord4", "vec4", "", "12"}),
      Map.entry("gl_MultiTexCoord5", new String[]{"vk_MultiTexCoord5", "vec4", "", "13"}),
      Map.entry("gl_MultiTexCoord6", new String[]{"vk_MultiTexCoord6", "vec4", "", "14"}),
      Map.entry("gl_MultiTexCoord7", new String[]{"vk_MultiTexCoord7", "vec4", "", "15"})
   );
   private static final Map<String, String[]> LEGACY_OUTPUTS = Map.of(
      "gl_FrontColor", new String[]{"vk_FrontColor", "vec4", "0"},
      "gl_FrontSecondaryColor", new String[]{"vk_FrontSecondaryColor", "vec4", "0"},
      "gl_TexCoord", new String[]{"vk_TexCoord", "vec4", "8"},
      "gl_FogFragCoord", new String[]{"vk_FogFragCoord", "float", "0"}
   );
   private static final Map<String, String[]> LEGACY_FRAGMENT_INPUTS = Map.of(
      "gl_Color", LEGACY_OUTPUTS.get("gl_FrontColor"),
      "gl_SecondaryColor", LEGACY_OUTPUTS.get("gl_FrontSecondaryColor"),
      "gl_TexCoord", LEGACY_OUTPUTS.get("gl_TexCoord"),
      "gl_FogFragCoord", LEGACY_OUTPUTS.get("gl_FogFragCoord")
   );
   private static final Map<String, String[]> LEGACY_GEOMETRY_INPUTS = Map.of(
      "gl_FrontColorIn", LEGACY_OUTPUTS.get("gl_FrontColor"),
      "gl_BackColorIn", LEGACY_OUTPUTS.get("gl_FrontColor"),
      "gl_FrontSecondaryColorIn", LEGACY_OUTPUTS.get("gl_FrontSecondaryColor"),
      "gl_BackSecondaryColorIn", LEGACY_OUTPUTS.get("gl_FrontSecondaryColor"),
      "gl_TexCoordIn", LEGACY_OUTPUTS.get("gl_TexCoord"),
      "gl_FogFragCoordIn", LEGACY_OUTPUTS.get("gl_FogFragCoord")
   );
   private static final Map<String, String> DUMMIES = Map.of(
      "gl_BackColor", "vec4 vk_BackColor",
      "gl_BackSecondaryColor", "vec4 vk_BackSecondaryColor",
      "gl_ClipVertex", "vec4 vk_ClipVertex"
   );

   private final Map<String, UniformInfo> uniforms = new LinkedHashMap<>();
   private final Map<String, SamplerInfo> samplers = new LinkedHashMap<>();
   private final Map<String, ImageInfo> images = new LinkedHashMap<>();
   private final Map<String, BufferBlock> blocks = new LinkedHashMap<>();
   private final Map<Integer, BufferBlock> atomicBlocks = new java.util.TreeMap<>();
   private final Map<String, AtomicCounter> atomicCounters = new LinkedHashMap<>();
   private final EnumSet<LegacyUniform> legacyUniforms = EnumSet.noneOf(LegacyUniform.class);
   private final Map<String, Integer> boundAttributes;
   private final Options options;
   private final Set<String> warnings = new LinkedHashSet<>();
   private final Interface front = new Interface("vertex", "fragment");
   private final Interface back;
   private final StageParser vertex;
   private final StageParser geometry;
   private final StageParser fragment;
   private final StageParser compute;
   private final Map<LegacyUniform, Integer> legacyOffsets = new HashMap<>();
   private final Map<Integer, Integer> nextAtomicOffset = new HashMap<>();
   private int uniformBlockSize;
   private boolean vertexIdUsed;
   private int legacyBlockSize;
   private int samplerBindings;
   private int legacyBinding = -1;
   private int uniformBinding = -1;
   private int firstSamplerBinding;

   private GlslTranslator(String vertexSource, String geometrySource, String fragmentSource, Map<String, Integer> boundAttributes, Options options) {
      this.boundAttributes = boundAttributes;
      this.options = options;
      if (geometrySource != null) {
         this.front.consumer = "geometry";
         this.back = new Interface("geometry", "fragment");
      } else {
         this.back = null;
      }

      this.vertex = new StageParser(Stage.VERTEX, vertexSource, null, this.front);
      this.geometry = geometrySource != null ? new StageParser(Stage.GEOMETRY, geometrySource, this.front, this.back) : null;
      this.fragment = new StageParser(Stage.FRAGMENT, fragmentSource, geometrySource != null ? this.back : this.front, null);
      this.compute = null;
      this.vertex.run();
      if (this.geometry != null) {
         this.geometry.run();
      }

      this.fragment.run();
      this.layoutUniforms();
      this.front.assign();
      if (this.back != null) {
         this.back.assign();
      }

      this.assignBindings();
   }

   private GlslTranslator(String computeSource, Options options) {
      this.boundAttributes = Map.of();
      this.options = options;
      this.back = null;
      this.vertex = null;
      this.geometry = null;
      this.fragment = null;
      this.compute = new StageParser(Stage.COMPUTE, computeSource, null, null);
      this.compute.run();
      this.layoutUniforms();
      this.assignBindings();
   }

   public static GlslTranslator translateCompute(String computeSource, Options options) {
      return new GlslTranslator(computeSource, options);
   }

   public boolean isCompute() {
      return this.compute != null;
   }

   public String computeSource() {
      return this.compute != null ? this.compute.emit(null) : null;
   }

   public static GlslTranslator translate(String vertexSource, String fragmentSource, Map<String, Integer> boundAttributes) {
      return translate(vertexSource, null, fragmentSource, boundAttributes);
   }

   public static GlslTranslator translate(String vertexSource, String geometrySource, String fragmentSource, Map<String, Integer> boundAttributes) {
      return translate(vertexSource, geometrySource, fragmentSource, boundAttributes, Options.DEFAULT);
   }

   public static GlslTranslator translate(String vertexSource, String geometrySource, String fragmentSource, Map<String, Integer> boundAttributes, Options options) {
      return new GlslTranslator(vertexSource, geometrySource, fragmentSource, boundAttributes == null ? Map.of() : boundAttributes, options);
   }

   public record Options(boolean combinedBlock, Map<String, Integer> legacyLocations, boolean oriented) {
      public static final Options DEFAULT = new Options(false, Map.of());
      public static final Options ORIENTED = new Options(false, Map.of(), true);

      public Options(boolean combinedBlock, Map<String, Integer> legacyLocations) {
         this(combinedBlock, legacyLocations, false);
      }
   }

   public String vertexSource(VertexFormat format) {
      return this.vertex.emit(format != null ? InputLayout.of(format) : null);
   }

   public String vertexSource(InputLayout layout) {
      return this.vertex.emit(layout);
   }

   public boolean hasGeometry() {
      return this.geometry != null;
   }

   public String geometrySource() {
      return this.geometry != null ? this.geometry.emit(null) : null;
   }

   public String fragmentSource() {
      return this.fragment.emit(null);
   }

   public Collection<UniformInfo> uniforms() {
      return this.uniforms.values();
   }

   public Collection<SamplerInfo> samplers() {
      return this.samplers.values();
   }

   public Collection<ImageInfo> images() {
      return this.images.values();
   }

   public Collection<BufferBlock> blocks() {
      return this.blocks.values();
   }

   public Collection<BufferBlock> atomicBlocks() {
      return this.atomicBlocks.values();
   }

   public EnumSet<LegacyUniform> legacyUniforms() {
      return this.legacyUniforms;
   }

   public int legacyOffset(LegacyUniform uniform) {
      return this.legacyOffsets.getOrDefault(uniform, -1);
   }

   public boolean usesVertexId() {
      return this.vertexIdUsed;
   }

   public int uniformBlockSize() {
      return this.uniformBlockSize;
   }

   public int legacyBlockSize() {
      return this.legacyBlockSize;
   }

   public int legacyBinding() {
      return this.legacyBinding;
   }

   public int uniformBinding() {
      return this.uniformBinding;
   }

   public int firstSamplerBinding() {
      return this.firstSamplerBinding;
   }

   public int samplerBindingCount() {
      return this.samplerBindings;
   }

   public List<String> warnings() {
      return new ArrayList<>(this.warnings);
   }

   public List<String> attributeNames() {
      if (this.vertex == null) {
         return List.of();
      }

      List<String> names = new ArrayList<>();
      for (VertexInput input : this.vertex.inputs) {
         if (!input.legacy) {
            names.add(input.name);
         }
      }

      return names;
   }

   public String attributeType(String name) {
      if (this.vertex == null) {
         return null;
      }

      for (VertexInput input : this.vertex.inputs) {
         if (!input.legacy && input.name.equals(name)) {
            return input.type;
         }
      }

      return null;
   }

   public int attributeArraySize(String name) {
      if (this.vertex == null) {
         return 0;
      }

      for (VertexInput input : this.vertex.inputs) {
         if (!input.legacy && input.name.equals(name)) {
            return Math.max(1, input.arraySize);
         }
      }

      return 0;
   }

   public int attributeLocation(String name) {
      if (this.vertex == null) {
         return -1;
      }

      for (Map.Entry<VertexInput, Integer> entry : this.vertex.resolveInputs(null).entrySet()) {
         if (!entry.getKey().legacy && entry.getKey().name.equals(name)) {
            return entry.getValue();
         }
      }

      return -1;
   }

   private void layoutUniforms() {
      int offset = 0;
      for (UniformInfo uniform : this.uniforms.values()) {
         offset = Std140.roundUp(offset, uniform.layout.align());
         uniform.offset = offset;
         offset += uniform.layout.size();
      }

      if (!this.options.combinedBlock()) {
         this.uniformBlockSize = Std140.roundUp(offset, 16);
         offset = 0;
      }

      for (LegacyUniform uniform : this.legacyUniforms) {
         Std140 layout = uniform.layout();
         offset = Std140.roundUp(offset, layout.align());
         this.legacyOffsets.put(uniform, offset);
         offset += layout.size();
      }

      if (this.options.combinedBlock()) {
         this.uniformBlockSize = Std140.roundUp(offset, 16);
         this.legacyBlockSize = 0;
      } else {
         this.legacyBlockSize = Std140.roundUp(offset, 16);
      }
   }

   private void assignBindings() {
      int binding = 0;
      if (this.options.combinedBlock()) {
         this.uniformBinding = 0;
         this.legacyBinding = 0;
         binding = 1;
      } else if (this.legacyBlockSize > 0) {
         this.legacyBinding = binding++;
      }

      if (!this.options.combinedBlock() && this.uniformBlockSize > 0) {
         this.uniformBinding = binding++;
      }

      this.firstSamplerBinding = binding;
      for (SamplerInfo sampler : this.samplers.values()) {
         sampler.binding = binding;
         binding += Math.max(1, sampler.arraySize);
      }

      this.samplerBindings = binding - this.firstSamplerBinding;
      for (ImageInfo image : this.images.values()) {
         image.binding = binding;
         binding += Math.max(1, image.arraySize);
      }

      for (BufferBlock block : this.blocks.values()) {
         block.binding = binding++;
      }

      for (BufferBlock block : this.atomicBlocks.values()) {
         block.binding = binding++;
      }
   }

   private static boolean free(Set<Integer> used, int start, int count) {
      for (int i = 0; i < count; i++) {
         if (used.contains(start + i)) {
            return false;
         }
      }

      return true;
   }

   static int slots(String type, int arraySize) {
      int base;
      if (type.startsWith("mat") || type.startsWith("dmat")) {
         Std140 layout = Std140.base(type.startsWith("d") ? type.substring(1) : type);
         base = layout != null ? layout.columns() : 4;
      } else if (type.startsWith("dvec3") || type.startsWith("dvec4")) {
         base = 2;
      } else {
         base = 1;
      }

      return base * Math.max(1, arraySize);
   }

   static String kindOf(String type) {
      if (type.equals("int") || type.startsWith("ivec")) {
         return "i";
      }

      if (type.equals("uint") || type.startsWith("uvec")) {
         return "u";
      }

      if (type.equals("bool") || type.startsWith("bvec")) {
         return "b";
      }

      return "f";
   }

   static int componentsOf(String type) {
      if (type.endsWith("vec2")) {
         return 2;
      }

      if (type.endsWith("vec3")) {
         return 3;
      }

      return type.endsWith("vec4") ? 4 : 1;
   }

   static String vectorType(String kind, int components) {
      if (components == 1) {
         return switch (kind) {
            case "i" -> "int";
            case "u" -> "uint";
            default -> "float";
         };
      }

      return (kind.equals("f") ? "" : kind) + "vec" + components;
   }

   static String elementKind(VertexFormatElement element) {
      return switch (element.usage()) {
         case POSITION -> element.type() == VertexFormatElement.Type.FLOAT ? "f" : "i";
         case COLOR -> element.type() == VertexFormatElement.Type.UINT ? "u" : "f";
         case UV -> switch (element.type()) {
            case FLOAT -> "f";
            case SHORT -> "i";
            case UINT, USHORT -> "u";
            default -> null;
         };
         case NORMAL -> "f";
         case GENERIC -> switch (element.type()) {
            case SHORT, INT -> "i";
            case FLOAT -> "f";
            default -> null;
         };
         default -> null;
      };
   }

   static String defaultValue(String type) {
      if (type.equals("vec4")) {
         return "vec4(0.0, 0.0, 0.0, 1.0)";
      }

      return type + "(0)";
   }

   public enum Stage {
      VERTEX,
      GEOMETRY,
      FRAGMENT,
      COMPUTE
   }

   public static final class UniformInfo {
      public final String name;
      public final String glslName;
      public final String type;
      public final int arraySize;
      public final Std140 layout;
      public final int explicitLocation;
      public int offset;
      public double[] defaults;

      UniformInfo(String name, String glslName, String type, int arraySize, Std140 layout, int explicitLocation) {
         this.name = name;
         this.glslName = glslName;
         this.type = type;
         this.arraySize = arraySize;
         this.layout = layout;
         this.explicitLocation = explicitLocation;
      }

      String declaration() {
         return "layout(offset = %d) %s %s%s;".formatted(this.offset, this.type, this.glslName, this.arraySize > 0 ? "[" + this.arraySize + "]" : "");
      }
   }

   public static final class SamplerInfo {
      public final String name;
      public final String glslName;
      public final String type;
      public final String kind;
      public final int arraySize;
      public final int explicitLocation;
      public int explicitUnit = -1;
      public int binding;

      SamplerInfo(String name, String glslName, String type, String kind, int arraySize, int explicitLocation) {
         this.name = name;
         this.glslName = glslName;
         this.type = type;
         this.kind = kind;
         this.arraySize = arraySize;
         this.explicitLocation = explicitLocation;
      }

      String elementName(int index) {
         return this.arraySize > 0 ? "vk_" + this.glslName + "_" + index : this.glslName;
      }

      String declarations() {
         StringBuilder sb = new StringBuilder();
         for (int i = 0; i < Math.max(1, this.arraySize); i++) {
            sb.append("layout(binding = ").append(this.binding + i).append(") uniform ").append(SamplerEmulation.glslType(this.type)).append(' ').append(this.elementName(i)).append(";\n");
         }

         return sb.toString();
      }
   }

   public static final class ImageInfo {
      public final String name;
      public final String glslName;
      public final String type;
      public final String kind;
      public final String format;
      public final String memory;
      public final int arraySize;
      public final int explicitUnit;
      public final int explicitLocation;
      public int binding;

      ImageInfo(String name, String glslName, String type, String kind, String format, String memory, int arraySize, int explicitUnit, int explicitLocation) {
         this.name = name;
         this.glslName = glslName;
         this.type = type;
         this.kind = kind;
         this.format = format;
         this.memory = memory;
         this.arraySize = arraySize;
         this.explicitUnit = explicitUnit;
         this.explicitLocation = explicitLocation;
      }

      String elementName(int index) {
         return this.arraySize > 0 ? "vk_" + this.glslName + "_" + index : this.glslName;
      }

      String nativeType() {
         return ImageEmulation.nativeType(this.type);
      }

      boolean needsFormatlessRead() {
         return this.format == null && !this.memory.contains("writeonly");
      }

      String declarations() {
         StringBuilder sb = new StringBuilder();
         for (int i = 0; i < Math.max(1, this.arraySize); i++) {
            sb.append("layout(binding = ").append(this.binding + i);
            if (this.format != null) {
               sb.append(", ").append(this.format);
            }

            sb.append(") uniform ").append(this.memory).append(this.nativeType()).append(' ').append(this.elementName(i)).append(";\n");
         }

         return sb.toString();
      }
   }

   public static final class BufferBlock {
      public final String name;
      public final boolean storage;
      public final boolean atomic;
      public final int explicitBinding;
      public final int dataSize;
      public int binding;
      public boolean readOnly;
      public List<BlockMember> members = List.of();

      BufferBlock(String name, boolean storage, boolean atomic, int explicitBinding, int dataSize) {
         this.name = name;
         this.storage = storage;
         this.atomic = atomic;
         this.explicitBinding = explicitBinding;
         this.dataSize = dataSize;
      }

      public int reportedSize() {
         return this.dataSize > 0 || this.members.isEmpty() ? this.dataSize : Std140.roundUp(this.members.get(this.members.size() - 1).end(), 4);
      }
   }

   record AtomicCounter(String name, int binding, int offset, int arraySize) {
   }

   static final class VertexInput {
      final String name;
      final String glslName;
      final String type;
      final int arraySize;
      final int explicitLocation;
      final String element;
      final int rawLocation;
      final boolean legacy;

      VertexInput(String name, String glslName, String type, int arraySize, int explicitLocation, String element, int rawLocation, boolean legacy) {
         this.name = name;
         this.glslName = glslName;
         this.type = type;
         this.arraySize = arraySize;
         this.explicitLocation = explicitLocation;
         this.element = element;
         this.rawLocation = rawLocation;
         this.legacy = legacy;
      }
   }

   private final class Interface {
      final String producer;
      String consumer;
      final Map<String, Varying> varyings = new LinkedHashMap<>();

      Interface(String producer, String consumer) {
         this.producer = producer;
         this.consumer = consumer;
      }

      Varying register(String key, String type, int arraySize, int slots, int explicitLocation, String body, boolean consumerSide, List<String> qualifiers) {
         Varying varying = this.varyings.get(key);
         if (varying == null) {
            varying = new Varying(key, type, arraySize, slots, explicitLocation, body);
            this.varyings.put(key, varying);
         } else if (!varying.type.equals(type) || varying.arraySize != arraySize || varying.slots != slots) {
            throw new GlslException("varying '" + key + "' has different types in the " + this.producer + " and " + this.consumer + " shader");
         }

         if (consumerSide) {
            varying.consumerQualifiers = qualifiers;
         } else {
            varying.produced = true;
         }

         return varying;
      }

      void assign() {
         Set<Integer> used = new HashSet<>();
         for (Varying varying : this.varyings.values()) {
            if (varying.explicitLocation >= 0) {
               varying.location = varying.explicitLocation;
               for (int i = 0; i < varying.slots; i++) {
                  if (!used.add(varying.location + i)) {
                     throw new GlslException("varying '" + varying.key + "' overlaps another varying at location " + (varying.location + i));
                  }
               }
            }
         }

         int next = 0;
         for (Varying varying : this.varyings.values()) {
            if (varying.explicitLocation >= 0) {
               continue;
            }

            while (!free(used, next, varying.slots)) {
               next++;
            }

            varying.location = next;
            for (int i = 0; i < varying.slots; i++) {
               used.add(next + i);
            }

            next += varying.slots;
         }
      }
   }

   static final class Varying {
      final String key;
      final String type;
      final int arraySize;
      final int slots;
      final int explicitLocation;
      final String body;
      int location;
      boolean produced;
      List<String> consumerQualifiers = List.of();

      Varying(String key, String type, int arraySize, int slots, int explicitLocation, String body) {
         this.key = key;
         this.type = type;
         this.arraySize = arraySize;
         this.slots = slots;
         this.explicitLocation = explicitLocation;
         this.body = body;
      }

      String declaration(String direction, List<String> qualifiers, String instance, boolean perVertex) {
         return this.declaration(direction, qualifiers, instance, perVertex, this.key);
      }

      String declaration(String direction, List<String> qualifiers, String instance, boolean perVertex, String name) {
         StringBuilder sb = new StringBuilder("layout(location = ").append(this.location).append(") ");
         for (String qualifier : qualifiers) {
            if (!qualifier.equals("invariant") && !qualifier.equals("precise")) {
               sb.append(qualifier).append(' ');
            }
         }

         if (direction.equals("in") && !perVertex && !qualifiers.contains("flat") && !kindOf(this.type).equals("f") && this.body == null) {
            sb.append("flat ");
         }

         sb.append(direction).append(' ').append(this.type).append(' ');
         if (this.body != null) {
            sb.append(this.body);
            if (instance != null) {
               sb.append(' ').append(instance).append(perVertex ? "[]" : "");
            }
         } else {
            sb.append(name).append(perVertex ? "[]" : "");
            if (this.arraySize > 0) {
               sb.append('[').append(this.arraySize).append(']');
            }
         }

         return sb.append(";\n").toString();
      }
   }

   static final class FragOutput {
      final String glslName;
      final String type;
      final int arraySize;
      final int explicitLocation;
      int location;

      FragOutput(String glslName, String type, int arraySize, int explicitLocation) {
         this.glslName = glslName;
         this.type = type;
         this.arraySize = arraySize;
         this.explicitLocation = explicitLocation;
      }
   }

   private interface Piece {
      void emit(StringBuilder sb, InputLayout layout);
   }

   private record Declarator(String name, int arraySize, int innerArraySize, List<String> initializer) {
   }

   private final class StageParser {
      private boolean userFtransform;

      private boolean definesFtransform() {
         return this.userFtransform;
      }

      final Stage stage;
      final String source;
      final Interface input;
      final Interface output;
      List<Object> pieces = new ArrayList<>();
      final List<VertexInput> inputs = new ArrayList<>();
      final List<Varying> consumed = new ArrayList<>();
      final Set<Varying> declaredInPlace = new HashSet<>();
      final List<FragOutput> outputs = new ArrayList<>();
      final Set<String> renames = new HashSet<>();
      final Set<String> typeNames = new HashSet<>(Set.of(
         "void", "bool", "int", "uint", "float", "double", "vec2", "vec3", "vec4", "ivec2", "ivec3", "ivec4", "uvec2", "uvec3",
         "uvec4", "bvec2", "bvec3", "bvec4", "dvec2", "dvec3", "dvec4", "mat2", "mat3", "mat4", "mat2x2", "mat2x3", "mat2x4",
         "mat3x2", "mat3x3", "mat3x4", "mat4x2", "mat4x3", "mat4x4"
      ));
      final Set<String> identifiers = new HashSet<>();
      final List<UniformInfo> stageUniforms = new ArrayList<>();
      final Map<String, SamplerInfo> samplerArrays = new HashMap<>();
      final Map<String, String> samplerKinds = new HashMap<>();
      private final Map<String, String> orientedSamplers = new HashMap<>();
      final Map<String, ImageInfo> imageArrays = new HashMap<>();
      final Map<String, String> imageKinds = new HashMap<>();
      final Set<String> usedImageKinds = new LinkedHashSet<>();
      final Set<Integer> stageAtomicBindings = new java.util.TreeSet<>();
      final Set<String> usedKinds = new LinkedHashSet<>();
      final Set<String> blockInstances = new HashSet<>();
      final Map<Varying, String> aliases = new HashMap<>();
      final Set<String> dummies = new LinkedHashSet<>();
      final Set<String> legacyAttributes = new HashSet<>();
      final EnumSet<LegacyUniform> stageLegacy = EnumSet.noneOf(LegacyUniform.class);
      List<Token> tokens;
      GlslDirectives directives;
      int pos;
      int depth;
      boolean statementStart = true;
      boolean pendingMain;
      boolean uniformBlockPlaced;
      boolean usesFragColor;
      boolean fixedFunction;
      int fragDataSize;

      StageParser(Stage stage, String source, Interface input, Interface output) {
         this.stage = stage;
         this.source = source;
         this.input = input;
         this.output = output;
         this.typeNames.addAll(SamplerEmulation.KINDS.keySet());
      }

      void run() {
         this.tokens = new Lexer(this.source).tokenize();
         this.userFtransform = USER_FTRANSFORM.matcher(this.source).find();
         this.readVersion();
         this.collectRenames();
         while (this.type(this.pos) != TokenType.EOF) {
            this.step();
         }

         this.directives.requireClosed();
         if (this.stage == Stage.GEOMETRY) {
            if (!GEOMETRY_INPUT_LAYOUT.matcher(this.source).find()) {
               GlslTranslator.this.warnings.add("geometry shader declares no input primitive; assuming triangles");
            }

            if (!GEOMETRY_OUTPUT_LAYOUT.matcher(this.source).find()) {
               GlslTranslator.this.warnings.add("geometry shader declares no output primitive; assuming a triangle strip of up to 32 vertices");
            }
         }
      }

      private void step() {
         Token token = this.tokens.get(this.pos);
         if (token.type == TokenType.PREPROCESSOR && this.atLineStart(this.pos)) {
            this.directive();
            return;
         }

         if (!this.directives.active()) {
            this.pos++;
            return;
         }

         switch (token.type) {
            case SPACING, COMMENT -> {
               this.text(token.value);
               this.pos++;
            }
            case LEFT_BRACE -> {
               this.depth++;
               this.text("{");
               this.pos++;
               if (this.pendingMain && this.depth == 1) {
                  this.pendingMain = false;
                  this.pieces.add((Piece)this::emitMainEntry);
               }
               this.statementStart = true;
            }
            case RIGHT_BRACE -> {
               this.depth--;
               this.text("}");
               this.pos++;
               this.statementStart = true;
            }
            case SEMICOLON -> {
               if (this.depth == 0) {
                  this.pendingMain = false;
               }
               this.text(";");
               this.pos++;
               this.statementStart = true;
            }
            case IDENTIFIER -> {
               if (this.depth == 0 && this.statementStart && this.declaration()) {
                  this.statementStart = true;
                  return;
               }

               if (this.depth == 0 && this.statementStart && token.value.equals("const")) {
                  this.constant();
               }

               if (this.depth == 0 && token.value.equals("struct")) {
                  int name = this.next(this.pos);
                  if (this.type(name) == TokenType.IDENTIFIER) {
                     this.typeNames.add(this.value(name));
                  }
               }

               if (this.depth == 0 && token.value.equals("main") && this.value(this.next(this.pos)).equals("(")) {
                  this.pendingMain = true;
               }

               this.identifier();
               this.statementStart = false;
            }
            default -> {
               this.text(token.value);
               this.pos++;
               this.statementStart = false;
            }
         }
      }

      private String translateRange(int from, int to) {
         List<Object> saved = this.pieces;
         int savedPos = this.pos;
         int savedDepth = this.depth;
         boolean savedStart = this.statementStart;
         boolean savedMain = this.pendingMain;
         this.pieces = new ArrayList<>();
         this.pos = from;
         this.statementStart = false;
         while (this.pos < to && this.type(this.pos) != TokenType.EOF) {
            this.step();
         }

         StringBuilder sb = new StringBuilder();
         for (Object piece : this.pieces) {
            if (!(piece instanceof CharSequence text)) {
               throw new GlslException("a declaration or directive appears inside a texture call");
            }

            sb.append(text);
         }

         this.pieces = saved;
         this.pos = savedPos;
         this.depth = savedDepth;
         this.statementStart = savedStart;
         this.pendingMain = savedMain;
         return sb.toString();
      }

      private void readVersion() {
         int version = 110;
         String profile = null;
         int index = this.skip(0);
         if (this.type(index) == TokenType.PREPROCESSOR && this.value(index + 1).equals("version")) {
            int end = this.lineEnd(index);
            StringBuilder argument = new StringBuilder();
            for (int i = index + 2; i < end; i++) {
               argument.append(this.tokens.get(i).value);
            }

            Matcher matcher = VERSION.matcher(argument);
            if (matcher.find()) {
               version = Integer.parseInt(matcher.group(1));
               profile = matcher.group(2);
            }

            this.pos = end;
         }

         if (version == 100) {
            profile = "es";
         }

         this.directives = new GlslDirectives(version, profile);
         if ("es".equals(profile)) {
            this.directives.handle("define", "GL_ES 1");
         }

         if (this.stage == Stage.GEOMETRY) {
            this.directives.handle("define", "GL_EXT_geometry_shader4 1");
            this.directives.handle("define", "GL_ARB_geometry_shader4 1");
         }
      }

      private void collectRenames() {
         for (int i = 0; i < this.tokens.size(); i++) {
            Token token = this.tokens.get(i);
            if (token.type != TokenType.IDENTIFIER) {
               continue;
            }

            if (token.value.equals("struct")) {
               int name = this.next(i);
               if (this.type(name) == TokenType.IDENTIFIER) {
                  this.typeNames.add(this.value(name));
               }
            }

            if (COLLIDING.contains(token.value)) {
               int previous = this.previous(i);
               if (previous >= 0 && this.type(previous) == TokenType.IDENTIFIER && this.typeNames.contains(this.value(previous))) {
                  this.renames.add(token.value);
               }
            }
         }
      }

      private String glslName(String name) {
         return this.renames.contains(name) ? "vk_" + name : name;
      }

      private void directive() {
         int start = this.pos;
         int end = this.lineEnd(start);
         int nameIndex = this.skipInline(start + 1, end);
         String name = nameIndex < end && this.type(nameIndex) == TokenType.IDENTIFIER ? this.value(nameIndex) : "";
         StringBuilder argument = new StringBuilder();
         for (int i = nameIndex + 1; i < end; i++) {
            Token token = this.tokens.get(i);
            if (token.type == TokenType.COMMENT) {
               argument.append(' ');
            } else if (token.value.equals("\\") && i + 1 < end && this.tokens.get(i + 1).value.contains("\n")) {
               argument.append(' ');
               i++;
            } else {
               argument.append(token.value);
            }
         }

         this.pos = end;
         switch (name) {
            case "version", "extension", "", "line" -> {
               return;
            }
            case "error" -> {
               if (this.directives.active()) {
                  throw new GlslException("#error " + argument.toString().trim());
               }
               return;
            }
         }

         boolean wasActive = this.directives.active();
         boolean keep = this.directives.handle(name, argument.toString());
         if (keep && wasActive) {
            StringBuilder line = new StringBuilder("#").append(name);
            if (name.equals("define")) {
               line.append(' ').append(this.rewriteDefine(nameIndex + 1, end));
            } else {
               line.append(argument);
            }

            if (end > start && this.type(end - 1) == TokenType.COMMENT && this.value(end - 1).startsWith("//")) {
               line.append('\n');
            }

            this.text(line.toString());
         }
      }

      private String rewriteDefine(int from, int end) {
         StringBuilder sb = new StringBuilder();
         boolean macroName = true;
         for (int i = from; i < end; i++) {
            Token token = this.tokens.get(i);
            if (token.type == TokenType.SPACING) {
               sb.append(token.value.contains("\n") ? " " : token.value);
               continue;
            }

            if (token.type == TokenType.COMMENT) {
               sb.append(' ');
               continue;
            }

            if (token.value.equals("\\")) {
               continue;
            }

            if (token.type == TokenType.IDENTIFIER && !macroName) {
               this.identifiers.add(token.value);
               sb.append(this.simpleRewrite(token.value));
            } else {
               sb.append(token.value);
            }

            if (token.type == TokenType.IDENTIFIER) {
               macroName = false;
            }
         }

         return sb.toString().strip();
      }

      private String simpleRewrite(String name) {
         if (this.renames.contains(name)) {
            return "vk_" + name;
         }

         String kind = SamplerEmulation.kind(name);
         if (kind != null) {
            return SamplerEmulation.glslType(name);
         }

         if (!name.startsWith("gl_")) {
            return name;
         }

         String replacement = this.builtinReplacement(name);
         return replacement != null ? replacement : name;
      }

      private boolean declaration() {
         int i = this.pos;
         String layout = null;
         StringBuilder memory = new StringBuilder();
         List<String> qualifiers = new ArrayList<>();
         while (true) {
            if (this.type(i) != TokenType.IDENTIFIER) {
               return false;
            }

            String value = this.value(i);
            if (value.equals("layout")) {
               int open = this.next(i);
               if (!this.value(open).equals("(")) {
                  return false;
               }

               int close = this.matching(open);
               layout = (layout == null ? "" : layout + ",") + this.join(open + 1, close);
               i = this.next(close);
            } else if (INTERPOLATION.contains(value)) {
               qualifiers.add(value);
               i = this.next(i);
            } else if (PRECISION.contains(value)) {
               i = this.next(i);
            } else if (MEMORY.contains(value)) {
               memory.append(value).append(' ');
               i = this.next(i);
            } else {
               break;
            }
         }

         String storage = this.value(i);
         if (!STORAGE.contains(storage)) {
            return false;
         }

         int typeIndex = this.next(i);
         if (this.stage == Stage.GEOMETRY && storage.equals("varying")) {
            String direction = this.value(typeIndex);
            if (!direction.equals("in") && !direction.equals("out")) {
               throw new GlslException("geometry shader varyings must be 'varying in' or 'varying out'");
            }

            storage = direction;
            typeIndex = this.next(typeIndex);
         }

         while (this.type(typeIndex) == TokenType.IDENTIFIER && (PRECISION.contains(this.value(typeIndex)) || INTERPOLATION.contains(this.value(typeIndex)) || MEMORY.contains(this.value(typeIndex)))) {
            if (INTERPOLATION.contains(this.value(typeIndex))) {
               qualifiers.add(this.value(typeIndex));
            } else if (MEMORY.contains(this.value(typeIndex))) {
               memory.append(this.value(typeIndex)).append(' ');
            }
            typeIndex = this.next(typeIndex);
         }

         if (this.type(typeIndex) != TokenType.IDENTIFIER) {
            return false;
         }

         String blockName = this.value(typeIndex);
         String type = this.directives.resolve(blockName);
         int after = this.next(typeIndex);
         int explicitLocation = -1;
         if (layout != null) {
            Matcher matcher = LOCATION.matcher(layout);
            if (matcher.find()) {
               explicitLocation = Integer.parseInt(matcher.group(1));
            }
            Matcher stream = STREAM.matcher(layout);
            if (this.stage == Stage.GEOMETRY && storage.equals("out") && stream.find()) {
               qualifiers.add("layout(stream = " + stream.group(1) + ")");
            }
         }

         boolean perVertex = this.stage == Stage.GEOMETRY && storage.equals("in");
         if (this.value(after).equals("{")) {
            if (blockName.startsWith("gl_")) {
               return false;
            }

            if (storage.equals("uniform") || storage.equals("buffer")) {
               return this.bufferBlock(storage, blockName, after, layout == null ? "" : layout, memory.toString());
            }

            return this.block(storage, blockName, after, qualifiers, explicitLocation, perVertex);
         }

         if (storage.equals("buffer")) {
            return false;
         }

         List<Declarator> declarators = new ArrayList<>();
         int index = after;
         while (true) {
            if (this.type(index) != TokenType.IDENTIFIER) {
               return false;
            }

            String name = this.value(index);
            int next = this.next(index);
            int arraySize = 0;
            int inner = 0;
            if (this.value(next).equals("[")) {
               int close = this.matchingBracket(next);
               arraySize = perVertex && this.join(next + 1, close).isBlank() ? -1 : this.arraySize(next + 1, close, name);
               next = this.next(close);
               if (this.value(next).equals("[")) {
                  close = this.matchingBracket(next);
                  inner = this.arraySize(next + 1, close, name);
                  next = this.next(close);
               }
            }

            List<String> initializer = null;
            if (this.value(next).equals("=")) {
               initializer = new ArrayList<>();
               int nesting = 0;
               next = this.next(next);
               while (true) {
                  Token token = this.tokens.get(next);
                  if (token.type == TokenType.EOF) {
                     return false;
                  }

                  if (token.type == TokenType.LEFT_PARENTHESIS || token.type == TokenType.LEFT_BRACE || token.value.equals("[")) {
                     nesting++;
                  } else if (token.type == TokenType.RIGHT_PARENTHESIS || token.type == TokenType.RIGHT_BRACE || token.value.equals("]")) {
                     nesting--;
                  } else if (nesting == 0 && (token.type == TokenType.COMMA || token.type == TokenType.SEMICOLON)) {
                     break;
                  }

                  if (token.type != TokenType.SPACING && token.type != TokenType.COMMENT) {
                     initializer.add(token.type == TokenType.IDENTIFIER ? this.directives.resolve(token.value) : token.value);
                  }

                  next++;
               }
            }

            declarators.add(new Declarator(name, arraySize, inner, initializer));
            if (this.type(next) == TokenType.COMMA) {
               index = this.next(next);
            } else if (this.type(next) == TokenType.SEMICOLON) {
               this.pos = next + 1;
               break;
            } else {
               return false;
            }
         }

         switch (storage) {
            case "uniform" -> this.uniforms(type, declarators, explicitLocation, layout == null ? "" : layout, memory.toString());
            case "attribute" -> {
               if (this.stage != Stage.VERTEX) {
                  throw new GlslException("'attribute' is only allowed in a vertex shader");
               }
               this.vertexInputs(type, declarators, explicitLocation);
            }
            case "in" -> {
               if (this.stage == Stage.VERTEX) {
                  this.vertexInputs(type, declarators, explicitLocation);
               } else {
                  this.varyings(this.input, true, type, declarators, qualifiers, explicitLocation);
               }
            }
            case "varying" -> {
               if (this.stage == Stage.VERTEX) {
                  this.varyings(this.output, false, type, declarators, qualifiers, explicitLocation);
               } else {
                  this.varyings(this.input, true, type, declarators, qualifiers, explicitLocation);
               }
            }
            default -> {
               if (this.stage == Stage.FRAGMENT) {
                  this.fragmentOutputs(type, declarators, explicitLocation);
               } else {
                  this.varyings(this.output, false, type, declarators, qualifiers, explicitLocation);
               }
            }
         }

         this.trimLine();
         return true;
      }

      private boolean block(String storage, String blockName, int brace, List<String> qualifiers, int explicitLocation, boolean perVertex) {
         int close = this.matching(brace);
         int index = this.next(close);
         String instance = null;
         if (this.type(index) == TokenType.IDENTIFIER) {
            instance = this.value(index);
            index = this.next(index);
            if (this.value(index).equals("[")) {
               if (!perVertex) {
                  throw new GlslException("arrays of interface blocks are not supported ('" + blockName + "')");
               }

               index = this.next(this.matchingBracket(index));
            }
         }

         if (this.type(index) != TokenType.SEMICOLON) {
            return false;
         }

         List<String[]> members = this.members(brace + 1, close);
         this.pos = index + 1;
         if (storage.equals("uniform")) {
            if (instance != null) {
               this.blockInstances.add(instance);
            }

            for (String[] member : members) {
               this.uniforms(this.directives.resolve(member[0]), List.of(new Declarator(member[1], Integer.parseInt(member[2]), 0, null)), -1, "", "");
            }
         } else if (storage.equals("in") && this.stage == Stage.VERTEX || storage.equals("out") && this.stage == Stage.FRAGMENT) {
            throw new GlslException("interface block '" + blockName + "' is not allowed as a " + this.stage.name().toLowerCase() + " " + storage);
         } else {
            int slots = 0;
            StringBuilder body = new StringBuilder("{ ");
            for (String[] member : members) {
               slots += slots(member[0], Integer.parseInt(member[2]));
               body.append(member[3]).append(member[0]).append(' ').append(this.glslName(member[1]));
               if (!member[2].equals("0")) {
                  body.append('[').append(member[2]).append(']');
               }
               body.append("; ");
            }

            body.append('}');
            boolean consumerSide = storage.equals("in") || storage.equals("varying") && this.stage != Stage.VERTEX;
            Interface iface = consumerSide ? this.input : this.output;
            Varying varying = iface.register("block " + blockName, blockName, 0, slots, explicitLocation, body.toString(), consumerSide, qualifiers);
            this.declaredInPlace.add(varying);
            if (consumerSide && !this.consumed.contains(varying)) {
               this.consumed.add(varying);
            }

            String direction = consumerSide ? "in" : "out";
            String stageInstance = instance;
            this.pieces.add((Piece)(sb, layout) -> sb.append(varying.declaration(direction, qualifiers, stageInstance, perVertex)));
         }

         this.trimLine();
         return true;
      }

      private boolean bufferBlock(String storage, String blockName, int brace, String layout, String memory) {
         int close = this.matching(brace);
         int index = this.next(close);
         String instance = null;
         if (this.type(index) == TokenType.IDENTIFIER) {
            instance = this.value(index);
            index = this.next(index);
            if (this.value(index).equals("[")) {
               throw new GlslException("arrays of " + storage + " blocks ('" + blockName + "') would need descriptor arrays, which the GL layer does not bind");
            }
         }

         if (this.type(index) != TokenType.SEMICOLON) {
            return false;
         }

         boolean ssbo = storage.equals("buffer");
         int size = 0;
         try {
            size = blockSize(this.members(brace + 1, close), ssbo && layout.contains("std430"));
         } catch (GlslException ignored) {
         }

         Matcher bindingMatcher = BINDING.matcher(layout);
         int explicitBinding = bindingMatcher.find() ? Integer.parseInt(bindingMatcher.group(1)) : -1;
         BufferBlock block = GlslTranslator.this.blocks.get(blockName);
         if (block == null) {
            block = new BufferBlock(blockName, ssbo, false, explicitBinding, size);
            block.readOnly = !ssbo || memory.contains("readonly");
            GlslTranslator.this.blocks.put(blockName, block);
         } else if (block.storage != ssbo) {
            throw new GlslException("block '" + blockName + "' is a uniform block in one stage and a storage block in another");
         } else if (!memory.contains("readonly")) {
            block.readOnly = !ssbo;
         }

         String body = this.translateRange(brace, close + 1);
         String packing = ssbo ? (layout.contains("std140") ? "std140" : "std430") : "std140";
         if (block.members.isEmpty()) {
            block.members = this.blockMembers(brace + 1, close, instance == null ? "" : blockName + ".", packing.equals("std430"), layout.contains("row_major"));
         }
         String major = layout.contains("row_major") ? ", row_major" : "";
         String instanceText = instance == null ? "" : " " + instance;
         BufferBlock bound = block;
         this.pos = index + 1;
         this.pieces.add((Piece)(sb, inputLayout) -> sb.append("layout(").append(packing).append(major).append(", binding = ").append(bound.binding).append(") ")
            .append(memory).append(storage).append(' ').append(blockName).append(' ').append(body).append(instanceText).append(";\n"));
         this.trimLine();
         return true;
      }

      private List<BlockMember> blockMembers(int from, int to, String prefix, boolean std430, boolean rowMajor) {
         List<BlockMember> members = new ArrayList<>();
         int offset = 0;
         int i = this.skip(from);
         while (i < to) {
            while (i < to && (MEMBER_QUALIFIERS.contains(this.value(i)) || PRECISION.contains(this.value(i)))) {
               i = this.next(i);
               if (this.value(i).equals("(")) {
                  i = this.next(this.matching(i));
               }
            }

            Std140 base = Std140.base(this.directives.resolve(this.value(i)));
            do {
               i = this.next(i);
               String name = prefix + this.value(i);
               i = this.next(i);
               int arraySize = -1;
               if (this.value(i).equals("[")) {
                  int close = this.matchingBracket(i);
                  arraySize = this.memberArraySize(i + 1, close, name);
                  i = this.next(close);
               }

               if (base == null || !this.value(i).equals(",") && !this.value(i).equals(";")) {
                  members.add(BlockMember.unknown(name, offset));
                  return members;
               }

               BlockMember member = BlockMember.place(name, base, arraySize, offset, std430, rowMajor);
               members.add(member);
               offset = member.end();
            } while (this.value(i).equals(","));

            i = this.next(i);
         }

         return members;
      }

      private int memberArraySize(int from, int to, String name) {
         try {
            return this.join(from, to).isBlank() ? 0 : this.arraySize(from, to, name);
         } catch (GlslException e) {
            return 0;
         }
      }

      private List<String[]> members(int from, int to) {
         List<String[]> members = new ArrayList<>();
         int i = this.skip(from);
         while (i < to) {
            StringBuilder qualifiers = new StringBuilder();
            while (i < to && this.type(i) == TokenType.IDENTIFIER && (INTERPOLATION.contains(this.value(i)) || PRECISION.contains(this.value(i)))) {
               if (INTERPOLATION.contains(this.value(i))) {
                  qualifiers.append(this.value(i)).append(' ');
               }
               i = this.next(i);
            }

            if (this.type(i) != TokenType.IDENTIFIER) {
               throw new GlslException("cannot read block member near '" + this.value(i) + "'");
            }

            String type = this.value(i);
            i = this.next(i);
            while (true) {
               String name = this.value(i);
               int next = this.next(i);
               int arraySize = 0;
               if (this.value(next).equals("[")) {
                  int close = this.matchingBracket(next);
                  arraySize = this.arraySize(next + 1, close, name);
                  next = this.next(close);
               }

               members.add(new String[]{type, name, Integer.toString(arraySize), qualifiers.toString()});
               if (this.value(next).equals(",")) {
                  i = this.next(next);
                  continue;
               }

               if (!this.value(next).equals(";")) {
                  throw new GlslException("cannot read block member '" + name + "'");
               }

               i = this.next(next);
               break;
            }
         }

         return members;
      }

      private void uniforms(String type, List<Declarator> declarators, int explicitLocation, String layoutText, String memory) {
         Matcher bindingMatcher = BINDING.matcher(layoutText);
         int explicitBinding = bindingMatcher.find() ? Integer.parseInt(bindingMatcher.group(1)) : -1;
         for (Declarator declarator : declarators) {
            int location = explicitLocation >= 0 ? explicitLocation + declarators.indexOf(declarator) : -1;
            String kind = SamplerEmulation.kind(type);
            if (kind != null) {
               this.sampler(type, kind, declarator, location, explicitBinding);
               continue;
            }

            String imageKind = ImageEmulation.kind(type);
            if (imageKind != null) {
               Matcher format = IMAGE_FORMAT.matcher(layoutText);
               this.image(type, imageKind, declarator, format.find() ? format.group(1) : null, memory, explicitBinding, location);
               continue;
            }

            if (type.equals("atomic_uint")) {
               Matcher offset = OFFSET.matcher(layoutText);
               this.atomicCounter(declarator, Math.max(0, explicitBinding), offset.find() ? Integer.parseInt(offset.group(1)) : -1);
               continue;
            }

            if (type.startsWith("sampler") || type.startsWith("isampler") || type.startsWith("usampler")) {
               throw new GlslException("uniform '" + declarator.name + "' uses " + type + ", which the converter does not support");
            }

            if (type.startsWith("image") || type.startsWith("iimage") || type.startsWith("uimage")) {
               throw new GlslException("uniform '" + declarator.name + "' uses " + type + ", which the converter cannot map onto a 2D image");
            }

            Std140 layout = Std140.of(type, declarator.arraySize);
            if (layout == null) {
               throw new GlslException("uniform '" + declarator.name + "' has type " + type + ", which cannot be placed in a uniform buffer");
            }

            UniformInfo uniform = GlslTranslator.this.uniforms.get(declarator.name);
            if (uniform == null) {
               uniform = new UniformInfo(declarator.name, this.glslName(declarator.name), type, declarator.arraySize, layout, location);
               GlslTranslator.this.uniforms.put(declarator.name, uniform);
            } else if (!uniform.type.equals(type) || uniform.arraySize != declarator.arraySize) {
               throw new GlslException("uniform '" + declarator.name + "' is declared with different types in different stages");
            }

            if (uniform.defaults == null && declarator.initializer != null) {
               uniform.defaults = GlslTranslator.constant(type, declarator.initializer);
               if (uniform.defaults == null) {
                  GlslTranslator.this.warnings.add("ignoring the initializer of uniform '" + declarator.name + "'");
               }
            }

            if (!this.stageUniforms.contains(uniform)) {
               this.stageUniforms.add(uniform);
            }

            if (!this.uniformBlockPlaced && !GlslTranslator.this.options.combinedBlock()) {
               this.uniformBlockPlaced = true;
               this.pieces.add((Piece)(sb, layout1) -> this.emitUniformBlock(sb));
            }
         }
      }

      private void image(String type, String kind, Declarator declarator, String format, String memory, int unit, int location) {
         ImageInfo image = GlslTranslator.this.images.get(declarator.name);
         if (image == null) {
            image = new ImageInfo(declarator.name, this.glslName(declarator.name), type, kind, format, memory, declarator.arraySize, unit, location);
            GlslTranslator.this.images.put(declarator.name, image);
         } else if (!image.type.equals(type) || image.arraySize != declarator.arraySize) {
            throw new GlslException("image '" + declarator.name + "' is declared differently in different stages");
         }

         if (!kind.equals("2d")) {
            GlslTranslator.this.warnings.add("image '" + declarator.name + "' (" + type + ") is backed by the 2D texture bound to its image unit");
         }

         if (declarator.arraySize > 0) {
            this.imageArrays.put(declarator.name, image);
         }

         this.imageKinds.put(declarator.name, kind);
         ImageInfo bound = image;
         this.pieces.add((Piece)(sb, layout) -> sb.append(bound.declarations()));
      }

      private void atomicCounter(Declarator declarator, int binding, int explicitOffset) {
         BufferBlock block = GlslTranslator.this.atomicBlocks.get(binding);
         int offset = explicitOffset >= 0 ? explicitOffset : GlslTranslator.this.nextAtomicOffset.getOrDefault(binding, 0);
         int size = offset + 4 * Math.max(1, declarator.arraySize);
         GlslTranslator.this.nextAtomicOffset.put(binding, size);
         if (block == null || block.dataSize < size) {
            BufferBlock grown = new BufferBlock("vk_AtomicCounters" + binding, true, true, binding, Math.max(size, block == null ? 0 : block.dataSize));
            GlslTranslator.this.atomicBlocks.put(binding, grown);
         }

         AtomicCounter existing = GlslTranslator.this.atomicCounters.get(declarator.name);
         if (existing == null) {
            GlslTranslator.this.atomicCounters.put(declarator.name, new AtomicCounter(declarator.name, binding, offset, declarator.arraySize));
         }

         this.stageAtomicBindings.add(binding);
      }

      private void sampler(String type, String kind, Declarator declarator, int location, int explicitBinding) {
         SamplerInfo sampler = GlslTranslator.this.samplers.get(declarator.name);
         if (sampler == null) {
            sampler = new SamplerInfo(declarator.name, this.glslName(declarator.name), type, kind, declarator.arraySize, location);
            sampler.explicitUnit = explicitBinding;
            GlslTranslator.this.samplers.put(declarator.name, sampler);
         } else if (!sampler.type.equals(type) || sampler.arraySize != declarator.arraySize) {
            throw new GlslException("sampler '" + declarator.name + "' is declared differently in different stages");
         }

         if (declarator.arraySize > 0) {
            this.samplerArrays.put(declarator.name, sampler);
         }

         this.samplerKinds.put(declarator.name, kind);
         if (this.orients(type)) {
            this.orientedSamplers.put(declarator.name, sampler.glslName);
            this.legacyUniform(LegacyUniform.ORIENTATION);
         }

         SamplerInfo bound = sampler;
         this.pieces.add((Piece)(sb, layout) -> sb.append(bound.declarations()));
      }

      private void vertexInputs(String type, List<Declarator> declarators, int explicitLocation) {
         int location = explicitLocation;
         for (Declarator declarator : declarators) {
            VertexInput input = new VertexInput(declarator.name, this.glslName(declarator.name), type, declarator.arraySize, location, null, -1, false);
            this.inputs.add(input);
            this.pieces.add((Piece)(sb, layout) -> this.emitInput(sb, input, layout));
            if (location >= 0) {
               location += slots(type, declarator.arraySize);
            }
         }
      }

      private void varyings(Interface iface, boolean consumerSide, String type, List<Declarator> declarators, List<String> qualifiers, int explicitLocation) {
         boolean perVertex = this.stage == Stage.GEOMETRY && consumerSide;
         int location = explicitLocation;
         for (Declarator declarator : declarators) {
            String name = this.glslName(declarator.name);
            int arraySize = perVertex ? declarator.innerArraySize : declarator.arraySize;
            int slots = slots(type, arraySize);
            Varying varying = iface.register(name, type, arraySize, slots, location, null, consumerSide, qualifiers);
            this.declaredInPlace.add(varying);
            if (consumerSide && !this.consumed.contains(varying)) {
               this.consumed.add(varying);
            }

            String direction = consumerSide ? "in" : "out";
            this.pieces.add((Piece)(sb, layout) -> {
               if (consumerSide && !varying.produced && !perVertex && this.stage == Stage.FRAGMENT) {
                  sb.append(type).append(' ').append(name);
                  if (arraySize > 0) {
                     sb.append('[').append(arraySize).append("];\n");
                  } else {
                     sb.append(" = ").append(type).append("(0);\n");
                  }
               } else {
                  sb.append(varying.declaration(direction, qualifiers, null, perVertex));
               }
            });
            if (location >= 0) {
               location += slots;
            }
         }
      }

      private void fragmentOutputs(String type, List<Declarator> declarators, int explicitLocation) {
         int location = explicitLocation;
         for (Declarator declarator : declarators) {
            FragOutput output = new FragOutput(this.glslName(declarator.name), type, declarator.arraySize, location);
            this.outputs.add(output);
            this.pieces.add((Piece)(sb, layout) -> {
               sb.append("layout(location = ").append(output.location).append(") out ").append(output.type).append(' ').append(output.glslName);
               if (output.arraySize > 0) {
                  sb.append('[').append(output.arraySize).append(']');
               }
               sb.append(";\n");
            });
            if (location >= 0) {
               location += Math.max(1, declarator.arraySize);
            }
         }
      }

      private void constant() {
         int type = this.skipPrecision(this.next(this.pos));
         String typeName = this.value(type);
         if (!typeName.equals("int") && !typeName.equals("uint")) {
            return;
         }

         int name = this.next(type);
         int equals = this.next(name);
         if (this.type(name) != TokenType.IDENTIFIER || !this.value(equals).equals("=")) {
            return;
         }

         int end = equals;
         while (this.type(end) != TokenType.SEMICOLON && this.type(end) != TokenType.COMMA && this.type(end) != TokenType.EOF) {
            end++;
         }

         try {
            this.directives.constant(this.value(name), this.directives.evaluateStrict(this.join(equals + 1, end)));
         } catch (GlslException ignored) {
         }
      }

      private void identifier() {
         Token token = this.tokens.get(this.pos);
         String name = token.value;
         this.identifiers.add(name);
         this.pos++;
         SamplerInfo samplerArray = this.samplerArrays.get(name);
         if (samplerArray != null) {
            int open = this.skip(this.pos);
            if (!this.value(open).equals("[")) {
               throw new GlslException("sampler array '" + name + "' is used without an index");
            }

            int close = this.matchingBracket(open);
            Integer index = this.constantIndex(open + 1, close);
            if (index == null) {
               throw new GlslException("sampler array '" + name + "' is indexed with a non-constant expression outside a texture call");
            }

            this.checkIndex(samplerArray, index);
            this.text(samplerArray.elementName(index) + this.orientationArgument(name, samplerArray.elementName(index)));
            this.pos = close + 1;
            return;
         }

         ImageInfo imageArray = this.imageArrays.get(name);
         if (imageArray != null) {
            int open = this.skip(this.pos);
            if (!this.value(open).equals("[")) {
               throw new GlslException("image array '" + name + "' is used without an index");
            }

            int close = this.matchingBracket(open);
            Integer index = this.constantIndex(open + 1, close);
            if (index == null || index < 0 || index >= imageArray.arraySize) {
               throw new GlslException("image array '" + name + "' needs a constant in-range index outside image calls");
            }

            this.text(imageArray.elementName(index));
            this.pos = close + 1;
            return;
         }

         AtomicCounter counter = GlslTranslator.this.atomicCounters.get(name);
         if (counter != null && this.stageAtomicBindings.contains(counter.binding())) {
            int open = this.skip(this.pos);
            String element = Integer.toString(counter.offset() / 4);
            if (this.value(open).equals("[")) {
               int close = this.matchingBracket(open);
               element = element + " + (" + this.translateRange(open + 1, close) + ")";
               this.pos = close + 1;
            }

            this.text("vk_atomic_" + counter.binding() + "[" + element + "]");
            return;
         }

         if (this.blockInstances.contains(name)) {
            int dot = this.skip(this.pos);
            if (this.type(dot) == TokenType.DOT) {
               this.pos = this.skip(dot + 1);
               return;
            }
         }

         if (this.renames.contains(name)) {
            this.text("vk_" + name + this.orientationArgument(name, "vk_" + name));
            return;
         }

         String kind = SamplerEmulation.kind(name);
         if (kind != null) {
            int variable = this.skip(this.pos);
            if (this.orients(name) && this.samplerParameter(name, kind, variable)) {
               return;
            }

            if (this.type(variable) == TokenType.IDENTIFIER) {
               this.samplerKinds.put(this.value(variable), kind);
            }

            this.text(SamplerEmulation.glslType(name));
            return;
         }

         String imageKind = ImageEmulation.kind(name);
         if (imageKind != null) {
            int variable = this.skip(this.pos);
            if (this.type(variable) == TokenType.IDENTIFIER) {
               this.imageKinds.put(this.value(variable), imageKind);
            }

            this.text(ImageEmulation.nativeType(name));
            return;
         }

         if (this.value(this.skip(this.pos)).equals("(")) {
            if (ImageEmulation.FUNCTIONS.contains(name) && this.imageCall(name)) {
               return;
            }

            if (name.startsWith("atomicCounter") && this.atomicCall(name)) {
               return;
            }
         }

         String base = SamplerEmulation.base(name);
         if (base != null && this.value(this.skip(this.pos)).equals("(") && this.textureCall(name, base)) {
            return;
         }

         if (name.equals("ftransform") && this.stage == Stage.VERTEX && !this.definesFtransform()) {
            int open = this.skip(this.pos);
            int close = this.skip(open + 1);
            if (this.value(open).equals("(") && this.value(close).equals(")")) {
               this.legacyAttribute("gl_Vertex");
               this.legacyUniform(LegacyUniform.MVP);
               this.text("(vk_MVPMat * vk_Vertex)");
               this.pos = close + 1;
               return;
            }
         }

         if (!name.startsWith("gl_")) {
            this.text(name + this.orientationArgument(name, name));
            return;
         }

         if (name.equals("gl_Fog")) {
            int dot = this.skip(this.pos);
            int member = this.skip(dot + 1);
            LegacyUniform fog = this.type(dot) == TokenType.DOT ? LegacyUniform.fog(this.value(member)) : null;
            if (fog == null) {
               throw new GlslException("gl_Fog is only supported through its color, start, end, density and scale members");
            }

            this.legacyUniform(fog);
            this.text(fog.glslName);
            this.pos = member + 1;
            return;
         }

         if (name.equals("gl_FragData") && this.stage == Stage.FRAGMENT) {
            int open = this.skip(this.pos);
            int size = MAX_FRAG_DATA;
            if (this.value(open).equals("[")) {
               Integer index = this.constantIndex(open + 1, this.matchingBracket(open));
               size = index != null ? index + 1 : MAX_FRAG_DATA;
            }

            this.fragDataSize = Math.max(this.fragDataSize, Math.min(Math.max(size, 1), MAX_FRAG_DATA));
            this.text("vk_FragData");
            return;
         }

         if (this.stage == Stage.GEOMETRY && (name.equals("gl_PositionIn") || name.equals("gl_PointSizeIn"))) {
            int open = this.skip(this.pos);
            if (!this.value(open).equals("[")) {
               throw new GlslException(name + " must be indexed");
            }

            int close = this.matchingBracket(open);
            String index = this.translateRange(open + 1, close);
            this.text("gl_in[" + index + "]." + (name.equals("gl_PositionIn") ? "gl_Position" : "gl_PointSize"));
            this.pos = close + 1;
            return;
         }

         String replacement = this.builtinReplacement(name);
         this.text(replacement != null ? replacement : name);
      }

      private boolean orients(String samplerType) {
         return GlslTranslator.this.options.oriented() && SamplerOrientation.TYPES.contains(samplerType);
      }

      private boolean samplerParameter(String type, String kind, int variable) {
         boolean named = this.type(variable) == TokenType.IDENTIFIER;
         String after = this.value(named ? this.skip(variable + 1) : variable);
         if (!after.equals(",") && !after.equals(")")) {
            return false;
         }

         this.legacyUniform(LegacyUniform.ORIENTATION);
         String declaration = SamplerEmulation.glslType(type);
         if (named) {
            String parameter = this.value(variable);
            String printed = this.glslName(parameter);
            this.samplerKinds.put(parameter, kind);
            this.orientedSamplers.put(parameter, printed);
            this.text(declaration + " " + printed + ", bool " + SamplerOrientation.flag(printed));
            this.pos = variable + 1;
         } else {
            this.text(declaration + ", bool");
         }

         return true;
      }

      private String orientationArgument(String sampler, String printed) {
         if (!this.orientedSamplers.containsKey(sampler)) {
            return "";
         }

         int nesting = 0;
         for (int i = this.pos - 2; i > 0; i--) {
            TokenType type = this.type(i);
            if (type == TokenType.RIGHT_PARENTHESIS) {
               nesting++;
            } else if (type == TokenType.LEFT_PARENTHESIS && nesting-- == 0) {
               int function = i - 1;
               while (function > 0 && this.type(function) == TokenType.SPACING) {
                  function--;
               }

               boolean builtin = this.type(function) != TokenType.IDENTIFIER || SamplerEmulation.base(this.value(function)) != null
                  || this.value(function).startsWith("texture");
               return builtin ? "" : ", " + SamplerOrientation.flag(printed);
            } else if (type == TokenType.SEMICOLON) {
               break;
            }
         }

         return "";
      }

      private Integer constantIndex(int from, int to) {
         try {
            return (int)this.directives.evaluateStrict(this.join(from, to));
         } catch (GlslException e) {
            return null;
         }
      }

      private void checkIndex(SamplerInfo sampler, int index) {
         if (index < 0 || index >= sampler.arraySize) {
            throw new GlslException("sampler array '" + sampler.name + "' index " + index + " is out of range");
         }
      }

      private List<int[]> arguments(int open, int close) {
         List<int[]> ranges = new ArrayList<>();
         int start = open + 1;
         int nesting = 0;
         for (int i = open + 1; i < close; i++) {
            TokenType type = this.type(i);
            String value = this.value(i);
            if (type == TokenType.LEFT_PARENTHESIS || type == TokenType.LEFT_BRACE || value.equals("[")) {
               nesting++;
            } else if (type == TokenType.RIGHT_PARENTHESIS || type == TokenType.RIGHT_BRACE || value.equals("]")) {
               nesting--;
            } else if (nesting == 0 && type == TokenType.COMMA) {
               ranges.add(new int[]{start, i});
               start = i + 1;
            }
         }

         if (start < close || !ranges.isEmpty()) {
            ranges.add(new int[]{start, close});
         }

         return ranges;
      }

      private boolean atomicCall(String function) {
         boolean known = function.equals("atomicCounterIncrement") || function.equals("atomicCounterDecrement") || function.equals("atomicCounter")
            || function.equals("atomicCounterSubtract") || ATOMIC_COUNTER_FUNCTIONS.containsKey(function);
         if (!known) {
            return false;
         }

         int open = this.skip(this.pos);
         int close = this.matching(open);
         List<int[]> args = this.arguments(open, close);
         if (args.isEmpty()) {
            return false;
         }

         String counter = this.translateRange(args.get(0)[0], args.get(0)[1]).trim();
         StringBuilder rest = new StringBuilder();
         for (int i = 1; i < args.size(); i++) {
            rest.append(", ").append(this.translateRange(args.get(i)[0], args.get(i)[1]).trim());
         }

         String result = switch (function) {
            case "atomicCounterIncrement" -> "atomicAdd(" + counter + ", 1u)";
            case "atomicCounterDecrement" -> "(atomicAdd(" + counter + ", 0xFFFFFFFFu) - 1u)";
            case "atomicCounter" -> "(" + counter + ")";
            case "atomicCounterSubtract" -> "atomicAdd(" + counter + ", 0u - (" + rest.substring(2) + "))";
            default -> ATOMIC_COUNTER_FUNCTIONS.get(function) + "(" + counter + rest + ")";
         };
         this.text(result);
         this.pos = close + 1;
         return true;
      }

      private boolean imageCall(String function) {
         int open = this.skip(this.pos);
         int close = this.matching(open);
         List<int[]> args = this.arguments(open, close);
         if (args.isEmpty()) {
            return false;
         }

         int first = this.skip(args.get(0)[0]);
         if (this.type(first) != TokenType.IDENTIFIER) {
            return false;
         }

         String image = this.value(first);
         int after = this.skip(first + 1);
         int indexOpen = -1;
         int indexClose = -1;
         if (this.value(after).equals("[")) {
            indexOpen = after;
            indexClose = this.matchingBracket(after);
            after = this.skip(indexClose + 1);
         }

         if (after != args.get(0)[1] && this.skip(after) != args.get(0)[1]) {
            return false;
         }

         ImageInfo array = this.imageArrays.get(image);
         String kind = array != null ? array.kind : this.imageKinds.getOrDefault(image, "2d");
         this.usedImageKinds.add(kind);
         List<String> rest = new ArrayList<>();
         for (int i = 1; i < args.size(); i++) {
            rest.add(this.translateRange(args.get(i)[0], args.get(i)[1]).trim());
         }

         java.util.function.Function<String, String> call = target -> {
            if (kind.equals("2d")) {
               return function + "(" + target + (rest.isEmpty() ? "" : ", " + String.join(", ", rest)) + ")";
            }

            if (function.equals("imageSize")) {
               return ImageEmulation.size(kind, target);
            }

            if (function.equals("imageSamples")) {
               return "1";
            }

            List<String> converted = new ArrayList<>(rest);
            if (!converted.isEmpty()) {
               converted.set(0, ImageEmulation.coordinate(kind, converted.get(0), target));
               if (ImageEmulation.multisampled(kind) && converted.size() > 1) {
                  converted.remove(1);
               }
            }

            return function + "(" + target + (converted.isEmpty() ? "" : ", " + String.join(", ", converted)) + ")";
         };

         if (array == null) {
            if (indexOpen >= 0) {
               return false;
            }

            this.text(call.apply(this.translateRange(first, first + 1)));
         } else {
            if (indexOpen < 0) {
               throw new GlslException("image array '" + image + "' is used without an index");
            }

            Integer constant = this.constantIndex(indexOpen + 1, indexClose);
            if (constant != null) {
               if (constant < 0 || constant >= array.arraySize) {
                  throw new GlslException("image array '" + image + "' index " + constant + " is out of range");
               }
               this.text(call.apply(array.elementName(constant)));
            } else if (function.equals("imageStore")) {
               String index = this.translateRange(indexOpen + 1, indexClose);
               StringBuilder chain = new StringBuilder("switch (" + index + ") {");
               for (int i = 0; i < array.arraySize; i++) {
                  chain.append(i == array.arraySize - 1 ? " default: " : " case " + i + ": ").append(call.apply(array.elementName(i))).append("; break;");
               }
               this.text(chain.append(" }").toString());
            } else {
               String index = this.translateRange(indexOpen + 1, indexClose);
               StringBuilder chain = new StringBuilder("(");
               for (int i = 0; i < array.arraySize - 1; i++) {
                  chain.append("(").append(index).append(") == ").append(i).append(" ? ").append(call.apply(array.elementName(i))).append(" : ");
               }
               this.text(chain.append(call.apply(array.elementName(array.arraySize - 1))).append(")").toString());
            }
         }

         this.pos = close + 1;
         if (function.equals("imageStore") && array != null && this.constantIndex(indexOpen + 1, indexClose) == null) {
            int semicolon = this.skip(this.pos);
            if (this.type(semicolon) == TokenType.SEMICOLON) {
               this.pos = semicolon + 1;
            }
         }

         return true;
      }

      private boolean textureCall(String function, String base) {
         int open = this.skip(this.pos);
         int close = this.matching(open);
         int comma = close;
         int nesting = 0;
         for (int i = open + 1; i < close; i++) {
            TokenType type = this.type(i);
            String value = this.value(i);
            if (type == TokenType.LEFT_PARENTHESIS || type == TokenType.LEFT_BRACE || value.equals("[")) {
               nesting++;
            } else if (type == TokenType.RIGHT_PARENTHESIS || type == TokenType.RIGHT_BRACE || value.equals("]")) {
               nesting--;
            } else if (nesting == 0 && type == TokenType.COMMA) {
               comma = i;
               break;
            }
         }

         int first = this.skip(open + 1);
         if (this.type(first) != TokenType.IDENTIFIER) {
            return false;
         }

         String sampler = this.value(first);
         int after = this.skip(first + 1);
         int indexOpen = -1;
         int indexClose = -1;
         if (this.value(after).equals("[")) {
            indexOpen = after;
            indexClose = this.matchingBracket(after);
            after = this.skip(indexClose + 1);
         }

         if (after != comma) {
            return false;
         }

         SamplerInfo array = this.samplerArrays.get(sampler);
         String kind = array != null ? array.kind : this.samplerKinds.getOrDefault(sampler, "2d");
         String helper = SamplerEmulation.helper(kind, base, sampler);
         this.usedKinds.add(kind);
         boolean wrap = SamplerEmulation.returnsShadowVector(function) && !SamplerEmulation.NATIVE.contains(kind);
         List<String> arguments = this.orientedSamplers.containsKey(sampler) ? this.callArguments(comma, close) : null;
         String rest = arguments == null ? this.translateRange(comma, close) : null;
         String prefix = (wrap ? "vec4(" : "") + helper + "(";
         String suffix = rest + ")" + (wrap ? ")" : "");
         if (array == null) {
            if (indexOpen >= 0) {
               return false;
            }

            if (arguments != null) {
               this.text((wrap ? "vec4(" : "") + SamplerOrientation.call(helper, base, kind, this.orientedSamplers.get(sampler), arguments) + (wrap ? ")" : ""));
            } else {
               this.text(prefix + this.translateRange(first, comma) + suffix);
            }
         } else if (arguments != null) {
            if (indexOpen < 0) {
               throw new GlslException("sampler array '" + sampler + "' is used without an index");
            }

            this.text((wrap ? "vec4(" : "") + this.orientedElement(array, indexOpen, indexClose, helper, base, arguments) + (wrap ? ")" : ""));
         } else {
            if (indexOpen < 0) {
               throw new GlslException("sampler array '" + sampler + "' is used without an index");
            }

            Integer constant = this.constantIndex(indexOpen + 1, indexClose);
            if (constant != null) {
               this.checkIndex(array, constant);
               this.text(prefix + array.elementName(constant) + suffix);
            } else {
               String index = this.translateRange(indexOpen + 1, indexClose);
               StringBuilder chain = new StringBuilder("(");
               for (int i = 0; i < array.arraySize - 1; i++) {
                  chain.append("(").append(index).append(") == ").append(i).append(" ? ").append(prefix).append(array.elementName(i)).append(suffix).append(" : ");
               }

               chain.append(prefix).append(array.elementName(array.arraySize - 1)).append(suffix).append(")");
               this.text(chain.toString());
            }
         }

         this.pos = close + 1;
         return true;
      }

      private String orientedElement(SamplerInfo array, int indexOpen, int indexClose, String helper, String base, List<String> arguments) {
         Integer constant = this.constantIndex(indexOpen + 1, indexClose);
         if (constant != null) {
            this.checkIndex(array, constant);
            return SamplerOrientation.call(helper, base, array.kind, array.elementName(constant), arguments);
         }

         String index = this.translateRange(indexOpen + 1, indexClose);
         StringBuilder chain = new StringBuilder("(");
         for (int i = 0; i < array.arraySize - 1; i++) {
            chain.append("(").append(index).append(") == ").append(i).append(" ? ")
               .append(SamplerOrientation.call(helper, base, array.kind, array.elementName(i), arguments)).append(" : ");
         }

         return chain.append(SamplerOrientation.call(helper, base, array.kind, array.elementName(array.arraySize - 1), arguments)).append(")").toString();
      }

      private List<String> callArguments(int comma, int close) {
         List<String> arguments = new ArrayList<>();
         int nesting = 0;
         int start = comma + 1;
         for (int i = start; i <= close && comma < close; i++) {
            TokenType type = this.type(i);
            String value = this.value(i);
            if (i == close || nesting == 0 && type == TokenType.COMMA) {
               arguments.add(this.translateRange(start, i).strip());
               start = i + 1;
            } else if (type == TokenType.LEFT_PARENTHESIS || type == TokenType.LEFT_BRACE || value.equals("[")) {
               nesting++;
            } else if (type == TokenType.RIGHT_PARENTHESIS || type == TokenType.RIGHT_BRACE || value.equals("]")) {
               nesting--;
            }
         }

         return arguments;
      }

      private String builtinReplacement(String name) {
         switch (name) {
            case "gl_VertexID":
               GlslTranslator.this.vertexIdUsed = true;
               return "gl_VertexIndex";
            case "gl_InstanceID":
               return "gl_InstanceIndex";
            case "gl_FragCoord":
               if (this.stage == Stage.FRAGMENT && GlslTranslator.this.options.oriented()) {
                  this.legacyUniform(LegacyUniform.ORIENTATION);
                  return "vk_orientFragCoord(gl_FragCoord)";
               }
               return null;
            case "gl_VerticesIn":
               return this.stage == Stage.GEOMETRY ? "gl_in.length()" : null;
            case "gl_FragColor":
               if (this.stage == Stage.FRAGMENT) {
                  this.usesFragColor = true;
                  return "vk_FragColor";
               }
               return null;
            case "gl_FragData":
               if (this.stage == Stage.FRAGMENT) {
                  this.fragDataSize = MAX_FRAG_DATA;
                  return "vk_FragData";
               }
               return null;
         }

         String constant = FixedFunction.CONSTANTS.get(name);
         if (constant != null) {
            return constant;
         }

         String state = FixedFunction.STATE.get(name);
         if (state != null) {
            this.fixedFunction = true;
            this.legacyUniform(LegacyUniform.LIGHT0_DIRECTION);
            this.legacyUniform(LegacyUniform.LIGHT1_DIRECTION);
            return state;
         }

         LegacyUniform matrix = LegacyUniform.matrix(name);
         if (matrix != null) {
            this.legacyUniform(matrix);
            return matrix.glslName;
         }

         if (this.stage == Stage.VERTEX) {
            String[] attribute = LEGACY_ATTRIBUTES.get(name);
            if (attribute != null) {
               this.legacyAttribute(name);
               return attribute[0];
            }
         }

         if (this.stage != Stage.FRAGMENT) {
            String[] varying = LEGACY_OUTPUTS.get(name);
            if (varying != null) {
               this.legacyVarying(this.output, false, varying);
               return varying[0];
            }

            String dummy = DUMMIES.get(name);
            if (dummy != null) {
               this.dummies.add(dummy);
               return dummy.substring(dummy.indexOf(' ') + 1);
            }
         }

         if (this.stage == Stage.GEOMETRY) {
            String[] varying = LEGACY_GEOMETRY_INPUTS.get(name);
            if (varying != null) {
               Varying registered = this.legacyVarying(this.input, true, varying);
               String alias = "vk_in_" + varying[0].substring(3);
               this.aliases.put(registered, alias);
               return alias;
            }
         }

         if (this.stage == Stage.FRAGMENT) {
            String[] varying = LEGACY_FRAGMENT_INPUTS.get(name);
            if (varying != null) {
               this.legacyVarying(this.input, true, varying);
               return varying[0];
            }
         }

         return null;
      }

      private void legacyUniform(LegacyUniform uniform) {
         this.stageLegacy.add(uniform);
         GlslTranslator.this.legacyUniforms.add(uniform);
      }

      private void legacyAttribute(String glName) {
         if (this.legacyAttributes.add(glName)) {
            String[] attribute = LEGACY_ATTRIBUTES.get(glName);
            this.inputs.add(new VertexInput(attribute[0], attribute[0], attribute[1], 0, -1, attribute[2], Integer.parseInt(attribute[3]), true));
         }
      }

      private Varying legacyVarying(Interface iface, boolean consumerSide, String[] varying) {
         int arraySize = Integer.parseInt(varying[2]);
         Varying registered = iface.register(varying[0], varying[1], arraySize, slots(varying[1], arraySize), -1, null, consumerSide, List.of());
         if (consumerSide && !this.consumed.contains(registered)) {
            this.consumed.add(registered);
         }

         return registered;
      }

      Map<VertexInput, Integer> resolveInputs(InputLayout layout) {
         boolean named = layout != null && !layout.raw();
         List<String> names = named ? layout.names() : List.of();
         Map<VertexInput, Integer> locations = new LinkedHashMap<>();
         Set<Integer> used = new HashSet<>();
         for (VertexInput input : this.inputs) {
            Integer location = null;
            if (input.explicitLocation >= 0) {
               location = input.explicitLocation;
            } else if (!input.legacy && GlslTranslator.this.boundAttributes.containsKey(input.name)) {
               location = GlslTranslator.this.boundAttributes.get(input.name);
            } else if (input.legacy) {
               location = named ? (input.element.isEmpty() ? -1 : names.indexOf(input.element))
                  : GlslTranslator.this.options.legacyLocations().getOrDefault(input.name, input.rawLocation);
            } else if (named && names.contains(input.name)) {
               location = names.indexOf(input.name);
            } else if (named && ELEMENT_NAMES.contains(input.name)) {
               location = -1;
            }

            if (location != null) {
               locations.put(input, location);
               if (location >= 0) {
                  for (int i = 0; i < slots(input.type, input.arraySize); i++) {
                     used.add(location + i);
                  }
               }
            }
         }

         int next = 0;
         for (VertexInput input : this.inputs) {
            if (locations.containsKey(input)) {
               continue;
            }

            int slots = slots(input.type, input.arraySize);
            while (!free(used, next, slots)) {
               next++;
            }

            locations.put(input, next);
            for (int i = 0; i < slots; i++) {
               used.add(next + i);
            }

            next += slots;
         }

         return locations;
      }

      private boolean provided(InputLayout layout, int location, VertexInput input) {
         for (int i = 0; i < slots(input.type, input.arraySize); i++) {
            if (!layout.provides(location + i)) {
               return false;
            }
         }

         return true;
      }

      private boolean adapted(InputLayout layout, int location, VertexInput input) {
         if (input.arraySize > 0 || input.type.startsWith("mat")) {
            return false;
         }

         String provided = layout.kinds()[location];
         String declared = kindOf(input.type);
         return provided != null && !declared.equals(provided) && !declared.equals("b");
      }

      private void emitInput(StringBuilder sb, VertexInput input, InputLayout layout) {
         int location = this.resolveInputs(layout).get(input);
         String array = input.arraySize > 0 ? "[" + input.arraySize + "]" : "";
         boolean available = layout == null ? location >= 0 : location >= 0 && this.provided(layout, location, input);
         if (!available) {
            sb.append(input.type).append(' ').append(input.glslName).append(array);
            if (input.arraySize == 0) {
               sb.append(" = ").append(defaultValue(input.type));
            }
            sb.append(";\n");
            return;
         }

         if (layout != null && this.adapted(layout, location, input)) {
            sb.append("layout(location = ").append(location).append(") in ").append(vectorType(layout.kinds()[location], componentsOf(input.type)))
               .append(" vk_in_").append(input.glslName).append(";\n");
            sb.append(input.type).append(' ').append(input.glslName).append(";\n");
            return;
         }

         sb.append("layout(location = ").append(location).append(") in ").append(input.type).append(' ').append(input.glslName).append(array).append(";\n");
      }

      private void emitMainEntry(StringBuilder sb, InputLayout layout) {
         if (this.fixedFunction) {
            sb.append(" vk_initFixedFunction();");
         }

         if (this.stage != Stage.VERTEX || layout == null) {
            return;
         }

         Map<VertexInput, Integer> locations = this.resolveInputs(layout);
         for (VertexInput input : this.inputs) {
            int location = locations.get(input);
            if (location >= 0 && this.provided(layout, location, input) && this.adapted(layout, location, input)) {
               sb.append(' ').append(input.glslName).append(" = ").append(input.type).append("(vk_in_").append(input.glslName).append(");");
            }
         }
      }

      private void emitCombinedBlock(StringBuilder sb) {
         if (this.stageUniforms.isEmpty() && this.stageLegacy.isEmpty()) {
            return;
         }

         Map<Integer, String> members = new java.util.TreeMap<>();
         for (UniformInfo uniform : this.stageUniforms) {
            members.put(uniform.offset, uniform.declaration());
         }

         for (LegacyUniform uniform : this.stageLegacy) {
            members.put(GlslTranslator.this.legacyOffset(uniform), "layout(offset = " + GlslTranslator.this.legacyOffset(uniform) + ") " + uniform.declaration() + ";");
         }

         sb.append("layout(std140, binding = 0) uniform vk_Uniforms {\n");
         for (String member : members.values()) {
            sb.append("   ").append(member).append('\n');
         }

         sb.append("};\n");
      }

      private void emitUniformBlock(StringBuilder sb) {
         List<UniformInfo> sorted = new ArrayList<>(this.stageUniforms);
         sorted.sort((a, b) -> Integer.compare(a.offset, b.offset));
         sb.append("layout(std140, binding = ").append(GlslTranslator.this.uniformBinding).append(") uniform vk_Uniforms {\n");
         for (UniformInfo uniform : sorted) {
            sb.append("   ").append(uniform.declaration()).append('\n');
         }

         sb.append("};\n");
      }

      String emit(InputLayout layout) {
         StringBuilder sb = new StringBuilder("#version 450\n");
         for (ImageInfo image : GlslTranslator.this.images.values()) {
            if (image.needsFormatlessRead()) {
               sb.append("#extension GL_EXT_shader_image_load_formatted : require\n");
               break;
            }
         }

         if (this.stage == Stage.GEOMETRY) {
            if (!GEOMETRY_INPUT_LAYOUT.matcher(this.source).find()) {
               sb.append("layout(triangles) in;\n");
            }

            if (!GEOMETRY_OUTPUT_LAYOUT.matcher(this.source).find()) {
               sb.append("layout(triangle_strip, max_vertices = 32) out;\n");
            }
         }

         for (Map.Entry<String, String> entry : MACRO_FUNCTIONS.entrySet()) {
            if (this.identifiers.contains(entry.getKey())) {
               sb.append("#define ").append(entry.getKey()).append(' ').append(entry.getValue()).append('\n');
            }
         }

         if (GlslTranslator.this.options.combinedBlock()) {
            this.emitCombinedBlock(sb);
         } else if (!this.stageLegacy.isEmpty()) {
            List<LegacyUniform> sorted = new ArrayList<>(this.stageLegacy);
            sorted.sort((a, b) -> Integer.compare(GlslTranslator.this.legacyOffset(a), GlslTranslator.this.legacyOffset(b)));
            sb.append("layout(std140, binding = ").append(GlslTranslator.this.legacyBinding).append(") uniform vk_Legacy {\n");
            for (LegacyUniform uniform : sorted) {
               sb.append("   layout(offset = ").append(GlslTranslator.this.legacyOffset(uniform)).append(") ").append(uniform.declaration()).append(";\n");
            }

            sb.append("};\n");
         }

         if (this.stageLegacy.contains(LegacyUniform.ORIENTATION)) {
            for (Map.Entry<String, String> entry : this.orientedSamplers.entrySet()) {
               SamplerInfo sampler = GlslTranslator.this.samplers.get(entry.getKey());
               for (int i = 0; sampler != null && i < Math.max(1, sampler.arraySize); i++) {
                  int bit = sampler.binding - GlslTranslator.this.firstSamplerBinding + i;
                  sb.append("#define ").append(SamplerOrientation.flag(sampler.elementName(i))).append(' ')
                     .append(bit < 32 ? "((vk_Orientation.x >> " + bit + " & 1u) != 0u)" : "false").append('\n');
               }
            }

            sb.append(SamplerOrientation.CODE);
         }

         for (int binding : this.stageAtomicBindings) {
            BufferBlock block = GlslTranslator.this.atomicBlocks.get(binding);
            sb.append("layout(std430, binding = ").append(block.binding).append(") buffer vk_AtomicCounters").append(binding)
               .append(" { uint vk_atomic_").append(binding).append("[]; };\n");
         }

         if (this.fixedFunction) {
            sb.append(FixedFunction.DECLARATIONS);
         }

         for (String kind : this.usedKinds) {
            sb.append(SamplerEmulation.code(kind));
         }

         if (this.stage == Stage.VERTEX) {
            for (VertexInput input : this.inputs) {
               if (input.legacy) {
                  this.emitInput(sb, input, layout);
               }
            }
         }

         if (this.input != null) {
            for (Varying varying : this.consumed) {
               if (!this.declaredInPlace.contains(varying)) {
                  sb.append(varying.declaration("in", varying.consumerQualifiers, null, this.stage == Stage.GEOMETRY, this.aliases.getOrDefault(varying, varying.key)));
               }
            }
         }

         if (this.output != null) {
            for (Varying varying : this.output.varyings.values()) {
               if (!this.declaredInPlace.contains(varying)) {
                  sb.append(varying.declaration("out", varying.consumerQualifiers, null, false));
               }
            }
         }

         for (String dummy : this.dummies) {
            sb.append(dummy).append(";\n");
         }

         if (this.stage == Stage.FRAGMENT) {
            this.assignOutputs();
            if (this.usesFragColor) {
               sb.append("layout(location = 0) out vec4 vk_FragColor;\n");
            }

            if (this.fragDataSize > 0) {
               sb.append("layout(location = 0) out vec4 vk_FragData[").append(this.fragDataSize).append("];\n");
            }
         }

         sb.append("#line 1\n");
         for (Object piece : this.pieces) {
            if (piece instanceof Piece slot) {
               slot.emit(sb, layout);
            } else {
               sb.append((CharSequence)piece);
            }
         }

         return sb.toString();
      }

      private void assignOutputs() {
         Set<Integer> used = new HashSet<>();
         for (FragOutput output : this.outputs) {
            if (output.explicitLocation >= 0) {
               output.location = output.explicitLocation;
               used.add(output.location);
            }
         }

         int next = 0;
         for (FragOutput output : this.outputs) {
            if (output.explicitLocation < 0) {
               while (used.contains(next)) {
                  next++;
               }
               output.location = next;
               used.add(next);
               next += Math.max(1, output.arraySize);
            }
         }

         if (!this.outputs.isEmpty() && (this.usesFragColor || this.fragDataSize > 0)) {
            throw new GlslException("fragment shader writes both user outputs and gl_FragColor/gl_FragData");
         }

         if (this.usesFragColor && this.fragDataSize > 0) {
            throw new GlslException("fragment shader writes both gl_FragColor and gl_FragData");
         }
      }

      private int arraySize(int from, int to, String name) {
         String expression = this.join(from, to).trim();
         if (expression.isEmpty()) {
            throw new GlslException("'" + name + "' is an unsized array");
         }

         long value;
         try {
            value = this.directives.evaluateStrict(expression);
         } catch (GlslException e) {
            throw new GlslException("'" + name + "' has an array size '" + expression + "' that is not a constant the converter can evaluate");
         }

         if (value <= 0 || value > 4096) {
            throw new GlslException("'" + name + "' has an invalid array size " + value);
         }

         return (int)value;
      }

      private void trimLine() {
         int i = this.pos;
         while (this.type(i) == TokenType.SPACING && !this.value(i).contains("\n")) {
            i++;
         }

         if (this.type(i) == TokenType.SPACING) {
            String value = this.value(i);
            this.text(value.substring(0, value.indexOf('\n') + 1));
            String rest = value.substring(value.indexOf('\n') + 1);
            if (!rest.isEmpty()) {
               this.text(rest);
            }
            this.pos = i + 1;
         } else if (this.type(i) == TokenType.COMMENT && this.value(i).startsWith("//")) {
            this.text("\n");
            this.pos = i + 1;
         } else {
            this.text("\n");
         }
      }

      private void text(String text) {
         if (!this.pieces.isEmpty() && this.pieces.get(this.pieces.size() - 1) instanceof StringBuilder builder) {
            builder.append(text);
         } else {
            this.pieces.add(new StringBuilder(text));
         }
      }

      private TokenType type(int index) {
         return this.tokens.get(Math.min(index, this.tokens.size() - 1)).type;
      }

      private String value(int index) {
         String value = this.tokens.get(Math.min(Math.max(index, 0), this.tokens.size() - 1)).value;
         return value == null ? "" : value;
      }

      private int skip(int index) {
         while (index < this.tokens.size() - 1 && (this.type(index) == TokenType.SPACING || this.type(index) == TokenType.COMMENT)) {
            index++;
         }

         return index;
      }

      private int skipInline(int index, int end) {
         while (index < end && this.type(index) == TokenType.SPACING) {
            index++;
         }

         return index;
      }

      private int next(int index) {
         return this.skip(index + 1);
      }

      private int previous(int index) {
         int i = index - 1;
         while (i >= 0 && (this.type(i) == TokenType.SPACING || this.type(i) == TokenType.COMMENT)) {
            i--;
         }

         return i;
      }

      private int skipPrecision(int index) {
         while (this.type(index) == TokenType.IDENTIFIER && PRECISION.contains(this.value(index))) {
            index = this.next(index);
         }

         return index;
      }

      private boolean atLineStart(int index) {
         int i = index - 1;
         while (i >= 0) {
            Token token = this.tokens.get(i);
            if (token.value != null && token.value.contains("\n")) {
               return true;
            }

            if (token.type != TokenType.SPACING) {
               return false;
            }

            i--;
         }

         return true;
      }

      private int lineEnd(int start) {
         int i = start + 1;
         while (this.type(i) != TokenType.EOF) {
            Token token = this.tokens.get(i);
            if (token.value.contains("\n")) {
               if (token.type == TokenType.SPACING && i > 0 && this.value(i - 1).equals("\\")) {
                  i++;
                  continue;
               }

               if (token.type == TokenType.COMMENT && token.value.startsWith("/*")) {
                  i++;
                  continue;
               }

               return token.type == TokenType.COMMENT ? i + 1 : i;
            }

            i++;
         }

         return i;
      }

      private int matching(int open) {
         TokenType openType = this.type(open);
         TokenType closeType = openType == TokenType.LEFT_BRACE ? TokenType.RIGHT_BRACE : TokenType.RIGHT_PARENTHESIS;
         int nesting = 0;
         for (int i = open; i < this.tokens.size(); i++) {
            TokenType type = this.type(i);
            if (type == openType) {
               nesting++;
            } else if (type == closeType && --nesting == 0) {
               return i;
            } else if (type == TokenType.EOF) {
               break;
            }
         }

         throw new GlslException("unbalanced '" + this.value(open) + "'");
      }

      private int matchingBracket(int open) {
         int nesting = 0;
         for (int i = open; i < this.tokens.size(); i++) {
            String value = this.value(i);
            if (value.equals("[")) {
               nesting++;
            } else if (value.equals("]") && --nesting == 0) {
               return i;
            } else if (this.type(i) == TokenType.EOF) {
               break;
            }
         }

         throw new GlslException("unbalanced '['");
      }

      private String join(int from, int to) {
         StringBuilder sb = new StringBuilder();
         for (int i = from; i < to; i++) {
            if (this.type(i) != TokenType.COMMENT) {
               sb.append(this.value(i));
            }
         }

         return sb.toString();
      }
   }

   static int blockSize(List<String[]> members, boolean std430) {
      int offset = 0;
      int alignment = 16;
      for (String[] member : members) {
         int arraySize = Integer.parseInt(member[2]);
         Std140 base = Std140.base(member[0]);
         if (base == null) {
            throw new GlslException("block member type " + member[0] + " has no known layout");
         }

         int align = arraySize > 0 && !std430 ? 16 : base.align();
         int stride = arraySize > 0 ? (std430 ? Std140.roundUp(base.size(), base.align()) : Std140.roundUp(base.size(), 16)) : base.size();
         offset = Std140.roundUp(offset, align);
         offset += arraySize > 0 ? stride * arraySize : base.size();
         alignment = Math.max(alignment, align);
      }

      return Std140.roundUp(offset, std430 ? 4 : 16);
   }

   public static double[] constant(String type, List<String> tokens) {
      Std140 layout = Std140.base(type);
      if (layout == null || tokens.isEmpty()) {
         return null;
      }

      int components = layout.components();
      List<Double> values = new ArrayList<>();
      int i = 0;
      if (tokens.get(0).equals(type)) {
         if (tokens.size() < 3 || !tokens.get(1).equals("(") || !tokens.get(tokens.size() - 1).equals(")")) {
            return null;
         }

         i = 2;
         tokens = tokens.subList(0, tokens.size() - 1);
      }

      boolean negative = false;
      for (; i < tokens.size(); i++) {
         String token = tokens.get(i);
         switch (token) {
            case "-" -> negative = !negative;
            case "+", "," -> {
            }
            case "true" -> values.add(1.0);
            case "false" -> values.add(0.0);
            default -> {
               try {
                  String number = token.replaceAll("[fFuUlL]+$", "");
                  double value = number.startsWith("0x") || number.startsWith("0X") ? Long.parseLong(number.substring(2), 16) : Double.parseDouble(number);
                  values.add(negative ? -value : value);
                  negative = false;
               } catch (NumberFormatException e) {
                  return null;
               }
            }
         }
      }

      double[] out = new double[components];
      if (values.size() == 1 && components > 1) {
         if (layout.isMatrix()) {
            for (int c = 0; c < Math.min(layout.columns(), layout.rows()); c++) {
               out[c * layout.rows() + c] = values.get(0);
            }
         } else {
            Arrays.fill(out, values.get(0));
         }
         return out;
      }

      if (values.size() != components) {
         return null;
      }

      for (int c = 0; c < components; c++) {
         out[c] = values.get(c);
      }

      return out;
   }
}
