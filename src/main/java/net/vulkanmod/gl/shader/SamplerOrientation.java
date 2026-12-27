package net.vulkanmod.gl.shader;

import java.util.List;
import java.util.Set;

final class SamplerOrientation {
   static final Set<String> TYPES = Set.of("sampler2D", "isampler2D", "usampler2D", "sampler2DShadow");
   static final String CODE = """
      vec4 vk_orientFragCoord(vec4 c) { return vk_Orientation.y == 0u ? c : vec4(c.x, float(vk_Orientation.y) - c.y, c.zw); }
      vec2 vk_orient(vec2 c, bool f) { return f ? vec2(c.x, 1.0 - c.y) : c; }
      vec3 vk_orient(vec3 c, bool f) { return f ? vec3(c.x, 1.0 - c.y, c.z) : c; }
      vec3 vk_orientProj(vec3 c, bool f) { return f ? vec3(c.x, c.z - c.y, c.z) : c; }
      vec4 vk_orientProj(vec4 c, bool f) { return f ? vec4(c.x, c.w - c.y, c.zw) : c; }
      ivec2 vk_orientTexel(ivec2 c, ivec2 s, bool f) { return f ? ivec2(c.x, s.y - 1 - c.y) : c; }
      vec4 vk_orientGather(vec4 v, bool f) { return f ? v.wzyx : v; }
      ivec4 vk_orientGather(ivec4 v, bool f) { return f ? v.wzyx : v; }
      uvec4 vk_orientGather(uvec4 v, bool f) { return f ? v.wzyx : v; }
      """;

   private SamplerOrientation() {
   }

   static String flag(String sampler) {
      return "vk_flip_" + sampler;
   }

   static String call(String helper, String base, String kind, String sampler, List<String> arguments) {
      if (arguments.isEmpty() || base.equals("textureSize") || base.startsWith("textureQuery")) {
         return invoke(helper, sampler, arguments);
      }

      String flag = flag(sampler);
      String coordinate = arguments.get(0);
      List<String> rest = arguments.subList(1, arguments.size());
      if (kind.equals("2d")) {
         switch (base) {
            case "textureOffset" -> {
               String moved = "(" + coordinate + ") + vec2(" + rest.get(0) + ") / vec2(textureSize(" + sampler + ", 0))";
               return invoke("texture", sampler, "vk_orient(" + moved + ", " + flag + ")", rest.subList(1, rest.size()));
            }
            case "textureLodOffset" -> {
               String moved = "(" + coordinate + ") + vec2(" + rest.get(1) + ") / vec2(textureSize(" + sampler + ", int(" + rest.get(0) + ")))";
               return invoke("textureLod", sampler, "vk_orient(" + moved + ", " + flag + ")", rest.subList(0, 1));
            }
            case "texelFetch", "texelFetchOffset" -> {
               String texel = rest.size() > 1 ? "(" + coordinate + ") + " + rest.get(1) : coordinate;
               String oriented = "vk_orientTexel(" + texel + ", textureSize(" + sampler + ", " + rest.get(0) + "), " + flag + ")";
               return invoke("texelFetch", sampler, oriented, rest.subList(0, 1));
            }
         }
      }

      String function = base.startsWith("textureProj") ? "vk_orientProj(" : "vk_orient(";
      String call = invoke(helper, sampler, function + coordinate + ", " + flag + ")", rest);
      return base.equals("textureGather") ? "vk_orientGather(" + call + ", " + flag + ")" : call;
   }

   private static String invoke(String function, String sampler, String coordinate, List<String> rest) {
      return function + "(" + sampler + ", " + coordinate + (rest.isEmpty() ? "" : ", " + String.join(", ", rest)) + ")";
   }

   private static String invoke(String function, String sampler, List<String> arguments) {
      return function + "(" + sampler + (arguments.isEmpty() ? "" : ", " + String.join(", ", arguments)) + ")";
   }
}
