package com.argutus.justice.logic;

import com.argutus.justice.model.LawCodeRec;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §J16: the read-only law-read seam (LawRead) — the verdicts
 * ArgutusSorcery fires its Forbidden Working and Harboring a
 * Corrupted Church articles from. Pins: an article reads enacted
 * only when present, enabled, in force at the queried moment, and
 * under a code the faction has reviewed (not lawPending); reads
 * never create or mutate a code.
 */
class LawReadTest {

    private static final long ENACTED = 1_700_000_000_000L;
    private static final long NOW = ENACTED + 86_400_000L;

    private static LawCodeRec code(boolean lawPending, Object... articlePairs) {
        LawCodeRec c = new LawCodeRec(UUID.randomUUID(), lawPending);
        for (int i = 0; i < articlePairs.length; i += 2) {
            String id = (String) articlePairs[i];
            LawCodeRec.Article a = (LawCodeRec.Article) articlePairs[i + 1];
            c.articles.put(id, a);
        }
        return c;
    }

    private static LawCodeRec.Article on(long enactedAt) { return new LawCodeRec.Article(true, "MODERATE", enactedAt); }
    private static LawCodeRec.Article off(long enactedAt) { return new LawCodeRec.Article(false, "MODERATE", enactedAt); }

    @Test
    void nullAndAbsentCodesEnactNothing() {
        assertFalse(LawRead.articleEnacted(null, LawRead.FORBIDDEN_WORKING, NOW));
        assertFalse(LawRead.forbiddenWorkingEnacted(null, NOW));
        assertFalse(LawRead.corruptedChurchesBanned(null, NOW));
        assertTrue(LawRead.bannedSpellFamilies(null, NOW).isEmpty());
        LawCodeRec empty = code(false);
        assertFalse(LawRead.forbidsWorking(empty, "combat", NOW));
        assertFalse(LawRead.corruptedChurchesBanned(empty, NOW));
    }

    @Test
    void enabledArticleInForceReadsEnacted() {
        LawCodeRec c = code(false, LawRead.HARBORING_CORRUPTED_CHURCH, on(ENACTED));
        assertTrue(LawRead.articleEnacted(c, LawRead.HARBORING_CORRUPTED_CHURCH, NOW));
        assertTrue(LawRead.corruptedChurchesBanned(c, NOW));
        // ids normalize like every offense id in LawMath
        assertTrue(LawRead.articleEnacted(c, "  Harboring-Corrupted-Church ", NOW));
    }

    @Test
    void disabledOrUnknownArticleReadsNotEnacted() {
        LawCodeRec c = code(false, LawRead.FORBIDDEN_WORKING, off(ENACTED));
        assertFalse(LawRead.forbiddenWorkingEnacted(c, NOW));
        assertFalse(LawRead.articleEnacted(c, "theft", NOW));
        assertFalse(LawRead.articleEnacted(c, "", NOW));
        assertFalse(LawRead.articleEnacted(c, null, NOW));
    }

    @Test
    void enactmentDelayAndNoRetroactivityAreHonored() {
        // setArticle stamps enactedAtMillis = now + delay: before that
        // moment the article is not yet law; an act predating enactment
        // is never under it (§J2).
        LawCodeRec c = code(false, LawRead.FORBIDDEN_WORKING, on(ENACTED));
        assertFalse(LawRead.forbiddenWorkingEnacted(c, ENACTED - 1));
        assertTrue(LawRead.forbiddenWorkingEnacted(c, ENACTED));
        assertTrue(LawRead.forbiddenWorkingEnacted(c, NOW));
    }

    @Test
    void lawPendingCodeProsecutesNothing() {
        // §J1: a default code the leader has not reviewed yet — even an
        // enabled, in-force article under it does not read as enacted.
        LawCodeRec c = code(true,
                LawRead.FORBIDDEN_WORKING, on(ENACTED),
                LawRead.HARBORING_CORRUPTED_CHURCH, on(ENACTED),
                LawRead.FORBIDDEN_FAMILY_PREFIX + "combat", on(ENACTED));
        assertFalse(LawRead.forbiddenWorkingEnacted(c, NOW));
        assertFalse(LawRead.corruptedChurchesBanned(c, NOW));
        assertFalse(LawRead.forbidsWorking(c, "combat", NOW));
        assertTrue(LawRead.bannedSpellFamilies(c, NOW).isEmpty());
    }

    @Test
    void blanketArticleBansEveryFamily() {
        LawCodeRec c = code(false, LawRead.FORBIDDEN_WORKING, on(ENACTED));
        assertTrue(LawRead.forbidsWorking(c, "combat", NOW));
        assertTrue(LawRead.forbidsWorking(c, "riftwork", NOW));
        assertTrue(LawRead.forbidsWorking(c, null, NOW));
        // the blanket article is not itself a family
        assertTrue(LawRead.bannedSpellFamilies(c, NOW).isEmpty());
    }

    @Test
    void familyArticleBansOnlyThatFamily() {
        LawCodeRec c = code(false,
                LawRead.FORBIDDEN_FAMILY_PREFIX + "combat", on(ENACTED),
                LawRead.FORBIDDEN_FAMILY_PREFIX + "veil", off(ENACTED));
        assertTrue(LawRead.forbidsWorking(c, "combat", NOW));
        assertTrue(LawRead.forbidsWorking(c, " Combat ", NOW));
        assertFalse(LawRead.forbidsWorking(c, "veil", NOW));
        assertFalse(LawRead.forbidsWorking(c, "movement", NOW));
        assertFalse(LawRead.forbidsWorking(c, null, NOW));
        assertEquals(Set.of("combat"), LawRead.bannedSpellFamilies(c, NOW));
    }

    @Test
    void bannedFamiliesAreSortedAndSkipMalformedKeys() {
        LawCodeRec c = code(false,
                LawRead.FORBIDDEN_FAMILY_PREFIX + "riftwork", on(ENACTED),
                LawRead.FORBIDDEN_FAMILY_PREFIX + "combat", on(ENACTED),
                LawRead.FORBIDDEN_FAMILY_PREFIX, on(ENACTED),
                "theft", on(ENACTED));
        assertEquals(Set.of("combat", "riftwork"), LawRead.bannedSpellFamilies(c, NOW));
        assertEquals(java.util.List.of("combat", "riftwork"),
                java.util.List.copyOf(LawRead.bannedSpellFamilies(c, NOW)));
    }

    @Test
    void readsDoNotMutateTheCode() {
        LawCodeRec c = code(false,
                LawRead.FORBIDDEN_WORKING, on(ENACTED),
                LawRead.FORBIDDEN_FAMILY_PREFIX + "combat", on(ENACTED));
        int before = c.articles.size();
        LawRead.forbidsWorking(c, "combat", NOW);
        LawRead.corruptedChurchesBanned(c, NOW);
        LawRead.bannedSpellFamilies(c, NOW);
        assertEquals(before, c.articles.size());
        assertTrue(c.articles.get(LawRead.FORBIDDEN_WORKING).enabled);
        assertEquals(ENACTED, c.articles.get(LawRead.FORBIDDEN_WORKING).enactedAtMillis);
    }
}
