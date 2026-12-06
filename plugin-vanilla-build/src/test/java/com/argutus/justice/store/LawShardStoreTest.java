package com.argutus.justice.store;

import com.argutus.justice.logic.LawRead;
import com.argutus.justice.model.LawCodeRec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §J17 build pins: the law-code registry-shard conversion. Two
 * SharedLawCodes instances over ONE temp root stand in for the two
 * servers (the §J15 pin pattern). Covers the shard round-trip, the
 * revision-checked merge-on-write, and every migration rule: disjoint
 * union, identical no-op, differing-shard conflict (later-amended wins;
 * tie keeps the shard), marker idempotency, and §J16 LawRead reading
 * the SHARDED code.
 */
class LawShardStoreTest {

    @TempDir Path root;

    private SharedLawCodes vanilla() { var s = new SharedLawCodes(root, "vanilla", 30); assertTrue(s.init()); return s; }
    private SharedLawCodes hybrid() { var s = new SharedLawCodes(root, "hybrid", 30); assertTrue(s.init()); return s; }

    private static LawCodeRec code(String faction, boolean pending, String... articleSpecs) {
        LawCodeRec c = new LawCodeRec(UUID.fromString(faction), pending);
        for (String spec : articleSpecs) {
            String[] p = spec.split("\\|");
            c.articles.put(p[0], new LawCodeRec.Article(true, p[1], Long.parseLong(p[2])));
        }
        return c;
    }

    // The three live factions from the 1.1.12 baseline (disjoint sets).
    private static final String FINCH_A = "62a99fa1-0000-4000-8000-000000000001";
    private static final String FINCH_B = "a0b08600-0000-4000-8000-000000000002";
    private static final String ARGUTUS = "d9787768-0000-4000-8000-000000000003";

    @Test void shardRoundTripCarriesTheFullRecord() {
        var a = vanilla();
        LawCodeRec c = code(ARGUTUS, false, "theft|MODERATE|1000", "heresy|SERIOUS|2000");
        c.privatePrisonBan = true;
        c.combatArticleState = "ENABLED";
        c.combatEnactedAtMillis = 3000;
        c.revision = 1; c.writer = "vanilla"; c.updatedAtMillis = 4000;
        assertTrue(a.saveCode(c));
        LawCodeRec back = hybrid().loadCode(c.faction);
        assertNotNull(back);
        assertTrue(LawShardMigration.sameContent(c, back));
        assertEquals(1, back.revision);
        assertEquals("vanilla", back.writer);
        assertEquals(4000, back.updatedAtMillis);
        assertTrue(back.privatePrisonBan);
        assertEquals("ENABLED", back.combatArticleState);
        assertEquals(2, back.articles.size());
        assertEquals(1, hybrid().scanCodes().size());
    }

    @Test void disjointUnionMigration() {
        // hybrid's local codes + vanilla's local code migrate into ONE shared dir
        var hy = hybrid(); var va = vanilla();
        LawCodeRec f1 = code(FINCH_A, false, "theft|MODERATE|1000", "heresy|SERIOUS|2000", "apostasy|SERIOUS|2000");
        LawCodeRec f2 = code(FINCH_B, true, "theft|MINOR|1000");
        var outH = LawShardMigration.migrate(List.of(f1, f2), Map.of(), false, "hybrid");
        assertFalse(outH.skipped());
        assertEquals(2, outH.writes().size());
        for (LawCodeRec w : outH.writes()) { assertEquals(1, w.revision); assertTrue(hy.saveCode(w)); }

        LawCodeRec arg = code(ARGUTUS, false, "theft|MODERATE|1000", "murder-of-civilian|CAPITAL|1000");
        Map<UUID, LawCodeRec> existing = new java.util.LinkedHashMap<>();
        for (LawCodeRec c : va.scanCodes()) existing.put(c.faction, c);
        var outV = LawShardMigration.migrate(List.of(arg), existing, false, "vanilla");
        assertEquals(1, outV.writes().size());
        for (LawCodeRec w : outV.writes()) assertTrue(va.saveCode(w));

        // the union: both servers now see all three codes, contents intact
        assertEquals(3, va.scanCodes().size());
        assertEquals(3, hy.scanCodes().size());
        LawCodeRec finch = va.loadCode(UUID.fromString(FINCH_A));
        assertNotNull(finch);
        assertTrue(finch.articles.containsKey("heresy"));
        assertTrue(finch.articles.containsKey("apostasy"));
    }

    @Test void identicalShardIsANoOp() {
        var a = vanilla();
        LawCodeRec c = code(ARGUTUS, false, "theft|MODERATE|1000");
        c.revision = 7; c.writer = "hybrid"; c.updatedAtMillis = 9999;
        assertTrue(a.saveCode(c));
        LawCodeRec localSame = code(ARGUTUS, false, "theft|MODERATE|1000"); // rev 0, no stamps: content still identical
        var out = LawShardMigration.migrate(List.of(localSame), Map.of(c.faction, c), false, "vanilla");
        assertTrue(out.writes().isEmpty());
        assertTrue(out.report().get(0).contains("NO-OP"));
        assertEquals(7, a.loadCode(c.faction).revision); // untouched
    }

    @Test void differingShardLaterAmendedLocalWins() {
        LawCodeRec shard = code(ARGUTUS, false, "theft|MODERATE|1000");
        shard.revision = 3;
        LawCodeRec local = code(ARGUTUS, false, "theft|MODERATE|1000", "smuggling|MODERATE|5000"); // amended later
        var out = LawShardMigration.migrate(List.of(local), Map.of(shard.faction, shard), false, "vanilla");
        assertEquals(1, out.writes().size());
        assertEquals(4, out.writes().get(0).revision); // shard revision + 1
        assertTrue(out.report().get(0).contains("CONFLICT"));
        assertTrue(out.report().get(0).contains("theft")); // both summaries carry article ids
    }

    @Test void differingShardOlderOrTiedLocalKeepsShard() {
        LawCodeRec shard = code(ARGUTUS, false, "theft|MODERATE|9000", "smuggling|MODERATE|9000");
        shard.revision = 2;
        LawCodeRec localOlder = code(ARGUTUS, false, "theft|MODERATE|1000");
        var out = LawShardMigration.migrate(List.of(localOlder), Map.of(shard.faction, shard), false, "vanilla");
        assertTrue(out.writes().isEmpty());
        assertTrue(out.report().get(0).contains("shard kept"));

        LawCodeRec localTie = code(ARGUTUS, false, "theft|SERIOUS|9000"); // same stamp, different content
        var tie = LawShardMigration.migrate(List.of(localTie), Map.of(shard.faction, shard), false, "vanilla");
        assertTrue(tie.writes().isEmpty());
        assertTrue(tie.report().get(0).contains("shard kept"));
    }

    @Test void migrationIsIdempotentUnderTheMarker() {
        LawCodeRec c = code(ARGUTUS, false, "theft|MODERATE|1000");
        var out = LawShardMigration.migrate(List.of(c), Map.of(), true, "vanilla");
        assertTrue(out.skipped());
        assertTrue(out.writes().isEmpty());
        // and a post-migration boot has no local codes left to migrate
        var second = LawShardMigration.migrate(List.of(), Map.of(), false, "vanilla");
        assertTrue(second.writes().isEmpty());
    }

    @Test void revisionBumpsAndMergeOnWriteAcrossServers() {
        var a = vanilla(); var b = hybrid();
        LawCodeRec seed = code(ARGUTUS, false, "theft|MODERATE|1000");
        LawCodeRec created = a.createCode(seed);
        assertNotNull(created);
        assertEquals(1, created.revision);
        // creating again from the other server returns the live shard, never overwrites
        LawCodeRec again = b.createCode(code(ARGUTUS, true, "smuggling|MINOR|5"));
        assertEquals(1, again.revision);
        assertFalse(again.lawPending);

        // hybrid amends one article off its fresh read
        var mr1 = b.mutateCode(created.faction, 1, fresh -> {
            fresh.articles.put("smuggling", new LawCodeRec.Article(true, "MODERATE", 2000));
            return "";
        });
        assertTrue(mr1.ok());
        assertEquals(2, mr1.rec().revision);
        assertEquals("hybrid", mr1.rec().writer);

        // vanilla amends a DIFFERENT article judging the STALE revision 1:
        // first attempt refuses on revision, the retry merges onto fresh —
        // hybrid's smuggling article survives vanilla's write.
        LawCodeRec stale = a.loadCode(created.faction); // rev 2 on disk; judge as if rev 1
        var mr2 = a.mutateCode(created.faction, 1, fresh -> {
            fresh.articles.put("vandalism", new LawCodeRec.Article(true, "MINOR", 3000));
            return "";
        });
        assertTrue(mr2.ok());
        assertEquals(3, mr2.rec().revision);
        assertTrue(mr2.rec().articles.containsKey("smuggling"));
        assertTrue(mr2.rec().articles.containsKey("vandalism"));
        assertNotNull(stale);
        // a mutator refusal writes nothing and bumps nothing
        var mr3 = a.mutateCode(created.faction, 3, fresh -> "refused");
        assertFalse(mr3.ok());
        assertEquals(3, a.loadCode(created.faction).revision);
    }

    @Test void lawReadReadsTheShardedCode() throws Exception {
        var a = vanilla();
        LawCodeRec c = code(FINCH_A, false,
                "forbidden-working|SERIOUS|1000", "harboring-corrupted-church|SERIOUS|1000",
                "forbidden-working:riftwork|SERIOUS|1000");
        c.revision = 1;
        assertTrue(a.saveCode(c));
        // the §J16 consumer path: fresh-load the shard, judge with LawRead
        LawCodeRec sharded = hybrid().loadCode(c.faction);
        assertNotNull(sharded);
        assertTrue(LawRead.forbidsWorking(sharded, null, 5000));
        assertTrue(LawRead.forbidsWorking(sharded, "riftwork", 5000));
        assertTrue(LawRead.corruptedChurchesBanned(sharded, 5000));
        assertEquals(java.util.Set.of("riftwork"), LawRead.bannedSpellFamilies(sharded, 5000));
        // no retroactivity through the shard either: before enactment, nothing reads
        assertFalse(LawRead.forbidsWorking(sharded, null, 500));
        // a faction with no shard reads as enacting nothing
        assertNull(hybrid().loadCode(UUID.fromString(ARGUTUS)));
        assertTrue(Files.isRegularFile(root.resolve(FINCH_A + ".yml")));
    }
}
