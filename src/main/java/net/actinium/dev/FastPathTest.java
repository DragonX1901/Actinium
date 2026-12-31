package net.actinium.dev;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.math.Axis;
import it.unimi.dsi.fastutil.ints.IntArrays;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import net.actinium.perf.BackFaces;
import net.actinium.perf.DistanceSorter;
import net.actinium.perf.SortableMesh;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.vulkanmod.interfaces.ExtendedVertexBuilder;
import net.vulkanmod.render.chunk.cull.QuadFacing;
import net.vulkanmod.render.chunk.frustum.AreaCulling;
import net.vulkanmod.render.model.quad.ModelQuad;
import net.vulkanmod.render.shader.PipelineManager;
import net.vulkanmod.render.vertex.QuadSorter;
import net.vulkanmod.render.vertex.TerrainBufferBuilder;
import net.vulkanmod.render.vertex.TerrainBuilder;
import net.vulkanmod.render.vertex.VertexBuilder;
import net.vulkanmod.vulkan.memory.buffer.IndexBuffer;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class FastPathTest {
   private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/FastPathTest");
   private static final int LIGHT = 0x00B00050;
   private static final int OVERLAY = 0x000A0003;
   private static int checks;
   private static int passed;

   private FastPathTest() {
   }

   static void run() {
      checks = 0;
      passed = 0;
      sorting();
      sortedIndices();
      wideIndices();
      quadsInPlace();
      glyphs();
      bakedQuads();
      modelQuads();
      modelParts();
      entityCollisions();
      areaCulling();
      terrainDirections();
      seeThroughOrder();
      backFaces();
      items();
      LOGGER.info("{} of {} fast path checks passed", passed, checks);
   }

   private static void sorting() {
      float[] odd = {0.0F, -0.0F, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.MIN_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -1.0F};
      Random random = new Random(7);
      for (int count : new int[]{0, 1, 255, 256, 257, 5000, 40000}) {
         for (int kind = 0; kind < 3; kind++) {
            Vector3f[] points = new Vector3f[count];
            for (int i = 0; i < count; i++) {
               float x = switch (kind) {
                  case 0 -> random.nextFloat() * 200.0F - 100.0F;
                  case 1 -> random.nextInt(9) == 0 ? odd[random.nextInt(odd.length)] : random.nextInt(20);
                  default -> count - i;
               };
               points[i] = new Vector3f(x, 0.0F, 0.0F);
            }

            int[] expected = new int[count];
            Arrays.setAll(expected, i -> i);
            IntArrays.mergeSort(expected, (a, b) -> Float.compare(points[b].x, points[a].x));
            check("sort " + count + " kind " + kind, Arrays.equals(expected, new DistanceSorter(p -> p.x).sort(points)));
         }
      }
   }

   private static void sortedIndices() {
      try (ByteBufferBuilder vertices = new ByteBufferBuilder(4096); ByteBufferBuilder indices = new ByteBufferBuilder(4096)) {
         BufferBuilder builder = new BufferBuilder(vertices, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
         float[] depths = {3.0F, 9.0F, 1.0F};
         for (float depth : depths) {
            builder.addVertex(-1.0F, -1.0F, depth).addVertex(-1.0F, 1.0F, depth).addVertex(1.0F, 1.0F, depth).addVertex(1.0F, -1.0F, depth);
         }

         try (MeshData mesh = builder.buildOrThrow()) {
            mesh.sortQuads(indices, VertexSorting.DISTANCE_TO_ORIGIN);
            ByteBuffer buffer = mesh.indexBuffer();
            int[] actual = new int[18];
            Arrays.setAll(actual, i -> buffer.getShort(i * 2));
            check("sorted indices", Arrays.equals(actual, new int[]{4, 5, 6, 6, 7, 4, 0, 1, 2, 2, 3, 0, 8, 9, 10, 10, 11, 8}));
         }
      }
   }

   private static void wideIndices() {
      for (int quads : new int[]{16000, 17000}) {
         try (ByteBufferBuilder vertices = new ByteBufferBuilder(1 << 20); ByteBufferBuilder indices = new ByteBufferBuilder(1 << 20)) {
            BufferBuilder builder = new BufferBuilder(vertices, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
            for (int i = 0; i < quads * 4; i++) {
               builder.addVertex(i & 1, i >> 1 & 1, i / 4);
            }

            try (MeshData mesh = builder.buildOrThrow()) {
               mesh.sortQuads(indices, VertexSorting.DISTANCE_TO_ORIGIN);
               ByteBuffer buffer = mesh.indexBuffer();
               boolean wide = IndexBuffer.IndexType.of(buffer, quads * 6) == IndexBuffer.IndexType.UINT32;
               BitSet used = new BitSet();
               for (int i = 0; i < quads * 6; i++) {
                  used.set(wide ? buffer.getInt(i * 4) : buffer.getShort(i * 2) & 0xFFFF);
               }

               check("all vertices of " + quads + " sorted quads are drawn", wide == quads * 4 > 65536 && used.cardinality() == quads * 4);
            }
         }
      }
   }

   private static void quadsInPlace() {
      Random random = new Random(31);
      for (int quads : new int[]{1, 200, 3000, 17000}) {
         try (ByteBufferBuilder vertices = new ByteBufferBuilder(1 << 20); ByteBufferBuilder indices = new ByteBufferBuilder(1 << 20)) {
            BufferBuilder builder = new BufferBuilder(vertices, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            for (int i = 0; i < quads * 4; i++) {
               builder.addVertex(random.nextInt(30) - 15, random.nextInt(30) - 15, random.nextInt(30) - 15).setColor(-1);
            }

            try (MeshData mesh = builder.buildOrThrow()) {
               mesh.sortQuads(indices, VertexSorting.DISTANCE_TO_ORIGIN);
               ByteBuffer expected = mesh.indexBuffer();
               boolean sorted = ((SortableMesh)(Object)mesh).actinium$sortQuads(indices, (DistanceSorter)VertexSorting.DISTANCE_TO_ORIGIN);
               check("sorting " + quads + " quads in place", sorted && mesh.indexBuffer() != expected && expected.equals(mesh.indexBuffer()));
            }
         }
      }
   }

   private static void glyphs() {
      BakedGlyph glyph = new BakedGlyph(null, 0.1F, 0.2F, 0.3F, 0.45F, 0.5F, 5.5F, 1.0F, 8.0F);
      for (boolean italic : new boolean[]{false, true}) {
         compare("glyph italic " + italic, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP,
            consumer -> glyph.render(italic, 12.0F, 7.0F, pose().last().pose(), consumer, 0.9F, 0.25F, 0.5F, 0.75F, LIGHT));
      }
      compare("glyph in another layout", DefaultVertexFormat.POSITION_TEX_LIGHTMAP_COLOR,
         consumer -> glyph.render(false, 12.0F, 7.0F, pose().last().pose(), consumer, 0.9F, 0.25F, 0.5F, 0.75F, LIGHT));
   }

   private static void bakedQuads() {
      Random random = new Random(11);
      for (int kind = 0; kind < 4; kind++) {
         int[] data = new int[32];
         for (int vertex = 0; vertex < 4; vertex++) {
            for (int i = 0; i < 6; i++) {
               data[vertex * 8 + i] = Float.floatToRawIntBits(random.nextFloat());
            }
            data[vertex * 8 + 3] = kind == 0 ? -1 : 0x80FF4020 + vertex * (kind == 3 ? 0x01010101 : 0);
            data[vertex * 8 + 6] = kind < 2 ? 0 : 0x00F00000;
            data[vertex * 8 + 7] = kind < 2 ? 0 : 0x005A5A00;
         }

         BakedQuad quad = new BakedQuad(data, -1, Direction.NORTH, null, true);
         float[] brightness = kind == 3 ? new float[]{1.0F, 0.8F, 0.6F, 0.9F} : new float[]{1.0F, 1.0F, 1.0F, 1.0F};
         int[] lights = {LIGHT, LIGHT, LIGHT + 16, LIGHT};
         for (boolean ownColor : new boolean[]{true, false}) {
            compare("quad " + kind + " own color " + ownColor, DefaultVertexFormat.NEW_ENTITY,
               consumer -> consumer.putBulkData(pose().last(), quad, brightness, 0.9F, 0.7F, 0.5F, 1.0F, lights, OVERLAY, ownColor));
         }
      }
   }

   private static void modelQuads() {
      int[] normals = {0x7F, 0x81, 0x7F00, 0x8100, 0x7F0000, 0x810000, 0, 0x5A5A00, 0xA65A00, 0x494949, 0x7F, 0x5A005A, 0x8100, 0x3C6E14, 0, 0x5A5A00};
      Random random = new Random(29);
      List<BakedQuad> quads = new ArrayList<>();
      for (int i = 0; i < normals.length * 4; i++) {
         int[] data = new int[32];
         for (int vertex = 0; vertex < 4; vertex++) {
            for (int at = 0; at < 6; at++) {
               data[vertex * 8 + at] = Float.floatToRawIntBits(random.nextFloat());
            }
            data[vertex * 8 + 3] = -1;
            data[vertex * 8 + 7] = normals[i % normals.length];
         }
         quads.add(new BakedQuad(data, -1, Direction.values()[i % 6], null, true));
      }

      compare("quads of one model", DefaultVertexFormat.NEW_ENTITY, consumer -> {
         PoseStack.Pose pose = pose().last();
         ExtendedVertexBuilder builder = ExtendedVertexBuilder.of(consumer);
         if (builder != null) {
            builder.beginModel(pose, false);
         }
         for (BakedQuad quad : quads) {
            consumer.putBulkData(pose, quad, 0.9F, 0.7F, 0.5F, 1.0F, LIGHT, OVERLAY, true);
         }
         if (builder != null) {
            builder.endModel();
         }
      });
   }

   private static void modelParts() {
      ModelPart chest = Minecraft.getInstance().getEntityModels().bakeLayer(ModelLayers.CHEST);
      compare("model part", DefaultVertexFormat.NEW_ENTITY, consumer -> chest.render(pose(), consumer, LIGHT, OVERLAY, 0xC0A08060));
      compare("model part on an atlas", DefaultVertexFormat.NEW_ENTITY,
         consumer -> chest.render(pose(), Sheets.CHEST_LOCATION.sprite().wrap(consumer), LIGHT, OVERLAY, 0xC0A08060));
      compare("model part on an atlas twice", DefaultVertexFormat.NEW_ENTITY,
         consumer -> chest.render(pose(), Sheets.CHEST_LOCATION.sprite().wrap(Sheets.CHEST_TRAP_LOCATION.sprite().wrap(consumer)), LIGHT, OVERLAY, -1));
   }

   private static void entityCollisions() {
      var server = Minecraft.getInstance().getSingleplayerServer();
      var player = Minecraft.getInstance().player;
      if (server == null || player == null) {
         return;
      }

      Vec3 at = player.position().add(0.0, 40.0, 0.0);
      try {
         server.submit(() -> collide(server.getLevel(player.level().dimension()), at)).get(20, TimeUnit.SECONDS);
      } catch (Exception e) {
         LOGGER.error("Could not check entity collisions", e);
         checks++;
      }
   }

   private static void collide(ServerLevel level, Vec3 at) {
      List<Entity> spawned = new ArrayList<>();
      for (EntityType<?> type : List.of(EntityType.ITEM, EntityType.BOAT, EntityType.SHULKER, EntityType.COW, EntityType.MINECART)) {
         Entity entity = type.create(level);
         entity.setNoGravity(true);
         entity.setPos(at);
         level.addFreshEntity(entity);
         spawned.add(entity);
      }

      AABB box = new AABB(at, at).inflate(1.0);
      for (Entity mover : spawned) {
         check("collisions of " + mover.getType(), sameBoxes(level, mover, box));
      }
      check("collisions of nobody", level.getEntityCollisions(null, box).size() == 2);
      check("an item meets a boat and a shulker", level.getEntityCollisions(spawned.get(0), box).size() == 2);

      spawned.get(1).setPos(at.add(48.0, 0.0, 0.0));
      check("a boat that moved away", level.getEntityCollisions(spawned.get(0), box).size() == 1);
      check("a boat in its new place", level.getEntityCollisions(spawned.get(0), box.move(48.0, 0.0, 0.0)).size() == 1);
      spawned.get(2).discard();
      check("a shulker that is gone", level.getEntityCollisions(spawned.get(0), box).isEmpty());
      spawned.forEach(Entity::discard);
   }

   private static boolean sameBoxes(ServerLevel level, Entity mover, AABB box) {
      List<AABB> expected = new ArrayList<>();
      for (Entity entity : level.getEntities(mover, box.inflate(1.0E-7), EntitySelector.NO_SPECTATORS.and(mover::canCollideWith))) {
         expected.add(entity.getBoundingBox());
      }
      return expected.equals(level.getEntityCollisions(mover, box).stream().map(VoxelShape::bounds).toList());
   }

   private static PoseStack pose() {
      PoseStack pose = new PoseStack();
      pose.translate(3.0F, -2.0F, 5.0F);
      pose.mulPose(Axis.YP.rotationDegrees(37.0F));
      pose.mulPose(Axis.XP.rotationDegrees(21.0F));
      pose.scale(0.5F, 0.5F, 0.5F);
      return pose;
   }

   private static void compare(String name, VertexFormat format, Consumer<VertexConsumer> draw) {
      try (ByteBufferBuilder fastBytes = new ByteBufferBuilder(4096); ByteBufferBuilder plainBytes = new ByteBufferBuilder(4096)) {
         BufferBuilder fast = new BufferBuilder(fastBytes, VertexFormat.Mode.QUADS, format);
         BufferBuilder plain = new BufferBuilder(plainBytes, VertexFormat.Mode.QUADS, format);
         draw.accept(fast);
         draw.accept(new PlainConsumer(plain));
         try (MeshData a = fast.buildOrThrow(); MeshData b = plain.buildOrThrow()) {
            check(name, sameVertices(name, a.vertexBuffer(), b.vertexBuffer(), format));
         }
      }
   }

   private static boolean sameVertices(String name, ByteBuffer fast, ByteBuffer plain, VertexFormat format) {
      if (fast.remaining() != plain.remaining()) {
         LOGGER.error("{}: wrote {} bytes instead of {}", name, fast.remaining(), plain.remaining());
         return false;
      }

      int stride = format.getVertexSize();
      for (int vertex = 0; vertex * stride < fast.remaining(); vertex++) {
         for (var element : format.getElements()) {
            int offset = vertex * stride + format.getOffset(element);
            for (int i = 0; i < element.count(); i++) {
               int at = offset + i * element.type().size();
               double difference = switch (element.type()) {
                  case FLOAT -> Math.abs(fast.getFloat(at) - plain.getFloat(at)) * 10000.0;
                  case BYTE -> Math.abs(fast.get(at) - plain.get(at));
                  case UBYTE -> Math.abs(fast.get(at) - plain.get(at)) * 2.0;
                  default -> Math.abs(fast.getShort(at) - plain.getShort(at)) * 2.0;
               };
               if (difference > 1.0) {
                  LOGGER.error("{}: vertex {} {} [{}] is off by {}", name, vertex, element, i, difference);
                  return false;
               }
            }
         }
      }
      return true;
   }

   private static void backFaces() {
      Random random = new Random(23);
      int wrong = 0;
      int away = 0;
      int skipped = 0;
      for (int view = 0; view < 40; view++) {
         Matrix4f projection = new Matrix4f().perspective(0.6F + random.nextFloat() * 1.4F, 1.7F, 0.05F, 1000.0F)
            .translate(random.nextFloat() * 0.2F - 0.1F, random.nextFloat() * 0.2F - 0.1F, 0.0F).rotateZ(random.nextFloat() * 0.1F);
         Matrix4f modelView = new Matrix4f().rotateX(random.nextFloat() * 3.0F - 1.5F).rotateY(random.nextFloat() * 6.3F);
         if (!BackFaces.updateEye(projection, modelView)) {
            wrong++;
            continue;
         }

         Matrix4f clip = projection.mul(modelView, new Matrix4f());
         for (int i = 0; i < 2000; i++) {
            Vector3f place = new Vector3f(random.nextFloat() * 40.0F - 20.0F, random.nextFloat() * 20.0F - 10.0F, random.nextFloat() * 40.0F - 20.0F);
            Matrix4f pose = new Matrix4f().translate(place).rotateY(random.nextFloat() * 6.3F).rotateX(random.nextFloat() * 6.3F)
               .scale(i % 5 == 0 ? -0.5F : 0.5F, 0.25F + random.nextFloat(), 0.5F);
            float size = i % 3 == 0 ? 0.0625F : 1.0F;
            float[] corners = {0.0F, 0.0F, 0.0F, 0.0F, size, 0.0F, size, size, i % 7 == 0 ? 0.3F : 0.0F, size, 0.0F, 0.0F};
            int[] data = new int[32];
            Vector4f[] points = new Vector4f[4];
            for (int corner = 0; corner < 4; corner++) {
               for (int axis = 0; axis < 3; axis++) {
                  data[corner * 8 + axis] = Float.floatToRawIntBits(corners[corner * 3 + axis]);
               }
               points[corner] = clip.transform(pose.transform(new Vector4f(corners[corner * 3], corners[corner * 3 + 1], corners[corner * 3 + 2], 1.0F)));
            }

            if (points[0].w < 0.05F || points[1].w < 0.05F || points[2].w < 0.05F || points[3].w < 0.05F) {
               continue;
            }

            boolean hidden = screenArea(points[0], points[1], points[2]) <= 0.0 && screenArea(points[2], points[3], points[0]) <= 0.0;
            boolean skip = BackFaces.enterModel(pose) && BackFaces.facesAway(new BakedQuad(data, -1, Direction.NORTH, null, true));
            away += hidden ? 1 : 0;
            skipped += skip ? 1 : 0;
            wrong += skip && !hidden ? 1 : 0;
         }
      }

      check("back faces: no visible face skipped, wrong " + wrong, wrong == 0);
      check("back faces: skipped " + skipped + " of " + away, away > 10000 && skipped > away * 0.95);
      check("back faces: flat views are left alone", !BackFaces.updateEye(new Matrix4f().ortho(0.0F, 100.0F, 100.0F, 0.0F, 1.0F, 1000.0F), new Matrix4f()));
      check("back faces: mirrored views are left alone", !BackFaces.updateEye(new Matrix4f().scale(-1.0F, 1.0F, 1.0F).perspective(1.2F, 1.7F, 0.05F, 1000.0F), new Matrix4f()));
   }

   private static void items() {
      try (ByteBufferBuilder memory = new ByteBufferBuilder(1 << 16)) {
         MultiBufferSource.BufferSource source = MultiBufferSource.immediate(memory);
         for (Item item : List.of(Items.APPLE, Items.STONE, Items.COMPASS)) {
            String result = "drawn";
            try {
               Minecraft.getInstance().getItemRenderer().renderStatic(new ItemStack(item), ItemDisplayContext.GROUND, LIGHT, OVERLAY, new PoseStack(), source, null, 0);
            } catch (RuntimeException e) {
               result = e.toString();
            }
            check("item " + item + ": " + result, result.equals("drawn"));
         }
      }
   }

   private static double screenArea(Vector4f a, Vector4f b, Vector4f c) {
      double ax = (double)a.x / a.w;
      double ay = (double)a.y / a.w;
      return ((double)b.x / b.w - ax) * ((double)c.y / c.w - ay) - ((double)b.y / b.w - ay) * ((double)c.x / c.w - ax);
   }

   private static void areaCulling() {
      Random random = new Random(7L);
      AreaCulling culling = new AreaCulling();
      FrustumIntersection reference = new FrustumIntersection();
      byte[] cells = new byte[64];

      for (int view = 0; view < 8; view++) {
         Matrix4f matrix = new Matrix4f().perspective((float)Math.toRadians(30 + random.nextInt(90)), 1.8F, 0.05F, 1024.0F)
            .rotateX((random.nextFloat() - 0.5F) * 3.0F)
            .rotateY(random.nextFloat() * 6.3F);
         culling.setPlanes(matrix);
         reference.set(matrix, false);
         int wrong = 0;
         int kinds = 0;

         for (int i = 0; i < 2000; i++) {
            float x = random.nextInt(1200) - 600 + random.nextFloat();
            float y = random.nextInt(600) - 300 + random.nextFloat();
            float z = random.nextInt(1200) - 600 + random.nextFloat();
            culling.update(x, y, z, cells, 0);

            for (int cell = 0; cell < 64; cell++) {
               float cellX = x + ((cell >> 5 & 1) * 2 + (cell >> 2 & 1)) * 32;
               float cellY = y + ((cell >> 4 & 1) * 2 + (cell >> 1 & 1)) * 32;
               float cellZ = z + ((cell >> 3 & 1) * 2 + (cell & 1)) * 32;
               int expected = Math.min(reference.intersectAab(cellX, cellY, cellZ, cellX + 32, cellY + 32, cellZ + 32), 0);
               kinds |= 1 << -expected;
               if (cells[cell] != expected && !nearPlane(matrix, cellX, cellY, cellZ)) {
                  wrong++;
               }
            }
         }

         check("area culling from view " + view + ", wrong cells: " + wrong, wrong == 0 && kinds == 7);
      }
   }

   private static void terrainDirections() {
      Random random = new Random(11L);
      int wrong = 0;
      int behind = 0;
      int wasted = 0;
      int ungrouped = 0;

      for (int i = 0; i < 40000; i++) {
         float nx = (i & 1) == 0 ? 1.0F : -1.0F;
         float nz = (i & 2) == 0 ? 1.0F : -1.0F;
         float size = 0.05F + random.nextFloat() * 0.5F;
         float x = random.nextFloat() * 17.0F - 0.5F;
         float y = random.nextFloat() * 16.0F;
         float z = random.nextFloat() * 17.0F - 0.5F;
         ModelQuad quad = new ModelQuad();
         float[][] corners = {{-1.0F, 1.0F}, {-1.0F, -1.0F}, {1.0F, -1.0F}, {1.0F, 1.0F}};
         for (int v = 0; v < 4; v++) {
            quad.setX(v, x + corners[v][0] * size * nz);
            quad.setY(v, y + corners[v][1]);
            quad.setZ(v, z - corners[v][0] * size * nx);
         }

         QuadFacing facing = QuadFacing.of(quad);
         ungrouped += facing == QuadFacing.UNDEFINED ? 1 : 0;
         double range = random.nextInt(4) == 0 ? 40.0 : 900.0;
         double cameraX = (random.nextDouble() - 0.5) * range;
         double cameraZ = (random.nextDouble() - 0.5) * range;
         double distance = nx * (cameraX - x) + nz * (cameraZ - z);
         boolean drawn = (QuadFacing.visibleFrom(cameraX, random.nextDouble() * 200.0, cameraZ) & 1 << facing.ordinal()) != 0;
         wrong += distance > 0.0 && !drawn ? 1 : 0;
         behind += distance < -40.0 ? 1 : 0;
         wasted += distance < -40.0 && drawn ? 1 : 0;
      }

      check("diagonal faces: grouped, " + ungrouped + " are not", ungrouped == 0);
      check("diagonal faces: no visible face skipped, wrong " + wrong, wrong == 0);
      check("diagonal faces: drawn from behind " + wasted + " of " + behind, wasted == 0 && behind > 10000);

      ModelQuad tilted = new ModelQuad();
      float[][] corners = {{0.0F, 1.0F, 1.0F}, {0.0F, 0.0F, 0.9F}, {1.0F, 0.0F, 0.0F}, {1.0F, 1.0F, 0.1F}};
      for (int v = 0; v < 4; v++) {
         tilted.setX(v, corners[v][0]);
         tilted.setY(v, corners[v][1]);
         tilted.setZ(v, corners[v][2]);
      }
      check("diagonal faces: tilted ones are left alone", QuadFacing.of(tilted) == QuadFacing.UNDEFINED);
   }

   private static void seeThroughOrder() {
      if (PipelineManager.getTerrainVertexFormat() == null) {
         return;
      }

      int layers = 6;
      TerrainBuilder builder = new TerrainBuilder(64, new VertexBuilder.CompressedVertexBuilder());
      TerrainBufferBuilder vertices = builder.getBufferBuilder(QuadFacing.UNDEFINED.ordinal());
      for (int i = 0; i < layers; i++) {
         float y = 2.0F + i;
         float[][] up = {{0.0F, y, 0.0F}, {0.0F, y, 1.0F}, {1.0F, y, 1.0F}, {1.0F, y, 0.0F}};
         float[][] side = {{0.0F, y, 3.0F}, {0.0F, y - 1.0F, 3.0F}, {1.0F, y - 1.0F, 3.0F}, {1.0F, y, 3.0F}};
         putQuad(vertices, up, false);
         putQuad(vertices, up, true);
         putQuad(vertices, side, false);
      }
      builder.setupQuadSortingPoints();

      for (float cameraY : new float[]{40.0F, 7.5F, 4.5F, 1.5F, -40.0F}) {
         builder.setupQuadSorting(0.5F, cameraY, 0.5F);
         TerrainBuilder.DrawState state = builder.endDrawing();
         ByteBuffer indices = builder.getIndexBuffer();
         int front = QuadSorter.frontIndices(state.front()) / 6;
         BitSet seen = new BitSet();
         boolean sorted = true;
         int misplaced = 0;
         float previous = Float.MAX_VALUE;

         for (int i = 0; i < layers * 3; i++) {
            int quad = (indices.getShort(i * 12) & 0xFFFF) / 4;
            seen.set(quad);
            float y = 2.0F + quad / 3 - (quad % 3 == 2 ? 0.5F : 0.0F);
            float distance = (y - cameraY) * (y - cameraY) + (quad % 3 == 2 ? 6.25F : 0.0F);
            previous = i == front ? Float.MAX_VALUE : previous;
            sorted &= distance <= previous + 0.001F;
            previous = distance;
            boolean visible = quad % 3 == 2 || quad % 3 == 0 == cameraY > y;
            misplaced += i >= front && visible ? 1 : 0;
         }

         boolean outside = cameraY > 7.0F || cameraY < 2.0F;
         check("see-through faces from " + cameraY + ": " + front + " drawn", sorted && misplaced == 0 && seen.cardinality() == layers * 3
            && front == (outside ? layers * 2 : layers * 3));
         check("see-through faces from " + cameraY + ": limit", QuadSorter.isFrontEnough(state.front(), state.frontLimit(), cameraY) == outside
            && !QuadSorter.isFrontEnough(state.front(), state.frontLimit(), 4.5));
      }

      builder.free();
   }

   private static void putQuad(TerrainBufferBuilder builder, float[][] corners, boolean flipped) {
      builder.ensureCapacity();
      for (int i = 0; i < 4; i++) {
         float[] corner = corners[flipped ? 3 - i : i];
         builder.vertex(corner[0], corner[1], corner[2], -1, 0.0F, 0.0F, 0, 0);
      }
   }

   private static boolean nearPlane(Matrix4f matrix, float x, float y, float z) {
      Vector4f plane = new Vector4f();
      for (int p = 0; p < 6; p++) {
         matrix.frustumPlane(p, plane);
         for (int corner = 0; corner < 8; corner++) {
            float distance = plane.x * (x + (corner & 1) * 32) + plane.y * (y + (corner >> 1 & 1) * 32) + plane.z * (z + (corner >> 2) * 32) + plane.w;
            if (Math.abs(distance) < 0.01F) {
               return true;
            }
         }
      }
      return false;
   }

   private static void check(String name, boolean ok) {
      checks++;
      if (ok) {
         passed++;
      } else {
         LOGGER.error("{} failed", name);
      }
   }

   private record PlainConsumer(BufferBuilder builder) implements VertexConsumer {
      @Override
      public VertexConsumer addVertex(float x, float y, float z) {
         this.builder.addVertex(x, y, z);
         return this;
      }

      @Override
      public VertexConsumer setColor(int red, int green, int blue, int alpha) {
         this.builder.setColor(red, green, blue, alpha);
         return this;
      }

      @Override
      public VertexConsumer setUv(float u, float v) {
         this.builder.setUv(u, v);
         return this;
      }

      @Override
      public VertexConsumer setUv1(int u, int v) {
         this.builder.setUv1(u, v);
         return this;
      }

      @Override
      public VertexConsumer setUv2(int u, int v) {
         this.builder.setUv2(u, v);
         return this;
      }

      @Override
      public VertexConsumer setNormal(float x, float y, float z) {
         this.builder.setNormal(x, y, z);
         return this;
      }
   }
}
