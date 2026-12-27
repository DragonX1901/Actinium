package net.vulkanmod.render.particle;

import java.lang.reflect.Method;
import net.minecraft.client.particle.SingleQuadParticle;

public final class ParticleQuads {
   private static final ClassValue<Boolean> CUSTOM = new ClassValue<>() {
      @Override
      protected Boolean computeValue(Class<?> type) {
         return overridesQuad(type);
      }
   };

   private static int lightTick;

   private ParticleQuads() {
   }

   public static void tick() {
      lightTick++;
   }

   public static int lightTick() {
      return lightTick;
   }

   public static boolean drawsOwnQuad(Class<?> type) {
      return CUSTOM.get(type);
   }

   private static boolean overridesQuad(Class<?> type) {
      try {
         for (Class<?> current = type; current != SingleQuadParticle.class && current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
               if (method.getName().equals("renderRotatedQuad")) {
                  return true;
               }
            }
         }

         return false;
      } catch (LinkageError e) {
         return true;
      }
   }
}
