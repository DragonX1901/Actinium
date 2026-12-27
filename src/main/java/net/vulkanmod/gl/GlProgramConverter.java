package net.vulkanmod.gl;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.actinium.core.GlslPatcher;
import net.vulkanmod.gl.shader.GlslTranslator;
import net.vulkanmod.gl.shader.InputLayout;
import net.vulkanmod.gl.shader.LegacyUniform;
import net.vulkanmod.gl.shader.Std140;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.VRenderSystem;
import net.vulkanmod.vulkan.device.DeviceManager;
import net.vulkanmod.vulkan.memory.MemoryManager;
import net.vulkanmod.vulkan.memory.buffer.Buffer;
import net.vulkanmod.vulkan.shader.DispatchPipeline;
import net.vulkanmod.vulkan.shader.GraphicsPipeline;
import net.vulkanmod.vulkan.shader.Pipeline;
import net.vulkanmod.vulkan.shader.SPIRVUtils;
import net.vulkanmod.vulkan.shader.descriptor.ImageDescriptor;
import net.vulkanmod.vulkan.shader.descriptor.ManualUBO;
import net.vulkanmod.vulkan.shader.descriptor.UBO;
import net.vulkanmod.vulkan.texture.VTextureSelector;
import net.vulkanmod.vulkan.texture.VulkanImage;
import net.vulkanmod.vulkan.util.MappedBuffer;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class GlProgramConverter {
   private static final Logger LOGGER = LoggerFactory.getLogger("VulkanMod/GlProgramConverter");
   private static final int UNIFORM_BASE = 0x100000;
   private static final int SAMPLER_BASE = 0x40000000;
   private static final int IMAGE_BASE = 0x20000000;
   private static final int ELEMENT_BITS = 10;
   private static final int ELEMENT_MASK = (1 << ELEMENT_BITS) - 1;
   private static final int STAGES = 63;
   private static final int TEXTURE_UNITS = VTextureSelector.SIZE;
   private static final int GL_UNSIGNED_SHORT = 0x1403;
   private static final int GL_UNSIGNED_INT = 0x1405;
   private static ByteBuffer instanceScratch;

   private final int programId;
   private final GlslTranslator translation;
   private final List<GlslTranslator.UniformInfo> uniforms;
   private final List<GlslTranslator.SamplerInfo> samplers;
   private final List<GlslTranslator.ImageInfo> images;
   private final List<GlslTranslator.BufferBlock> uniformBlocks = new ArrayList<>();
   private final List<GlslTranslator.BufferBlock> storageBlocks = new ArrayList<>();
   private GlProgramResources resources;
   private final List<GlslTranslator.BufferBlock> atomicBlocks;
   private final Map<String, Integer> imageIndex = new HashMap<>();
   private final int[] imageUnits;
   private final int[] uniformBlockBindings;
   private final int[] storageBlockBindings;
   private final Map<String, Integer> uniformIndex = new HashMap<>();
   private final Map<String, Integer> samplerIndex = new HashMap<>();
   private final Int2ObjectOpenHashMap<int[]> explicitLocations = new Int2ObjectOpenHashMap<>();
   private final ByteBuffer uniformData;
   private final ByteBuffer legacyData;
   private final int[] samplerUnits;
   private final Map<Object, GraphicsPipeline> pipelines = new HashMap<>();
   private final Set<Object> failedLayouts = new HashSet<>();
   private final Matrix4f scratch = new Matrix4f();
   private final Matrix4f product = new Matrix4f();
   private final Matrix3f normal = new Matrix3f();
   private final float[] matrixValues = new float[16];
   private DispatchPipeline compute;
   private boolean closed;

   private GlProgramConverter(int programId, GlslTranslator translation) {
      this.programId = programId;
      this.translation = translation;
      this.uniforms = new ArrayList<>(translation.uniforms());
      this.samplers = new ArrayList<>(translation.samplers());
      this.images = new ArrayList<>(translation.images());
      this.atomicBlocks = new ArrayList<>(translation.atomicBlocks());
      for (GlslTranslator.BufferBlock block : translation.blocks()) {
         (block.storage ? this.storageBlocks : this.uniformBlocks).add(block);
      }

      this.uniformBlockBindings = new int[this.uniformBlocks.size()];
      for (int i = 0; i < this.uniformBlocks.size(); i++) {
         this.uniformBlockBindings[i] = Math.max(0, this.uniformBlocks.get(i).explicitBinding);
      }

      this.storageBlockBindings = new int[this.storageBlocks.size()];
      for (int i = 0; i < this.storageBlocks.size(); i++) {
         this.storageBlockBindings[i] = Math.max(0, this.storageBlocks.get(i).explicitBinding);
      }

      int imageElements = 0;
      for (int i = 0; i < this.images.size(); i++) {
         this.imageIndex.put(this.images.get(i).name, i);
         imageElements += Math.max(1, this.images.get(i).arraySize);
      }

      this.imageUnits = new int[imageElements];
      int element = 0;
      for (GlslTranslator.ImageInfo image : this.images) {
         for (int e = 0; e < Math.max(1, image.arraySize); e++) {
            this.imageUnits[element++] = image.explicitUnit >= 0 ? image.explicitUnit + e : 0;
         }
         if (image.explicitLocation >= 0) {
            for (int e = 0; e < Math.max(1, image.arraySize); e++) {
               this.explicitLocations.put(image.explicitLocation + e, new int[]{2, this.images.indexOf(image), e});
            }
         }
      }
      for (int i = 0; i < this.uniforms.size(); i++) {
         GlslTranslator.UniformInfo uniform = this.uniforms.get(i);
         this.uniformIndex.put(uniform.name, i);
         if (uniform.explicitLocation >= 0) {
            for (int e = 0; e < Math.max(1, uniform.arraySize); e++) {
               this.explicitLocations.put(uniform.explicitLocation + e, new int[]{0, i, e});
            }
         }
      }

      for (int i = 0; i < this.samplers.size(); i++) {
         GlslTranslator.SamplerInfo sampler = this.samplers.get(i);
         this.samplerIndex.put(sampler.name, i);
         if (sampler.explicitLocation >= 0) {
            for (int e = 0; e < Math.max(1, sampler.arraySize); e++) {
               this.explicitLocations.put(sampler.explicitLocation + e, new int[]{1, i, e});
            }
         }
      }

      this.uniformData = translation.uniformBlockSize() > 0 ? MemoryUtil.memCalloc(translation.uniformBlockSize()) : null;
      this.legacyData = translation.legacyBlockSize() > 0 ? MemoryUtil.memCalloc(translation.legacyBlockSize()) : null;
      this.samplerUnits = new int[translation.samplerBindingCount()];
      for (GlslTranslator.SamplerInfo sampler : this.samplers) {
         if (sampler.explicitUnit >= 0) {
            for (int e = 0; e < Math.max(1, sampler.arraySize); e++) {
               this.samplerUnits[sampler.binding - translation.firstSamplerBinding() + e] = Math.min(sampler.explicitUnit + e, TEXTURE_UNITS - 1);
            }
         }
      }
      this.applyDefaults();
   }

   public static GlProgramConverter link(int programId, String vertexSource, String geometrySource, String fragmentSource, Map<String, Integer> attributeBindings) {
      try {
         return link(programId, vertexSource, geometrySource, fragmentSource, attributeBindings, GlslTranslator.Options.ORIENTED);
      } catch (RuntimeException e) {
         LOGGER.debug("Program {} is converted without image orientation", programId, e);
         return link(programId, vertexSource, geometrySource, fragmentSource, attributeBindings, GlslTranslator.Options.DEFAULT);
      }
   }

   private static GlProgramConverter link(int programId, String vertexSource, String geometrySource, String fragmentSource,
      Map<String, Integer> attributeBindings, GlslTranslator.Options options) {
      GlslTranslator translation = GlslTranslator.translate(vertexSource, geometrySource, fragmentSource, attributeBindings, options);
      String label = "gl_program_" + programId;
      compile(label + ".vsh", vertexSource(translation, translation.vertexSource((InputLayout)null)), SPIRVUtils.ShaderKind.VERTEX_SHADER);
      if (translation.hasGeometry()) {
         compile(label + ".gsh", GlslPatcher.remapGeometryDepth(translation.geometrySource()), SPIRVUtils.ShaderKind.GEOMETRY_SHADER);
      }

      compile(label + ".fsh", translation.fragmentSource(), SPIRVUtils.ShaderKind.FRAGMENT_SHADER);
      return new GlProgramConverter(programId, translation);
   }

   public static GlProgramConverter linkCompute(int programId, String source) {
      GlslTranslator translation = GlslTranslator.translateCompute(source, GlslTranslator.Options.DEFAULT);
      compile("gl_program_" + programId + ".comp", translation.computeSource(), SPIRVUtils.ShaderKind.COMPUTE_SHADER);
      GlProgramConverter converter = new GlProgramConverter(programId, translation);
      int limit = DeviceManager.deviceProperties.limits().maxDescriptorSetStorageBuffersDynamic();
      int storage = converter.storageBlocks.size() + converter.atomicBlocks.size();
      if (storage > limit) {
         converter.close();
         throw new IllegalStateException("it uses " + storage + " storage buffers and this graphics card allows " + limit);
      }

      return converter;
   }

   private static String vertexSource(GlslTranslator translation, String source) {
      return translation.hasGeometry() ? source : GlslPatcher.remapDepthRange(source);
   }

   private static void compile(String label, String source, SPIRVUtils.ShaderKind kind) {
      try {
         SPIRVUtils.compileShader(label, source, kind).free();
      } catch (RuntimeException e) {
         LOGGER.debug("Converted source of {}:\n{}", label, source);
         String message = e.getMessage() == null ? e.toString() : e.getMessage();
         int detail = message.indexOf(":\n");
         throw new IllegalStateException(detail >= 0 ? message.substring(detail + 2).strip() : message);
      }
   }

   public List<String> warnings() {
      return this.translation.warnings();
   }

   public List<String> attributeNames() {
      return this.translation.attributeNames();
   }

   public GlProgramResources resources() {
      if (this.resources == null) {
         this.resources = new GlProgramResources(this);
      }

      return this.resources;
   }

   int plainUniformCount() {
      return this.uniforms.size() + this.samplers.size() + this.images.size();
   }

   public int longestAttributeName() {
      int longest = 0;
      for (String name : this.attributeNames()) {
         longest = Math.max(longest, name.length());
      }

      return longest;
   }

   public record ActiveVariable(String name, int size, int glType) {
   }

   public ActiveVariable activeUniform(int index) {
      if (index < 0) {
         return null;
      }

      if (index < this.uniforms.size()) {
         GlslTranslator.UniformInfo uniform = this.uniforms.get(index);
         return new ActiveVariable(uniform.arraySize > 0 ? uniform.name + "[0]" : uniform.name, Math.max(1, uniform.arraySize), glType(uniform.type));
      }

      index -= this.uniforms.size();
      if (index < this.samplers.size()) {
         GlslTranslator.SamplerInfo sampler = this.samplers.get(index);
         return new ActiveVariable(sampler.arraySize > 0 ? sampler.name + "[0]" : sampler.name, Math.max(1, sampler.arraySize), glType(sampler.type));
      }

      index -= this.samplers.size();
      if (index < this.images.size()) {
         GlslTranslator.ImageInfo image = this.images.get(index);
         return new ActiveVariable(image.arraySize > 0 ? image.name + "[0]" : image.name, Math.max(1, image.arraySize), image.type.startsWith("iimage") ? 0x9058 : image.type.startsWith("uimage") ? 0x9063 : 0x904D);
      }

      return null;
   }

   public ActiveVariable activeAttribute(int index) {
      List<String> names = this.attributeNames();
      if (index < 0 || index >= names.size()) {
         return null;
      }

      String name = names.get(index);
      return new ActiveVariable(name, this.translation.attributeArraySize(name), glType(this.translation.attributeType(name)));
   }

   public void readUniform(int location, long address, boolean asFloat) {
      int[] target = this.decode(location);
      if (target == null) {
         return;
      }

      if (target[0] == 2) {
         int unit = this.imageUnits[this.imageElement(target[1], target[2])];
         if (asFloat) {
            MemoryUtil.memPutFloat(address, unit);
         } else {
            MemoryUtil.memPutInt(address, unit);
         }
         return;
      }

      if (target[0] == 1) {
         GlslTranslator.SamplerInfo sampler = this.samplers.get(target[1]);
         int unit = this.samplerUnits[sampler.binding - this.translation.firstSamplerBinding() + target[2]];
         if (asFloat) {
            MemoryUtil.memPutFloat(address, unit);
         } else {
            MemoryUtil.memPutInt(address, unit);
         }
         return;
      }

      GlslTranslator.UniformInfo uniform = this.uniforms.get(target[1]);
      int offset = this.elementOffset(uniform, target[2]);
      if (offset < 0) {
         return;
      }

      Std140 layout = uniform.layout;
      int out = 0;
      for (int column = 0; column < layout.columns(); column++) {
         for (int row = 0; row < layout.rows(); row++) {
            int at = offset + column * 16 + row * 4;
            double value = layout.kind() == 'f' ? this.uniformData.getFloat(at) : this.uniformData.getInt(at);
            if (asFloat) {
               MemoryUtil.memPutFloat(address + out * 4L, (float)value);
            } else {
               MemoryUtil.memPutInt(address + out * 4L, (int)value);
            }
            out++;
         }
      }
   }

   static int glType(String type) {
      if (type == null) {
         return 0x1406;
      }

      return switch (type) {
         case "float" -> 0x1406;
         case "vec2" -> 0x8B50;
         case "vec3" -> 0x8B51;
         case "vec4" -> 0x8B52;
         case "int" -> 0x1404;
         case "ivec2" -> 0x8B53;
         case "ivec3" -> 0x8B54;
         case "ivec4" -> 0x8B55;
         case "bool" -> 0x8B56;
         case "bvec2" -> 0x8B57;
         case "bvec3" -> 0x8B58;
         case "bvec4" -> 0x8B59;
         case "mat2" -> 0x8B5A;
         case "mat3" -> 0x8B5B;
         case "mat4" -> 0x8B5C;
         case "uint" -> 0x1405;
         case "uvec2" -> 0x8DC6;
         case "uvec3" -> 0x8DC7;
         case "uvec4" -> 0x8DC8;
         case "mat2x3" -> 0x8B65;
         case "mat2x4" -> 0x8B66;
         case "mat3x2" -> 0x8B67;
         case "mat3x4" -> 0x8B68;
         case "mat4x2" -> 0x8B69;
         case "mat4x3" -> 0x8B6A;
         case "sampler1D" -> 0x8B5D;
         case "sampler2D" -> 0x8B5E;
         case "sampler3D" -> 0x8B5F;
         case "samplerCube" -> 0x8B60;
         case "sampler1DShadow" -> 0x8B61;
         case "sampler2DShadow" -> 0x8B62;
         case "sampler2DRect" -> 0x8B63;
         case "sampler2DRectShadow" -> 0x8B64;
         case "sampler1DArray" -> 0x8DC0;
         case "sampler2DArray" -> 0x8DC1;
         case "samplerBuffer" -> 0x8DC2;
         case "sampler2DArrayShadow" -> 0x8DC4;
         case "samplerCubeShadow" -> 0x8DC5;
         case "isampler2D" -> 0x8DCA;
         case "isamplerBuffer" -> 0x8DD0;
         case "usampler2D" -> 0x8DD2;
         case "usamplerBuffer" -> 0x8DD8;
         case "sampler2DMS" -> 0x9108;
         default -> 0x1406;
      };
   }

   public int attributeLocation(String name) {
      return this.translation.attributeLocation(name);
   }

   public int uniformLocation(String name) {
      String base = name;
      int element = 0;
      boolean indexed = false;
      if (name.endsWith("]")) {
         int open = name.lastIndexOf('[');
         if (open <= 0) {
            return -1;
         }

         try {
            element = Integer.parseInt(name.substring(open + 1, name.length() - 1).trim());
         } catch (NumberFormatException e) {
            return -1;
         }

         base = name.substring(0, open);
         indexed = true;
      }

      if (element < 0 || element > ELEMENT_MASK) {
         return -1;
      }

      Integer index = this.uniformIndex.get(base);
      if (index != null) {
         GlslTranslator.UniformInfo uniform = this.uniforms.get(index);
         if (!this.validElement(uniform.arraySize, element, indexed)) {
            return -1;
         }

         return uniform.explicitLocation >= 0 ? uniform.explicitLocation + element : UNIFORM_BASE + (index << ELEMENT_BITS) + element;
      }

      index = this.imageIndex.get(base);
      if (index != null) {
         GlslTranslator.ImageInfo image = this.images.get(index);
         if (!this.validElement(image.arraySize, element, indexed)) {
            return -1;
         }

         return image.explicitLocation >= 0 ? image.explicitLocation + element : IMAGE_BASE + (index << ELEMENT_BITS) + element;
      }

      index = this.samplerIndex.get(base);
      if (index != null) {
         GlslTranslator.SamplerInfo sampler = this.samplers.get(index);
         if (!this.validElement(sampler.arraySize, element, indexed)) {
            return -1;
         }

         return sampler.explicitLocation >= 0 ? sampler.explicitLocation + element : SAMPLER_BASE + (index << ELEMENT_BITS) + element;
      }

      return -1;
   }

   private boolean validElement(int arraySize, int element, boolean indexed) {
      if (arraySize <= 0) {
         return !indexed || element == 0;
      }

      return element < arraySize;
   }

   private int[] decode(int location) {
      if (location < 0) {
         return null;
      }

      if (location >= SAMPLER_BASE) {
         int index = (location - SAMPLER_BASE) >> ELEMENT_BITS;
         return index < this.samplers.size() ? new int[]{1, index, location & ELEMENT_MASK} : null;
      }

      if (location >= IMAGE_BASE) {
         int index = (location - IMAGE_BASE) >> ELEMENT_BITS;
         return index < this.images.size() ? new int[]{2, index, location & ELEMENT_MASK} : null;
      }

      if (location >= UNIFORM_BASE) {
         int index = (location - UNIFORM_BASE) >> ELEMENT_BITS;
         return index < this.uniforms.size() ? new int[]{0, index, location & ELEMENT_MASK} : null;
      }

      return this.explicitLocations.get(location);
   }

   public void uniformInts(int location, int components, IntBuffer values) {
      int[] target = this.decode(location);
      if (target == null || values == null) {
         return;
      }

      int count = values.remaining() / components;
      if (target[0] == 2) {
         if (components == 1) {
            for (int i = 0; i < count; i++) {
               this.setImageUnit(target[1], target[2] + i, values.get(values.position() + i));
            }
         }
         return;
      }

      if (target[0] == 1) {
         if (components == 1) {
            for (int i = 0; i < count; i++) {
               this.setSamplerUnit(target[1], target[2] + i, values.get(values.position() + i));
            }
         }
         return;
      }

      GlslTranslator.UniformInfo uniform = this.uniforms.get(target[1]);
      for (int i = 0; i < count; i++) {
         int offset = this.elementOffset(uniform, target[2] + i);
         if (offset < 0) {
            return;
         }

         for (int c = 0; c < Math.min(components, uniform.layout.rows()); c++) {
            this.putNumber(uniform, offset + c * 4, values.get(values.position() + i * components + c));
         }
      }
   }

   public void uniformFloats(int location, int components, FloatBuffer values) {
      int[] target = this.decode(location);
      if (target == null || values == null || target[0] != 0) {
         return;
      }

      GlslTranslator.UniformInfo uniform = this.uniforms.get(target[1]);
      if (uniform.layout.isMatrix()) {
         return;
      }

      int count = values.remaining() / components;
      for (int i = 0; i < count; i++) {
         int offset = this.elementOffset(uniform, target[2] + i);
         if (offset < 0) {
            return;
         }

         for (int c = 0; c < Math.min(components, uniform.layout.rows()); c++) {
            this.putNumber(uniform, offset + c * 4, values.get(values.position() + i * components + c));
         }
      }
   }

   public void uniformInt(int location, int value) {
      int[] target = this.decode(location);
      if (target == null) {
         return;
      }

      if (target[0] == 1) {
         this.setSamplerUnit(target[1], target[2], value);
         return;
      }

      if (target[0] == 2) {
         this.setImageUnit(target[1], target[2], value);
         return;
      }

      GlslTranslator.UniformInfo uniform = this.uniforms.get(target[1]);
      int offset = this.elementOffset(uniform, target[2]);
      if (offset >= 0 && !uniform.layout.isMatrix()) {
         this.putNumber(uniform, offset, value);
      }
   }

   public void uniformMatrix(int location, int columns, int rows, boolean transpose, FloatBuffer values) {
      int[] target = this.decode(location);
      if (target == null || values == null || target[0] != 0) {
         return;
      }

      GlslTranslator.UniformInfo uniform = this.uniforms.get(target[1]);
      if (uniform.layout.columns() != columns || uniform.layout.rows() != rows) {
         return;
      }

      int size = columns * rows;
      int count = values.remaining() / size;
      for (int i = 0; i < count; i++) {
         int offset = this.elementOffset(uniform, target[2] + i);
         if (offset < 0) {
            return;
         }

         int base = values.position() + i * size;
         for (int column = 0; column < columns; column++) {
            for (int row = 0; row < rows; row++) {
               float value = transpose ? values.get(base + row * columns + column) : values.get(base + column * rows + row);
               this.uniformData.putFloat(offset + column * 16 + row * 4, value);
            }
         }
      }
   }

   private int elementOffset(GlslTranslator.UniformInfo uniform, int element) {
      if (this.uniformData == null || element >= Math.max(1, uniform.arraySize)) {
         return -1;
      }

      return uniform.offset + element * uniform.layout.stride();
   }

   private void putNumber(GlslTranslator.UniformInfo uniform, int offset, double value) {
      switch (uniform.layout.kind()) {
         case 'f' -> this.uniformData.putFloat(offset, (float)value);
         case 'b' -> this.uniformData.putInt(offset, value != 0.0 ? 1 : 0);
         default -> this.uniformData.putInt(offset, (int)(long)value);
      }
   }

   private int imageElement(int imageIndex, int element) {
      int base = 0;
      for (int i = 0; i < imageIndex; i++) {
         base += Math.max(1, this.images.get(i).arraySize);
      }

      return base + element;
   }

   private void setImageUnit(int imageIndex, int element, int unit) {
      GlslTranslator.ImageInfo image = this.images.get(imageIndex);
      if (element < Math.max(1, image.arraySize) && unit >= 0 && unit < GlImageUnits.MAX_UNITS) {
         this.imageUnits[this.imageElement(imageIndex, element)] = unit;
      }
   }

   public int blockIndex(String name, boolean storage) {
      List<GlslTranslator.BufferBlock> blocks = storage ? this.storageBlocks : this.uniformBlocks;
      for (int i = 0; i < blocks.size(); i++) {
         if (blocks.get(i).name.equals(name)) {
            return i;
         }
      }

      return -1;
   }

   public void blockBinding(int index, int binding, boolean storage) {
      int[] bindings = storage ? this.storageBlockBindings : this.uniformBlockBindings;
      if (index >= 0 && index < bindings.length && binding >= 0 && binding < GlIndexedBuffers.MAX_BINDINGS) {
         bindings[index] = binding;
      }
   }

   public GlslTranslator.BufferBlock block(int index, boolean storage) {
      List<GlslTranslator.BufferBlock> blocks = storage ? this.storageBlocks : this.uniformBlocks;
      return index >= 0 && index < blocks.size() ? blocks.get(index) : null;
   }

   public int blockBindingPoint(int index, boolean storage) {
      int[] bindings = storage ? this.storageBlockBindings : this.uniformBlockBindings;
      return index >= 0 && index < bindings.length ? bindings[index] : 0;
   }

   public int blockCount(boolean storage) {
      return (storage ? this.storageBlocks : this.uniformBlocks).size();
   }

   private void setSamplerUnit(int samplerIndex, int element, int unit) {
      GlslTranslator.SamplerInfo sampler = this.samplers.get(samplerIndex);
      if (element >= Math.max(1, sampler.arraySize)) {
         return;
      }

      if (unit < 0 || unit >= TEXTURE_UNITS) {
         LOGGER.warn("GL program {}: sampler '{}' was set to texture unit {}, outside the {} units the Vulkan layer tracks", this.programId, sampler.name, unit, TEXTURE_UNITS);
         return;
      }

      this.samplerUnits[sampler.binding - this.translation.firstSamplerBinding() + element] = unit;
   }

   private void applyDefaults() {
      for (GlslTranslator.UniformInfo uniform : this.uniforms) {
         if (uniform.defaults == null || this.uniformData == null) {
            continue;
         }

         Std140 layout = uniform.layout;
         for (int column = 0; column < layout.columns(); column++) {
            for (int row = 0; row < layout.rows(); row++) {
               int index = column * layout.rows() + row;
               if (index < uniform.defaults.length) {
                  this.putNumber(uniform, uniform.offset + column * 16 + row * 4, uniform.defaults[index]);
               }
            }
         }
      }
   }

   public boolean bind(VertexFormat format, VertexFormat.Mode mode) {
      if (this.closed) {
         return false;
      }

      GraphicsPipeline pipeline = this.pipeline(format, format, null);
      return pipeline != null && this.bindPipeline(pipeline, mode.asGLMode);
   }

   public void drawArrays(VkGlVertexArray array, int mode, int first, int count, int instances) {
      if (this.closed) {
         return;
      }

      if (isList(mode)) {
         int vertices = count - count % verticesPerPrimitive(mode);
         GlVertexPacker.Layout layout = GlVertexPacker.layout(array, first + count - 1, instances);
         GlVertexCache.Entry cached = GlVertexCache.find(array, layout);
         if (cached != null && vertices > 0 && first + vertices <= cached.vertexCount() && this.prepare(layout, mode)) {
            Renderer.getDrawer().drawCached(cached.vertices(), instanceData(array, layout, instances), instances, first, vertices);
            return;
         }
      }

      this.drawPacked(array, GlVertexPacker.sequence(mode, first, count), instances);
   }

   public void drawElements(VkGlVertexArray array, int mode, int count, int type, long indices, int baseVertex, int instances) {
      if (!this.closed && !this.drawCachedElements(array, mode, count, type, indices, baseVertex, instances)) {
         this.drawPacked(array, GlVertexPacker.elements(array, mode, count, type, indices, baseVertex), instances);
      }
   }

   private boolean drawCachedElements(VkGlVertexArray array, int mode, int count, int type, long offset, int baseVertex, int instances) {
      VkGlBuffer elements = array.elementArray();
      int indexSize = type == GL_UNSIGNED_SHORT ? 2 : type == GL_UNSIGNED_INT ? 4 : 0;
      int indexCount = isList(mode) ? count - count % verticesPerPrimitive(mode) : 0;
      if (elements == null || indexSize == 0 || indexCount == 0 || baseVertex < 0 || offset < 0L || offset % indexSize != 0
         || offset + (long)count * indexSize > elements.size()) {
         return false;
      }

      long last = (long)elements.largestIndex(type, offset, indexCount) + baseVertex;
      if (last >= Integer.MAX_VALUE) {
         return false;
      }

      GlVertexPacker.Layout layout = GlVertexPacker.layout(array, (int)last, instances);
      GlVertexCache.Entry cached = GlVertexCache.find(array, layout);
      if (cached == null || last >= cached.vertexCount() || !this.prepare(layout, mode)) {
         return false;
      }

      Renderer.getDrawer().drawCachedIndexed(cached.vertices(), instanceData(array, layout, instances), instances,
         elements.gpuStorage(), offset, indexSize == 4, indexCount, baseVertex);
      return true;
   }

   public void dispatch(int groupsX, int groupsY, int groupsZ) {
      this.dispatch(commandBuffer -> VK10.vkCmdDispatch(commandBuffer, groupsX, groupsY, groupsZ));
   }

   public void dispatchIndirect(VkGlBuffer arguments, long offset) {
      Buffer buffer = arguments.vulkanStorage();
      if (buffer != null) {
         arguments.markGpuUse(false);
         this.dispatch(commandBuffer -> VK10.vkCmdDispatchIndirect(commandBuffer, buffer.getId(), offset));
      }
   }

   private void dispatch(Consumer<VkCommandBuffer> command) {
      if (this.closed || !this.translation.isCompute()) {
         return;
      }

      if (this.compute == null) {
         this.compute = new DispatchPipeline("gl_program_" + this.programId, this.translation.computeSource(), this.buffers(), this.images());
      }

      Renderer renderer = Renderer.getInstance();
      VkCommandBuffer commandBuffer = renderer.pauseRenderPass();
      try {
         if (this.bindResources(this.compute)) {
            this.compute.bind(commandBuffer);
            DispatchPipeline.barrier(commandBuffer);
            command.accept(commandBuffer);
            DispatchPipeline.barrier(commandBuffer);
         }
      } finally {
         renderer.resumeAfterFlush();
      }
   }

   private void drawPacked(VkGlVertexArray array, GlVertexPacker.Indices indices, int instances) {
      if (this.closed || indices == null) {
         return;
      }

      GlVertexPacker.Layout layout = GlVertexPacker.layout(array, indices.max(), instances);
      int first = this.translation.usesVertexId() ? 0 : indices.min();
      int count = indices.max() - first + 1;
      if (!this.prepare(layout, indices.topology())) {
         return;
      }

      ByteBuffer vertices = MemoryUtil.memCalloc(count, layout.stride());
      boolean wide = count > 65535;
      ByteBuffer indexData = MemoryUtil.memAlloc(indices.data().length * (wide ? 4 : 2));
      try {
         GlVertexPacker.writeVertices(array, layout, first, count, MemoryUtil.memAddress(vertices));
         for (int i = 0; i < indices.data().length; i++) {
            if (wide) {
               indexData.putInt(i * 4, indices.data()[i] - first);
            } else {
               indexData.putShort(i * 2, (short)(indices.data()[i] - first));
            }
         }

         Renderer.getDrawer().drawRaw(vertices, vertices.capacity(), instanceData(array, layout, instances), instances, indexData, indices.data().length, wide);
      } finally {
         MemoryUtil.memFree(vertices);
         MemoryUtil.memFree(indexData);
      }
   }

   private boolean prepare(GlVertexPacker.Layout layout, int topology) {
      GraphicsPipeline pipeline = this.pipeline(layout.key(), null, layout);
      return pipeline != null && this.bindPipeline(pipeline, topology);
   }

   private static ByteBuffer instanceData(VkGlVertexArray array, GlVertexPacker.Layout layout, int instances) {
      if (layout.instanceStride() == 0) {
         return null;
      }

      int size = instances * layout.instanceStride();
      if (instanceScratch == null || instanceScratch.capacity() < size) {
         MemoryUtil.memFree(instanceScratch);
         instanceScratch = MemoryUtil.memAlloc(size * 2);
      }

      instanceScratch.limit(size);
      GlVertexPacker.writeInstances(array, layout, instances, MemoryUtil.memAddress0(instanceScratch));
      return instanceScratch;
   }

   private static boolean isList(int mode) {
      return mode == GlVertexPacker.GL_POINTS || mode == GlVertexPacker.GL_LINES || mode == GlVertexPacker.GL_TRIANGLES;
   }

   private static int verticesPerPrimitive(int mode) {
      return mode == GlVertexPacker.GL_TRIANGLES ? 3 : mode == GlVertexPacker.GL_LINES ? 2 : 1;
   }

   private boolean bindPipeline(GraphicsPipeline pipeline, int topology) {
      if (!this.bindResources(pipeline)) {
         return false;
      }

      VRenderSystem.setPrimitiveTopologyGL(topology);
      Renderer renderer = Renderer.getInstance();
      renderer.bindGraphicsPipeline(pipeline);
      renderer.uploadAndBindUBOs(pipeline);
      return true;
   }

   private boolean bindResources(Pipeline pipeline) {
      this.refreshLegacy();
      for (UBO buffer : pipeline.getBuffers()) {
         if (buffer instanceof GlBufferDescriptor descriptor) {
            int point = switch (descriptor.target) {
               case GlIndexedBuffers.GL_UNIFORM_BUFFER -> this.blockBindingPoint(descriptor.blockIndex, false);
               case GlIndexedBuffers.GL_SHADER_STORAGE_BUFFER -> this.blockBindingPoint(descriptor.blockIndex, true);
               default -> descriptor.blockIndex;
            };
            descriptor.attach(point);
         }
      }

      int imageElement = 0;
      for (ImageDescriptor descriptor : pipeline.getImageDescriptors()) {
         if (descriptor instanceof GlImageDescriptor image) {
            image.setUnit(this.imageUnits[imageElement++]);
            continue;
         }

         int unit = this.samplerUnits[descriptor.getBinding() - this.translation.firstSamplerBinding()];
         descriptor.setImageIdx(unit);
         if (!(descriptor instanceof GlTypedSamplerDescriptor) && VTextureSelector.getImage(unit) == null) {
            VkGlTexture missing = VkGlTexture.getTexture(MissingTextureAtlasSprite.getTexture().getId());
            if (missing == null || missing.getVulkanImage() == null) {
               return false;
            }

            VTextureSelector.bindTexture(unit, missing.getVulkanImage());
         }
      }

      for (ImageDescriptor descriptor : pipeline.getImageDescriptors()) {
         VulkanImage image = descriptor.getImage();
         if (image == null) {
            continue;
         }

         if (descriptor.isStorageImage()) {
            image.generalLayout();
         } else {
            image.readOnlyLayout();
         }
      }

      return true;
   }

   private List<UBO> buffers() {
      List<UBO> buffers = new ArrayList<>();
      if (this.legacyData != null) {
         ManualUBO legacy = new ManualUBO(this.translation.legacyBinding(), STAGES, this.legacyData.capacity() / 4);
         legacy.setSrc(MemoryUtil.memAddress(this.legacyData), this.legacyData.capacity());
         buffers.add(legacy);
      }

      if (this.uniformData != null) {
         ManualUBO uniform = new ManualUBO(this.translation.uniformBinding(), STAGES, this.uniformData.capacity() / 4);
         uniform.setSrc(MemoryUtil.memAddress(this.uniformData), this.uniformData.capacity());
         buffers.add(uniform);
      }

      for (int i = 0; i < this.uniformBlocks.size(); i++) {
         buffers.add(new GlBufferDescriptor(this.uniformBlocks.get(i).name, this.uniformBlocks.get(i).binding, GlIndexedBuffers.GL_UNIFORM_BUFFER, i, false));
      }

      for (int i = 0; i < this.storageBlocks.size(); i++) {
         GlslTranslator.BufferBlock block = this.storageBlocks.get(i);
         buffers.add(new GlBufferDescriptor(block.name, block.binding, GlIndexedBuffers.GL_SHADER_STORAGE_BUFFER, i, !block.readOnly));
      }

      for (GlslTranslator.BufferBlock block : this.atomicBlocks) {
         buffers.add(new GlBufferDescriptor(block.name, block.binding, GlIndexedBuffers.GL_ATOMIC_COUNTER_BUFFER, block.explicitBinding, true));
      }

      return buffers;
   }

   private List<ImageDescriptor> images() {
      List<ImageDescriptor> images = new ArrayList<>();
      for (GlslTranslator.SamplerInfo sampler : this.samplers) {
         for (int i = 0; i < Math.max(1, sampler.arraySize); i++) {
            images.add(GlTypedTexture.needsTypedDescriptor(sampler.type)
               ? new GlTypedSamplerDescriptor(sampler.binding + i, sampler.type, sampler.name)
               : new ImageDescriptor(sampler.binding + i, "sampler2D", sampler.name, 0, 1));
         }
      }

      for (GlslTranslator.ImageInfo image : this.images) {
         for (int i = 0; i < Math.max(1, image.arraySize); i++) {
            images.add(new GlImageDescriptor(image.binding + i, image.type, image.name));
         }
      }

      return images;
   }

   private GraphicsPipeline pipeline(Object key, VertexFormat format, GlVertexPacker.Layout raw) {
      GraphicsPipeline pipeline = this.pipelines.get(key);
      if (pipeline != null || this.failedLayouts.contains(key)) {
         return pipeline;
      }

      String vertexSource = vertexSource(this.translation,
         raw != null ? this.translation.vertexSource(InputLayout.raw(raw.kinds())) : this.translation.vertexSource(format));
      try {
         Pipeline.Builder builder = new Pipeline.Builder(format, "gl_program_" + this.programId);
         if (raw != null) {
            builder.setRawVertexInput(raw.stride(), raw.instanceStride(), raw.locations(), raw.formats(), raw.offsets(), raw.perInstance());
         }
         builder.setUniforms(this.buffers(), this.images());
         builder.setShaderSrc(SPIRVUtils.ShaderKind.VERTEX_SHADER, vertexSource);
         builder.setShaderSrc(SPIRVUtils.ShaderKind.FRAGMENT_SHADER, this.translation.fragmentSource());
         if (this.translation.hasGeometry()) {
            builder.setShaderSrc(SPIRVUtils.ShaderKind.GEOMETRY_SHADER, GlslPatcher.remapGeometryDepth(this.translation.geometrySource()));
         }

         pipeline = builder.createGraphicsPipeline();
         this.pipelines.put(key, pipeline);
         return pipeline;
      } catch (RuntimeException e) {
         this.failedLayouts.add(key);
         LOGGER.error("GL program {} could not be built for vertex layout {}", this.programId, format != null ? format.getElementAttributeNames() : key, e);
         LOGGER.debug("Converted vertex source:\n{}", vertexSource);
         return null;
      }
   }

   private int topDownSamplers() {
      int mask = 0;
      for (int i = 0; i < Math.min(32, this.samplerUnits.length); i++) {
         VulkanImage image = VTextureSelector.getImage(this.samplerUnits[i]);
         if (image != null && image.topDown) {
            mask |= 1 << i;
         }
      }

      return mask;
   }

   private void refreshLegacy() {
      if (this.legacyData == null) {
         return;
      }

      for (LegacyUniform uniform : this.translation.legacyUniforms()) {
         int offset = this.translation.legacyOffset(uniform);
         switch (uniform) {
            case MODEL_VIEW -> this.putMatrix(offset, this.load(VRenderSystem.getModelViewMatrix()));
            case PROJECTION -> this.putMatrix(offset, this.scratch.set(VRenderSystem.getGlProjection()));
            case MVP -> this.putMatrix(offset, this.mvp());
            case MODEL_VIEW_INVERSE -> this.putMatrix(offset, this.load(VRenderSystem.getModelViewMatrix()).invert());
            case PROJECTION_INVERSE -> this.putMatrix(offset, this.scratch.set(VRenderSystem.getGlProjection()).invert());
            case MVP_INVERSE -> this.putMatrix(offset, this.mvp().invert());
            case MODEL_VIEW_TRANSPOSE -> this.putMatrix(offset, this.load(VRenderSystem.getModelViewMatrix()).transpose());
            case PROJECTION_TRANSPOSE -> this.putMatrix(offset, this.scratch.set(VRenderSystem.getGlProjection()).transpose());
            case MVP_TRANSPOSE -> this.putMatrix(offset, this.mvp().transpose());
            case MODEL_VIEW_INVERSE_TRANSPOSE -> this.putMatrix(offset, this.load(VRenderSystem.getModelViewMatrix()).invert().transpose());
            case PROJECTION_INVERSE_TRANSPOSE -> this.putMatrix(offset, this.scratch.set(VRenderSystem.getGlProjection()).invert().transpose());
            case MVP_INVERSE_TRANSPOSE -> this.putMatrix(offset, this.mvp().invert().transpose());
            case ORIENTATION -> {
               this.legacyData.putInt(offset, this.topDownSamplers());
               this.legacyData.putInt(offset + 4, VkGlFramebuffer.topDownHeight());
            }
            case NORMAL -> {
               this.normal.set(this.load(VRenderSystem.getModelViewMatrix())).invert().transpose();
               for (int column = 0; column < 3; column++) {
                  for (int row = 0; row < 3; row++) {
                     this.legacyData.putFloat(offset + column * 16 + row * 4, this.normal.get(column, row));
                  }
               }
            }
            case TEXTURE -> {
               this.putMatrix(offset, this.load(VRenderSystem.getTextureMatrix()));
               this.scratch.identity();
               for (int i = 1; i < uniform.arraySize; i++) {
                  this.scratch.get(offset + i * 64, this.legacyData);
               }
            }
            case FOG_COLOR -> {
               MappedBuffer color = VRenderSystem.getShaderFogColor();
               for (int i = 0; i < 4; i++) {
                  this.legacyData.putFloat(offset + i * 4, color.getFloat(i * 4));
               }
            }
            case FOG_START -> this.legacyData.putFloat(offset, RenderSystem.getShaderFogStart());
            case FOG_END -> this.legacyData.putFloat(offset, RenderSystem.getShaderFogEnd());
            case FOG_DENSITY -> this.legacyData.putFloat(offset, 1.0F);
            case LIGHT0_DIRECTION -> this.putVector3(offset, VRenderSystem.lightDirection0);
            case LIGHT1_DIRECTION -> this.putVector3(offset, VRenderSystem.lightDirection1);
            case FOG_SCALE -> {
               float range = RenderSystem.getShaderFogEnd() - RenderSystem.getShaderFogStart();
               this.legacyData.putFloat(offset, range == 0.0F ? 0.0F : 1.0F / range);
            }
         }
      }
   }

   private void putVector3(int offset, MappedBuffer vector) {
      for (int i = 0; i < 3; i++) {
         this.legacyData.putFloat(offset + i * 4, vector.getFloat(i * 4));
      }
   }

   private Matrix4f mvp() {
      this.product.set(VRenderSystem.getGlProjection());
      return this.product.mul(this.load(VRenderSystem.getModelViewMatrix()));
   }

   private Matrix4f load(MappedBuffer buffer) {
      for (int i = 0; i < 16; i++) {
         this.matrixValues[i] = buffer.getFloat(i * 4);
      }

      return this.scratch.set(this.matrixValues);
   }

   private void putMatrix(int offset, Matrix4f matrix) {
      matrix.get(offset, this.legacyData);
   }

   public void close() {
      if (this.closed) {
         return;
      }

      this.closed = true;
      for (GraphicsPipeline pipeline : this.pipelines.values()) {
         pipeline.scheduleCleanUp();
      }

      this.pipelines.clear();
      if (this.compute != null) {
         this.compute.scheduleCleanUp();
      }

      ByteBuffer uniform = this.uniformData;
      ByteBuffer legacy = this.legacyData;
      MemoryManager.getInstance().addFrameOp(() -> {
         if (uniform != null) {
            MemoryUtil.memFree(uniform);
         }

         if (legacy != null) {
            MemoryUtil.memFree(legacy);
         }
      });
   }
}
