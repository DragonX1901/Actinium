package net.actinium.perf;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.vulkanmod.interfaces.ExtendedRenderType;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

public final class BackFaces {
    public static final float EDGE_ON = 0.01F;
    private static final float FLATTENED = 1.0E-3F;

    private static final Matrix4f PROJECTION = new Matrix4f();
    private static final Matrix4f MODEL_VIEW = new Matrix4f();
    private static final Matrix4f CLIP = new Matrix4f();
    private static final Matrix4f INVERSE = new Matrix4f();
    private static final Vector3f EYE = new Vector3f();
    private static final Vector3f MODEL_EYE = new Vector3f();
    private static float margin;
    private static boolean mirrored;
    private static boolean eyeFound;
    private static int levelDepth;

    private BackFaces() {
    }

    public static void enterLevel() {
        levelDepth++;
    }

    public static void leaveLevel() {
        levelDepth = Math.max(0, levelDepth - 1);
    }

    public static boolean canSkip(RenderType type, MultiBufferSource source) {
        return levelDepth > 0
                && RenderSystem.isOnRenderThread()
                && ((ExtendedRenderType) type).actinium$hidesBackFaces()
                && source == Minecraft.getInstance().renderBuffers().bufferSource()
                && updateEye(RenderSystem.getProjectionMatrix(), RenderSystem.getModelViewMatrix());
    }

    public static boolean updateEye(Matrix4f projection, Matrix4f modelView) {
        if (!projection.equals(PROJECTION) || !modelView.equals(MODEL_VIEW)) {
            PROJECTION.set(projection);
            MODEL_VIEW.set(modelView);
            eyeFound = findEye(projection.mul(modelView, CLIP));
        }
        return eyeFound;
    }

    private static boolean findEye(Matrix4f clip) {
        Vector3f x = new Vector3f(clip.m00(), clip.m10(), clip.m20());
        Vector3f y = new Vector3f(clip.m01(), clip.m11(), clip.m21());
        Vector3f w = new Vector3f(clip.m03(), clip.m13(), clip.m23());
        Vector3f yw = y.cross(w, new Vector3f());
        float determinant = x.dot(yw);
        if (!(determinant < -1.0E-6F)) {
            return false;
        }

        Vector3f wx = w.cross(x, new Vector3f());
        Vector3f xy = x.cross(y, new Vector3f());
        yw.mul(clip.m30()).add(wx.mul(clip.m31())).add(xy.mul(clip.m33())).div(-determinant, EYE);
        return EYE.isFinite();
    }

    public static boolean enterModel(Matrix4f pose) {
        if ((pose.properties() & Matrix4fc.PROPERTY_AFFINE) == 0 && !pose.isAffine()) {
            return false;
        }

        float determinant = pose.determinantAffine();
        float volume = Vector3f.length(pose.m00(), pose.m01(), pose.m02())
                * Vector3f.length(pose.m10(), pose.m11(), pose.m12())
                * Vector3f.length(pose.m20(), pose.m21(), pose.m22());
        if (!(Math.abs(determinant) > FLATTENED * volume)) {
            return false;
        }

        pose.invertAffine(INVERSE).transformPosition(EYE, MODEL_EYE);
        margin = EDGE_ON * MODEL_EYE.length();
        mirrored = determinant < 0.0F;
        return MODEL_EYE.isFinite();
    }

    public static boolean facesAway(BakedQuad quad) {
        return mirrored ? facesAway(quad.getVertices()) : ((FacingQuad) quad).actinium$facesAway(MODEL_EYE, margin);
    }

    public static boolean facesAway(int[] vertices) {
        float x0 = position(vertices, 0);
        float y0 = position(vertices, 1);
        float z0 = position(vertices, 2);
        float ax = position(vertices, 8) - x0;
        float ay = position(vertices, 9) - y0;
        float az = position(vertices, 10) - z0;
        float bx = position(vertices, 16) - x0;
        float by = position(vertices, 17) - y0;
        float bz = position(vertices, 18) - z0;
        float ex = MODEL_EYE.x - x0;
        float ey = MODEL_EYE.y - y0;
        float ez = MODEL_EYE.z - z0;
        if (!facesAway(ax, ay, az, bx, by, bz, ex, ey, ez)) {
            return false;
        }

        float cx = position(vertices, 24) - x0;
        float cy = position(vertices, 25) - y0;
        float cz = position(vertices, 26) - z0;
        return facesAway(bx, by, bz, cx, cy, cz, ex, ey, ez);
    }

    private static boolean facesAway(float ax, float ay, float az, float bx, float by, float bz, float ex, float ey, float ez) {
        float nx = ay * bz - az * by;
        float ny = az * bx - ax * bz;
        float nz = ax * by - ay * bx;
        float side = nx * ex + ny * ey + nz * ez;
        return side < 0.0F != mirrored && side * side > EDGE_ON * EDGE_ON * (nx * nx + ny * ny + nz * nz) * (ex * ex + ey * ey + ez * ez);
    }

    private static float position(int[] vertices, int at) {
        return Float.intBitsToFloat(vertices[at]);
    }
}
