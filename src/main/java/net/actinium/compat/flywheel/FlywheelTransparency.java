package net.actinium.compat.flywheel;

import net.actinium.compat.CompatFeature;

public final class FlywheelTransparency {
   private static final String FETCH = "texelFetch(coefficients, ivec3(gl_FragCoord.xy, index >> 2), 0)";
   private static final String FUNCTION = "float get_coefficients(";

   private FlywheelTransparency() {
   }

   public static CharSequence patch(CharSequence source) {
      if (!CompatFeature.FLYWHEEL.active()) {
         return source;
      } else {
         String glsl = source.toString();
         if (!glsl.contains("float get_coefficients(")) {
            return source;
         } else if (!glsl.contains("texelFetch(coefficients, ivec3(gl_FragCoord.xy, index >> 2), 0)")) {
            CompatFeature.FLYWHEEL.degrade("Flywheel's transparency shader has changed, so slime and glass in contraptions may vanish");
            return source;
         } else {
            return rewrite(glsl);
         }
      }
   }

   static String rewrite(String glsl) {
      int function = glsl.indexOf("float get_coefficients(");
      return glsl.substring(0, function)
         + "bool actinium_upsideDown = dFdy(gl_FragCoord.y) < 0.;\nivec3 actinium_texel(sampler2DArray image, int layer) {\n    ivec2 at = ivec2(gl_FragCoord.xy);\n    return ivec3(at.x, actinium_upsideDown ? textureSize(image, 0).y - 1 - at.y : at.y, layer);\n}\n"
         + glsl.substring(function)
            .replace("texelFetch(coefficients, ivec3(gl_FragCoord.xy, index >> 2), 0)", "texelFetch(coefficients, actinium_texel(coefficients, index >> 2), 0)");
   }
}
