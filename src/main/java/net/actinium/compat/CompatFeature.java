package net.actinium.compat;

/** A part of the mod support that switches itself off for the session if it fails. */
public enum CompatFeature {
    VEIL,
    FLYWHEEL,
    FLYWHEEL_LIGHTING;

    private volatile boolean failed;

    public boolean active() {
        if (failed) {
            return false;
        }
        if (Boolean.getBoolean("actinium.renderer")) {
            return false;
        }
        return switch (this) {
            case VEIL -> loaded("veil") && !Boolean.getBoolean("actinium.noPreflight");
            case FLYWHEEL -> loaded("flywheel");
            case FLYWHEEL_LIGHTING -> loaded("flywheel") && VEIL.active();
        };
    }

    public void degrade(String problem) {
        CompatLog.warnOnce(name() + problem, "{}: {}", this, problem);
    }

    public void fail(String problem, Throwable cause) {
        if (!failed) {
            failed = true;
            CompatLog.error("{} is off for this session: {}", this, problem, cause);
        }
    }

    private static boolean loaded(String modId) {
        var mods = net.neoforged.fml.loading.LoadingModList.get();
        return mods != null && mods.getModFileById(modId) != null;
    }
}