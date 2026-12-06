package com.argutus.justice.store;

import java.nio.file.Path;
import java.util.logging.Logger;

/**
 * §J17 addressing + guarded boot for the shared law-code shards,
 * extracted from JusticeManager (1.1.13, §J17.1) so the resolution
 * is unit-testable without a running server.
 */
public final class LawShardPaths {

    /** The shipped default for `laws.shared-dir`. */
    public static final String DEFAULT_DIR = "shared/justice-laws";

    private LawShardPaths() {}

    /**
     * Resolve the shared law dir: an absolute configured path is
     * honored as-is; a relative one resolves against the server data
     * root (the plugin data folder's grandparent).
     */
    public static Path resolveLawDir(Path dataFolder, String configured) {
        String dir = configured == null || configured.isBlank() ? DEFAULT_DIR : configured.trim();
        Path configuredPath = Path.of(dir);
        if (configuredPath.isAbsolute()) return configuredPath.normalize();
        if (dataFolder == null) return configuredPath.toAbsolutePath().normalize();
        // §J17.1: absolutize FIRST. Paper hands plugins a RELATIVE data
        // folder ("plugins/ArgutusJustice", two name elements) whose
        // grandparent is null — the raw getParent().getParent() chain
        // NPE'd on exactly that shape and disabled the plugin (1.1.12).
        Path abs = dataFolder.toAbsolutePath().normalize();
        Path parent = abs.getParent();
        Path grandparent = parent == null ? null : parent.getParent();
        Path dataRoot = grandparent != null ? grandparent : parent != null ? parent : abs;
        return dataRoot.resolve(configuredPath).normalize();
    }

    /**
     * Guarded shard boot: construct + init the shared store. NEVER
     * throws — any failure logs a loud WARNING and returns null, so
     * the caller degrades to local-only law codes and the plugin
     * still enables (§J17 degraded mode; §J17.1).
     */
    public static SharedLawCodes open(Path dataFolder, String configured, String writer,
                                      int lockStaleSeconds, Logger log) {
        try {
            Path root = resolveLawDir(dataFolder, configured);
            SharedLawCodes shards = new SharedLawCodes(root, writer, lockStaleSeconds);
            if (!shards.init()) {
                if (log != null) log.warning("Justice §J17: shared law dir unreachable at " + root
                        + " — DEGRADED: law codes run LOCAL-only this boot (pre-1.1.12 behavior) and the shard migration retries next boot.");
                return null;
            }
            return shards;
        } catch (Throwable t) {
            if (log != null) log.warning("Justice §J17: law-shard init FAILED (" + t
                    + ") — DEGRADED: law codes run LOCAL-only this boot and the shard migration retries next boot.");
            return null;
        }
    }
}
