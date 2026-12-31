package net.actinium.perf;

public final class FrameBudget {
    private static final long LONGEST = 33_000_000L;
    private static final long SMALLEST_POOL = 2_000_000L;
    private static final long SMALLEST_SLICE = 300_000L;
    private static final int CALM_SHARE = 25;
    private static final int BUSY_SHARE = 90;
    private static final int FRAMES_TO_BUSY = 90;

    private static long frameStart;
    private static long quietFrame = 16_000_000L;
    private static long pool = SMALLEST_POOL;
    private static long spent;
    private static long opened;
    private static int behind;
    private static boolean ranOut;

    private FrameBudget() {
    }

    public static void beginFrame() {
        long now = System.nanoTime();
        if (frameStart != 0L) {
            long quiet = Math.clamp(now - frameStart - spent, 0L, LONGEST);
            quietFrame += (quiet - quietFrame) / 8L;
        }

        behind = ranOut ? Math.min(behind + 1, FRAMES_TO_BUSY) : Math.max(behind - 4, 0);
        long share = CALM_SHARE + (long) (BUSY_SHARE - CALM_SHARE) * behind / FRAMES_TO_BUSY;
        pool = Math.max(SMALLEST_POOL, quietFrame * share / 100L);
        frameStart = now;
        spent = 0L;
        ranOut = false;
    }

    public static long open(int percentOfPool) {
        opened = System.nanoTime();
        long slice = Math.min(pool * percentOfPool / 100L, pool - spent);
        return opened + Math.max(SMALLEST_SLICE, slice);
    }

    public static void close(boolean unfinished) {
        spent += System.nanoTime() - opened;
        ranOut |= unfinished;
    }
}
