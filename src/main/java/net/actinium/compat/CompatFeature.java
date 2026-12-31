package net.actinium.compat;

/** A part of the mod support that switches itself off for the session if it fails. */
public enum CompatFeature {
    VEIL;

    private volatile boolean failed;

    public boolean active() {
        if (failed) {
            return false;
        }
        if (Boolean.getBoolean("actinium.renderer")) {
            return false;
        }
        return loaded("veil") && !Boolean.getBoolean("actinium.noPreflight");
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