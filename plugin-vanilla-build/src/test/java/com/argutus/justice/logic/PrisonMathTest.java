package com.argutus.justice.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import com.argutus.justice.logic.PrisonMath.Facility;
/** Prison system math (SPEC §28.4 addendum). */
class PrisonMathTest {
    @Test void capacitiesAndSecurity() {
        assertEquals(4, PrisonMath.capacity(Facility.JAIL));
        assertEquals(8, PrisonMath.capacity(Facility.STOCKADE));
        assertEquals(16, PrisonMath.capacity(Facility.PRISON));
        assertTrue(PrisonMath.securityFactor(Facility.PRISON) < PrisonMath.securityFactor(Facility.JAIL));
        assertTrue(PrisonMath.securityFactor(Facility.STOCKADE) > PrisonMath.securityFactor(Facility.JAIL));
    }
    @Test void anarchistCannotBuildPrisons() {
        assertFalse(PrisonMath.facilityAllowed("anarchist", Facility.PRISON));
        assertFalse(PrisonMath.facilityAllowed("anarchist", Facility.STOCKADE));
        assertTrue(PrisonMath.facilityAllowed("anarchist", Facility.JAIL));
        assertTrue(PrisonMath.facilityAllowed("republic", Facility.PRISON));
        assertEquals(1, PrisonMath.maxHoldDays("anarchist", Facility.JAIL));
    }
    @Test void staffingHelps() {
        assertTrue(PrisonMath.staffingFactor(4, 4) < PrisonMath.staffingFactor(0, 4));
        assertEquals(1.0, PrisonMath.staffingFactor(0, 0), 0.001);
    }
    @Test void republicDueProcessGate() {
        assertFalse(PrisonMath.sentenceAllowed("republic", false, false)); // no record = no sentence
        assertTrue(PrisonMath.sentenceAllowed("republic", true, false));
        assertTrue(PrisonMath.sentenceAllowed("republic", false, true));   // POW holding is war law
        assertTrue(PrisonMath.sentenceAllowed("fascist", false, false));
    }
    @Test void politicalOffenseGates() {
        assertTrue(PrisonMath.politicalOffenseAllowed("theocracy", "heresy"));
        assertFalse(PrisonMath.politicalOffenseAllowed("republic", "heresy"));
        assertTrue(PrisonMath.politicalOffenseAllowed("junta", "sedition"));
        assertFalse(PrisonMath.politicalOffenseAllowed("monarchy", "sedition"));
        assertTrue(PrisonMath.politicalOffenseAllowed("republic", "theft"));
    }
    @Test void playerTermsCountOfflineTime() {
        long t0 = 1_000_000L;
        long release = PrisonMath.playerReleaseAt(t0, 30);
        assertEquals(t0 + 30 * 60_000L, release);
        assertFalse(PrisonMath.playerTermServed(t0 + 29 * 60_000L, release));
        assertTrue(PrisonMath.playerTermServed(release, release)); // offline time counted: wall clock only
    }
    @Test void goodBehaviorShortens() {
        assertEquals(10.0, PrisonMath.termRemaining(20, 10, false, 0.25), 0.001);
        assertEquals(7.5, PrisonMath.termRemaining(20, 10, true, 0.25), 0.001);
        assertEquals(0.0, PrisonMath.termRemaining(5, 10, true, 0.5), 0.001);
    }
    @Test void escapeProjectMath() {
        double staffed = PrisonMath.escapeProgressPerDay("tunnel", Facility.PRISON, 0.6, 0, true, false);
        double stockade = PrisonMath.escapeProgressPerDay("tunnel", Facility.STOCKADE, 1.2, 0, true, false);
        assertTrue(staffed < stockade); // prison + staff is slower to dig out of
        double alert = PrisonMath.escapeProgressPerDay("tunnel", Facility.PRISON, 0.6, 10, true, false);
        assertTrue(alert < staffed); // alertness compounds
        assertTrue(PrisonMath.escapeProgressPerDay("walkout", Facility.JAIL, 1.0, 0, false, true)
                > PrisonMath.escapeProgressPerDay("walkout", Facility.JAIL, 1.0, 0, false, false));
        assertTrue(PrisonMath.discoveryChance(Facility.PRISON, 0.6, 5, false)
                > PrisonMath.discoveryChance(Facility.PRISON, 0.6, 0, false));
        assertTrue(PrisonMath.discoveryChance(Facility.PRISON, 0.6, 0, true)
                < PrisonMath.discoveryChance(Facility.PRISON, 0.6, 0, false)); // riot cover
    }
    @Test void commutationCurveAndGates() {
        assertEquals(100.0, PrisonMath.commutationPrice(1, 100, 0.1), 0.001);
        assertTrue(PrisonMath.commutationPrice(5, 100, 0.1) > 500); // escalates
        assertFalse(PrisonMath.commutationAllowed("republic", true));  // serious terms NOT purchasable
        assertTrue(PrisonMath.commutationAllowed("republic", false));
        assertFalse(PrisonMath.commutationAllowed("collective", true));
        assertTrue(PrisonMath.commutationAllowed("warband", true));    // weregild honored absolutely
        assertTrue(PrisonMath.commutationAllowed("oligarchy", true));
        assertEquals(0.75, PrisonMath.commutationPriceFactor("oligarchy"), 0.001);
    }
    @Test void briberyFollowsPayDiscipline() {
        // A well-paid, satisfied, loyal guard in a feared regime almost never bends.
        assertFalse(PrisonMath.bribeAccepted(25, 25, 1.0, true, "fascist", 0.5));
        // An unpaid guard (wage satisfaction 0) with a fat bribe usually bends.
        assertTrue(PrisonMath.bribeAccepted(200, 25, 0.0, false, "republic", 0.5));
        // Same bribe, worse roll discipline check: probability bounded
        assertFalse(PrisonMath.bribeAccepted(200, 25, 0.0, false, "republic", 0.99));
    }
    @Test void ransomValueModel() {
        assertEquals(150.0, PrisonMath.ransomValue("private", 0, false, 150), 0.001);
        assertTrue(PrisonMath.ransomValue("general", 0, false, 150) > PrisonMath.ransomValue("captain", 0, false, 150));
        assertTrue(PrisonMath.ransomValue("private", 200, false, 150) > 150); // skills add value
    }
    @Test void riotPressureAccumulates() {
        double p = PrisonMath.riotPressure(0, 6, Facility.JAIL, false, 3, false); // overcrowded + starved
        assertTrue(p > 0.3);
        double relieved = PrisonMath.riotPressure(p, 4, Facility.JAIL, true, 0, true);
        assertTrue(relieved < p);
        assertFalse(PrisonMath.riotOccurs(0.3, 0.0)); // below threshold never riots
        assertTrue(PrisonMath.riotOccurs(1.5, 0.1));
    }
    @Test void oathBreakLedger() {
        assertEquals(1, PrisonMath.oathBreakInfamy());
        assertEquals(1.0, PrisonMath.petitionCredibility(0), 0.001);
        assertEquals(0.5, PrisonMath.petitionCredibility(2), 0.001);
        assertEquals(0.25, PrisonMath.petitionCredibility(10), 0.001); // floor
    }
}
