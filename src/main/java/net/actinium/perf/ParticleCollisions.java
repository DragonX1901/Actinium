package net.actinium.perf;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class ParticleCollisions {
    private static final double EPSILON = 1.0E-7;
    private static final int MAX_CELLS = 125;

    private ParticleCollisions() {
    }

    public static boolean isPathClear(Level level, AABB box, Vec3 movement) {
        int minX = Mth.floor(box.minX + Math.min(movement.x, 0.0) - EPSILON);
        int minY = Mth.floor(box.minY + Math.min(movement.y, 0.0) - EPSILON);
        int minZ = Mth.floor(box.minZ + Math.min(movement.z, 0.0) - EPSILON);
        int maxX = Mth.floor(box.maxX + Math.max(movement.x, 0.0) + EPSILON);
        int maxY = Mth.floor(box.maxY + Math.max(movement.y, 0.0) + EPSILON);
        int maxZ = Mth.floor(box.maxZ + Math.max(movement.z, 0.0) + EPSILON);
        if ((long) (maxX - minX + 3) * (maxY - minY + 3) * (maxZ - minZ + 3) > MAX_CELLS) {
            return false;
        }

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int chunkX = minX - 1 >> 4; chunkX <= maxX + 1 >> 4; chunkX++) {
            for (int chunkZ = minZ - 1 >> 4; chunkZ <= maxZ + 1 >> 4; chunkZ++) {
                if (!(level.getChunkForCollisions(chunkX, chunkZ) instanceof LevelChunk chunk)) {
                    return false;
                }

                for (int sectionY = minY - 1 >> 4; sectionY <= maxY + 1 >> 4; sectionY++) {
                    int index = chunk.getSectionIndexFromSectionY(sectionY);
                    if (index < 0 || index >= chunk.getSectionsCount()) {
                        continue;
                    }

                    LevelChunkSection section = chunk.getSection(index);
                    if (section.hasOnlyAir()) {
                        continue;
                    }

                    for (int y = Math.max(minY - 1, sectionY << 4); y <= Math.min(maxY + 1, (sectionY << 4) + 15); y++) {
                        for (int z = Math.max(minZ - 1, chunkZ << 4); z <= Math.min(maxZ + 1, (chunkZ << 4) + 15); z++) {
                            for (int x = Math.max(minX - 1, chunkX << 4); x <= Math.min(maxX + 1, (chunkX << 4) + 15); x++) {
                                BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                                if (state.isAir()) {
                                    continue;
                                }

                                boolean inside = x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
                                if (inside ? !state.getCollisionShape(level, pos.set(x, y, z)).isEmpty()
                                        : state.hasLargeCollisionShape() || state.is(Blocks.MOVING_PISTON)) {
                                    return false;
                                }
                            }
                        }
                    }
                }
            }
        }
        return true;
    }
}
