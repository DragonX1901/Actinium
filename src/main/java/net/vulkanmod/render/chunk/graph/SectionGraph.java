package net.vulkanmod.render.chunk.graph;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.actinium.perf.FrameBudget;
import net.vulkanmod.Initializer;
import net.vulkanmod.interfaces.FrustumMixed;
import net.vulkanmod.render.chunk.ChunkArea;
import net.vulkanmod.render.chunk.ChunkAreaManager;
import net.vulkanmod.render.chunk.ChunkStatusMap;
import net.vulkanmod.render.chunk.RenderSection;
import net.vulkanmod.render.chunk.SectionGrid;
import net.vulkanmod.render.chunk.WorldRenderer;
import net.vulkanmod.render.chunk.build.RenderRegionBuilder;
import net.vulkanmod.render.chunk.build.task.TaskDispatcher;
import net.vulkanmod.render.chunk.frustum.AreaCulling;
import net.vulkanmod.render.chunk.frustum.VFrustum;
import net.vulkanmod.render.chunk.util.AreaSetQueue;
import net.vulkanmod.render.chunk.util.ResettableQueue;
import net.vulkanmod.render.profiling.Profiler;
import org.joml.Vector3d;

public class SectionGraph {
   public static final float APEX_OFFSET = 8.0F;
   private static final int SOURCE_SHIFT = 6;
   private static final int FROM_SHIFT = 12;
   private static final int STEPS_SHIFT = 16;
   private static final int CHANGES_SHIFT = 24;
   private static final int FROM_CAMERA = 7;
   private static final int UNREACHED = 127;
   Minecraft minecraft;
   private final Level level;
   private final SectionGrid sectionGrid;
   private final ChunkAreaManager chunkAreaManager;
   private final TaskDispatcher taskDispatcher;
   private final SectionNodes nodes;
   private final SearchBounds bounds;
   private boolean reachedBounds;
   private final int[] visible;
   private int visibleCount;
   private AreaSetQueue chunkAreaQueue;
   private int lastFrame;
   private final ResettableQueue<RenderSection> blockEntitiesSections = new ResettableQueue<>();
   private final ResettableQueue<RenderSection> rebuildQueue = new ResettableQueue<>();
   private int rebuildCursor;
   private final ObjectArrayList<SpriteContents[]> visibleSprites = new ObjectArrayList<>();
   private VFrustum frustum;
   public RenderRegionBuilder renderRegionCache;
   int nonEmptyChunks;

   public SectionGraph(Level level, SectionGrid sectionGrid, TaskDispatcher taskDispatcher, ChunkStatusMap chunkStatusMap) {
      this.level = level;
      this.sectionGrid = sectionGrid;
      this.nodes = sectionGrid.getNodes();
      this.bounds = new SearchBounds(level, sectionGrid, chunkStatusMap);
      this.visible = new int[sectionGrid.getSectionCount()];
      this.chunkAreaManager = sectionGrid.getChunkAreaManager();
      this.taskDispatcher = taskDispatcher;
      this.chunkAreaQueue = new AreaSetQueue(sectionGrid.getChunkAreaManager().size);
      this.minecraft = Minecraft.getInstance();
      this.renderRegionCache = WorldRenderer.getInstance().renderRegionCache;
   }

   public void update(Camera camera, Frustum frustum, boolean spectator) {
      Profiler profiler = Profiler.getMainProfiler();
      ProfilerFiller mcProfiler = WorldRenderer.getLevel().getProfiler();
      BlockPos blockpos = camera.getBlockPosition();
      mcProfiler.popPush("update");
      boolean flag = this.minecraft.smartCull;
      if (spectator && this.level.getBlockState(blockpos).isSolidRender(this.level, blockpos)) {
         flag = false;
      }

      profiler.push("frustum");
      this.frustum = ((FrustumMixed)frustum).customFrustum().offsetToFullyIncludeCameraCube(8).offsetBack(APEX_OFFSET);
      this.sectionGrid.updateFrustumVisibility(this.frustum);
      profiler.pop();
      mcProfiler.push("partial_update");
      this.initUpdate();
      this.initializeQueueForFullUpdate(camera);
      this.findVisibleSections(flag);

      this.scheduleRebuilds();
      mcProfiler.pop();
   }

   private void initializeQueueForFullUpdate(Camera camera) {
      Vec3 vec3 = camera.getPosition();
      BlockPos blockpos = camera.getBlockPosition();
      RenderSection renderSection = this.sectionGrid.getSectionAtBlockPos(blockpos);
      if (renderSection == null) {
         this.bounds.clear();
         boolean flag = blockpos.getY() > this.level.getMinBuildHeight();
         int y = flag ? this.level.getMaxBuildHeight() - 8 : this.level.getMinBuildHeight() + 8;
         int x = Mth.floor(vec3.x / 16.0) * 16;
         int z = Mth.floor(vec3.z / 16.0) * 16;
         int renderDistance = WorldRenderer.getInstance().getRenderDistance();

         for (int x1 = -renderDistance; x1 <= renderDistance; x1++) {
            for (int z1 = -renderDistance; z1 <= renderDistance; z1++) {
               RenderSection section = this.sectionGrid
                  .getSectionAtBlockPos(new BlockPos(x + SectionPos.sectionToBlockCoord(x1, 8), y, z + SectionPos.sectionToBlockCoord(z1, 8)));
               if (section != null) {
                  this.addFirstNode(section);
               }
            }
         }
      } else {
         this.bounds.update(renderSection.index, this.sectionGrid.getWestColumn(), this.sectionGrid.getNorthColumn());
         this.addFirstNode(renderSection);
      }
   }

   private void addFirstNode(RenderSection section) {
      this.nodes.nodes[section.index] = (long)this.lastFrame << 32 | FROM_CAMERA << FROM_SHIFT | SectionNodes.ALL_DIRECTIONS;
      this.visible[this.visibleCount++] = section.index;
   }

   private void initUpdate() {
      this.resetUpdateQueues();
      this.lastFrame++;
      this.nonEmptyChunks = 0;
   }

   private void resetUpdateQueues() {
      this.chunkAreaQueue.clear();
      this.sectionGrid.getChunkAreaManager().resetQueues();
      this.visibleCount = 0;
      this.blockEntitiesSections.clear();
      this.rebuildQueue.clear();
      this.rebuildCursor = 0;
      this.visibleSprites.clear();
   }

   private void findVisibleSections(boolean cullHidden) {
      int maxDirectionChanges = cullHidden ? Initializer.CONFIG.advCulling - 1 : UNREACHED;
      SectionNodes data = this.nodes;
      RenderSection[] sections = this.sectionGrid.sections;
      ChunkArea[] areas = this.chunkAreaManager.getChunkAreas();
      byte[] frustumCells = this.chunkAreaManager.getFrustumCells();
      long[] nodes = data.nodes;
      int[] queue = this.visible;
      int frame = this.lastFrame;
      int tail = this.visibleCount;
      boolean reachedBounds = false;

      for (int head = 0; head < tail; head++) {
         int index = queue[head];
         int node = (int)nodes[index];
         int changes = node >>> CHANGES_SHIFT;
         int cell = data.cells[index];
         if (changes > maxDirectionChanges || !this.inFrustum(frustumCells[cell], data.origins, index * 3)) {
            continue;
         }

         int flags = data.flags[index];
         boolean notEmpty = (flags & SectionNodes.NOT_EMPTY) != 0;
         if (notEmpty) {
            ChunkArea area = areas[cell / ChunkArea.FRUSTUM_CELLS];
            if (area.sectionQueue.size() == 0) {
               this.chunkAreaQueue.add(area);
            }

            area.sectionQueue.add(sections[index]);
            this.nonEmptyChunks++;
         }

         if ((flags & SectionNodes.ANIMATED) != 0 && notEmpty) {
            data.collectSprites(index, frame, this.visibleSprites);
         }

         if ((flags & SectionNodes.BLOCK_ENTITIES) != 0 || data.dirty[index]) {
            this.collect(sections[index], flags, data.dirty[index]);
         }

         int from = node >>> FROM_SHIFT & 7;
         int open = node & flags & SectionNodes.ALL_DIRECTIONS;
         if (cullHidden && from != FROM_CAMERA) {
            open &= (int)(data.visibility[index] >>> ((from ^ 1) << 3));
         }

         int steps = Math.min((node >>> STEPS_SHIFT & 127) + 1, 127);

         for (; open != 0; open &= open - 1) {
            int direction = Integer.numberOfTrailingZeros(open);
            int source = 1 << direction + SOURCE_SHIFT;
            int next = data.neighbour(index, direction);
            if ((data.flags[next] & SectionNodes.OUT_OF_REACH) != 0) {
               reachedBounds = true;
               continue;
            }

            long nextNode = nodes[next];
            int state = (int)nextNode;
            if ((int)(nextNode >>> 32) != frame) {
               state = (steps < 10 ? 0 : UNREACHED) << CHANGES_SHIFT
                  | steps << STEPS_SHIFT
                  | direction << FROM_SHIFT
                  | node & SectionNodes.ALL_DIRECTIONS & ~(1 << (direction ^ 1));
               queue[tail++] = next;
            }

            int nextChanges = changes + ((node & source) == 0 && notEmpty ? 1 : 0);
            state |= source;
            if (nextChanges < state >>> CHANGES_SHIFT) {
               state = state & (1 << CHANGES_SHIFT) - 1 | nextChanges << CHANGES_SHIFT;
            }

            nodes[next] = (long)frame << 32 | state;
         }
      }

      this.visibleCount = tail;
      this.reachedBounds = reachedBounds;
   }

   private void collect(RenderSection section, int flags, boolean dirty) {
      if ((flags & SectionNodes.BLOCK_ENTITIES) != 0) {
         this.blockEntitiesSections.ensureCapacity(1);
         this.blockEntitiesSections.add(section);
      }

      if (dirty) {
         this.rebuildQueue.ensureCapacity(1);
         this.rebuildQueue.add(section);
      }
   }

   private boolean inFrustum(byte cell, int[] origins, int at) {
      if (cell != AreaCulling.INTERSECTS) {
         return cell == AreaCulling.INSIDE;
      }

      int x = origins[at];
      int y = origins[at + 1];
      int z = origins[at + 2];
      return this.frustum.testFrustum(x, y, z, x + 16, y + 16, z + 16);
   }

   public void scheduleRebuilds() {
      int size = this.rebuildQueue.size();
      int i = this.rebuildCursor;
      if (i >= size) {
         return;
      }

      long deadline = FrameBudget.open(40);
      this.renderRegionCache.beginBatch();

      try {
         Vector3d cameraPos = WorldRenderer.getCameraPos();

         while (i < size) {
            RenderSection section = this.rebuildQueue.get(i++);
            if (section.isDirty()) {
               section.rebuildChunkAsync(this.taskDispatcher, this.renderRegionCache, cameraPos);
               section.setNotDirty();
               if (System.nanoTime() >= deadline) {
                  break;
               }
            }
         }
      } finally {
         this.renderRegionCache.endBatch();
      }

      this.rebuildCursor = i;
      FrameBudget.close(i < size);
   }

   public AreaSetQueue getChunkAreaQueue() {
      return this.chunkAreaQueue;
   }

   public ObjectArrayList<SpriteContents[]> getVisibleSprites() {
      return this.visibleSprites;
   }

   public int getVisibleCount() {
      return this.visibleCount;
   }

   public RenderSection getVisibleSection(int i) {
      return this.sectionGrid.sections[this.visible[i]];
   }

   public ResettableQueue<RenderSection> getBlockEntitiesSections() {
      return this.blockEntitiesSections;
   }

   public boolean isVisible(RenderSection section) {
      return section.getLastFrame() == this.lastFrame || this.isBeyondSearch(section);
   }

   public boolean isBeyondSearch(RenderSection section) {
      return this.reachedBounds && this.nodes.isOutOfReach(section.index);
   }

   public int getLastFrame() {
      return this.lastFrame;
   }

   public String getStatistics() {
      int totalSections = this.sectionGrid.getSectionCount();
      int sections = this.visibleCount;
      int renderDistance = WorldRenderer.getInstance().getRenderDistance();
      String tasksInfo = this.taskDispatcher == null ? "null" : this.taskDispatcher.getStats();
      return String.format("Chunks: %d(%d)/%d D: %d, %s", this.nonEmptyChunks, sections, totalSections, renderDistance, tasksInfo);
   }
}
