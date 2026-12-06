package com.argutus.justice.logic;

import com.argutus.justice.model.LawCodeRec;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §J18: the §J16 Sorcery articles gain enactment paths. Every pin
 * here walks the REAL enactment step — LawMath.applyArticleChange,
 * the mutation JusticeManager.setArticle performs after its gate
 * (catalogue check via LawMath.enactable, constitutional gate,
 * government delay) — never a hand-written article record, and then
 * reads the verdict back through the §J16 LawRead seam, exactly as
 * Sorcery does at cast time.
 */
class LawEnactmentTest {

    // config.yml's laws.defaults, mirrored from LawMathTest.
    private static final List<String> BASE = List.of(
            "theft:MODERATE", "assault:MODERATE", "murder-of-civilian:CAPITAL",
            "trespass:MINOR", "smuggling:MODERATE", "toll-evasion:MINOR",
            "tax-evasion:MODERATE", "vandalism:MINOR", "desertion:SERIOUS",
            "oath-breaking:MODERATE", "bribery:MODERATE", "resisting-arrest:MODERATE");
    private static final Map<String, List<String>> ADDS = Map.of(
            "theocracy", List.of("heresy:SERIOUS", "apostasy:SERIOUS"),
            "fascist", List.of("sedition:SERIOUS"),
            "junta", List.of("sedition:SERIOUS"),
            "republic", List.of("heresy:SERIOUS", "apostasy:SERIOUS", "sedition:SERIOUS"));

    private static final long SEEDED = 1_700_000_000_000L;
    private static final long T0 = SEEDED + 86_400_000L; // enactment moment
    private static final long DELAY_H = 24;               // laws.enactment-delay-hours default
    private static final long IN_FORCE = T0 + DELAY_H * 3_600_000L;

    /** A pre-existing faction's code: government default, still law-pending (§J1). */
    private static LawCodeRec defaultCode(String government) {
        LawCodeRec c = new LawCodeRec(UUID.randomUUID(), true);
        c.articles.putAll(LawMath.defaultCode(government, BASE, ADDS, SEEDED));
        return c;
    }

    @Test
    void enactingForbiddenWorkingThroughTheEnactmentPathReadsEnactedOnceInForce() {
        LawCodeRec code = defaultCode("monarchy");
        assertFalse(LawRead.forbiddenWorkingEnacted(code, IN_FORCE)); // not carried, and pending

        assertTrue(LawMath.applyArticleChange(code, LawRead.FORBIDDEN_WORKING, true, null, T0, DELAY_H));

        // the enactment settled the code like any other article touch (§J1)
        assertFalse(code.lawPending);
        LawCodeRec.Article a = code.articles.get(LawRead.FORBIDDEN_WORKING);
        assertNotNull(a);
        assertTrue(a.enabled);
        assertEquals("MODERATE", a.severity);          // new article, no band given
        assertEquals(IN_FORCE, a.enactedAtMillis);     // now + the enactment delay

        // inside the delay the article is not yet law; at the stamp it is (§J2)
        assertFalse(LawRead.forbiddenWorkingEnacted(code, IN_FORCE - 1));
        assertTrue(LawRead.forbiddenWorkingEnacted(code, IN_FORCE));
        assertTrue(LawRead.forbiddenWorkingEnacted(code, IN_FORCE + 86_400_000L));
        assertTrue(LawRead.forbidsWorking(code, "combat", IN_FORCE)); // blanket bans every family
    }

    @Test
    void enactingHarboringCorruptedChurchThroughTheEnactmentPathReadsBannedOnceInForce() {
        LawCodeRec code = defaultCode("monarchy");
        assertFalse(LawRead.corruptedChurchesBanned(code, IN_FORCE));

        assertTrue(LawMath.applyArticleChange(code, LawRead.HARBORING_CORRUPTED_CHURCH, true, null, T0, DELAY_H));

        assertFalse(code.lawPending);
        assertFalse(LawRead.corruptedChurchesBanned(code, IN_FORCE - 1));
        assertTrue(LawRead.corruptedChurchesBanned(code, IN_FORCE));
        assertTrue(LawRead.articleEnacted(code, LawRead.HARBORING_CORRUPTED_CHURCH, IN_FORCE));
    }

    @Test
    void enactingAFamilyArticleBansOnlyThatFamily() {
        LawCodeRec code = defaultCode("monarchy");
        String id = LawRead.FORBIDDEN_FAMILY_PREFIX + "riftwork";
        assertTrue(LawMath.enactable(id));
        assertTrue(LawMath.applyArticleChange(code, id, true, "serious", T0, DELAY_H));

        assertEquals("SERIOUS", code.articles.get(id).severity); // band normalized like every article
        assertFalse(LawRead.forbidsWorking(code, "riftwork", IN_FORCE - 1));
        assertTrue(LawRead.forbidsWorking(code, "riftwork", IN_FORCE));
        assertFalse(LawRead.forbidsWorking(code, "combat", IN_FORCE));
        assertFalse(LawRead.forbiddenWorkingEnacted(code, IN_FORCE)); // a family ban is not the blanket
        assertEquals(Set.of("riftwork"), LawRead.bannedSpellFamilies(code, IN_FORCE));
    }

    @Test
    void repealingThroughTheSamePathLiftsTheBan() {
        LawCodeRec code = defaultCode("monarchy");
        assertTrue(LawMath.applyArticleChange(code, LawRead.FORBIDDEN_WORKING, true, null, T0, DELAY_H));
        assertTrue(LawRead.forbiddenWorkingEnacted(code, IN_FORCE));

        long t1 = IN_FORCE + 86_400_000L;
        assertTrue(LawMath.applyArticleChange(code, LawRead.FORBIDDEN_WORKING, false, null, t1, DELAY_H));
        assertFalse(LawRead.forbiddenWorkingEnacted(code, t1 + DELAY_H * 3_600_000L));
        assertEquals("MODERATE", code.articles.get(LawRead.FORBIDDEN_WORKING).severity); // band kept on repeal
    }

    @Test
    void unknownAndMalformedIdsAreRefusedAndChangeNothing() {
        LawCodeRec code = defaultCode("monarchy");
        int before = code.articles.size();
        for (String bad : new String[]{"nonsense", "", "forbidden-working:", "forbidden-working:Bad Family",
                "forbidden-working:-combat", "forbidden-working:combat-", "forbidden-working:combat--veil",
                "harboring-corrupted-church:x"}) {
            assertFalse(LawMath.enactable(bad), bad);
            assertFalse(LawMath.applyArticleChange(code, bad, true, null, T0, DELAY_H), bad);
        }
        assertFalse(LawMath.enactable(null));
        assertFalse(LawMath.applyArticleChange(code, null, true, null, T0, DELAY_H));
        assertEquals(before, code.articles.size()); // no article created for a refused id
        assertTrue(code.lawPending);                // and the code was never touched

        // well-formed ids normalize like every offense id
        assertTrue(LawMath.enactable(" Forbidden-Working "));
        assertTrue(LawMath.enactable("FORBIDDEN-WORKING:Combat"));
        assertTrue(LawMath.enactable("harboring-corrupted-church"));
    }

    @Test
    void preExistingArticlesBehaveExactlyAsBefore() {
        // the catalogue is the old 16 plus exactly the two §J16 articles,
        // inserted before the status offenses, which stay last
        assertEquals(List.of(
                "theft", "assault", "murder-of-civilian", "trespass", "smuggling",
                "toll-evasion", "tax-evasion", "vandalism", "desertion", "oath-breaking",
                "bribery", "resisting-arrest", "prison-break-assist",
                "forbidden-working", "harboring-corrupted-church",
                "heresy", "apostasy", "sedition"), LawMath.OFFENSES);
        // the new articles are plain articles: no status-offense gate
        assertFalse(LawMath.statusOffense(LawRead.FORBIDDEN_WORKING));
        assertFalse(LawMath.statusOffense(LawRead.HARBORING_CORRUPTED_CHURCH));
        assertTrue(LawMath.statusOffense("heresy"));

        // defaults are unchanged: no government default carries either new
        // article, and the per-government article counts are the 1.1.13 ones
        assertEquals(12, LawMath.defaultCode("monarchy", BASE, ADDS, SEEDED).size());
        assertEquals(14, LawMath.defaultCode("theocracy", BASE, ADDS, SEEDED).size());
        assertEquals(13, LawMath.defaultCode("fascist", BASE, ADDS, SEEDED).size());
        assertEquals(12, LawMath.defaultCode("republic", BASE, ADDS, SEEDED).size());
        for (String gov : List.of("monarchy", "theocracy", "fascist", "republic")) {
            var d = LawMath.defaultCode(gov, BASE, ADDS, SEEDED);
            assertFalse(d.containsKey(LawRead.FORBIDDEN_WORKING), gov);
            assertFalse(d.containsKey(LawRead.HARBORING_CORRUPTED_CHURCH), gov);
        }

        // a pre-existing article re-enacted through the same step keeps its
        // band, restamps to now + delay, and reads exactly as §J16 law says
        LawCodeRec code = defaultCode("theocracy");
        long theftStampBefore = code.articles.get("theft").enactedAtMillis;
        assertTrue(LawMath.applyArticleChange(code, "theft", true, null, T0, DELAY_H));
        assertEquals("MODERATE", code.articles.get("theft").severity);
        assertEquals(IN_FORCE, code.articles.get("theft").enactedAtMillis);
        assertTrue(theftStampBefore < IN_FORCE);
        assertFalse(LawRead.articleEnacted(code, "theft", IN_FORCE - 1));
        assertTrue(LawRead.articleEnacted(code, "theft", IN_FORCE));
        // its neighbours were not disturbed by the touch
        assertEquals(SEEDED, code.articles.get("heresy").enactedAtMillis);
        assertTrue(code.articles.get("heresy").enabled);

        // enacting a §J16 article leaves every pre-existing article untouched
        LawCodeRec code2 = defaultCode("monarchy");
        assertTrue(LawMath.applyArticleChange(code2, LawRead.FORBIDDEN_WORKING, true, null, T0, DELAY_H));
        assertEquals(13, code2.articles.size()); // 12 defaults + the one new article
        assertEquals(SEEDED, code2.articles.get("theft").enactedAtMillis);
        assertEquals("CAPITAL", code2.articles.get("murder-of-civilian").severity);
    }

    @Test
    void labelsRenderTheNewArticles() {
        assertEquals("Forbidden Working", LawMath.label(LawRead.FORBIDDEN_WORKING));
        assertEquals("Forbidden Working: Combat", LawMath.label("forbidden-working:combat"));
        assertEquals("Harboring Corrupted Church", LawMath.label(LawRead.HARBORING_CORRUPTED_CHURCH));
        assertEquals("Murder of Civilian", LawMath.label("murder-of-civilian")); // old labels unchanged
    }
}
