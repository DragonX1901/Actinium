package net.actinium.mixin.perf;

import net.actinium.perf.BackFaces;
import net.actinium.perf.FacingQuad;
import net.minecraft.client.renderer.block.model.BakedQuad;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(BakedQuad.class)
public abstract class BakedQuadPlaneMixin implements FacingQuad {
    @Shadow
    @Final
    protected int[] vertices;

    @Unique
    private float actinium$planeX;
    @Unique
    private float actinium$planeY;
    @Unique
    private float actinium$planeZ;
    @Unique
    private float actinium$planeOffset;
    @Unique
    private boolean actinium$flat;
    @Unique
    private boolean actinium$measured;

    @Override
    public boolean actinium$facesAway(Vector3f eye, float margin) {
        if (!this.actinium$measured) {
            this.actinium$measure();
        }

        if (!this.actinium$flat) {
            return BackFaces.facesAway(this.vertices);
        }
        return this.actinium$planeX * eye.x + this.actinium$planeY * eye.y + this.actinium$planeZ * eye.z < this.actinium$planeOffset - margin;
    }

    @Unique
    private void actinium$measure() {
        Vector3f corner = this.actinium$corner(0);
        Vector3f diagonal = this.actinium$corner(2).sub(corner);
        Vector3f normal = this.actinium$corner(1).sub(corner).cross(diagonal).normalize();
        Vector3f other = diagonal.cross(this.actinium$corner(3).sub(corner)).normalize();
        this.actinium$planeX = normal.x;
        this.actinium$planeY = normal.y;
        this.actinium$planeZ = normal.z;
        this.actinium$planeOffset = normal.dot(corner) - BackFaces.EDGE_ON * corner.length();
        this.actinium$flat = normal.dot(other) > 0.999999F;
        this.actinium$measured = true;
    }

    @Unique
    private Vector3f actinium$corner(int vertex) {
        int at = vertex * 8;
        return new Vector3f(Float.intBitsToFloat(this.vertices[at]), Float.intBitsToFloat(this.vertices[at + 1]), Float.intBitsToFloat(this.vertices[at + 2]));
    }
}
