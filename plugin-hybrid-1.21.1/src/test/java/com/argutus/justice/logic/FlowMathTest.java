package com.argutus.justice.logic;

import com.argutus.justice.model.BoutRec;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * GUI-flow pins (1.1.6): civil-bout reachability (audit L1 — the panel
 * existed but nobody could click to it) and the two-click arm the
 * confirm-discipline fix extends from Execute to amnesty, pardon,
 * terminate, riot-by-FORCE and midpoint sentencing (audit S3).
 * 1.1.7 adds the re-audit tail pins: a FINAL case is decided and
 * un-sentenceable (NEW-1), and a Case panel's Back follows the panel
 * that opened it (NEW-2).
 * 1.1.8 adds the shipped-code audit pins: captures and arms live only
 * inside their TTL window (NEW-2), and the review buttons render only
 * when the manager would act (NEW-3).
 */
class FlowMathTest {

    private static BoutRec civil(String id, UUID faction, String accuser, String accused, String state) {
        BoutRec b = new BoutRec(id, "", faction, "CIVIL", 1_000L);
        b.accuserKey = accuser;
        b.accusedKey = accused;
        b.state = state;
        return b;
    }

    @Test
    void civilPanelReachableByBothParties() {
        UUID f = UUID.randomUUID();
        BoutRec b = civil("B-1", f, "alice-key", "bob-key", "DEMANDED");
        assertTrue(FlowMath.civilBoutVisibleTo(b, "alice-key", false), "the demander walks to the panel");
        assertTrue(FlowMath.civilBoutVisibleTo(b, "bob-key", false), "the INVITED party walks to the panel — the L1 orphan fix");
        BoutRec scheduled = civil("B-2", f, "alice-key", "bob-key", "SCHEDULED");
        assertTrue(FlowMath.civilBoutVisibleTo(scheduled, "bob-key", false), "a scheduled bout stays reachable for its result");
    }

    @Test
    void civilPanelHiddenFromStrangersCriminalsAndTheDead() {
        UUID f = UUID.randomUUID();
        BoutRec b = civil("B-1", f, "alice-key", "bob-key", "DEMANDED");
        assertFalse(FlowMath.civilBoutVisibleTo(b, "mallory-key", false), "a stranger has no door");
        assertTrue(FlowMath.civilBoutVisibleTo(b, "mallory-key", true), "an authority of the arbitrating faction does");
        BoutRec criminal = civil("B-2", f, "alice-key", "bob-key", "DEMANDED");
        criminal.kind = "CRIMINAL";
        assertFalse(FlowMath.civilBoutVisibleTo(criminal, "alice-key", false), "criminal bouts ride their case panel");
        BoutRec done = civil("B-3", f, "alice-key", "bob-key", "RESOLVED");
        assertFalse(FlowMath.civilBoutVisibleTo(done, "alice-key", false), "a terminal bout has nothing left to click");
        assertFalse(FlowMath.civilBoutVisibleTo(null, "alice-key", true));
    }

    @Test
    void visibleCivilBoutsFiltersTheLedger() {
        UUID f1 = UUID.randomUUID(), f2 = UUID.randomUUID();
        BoutRec mine = civil("B-1", f1, "alice-key", "bob-key", "DEMANDED");
        BoutRec judged = civil("B-2", f2, "carol-key", "dave-key", "SCHEDULED");
        BoutRec foreign = civil("B-3", f1, "carol-key", "dave-key", "DEMANDED");
        List<BoutRec> out = FlowMath.visibleCivilBouts(List.of(mine, judged, foreign), "alice-key", Set.of(f2));
        assertEquals(List.of(mine, judged), out, "party bouts + bouts of factions the viewer authorities, in ledger order");
        assertTrue(FlowMath.visibleCivilBouts(null, "alice-key", Set.of()).isEmpty());
    }

    @Test
    void armClickArmsThenExecutesThenRearms() {
        Set<String> armed = new HashSet<>();
        assertFalse(FlowMath.armClick(armed, "amnesty"), "first click only arms — nothing irreversible fires");
        assertTrue(FlowMath.isArmed(armed, "amnesty"));
        assertTrue(FlowMath.armClick(armed, "amnesty"), "second click executes");
        assertFalse(FlowMath.isArmed(armed, "amnesty"), "executing disarms — the next click is a fresh first click");
        assertFalse(FlowMath.armClick(armed, "amnesty"), "and the cycle restarts at arm");
    }

    @Test
    void armKeysAreIndependent() {
        Set<String> armed = new HashSet<>();
        assertFalse(FlowMath.armClick(armed, "pardon:C-1"));
        assertFalse(FlowMath.armClick(armed, "pardon:C-2"), "arming one custody never arms another");
        assertFalse(FlowMath.armClick(armed, "terminate:K-1"), "arming a pardon never arms a terminate");
        assertTrue(FlowMath.armClick(armed, "pardon:C-1"), "the originally armed key still executes on its second click");
        assertTrue(FlowMath.isArmed(armed, "pardon:C-2"));
    }

    @Test
    void finalCaseIsDecidedAndCannotBeSentencedTwice() {
        assertTrue(FlowMath.caseDecided("FINAL"));
        assertFalse(FlowMath.caseDecided("HUMAN_TRIED"));
        assertFalse(FlowMath.caseDecided("MACHINE_SENTENCED"),
                "a machine sentence is provisional — human review still stands open");
        assertFalse(FlowMath.caseDecided(null));
        // The NEW-1 residue: the sentence leaves verdict GUILTY on a FINAL
        // case, so the conviction test alone re-admits it — decidedness
        // must veto first, or the case is sentenced (and fined) twice.
        assertFalse(FlowMath.sentenceable("FINAL", "GUILTY"),
                "a FINAL case can never be sentenced — and fined — a second time");
        assertFalse(FlowMath.sentenceable("FINAL", ""));
        assertTrue(FlowMath.sentenceable("HUMAN_TRIED", ""), "a tried case stands convicted");
        assertTrue(FlowMath.sentenceable("OPEN", "GUILTY"), "a guilty verdict on record stands convicted before any trial sits");
        assertFalse(FlowMath.sentenceable("OPEN", ""), "an untried case cannot be sentenced");
        assertFalse(FlowMath.sentenceable("OPEN", "ACQUITTED"));
        assertFalse(FlowMath.sentenceable(null, null));
    }

    @Test
    void caseBackFollowsThePanelThatOpenedIt() {
        assertEquals("nav:DOCKET", FlowMath.caseParentAction("DOCKET"), "the canonical parent");
        assertEquals("nav:YOURCASE", FlowMath.caseParentAction("YOURCASE"),
                "a case opened from the accused's own rows backs to Your Case (NEW-2)");
        assertEquals("nav:RECORDS", FlowMath.caseParentAction("RECORDS"),
                "a case opened from the review queue backs to Records (NEW-2)");
        assertEquals("nav:DOCKET", FlowMath.caseParentAction(null), "unknown origins keep the Docket");
        assertEquals("nav:DOCKET", FlowMath.caseParentAction("HUB"));
    }

    @Test
    void sessionStateLivesOnlyInsideItsWindow() {
        long ttl = 120_000L;
        assertTrue(FlowMath.stateLive(1_000L, 1_000L, ttl), "live the moment it is armed");
        assertTrue(FlowMath.stateLive(1_000L, 1_000L + ttl - 1, ttl), "live up to the window's edge");
        assertFalse(FlowMath.stateLive(1_000L, 1_000L + ttl, ttl), "dead AT the boundary — a lapsed capture consumes nothing");
        assertFalse(FlowMath.stateLive(1_000L, 1_000L + ttl + 60_000L, ttl), "dead past the window");
        assertFalse(FlowMath.stateLive(0L, 5_000L, ttl), "an unstamped state is never live under a positive TTL");
        assertTrue(FlowMath.stateLive(1_000L, 999_999_999L, 0L), "a non-positive TTL never expires");
        assertTrue(FlowMath.stateLive(1_000L, 999_999_999L, -1L));
    }

    @Test
    void expiringArmFiresInsideTheWindowAndReArmsAfterIt() {
        long ttl = 120_000L;
        Map<String, Long> stamps = new HashMap<>();
        assertFalse(FlowMath.armClickAt(stamps, "amnesty", 10_000L, ttl), "the first click only arms");
        assertTrue(FlowMath.isArmedAt(stamps, "amnesty", 10_000L + ttl - 1, ttl), "the render reads the arm as live inside its window");
        assertTrue(FlowMath.armClickAt(stamps, "amnesty", 10_000L + ttl - 1, ttl), "the second click inside the window executes");
        assertFalse(FlowMath.isArmedAt(stamps, "amnesty", 10_000L + ttl - 1, ttl), "firing disarms");

        assertFalse(FlowMath.armClickAt(stamps, "amnesty", 500_000L, ttl), "re-arm at a later sitting");
        assertFalse(FlowMath.isArmedAt(stamps, "amnesty", 500_000L + ttl, ttl), "the render stops calling a stale arm armed");
        assertFalse(FlowMath.armClickAt(stamps, "amnesty", 500_000L + ttl, ttl),
                "a stale arm's second click RE-ARMS — it never executes (NEW-2)");
        assertTrue(FlowMath.armClickAt(stamps, "amnesty", 500_000L + ttl + 1, ttl),
                "the re-armed click is fresh, so the next click fires");
        assertFalse(FlowMath.armClickAt(stamps, "pardon:C-1", 700_000L, ttl), "keys stay independent under the timed arm");
    }

    @Test
    void reviewButtonsRenderOnlyWhenTheManagerWouldAct() {
        assertTrue(FlowMath.reviewRenderable(true, true, true),
                "authority + awaiting review + constitutional power: the buttons render");
        assertFalse(FlowMath.reviewRenderable(true, true, false),
                "no court-review power in the constitution — the manager refuses, so the buttons must not render (NEW-3)");
        assertFalse(FlowMath.reviewRenderable(true, false, true), "a case not awaiting review shows no review buttons");
        assertFalse(FlowMath.reviewRenderable(false, true, true), "a non-authority never sees the buttons");
        assertFalse(FlowMath.reviewRenderable(false, false, false));
    }

    @Test
    void backLeadsToTheParentPanel() {
        assertEquals("case:C-9", FlowMath.parentAction("SENTENCE", "C-9"), "Sentence backs to its Case, not the hub");
        assertEquals("nav:DOCKET", FlowMath.parentAction("CASE", "C-9"), "a Case backs to the Docket");
        assertEquals("facility:F-3", FlowMath.parentAction("CUSTODY", "F-3"), "Custody backs to its Facility");
        assertEquals("nav:PRISONS", FlowMath.parentAction("CUSTODY", ""), "transit custody backs to Prisons");
        assertEquals("nav:RECORDS", FlowMath.parentAction("RAPSHEET", ""));
        assertEquals("nav:WARRANTS", FlowMath.parentAction("OFFENSE", "O-1"));
        assertEquals("nav:PRISONS", FlowMath.parentAction("FACILITY", "F-3"));
        assertEquals("nav:HUB", FlowMath.parentAction("LAW", ""), "hub children keep the hub");
        assertEquals("nav:HUB", FlowMath.parentAction(null, null));
    }
}
