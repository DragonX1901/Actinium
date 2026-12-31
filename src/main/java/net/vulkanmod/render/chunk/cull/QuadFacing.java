package net.vulkanmod.render.chunk.cull;

import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.vulkanmod.render.model.quad.ModelQuadView;
import net.vulkanmod.render.vertex.format.I32_SNorm;
import org.joml.Vector3f;

public enum QuadFacing {
   X_POS,
   Y_POS,
   Z_POS,
   X_NEG,
   Z_NEG,
   X_POS_Z_NEG,
   X_NEG_Z_NEG,
   X_NEG_Z_POS,
   X_POS_Z_POS,
   UNDEFINED,
   Y_NEG;

   public static final QuadFacing[] VALUES = values();
   public static final int COUNT = VALUES.length;
   public static final int ALL = (1 << COUNT) - 1;
   private static final float DIAGONAL_TOLERANCE = 1.0F / 1024.0F;
   private static final double OVERHANG = 4.0;

   public static QuadFacing of(ModelQuadView quad) {
      QuadFacing facing = quad.getQuadFacing();
      return facing == UNDEFINED ? diagonal(quad) : facing;
   }

   private static QuadFacing diagonal(ModelQuadView quad) {
      float ax = quad.getX(2) - quad.getX(0);
      float ay = quad.getY(2) - quad.getY(0);
      float az = quad.getZ(2) - quad.getZ(0);
      float bx = quad.getX(3) - quad.getX(1);
      float by = quad.getY(3) - quad.getY(1);
      float bz = quad.getZ(3) - quad.getZ(1);
      float x = ay * bz - az * by;
      float z = ax * by - ay * bx;
      if (x == 0.0F || z == 0.0F) {
         return UNDEFINED;
      }

      float side = x > 0.0F == z > 0.0F ? 1.0F : -1.0F;
      float plane = quad.getX(0) + side * quad.getZ(0);

      for (int i = 1; i < 4; i++) {
         if (Math.abs(quad.getX(i) + side * quad.getZ(i) - plane) > DIAGONAL_TOLERANCE) {
            return UNDEFINED;
         }
      }

      if (x > 0.0F) {
         return z > 0.0F ? X_POS_Z_POS : X_POS_Z_NEG;
      } else {
         return z > 0.0F ? X_NEG_Z_POS : X_NEG_Z_NEG;
      }
   }

   public static int visibleFrom(double x, double y, double z) {
      int mask = 1 << UNDEFINED.ordinal();
      mask |= x >= 0.0 ? 1 << X_POS.ordinal() : 0;
      mask |= y >= 0.0 ? 1 << Y_POS.ordinal() : 0;
      mask |= z >= 0.0 ? 1 << Z_POS.ordinal() : 0;
      mask |= x < 16.0 ? 1 << X_NEG.ordinal() : 0;
      mask |= y < 16.0 ? 1 << Y_NEG.ordinal() : 0;
      mask |= z < 16.0 ? 1 << Z_NEG.ordinal() : 0;
      mask |= x + z > -OVERHANG ? 1 << X_POS_Z_POS.ordinal() : 0;
      mask |= x + z < 32.0 + OVERHANG ? 1 << X_NEG_Z_NEG.ordinal() : 0;
      mask |= x - z > -16.0 - OVERHANG ? 1 << X_POS_Z_NEG.ordinal() : 0;
      return mask | (x - z < 16.0 + OVERHANG ? 1 << X_NEG_Z_POS.ordinal() : 0);
   }

   public static QuadFacing fromDirection(Direction direction) {
      return switch (direction) {
         case DOWN -> Y_NEG;
         case UP -> Y_POS;
         case NORTH -> Z_NEG;
         case SOUTH -> Z_POS;
         case WEST -> X_NEG;
         case EAST -> X_POS;
         default -> throw new MatchException(null, null);
      };
   }

   public static QuadFacing fromNormal(int packedNormal) {
      float x = I32_SNorm.unpackX(packedNormal);
      float y = I32_SNorm.unpackY(packedNormal);
      float z = I32_SNorm.unpackZ(packedNormal);
      return fromNormal(x, y, z);
   }

   public static QuadFacing fromNormal(Vector3f normal) {
      return fromNormal(normal.x(), normal.y(), normal.z());
   }

   public static QuadFacing fromNormal(float x, float y, float z) {
      float absX = Math.abs(x);
      float absY = Math.abs(y);
      float absZ = Math.abs(z);
      float sum = absX + absY + absZ;
      if (Mth.equal(sum, 1.0F)) {
         if (Mth.equal(absX, 1.0F)) {
            return x > 0.0F ? X_POS : X_NEG;
         }

         if (Mth.equal(absY, 1.0F)) {
            return y > 0.0F ? Y_POS : Y_NEG;
         }

         if (Mth.equal(absZ, 1.0F)) {
            return z > 0.0F ? Z_POS : Z_NEG;
         }
      }

      return UNDEFINED;
   }
}
