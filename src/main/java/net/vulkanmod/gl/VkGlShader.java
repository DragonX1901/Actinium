package net.vulkanmod.gl;

import it.unimi.dsi.fastutil.ints.Int2ReferenceOpenHashMap;

public class VkGlShader {
   public static final int GL_FRAGMENT_SHADER = 0x8B30;
   public static final int GL_VERTEX_SHADER = 0x8B31;
   public static final int GL_GEOMETRY_SHADER = 0x8DD9;
   public static final int GL_COMPUTE_SHADER = 0x91B9;
   private static final int GL_SHADER_TYPE = 0x8B4F;
   private static final int GL_DELETE_STATUS = 0x8B80;
   private static final int GL_COMPILE_STATUS = 0x8B81;
   private static final int GL_INFO_LOG_LENGTH = 0x8B84;
   private static final int GL_SHADER_SOURCE_LENGTH = 0x8B88;
   private static int ID_COUNTER = 1;
   private static final Int2ReferenceOpenHashMap<VkGlShader> map = new Int2ReferenceOpenHashMap();
   final int id;
   final int type;
   String source;
   boolean compiled;
   boolean deleted;
   int attachments;
   String infoLog = "";

   public static int glCreateShader(int type) {
      int id = ID_COUNTER++;
      VkGlShader shader = new VkGlShader(id, type);
      map.put(id, shader);
      return id;
   }

   public static boolean exists(int id) {
      return map.containsKey(id);
   }

   public static VkGlShader getShader(int id) {
      return map.get(id);
   }

   public static void glDeleteShader(int i) {
      VkGlShader shader = map.get(i);
      if (shader == null) {
         return;
      }

      shader.deleted = true;
      if (shader.attachments <= 0) {
         map.remove(i);
      }
   }

   static void detached(VkGlShader shader) {
      shader.attachments--;
      if (shader.deleted && shader.attachments <= 0) {
         map.remove(shader.id);
      }
   }

   public static void glShaderSource(int i, String string) {
      VkGlShader shader = map.get(i);
      if (shader != null) {
         shader.source = string;
         shader.compiled = false;
      }
   }

   public static void glCompileShader(int i) {
      VkGlShader shader = map.get(i);
      if (shader == null) {
         return;
      }

      if (shader.type != GL_VERTEX_SHADER && shader.type != GL_FRAGMENT_SHADER && shader.type != GL_GEOMETRY_SHADER
         && shader.type != GL_COMPUTE_SHADER) {
         shader.compiled = false;
         shader.infoLog = "shader type 0x%X is not supported; vertex, geometry, fragment and compute shaders are converted".formatted(shader.type);
      } else if (shader.type == GL_GEOMETRY_SHADER && !geometrySupported()) {
         shader.compiled = false;
         shader.infoLog = "this Vulkan device does not support geometry shaders";
      } else if (shader.source == null || shader.source.isBlank()) {
         shader.compiled = false;
         shader.infoLog = "no source was given to glShaderSource";
      } else {
         shader.compiled = true;
         shader.infoLog = "";
      }
   }

   public static int glGetShaderi(int i, int j) {
      VkGlShader shader = map.get(i);
      if (shader == null) {
         return 0;
      }

      return switch (j) {
         case GL_SHADER_TYPE -> shader.type;
         case GL_DELETE_STATUS -> shader.deleted ? 1 : 0;
         case GL_COMPILE_STATUS -> shader.compiled ? 1 : 0;
         case GL_INFO_LOG_LENGTH -> shader.infoLog.isEmpty() ? 0 : shader.infoLog.length() + 1;
         case GL_SHADER_SOURCE_LENGTH -> shader.source == null ? 0 : shader.source.length() + 1;
         default -> 0;
      };
   }

   public static String glGetShaderInfoLog(int i, int maxLength) {
      VkGlShader shader = map.get(i);
      if (shader == null) {
         return "";
      }

      String log = shader.infoLog;
      return maxLength > 0 && log.length() >= maxLength ? log.substring(0, maxLength - 1) : log;
   }

   private static boolean geometrySupported() {
      try {
         return net.vulkanmod.vulkan.device.DeviceManager.device == null
            || net.vulkanmod.vulkan.device.DeviceManager.device.availableFeatures.features().geometryShader();
      } catch (RuntimeException e) {
         return true;
      }
   }

   public int getType() {
      return this.type;
   }

   public String getSource() {
      return this.source;
   }

   public boolean isCompiled() {
      return this.compiled;
   }

   VkGlShader(int id, int type) {
      this.id = id;
      this.type = type;
   }
}
