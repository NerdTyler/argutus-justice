package com.argutus.justice.store;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §J17.1 (1.1.13) regression pins for the live 1.1.12 enable crash:
 * JusticeManager.initLawShards resolved the relative default
 * "shared/justice-laws" via dataFolder.toPath().getParent().getParent()
 * — but Paper hands plugins a RELATIVE data folder ("plugins/ArgutusJustice",
 * two name elements), whose grandparent is null, so enable died with
 * an NPE and the plugin disabled itself. The §J17 suite missed it
 * because it only ever fed SharedLawCodes an absolute @TempDir root;
 * the resolution itself lived untested inside the Bukkit manager.
 */
class LawShardPathsTest {

    @TempDir Path tmp;

    /** REPRODUCTION of the live crash shape: relative two-element data
     *  folder (Paper's shape) + OLD config with NO laws section, so the
     *  relative default applies. Pre-fix this threw the exact live NPE. */
    @Test void liveShapeRelativeDataFolderMissingLawsSection() {
        Path liveDataFolder = Path.of("plugins", "ArgutusJustice"); // Paper's relative shape
        Path resolved = LawShardPaths.resolveLawDir(liveDataFolder, null);
        assertNotNull(resolved);
        assertTrue(resolved.isAbsolute(), "resolution must absolutize before walking parents: " + resolved);
        // data root = the server working dir (grandparent of <cwd>/plugins/ArgutusJustice)
        Path expected = liveDataFolder.toAbsolutePath().getParent().getParent()
                .resolve("shared/justice-laws").normalize();
        assertEquals(expected, resolved);
        assertTrue(resolved.endsWith(Path.of("shared", "justice-laws")));
    }

    @Test void missingAndBlankConfigFallBackToDefault() {
        Path df = tmp.resolve("data/plugins/ArgutusJustice");
        Path expected = tmp.resolve("data/shared/justice-laws");
        assertEquals(expected, LawShardPaths.resolveLawDir(df, null));
        assertEquals(expected, LawShardPaths.resolveLawDir(df, ""));
        assertEquals(expected, LawShardPaths.resolveLawDir(df, "   "));
        assertEquals(expected, LawShardPaths.resolveLawDir(df, "shared/justice-laws"));
    }

    @Test void relativeValueResolvesAgainstDataRoot() {
        Path df = tmp.resolve("srv/plugins/ArgutusJustice");
        assertEquals(tmp.resolve("srv/shared/custom-laws"),
                LawShardPaths.resolveLawDir(df, "shared/custom-laws"));
    }

    @Test void absoluteValueHonoredAsIs() {
        Path abs = tmp.resolve("elsewhere/laws");
        assertEquals(abs, LawShardPaths.resolveLawDir(tmp.resolve("plugins/ArgutusJustice"), abs.toString()));
        assertEquals(abs, LawShardPaths.resolveLawDir(null, abs.toString()));
    }

    @Test void shortAndNullDataFoldersNeverThrow() {
        // one-element relative, root, and null data folders: no parent chain to NPE on
        assertNotNull(LawShardPaths.resolveLawDir(Path.of("ArgutusJustice"), null));
        assertNotNull(LawShardPaths.resolveLawDir(Path.of("/"), null));
        Path fromNull = LawShardPaths.resolveLawDir(null, null);
        assertTrue(fromNull.isAbsolute());
        assertTrue(fromNull.endsWith(Path.of("shared", "justice-laws")));
    }

    /** DEGRADE-DON'T-DIE: a shared dir that cannot be created (a regular
     *  file blocks the path) yields null — local-only mode — never a throw. */
    @Test void openDegradesWhenSharedDirUnreachable() throws Exception {
        Path blocker = tmp.resolve("blocker");
        Files.writeString(blocker, "not a directory");
        SharedLawCodes shards = LawShardPaths.open(tmp.resolve("plugins/ArgutusJustice"),
                blocker.resolve("laws").toString(), "vanilla", 30, Logger.getLogger("test"));
        assertNull(shards);
    }

    /** DEGRADE-DON'T-DIE: even a path string the filesystem rejects
     *  outright (NUL byte) degrades instead of escaping as an exception. */
    @Test void openDegradesOnInvalidPath() {
        SharedLawCodes shards = LawShardPaths.open(tmp.resolve("plugins/ArgutusJustice"),
                "bad\u0000path", "vanilla", 30, Logger.getLogger("test"));
        assertNull(shards);
    }

    /** Happy path: open boots an up store rooted at the resolved default. */
    @Test void openHappyPathResolvesDefaultAndComesUp() {
        Path df = tmp.resolve("data/plugins/ArgutusJustice");
        SharedLawCodes shards = LawShardPaths.open(df, null, "vanilla", 30, Logger.getLogger("test"));
        assertNotNull(shards);
        assertTrue(shards.up());
        assertEquals(tmp.resolve("data/shared/justice-laws"), shards.root());
        assertTrue(Files.isDirectory(shards.root()));
    }
}
