package net.vulkanmod.gl.shader;

import java.util.Map;
import java.util.Set;

final class ImageEmulation {
   static final Set<String> FUNCTIONS = Set.of(
      "imageLoad", "imageStore", "imageSize", "imageSamples", "imageAtomicAdd", "imageAtomicMin", "imageAtomicMax",
      "imageAtomicAnd", "imageAtomicOr", "imageAtomicXor", "imageAtomicExchange", "imageAtomicCompSwap"
   );
   private static final Map<String, String> KINDS = new java.util.HashMap<>();

   static {
      for (String prefix : new String[]{"", "i", "u"}) {
         for (String dim : new String[]{"1D", "2D", "3D", "Cube", "1DArray", "2DArray", "CubeArray", "Buffer", "2DMS", "2DMSArray"}) {
            KINDS.put(prefix + "image" + dim, "2d");
         }

         KINDS.put(prefix + "image2DRect", "rect");
      }
   }

   private ImageEmulation() {
   }

   static String kind(String type) {
      return KINDS.get(type);
   }

   static String nativeType(String type) {
      return type.endsWith("2DRect") ? type.substring(0, type.length() - 4) : type;
   }

   static String coordinate(String kind, String coordinate, String image) {
      return coordinate;
   }

   static String size(String kind, String image) {
      return "imageSize(" + image + ")";
   }

   static boolean multisampled(String kind) {
      return false;
   }
}
