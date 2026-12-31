package net.actinium.perf;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.vulkanmod.interfaces.ExtendedRenderType;
import net.vulkanmod.render.util.MathUtil;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class BackFaces {
    private static final float EDGE_ON = 1.0E-4F;

    private static final Matrix4f PROJECTION = new Matrix4f();
    private static final Matrix4f MODEL_VIEW = new Matrix4f();
    private static final Matrix4f CLIP = new Matrix4f();
    private static final Vector3f EYE = new Vector3f();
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

    public static boolean facesAway(Matrix4f pose, int[] vertices) {
        float x0 = x(pose, vertices, 0);
        float y0 = y(pose, vertices, 0);
        float z0 = z(pose, vertices, 0);
        float ax = x(pose, vertices, 8) - x0;
        float ay = y(pose, vertices, 8) - y0;
        float az = z(pose, vertices, 8) - z0;
        float bx = x(pose, vertices, 16) - x0;
        float by = y(pose, vertices, 16) - y0;
        float bz = z(pose, vertices, 16) - z0;
        float ex = EYE.x - x0;
        float ey = EYE.y - y0;
        float ez = EYE.z - z0;
        if (!facesAway(ax, ay, az, bx, by, bz, ex, ey, ez)) {
            return false;
        }

        float cx = x(pose, vertices, 24) - x0;
        float cy = y(pose, vertices, 24) - y0;
        float cz = z(pose, vertices, 24) - z0;
        return facesAway(bx, by, bz, cx, cy, cz, ex, ey, ez);
    }

    private static boolean facesAway(float ax, float ay, float az, float bx, float by, float bz, float ex, float ey, float ez) {
        float nx = ay * bz - az * by;
        float ny = az * bx - ax * bz;
        float nz = ax * by - ay * bx;
        float side = nx * ex + ny * ey + nz * ez;
        return side < 0.0F && side * side > EDGE_ON * (nx * nx + ny * ny + nz * nz) * (ex * ex + ey * ey + ez * ez);
    }

    private static float x(Matrix4f pose, int[] vertices, int at) {
        return MathUtil.transformX(pose, position(vertices, at), position(vertices, at + 1), position(vertices, at + 2));
    }

    private static float y(Matrix4f pose, int[] vertices, int at) {
        return MathUtil.transformY(pose, position(vertices, at), position(vertices, at + 1), position(vertices, at + 2));
    }

    private static float z(Matrix4f pose, int[] vertices, int at) {
        return MathUtil.transformZ(pose, position(vertices, at), position(vertices, at + 1), position(vertices, at + 2));
    }

    private static float position(int[] vertices, int at) {
        return Float.intBitsToFloat(vertices[at]);
    }
}
