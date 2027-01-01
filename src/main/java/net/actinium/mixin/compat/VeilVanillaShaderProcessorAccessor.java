package net.actinium.mixin.compat;

import foundry.veil.impl.client.render.shader.processor.ShaderProcessorList;
import foundry.veil.impl.client.render.shader.processor.VanillaShaderProcessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = VanillaShaderProcessor.class, remap = false)
public interface VeilVanillaShaderProcessorAccessor {
   @Accessor("PROCESSOR")
   static ThreadLocal<ShaderProcessorList> actinium$processor() {
      throw new AssertionError();
   }
}
