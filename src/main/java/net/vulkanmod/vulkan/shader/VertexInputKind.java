package net.vulkanmod.vulkan.shader;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.util.List;
import java.util.Map;

public enum VertexInputKind {
   FLOAT,
   INT,
   UINT;

   public static VertexInputKind ofGlsl(String type) {
      return switch (type) {
         case "int", "ivec2", "ivec3", "ivec4" -> INT;
         case "uint", "uvec2", "uvec3", "uvec4" -> UINT;
         default -> FLOAT;
      };
   }

   static boolean supplies(VertexFormat format, Map<Integer, VertexInputKind> inputs) {
      List<VertexFormatElement> elements = format.getElements();
      if (elements.stream().anyMatch(element -> of(element) == null)) {
         return false;
      }

      return inputs.entrySet().stream().allMatch(input -> input.getKey() < elements.size() && of(elements.get(input.getKey())) == input.getValue());
   }

   private static VertexInputKind of(VertexFormatElement element) {
      return switch (element.usage()) {
         case POSITION -> switch (element.type()) {
            case FLOAT -> FLOAT;
            case SHORT, BYTE -> INT;
            default -> null;
         };
         case COLOR -> switch (element.type()) {
            case UBYTE -> FLOAT;
            case UINT -> UINT;
            default -> null;
         };
         case UV -> switch (element.type()) {
            case FLOAT -> FLOAT;
            case SHORT -> INT;
            case USHORT, UINT -> UINT;
            default -> null;
         };
         case NORMAL -> FLOAT;
         case GENERIC -> element.count() != 1 ? null : switch (element.type()) {
            case FLOAT -> FLOAT;
            case SHORT, INT -> INT;
            default -> null;
         };
      };
   }
}
