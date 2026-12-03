package net.vulkanmod.gl.shader;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class SamplerEmulation {
   static final Map<String, String> KINDS = new HashMap<>();
   private static final Map<String, String> TYPES = new HashMap<>();

   static {
      for (String prefix : new String[]{"", "i", "u"}) {
         for (String dim : new String[]{"1D", "2D", "3D", "Cube", "1DArray", "2DArray", "CubeArray", "Buffer", "2DMS", "2DMSArray"}) {
            String type = prefix + "sampler" + dim;
            KINDS.put(type, "2d");
            TYPES.put(type, type);
         }
      }

      emulated("sampler2DShadow", "shadow", "sampler2D");
      emulated("sampler2DRect", "rect", "sampler2D");
      emulated("sampler2DRectShadow", "rectshadow", "sampler2D");
      emulated("samplerCubeShadow", "cubeshadow", "samplerCube");
      emulated("sampler2DArrayShadow", "arrayshadow", "sampler2DArray");
      emulated("sampler1DShadow", "1dshadow", "sampler1D");
      emulated("sampler1DArrayShadow", "1darrayshadow", "sampler1DArray");
      emulated("samplerCubeArrayShadow", "cubearrayshadow", "samplerCubeArray");
   }

   private static void emulated(String type, String kind, String nativeType) {
      KINDS.put(type, kind);
      TYPES.put(type, nativeType);
   }

   static String glslType(String type) {
      return TYPES.getOrDefault(type, "sampler2D");
   }

   static final Set<String> NATIVE = Set.of("2d");

   private static final Pattern DEFINITION = Pattern.compile("\\bvk_(\\w+?)_(texture\\w*|texelFetch\\w*)\\s*\\(");
   private static final Map<String, String> CODE = new HashMap<>();
   private static final Map<String, Set<String>> FUNCTIONS = new HashMap<>();
   private static final Map<String, String> BASES = new HashMap<>();

   static {
      for (String name : new String[]{"texture", "textureLod", "textureProj", "textureProjLod", "textureGrad", "textureOffset",
         "textureLodOffset", "textureProjOffset", "textureGather", "texelFetch", "texelFetchOffset", "textureSize", "textureQueryLod",
         "textureQueryLevels", "textureGradOffset", "textureProjGrad"}) {
         BASES.put(name, name);
      }

      for (String name : new String[]{"texture1D", "texture2D", "texture3D", "textureCube", "texture2DRect", "texture1DArray",
         "texture2DArray", "shadow1D", "shadow2D", "shadow2DRect", "shadow1DArray", "shadow2DArray", "shadowCube"}) {
         BASES.put(name, "texture");
      }

      for (String name : new String[]{"texture1DLod", "texture2DLod", "texture3DLod", "textureCubeLod", "texture2DLodEXT",
         "textureCubeLodEXT", "texture1DArrayLod", "texture2DArrayLod", "shadow1DLod", "shadow2DLod", "shadow1DArrayLod"}) {
         BASES.put(name, "textureLod");
      }

      for (String name : new String[]{"texture1DProj", "texture2DProj", "texture3DProj", "texture2DRectProj", "shadow1DProj",
         "shadow2DProj", "shadow2DRectProj"}) {
         BASES.put(name, "textureProj");
      }

      for (String name : new String[]{"texture1DProjLod", "texture2DProjLod", "texture3DProjLod", "texture2DProjLodEXT",
         "shadow1DProjLod", "shadow2DProjLod"}) {
         BASES.put(name, "textureProjLod");
      }

      for (String name : new String[]{"texture2DGrad", "texture2DGradARB", "texture2DGradEXT", "textureCubeGrad",
         "textureCubeGradARB", "textureCubeGradEXT", "texture3DGrad", "texture3DGradARB", "texture1DGradARB", "texture2DRectGradARB"}) {
         BASES.put(name, "textureGrad");
      }

      define("shadow", """
         float vk_shadow_texture(sampler2D s, vec3 c) { return c.z <= texture(s, c.xy).r ? 1.0 : 0.0; }
         float vk_shadow_texture(sampler2D s, vec3 c, float b) { return c.z <= texture(s, c.xy, b).r ? 1.0 : 0.0; }
         float vk_shadow_textureLod(sampler2D s, vec3 c, float l) { return c.z <= textureLod(s, c.xy, l).r ? 1.0 : 0.0; }
         float vk_shadow_textureProj(sampler2D s, vec4 c) { return vk_shadow_texture(s, c.xyz / c.w); }
         float vk_shadow_textureProj(sampler2D s, vec4 c, float b) { return vk_shadow_texture(s, c.xyz / c.w, b); }
         float vk_shadow_textureProjLod(sampler2D s, vec4 c, float l) { return vk_shadow_textureLod(s, c.xyz / c.w, l); }
         float vk_shadow_textureOffset(sampler2D s, vec3 c, ivec2 o) { return vk_shadow_texture(s, vec3(c.xy + vec2(o) / vec2(textureSize(s, 0)), c.z)); }
         float vk_shadow_textureLodOffset(sampler2D s, vec3 c, float l, ivec2 o) { return vk_shadow_textureLod(s, vec3(c.xy + vec2(o) / vec2(textureSize(s, 0)), c.z), l); }
         float vk_shadow_textureGrad(sampler2D s, vec3 c, vec2 dx, vec2 dy) { return c.z <= textureGrad(s, c.xy, dx, dy).r ? 1.0 : 0.0; }
         vec4 vk_shadow_textureGather(sampler2D s, vec2 c, float r) { return vec4(lessThanEqual(vec4(r), textureGather(s, c))); }
         ivec2 vk_shadow_textureSize(sampler2D s, int l) { return textureSize(s, l); }
         """);
      define("rect", """
         vec2 vk_rect_scale(sampler2D s) { return vec2(textureSize(s, 0)); }
         vec4 vk_rect_texture(sampler2D s, vec2 c) { return texture(s, c / vk_rect_scale(s)); }
         vec4 vk_rect_textureProj(sampler2D s, vec3 c) { return vk_rect_texture(s, c.xy / c.z); }
         vec4 vk_rect_textureProj(sampler2D s, vec4 c) { return vk_rect_texture(s, c.xy / c.w); }
         vec4 vk_rect_textureOffset(sampler2D s, vec2 c, ivec2 o) { return vk_rect_texture(s, c + vec2(o)); }
         vec4 vk_rect_textureGrad(sampler2D s, vec2 c, vec2 dx, vec2 dy) { vec2 k = vk_rect_scale(s); return textureGrad(s, c / k, dx / k, dy / k); }
         vec4 vk_rect_texelFetch(sampler2D s, ivec2 p) { return texelFetch(s, p, 0); }
         ivec2 vk_rect_textureSize(sampler2D s) { return textureSize(s, 0); }
         """);
      define("rectshadow", """
         float vk_rectshadow_texture(sampler2D s, vec3 c) { return c.z <= texture(s, c.xy / vec2(textureSize(s, 0))).r ? 1.0 : 0.0; }
         float vk_rectshadow_textureProj(sampler2D s, vec4 c) { return vk_rectshadow_texture(s, c.xyz / c.w); }
         ivec2 vk_rectshadow_textureSize(sampler2D s) { return textureSize(s, 0); }
         """);
      define("cubeshadow", """
         float vk_cubeshadow_texture(samplerCube s, vec4 c) { return c.w <= texture(s, c.xyz).r ? 1.0 : 0.0; }
         float vk_cubeshadow_texture(samplerCube s, vec4 c, float b) { return c.w <= texture(s, c.xyz, b).r ? 1.0 : 0.0; }
         float vk_cubeshadow_textureLod(samplerCube s, vec4 c, float l) { return c.w <= textureLod(s, c.xyz, l).r ? 1.0 : 0.0; }
         float vk_cubeshadow_textureGrad(samplerCube s, vec4 c, vec3 dx, vec3 dy) { return c.w <= textureGrad(s, c.xyz, dx, dy).r ? 1.0 : 0.0; }
         vec4 vk_cubeshadow_textureGather(samplerCube s, vec3 c, float r) { return vec4(lessThanEqual(vec4(r), textureGather(s, c))); }
         ivec2 vk_cubeshadow_textureSize(samplerCube s, int l) { return textureSize(s, l); }
         """);
      define("arrayshadow", """
         float vk_arrayshadow_texture(sampler2DArray s, vec4 c) { return c.w <= texture(s, c.xyz).r ? 1.0 : 0.0; }
         float vk_arrayshadow_textureLod(sampler2DArray s, vec4 c, float l) { return c.w <= textureLod(s, c.xyz, l).r ? 1.0 : 0.0; }
         float vk_arrayshadow_textureGrad(sampler2DArray s, vec4 c, vec2 dx, vec2 dy) { return c.w <= textureGrad(s, c.xyz, dx, dy).r ? 1.0 : 0.0; }
         float vk_arrayshadow_textureOffset(sampler2DArray s, vec4 c, ivec2 o) { return c.w <= textureOffset(s, c.xyz, o).r ? 1.0 : 0.0; }
         vec4 vk_arrayshadow_textureGather(sampler2DArray s, vec3 c, float r) { return vec4(lessThanEqual(vec4(r), textureGather(s, c))); }
         ivec3 vk_arrayshadow_textureSize(sampler2DArray s, int l) { return textureSize(s, l); }
         """);
      define("1dshadow", """
         float vk_1dshadow_texture(sampler1D s, vec3 c) { return c.z <= texture(s, c.x).r ? 1.0 : 0.0; }
         float vk_1dshadow_texture(sampler1D s, vec3 c, float b) { return c.z <= texture(s, c.x, b).r ? 1.0 : 0.0; }
         float vk_1dshadow_textureLod(sampler1D s, vec3 c, float l) { return c.z <= textureLod(s, c.x, l).r ? 1.0 : 0.0; }
         float vk_1dshadow_textureProj(sampler1D s, vec4 c) { return vk_1dshadow_texture(s, c.xyz / c.w); }
         float vk_1dshadow_textureProjLod(sampler1D s, vec4 c, float l) { return vk_1dshadow_textureLod(s, c.xyz / c.w, l); }
         float vk_1dshadow_textureGrad(sampler1D s, vec3 c, float dx, float dy) { return c.z <= textureGrad(s, c.x, dx, dy).r ? 1.0 : 0.0; }
         int vk_1dshadow_textureSize(sampler1D s, int l) { return textureSize(s, l); }
         """);
      define("1darrayshadow", """
         float vk_1darrayshadow_texture(sampler1DArray s, vec3 c) { return c.z <= texture(s, c.xy).r ? 1.0 : 0.0; }
         float vk_1darrayshadow_texture(sampler1DArray s, vec3 c, float b) { return c.z <= texture(s, c.xy, b).r ? 1.0 : 0.0; }
         float vk_1darrayshadow_textureLod(sampler1DArray s, vec3 c, float l) { return c.z <= textureLod(s, c.xy, l).r ? 1.0 : 0.0; }
         float vk_1darrayshadow_textureGrad(sampler1DArray s, vec3 c, float dx, float dy) { return c.z <= textureGrad(s, c.xy, dx, dy).r ? 1.0 : 0.0; }
         ivec2 vk_1darrayshadow_textureSize(sampler1DArray s, int l) { return textureSize(s, l); }
         """);
      define("cubearrayshadow", """
         float vk_cubearrayshadow_texture(samplerCubeArray s, vec4 c, float r) { return r <= texture(s, c).r ? 1.0 : 0.0; }
         float vk_cubearrayshadow_textureGrad(samplerCubeArray s, vec4 c, float r, vec3 dx, vec3 dy) { return r <= textureGrad(s, c, dx, dy).r ? 1.0 : 0.0; }
         ivec3 vk_cubearrayshadow_textureSize(samplerCubeArray s, int l) { return textureSize(s, l); }
         """);
   }

   private SamplerEmulation() {
   }

   private static void define(String kind, String code) {
      CODE.put(kind, code);
      Set<String> functions = new java.util.HashSet<>();
      Matcher matcher = DEFINITION.matcher(code);
      while (matcher.find()) {
         if (matcher.group(1).equals(kind)) {
            functions.add(matcher.group(2));
         }
      }

      FUNCTIONS.put(kind, functions);
   }

   static String kind(String type) {
      return KINDS.get(type);
   }

   static String base(String function) {
      return BASES.get(function);
   }

   static boolean returnsShadowVector(String function) {
      return function.startsWith("shadow");
   }

   static String helper(String kind, String base, String sampler) {
      if (NATIVE.contains(kind)) {
         return base;
      }

      Set<String> functions = FUNCTIONS.get(kind);
      if (functions == null || !functions.contains(base)) {
         throw new GlslException(base + "() on sampler '" + sampler + "' has no equivalent the converter can emulate");
      }

      return "vk_" + kind + "_" + base;
   }

   static String code(String kind) {
      return CODE.getOrDefault(kind, "");
   }
}
