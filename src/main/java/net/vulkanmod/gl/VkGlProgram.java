package net.vulkanmod.gl;

import it.unimi.dsi.fastutil.ints.Int2ReferenceOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.vulkanmod.gl.shader.FragmentOutputs;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.shader.Pipeline;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class VkGlProgram {
   private static final Logger LOGGER = LoggerFactory.getLogger("VulkanMod/GlProgram");
   private static final int GL_DELETE_STATUS = 0x8B80;
   private static final int GL_LINK_STATUS = 0x8B82;
   private static final int GL_VALIDATE_STATUS = 0x8B83;
   private static final int GL_INFO_LOG_LENGTH = 0x8B84;
   private static final int GL_ATTACHED_SHADERS = 0x8B85;
   private static final int GL_ACTIVE_UNIFORMS = 0x8B86;
   private static final int GL_ACTIVE_UNIFORM_MAX_LENGTH = 0x8B87;
   private static final int GL_ACTIVE_ATTRIBUTES = 0x8B89;
   private static final int GL_ACTIVE_ATTRIBUTE_MAX_LENGTH = 0x8B8A;
   private static int ID_COUNTER = 1;
   private static final Int2ReferenceOpenHashMap<VkGlProgram> map = new Int2ReferenceOpenHashMap();
   private static int boundProgramId = 0;
   private static VkGlProgram boundProgram;
   int id;
   Pipeline pipeline;
   private final List<VkGlShader> shaders = new ArrayList<>();
   private final Map<String, Integer> attributeBindings = new HashMap<>();
   private final Map<String, Integer> outputBindings = new HashMap<>();
   private GlProgramConverter converter;
   private boolean linked;
   private boolean deleted;
   private boolean raw;
   private String infoLog = "";

   public static VkGlProgram getBoundProgram() {
      return boundProgram;
   }

   public static VkGlProgram getProgram(int id) {
      return (VkGlProgram)map.get(id);
   }

   public static int getBoundProgramId() {
      return boundProgramId;
   }

   public static boolean exists(int id) {
      return map.containsKey(id);
   }

   public boolean isRaw() {
      return this.raw;
   }

   public static GlProgramConverter getBoundConverter() {
      return boundProgram != null ? boundProgram.converter : null;
   }

   public static int genProgramId() {
      int id = ID_COUNTER;
      map.put(id, new VkGlProgram(id));
      ID_COUNTER++;
      return id;
   }

   public static void glUseProgram(int id) {
      VkGlProgram previous = boundProgram;
      boundProgramId = id;
      boundProgram = (VkGlProgram)map.get(id);
      if (id > 0) {
         if (boundProgram == null) {
            throw new NullPointerException("bound texture is null");
         }
      }

      if (id == 0) {
         Renderer.getInstance().clearDrawPipeline();
      }

      if (previous != null && previous != boundProgram && previous.deleted) {
         previous.release();
      }
   }

   public static void glAttachShader(int programId, int shaderId) {
      VkGlProgram program = map.get(programId);
      VkGlShader shader = VkGlShader.getShader(shaderId);
      if (program == null || shader == null || program.shaders.contains(shader)) {
         return;
      }

      program.raw = true;
      program.shaders.add(shader);
      shader.attachments++;
   }

   public static void glDetachShader(int programId, int shaderId) {
      VkGlProgram program = map.get(programId);
      VkGlShader shader = VkGlShader.getShader(shaderId);
      if (program != null && shader != null && program.shaders.remove(shader)) {
         VkGlShader.detached(shader);
      }
   }

   public static void glBindAttribLocation(int programId, int index, CharSequence name) {
      VkGlProgram program = map.get(programId);
      if (program != null) {
         program.raw = true;
         program.attributeBindings.put(name.toString(), index);
      }
   }

   public static void glBindFragDataLocation(int programId, int location, String name) {
      VkGlProgram program = map.get(programId);
      if (program != null) {
         program.raw = true;
         program.outputBindings.put(name, location);
      }
   }

   public static int glGetFragDataLocation(int programId, String name) {
      VkGlProgram program = map.get(programId);
      return program != null && program.linked ? program.outputBindings.getOrDefault(name, 0) : -1;
   }

   public static List<Integer> attachedShaders(int programId) {
      VkGlProgram program = map.get(programId);
      return program == null ? List.of() : program.shaders.stream().map(shader -> shader.id).toList();
   }

   public static GlProgramConverter linkSources(int id, String vertexSource, String fragmentSource) {
      int vertex = compiled(VkGlShader.GL_VERTEX_SHADER, vertexSource);
      int fragment = compiled(VkGlShader.GL_FRAGMENT_SHADER, fragmentSource);
      glAttachShader(id, vertex);
      glAttachShader(id, fragment);
      glLinkProgram(id);
      VkGlShader.glDeleteShader(vertex);
      VkGlShader.glDeleteShader(fragment);
      GlProgramConverter converter = getProgram(id).getConverter();
      if (converter == null) {
         throw new IllegalStateException(glGetProgramInfoLog(id, 0));
      }

      return converter;
   }

   private static int compiled(int type, String source) {
      int shader = VkGlShader.glCreateShader(type);
      VkGlShader.glShaderSource(shader, source);
      VkGlShader.glCompileShader(shader);
      return shader;
   }

   public static void glLinkProgram(int programId) {
      VkGlProgram program = map.get(programId);
      if (program != null) {
         program.raw = true;
         program.link();
      }
   }

   public static int glGetProgrami(int programId, int pname) {
      VkGlProgram program = map.get(programId);
      if (program == null) {
         return 0;
      }

      GlProgramConverter converter = program.converter;
      return switch (pname) {
         case GL_DELETE_STATUS -> program.deleted ? 1 : 0;
         case GL_LINK_STATUS -> program.linked || !program.raw ? 1 : 0;
         case GL_VALIDATE_STATUS -> program.linked ? 1 : 0;
         case GL_INFO_LOG_LENGTH -> program.infoLog.isEmpty() ? 0 : program.infoLog.length() + 1;
         case GL_ATTACHED_SHADERS -> program.shaders.size();
         case GL_ACTIVE_UNIFORMS -> converter != null ? converter.resources().uniformCount() : 0;
         case 0x8A36 -> converter != null ? converter.blockCount(false) : 0;
         case 0x8A35 -> converter != null ? converter.resources().interfaceValue(0x92E2, 0x92F6) : 0;
         case GL_ACTIVE_UNIFORM_MAX_LENGTH -> converter != null ? converter.resources().longestUniformName() + 1 : 0;
         case GL_ACTIVE_ATTRIBUTES -> converter != null ? converter.attributeNames().size() : 0;
         case GL_ACTIVE_ATTRIBUTE_MAX_LENGTH -> converter != null ? converter.longestAttributeName() + 1 : 0;
         default -> 0;
      };
   }

   public static String glGetProgramInfoLog(int programId, int maxLength) {
      VkGlProgram program = map.get(programId);
      if (program == null) {
         return "";
      }

      String log = program.infoLog;
      return maxLength > 0 && log.length() >= maxLength ? log.substring(0, maxLength - 1) : log;
   }

   public static int glGetUniformLocation(int programId, CharSequence name) {
      VkGlProgram program = map.get(programId);
      return program != null && program.converter != null ? program.converter.uniformLocation(name.toString()) : -1;
   }

   public static int glGetAttribLocation(int programId, CharSequence name) {
      VkGlProgram program = map.get(programId);
      return program != null && program.converter != null ? program.converter.attributeLocation(name.toString()) : -1;
   }

   public static void glDeleteProgram(int programId) {
      VkGlProgram program = map.get(programId);
      if (program == null || !program.raw) {
         return;
      }

      program.deleted = true;
      if (program != boundProgram) {
         program.release();
      }
   }

   VkGlProgram(int i) {
      this.id = i;
   }

   private void link() {
      VkGlShader vertex = null;
      VkGlShader geometry = null;
      VkGlShader fragment = null;
      VkGlShader compute = null;
      for (VkGlShader shader : this.shaders) {
         if (!shader.compiled) {
            this.fail("shader %d was not compiled: %s".formatted(shader.id, shader.infoLog));
            return;
         }

         if (shader.type == VkGlShader.GL_VERTEX_SHADER) {
            if (vertex != null) {
               this.fail("more than one vertex shader is attached; the GL layer cannot merge shader objects");
               return;
            }
            vertex = shader;
         } else if (shader.type == VkGlShader.GL_GEOMETRY_SHADER) {
            if (geometry != null) {
               this.fail("more than one geometry shader is attached; the GL layer cannot merge shader objects");
               return;
            }
            geometry = shader;
         } else if (shader.type == VkGlShader.GL_FRAGMENT_SHADER) {
            if (fragment != null) {
               this.fail("more than one fragment shader is attached; the GL layer cannot merge shader objects");
               return;
            }
            fragment = shader;
         } else if (shader.type == VkGlShader.GL_COMPUTE_SHADER) {
            compute = shader;
         }
      }

      if (compute != null && this.shaders.size() > 1) {
         this.fail("a compute shader has to be the only shader in its program");
         return;
      }

      if (compute == null && (vertex == null || fragment == null)) {
         this.fail("a program needs one vertex and one fragment shader attached");
         return;
      }

      try {
         GlProgramConverter converter = compute != null ? GlProgramConverter.linkCompute(this.id, compute.source) : GlProgramConverter.link(this.id, vertex.source, geometry != null ? geometry.source : null,
            FragmentOutputs.bind(fragment.source, this.outputBindings), Map.copyOf(this.attributeBindings));
         if (this.converter != null) {
            this.converter.close();
         }

         this.converter = converter;
         this.linked = true;
         this.infoLog = String.join("\n", converter.warnings());
         LOGGER.debug("Converted GL program {} to Vulkan", this.id);
      } catch (RuntimeException e) {
         this.fail(e.getMessage() == null ? e.toString() : e.getMessage());
      }
   }

   private void fail(String reason) {
      this.linked = false;
      this.infoLog = reason;
      LOGGER.warn("GL program {} could not be converted to Vulkan: {}", this.id, reason);
   }

   private void release() {
      if (this.converter != null) {
         this.converter.close();
         this.converter = null;
      }

      for (VkGlShader shader : this.shaders) {
         VkGlShader.detached(shader);
      }

      this.shaders.clear();
      this.linked = false;
      map.remove(this.id);
   }

   public void bindPipeline(Pipeline pipeline) {
      this.pipeline = pipeline;
   }

   public Pipeline getPipeline() {
      return this.pipeline;
   }

   public GlProgramConverter getConverter() {
      return this.converter;
   }
}
