package net.vulkanmod.gl.shader;

public enum LegacyUniform {
   MODEL_VIEW("vk_ModelViewMat", "mat4", 0),
   PROJECTION("vk_ProjMat", "mat4", 0),
   MVP("vk_MVPMat", "mat4", 0),
   NORMAL("vk_NormalMat", "mat3", 0),
   MODEL_VIEW_INVERSE("vk_ModelViewMatInverse", "mat4", 0),
   PROJECTION_INVERSE("vk_ProjMatInverse", "mat4", 0),
   MVP_INVERSE("vk_MVPMatInverse", "mat4", 0),
   MODEL_VIEW_TRANSPOSE("vk_ModelViewMatTranspose", "mat4", 0),
   PROJECTION_TRANSPOSE("vk_ProjMatTranspose", "mat4", 0),
   MVP_TRANSPOSE("vk_MVPMatTranspose", "mat4", 0),
   MODEL_VIEW_INVERSE_TRANSPOSE("vk_ModelViewMatInverseTranspose", "mat4", 0),
   PROJECTION_INVERSE_TRANSPOSE("vk_ProjMatInverseTranspose", "mat4", 0),
   MVP_INVERSE_TRANSPOSE("vk_MVPMatInverseTranspose", "mat4", 0),
   TEXTURE("vk_TextureMats", "mat4", 8),
   FOG_COLOR("vk_Fog_color", "vec4", 0),
   FOG_START("vk_Fog_start", "float", 0),
   FOG_END("vk_Fog_end", "float", 0),
   FOG_DENSITY("vk_Fog_density", "float", 0),
   FOG_SCALE("vk_Fog_scale", "float", 0),
   LIGHT0_DIRECTION("vk_Light0Direction", "vec3", 0),
   LIGHT1_DIRECTION("vk_Light1Direction", "vec3", 0),
   ORIENTATION("vk_Orientation", "uvec4", 0);

   public final String glslName;
   public final String type;
   public final int arraySize;

   LegacyUniform(String glslName, String type, int arraySize) {
      this.glslName = glslName;
      this.type = type;
      this.arraySize = arraySize;
   }

   public Std140 layout() {
      return Std140.of(this.type, this.arraySize);
   }

   public String declaration() {
      return this.arraySize > 0 ? "%s %s[%d]".formatted(this.type, this.glslName, this.arraySize) : this.type + " " + this.glslName;
   }

   static LegacyUniform matrix(String glName) {
      return switch (glName) {
         case "gl_ModelViewMatrix" -> MODEL_VIEW;
         case "gl_ProjectionMatrix" -> PROJECTION;
         case "gl_ModelViewProjectionMatrix" -> MVP;
         case "gl_NormalMatrix" -> NORMAL;
         case "gl_ModelViewMatrixInverse" -> MODEL_VIEW_INVERSE;
         case "gl_ProjectionMatrixInverse" -> PROJECTION_INVERSE;
         case "gl_ModelViewProjectionMatrixInverse" -> MVP_INVERSE;
         case "gl_ModelViewMatrixTranspose" -> MODEL_VIEW_TRANSPOSE;
         case "gl_ProjectionMatrixTranspose" -> PROJECTION_TRANSPOSE;
         case "gl_ModelViewProjectionMatrixTranspose" -> MVP_TRANSPOSE;
         case "gl_ModelViewMatrixInverseTranspose" -> MODEL_VIEW_INVERSE_TRANSPOSE;
         case "gl_ProjectionMatrixInverseTranspose" -> PROJECTION_INVERSE_TRANSPOSE;
         case "gl_ModelViewProjectionMatrixInverseTranspose" -> MVP_INVERSE_TRANSPOSE;
         case "gl_TextureMatrix" -> TEXTURE;
         default -> null;
      };
   }

   static LegacyUniform fog(String member) {
      return switch (member) {
         case "color" -> FOG_COLOR;
         case "start" -> FOG_START;
         case "end" -> FOG_END;
         case "density" -> FOG_DENSITY;
         case "scale" -> FOG_SCALE;
         default -> null;
      };
   }
}
