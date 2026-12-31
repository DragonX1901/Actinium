package net.actinium.compat.veil;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.shaders.Shader;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.actinium.compat.CompatFeature;
import net.actinium.compat.CompatLog;
import it.unimi.dsi.fastutil.ints.Int2ObjectArrayMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import net.actinium.core.GlslPatcher;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.vulkanmod.gl.VkGlProgram;
import net.vulkanmod.interfaces.ShaderMixed;
import net.vulkanmod.vulkan.VRenderSystem;
import net.vulkanmod.vulkan.shader.GraphicsPipeline;
import net.vulkanmod.vulkan.shader.Pipeline.Builder;
import net.vulkanmod.vulkan.shader.SPIRVUtils.ShaderKind;
import net.vulkanmod.vulkan.shader.converter.GLSLParser;
import net.vulkanmod.vulkan.shader.converter.Lexer;
import net.vulkanmod.vulkan.shader.converter.GLSLParser.Stage;
import net.vulkanmod.vulkan.shader.descriptor.ImageDescriptor;
import net.vulkanmod.vulkan.shader.descriptor.UBO;
import net.vulkanmod.vulkan.texture.VTextureSelector;
import net.vulkanmod.vulkan.util.MappedBuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.system.MemoryUtil;

public final class ShaderVariants {
   private static final int TEXTURE_UNITS = 12;
   private final ShaderVariants.Host host;
   private final ShaderMixed shader;
   private final GraphicsPipeline original;
   private final Int2ObjectMap<ShaderVariants.Variant> variants = new Int2ObjectArrayMap(2);
   private final Map<String, Uniform> addedUniforms = new HashMap<>();
   private int activeBuffers;
   private String vertexSource;
   private String fragmentSource;

   public ShaderVariants(ShaderVariants.Host host) {
      this.host = host;
      this.shader = (ShaderMixed)host;
      this.original = this.shader.getPipeline();
   }

   public int activeBuffers() {
      return this.activeBuffers;
   }

   public boolean isReady(int buffers) {
      return this.vertexSource != null && this.fragmentSource != null || this.activeBuffers == buffers;
   }

   public boolean swap(int buffers) {
      if (this.activeBuffers == buffers) {
         return false;
      } else {
         this.compilePending();
         this.vertexSource = null;
         this.fragmentSource = null;
         ShaderVariants.Variant variant = (ShaderVariants.Variant)this.variants.get(buffers);
         if (variant == null && buffers != 0) {
            this.use(this.unlit());
            return true;
         } else {
            this.activeBuffers = buffers;
            this.use(variant != null ? variant.pipeline : this.original);
            return false;
         }
      }
   }

   public void submitSource(boolean vertex, String source, int buffers) {
      if (this.activeBuffers != buffers) {
         this.vertexSource = null;
         this.fragmentSource = null;
      }

      this.activeBuffers = buffers;
      if (vertex) {
         this.vertexSource = source;
      } else {
         this.fragmentSource = source;
      }
   }

   public boolean compilePending() {
      if (this.vertexSource != null && this.fragmentSource != null) {
         String vertex = this.vertexSource;
         String fragment = this.fragmentSource;
         this.vertexSource = null;
         this.fragmentSource = null;
         this.compile(this.activeBuffers, vertex, fragment);
         return true;
      } else {
         return false;
      }
   }

   public void prepareUnlit(String vertex, String fragment) {
      this.compile(0, vertex, fragment);
   }

   private GraphicsPipeline unlit() {
      ShaderVariants.Variant changed = (ShaderVariants.Variant)this.variants.get(0);
      return changed != null ? changed.pipeline : this.original;
   }

   private void compile(int buffers, String vertex, String fragment) {
      String name = this.host.actinium$name();
      if (this.original != null && !this.shader.usesGlProgram()) {
         try {
            Map<String, Integer> namedTextures = new HashMap<>();
            GraphicsPipeline pipeline = this.convert(buffers, vertex, fragment, namedTextures);
            ShaderVariants.Variant previous = (ShaderVariants.Variant)this.variants.put(buffers, new ShaderVariants.Variant(pipeline, namedTextures));
            if (buffers == this.activeBuffers) {
               this.use(pipeline);
            }

            if (previous != null) {
               previous.free();
            }

            CompatLog.debug("compiled {} for buffers {}", name, Integer.toBinaryString(buffers));
         } catch (RuntimeException e) {
            if (buffers == this.activeBuffers) {
               this.use(this.unlit());
            }

            CompatFeature.VEIL.degrade("shader " + name + " did not convert, so changes to it do not show: " + rootMessage(e));
            CompatLog.debug("vertex source of {}:\n{}\nfragment source:\n{}", name, vertex, fragment);
         }
      } else {
         CompatFeature.VEIL.degrade("shader " + name + " runs as a translated OpenGL program, so changes to it do not show");
      }
   }

   public void bindNamedTextures() {
      ObjectIterator var1 = this.variants.values().iterator();

      while (var1.hasNext()) {
         ShaderVariants.Variant variant = (ShaderVariants.Variant)var1.next();
         if (variant.pipeline == this.shader.getPipeline()) {
            variant.namedTextures.forEach(this::bindNamedTexture);
         }
      }
   }

   private void bindNamedTexture(String name, int unit) {
      int id = switch (this.host.actinium$textures().get(name)) {
         case RenderTarget target -> target.getColorTextureId();
         case AbstractTexture texture -> texture.getId();
         case Integer texture -> texture;
         case null, default -> {
            CompatLog.debugOnce("texture:" + name, "nobody set the texture {} of shader {}", name, this.host.actinium$name());
            yield RenderSystem.getShaderTexture(0);
         }
      };
      VRenderSystem.setShaderTexture(unit, id);
   }

   public void close() {
      this.vertexSource = null;
      this.fragmentSource = null;
      this.activeBuffers = 0;
      this.shader.setPipeline(this.original);
      this.variants.values().forEach(ShaderVariants.Variant::free);
      this.variants.clear();
      this.addedUniforms.forEach((name, uniform) -> {
         this.host.actinium$uniforms().remove(name);
         uniform.close();
      });
      this.addedUniforms.clear();
   }

   private void use(GraphicsPipeline pipeline) {
      this.shader.setPipeline(pipeline);
      VkGlProgram program = VkGlProgram.getProgram(this.host.actinium$programId());
      if (program != null && !program.isRaw()) {
         program.bindPipeline(pipeline);
      }
   }

   private GraphicsPipeline convert(int buffers, String vertex, String fragment, Map<String, Integer> namedTextures) {
      VertexFormat format = this.host.actinium$format();
      GLSLParser parser = new GLSLParser();
      parser.setVertexFormat(format);
      parser.parse(new Lexer(vertex), Stage.VERTEX);
      parser.parse(new Lexer(fragment), Stage.FRAGMENT);
      UBO[] blocks = parser.createUBOs();
      List<ImageDescriptor> samplers = parser.getSamplerList();

      for (UBO block : blocks) {
         for (net.vulkanmod.vulkan.shader.layout.Uniform uniform : block.getUniforms()) {
            if (!uniform.getInfo().type.endsWith("]")) {
               this.addMissingUniform(uniform.getInfo().type, uniform.getName());
            }
         }

         this.shader.setupUniformSuppliers(block);

         for (net.vulkanmod.vulkan.shader.layout.Uniform uniform : block.getUniforms()) {
            if (uniform.getInfo().type.endsWith("]")) {
               this.connectArray(uniform);
            }
         }
      }

      placeTextures(samplers, VTextureSelector::getTextureIdx, namedTextures);
      Builder builder = new Builder(format, this.host.actinium$name() + ":veil" + buffers);
      builder.setUniforms(List.of(blocks), samplers);
      builder.setVertexInputs(parser.getVertexInputs());
      builder.setShaderSrc(ShaderKind.VERTEX_SHADER, GlslPatcher.remapDepthRange(parser.getOutput(Stage.VERTEX)));
      builder.setShaderSrc(ShaderKind.FRAGMENT_SHADER, parser.getOutput(Stage.FRAGMENT));
      GraphicsPipeline pipeline = builder.createGraphicsPipeline();
      this.shader.setDoUniformsUpdate();
      return pipeline;
   }

   static void placeTextures(List<ImageDescriptor> samplers, ToIntFunction<String> known, Map<String, Integer> namedTextures) {
      BitSet used = new BitSet(12);

      for (ImageDescriptor sampler : samplers) {
         int unit = known.applyAsInt(sampler.name);
         sampler.setImageIdx(unit);
         if (unit >= 0) {
            used.set(unit);
         }
      }

      for (ImageDescriptor sampler : samplers) {
         if (sampler.getImageIdx() < 0) {
            int unit = used.previousClearBit(11);
            if (unit < 0) {
               throw new IllegalStateException("more than 12 textures");
            }

            used.set(unit);
            sampler.setImageIdx(unit);
            namedTextures.put(sampler.name, unit);
         }
      }
   }

   private void connectArray(net.vulkanmod.vulkan.shader.layout.Uniform array) {
      String type = array.getInfo().type;
      String elementType = type.substring(0, type.indexOf(91));
      int length = Integer.parseInt(type.substring(type.indexOf(91) + 1, type.length() - 1));
      List<Uniform> elements = new ArrayList<>();

      for (int i = 0; i < length; i++) {
         String name = array.getName() + "[" + i + "]";
         this.addMissingUniform(elementType, name);
         Uniform element = this.host.actinium$uniforms().get(name);
         if (element == null || element.getFloatBuffer() == null || element.getCount() > 4) {
            CompatLog.warnOnce("uniform:" + array.getName(), "uniform {} of type {} keeps its zero value", array.getName(), type);
            return;
         }

         elements.add(element);
      }

      ByteBuffer packed = BufferUtils.createByteBuffer(16 * length);
      MappedBuffer block = MappedBuffer.createFromBuffer(packed);
      array.setSupplier(() -> {
         for (int i = 0; i < length; i++) {
            FloatBuffer value = elements.get(i).getFloatBuffer();

            for (int c = 0; c < elements.get(i).getCount(); c++) {
               packed.putFloat(16 * i + 4 * c, value.get(c));
            }
         }

         return block;
      });
   }

   private void addMissingUniform(String type, String name) {
      if (!this.host.actinium$uniforms().containsKey(name)) {
         int glType;
         int count;
         switch (type) {
            case "int":
               glType = 0;
               count = 1;
               break;
            case "ivec2":
               glType = 1;
               count = 2;
               break;
            case "ivec3":
               glType = 2;
               count = 3;
               break;
            case "ivec4":
               glType = 3;
               count = 4;
               break;
            case "float":
               glType = 4;
               count = 1;
               break;
            case "vec2":
               glType = 5;
               count = 2;
               break;
            case "vec3":
               glType = 6;
               count = 3;
               break;
            case "vec4":
               glType = 7;
               count = 4;
               break;
            case "mat3":
               glType = 9;
               count = 9;
               break;
            case "mat4":
               glType = 10;
               count = 16;
               break;
            default:
               CompatLog.warnOnce("uniform:" + name, "uniform {} of type {} keeps its zero value", name, type);
               return;
         }

         Uniform uniform = new Uniform(name, glType, count, (Shader)this.host);
         if (uniform.getIntBuffer() != null) {
            MemoryUtil.memSet(uniform.getIntBuffer(), 0);
         }

         if (uniform.getFloatBuffer() != null) {
            MemoryUtil.memSet(uniform.getFloatBuffer(), 0);
         }

         this.addedUniforms.put(name, uniform);
         this.host.actinium$uniforms().put(name, uniform);
      }
   }

   private static String rootMessage(Throwable error) {
      while (error.getCause() != null) {
         error = error.getCause();
      }

      String message = String.valueOf(error.getMessage());
      return message.length() > 400 ? message.substring(0, 400) + "..." : message;
   }

   public interface Host {
      String actinium$name();

      int actinium$programId();

      VertexFormat actinium$format();

      Map<String, Uniform> actinium$uniforms();

      Map<String, Object> actinium$textures();

      ShaderVariants actinium$variants();
   }

   private record Variant(GraphicsPipeline pipeline, Map<String, Integer> namedTextures) {
      void free() {
         this.pipeline.scheduleCleanUp();
      }
   }
}
