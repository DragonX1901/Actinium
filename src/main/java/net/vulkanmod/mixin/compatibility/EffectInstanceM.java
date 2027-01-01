package net.vulkanmod.mixin.compatibility;

import net.vulkanmod.interfaces.PostEffect;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.BlendMode;
import com.mojang.blaze3d.shaders.EffectProgram;
import com.mojang.blaze3d.shaders.ProgramManager;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.shaders.Program.Type;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.minecraft.client.renderer.EffectInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.vulkanmod.Initializer;
import net.vulkanmod.gl.GlProgramConverter;
import net.vulkanmod.gl.VkGlProgram;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.memory.MemoryManager;
import net.vulkanmod.vulkan.shader.GraphicsPipeline;
import net.vulkanmod.vulkan.shader.Pipeline;
import net.vulkanmod.vulkan.shader.SPIRVUtils;
import net.vulkanmod.vulkan.shader.converter.GLSLParser;
import net.vulkanmod.vulkan.shader.converter.Lexer;
import net.vulkanmod.vulkan.shader.converter.UniformBlock;
import net.vulkanmod.vulkan.shader.descriptor.ImageDescriptor;
import net.vulkanmod.vulkan.shader.descriptor.UBO;
import net.vulkanmod.vulkan.util.MappedBuffer;
import org.apache.commons.io.IOUtils;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.At.Shift;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

@Mixin(EffectInstance.class)
public class EffectInstanceM implements PostEffect {
   @Shadow
   @Final
   private Map<String, Uniform> uniformMap;
   @Shadow
   @Final
   private List<Uniform> uniforms;
   @Shadow
   private boolean dirty;
   @Shadow
   private static EffectInstance lastAppliedEffect;
   @Shadow
   @Final
   private BlendMode blend;
   @Shadow
   private static int lastProgramId;
   @Shadow
   @Final
   private int programId;
   @Shadow
   @Final
   private List<Integer> samplerLocations;
   @Shadow
   @Final
   private List<String> samplerNames;
   @Shadow
   @Final
   private Map<String, IntSupplier> samplerMap;
   @Shadow
   @Final
   private String name;
   @Unique
   private final List<ByteBuffer> fallbackUniforms = new ArrayList<>();
   @Unique
   private static GraphicsPipeline lastPipeline;
   @Unique
   private GraphicsPipeline pipeline;
   @Unique
   private GlProgramConverter converter;

   @Inject(
      method = "<init>",
      at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/EffectInstance;updateLocations()V", shift = Shift.AFTER),
      locals = LocalCapture.CAPTURE_FAILHARD
   )
   private void inj(
      ResourceProvider resourceProvider,
      String string,
      CallbackInfo ci,
      ResourceLocation id,
      ResourceLocation resourceLocation,
      Resource resource,
      Reader reader,
      JsonObject jsonObject,
      String string2,
      String string3
   ) {
      this.createShaders(resourceProvider, string2, string3);
   }

   @WrapOperation(
      method = "<init>",
      at = @At(
         value = "INVOKE",
         target = "Lnet/minecraft/client/renderer/EffectInstance;getOrCreate(Lnet/minecraft/server/packs/resources/ResourceProvider;Lcom/mojang/blaze3d/shaders/Program$Type;Ljava/lang/String;)Lcom/mojang/blaze3d/shaders/EffectProgram;"
      )
   )
   private EffectProgram redirectShader(ResourceProvider resourceProvider, Type type, String string, Operation<EffectProgram> original) {
      return new EffectProgram(type, -1, string);
   }

   @Override
   public boolean actinium$readsInput() {
      return this.samplerNames.contains("DiffuseSampler");
   }

   @Overwrite
   public void close() {
      for (Uniform uniform : this.uniforms) {
         uniform.close();
      }

      if (this.pipeline != null) {
         this.pipeline.scheduleCleanUp();
      } else {
         VkGlProgram.glDeleteProgram(this.programId);
      }

      ByteBuffer[] buffers = this.fallbackUniforms.toArray(new ByteBuffer[0]);
      this.fallbackUniforms.clear();
      if (buffers.length > 0) {
         MemoryManager.getInstance().addFrameOp(() -> {
            for (ByteBuffer buffer : buffers) {
               MemoryUtil.memFree(buffer);
            }
         });
      }
   }

   private void createShaders(ResourceProvider resourceManager, String vertexShader, String fragShader) {
      try {
         String[] vshPathInfo = this.decompose(vertexShader, ':');
         ResourceLocation vshLocation = ResourceLocation.fromNamespaceAndPath(vshPathInfo[0], "shaders/program/" + vshPathInfo[1] + ".vsh");
         Resource resource = resourceManager.getResourceOrThrow(vshLocation);
         InputStream inputStream = resource.open();
         String vshSrc = IOUtils.toString(inputStream, StandardCharsets.UTF_8);
         String[] fshPathInfo = this.decompose(fragShader, ':');
         ResourceLocation fshLocation = ResourceLocation.fromNamespaceAndPath(fshPathInfo[0], "shaders/program/" + fshPathInfo[1] + ".fsh");
         resource = resourceManager.getResourceOrThrow(fshLocation);
         inputStream = resource.open();
         String fshSrc = IOUtils.toString(inputStream, StandardCharsets.UTF_8);
         if (fshPathInfo[0].equals("minecraft") || !this.linkGlProgram(vshSrc, fshSrc)) {
            this.convertShaders(vshSrc, fshSrc);
         }
      } catch (IOException e) {
         throw new RuntimeException(e);
      }
   }

   @Unique
   private void convertShaders(String vshSrc, String fshSrc) {
      VertexFormat format = DefaultVertexFormat.POSITION;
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
      Map<String, UniformBlock.Field> defaults = parser.getUniformDefaults();
      for (UBO ubo : ubos) {
         this.setupUniformSuppliers(ubo, defaults);
      }

      String vshProcessed = parser.getOutput(GLSLParser.Stage.VERTEX);
      String fshProcessed = parser.getOutput(GLSLParser.Stage.FRAGMENT);
      builder.setUniforms(List.of(ubos), samplers);
      builder.setShaderSrc(SPIRVUtils.ShaderKind.VERTEX_SHADER, vshProcessed);
      builder.setShaderSrc(SPIRVUtils.ShaderKind.FRAGMENT_SHADER, fshProcessed);
      this.pipeline = builder.createGraphicsPipeline();
      VkGlProgram program = VkGlProgram.getProgram(this.programId);
      program.bindPipeline(this.pipeline);
   }

   @Unique
   private boolean linkGlProgram(String vshSrc, String fshSrc) {
      try {
         this.converter = VkGlProgram.linkSources(this.programId, vshSrc, fshSrc);
      } catch (RuntimeException e) {
         Initializer.LOGGER.warn("Post effect {} uses the simple shader converter: {}", this.name, e.getMessage());
         return false;
      }

      for (Uniform uniform : this.uniforms) {
         uniform.setLocation(this.converter.uniformLocation(uniform.getName()));
      }

      for (int i = 0; i < this.samplerLocations.size(); i++) {
         this.samplerLocations.set(i, this.converter.uniformLocation(this.samplerNames.get(i)));
      }

      return true;
   }

   @Unique
   private void setupUniformSuppliers(UBO ubo, Map<String, UniformBlock.Field> defaults) {
      for (net.vulkanmod.vulkan.shader.layout.Uniform v_uniform : ubo.getUniforms()) {
         Uniform uniform = this.uniformMap.get(v_uniform.getName());
         ByteBuffer byteBuffer;
         if (uniform == null) {
            int size = v_uniform.getSize() * 4;
            byteBuffer = MemoryUtil.memCalloc(size);
            this.fallbackUniforms.add(byteBuffer);
            UniformBlock.Field field = defaults.get(v_uniform.getName());
            if (field != null) {
               field.writeDefault(MemoryUtil.memAddress(byteBuffer), size);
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
         v_uniform.setSupplier(supplier);
      }
   }

   @Unique
   private String[] decompose(String string, char c) {
      String[] strings = new String[]{"minecraft", string};
      int i = string.indexOf(c);
      if (i >= 0) {
         strings[1] = string.substring(i + 1);
         if (i >= 1) {
            strings[0] = string.substring(0, i);
         }
      }

      return strings;
   }

   @Overwrite
   public void apply() {
      this.dirty = false;
      this.blend.apply();
      ProgramManager.glUseProgram(this.programId);
      Renderer renderer = Renderer.getInstance();
      if (this.pipeline != null && this.pipeline != lastPipeline) {
         renderer.bindGraphicsPipeline(this.pipeline);
         lastPipeline = this.pipeline;
      }

      for (int i = 0; i < this.samplerLocations.size(); i++) {
         String string = this.samplerNames.get(i);
         IntSupplier intSupplier = this.samplerMap.get(string);
         if (intSupplier != null) {
            RenderSystem.activeTexture(33984 + i);
            int j = intSupplier.getAsInt();
            if (j != -1) {
               RenderSystem.bindTexture(j);
               Uniform.uploadInteger(this.samplerLocations.get(i), i);
            }
         }
      }

      for (Uniform uniform : this.uniforms) {
         uniform.upload();
      }

      if (this.pipeline != null) {
         renderer.uploadAndBindUBOs(this.pipeline);
      }
   }

   @Overwrite
   public void clear() {
      RenderSystem.assertOnRenderThread();
      ProgramManager.glUseProgram(0);
      lastProgramId = -1;
      lastAppliedEffect = null;
      lastPipeline = null;

      for (int i = 0; i < this.samplerLocations.size(); i++) {
         if (this.samplerMap.get(this.samplerNames.get(i)) != null) {
            GlStateManager._activeTexture(33984 + i);
            GlStateManager._bindTexture(0);
         }
      }
   }
}
