package net.vulkanmod.render.chunk.graph;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.Arrays;
import java.util.Set;
import net.minecraft.client.renderer.texture.SpriteContents;

public class SectionNodes {
   static final int ALL_DIRECTIONS = 63;
   static final int NOT_EMPTY = 1 << 6;
   static final int ANIMATED = 1 << 7;
   static final int BLOCK_ENTITIES = 1 << 8;
   static final int OUT_OF_REACH = 1 << 11;
   private static final int CONTENT = NOT_EMPTY | ANIMATED | BLOCK_ENTITIES;
   private static final int WEST_EDGE = 1 << 9;
   private static final int EAST_EDGE = 1 << 10;
   final int[] flags;
   final long[] visibility;
   final int[] cells;
   final int[] origins;
   final long[] nodes;
   final boolean[] dirty;
   final boolean[] changedColumns;
   private final int[] spriteSets;
   private final Object2IntOpenHashMap<Set<SpriteContents>> spriteSetIds = new Object2IntOpenHashMap<>();
   private final ObjectArrayList<SpriteContents[]> spritesById = new ObjectArrayList<>();
   private final IntArrayList spriteSetFrames = new IntArrayList();
   boolean columnsChanged = true;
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
      this.spriteSets = new int[this.size];
      this.changedColumns = new boolean[width * width];
      Arrays.fill(this.changedColumns, true);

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

   private void setContent(int index, int flag, boolean value) {
      if ((this.flags[index] & flag) != 0 != value) {
         this.setFlag(index, flag, value);
         this.columnChanged(index);
      }
   }

   public void columnChanged(int index) {
      this.changedColumns[index / this.layer * this.width + index % this.width] = true;
      this.columnsChanged = true;
   }

   boolean hasContent(int index) {
      return (this.flags[index] & CONTENT) != 0;
   }

   void setOutOfReach(int index, boolean outOfReach) {
      this.setFlag(index, OUT_OF_REACH, outOfReach);
   }

   public boolean isOutOfReach(int index) {
      return (this.flags[index] & OUT_OF_REACH) != 0;
   }

   public void setConnected(int index, int direction, boolean connected) {
      this.setFlag(index, 1 << direction, connected);
   }

   public void setCompletelyEmpty(int index, boolean empty) {
      this.setContent(index, NOT_EMPTY, !empty);
   }

   public boolean isCompletelyEmpty(int index) {
      return (this.flags[index] & NOT_EMPTY) == 0;
   }

   public void setAnimatedSprites(int index, SpriteContents[] sprites) {
      this.setContent(index, ANIMATED, sprites.length > 0);
      if (sprites.length > 0) {
         this.spriteSets[index] = this.spriteSetIds.computeIfAbsent(Set.of(sprites), set -> {
            this.spritesById.add(sprites);
            this.spriteSetFrames.add(-1);
            return this.spritesById.size() - 1;
         });
      }
   }

   public int getSpriteSet(int index) {
      return (this.flags[index] & ANIMATED) != 0 ? this.spriteSets[index] : -1;
   }

   void collectSprites(int index, int frame, ObjectArrayList<SpriteContents[]> sprites) {
      int set = this.spriteSets[index];
      if (this.spriteSetFrames.getInt(set) != frame) {
         this.spriteSetFrames.set(set, frame);
         sprites.add(this.spritesById.get(set));
      }
   }

   public void setContainsBlockEntities(int index, boolean containsBlockEntities) {
      this.setContent(index, BLOCK_ENTITIES, containsBlockEntities);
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
      this.columnChanged(index);
   }

   public void finish(int index) {
      this.dirty[index] = false;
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
