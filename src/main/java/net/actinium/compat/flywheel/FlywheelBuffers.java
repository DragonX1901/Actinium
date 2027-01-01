package net.actinium.compat.flywheel;

import net.actinium.compat.CompatFeature;
import net.actinium.compat.CompatLog;
import net.actinium.mixin.compat.FlywheelLightingPipelineCompilerAccessor;
import net.actinium.compat.veil.VeilTargets;
import dev.engine_room.flywheel.backend.compile.PipelineCompiler;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.api.client.render.dynamicbuffer.DynamicBufferType;
import foundry.veil.platform.VeilEventPlatform;

public final class FlywheelBuffers {
   private static final String OUTPUT = "out vec4 _flw_outputColor;";
   private static final String WRITE = "_flw_outputColor = color;";
   private static boolean bound;

   private FlywheelBuffers() {
   }

   public static void init() {
      VeilEventPlatform.INSTANCE.onVeilDynamicBuffersChanged(change -> {
         if (CompatFeature.FLYWHEEL_LIGHTING.active()) {
            for (PipelineCompiler compiler : FlywheelLightingPipelineCompilerAccessor.actinium$all()) {
               ProgramSets sets = (ProgramSets)((FlywheelLightingPipelineCompilerAccessor)(Object)compiler).actinium$harness();
               sets.actinium$swapPrograms(change.previouslyEnabledBuffersMask(), change.enabledBuffersMask());
            }
         }
      });
   }

   public static CharSequence patch(CharSequence source) {
      if (CompatFeature.FLYWHEEL_LIGHTING.active() && VeilRenderSystem.renderer() != null) {
         int buffers = VeilRenderSystem.renderer().getDynamicBufferManger().getActiveBuffers();
         String glsl = source.toString();
         if (buffers == 0 || !glsl.contains("out vec4 _flw_outputColor;")) {
            return source;
         } else if (!glsl.contains("_flw_outputColor = color;")) {
            CompatFeature.FLYWHEEL_LIGHTING.degrade("Flywheel's fragment shader has changed, so instanced parts stay unlit");
            return source;
         } else {
            CompatLog.debug("added Veil outputs {} to a Flywheel shader", Integer.toBinaryString(buffers));
            return rewrite(glsl, buffers);
         }
      } else {
         return source;
      }
   }

   static String rewrite(String glsl, int buffers) {
      StringBuilder outputs = new StringBuilder("layout(location = 0) ").append("out vec4 _flw_outputColor;");
      StringBuilder writes = new StringBuilder("_flw_outputColor = color;");
      outputs.append("\n#ifndef _FLW_CRUMBLING\n");
      writes.append("\n#ifndef _FLW_CRUMBLING\n");
      int location = 1;

      for (DynamicBufferType type : DynamicBufferType.values()) {
         if ((buffers & type.getMask()) != 0) {
            String value = switch (type) {
               case ALBEDO -> "flw_fragColor";
               case NORMAL -> "vec4(mat3(flw_view) * normalize(flw_vertexNormal), 1.)";
               case LIGHT_UV -> "vec4(clamp(flw_fragLight, 0.5 / 16., 15.5 / 16.), 0., 1.)";
               case LIGHT_COLOR -> "vec4(lightColor.rgb, 1.)";
               case DEBUG -> null;
               default -> throw new MatchException(null, null);
            };
            if (value != null) {
               String name = "actinium_" + type.getName();
               outputs.append("layout(location = ").append(location).append(") out vec4 ").append(name).append(";\n");
               writes.append(name).append(" = ").append(value).append(";\n");
            }

            location++;
         }
      }

      outputs.append("#endif\n");
      writes.append("#endif\n");
      return glsl.replace("out vec4 _flw_outputColor;", outputs).replace("_flw_outputColor = color;", writes);
   }

   public static void beginDraws() {
      bound = CompatFeature.FLYWHEEL_LIGHTING.active() && VeilTargets.collecting() != 0;
      if (bound) {
         VeilTargets.pushMain();
      }
   }

   public static void endDraws() {
      if (bound) {
         bound = false;
         VeilTargets.popMain();
      }
   }
}
