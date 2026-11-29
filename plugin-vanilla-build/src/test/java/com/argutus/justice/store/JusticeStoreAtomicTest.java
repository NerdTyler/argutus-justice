package com.argutus.justice.store;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Audit sweep 1.1.1 (MED-8): JusticeStore.save writes a temp file and
 * atomically renames it over justice.yml — the live file is never
 * written in place, no temp file is left behind, and a second save
 * fully replaces the first.
 */
class JusticeStoreAtomicTest {

    @TempDir Path dir;

    @Test
    void saveLoadRoundTripLeavesNoTempFile() throws Exception {
        JusticeStore store = new JusticeStore(dir.toFile());
        JusticeData d = new JusticeData();
        d.catchUpDone = true;
        d.lastDailyDate = "2026-11-28";
        d.offenseSeq = 7;
        d.ledger.add("20300|faction|TEST|line");
        store.save(d);

        File live = dir.resolve("justice.yml").toFile();
        assertTrue(live.isFile());
        assertFalse(dir.resolve("justice.yml.tmp").toFile().exists(), "temp file must be renamed away");

        JusticeData back = store.load();
        assertTrue(back.catchUpDone);
        assertEquals("2026-11-28", back.lastDailyDate);
        assertEquals(7, back.offenseSeq);
        assertEquals(1, back.ledger.size());
    }

    @Test
    void secondSaveReplacesFirstAtomically() throws Exception {
        JusticeStore store = new JusticeStore(dir.toFile());
        JusticeData d = new JusticeData();
        d.offenseSeq = 1;
        store.save(d);
        String first = Files.readString(dir.resolve("justice.yml"));

        d.offenseSeq = 2;
        d.catchUpDone = true;
        store.save(d);
        String second = Files.readString(dir.resolve("justice.yml"));

        assertFalse(first.equals(second));
        assertEquals(2, store.load().offenseSeq);
        assertTrue(store.load().catchUpDone);
        // Exactly one file in the folder: the live data file.
        try (var stream = Files.list(dir)) {
            assertEquals(1, stream.count());
        }
    }
}
