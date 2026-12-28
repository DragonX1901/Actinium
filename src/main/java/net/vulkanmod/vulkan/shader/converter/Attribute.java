package net.vulkanmod.vulkan.shader.converter;

import java.util.List;
import net.vulkanmod.vulkan.shader.VertexInputKind;

public class Attribute implements GLSLParser.Node {
   String ioType;
   String type;
   String id;
   int location;
   int explicitLocation = -1;
   int arraySize;
   String qualifiers = "";
   boolean unmatched;
   String suppliedType;

   public Attribute(String ioType, String type, String id) {
      switch (ioType) {
         case "in":
         case "out":
            this.ioType = ioType;
            this.type = type;
            this.id = id;
            return;
         default:
            throw new IllegalArgumentException();
      }
   }

   public void setLocation(int location) {
      this.location = location;
   }

   public void setQualifiers(List<String> qualifiers) {
      this.qualifiers = qualifiers.isEmpty() ? "" : String.join(" ", qualifiers) + " ";
   }

   public void setArraySize(int arraySize) {
      this.arraySize = arraySize;
   }

   public int slotCount() {
      return slotCount(this.type, this.arraySize);
   }

   public static int slotCount(String type, int arraySize) {
      int columns = switch (type) {
         case "mat2", "mat2x2", "mat2x3", "mat2x4" -> 2;
         case "mat3", "mat3x2", "mat3x3", "mat3x4" -> 3;
         case "mat4", "mat4x2", "mat4x3", "mat4x4" -> 4;
         default -> 1;
      };
      return columns * Math.max(arraySize, 1);
   }

   VertexInputKind inputKind() {
      return VertexInputKind.ofGlsl(this.suppliedType != null ? this.suppliedType : this.type);
   }

   public void convertFrom(String suppliedType) {
      this.suppliedType = suppliedType;
   }

   public void markUnmatched() {
      this.unmatched = true;
   }

   @Override
   public String getStringValue() {
      String array = this.arraySize > 0 ? "[%d]".formatted(this.arraySize) : "";
      if (this.unmatched) {
         return this.arraySize > 0 ? "%s %s%s;\n".formatted(this.type, this.id, array) : "%s %s = %s(0);\n".formatted(this.type, this.id, this.type);
      }

      if (this.suppliedType != null) {
         return "layout(location = %d) in %s vk_%s;\n#define %s %s(vk_%s)\n".formatted(this.location, this.suppliedType, this.id, this.id, this.type, this.id);
      }

      return "layout(location = %d) %s%s %s %s%s;\n".formatted(this.location, this.qualifiers, this.ioType, this.type, this.id, array);
   }
}
