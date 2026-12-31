package net.vulkanmod.render.chunk;

import net.actinium.perf.SpriteActivity;
import net.minecraft.client.renderer.texture.SpriteContents;

import com.google.common.collect.Sets;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import java.util.Collection;
import java.util.Set;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.vulkanmod.render.chunk.buffer.AreaBuffer;
import net.vulkanmod.render.chunk.buffer.DrawBuffers;
import net.vulkanmod.render.chunk.buffer.DrawParametersBuffer;
import net.vulkanmod.render.chunk.build.RenderRegion;
import net.vulkanmod.render.chunk.build.RenderRegionBuilder;
import net.vulkanmod.render.chunk.build.task.BuildTask;
import net.vulkanmod.render.chunk.build.task.ChunkTask;
import net.vulkanmod.render.chunk.build.task.CompiledSection;
import net.vulkanmod.render.chunk.build.task.SortTransparencyTask;
import net.vulkanmod.render.chunk.build.task.TaskDispatcher;
import net.vulkanmod.render.chunk.cull.QuadFacing;
import net.vulkanmod.render.chunk.graph.SectionNodes;
import net.vulkanmod.render.chunk.util.Util;
import net.vulkanmod.render.vertex.TerrainRenderType;
import org.joml.Vector3d;

public class RenderSection {
   private final SectionNodes nodes;
   private ChunkArea chunkArea;
   public short inAreaIndex;
   public RenderSection adjDown;
   public RenderSection adjUp;
   public RenderSection adjNorth;
   public RenderSection adjSouth;
   public RenderSection adjWest;
   public RenderSection adjEast;
   private final RenderSection.CompileStatus compileStatus = new RenderSection.CompileStatus();
   private boolean playerChanged;
   public int xOffset;
   public int yOffset;
   public int zOffset;
   public final int index;
   public byte layerMask;
   public boolean occluded;
   public int occlusionStamp;
   private SpriteContents[] animatedSprites = SpriteActivity.NONE;

   public RenderSection(SectionNodes nodes, int index, int x, int y, int z) {
      this.nodes = nodes;
      this.index = index;
      nodes.setDirty(index, true);
      this.xOffset = x;
      this.yOffset = y;
      this.zOffset = z;
   }

   public void setOrigin(int x, int y, int z) {
      this.reset();
      this.xOffset = x;
      this.yOffset = y;
      this.zOffset = z;
   }

   public void setAdjacent(RenderSection adjacent, int direction) {
      switch (direction) {
         case 0:
            this.adjDown = adjacent;
            adjacent.adjUp = this;
            this.addAdjDir(adjacent, direction);
            break;
         case 1:
            this.adjUp = adjacent;
            adjacent.adjDown = this;
            this.addAdjDir(adjacent, direction);
            break;
         case 2:
            this.adjNorth = adjacent;
            adjacent.adjSouth = this;
            this.addAdjDir(adjacent, direction);
            break;
         case 3:
            this.adjSouth = adjacent;
            adjacent.adjNorth = this;
            this.addAdjDir(adjacent, direction);
            break;
         case 4:
            this.adjWest = adjacent;
            adjacent.adjEast = this;
            this.addAdjDir(adjacent, direction);
            break;
         case 5:
            this.adjEast = adjacent;
            adjacent.adjWest = this;
            this.addAdjDir(adjacent, direction);
      }
   }

   public void resetAdjacent(int direction) {
      switch (direction) {
         case 0:
            RenderSection adjacentxxxxx = this.adjDown;
            if (adjacentxxxxx != null) {
               adjacentxxxxx.adjUp = null;
               this.removeAdjDir(adjacentxxxxx, direction);
            }
            break;
         case 1:
            RenderSection adjacentxxxx = this.adjUp;
            if (adjacentxxxx != null) {
               adjacentxxxx.adjDown = null;
               this.removeAdjDir(adjacentxxxx, direction);
            }
            break;
         case 2:
            RenderSection adjacentxxx = this.adjNorth;
            if (adjacentxxx != null) {
               adjacentxxx.adjSouth = null;
               this.removeAdjDir(adjacentxxx, direction);
            }
            break;
         case 3:
            RenderSection adjacentxx = this.adjSouth;
            if (adjacentxx != null) {
               adjacentxx.adjNorth = null;
               this.removeAdjDir(adjacentxx, direction);
            }
            break;
         case 4:
            RenderSection adjacentx = this.adjWest;
            if (adjacentx != null) {
               adjacentx.adjEast = null;
               this.removeAdjDir(adjacentx, direction);
            }
            break;
         case 5:
            RenderSection adjacent = this.adjEast;
            if (adjacent != null) {
               adjacent.adjWest = null;
               this.removeAdjDir(adjacent, direction);
            }
      }
   }

   private void addAdjDir(RenderSection adjacent, int direction) {
      this.nodes.setConnected(this.index, direction, true);
      this.nodes.setConnected(adjacent.index, Util.getOppositeDirIdx((byte)direction), true);
   }

   private void removeAdjDir(RenderSection adjacent, int direction) {
      this.nodes.setConnected(this.index, direction, false);
      this.nodes.setConnected(adjacent.index, Util.getOppositeDirIdx((byte)direction), false);
   }

   public boolean resortTransparency(TaskDispatcher taskDispatcher, Vector3d cameraPos) {
      CompiledSection compiledSection = this.getCompiledSection();
      if (this.compileStatus.sortTask != null) {
         this.compileStatus.sortTask.cancel();
      }

      if (!compiledSection.hasTransparencyState()) {
         return false;
      }

      this.compileStatus.sortTask = ChunkTask.createSortTask(this, cameraPos);
      taskDispatcher.schedule(this.compileStatus.sortTask);
      return true;
   }

   public boolean rebuildChunkAsync(TaskDispatcher dispatcher, RenderRegionBuilder renderRegionCache, Vector3d cameraPos) {
      BuildTask chunkCompileTask = this.createCompileTask(renderRegionCache, cameraPos);
      if (chunkCompileTask == null) {
         return false;
      }

      dispatcher.schedule(chunkCompileTask);
      return true;
   }

   public void rebuildChunkSync(TaskDispatcher dispatcher, RenderRegionBuilder renderRegionCache) {
   }

   public BuildTask createCompileTask(RenderRegionBuilder renderRegionCache, Vector3d cameraPos) {
      boolean flag = this.cancelTasks();
      Level level = WorldRenderer.getLevel();
      int secX = this.xOffset >> 4;
      int secZ = this.zOffset >> 4;
      int secY = this.yOffset >> 4;
      if (!ChunkStatusMap.INSTANCE.chunkRenderReady(secX, secZ)) {
         return null;
      }

      RenderRegion renderRegion = renderRegionCache.createRegion(level, secX, secY, secZ);
      boolean flag1 = this.compileStatus.compiledSection == CompiledSection.UNCOMPILED;
      this.compileStatus.buildTask = ChunkTask.createBuildTask(this, renderRegion, cameraPos, !flag1 || flag);
      return this.compileStatus.buildTask;
   }

   protected boolean cancelTasks() {
      boolean flag = false;
      if (this.compileStatus.buildTask != null) {
         this.compileStatus.buildTask.cancel();
         this.compileStatus.buildTask = null;
         flag = true;
      }

      if (this.compileStatus.sortTask != null) {
         this.compileStatus.sortTask.cancel();
         this.compileStatus.sortTask = null;
      }

      return flag;
   }

   public void setNotDirty() {
      this.nodes.setDirty(this.index, false);
      this.playerChanged = false;
   }

   public boolean isDirty() {
      return this.nodes.isDirty(this.index);
   }

   public boolean isDirtyFromPlayer() {
      return this.isDirty() && this.playerChanged;
   }

   public int xOffset() {
      return this.xOffset;
   }

   public int yOffset() {
      return this.yOffset;
   }

   public int zOffset() {
      return this.zOffset;
   }

   public void resetDrawParameters(TerrainRenderType renderType) {
      this.layerMask = (byte)(this.layerMask & ~(1 << renderType.ordinal()));
      for (int i = 0; i < QuadFacing.COUNT; i++) {
         DrawBuffers drawBuffers = this.chunkArea.getDrawBuffers();
         long ptr = DrawParametersBuffer.getParamsPtr(drawBuffers.getDrawParamsPtr(), this.inAreaIndex, renderType.ordinal(), i);
         AreaBuffer areaBuffer = drawBuffers.getAreaBuffer(renderType);
         int vertexOffset = DrawParametersBuffer.getVertexOffset(ptr);
         if (areaBuffer != null && vertexOffset != -1) {
            int segmentOffset = vertexOffset * drawBuffers.vertexSize;
            areaBuffer.setSegmentFree(segmentOffset);
         }

         DrawParametersBuffer.resetParameters(ptr);
      }
   }

   public void setChunkArea(ChunkArea chunkArea) {
      this.chunkArea = chunkArea;
      int cell = chunkArea.getFrustumCell(this.xOffset, this.yOffset, this.zOffset);
      this.nodes.setPosition(this.index, cell, this.xOffset, this.yOffset, this.zOffset);
   }

   public ChunkArea getChunkArea() {
      return this.chunkArea;
   }

   public CompiledSection getCompiledSection() {
      return this.compileStatus.compiledSection;
   }

   public boolean isCompiled() {
      return this.compileStatus.compiledSection != CompiledSection.UNCOMPILED;
   }

   public void setVisibility(long visibility) {
      this.nodes.setVisibility(this.index, visibility);
   }

   public void setCompletelyEmpty(boolean b) {
      this.nodes.setCompletelyEmpty(this.index, b);
   }

   public void setContainsBlockEntities(boolean b) {
      this.nodes.setContainsBlockEntities(this.index, b);
   }

   public long getVisibility() {
      return this.nodes.getVisibility(this.index);
   }

   public boolean isCompletelyEmpty() {
      return this.nodes.isCompletelyEmpty(this.index);
   }

   public boolean containsBlockEntities() {
      return this.nodes.containsBlockEntities(this.index);
   }

   public void updateGlobalBlockEntities(Collection<BlockEntity> fullSet) {
      Set<BlockEntity> sectionSet = this.compileStatus.globalBlockEntities;
      if (sectionSet.size() != fullSet.size() || !sectionSet.containsAll(fullSet)) {
         Set<BlockEntity> toRemove = Sets.newHashSet(sectionSet);
         Set<BlockEntity> toAdd = Sets.newHashSet(fullSet);
         toAdd.removeAll(sectionSet);
         toRemove.removeAll(fullSet);
         sectionSet.clear();
         sectionSet.addAll(fullSet);
      }
   }

   private void reset() {
      this.cancelTasks();
      this.compileStatus.compiledSection = CompiledSection.UNCOMPILED;
      this.nodes.setDirty(this.index, true);
      this.setVisibility(0L);
      this.setCompletelyEmpty(true);
      this.occluded = false;
      this.layerMask = 0;
      this.setAnimatedSprites(SpriteActivity.NONE);
      this.resetDrawParameters();
   }

   private void resetDrawParameters() {
      if (this.chunkArea != null) {
         long basePtr = this.chunkArea.getDrawBuffers().getDrawParamsPtr();

         for (TerrainRenderType renderType : TerrainRenderType.VALUES) {
            for (QuadFacing facing : QuadFacing.VALUES) {
               long ptr = DrawParametersBuffer.getParamsPtr(basePtr, this.inAreaIndex, renderType.ordinal(), facing.ordinal());
               DrawParametersBuffer.resetParameters(ptr);
            }
         }
      }
   }

   public void setDirty(boolean playerChanged) {
      this.playerChanged = playerChanged || this.isDirty() && this.playerChanged;
      this.nodes.setDirty(this.index, true);
      if (playerChanged) {
         WorldRenderer.getInstance().scheduleGraphUpdate();
      } else {
         WorldRenderer.getInstance().scheduleDeferredGraphUpdate();
      }
   }

   public void setCompiledSection(CompiledSection compiledSection) {
      this.compileStatus.compiledSection = compiledSection;
      this.setAnimatedSprites(compiledSection.getAnimatedSprites());
   }

   private void setAnimatedSprites(SpriteContents[] sprites) {
      this.animatedSprites = sprites;
      this.nodes.setAnimated(this.index, sprites.length > 0);
   }

   public SpriteContents[] getAnimatedSprites() {
      return this.animatedSprites;
   }

   public int getLastFrame() {
      return this.nodes.getLastFrame(this.index);
   }

   static class CompileStatus {
      CompiledSection compiledSection = CompiledSection.UNCOMPILED;
      Set<BlockEntity> globalBlockEntities = new ObjectOpenHashSet();
      BuildTask buildTask;
      SortTransparencyTask sortTask;
   }
}
