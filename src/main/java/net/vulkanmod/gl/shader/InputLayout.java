package net.vulkanmod.gl.shader;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.util.Arrays;
import java.util.List;

public record InputLayout(List<String> names, String[] kinds, boolean[] present, boolean raw) {
   public static InputLayout of(VertexFormat format) {
      List<VertexFormatElement> elements = format.getElements();
      String[] kinds = new String[elements.size()];
      boolean[] present = new boolean[elements.size()];
      for (int i = 0; i < kinds.length; i++) {
         kinds[i] = GlslTranslator.elementKind(elements.get(i));
         present[i] = true;
      }

      return new InputLayout(format.getElementAttributeNames(), kinds, present, false);
   }

   public static InputLayout raw(String[] kinds) {
      boolean[] present = new boolean[kinds.length];
      for (int i = 0; i < kinds.length; i++) {
         present[i] = kinds[i] != null;
      }

      return new InputLayout(List.of(), kinds.clone(), present, true);
   }

   public int size() {
      return this.kinds.length;
   }

   public boolean provides(int location) {
      return location >= 0 && location < this.kinds.length && this.present[location];
   }

   @Override
   public boolean equals(Object other) {
      return other instanceof InputLayout layout && this.raw == layout.raw && this.names.equals(layout.names)
         && Arrays.equals(this.kinds, layout.kinds) && Arrays.equals(this.present, layout.present);
   }

   @Override
   public int hashCode() {
      return 31 * (31 * this.names.hashCode() + Arrays.hashCode(this.kinds)) + Arrays.hashCode(this.present) + (this.raw ? 1 : 0);
   }
}
