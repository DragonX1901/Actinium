package net.actinium.mixin.compat;

import com.mojang.blaze3d.shaders.Program;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.shaders.Program.Type;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.actinium.compat.CompatFeature;
import net.actinium.compat.veil.ShaderVariants;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.ext.ShaderInstanceExtension;
import foundry.veil.impl.client.render.dynamicbuffer.VanillaShaderCompiler;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ShaderInstance.class)
public abstract class VeilShaderInstanceMixin implements ShaderInstanceExtension, ShaderVariants.Host {
   @Shadow
   @Final
   private String name;
   @Shadow
   @Final
   private int programId;
   @Shadow
   @Final
   private VertexFormat vertexFormat;
   @Shadow
   @Final
   private Program vertexProgram;
   @Shadow
   @Final
   private Program fragmentProgram;
   @Shadow
   @Final
   public Map<String, Uniform> uniformMap;
   @Shadow
   @Final
   private Map<String, Object> samplerMap;
   @Unique
   private ShaderVariants actinium$variants;

   @Override
   public ShaderVariants actinium$variants() {
      if (this.actinium$variants == null) {
         this.actinium$variants = new ShaderVariants(this);
      }

      return this.actinium$variants;
   }

   @Inject(method = "apply", at = @At("HEAD"), require = 0)
   private void actinium$compileBeforeUse(CallbackInfo ci) {
      if (this.actinium$variants != null && CompatFeature.VEIL.active()) {
         VanillaShaderCompiler.markRendered(this.name);
         this.actinium$variants.compilePending();
         this.actinium$variants.bindNamedTextures();
      }
   }

   @Inject(method = "close", at = @At("HEAD"), require = 0)
   private void actinium$freeVariants(CallbackInfo ci) {
      if (this.actinium$variants != null) {
         this.actinium$variants.close();
         this.actinium$variants = null;
      }
   }

   public boolean veil$isRecompileReady(int activeBuffers) {
      return this.actinium$variants().isReady(activeBuffers);
   }

   public boolean veil$applyCompile() {
      return this.actinium$variants().compilePending();
   }

   public boolean veil$swapBuffers(int activeBuffers) {
      return this.actinium$variants().swap(activeBuffers);
   }

   public void veil$recompile(boolean vertex, String source, int activeBuffers) {
      if (activeBuffers == VeilRenderSystem.renderer().getDynamicBufferManger().getActiveBuffers()) {
         this.actinium$variants().submitSource(vertex, source, activeBuffers);
      }
   }

   public Collection<ResourceLocation> veil$getShaderSources() {
      return List.of(actinium$source(this.vertexProgram.getName(), Type.VERTEX), actinium$source(this.fragmentProgram.getName(), Type.FRAGMENT));
   }

   @Unique
   private static ResourceLocation actinium$source(String program, Type type) {
      ResourceLocation location = ResourceLocation.parse(program);
      return location.withPath("shaders/core/" + location.getPath() + type.getExtension());
   }

   public int veil$getActiveBuffers() {
      return this.actinium$variants().activeBuffers();
   }

   @Override
   public String actinium$name() {
      return this.name;
   }

   @Override
   public int actinium$programId() {
      return this.programId;
   }

   @Override
   public VertexFormat actinium$format() {
      return this.vertexFormat;
   }

   @Override
   public Map<String, Uniform> actinium$uniforms() {
      return this.uniformMap;
   }

   @Override
   public Map<String, Object> actinium$textures() {
      return this.samplerMap;
   }
}
