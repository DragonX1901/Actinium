package net.vulkanmod.mixin.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.preprocessor.GlslPreprocessor;
import com.mojang.blaze3d.shaders.Program;
import com.mojang.blaze3d.shaders.ProgramManager;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.shaders.Program.Type;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat.Mode;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import net.actinium.core.GlslPatcher;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.vulkanmod.Initializer;
import net.vulkanmod.gl.GlProgramConverter;
import net.vulkanmod.gl.VkGlProgram;
import net.vulkanmod.interfaces.ShaderMixed;
import net.vulkanmod.render.shader.ShaderLoadUtil;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.VRenderSystem;
import net.vulkanmod.vulkan.shader.GraphicsPipeline;
import net.vulkanmod.vulkan.shader.Pipeline;
import net.vulkanmod.vulkan.shader.PipelineConfig;
import net.vulkanmod.vulkan.shader.SPIRVUtils;
import net.vulkanmod.vulkan.shader.converter.GLSLParser;
import net.vulkanmod.vulkan.shader.converter.Lexer;
import net.vulkanmod.vulkan.shader.converter.UniformBlock;
import net.vulkanmod.vulkan.shader.descriptor.ImageDescriptor;
import net.vulkanmod.vulkan.shader.descriptor.UBO;
import net.vulkanmod.vulkan.texture.VTextureSelector;
import net.vulkanmod.vulkan.util.MappedBuffer;
import org.apache.commons.io.IOUtils;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ShaderInstance.class)
public abstract class ShaderInstanceM implements ShaderMixed {
   @Shadow
   @Final
   private Map<String, Uniform> uniformMap;
   @Shadow
   @Final
   private String name;
   @Shadow
   @Final
   @Nullable
   public Uniform MODEL_VIEW_MATRIX;
   @Shadow
   @Final
   @Nullable
   public Uniform PROJECTION_MATRIX;
   @Shadow
   @Final
   @Nullable
   public Uniform COLOR_MODULATOR;
   @Shadow
   @Final
   @Nullable
   public Uniform LINE_WIDTH;
   @Shadow
   @Final
   @Nullable
   public Uniform GLINT_ALPHA;
   @Shadow
   @Final
   @Nullable
   public Uniform FOG_START;
   @Shadow
   @Final
   @Nullable
   public Uniform FOG_END;
   @Shadow
   @Final
   @Nullable
   public Uniform FOG_COLOR;
   @Shadow
   @Final
   @Nullable
   public Uniform FOG_SHAPE;
   @Shadow
   @Final
   @Nullable
   public Uniform TEXTURE_MATRIX;
   @Shadow
   @Final
   @Nullable
   public Uniform GAME_TIME;
   @Shadow
   @Final
   @Nullable
   public Uniform SCREEN_SIZE;
   @Shadow
   @Final
   private Map<String, Object> samplerMap;
   @Shadow
   @Final
   private List<Integer> samplerLocations;
   @Shadow
   @Final
   private List<String> samplerNames;
   @Shadow
   @Final
   private List<Uniform> uniforms;
   @Shadow
   @Final
   private VertexFormat vertexFormat;
   @Shadow
   @Final
   private int programId;
   @Shadow
   private static int lastProgramId;
   @Unique
   private static final Pattern STORAGE_BLOCK = Pattern.compile("\\bbuffer\\s+\\w+\\s*\\{");
   @Unique
   private String vsPath;
   @Unique
   private String fsName;
   @Unique
   private GraphicsPipeline pipeline;
   @Unique
   boolean doUniformUpdate = false;
   @Unique
   private boolean reportedMissing;
   @Unique
   private boolean glProgram;
   @Unique
   private boolean ownsGlProgram;
   @Unique
   private Map<String, UniformBlock.Field> uniformDefaults = Map.of();
   @Unique
   private final List<ByteBuffer> fallbackUniforms = new ArrayList<>();

   @Override
   public GraphicsPipeline getPipeline() {
      return this.pipeline;
   }

   @Inject(method = "<init>(Lnet/minecraft/server/packs/resources/ResourceProvider;Lnet/minecraft/resources/ResourceLocation;Lcom/mojang/blaze3d/vertex/VertexFormat;)V", at = @At("RETURN"))
   private void create(ResourceProvider resourceProvider, ResourceLocation location, VertexFormat format, CallbackInfo ci) {
      VkGlProgram program = VkGlProgram.getProgram(this.programId);
      if (program == null || program.isRaw()) {
         this.glProgram = true;
         this.doUniformUpdate = true;
         return;
      }

      if (ShaderLoadUtil.REMAPPED_SHADERS.contains("core/" + this.name)) {
         this.createPipeline("core/", this.name, format);
      } else {
         this.createLegacyShader(resourceProvider, format);
      }

      if (!this.glProgram) {
         program.bindPipeline(this.pipeline);
      }
   }

   @WrapOperation(
      method = "<init>(Lnet/minecraft/server/packs/resources/ResourceProvider;Lnet/minecraft/resources/ResourceLocation;Lcom/mojang/blaze3d/vertex/VertexFormat;)V",
      at = @At(
         value = "INVOKE",
         target = "Lnet/minecraft/client/renderer/ShaderInstance;getOrCreate(Lnet/minecraft/server/packs/resources/ResourceProvider;Lcom/mojang/blaze3d/shaders/Program$Type;Ljava/lang/String;)Lcom/mojang/blaze3d/shaders/Program;"
      )
   )
   private Program loadNames(ResourceProvider resourceProvider, Type type, String name, Operation<Program> original) {
      String path;
      if (this.name.contains(String.valueOf(':'))) {
         ResourceLocation location = ResourceLocation.tryParse(name);
         path = location.withPath("shaders/core/%s".formatted(location.getPath())).toString();
      } else {
         path = "shaders/core/%s".formatted(name);
      }

      switch (type) {
         case VERTEX:
            this.vsPath = path;
            break;
         case FRAGMENT:
            this.fsName = path;
      }

      return new Program(type, -1, name);
   }

   @WrapOperation(method = "<init>(Lnet/minecraft/server/packs/resources/ResourceProvider;Lnet/minecraft/resources/ResourceLocation;Lcom/mojang/blaze3d/vertex/VertexFormat;)V", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/shaders/Uniform;glBindAttribLocation(IILjava/lang/CharSequence;)V"))
   private void bindAttr(int program, int index, CharSequence name, Operation<Void> original) {
   }

   @Overwrite
   public void close() {
      if (this.pipeline != null) {
         this.pipeline.cleanUp();
      }

      if (this.ownsGlProgram) {
         VkGlProgram.glDeleteProgram(this.programId);
      }

      this.fallbackUniforms.forEach(MemoryUtil::memFree);
      this.fallbackUniforms.clear();
   }

   @Overwrite
   public void apply() {
      if (this.glProgram) {
         ProgramManager.glUseProgram(this.programId);
         lastProgramId = this.programId;
      }

      if (this.doUniformUpdate) {
         int activeTexture = GlStateManager._getActiveTexture();
         for (int j = 0; j < this.samplerLocations.size(); j++) {
            String string = this.samplerNames.get(j);
            if (this.samplerMap.get(string) != null) {
               Object object = this.samplerMap.get(string);
               int texId = -1;
               if (object instanceof RenderTarget) {
                  texId = ((RenderTarget)object).getColorTextureId();
               } else if (object instanceof AbstractTexture) {
                  texId = ((AbstractTexture)object).getId();
               } else if (object instanceof Integer) {
                  texId = (Integer)object;
               }

               if (texId != -1) {
                  if (this.glProgram) {
                     RenderSystem.activeTexture(33984 + j);
                     RenderSystem.bindTexture(texId);
                  } else {
                     VRenderSystem.setShaderTexture(j, texId);
                  }
               }
            }
         }

         RenderSystem.activeTexture(activeTexture);
         for (Uniform uniform : this.uniforms) {
            uniform.upload();
         }
      }

      if (this.glProgram) {
         return;
      }

      if (this.programId != lastProgramId || this.programId != VkGlProgram.getBoundProgramId()) {
         ProgramManager.glUseProgram(this.programId);
         lastProgramId = this.programId;
      }

      this.bindPipeline();
   }

   @Shadow
   public abstract void setSampler(String name, Object value);

   @Overwrite
   public void setDefaultUniforms(Mode mode, Matrix4f modelView, Matrix4f projection, Window window) {
      VRenderSystem.restoreShaderTextures();
      if (this.doUniformUpdate) {
         if (this.glProgram) {
            for (int i = 0; i < 12; i++) {
               this.setSampler("Sampler" + i, RenderSystem.getShaderTexture(i));
            }
         }

         if (this.MODEL_VIEW_MATRIX != null) {
            this.MODEL_VIEW_MATRIX.set(modelView);
         }

         if (this.PROJECTION_MATRIX != null) {
            this.PROJECTION_MATRIX.set(projection);
         }

         if (this.COLOR_MODULATOR != null) {
            this.COLOR_MODULATOR.set(RenderSystem.getShaderColor());
         }

         if (this.GLINT_ALPHA != null) {
            this.GLINT_ALPHA.set(RenderSystem.getShaderGlintAlpha());
         }

         if (this.FOG_START != null) {
            this.FOG_START.set(RenderSystem.getShaderFogStart());
         }

         if (this.FOG_END != null) {
            this.FOG_END.set(RenderSystem.getShaderFogEnd());
         }

         if (this.FOG_COLOR != null) {
            this.FOG_COLOR.set(RenderSystem.getShaderFogColor());
         }

         if (this.FOG_SHAPE != null) {
            this.FOG_SHAPE.set(RenderSystem.getShaderFogShape().getIndex());
         }

         if (this.TEXTURE_MATRIX != null) {
            this.TEXTURE_MATRIX.set(RenderSystem.getTextureMatrix());
         }

         if (this.GAME_TIME != null) {
            this.GAME_TIME.set(RenderSystem.getShaderGameTime());
         }

         if (this.SCREEN_SIZE != null) {
            this.SCREEN_SIZE.set((float)window.getWidth(), (float)window.getHeight());
         }

         if (this.LINE_WIDTH != null && (mode == Mode.LINES || mode == Mode.LINE_STRIP)) {
            this.LINE_WIDTH.set(RenderSystem.getShaderLineWidth());
         }

         RenderSystem.setupShaderLights((ShaderInstance)(Object)this);
      }
   }

   @Overwrite
   public void clear() {
      if (this.glProgram) {
         ProgramManager.glUseProgram(0);
         lastProgramId = -1;
      }
   }

   @Unique
   private void bindPipeline() {
      Renderer renderer = Renderer.getInstance();
      if (this.pipeline == null) {
         if (!this.reportedMissing) {
            this.reportedMissing = true;
            Initializer.LOGGER.error("Shader {} did not convert, so nothing drawn with it will show", this.name);
         }

         renderer.clearDrawPipeline();
         return;
      }

      VTextureSelector.bindShaderTextures(this.pipeline);
      renderer.bindGraphicsPipeline(this.pipeline);
      renderer.uploadAndBindUBOs(this.pipeline);
   }

   @Override
   public boolean usesGlProgram() {
      return this.glProgram;
   }

   @Override
   public void setupUniformSuppliers(UBO ubo) {
      for (net.vulkanmod.vulkan.shader.layout.Uniform vUniform : ubo.getUniforms()) {
         Uniform uniform = this.uniformMap.get(vUniform.getName());
         ByteBuffer byteBuffer;
         if (uniform == null) {
            int size = vUniform.getSize();
            byteBuffer = MemoryUtil.memCalloc(size * 4);
            this.fallbackUniforms.add(byteBuffer);
            UniformBlock.Field field = this.uniformDefaults.get(vUniform.getName());
            if (field == null || !field.writeDefault(MemoryUtil.memAddress(byteBuffer), size * 4)) {
               Initializer.LOGGER.debug("Shader {} declares {} without a value; it reads as zero", this.name, vUniform.getName());
            }
         } else if (uniform.getType() <= 3) {
            byteBuffer = MemoryUtil.memByteBuffer(uniform.getIntBuffer());
         } else {
            if (uniform.getType() > 10) {
               throw new RuntimeException("out of bounds value for uniform " + uniform);
            }

            byteBuffer = MemoryUtil.memByteBuffer(uniform.getFloatBuffer());
         }

         MappedBuffer mappedBuffer = MappedBuffer.createFromBuffer(byteBuffer);
         Supplier<MappedBuffer> supplier = () -> mappedBuffer;
         vUniform.setSupplier(supplier);
      }
   }

   @Override
   public Supplier<MappedBuffer> getUniformSupplier(String name) {
      Uniform uniform1 = this.uniformMap.get(name);
      if (uniform1 == null) {
         Initializer.LOGGER.error(String.format("Error: field %s not present in uniform map", name));
         return null;
      }

      ByteBuffer byteBuffer;
      if (uniform1.getType() <= 3) {
         byteBuffer = MemoryUtil.memByteBuffer(uniform1.getIntBuffer());
      } else {
         if (uniform1.getType() > 10) {
            throw new RuntimeException("out of bounds value for uniform " + uniform1);
         }

         byteBuffer = MemoryUtil.memByteBuffer(uniform1.getFloatBuffer());
      }

      MappedBuffer mappedBuffer = MappedBuffer.createFromBuffer(byteBuffer);
      return () -> mappedBuffer;
   }

   @Override
   public void setDoUniformsUpdate() {
      this.doUniformUpdate = true;
   }

   @Override
   public void setPipeline(GraphicsPipeline graphicsPipeline) {
      this.pipeline = graphicsPipeline;
   }

   @Unique
   private void convertLegacyShader(String vshSrc, String fshSrc, VertexFormat format) {
      Pipeline.Builder builder = new Pipeline.Builder(format, this.name);
      Lexer lexer = new Lexer(vshSrc);
      GLSLParser parser = new GLSLParser();
      parser.setVertexFormat(format);

      try {
         parser.parse(lexer, GLSLParser.Stage.VERTEX);
         lexer = new Lexer(fshSrc);
         parser.parse(lexer, GLSLParser.Stage.FRAGMENT);
      } catch (Exception e) {
         throw new RuntimeException("Caught exception while parsing: %s".formatted(this.name), e);
      }

      UBO[] ubos = parser.createUBOs();
      List<ImageDescriptor> samplers = parser.getSamplerList();
      this.uniformDefaults = parser.getUniformDefaults();
      for (UBO ubo : ubos) {
         this.setupUniformSuppliers(ubo);
      }

      String vshProcessed = GlslPatcher.remapDepthRange(parser.getOutput(GLSLParser.Stage.VERTEX));
      String fshProcessed = parser.getOutput(GLSLParser.Stage.FRAGMENT);
      builder.setUniforms(List.of(ubos), samplers);
      builder.setVertexInputs(parser.getVertexInputs());
      builder.setShaderSrc(SPIRVUtils.ShaderKind.VERTEX_SHADER, vshProcessed);
      builder.setShaderSrc(SPIRVUtils.ShaderKind.FRAGMENT_SHADER, fshProcessed);

      for (ImageDescriptor imageDescriptor : samplers) {
         imageDescriptor.setImageIdx(VTextureSelector.getTextureIdx(imageDescriptor.name));
      }

      builder.orientSamplers();
      this.pipeline = builder.createGraphicsPipeline();
      this.doUniformUpdate = true;
   }

   @Unique
   private void linkGlProgram(String vertexSource, String fragmentSource) {
      GlProgramConverter converter = VkGlProgram.linkSources(this.programId, vertexSource, fragmentSource);
      this.ownsGlProgram = true;
      this.glProgram = true;
      this.doUniformUpdate = true;

      for (Uniform uniform : this.uniforms) {
         uniform.setLocation(converter.uniformLocation(uniform.getName()));
      }

      for (int i = 0; i < this.samplerNames.size(); i++) {
         converter.uniformInt(converter.uniformLocation(this.samplerNames.get(i)), i);
      }
   }

   @Unique
   private void createPipeline(String sPath, String name, VertexFormat format) {
      Pipeline.Builder builder = new Pipeline.Builder(format, name);
      builder.setUniformSupplierGetter(info -> this.getUniformSupplier(info.name));
      String path = ShaderLoadUtil.resolveShaderPath(sPath);
      JsonObject config = ShaderLoadUtil.getJsonConfig(path, name);
      PipelineConfig pipelineConfig = PipelineConfig.fromJson(name, config);
      builder.applyConfig(pipelineConfig);
      builder.setShaderSrc(
         SPIRVUtils.ShaderKind.VERTEX_SHADER,
         ShaderLoadUtil.loadShader(path, "%s.vsh".formatted(pipelineConfig.shaderPaths.get(SPIRVUtils.ShaderKind.VERTEX_SHADER)))
      );
      builder.setShaderSrc(
         SPIRVUtils.ShaderKind.FRAGMENT_SHADER,
         ShaderLoadUtil.loadShader(path, "%s.fsh".formatted(pipelineConfig.shaderPaths.get(SPIRVUtils.ShaderKind.FRAGMENT_SHADER)))
      );
      builder.orientSamplers();
      GraphicsPipeline pipeline = builder.createGraphicsPipeline();
      this.pipeline = pipeline;
   }

   @Unique
   private void createLegacyShader(ResourceProvider resourceProvider, VertexFormat format) {
      try {
         String vertPath = this.vsPath + ".vsh";
         Resource resource = resourceProvider.getResourceOrThrow(ResourceLocation.tryParse(vertPath));
         InputStream inputStream = resource.open();
         String vshSrc = IOUtils.toString(inputStream, StandardCharsets.UTF_8);
         String fragPath = this.fsName + ".fsh";
         resource = resourceProvider.getResourceOrThrow(ResourceLocation.tryParse(fragPath));
         inputStream = resource.open();
         String fshSrc = IOUtils.toString(inputStream, StandardCharsets.UTF_8);
         String vsPath = "shaders/core/" + vertPath;
         String fsPath = "shaders/core/" + fragPath;
         GlslPreprocessor glslPreprocessor = ShaderLoadUtil.createPreprocessor(resourceProvider, ResourceLocation.tryParse("shaders/include/"), vsPath);
         vshSrc = String.join("", glslPreprocessor.process(vshSrc));
         glslPreprocessor = ShaderLoadUtil.createPreprocessor(resourceProvider, ResourceLocation.tryParse("shaders/include/"), fsPath);
         fshSrc = String.join("", glslPreprocessor.process(fshSrc));
         // Only the full converter counts gl_FragCoord from the bottom, as GL does.
         if (format == DefaultVertexFormat.BLIT_SCREEN || fshSrc.contains("gl_FragCoord") || STORAGE_BLOCK.matcher(vshSrc).find() || STORAGE_BLOCK.matcher(fshSrc).find()) {
            this.linkGlProgram(vshSrc, fshSrc);
            return;
         }

         try {
            this.convertLegacyShader(vshSrc, fshSrc, format);
         } catch (RuntimeException e) {
            Initializer.LOGGER.info("Shader {} needs the full OpenGL converter: {}", this.name, e.getMessage());
            this.linkGlProgram(vshSrc, fshSrc);
         }
      } catch (Exception e) {
         Initializer.LOGGER.error("Error on shader {} conversion/compilation", this.name);
         e.printStackTrace();
      }
   }
}
