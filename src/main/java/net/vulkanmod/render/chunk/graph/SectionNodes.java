package net.vulkanmod.render.chunk.graph;

public class SectionNodes {
   static final int ALL_DIRECTIONS = 63;
   static final int NOT_EMPTY = 1 << 6;
   static final int ANIMATED = 1 << 7;
   static final int BLOCK_ENTITIES = 1 << 8;
   private static final int WEST_EDGE = 1 << 9;
   private static final int EAST_EDGE = 1 << 10;
   final int[] flags;
   final long[] visibility;
   final int[] cells;
   final int[] origins;
   final long[] nodes;
   final boolean[] dirty;
   private final int width;
   private final int layer;
   private final int size;

   public SectionNodes(int width, int height) {
      this.width = width;
      this.layer = width * height;
      this.size = this.layer * width;
      this.flags = new int[this.size];
      this.visibility = new long[this.size];
      this.cells = new int[this.size];
      this.origins = new int[this.size * 3];
      this.nodes = new long[this.size];
      this.dirty = new boolean[this.size];

      for (int i = 0; i < this.size; i += width) {
         this.flags[i] |= WEST_EDGE;
         this.flags[i + width - 1] |= EAST_EDGE;
      }
   }

   int neighbour(int index, int direction) {
      switch (direction) {
         case 0:
            return index - this.width;
         case 1:
            return index + this.width;
         case 2:
            int north = index - this.layer;
            return north < 0 ? north + this.size : north;
         case 3:
            int south = index + this.layer;
            return south >= this.size ? south - this.size : south;
         case 4:
            return (this.flags[index] & WEST_EDGE) != 0 ? index + this.width - 1 : index - 1;
         default:
            return (this.flags[index] & EAST_EDGE) != 0 ? index - this.width + 1 : index + 1;
      }
   }

   private void setFlag(int index, int flag, boolean value) {
      this.flags[index] = value ? this.flags[index] | flag : this.flags[index] & ~flag;
   }

   public void setConnected(int index, int direction, boolean connected) {
      this.setFlag(index, 1 << direction, connected);
   }

   public void setCompletelyEmpty(int index, boolean empty) {
      this.setFlag(index, NOT_EMPTY, !empty);
   }

   public boolean isCompletelyEmpty(int index) {
      return (this.flags[index] & NOT_EMPTY) == 0;
   }

   public void setAnimated(int index, boolean animated) {
      this.setFlag(index, ANIMATED, animated);
   }

   public void setContainsBlockEntities(int index, boolean containsBlockEntities) {
      this.setFlag(index, BLOCK_ENTITIES, containsBlockEntities);
   }

   public boolean containsBlockEntities(int index) {
      return (this.flags[index] & BLOCK_ENTITIES) != 0;
   }

   public void setVisibility(int index, long visibility) {
      this.visibility[index] = visibility;
   }

   public long getVisibility(int index) {
      return this.visibility[index];
   }

   public void setDirty(int index, boolean dirty) {
      this.dirty[index] = dirty;
   }

   public boolean isDirty(int index) {
      return this.dirty[index];
   }

   public void setPosition(int index, int cell, int x, int y, int z) {
      this.cells[index] = cell;
      this.origins[index * 3] = x;
      this.origins[index * 3 + 1] = y;
      this.origins[index * 3 + 2] = z;
   }

   public int getLastFrame(int index) {
      return (int)(this.nodes[index] >>> 32);
   }
}
