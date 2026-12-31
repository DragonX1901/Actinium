package net.vulkanmod.render.vertex;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat.IndexType;
import net.vulkanmod.Initializer;
import net.vulkanmod.render.util.SortUtil;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

public class QuadSorter {
   private static final byte UP = 1;
   private static final byte DOWN = -1;
   private static final float SPLIT_MARGIN = 0.25F;
   private static final float DRAW_MARGIN = 0.0625F;
   private static final int FROM_BELOW = 1;
   private Vector3f[] sortingPoints;
   private byte[] facings;
   private float sortX = Float.NaN;
   private float sortY = Float.NaN;
   private float sortZ = Float.NaN;
   private int vertexCount;
   private int front;
   private float frontLimit;

   public static boolean isFrontEnough(int front, float limit, double cameraY) {
      return (front & FROM_BELOW) != 0 ? cameraY < limit : cameraY > limit;
   }

   public static int frontIndices(int front) {
      return front & ~FROM_BELOW;
   }

   public void setQuadSortOrigin(float x, float y, float z) {
      this.sortX = x;
      this.sortY = y;
      this.sortZ = z;
   }

   public QuadSorter.SortState getSortState() {
      return new QuadSorter.SortState(this.vertexCount, this.sortingPoints, this.facings);
   }

   public void restoreSortState(QuadSorter.SortState sortState) {
      this.vertexCount = sortState.vertexCount;
      this.sortingPoints = sortState.sortingPoints;
      this.facings = sortState.facings;
   }

   public void setupQuadSortingPoints(long bufferPtr, int vertexCount, VertexFormat format) {
      this.vertexCount = vertexCount;
      int pointCount = vertexCount / 4;
      Vector3f[] sortingPoints = new Vector3f[pointCount];
      byte[] facings = new byte[pointCount];
      int vertexSize = format.getVertexSize();
      boolean compressed = format == CustomVertexFormat.COMPRESSED_TERRAIN;
      float[] x = new float[4];
      float[] y = new float[4];
      float[] z = new float[4];
      long ptr = bufferPtr;

      for (int m = 0; m < pointCount; m++) {
         for (int i = 0; i < 4; i++) {
            if (compressed) {
               x[i] = MemoryUtil.memGetShort(ptr) / VertexBuilder.CompressedVertexBuilder.POS_CONV_MUL - VertexBuilder.CompressedVertexBuilder.POS_OFFSET;
               y[i] = MemoryUtil.memGetShort(ptr + 2L) / VertexBuilder.CompressedVertexBuilder.POS_CONV_MUL - VertexBuilder.CompressedVertexBuilder.POS_OFFSET;
               z[i] = MemoryUtil.memGetShort(ptr + 4L) / VertexBuilder.CompressedVertexBuilder.POS_CONV_MUL - VertexBuilder.CompressedVertexBuilder.POS_OFFSET;
            } else {
               x[i] = MemoryUtil.memGetFloat(ptr);
               y[i] = MemoryUtil.memGetFloat(ptr + 4L);
               z[i] = MemoryUtil.memGetFloat(ptr + 8L);
            }

            ptr += vertexSize;
         }

         sortingPoints[m] = new Vector3f((x[0] + x[2]) * 0.5F, (y[0] + y[2]) * 0.5F, (z[0] + z[2]) * 0.5F);
         facings[m] = verticalFacing(x, y, z);
      }

      this.sortingPoints = sortingPoints;
      this.facings = facings;
   }

   private static byte verticalFacing(float[] x, float[] y, float[] z) {
      if (y[0] != y[1] || y[0] != y[2] || y[0] != y[3]) {
         return 0;
      }

      float first = (z[1] - z[0]) * (x[2] - x[0]) - (x[1] - x[0]) * (z[2] - z[0]);
      float second = (z[2] - z[0]) * (x[3] - x[0]) - (x[2] - x[0]) * (z[3] - z[0]);
      if (first > 0.0F && second > 0.0F) {
         return UP;
      } else {
         return first < 0.0F && second < 0.0F ? DOWN : 0;
      }
   }

   private byte chooseHidden() {
      float highestDown = Float.NEGATIVE_INFINITY;
      float lowestUp = Float.POSITIVE_INFINITY;

      for (int i = 0; i < this.facings.length; i++) {
         float y = this.sortingPoints[i].y();
         if (this.facings[i] == DOWN) {
            highestDown = Math.max(highestDown, y);
         } else if (this.facings[i] == UP) {
            lowestUp = Math.min(lowestUp, y);
         }
      }

      this.frontLimit = Float.POSITIVE_INFINITY;
      if (Initializer.CONFIG.backFaceCulling) {
         if (highestDown != Float.NEGATIVE_INFINITY && this.sortY > highestDown + SPLIT_MARGIN) {
            this.frontLimit = highestDown + DRAW_MARGIN;
            return DOWN;
         }

         if (lowestUp != Float.POSITIVE_INFINITY && this.sortY < lowestUp - SPLIT_MARGIN) {
            this.frontLimit = lowestUp - DRAW_MARGIN;
            return UP;
         }
      }

      return 0;
   }

   public void putSortedQuadIndices(TerrainBuilder bufferBuilder, IndexType indexType) {
      int count = this.sortingPoints.length;
      float[] distances = new float[count];
      int[] order = new int[count];

      for (int i = 0; i < count; i++) {
         order[i] = i;
         distances[i] = this.sortingPoints[i].distanceSquared(this.sortX, this.sortY, this.sortZ);
      }

      SortUtil.mergeSort(order, distances);
      byte hidden = this.chooseHidden();
      long start = bufferBuilder.indexBufferPtr;
      long ptr = start;

      for (int quad : order) {
         if (hidden == 0 || this.facings[quad] != hidden) {
            ptr = putQuad(ptr, quad * 4, indexType.bytes);
         }
      }

      this.front = (int)((ptr - start) / indexType.bytes) | (hidden == UP ? FROM_BELOW : 0);
      if (hidden != 0) {
         for (int quad : order) {
            if (this.facings[quad] == hidden) {
               ptr = putQuad(ptr, quad * 4, indexType.bytes);
            }
         }
      }
   }

   private static long putQuad(long ptr, int vertex, int size) {
      MemoryUtil.memPutShort(ptr, (short)vertex);
      MemoryUtil.memPutShort(ptr + size, (short)(vertex + 1));
      MemoryUtil.memPutShort(ptr + size * 2L, (short)(vertex + 2));
      MemoryUtil.memPutShort(ptr + size * 3L, (short)(vertex + 2));
      MemoryUtil.memPutShort(ptr + size * 4L, (short)(vertex + 3));
      MemoryUtil.memPutShort(ptr + size * 5L, (short)vertex);
      return ptr + size * 6L;
   }

   public int getFront() {
      return this.front;
   }

   public float getFrontLimit() {
      return this.frontLimit;
   }

   public void reset() {
      this.vertexCount = 0;
   }

   public int getVertexCount() {
      return this.vertexCount;
   }

   public static class SortState {
      final int vertexCount;
      final Vector3f[] sortingPoints;
      final byte[] facings;

      SortState(int vertexCount, Vector3f[] sortingPoints, byte[] facings) {
         this.vertexCount = vertexCount;
         this.sortingPoints = sortingPoints;
         this.facings = facings;
      }
   }
}
