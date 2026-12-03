package net.vulkanmod.gl.shader;

public record Std140(String type, char kind, int columns, int rows, int align, int size, int stride) {
   public static Std140 of(String type, int arraySize) {
      Std140 base = base(type);
      if (base == null) {
         return null;
      }

      if (arraySize <= 0) {
         return base;
      }

      int stride = roundUp(base.size, 16);
      return new Std140(type, base.kind, base.columns, base.rows, 16, stride * arraySize, stride);
   }

   public static Std140 base(String type) {
      char kind = switch (type.charAt(0)) {
         case 'i' -> type.equals("int") || type.startsWith("ivec") ? 'i' : 0;
         case 'u' -> type.equals("uint") || type.startsWith("uvec") ? 'u' : 0;
         case 'b' -> type.equals("bool") || type.startsWith("bvec") ? 'b' : 0;
         case 'f', 'v', 'm' -> 'f';
         default -> 0;
      };
      if (kind == 0) {
         return null;
      }

      switch (type) {
         case "float", "int", "uint", "bool":
            return new Std140(type, kind, 1, 1, 4, 4, 4);
      }

      if (type.startsWith("mat")) {
         String dims = type.substring(3);
         int columns;
         int rows;
         if (dims.length() == 1) {
            columns = rows = digit(dims.charAt(0));
         } else if (dims.length() == 3 && dims.charAt(1) == 'x') {
            columns = digit(dims.charAt(0));
            rows = digit(dims.charAt(2));
         } else {
            return null;
         }

         if (columns < 2 || rows < 2) {
            return null;
         }

         return new Std140(type, 'f', columns, rows, 16, columns * 16, 16);
      }

      int vec = type.indexOf("vec");
      if (vec < 0 || vec + 4 != type.length()) {
         return null;
      }

      int components = digit(type.charAt(vec + 3));
      return switch (components) {
         case 2 -> new Std140(type, kind, 1, 2, 8, 8, 8);
         case 3 -> new Std140(type, kind, 1, 3, 16, 12, 12);
         case 4 -> new Std140(type, kind, 1, 4, 16, 16, 16);
         default -> null;
      };
   }

   public boolean isMatrix() {
      return this.columns > 1;
   }

   public int components() {
      return this.columns * this.rows;
   }

   public int columnStride() {
      return 16;
   }

   public static int roundUp(int value, int alignment) {
      return (value + alignment - 1) / alignment * alignment;
   }

   private static int digit(char c) {
      return c >= '2' && c <= '4' ? c - '0' : -1;
   }
}
