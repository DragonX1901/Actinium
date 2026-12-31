package net.vulkanmod.render.chunk.buffer;

import net.vulkanmod.render.chunk.cull.QuadFacing;
import net.vulkanmod.render.vertex.TerrainRenderType;
import org.lwjgl.system.MemoryUtil;

public abstract class DrawParametersBuffer {
   private static final int SECTIONS = 512;
   private static final long FIRST_INDEX = 0L;
   private static final long VERTEX_OFFSET = 4L;
   private static final long BASE_INSTANCE = 8L;
   private static final long FRONT = 12L;
   private static final long FRONT_LIMIT = 16L;
   private static final long INDEX_COUNTS = 20L;
   public static final long STRIDE = 64L;

   static {
      if (INDEX_COUNTS + QuadFacing.COUNT * 4L > STRIDE) {
         throw new AssertionError("draw parameters need " + QuadFacing.COUNT + " index counts");
      }
   }

   public static long allocateBuffer() {
      long size = SECTIONS * TerrainRenderType.VALUES.length * STRIDE;
      long drawParamsPtr = MemoryUtil.nmemAlignedAlloc(64L, size);

      for (long ptr = drawParamsPtr; ptr < drawParamsPtr + size; ptr += STRIDE) {
         resetParameters(ptr);
      }

      return drawParamsPtr;
   }

   public static void freeBuffer(long ptr) {
      MemoryUtil.nmemAlignedFree(ptr);
   }

   public static long getLayerPtr(long basePtr, int renderType) {
      return basePtr + renderType * SECTIONS * STRIDE;
   }

   public static long getParamsPtr(long basePtr, int section, int renderType) {
      return getLayerPtr(basePtr, renderType) + section * STRIDE;
   }

   public static void resetParameters(long ptr) {
      MemoryUtil.memSet(ptr, 0, STRIDE);
      setFirstIndex(ptr, -1);
      setVertexOffset(ptr, -1);
   }

   public static void setIndexCount(long ptr, int facing, int value) {
      MemoryUtil.memPutInt(ptr + INDEX_COUNTS + facing * 4L, value);
   }

   public static void setFirstIndex(long ptr, int value) {
      MemoryUtil.memPutInt(ptr + FIRST_INDEX, value);
   }

   public static void setVertexOffset(long ptr, int value) {
      MemoryUtil.memPutInt(ptr + VERTEX_OFFSET, value);
   }

   public static void setBaseInstance(long ptr, int value) {
      MemoryUtil.memPutInt(ptr + BASE_INSTANCE, value);
   }

   public static void setFront(long ptr, int front, float limit) {
      MemoryUtil.memPutInt(ptr + FRONT, front);
      MemoryUtil.memPutFloat(ptr + FRONT_LIMIT, limit);
   }

   public static int getIndexCount(long ptr, int facing) {
      return MemoryUtil.memGetInt(ptr + INDEX_COUNTS + facing * 4L);
   }

   public static int getFirstIndex(long ptr) {
      return MemoryUtil.memGetInt(ptr + FIRST_INDEX);
   }

   public static int getVertexOffset(long ptr) {
      return MemoryUtil.memGetInt(ptr + VERTEX_OFFSET);
   }

   public static int getBaseInstance(long ptr) {
      return MemoryUtil.memGetInt(ptr + BASE_INSTANCE);
   }

   public static int getFront(long ptr) {
      return MemoryUtil.memGetInt(ptr + FRONT);
   }

   public static float getFrontLimit(long ptr) {
      return MemoryUtil.memGetFloat(ptr + FRONT_LIMIT);
   }
}
