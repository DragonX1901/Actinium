package net.vulkanmod.render.chunk.frustum;

import java.util.Arrays;
import org.joml.Matrix4f;
import org.joml.Vector4f;

public class AreaCulling {
   public static final byte OUTSIDE = 0;
   public static final byte INTERSECTS = -1;
   public static final byte INSIDE = -2;
   private static final int PLANES = 6;
   private static final int AREA_HALF = 64;
   private static final int OCTANT_HALF = 32;
   private static final int CELL_HALF = 16;
   private final Vector4f plane = new Vector4f();
   private final float[] x = new float[PLANES];
   private final float[] y = new float[PLANES];
   private final float[] z = new float[PLANES];
   private final float[] w = new float[PLANES];
   private final float[] reach = new float[PLANES];
   private final float[] corners = new float[PLANES * 8];
   private final float[] areaDistance = new float[PLANES];
   private final float[] octantDistance = new float[PLANES];

   public void setPlanes(Matrix4f matrix) {
      for (int p = 0; p < PLANES; p++) {
         matrix.frustumPlane(p, this.plane);
         float a = this.x[p] = this.plane.x;
         float b = this.y[p] = this.plane.y;
         float c = this.z[p] = this.plane.z;
         this.w[p] = this.plane.w;
         this.reach[p] = Math.abs(a) + Math.abs(b) + Math.abs(c);

         for (int corner = 0; corner < 8; corner++) {
            this.corners[p * 8 + corner] = ((corner & 4) != 0 ? a : -a) + ((corner & 2) != 0 ? b : -b) + ((corner & 1) != 0 ? c : -c);
         }
      }
   }

   public void update(float minX, float minY, float minZ, byte[] cells, int offset) {
      float centerX = minX + AREA_HALF;
      float centerY = minY + AREA_HALF;
      float centerZ = minZ + AREA_HALF;
      int crossing = 0;

      for (int p = 0; p < PLANES; p++) {
         float distance = this.x[p] * centerX + this.y[p] * centerY + this.z[p] * centerZ + this.w[p];
         float radius = AREA_HALF * this.reach[p];
         if (distance < -radius) {
            Arrays.fill(cells, offset, offset + 64, OUTSIDE);
            return;
         }

         if (distance < radius) {
            crossing |= 1 << p;
         }

         this.areaDistance[p] = distance;
      }

      if (crossing == 0) {
         Arrays.fill(cells, offset, offset + 64, INSIDE);
         return;
      }

      for (int octant = 0; octant < 8; octant++) {
         this.updateOctant(octant, crossing, cells, offset + (octant << 3));
      }
   }

   private void updateOctant(int octant, int planes, byte[] cells, int begin) {
      int crossing = 0;

      for (int left = planes; left != 0; left &= left - 1) {
         int p = Integer.numberOfTrailingZeros(left);
         float distance = this.areaDistance[p] + OCTANT_HALF * this.corners[p * 8 + octant];
         float radius = OCTANT_HALF * this.reach[p];
         if (distance < -radius) {
            Arrays.fill(cells, begin, begin + 8, OUTSIDE);
            return;
         }

         if (distance < radius) {
            crossing |= 1 << p;
         }

         this.octantDistance[p] = distance;
      }

      if (crossing == 0) {
         Arrays.fill(cells, begin, begin + 8, INSIDE);
         return;
      }

      for (int cell = 0; cell < 8; cell++) {
         cells[begin + cell] = this.testCell(cell, crossing);
      }
   }

   private byte testCell(int cell, int planes) {
      byte result = INSIDE;

      for (int left = planes; left != 0; left &= left - 1) {
         int p = Integer.numberOfTrailingZeros(left);
         float distance = this.octantDistance[p] + CELL_HALF * this.corners[p * 8 + cell];
         float radius = CELL_HALF * this.reach[p];
         if (distance < -radius) {
            return OUTSIDE;
         }

         if (distance < radius) {
            result = INTERSECTS;
         }
      }

      return result;
   }
}
