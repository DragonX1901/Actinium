package net.vulkanmod.gl.shader;

public record BlockMember(String name, String type, int arraySize, int offset, int size, int arrayStride, int matrixStride, boolean rowMajor) {
   static BlockMember unknown(String name, int offset) {
      return new BlockMember(name, "float", 1, offset, 4, 0, 0, false);
   }

   static BlockMember place(String name, Std140 base, int arraySize, int position, boolean std430, boolean rowMajor) {
      int align = base.align();
      int size = base.size();
      int matrixStride = 0;
      if (base.isMatrix()) {
         int vectors = rowMajor ? base.rows() : base.columns();
         int components = rowMajor ? base.columns() : base.rows();
         matrixStride = std430 && components == 2 ? 8 : 16;
         align = matrixStride;
         size = vectors * matrixStride;
      }

      if (arraySize < 0) {
         return new BlockMember(name, base.type(), 1, Std140.roundUp(position, align), size, 0, matrixStride, rowMajor && matrixStride > 0);
      }

      align = std430 ? align : Math.max(16, align);
      int stride = Std140.roundUp(size, align);
      return new BlockMember(name + "[0]", base.type(), arraySize, Std140.roundUp(position, align), stride * Math.max(1, arraySize), stride, matrixStride,
         rowMajor && matrixStride > 0);
   }

   int end() {
      return this.offset + this.size;
   }
}
