package me.glaremasters.guilds.utils;

/** Decides how plugin startup proceeds once Vault's providers have been looked up. */
public final class ProviderStartup {

    private ProviderStartup() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated");
    }

    public enum Step {
        FINISH,
        RETRY_AFTER_LOAD,
        STOP_NO_ECONOMY,
        STOP_NO_PERMISSIONS
    }

    /**
     * Vault is only a soft dependency, and an economy or permissions plugin may register its
     * provider only after Guilds has enabled. Before the server finishes loading a missing
     * provider therefore means "look again on the first tick", not "stop".
     */
    public static Step decide(boolean economyFound, boolean permissionsFound, boolean afterLoad) {
        if (economyFound && permissionsFound) {
            return Step.FINISH;
        }
        if (!afterLoad) {
            return Step.RETRY_AFTER_LOAD;
        }
        if (!economyFound) {
            return Step.STOP_NO_ECONOMY;
        }
        return Step.STOP_NO_PERMISSIONS;
    }
}
