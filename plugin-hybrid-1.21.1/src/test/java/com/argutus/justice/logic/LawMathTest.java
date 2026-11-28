package com.argutus.justice.logic;

import com.argutus.justice.model.LawCodeRec;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Law-code logic (ArgutusJustice SPEC §J2, §J6, §J7). The base/adds
 * tables below mirror config.yml's laws.defaults verbatim — the
 * republic adds entry is deliberately hostile (it lists all three
 * status offenses) to prove the constitutional gate wins over config.
 */
class LawMathTest {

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

    private static final long ENACTED = 1_700_000_000_000L;

    @Test
    void baseArticlesPresentForMonarchy() {
        LinkedHashMap<String, LawCodeRec.Article> code = LawMath.defaultCode("monarchy", BASE, ADDS, ENACTED);
        assertEquals(12, code.size());
        assertEquals("MODERATE", code.get("theft").severity);
        assertEquals("CAPITAL", code.get("murder-of-civilian").severity);
        assertEquals("MINOR", code.get("trespass").severity);
        assertEquals("SERIOUS", code.get("desertion").severity);
        for (LawCodeRec.Article a : code.values()) {
            assertTrue(a.enabled);
            assertEquals(ENACTED, a.enactedAtMillis);
        }
        assertFalse(code.containsKey("heresy"));
        assertFalse(code.containsKey("apostasy"));
        assertFalse(code.containsKey("sedition"));
    }

    @Test
    void theocracyGainsHeresyAndApostasy() {
        LinkedHashMap<String, LawCodeRec.Article> code = LawMath.defaultCode("theocracy", BASE, ADDS, ENACTED);
        assertEquals(14, code.size());
        assertNotNull(code.get("heresy"));
        assertEquals("SERIOUS", code.get("heresy").severity);
        assertNotNull(code.get("apostasy"));
        assertFalse(code.containsKey("sedition")); // theocracy's gate is faith offenses only
    }

    @Test
    void fascistGainsSedition() {
        LinkedHashMap<String, LawCodeRec.Article> code = LawMath.defaultCode("fascist", BASE, ADDS, ENACTED);
        assertEquals(13, code.size());
        assertNotNull(code.get("sedition"));
        assertEquals("SERIOUS", code.get("sedition").severity);
        assertFalse(code.containsKey("heresy"));
    }

    @Test
    void republicDoesNotGainStatusOffensesEvenWhenAddsListThem() {
        LinkedHashMap<String, LawCodeRec.Article> code = LawMath.defaultCode("republic", BASE, ADDS, ENACTED);
        assertEquals(12, code.size()); // base only — the gate dropped every adds entry
        assertFalse(code.containsKey("sedition"));
        assertFalse(code.containsKey("heresy"));
        assertFalse(code.containsKey("apostasy"));
    }

    @Test
    void juntaGainsSedition() {
        LinkedHashMap<String, LawCodeRec.Article> code = LawMath.defaultCode("junta", BASE, ADDS, ENACTED);
        assertEquals(13, code.size());
        assertNotNull(code.get("sedition"));
        assertFalse(code.containsKey("apostasy"));
    }

    @Test
    void leverageBrokerCaptorBeatsRichCaptor() {
        double broke = LawMath.leverageScore(500, 0, false, 0.5);
        double rich = LawMath.leverageScore(500, 50_000, false, 0.5);
        assertTrue(broke > rich);
        assertEquals(82.5, broke, 0.001); // 20 + 50*1.0 + 25*0.5
    }

    @Test
    void leverageMoreTimeServedBeatsLess() {
        double fresh = LawMath.leverageScore(500, 500, false, 0.0);
        double served = LawMath.leverageScore(500, 500, false, 0.9);
        assertTrue(served > fresh);
        assertEquals(45.0, fresh, 0.001);  // 20 + 50*0.5 + 0
        assertEquals(67.5, served, 0.001); // 20 + 50*0.5 + 25*0.9
    }

    @Test
    void leverageLowerAtWar() {
        double peace = LawMath.leverageScore(500, 500, false, 0.5);
        double war = LawMath.leverageScore(500, 500, true, 0.5);
        assertTrue(war < peace);
        assertEquals(peace - 15.0, war, 0.001);
    }

    @Test
    void awaitingHumanWindowFloor() {
        long docketed = 1_000_000L;
        long hour = 3_600_000L;
        // Config asks for a 1h window; the §J7 hard floor makes it 12h.
        assertTrue(LawMath.awaitingHuman(docketed, docketed + 6 * hour, 1.0));
        assertFalse(LawMath.awaitingHuman(docketed, docketed + 13 * hour, 1.0));
        // A lawful 24h config behaves at face value.
        assertTrue(LawMath.awaitingHuman(docketed, docketed + 23 * hour, 24.0));
        assertFalse(LawMath.awaitingHuman(docketed, docketed + 24 * hour, 24.0));
    }
}
