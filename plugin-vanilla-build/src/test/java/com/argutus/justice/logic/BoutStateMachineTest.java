package com.argutus.justice.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import com.argutus.justice.model.BoutRec;
import com.argutus.justice.model.ChampionRec;

import java.util.UUID;

/**
 * The §J14 bout machinery itself — not just the math: the BoutRec
 * state machine (a demand cannot teleport from lodged to resolved),
 * the consent records' freshness against a live bout, the outcome
 * flow from a fought bout to the case outcome label, and champion
 * renown arithmetic.
 */
class BoutStateMachineTest {

    private BoutRec bout() {
        return new BoutRec("B-1", "C-1", UUID.randomUUID(), "CRIMINAL", 1_000L);
    }

    @Test void happyPathDemandConfirmScheduleResolve() {
        BoutRec b = bout();
        assertEquals("DEMANDED", b.state);
        assertTrue(b.isActive());
        assertTrue(b.transition("AWAITING_COURT"));   // the accused confirms the informed wager
        assertTrue(b.transition("SCHEDULED"));        // both sides fielded + consented
        assertTrue(b.transition("RESOLVED"));         // the referee's result is in
        assertTrue(b.isTerminal());
        assertFalse(b.isActive());
    }

    @Test void illegalTransitionsRefuse() {
        BoutRec b = bout();
        assertFalse(b.transition("RESOLVED"));        // a lodged demand cannot jump to a verdict
        assertFalse(b.transition("REFUSED_LAWFUL"));  // refusal answers a CONFIRMED demand, not a lodged one
        assertEquals("DEMANDED", b.state);            // a refused transition changes nothing
        assertTrue(b.transition("WITHDRAWN"));
        assertFalse(b.transition("AWAITING_COURT"));  // terminal is terminal
        assertEquals("WITHDRAWN", b.state);
    }

    @Test void courtAnswerExits() {
        for (String exit : new String[]{"REFUSED_LAWFUL", "REFUSED_UNLAWFUL", "UNANSWERED", "WITHDRAWN"}) {
            BoutRec b = bout();
            assertTrue(b.transition("AWAITING_COURT"));
            assertTrue(b.transition(exit), exit);
            assertTrue(b.isTerminal(), exit);
        }
    }

    @Test void scheduledExitsCoverDrawsAndForfeits() {
        for (String exit : new String[]{"DRAWN", "FORFEIT_ACCUSED", "FORFEIT_COURT"}) {
            BoutRec b = bout();
            b.transition("AWAITING_COURT");
            b.transition("SCHEDULED");
            assertTrue(b.transition(exit), exit);
            assertTrue(b.isTerminal(), exit);
        }
    }

    @Test void civilBoutSchedulesStraightFromConsent() {
        BoutRec b = new BoutRec("B-2", "", UUID.randomUUID(), "CIVIL", 1_000L);
        assertTrue(b.canTransition("SCHEDULED")); // both parties consented: no court to answer
        assertTrue(b.transition("SCHEDULED"));
        assertTrue(b.transition("RESOLVED"));
    }

    @Test void consentFreshnessAgainstALiveBout() {
        BoutRec b = bout();
        b.capitalBout = true;
        // A standing champion's blanket consent on file does NOT ready a death bout (R44).
        assertFalse(CombatMath.consentCovers(b.accusedChampConsentBoutId, b.id,
                b.accusedChampConsentCapitalAware, true, b.capitalBout));
        // Fresh capital-aware consent recorded for THIS bout readies it.
        b.accusedChampConsentBoutId = b.id;
        b.accusedChampConsentCapitalAware = true;
        assertTrue(CombatMath.consentCovers(b.accusedChampConsentBoutId, b.id,
                b.accusedChampConsentCapitalAware, true, b.capitalBout));
        // And yesterday's capital consent does not bleed into today's bout.
        BoutRec next = bout();
        next.id = "B-2";
        next.capitalBout = true;
        assertFalse(CombatMath.consentCovers(b.accusedChampConsentBoutId, next.id,
                b.accusedChampConsentCapitalAware, false, next.capitalBout));
    }

    @Test void foughtBoutFlowsToCaseOutcomes() {
        // Ordinary win acquits; the R43 shape commutes; a loss executes the seal.
        assertEquals("ACQUIT", CombatMath.resolveOutcome("ACCUSED_WIN", false).name());
        assertEquals("COMMUTE_TO_LIFE", CombatMath.resolveOutcome("ACCUSED_WIN",
                CombatMath.stateSecurityCapital("sedition", true)).name());
        assertEquals("EXECUTE_SEALED", CombatMath.resolveOutcome("ACCUSED_LOSS",
                CombatMath.stateSecurityCapital("sedition", true)).name());
        // The shipped §J4 rule still stands underneath: win acquits.
        assertTrue(JusticeMath.trialByCombatAcquits(true));
        assertFalse(JusticeMath.trialByCombatAcquits(false));
    }

    @Test void championRenownArithmetic() {
        ChampionRec ch = new ChampionRec("CH-1", UUID.randomUUID(), "npc:7", "Ser Brant", "CITIZEN");
        ch.wins = 3; ch.losses = 1; ch.withdrawals = 1;
        assertEquals(25, ch.renown()); // 30 - 3 - 2: wins weigh, losses and withdrawals tell
        ChampionRec fresh = new ChampionRec("CH-2", UUID.randomUUID(), "npc:8", "Unknown", "CITIZEN");
        assertEquals(0, fresh.renown());
    }
}
