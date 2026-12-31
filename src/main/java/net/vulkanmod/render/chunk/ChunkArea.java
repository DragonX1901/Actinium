package net.vulkanmod.render.chunk;

import net.vulkanmod.render.chunk.buffer.DrawBuffers;
import net.vulkanmod.render.chunk.util.StaticQueue;
import org.joml.Vector3i;

public class ChunkArea {
   public final int index;
   final DrawBuffers drawBuffers;
   final Vector3i position;
   public static final int FRUSTUM_CELLS = 64;
   int sectionsContained = 0;
   public final StaticQueue<RenderSection> sectionQueue = new StaticQueue<>(512);

   public ChunkArea(int i, Vector3i origin, int minHeight) {
      this.index = i;
      this.position = origin;
      this.drawBuffers = new DrawBuffers(i, origin, minHeight);
   }

   public int getFrustumCell(int x, int y, int z) {
      int dx = x - this.position.x;
      int dy = y - this.position.y;
      int dz = z - this.position.z;
      int i = (dx >> 1 & 32) + (dy >> 2 & 16) + (dz >> 3 & 8);
      int xSub = dx >> 3 & 4;
      int ySub = dy >> 4 & 2;
      int zSub = dz >> 5 & 1;
      return this.index * FRUSTUM_CELLS + i + xSub + ySub + zSub;
   }

   public DrawBuffers getDrawBuffers() {
      return this.drawBuffers;
   }

   public void resetQueue() {
      this.sectionQueue.clear();
   }

   public void setPosition(int x, int y, int z) {
      this.position.set(x, y, z);
   }

   public Vector3i getPosition() {
      return this.position;
   }

   public void addSection() {
      this.sectionsContained++;
   }

   public void removeSection() {
      this.sectionsContained--;
      if (this.sectionsContained == 0) {
         this.drawBuffers.releaseBuffers();
      }
   }

   public void releaseBuffers() {
      this.drawBuffers.releaseBuffers();
   }

   public void free() {
      this.drawBuffers.free();
   }
}
