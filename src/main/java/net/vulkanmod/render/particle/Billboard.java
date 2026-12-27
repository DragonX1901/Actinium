package net.vulkanmod.render.particle;

import net.minecraft.client.Camera;
import net.minecraft.client.particle.SingleQuadParticle.FacingCameraMode;
import org.joml.Math;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

public final class Billboard {
   public static final int VERTEX_SIZE = 28;
   private static Billboard shared = new Billboard(new Quaternionf());
   private final float qx;
   private final float qy;
   private final float qz;
   private final float qw;
   private final float rightX;
   private final float rightY;
   private final float rightZ;
   private final float upX;
   private final float upY;
   private final float upZ;

   private Billboard(Quaternionf rotation) {
      this.qx = rotation.x;
      this.qy = rotation.y;
      this.qz = rotation.z;
      this.qw = rotation.w;
      Vector3f right = rotation.transform(new Vector3f(1.0F, 0.0F, 0.0F));
      Vector3f up = rotation.transform(new Vector3f(0.0F, 1.0F, 0.0F));
      this.rightX = right.x;
      this.rightY = right.y;
      this.rightZ = right.z;
      this.upX = up.x;
      this.upY = up.y;
      this.upZ = up.z;
   }

   public static Billboard facing(FacingCameraMode mode, Camera camera, float partialTick) {
      if (mode == FacingCameraMode.LOOKAT_XYZ) {
         return of(camera.rotation());
      }

      Quaternionf rotation = new Quaternionf();
      mode.setRotation(rotation, camera, partialTick);
      return of(rotation);
   }

   private static Billboard of(Quaternionf rotation) {
      Billboard billboard = shared;
      if (billboard.qx != rotation.x || billboard.qy != rotation.y || billboard.qz != rotation.z || billboard.qw != rotation.w) {
         billboard = new Billboard(rotation);
         shared = billboard;
      }

      return billboard;
   }

   public void write(long ptr, float x, float y, float z, float size, float roll, float u0, float u1, float v0, float v1, int color, int light) {
      float sin = 0.0F;
      float cos = size;
      if (roll != 0.0F) {
         sin = Math.sin(roll) * size;
         cos = Math.cos(roll) * size;
      }

      float rx = this.rightX * cos + this.upX * sin;
      float ry = this.rightY * cos + this.upY * sin;
      float rz = this.rightZ * cos + this.upZ * sin;
      float ux = this.upX * cos - this.rightX * sin;
      float uy = this.upY * cos - this.rightY * sin;
      float uz = this.upZ * cos - this.rightZ * sin;
      vertex(ptr, x + rx - ux, y + ry - uy, z + rz - uz, u1, v1, color, light);
      vertex(ptr + VERTEX_SIZE, x + rx + ux, y + ry + uy, z + rz + uz, u1, v0, color, light);
      vertex(ptr + VERTEX_SIZE * 2, x - rx + ux, y - ry + uy, z - rz + uz, u0, v0, color, light);
      vertex(ptr + VERTEX_SIZE * 3, x - rx - ux, y - ry - uy, z - rz - uz, u0, v1, color, light);
   }

   private static void vertex(long ptr, float x, float y, float z, float u, float v, int color, int light) {
      MemoryUtil.memPutFloat(ptr, x);
      MemoryUtil.memPutFloat(ptr + 4L, y);
      MemoryUtil.memPutFloat(ptr + 8L, z);
      MemoryUtil.memPutFloat(ptr + 12L, u);
      MemoryUtil.memPutFloat(ptr + 16L, v);
      MemoryUtil.memPutInt(ptr + 20L, color);
      MemoryUtil.memPutInt(ptr + 24L, light);
   }
}
