package net.vulkanmod.render.chunk.graph;

import java.util.Arrays;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.vulkanmod.render.chunk.ChunkStatusMap;
import net.vulkanmod.render.chunk.RenderSection;
import net.vulkanmod.render.chunk.SectionGrid;

final class SearchBounds {
   private final Level level;
   private final ChunkStatusMap chunkStatusMap;
   private final RenderSection[] sections;
   private final SectionNodes nodes;
   private final int width;
   private final int height;
   private final short[] lowest;
   private final short[] highest;
   private final short[] reachDown;
   private final short[] reachUp;
   private final short[] floor;
   private final short[] ceiling;
   private int cameraIndex = -1;
   private int west = -1;
   private int north = -1;

   SearchBounds(Level level, SectionGrid grid, ChunkStatusMap chunkStatusMap) {
      this.level = level;
      this.chunkStatusMap = chunkStatusMap;
      this.sections = grid.sections;
      this.nodes = grid.getNodes();
      this.width = grid.getWidth();
      this.height = grid.getHeight();
      int columns = width * width;
      this.lowest = new short[columns];
      this.highest = new short[columns];
      this.reachDown = new short[columns];
      this.reachUp = new short[columns];
      this.floor = new short[columns];
      this.ceiling = new short[columns];
      Arrays.fill(this.ceiling, (short)(this.height - 1));
   }

   void update(int camera, int west, int north) {
      boolean changed = this.updateColumns();
      if (!changed && camera == this.cameraIndex && west == this.west && north == this.north) {
         return;
      }

      this.cameraIndex = camera;
      this.west = west;
      this.north = north;
      int cameraX = Math.floorMod(camera % this.width - west, this.width);
      int cameraY = camera / this.width % this.height;
      int cameraZ = Math.floorMod(camera / (this.width * this.height) - north, this.width);

      for (int z = 0; z < cameraZ; z++) {
         this.reachRow(z, cameraX, z - 1, -1);
      }

      for (int z = this.width - 1; z > cameraZ; z--) {
         this.reachRow(z, cameraX, z + 1 == this.width ? -1 : z + 1, -1);
      }

      this.reachRow(cameraZ, cameraX, cameraZ - 1, cameraZ + 1 == this.width ? -1 : cameraZ + 1);

      for (int z = 0, i = 0; z < this.width; z++) {
         int row = this.wrap(z + north) * this.width;

         for (int x = 0; x < this.width; x++, i++) {
            this.setRange(row + this.wrap(x + west), Math.min(this.reachDown[i], cameraY), Math.max(this.reachUp[i], cameraY));
         }
      }
   }

   void clear() {
      this.cameraIndex = -1;

      for (int column = 0; column < this.floor.length; column++) {
         this.setRange(column, 0, this.height - 1);
      }
   }

   private boolean updateColumns() {
      if (!this.nodes.columnsChanged) {
         return false;
      }

      this.nodes.columnsChanged = false;
      boolean[] changedColumns = this.nodes.changedColumns;
      boolean changed = false;

      for (int column = 0; column < changedColumns.length; column++) {
         if (!changedColumns[column]) {
            continue;
         }

         changedColumns[column] = false;
         int bottom = this.height;
         int top = -1;
         boolean ready = this.finishAir(column);

         for (int y = 0; y < this.height; y++) {
            int index = this.sectionIndex(column, y);
            if (this.nodes.hasContent(index) || ready && this.nodes.isDirty(index)) {
               bottom = Math.min(bottom, y);
               top = y;
            }
         }

         changed |= this.lowest[column] != bottom || this.highest[column] != top;
         this.lowest[column] = (short)bottom;
         this.highest[column] = (short)top;
      }

      return changed;
   }

   private boolean finishAir(int column) {
      RenderSection first = this.sections[this.sectionIndex(column, 0)];
      int chunkX = first.xOffset >> 4;
      int chunkZ = first.zOffset >> 4;
      if (!this.chunkStatusMap.chunkRenderReady(chunkX, chunkZ)) {
         return false;
      }

      LevelChunkSection[] blocks = null;

      for (int y = 0; y < this.height; y++) {
         int index = this.sectionIndex(column, y);
         if (!this.nodes.isDirty(index) || this.nodes.hasContent(index)) {
            continue;
         }

         if (blocks == null) {
            blocks = this.level.getChunk(chunkX, chunkZ).getSections();
         }

         if (blocks[y].hasOnlyAir()) {
            this.sections[index].finishAir();
         }
      }

      return true;
   }

   private void reachRow(int z, int cameraX, int outer, int otherOuter) {
      int last = this.width - 1;

      for (int x = 0; x < cameraX; x++) {
         this.reach(x, z, outer, otherOuter, x - 1, -1);
      }

      for (int x = last; x > cameraX; x--) {
         this.reach(x, z, outer, otherOuter, x == last ? -1 : x + 1, -1);
      }

      this.reach(cameraX, z, outer, otherOuter, cameraX - 1, cameraX == last ? -1 : cameraX + 1);
   }

   private void reach(int x, int z, int outerZ, int otherOuterZ, int outerX, int otherOuterX) {
      int column = this.wrap(z + this.north) * this.width + this.wrap(x + this.west);
      int row = z * this.width;
      int down = this.lowest[column];
      int up = this.highest[column];
      if (outerZ >= 0) {
         int i = outerZ * this.width + x;
         down = Math.min(down, this.reachDown[i]);
         up = Math.max(up, this.reachUp[i]);
      }

      if (otherOuterZ >= 0) {
         int i = otherOuterZ * this.width + x;
         down = Math.min(down, this.reachDown[i]);
         up = Math.max(up, this.reachUp[i]);
      }

      if (outerX >= 0) {
         down = Math.min(down, this.reachDown[row + outerX]);
         up = Math.max(up, this.reachUp[row + outerX]);
      }

      if (otherOuterX >= 0) {
         down = Math.min(down, this.reachDown[row + otherOuterX]);
         up = Math.max(up, this.reachUp[row + otherOuterX]);
      }

      this.reachDown[row + x] = (short)down;
      this.reachUp[row + x] = (short)up;
   }

   private void setRange(int column, int bottom, int top) {
      if (this.floor[column] == bottom && this.ceiling[column] == top) {
         return;
      }

      this.floor[column] = (short)bottom;
      this.ceiling[column] = (short)top;

      for (int y = 0; y < this.height; y++) {
         this.nodes.setOutOfReach(this.sectionIndex(column, y), y < bottom || y > top);
      }
   }

   private int sectionIndex(int column, int y) {
      return (column / this.width * this.height + y) * this.width + column % this.width;
   }

   private int wrap(int i) {
      return i >= this.width ? i - this.width : i;
   }
}
