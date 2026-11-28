package com.argutus.justice.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import com.argutus.justice.logic.JusticeMath.Severity;
/** Criminal-justice math (ArgutusJustice SPEC §J3–§J5). */
class JusticeMathTest {
    @Test void evidenceComposition() {
        assertEquals(0.0, JusticeMath.evidenceStrength(0, 0, 0), 0.001);
        assertEquals(45.0, JusticeMath.evidenceStrength(3, 0, 0), 0.001);       // witnesses cap
        assertEquals(75.0, JusticeMath.evidenceStrength(3, 1.0, 0), 0.001);     // + fresh traces
        assertEquals(100.0, JusticeMath.evidenceStrength(9, 1.0, 9), 0.001);    // everything caps at 100
        assertEquals(0.5, JusticeMath.traceFreshness(12, 12), 0.001);           // half-life
        assertEquals(0.25, JusticeMath.traceFreshness(24, 12), 0.001);
    }
    @Test void warrantThreshold() {
        assertTrue(JusticeMath.warrantIssuable(50, 50));
        assertFalse(JusticeMath.warrantIssuable(49.9, 50));
        double cold = JusticeMath.coldCaseProgress(40, true, 2);
        assertEquals(44.0, cold, 0.001); // investigator 3 + 2 patrols * 0.5
    }
    @Test void courtLeanByGovernment() {
        assertTrue(JusticeMath.convictionThreshold("fascist") < JusticeMath.convictionThreshold("republic"));
        assertTrue(JusticeMath.convicted("fascist", 45, "not-guilty"));
        assertFalse(JusticeMath.convicted("republic", 45, "not-guilty"));
        assertTrue(JusticeMath.convicted("republic", 45, "guilty")); // plea always convicts
        assertTrue(JusticeMath.wrongfulConviction(30, 50));
        assertFalse(JusticeMath.wrongfulConviction(60, 50));
    }
    @Test void juryMajorityWithPlayerJurors() {
        assertTrue(JusticeMath.juryConvicts(4, 7, 0, 0));   // 4/7 majority
        assertFalse(JusticeMath.juryConvicts(3, 7, 0, 0));  // 3/7 not
        assertFalse(JusticeMath.juryConvicts(3, 7, 1, 1));  // 4/8 is not a strict majority
        assertTrue(JusticeMath.juryConvicts(4, 7, 1, 2));   // 5/9 majority
    }
    @Test void trialByCombat() {
        assertTrue(JusticeMath.trialByCombatAcquits(true));
        assertFalse(JusticeMath.trialByCombatAcquits(false));
    }
    @Test void sentenceBandsAndPleaDiscount() {
        assertEquals(100.0, JusticeMath.sentenceBand(Severity.MINOR)[1], 0.001);
        assertEquals(30.0, JusticeMath.sentenceBand(Severity.CAPITAL)[3], 0.001);
        assertEquals(150.0, JusticeMath.discountedFine(200, "guilty", 0.25), 0.001);
        assertEquals(200.0, JusticeMath.discountedFine(200, "not-guilty", 0.25), 0.001);
    }
    @Test void constitutionalGates() {
        assertFalse(JusticeMath.imprisonmentAllowed("anarchist"));
        assertTrue(JusticeMath.imprisonmentAllowed("republic"));
        assertFalse(JusticeMath.statusOffenseEnabled("republic", "sedition")); // greyed out: rule of law
        assertFalse(JusticeMath.statusOffenseEnabled("republic", "heresy"));
        assertTrue(JusticeMath.statusOffenseEnabled("theocracy", "heresy"));
        assertFalse(JusticeMath.statusOffenseEnabled("monarchy", "heresy"));
        assertTrue(JusticeMath.statusOffenseEnabled("junta", "sedition"));
        assertTrue(JusticeMath.statusOffenseEnabled("republic", "theft")); // ordinary crimes always enablable
    }
    @Test void bountyAndRetroactivity() {
        assertEquals(200.0, JusticeMath.bountyPayout(200, true), 0.001);
        assertEquals(100.0, JusticeMath.bountyPayout(200, false), 0.001);
        assertFalse(JusticeMath.lawAppliesToOffense(2000, 1000)); // no retroactive crimes
        assertTrue(JusticeMath.lawAppliesToOffense(2000, 2000));
    }

    @Test void directorFallbackJurisdiction() {
        // Branch (a): no human authority at all -> Director may sentence immediately.
        assertTrue(JusticeMath.directorMaySentencePlayer(false, false, 0, 24));
        // Branch (b): authority exists, window (24h) not lapsed -> must wait.
        assertFalse(JusticeMath.directorMaySentencePlayer(true, false, 23.9, 24));
        assertTrue(JusticeMath.directorMaySentencePlayer(true, false, 24, 24));
        // A human took the case -> Director never sentences.
        assertFalse(JusticeMath.directorMaySentencePlayer(false, true, 100, 24));
        // Window floor: config cannot shorten below 12h.
        assertEquals(12.0, JusticeMath.effectiveFallbackWindowHours(2), 0.001);
        assertFalse(JusticeMath.directorMaySentencePlayer(true, false, 11.9, 2));
        assertTrue(JusticeMath.directorMaySentencePlayer(true, false, 12, 2));
    }
    @Test void machineTrialSafeguards() {
        // Higher evidence bar: 60 convicts before a Republic jury (threshold 65? no - 60 < 65 acquits there too);
        // use Fascist tribunal (40): human convicts at 45, machine (margin 15 -> 55) must acquit at 45.
        assertTrue(JusticeMath.convicted("fascist", 45, "not-guilty"));
        assertFalse(JusticeMath.machineConvicted("fascist", 45, 15));
        assertTrue(JusticeMath.machineConvicted("fascist", 55, 15));
        // Strict bands: machine caps at band midpoints.
        assertEquals(55.0, JusticeMath.machineFineCap(Severity.MINOR), 0.001);       // (10+100)/2
        assertEquals(0.5, JusticeMath.machineTermCapDays(Severity.MINOR), 0.001);    // (0+1)/2
        assertEquals(18.5, JusticeMath.machineTermCapDays(Severity.CAPITAL), 0.001); // (7+30)/2 — term only
        assertFalse(JusticeMath.machineMayImposeCapital());                          // never execution
    }

    @Test void autonomousOperationInvariants() {
        assertEquals(4, JusticeMath.guardsRequired(16, 4));   // PRISON ratio 1:4
        assertEquals(0, JusticeMath.guardsRequired(0, 4));
        assertTrue(JusticeMath.shouldOrderFood(10, 8, 2));    // 10 < 16 -> order before starvation
        assertFalse(JusticeMath.shouldOrderFood(16, 8, 2));
        assertTrue(JusticeMath.releaseDue(10, 10));
        assertFalse(JusticeMath.releaseDue(9, 10));
        assertEquals(30.0, JusticeMath.overholdingCompensation(13, 10, 10), 0.001); // operator pays for ITS offense
        assertFalse(JusticeMath.companyMaySentence());        // hard line: no private sentencing
    }
    @Test void privatePrisonConstitutionGates() {
        assertFalse(JusticeMath.privatePrisonAllowed("collective", false));
        assertTrue(JusticeMath.privatePrisonAllowed("republic", false));
        assertFalse(JusticeMath.privatePrisonAllowed("republic", true));  // ban article enabled
        assertTrue(JusticeMath.privatePrisonAllowed("oligarchy", false));
        assertEquals(1.15, JusticeMath.privateBidFactor("oligarchy"), 0.001);
        assertEquals(3, JusticeMath.inspectionIntervalDays("fascist", 7)); // commissar: doubled frequency
        assertEquals(7, JusticeMath.inspectionIntervalDays("republic", 7));
        assertEquals(0.5, JusticeMath.correctionsBidPenalty(5, 10), 0.001); // stained record floor
        assertEquals(0.87, JusticeMath.correctionsBidPenalty(1, 1), 0.001);
    }
}
