package com.argutus.justice.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import com.argutus.justice.logic.CombatMath.Outcome;
import com.argutus.justice.logic.CombatMath.Position;
import com.argutus.justice.logic.JusticeMath.Severity;

import java.util.List;
import java.util.Set;

/** Trial by combat (ArgutusJustice SPEC §J14, rulings R42–R47): the matrix, the wager gates, consent, refusal, the Director line. */
class CombatMathTest {

    // ------------------------------------------------------------ §J14.2 the government matrix

    @Test void matrixPositions() {
        assertEquals(Position.EMBRACED, CombatMath.matrixPosition("theocracy"));
        assertEquals(Position.EMBRACED, CombatMath.matrixPosition("warband"));
        assertEquals(Position.PERMITTED, CombatMath.matrixPosition("fascist"));
        assertEquals(Position.PERMITTED, CombatMath.matrixPosition("junta"));
        assertEquals(Position.PERMITTED, CombatMath.matrixPosition("monarchy"));
        assertEquals(Position.PERMITTED, CombatMath.matrixPosition("feudal"));
        assertEquals(Position.RESTRICTED, CombatMath.matrixPosition("oligarchy"));
        assertEquals(Position.RESTRICTED, CombatMath.matrixPosition("collective"));
        assertEquals(Position.RESTRICTED, CombatMath.matrixPosition("anarchist"));
        assertEquals(Position.BANNED_CRIMINAL_CIVIL_LIMB, CombatMath.matrixPosition("republic"));
        assertEquals(Position.BANNED_TOTAL, CombatMath.matrixPosition("technocracy"));
    }

    @Test void embracedAndPermittedGovernmentsAllowTheOrdeal() {
        for (String gov : List.of("theocracy", "warband", "fascist", "junta", "monarchy", "feudal")) {
            assertTrue(CombatMath.trialByCombatAllowed(gov, "", Severity.MODERATE, false), gov);
            assertTrue(CombatMath.trialByCombatAllowed(gov, "", Severity.SERIOUS, false), gov);
            assertTrue(CombatMath.trialByCombatAllowed(gov, "", Severity.CAPITAL, false), gov + " — the classic form");
            assertFalse(CombatMath.trialByCombatAllowed(gov, "", Severity.MINOR, false), gov + " — MINOR is never worth blood");
            if (!gov.equals("warband")) // a Warband's article is constitutional — DISABLED cannot be written into it (lock test below)
                assertFalse(CombatMath.trialByCombatAllowed(gov, "DISABLED", Severity.SERIOUS, false), gov + " — a repealed article gives nothing");
        }
    }

    @Test void warbandAndTechnocracyAndRepublicArticlesAreLocked() {
        assertTrue(CombatMath.articleStateLocked("warband"));
        assertTrue(CombatMath.articleStateLocked("technocracy"));
        assertTrue(CombatMath.articleStateLocked("republic"));
        assertFalse(CombatMath.articleStateLocked("monarchy"));
        // A Warband cannot ban its own court, whatever the code field says.
        assertEquals("ENABLED", CombatMath.effectiveArticleState("warband", "DISABLED"));
        assertTrue(CombatMath.trialByCombatAllowed("warband", "DISABLED", Severity.CAPITAL, false));
        // A Technocracy cannot enable what does not exist (R47).
        assertEquals("DISABLED", CombatMath.effectiveArticleState("technocracy", "ENABLED"));
    }

    @Test void technocracyGetsNoDuelsAtAll() {
        assertFalse(CombatMath.trialByCombatAllowed("technocracy", "ENABLED", Severity.CAPITAL, false));
        assertFalse(CombatMath.trialByCombatAllowed("technocracy", "", Severity.MODERATE, false));
        // R47: no civil limb either — not enable-able, no exception.
        assertFalse(CombatMath.civilCombatAllowed("technocracy", "ENABLED", false, false, true, true));
    }

    @Test void republicCriminalBannedByEternityClause() {
        assertFalse(CombatMath.trialByCombatAllowed("republic", "ENABLED", Severity.MODERATE, false));
        assertFalse(CombatMath.trialByCombatAllowed("republic", "", Severity.CAPITAL, false));
    }

    @Test void restrictedGovernmentsFollowTheRestriction() {
        // MODERATE runs on the restricted limb wherever the article is on at all.
        assertTrue(CombatMath.trialByCombatAllowed("oligarchy", "RESTRICTED", Severity.MODERATE, false));
        assertTrue(CombatMath.trialByCombatAllowed("collective", "ENABLED", Severity.MODERATE, false));
        assertTrue(CombatMath.trialByCombatAllowed("anarchist", "", Severity.MODERATE, false));
        // SERIOUS/CAPITAL need the article fully ENABLED (plus bond / vote / consent gates in the machinery).
        assertFalse(CombatMath.trialByCombatAllowed("oligarchy", "RESTRICTED", Severity.SERIOUS, false));
        assertFalse(CombatMath.trialByCombatAllowed("oligarchy", "RESTRICTED", Severity.CAPITAL, false));
        assertTrue(CombatMath.trialByCombatAllowed("oligarchy", "ENABLED", Severity.CAPITAL, false));
        // Collective defaults OFF but is enable-able.
        assertEquals("DISABLED", CombatMath.defaultArticleState("collective"));
        assertFalse(CombatMath.trialByCombatAllowed("collective", "", Severity.MODERATE, false));
        assertTrue(CombatMath.trialByCombatAllowed("collective", "ENABLED", Severity.MODERATE, false));
    }

    @Test void oligarchyBondAndCollectiveVoteGates() {
        assertTrue(CombatMath.combatBondRequired("oligarchy", Severity.SERIOUS));
        assertTrue(CombatMath.combatBondRequired("oligarchy", Severity.CAPITAL));
        assertFalse(CombatMath.combatBondRequired("oligarchy", Severity.MODERATE));
        assertFalse(CombatMath.combatBondRequired("monarchy", Severity.CAPITAL));
        assertTrue(CombatMath.assemblyVoteRequired("collective"));
        assertFalse(CombatMath.assemblyVoteRequired("oligarchy"));
    }

    // ------------------------------------------------------------ R42 the Republic civil limb

    @Test void republicCivilLimbNeedsBothGates() {
        // Both parties consent + constitution silent -> IN.
        assertTrue(CombatMath.civilCombatAllowed("republic", "", false, false, true, true));
        // Gate (a): one party's consent missing closes it.
        assertFalse(CombatMath.civilCombatAllowed("republic", "", false, false, true, false));
        assertFalse(CombatMath.civilCombatAllowed("republic", "", false, false, false, true));
        // Gate (b): a constitution that forbids the ordeal entirely closes it.
        assertFalse(CombatMath.civilCombatAllowed("republic", "", true, false, true, true));
        // Republic civil parties fight personally.
        assertTrue(CombatMath.civilPartiesFightPersonally("republic"));
        assertTrue(CombatMath.civilPartiesFightPersonally("anarchist"));
        assertFalse(CombatMath.civilPartiesFightPersonally("monarchy"));
    }

    @Test void anarchistCivilLimbIsConsentOnly() {
        assertTrue(CombatMath.civilCombatAllowed("anarchist", "", false, false, true, true));
        assertFalse(CombatMath.civilCombatAllowed("anarchist", "", false, false, true, false));
    }

    // ------------------------------------------------------------ §J14.1 faith overlay

    @Test void faithOverlayForbidsBlessesAndUndeathNeverForbids() {
        List<String> forbidding = List.of("sanctity-of-life", "nonviolence");
        List<String> never = List.of("undeath");
        assertTrue(CombatMath.faithForbidsCombat(List.of("nonviolence", "charity"), forbidding, never));
        assertFalse(CombatMath.faithForbidsCombat(List.of("war"), forbidding, never));        // War tenets bless
        assertFalse(CombatMath.faithForbidsCombat(List.of("nonviolence", "undeath"), forbidding, never)); // Undeath NEVER forbids
        assertFalse(CombatMath.faithForbidsCombat(List.of(), forbidding, never));
        // A forbidding state faith closes the criminal gate for every government.
        assertFalse(CombatMath.trialByCombatAllowed("theocracy", "", Severity.SERIOUS, true));
        assertFalse(CombatMath.trialByCombatAllowed("warband", "", Severity.CAPITAL, true));
    }

    // ------------------------------------------------------------ §J14.3 eligibility

    @Test void demandTimingAndOneDemandShape() {
        assertTrue(CombatMath.demandTimely("OPEN"));
        assertTrue(CombatMath.demandTimely("AWAITING_HUMAN"));
        assertFalse(CombatMath.demandTimely("HUMAN_TRIED"));
        assertFalse(CombatMath.demandTimely("FINAL"));
        assertFalse(CombatMath.demandTimely("COMBAT_PENDING"));
        // The §J14.12 inventory also reads through JusticeMath (extended, not replaced).
        assertTrue(JusticeMath.demandTimely("OPEN"));
        assertEquals(CombatMath.trialByCombatAllowed("fascist", "", Severity.SERIOUS, false),
                JusticeMath.trialByCombatAllowed("fascist", "", Severity.SERIOUS, false));
    }

    @Test void accuserDemandsAreHonorClassAndGovernmentBound() {
        List<String> honor = List.of("assault", "oath-breaking");
        assertTrue(CombatMath.accuserDemandAllowed("theocracy", "assault", honor));
        assertTrue(CombatMath.accuserDemandAllowed("fascist", "oath-breaking", honor));
        assertTrue(CombatMath.accuserDemandAllowed("junta", "assault", honor));
        assertTrue(CombatMath.accuserDemandAllowed("warband", "assault", honor));
        assertFalse(CombatMath.accuserDemandAllowed("monarchy", "assault", honor));  // not an accuser-demand code
        assertFalse(CombatMath.accuserDemandAllowed("fascist", "theft", honor));     // not an honor class
        assertFalse(CombatMath.accuserDemandAllowed("collective", "assault", honor)); // no accuser demands
    }

    @Test void cooldownRunsFromLossesOnly() {
        long day = 86_400_000L;
        assertTrue(CombatMath.demandCooldownOk(0, 10 * day, 7));            // never lost
        assertFalse(CombatMath.demandCooldownOk(5 * day, 11 * day, 7));     // 6 days since the loss
        assertTrue(CombatMath.demandCooldownOk(5 * day, 12 * day, 7));      // exactly 7
        assertTrue(JusticeMath.demandCooldownOk(5 * day, 12 * day, 7));
    }

    // ------------------------------------------------------------ R43 sedition

    @Test void seditionDemandLiesOnlyAgainstDeath() {
        assertFalse(CombatMath.seditionDemandAllowed("sedition", false)); // lesser sentence: no ordeal at all
        assertTrue(CombatMath.seditionDemandAllowed("sedition", true));
        assertTrue(CombatMath.seditionDemandAllowed("theft", false));     // other offenses unaffected
        assertTrue(CombatMath.stateSecurityCapital("sedition", true));
        assertFalse(CombatMath.stateSecurityCapital("sedition", false));
        assertFalse(CombatMath.stateSecurityCapital("murder-of-civilian", true));
    }

    @Test void seditionWinCommutesNeverAcquits() {
        // R43: the god may spare the traitor's neck; he does not hand him back his freedom.
        assertEquals(Outcome.COMMUTE_TO_LIFE, CombatMath.resolveOutcome("ACCUSED_WIN", true));
        assertEquals(Outcome.ACQUIT, CombatMath.resolveOutcome("ACCUSED_WIN", false));
        assertEquals(Outcome.EXECUTE_SEALED, CombatMath.resolveOutcome("ACCUSED_LOSS", true));
        assertEquals(Outcome.EXECUTE_SEALED, CombatMath.resolveOutcome("ACCUSED_LOSS", false));
    }

    @Test void outcomeTableDrawsAndForfeits() {
        assertEquals(Outcome.RETURN_TO_EVIDENCE, CombatMath.resolveOutcome("DRAW", false));
        assertEquals(Outcome.RETURN_TO_EVIDENCE, CombatMath.resolveOutcome("ACCUSED_NO_SHOW", false));
        assertEquals(Outcome.COURT_FORFEIT_ACQUIT, CombatMath.resolveOutcome("COURT_NO_SHOW", false));
    }

    // ------------------------------------------------------------ §J14.7 refusal

    @Test void refusalLawfulGroundsAreTheCompleteList() {
        for (String g : List.of("INELIGIBLE_BAND", "INELIGIBLE_CLASS", "SERIAL_DEMAND", "FORBIDDING_FAITH",
                "ASSEMBLY_VOTE", "CONSENT_LIMB_FAILED", "ARTICLE_BANNED", "CONSTITUTION"))
            assertTrue(CombatMath.refusalLawful(g), g);
        // R43: there is NO sedition / state-security refusal ground.
        assertFalse(CombatMath.refusalLawful("SEDITION"));
        assertFalse(CombatMath.refusalLawful("STATE_SECURITY"));
        assertFalse(CombatMath.refusalLawful("TRIBUNAL_DISCRETION"));
        assertFalse(CombatMath.refusalLawful(""));
        assertFalse(CombatMath.refusalLawful(null));
        assertTrue(JusticeMath.refusalLawful("ASSEMBLY_VOTE"));
        // Fascist unlawful refusal costs double.
        assertEquals(2, CombatMath.refusalCostMultiplier("fascist"));
        assertEquals(1, CombatMath.refusalCostMultiplier("junta"));
    }

    @Test void unansweredDemandReadsTheWindow() {
        assertFalse(CombatMath.unansweredDemand(1000, 1000));
        assertTrue(CombatMath.unansweredDemand(1000, 1001));
        assertFalse(CombatMath.unansweredDemand(0, 99999)); // no window set, no lapse
        assertTrue(JusticeMath.unansweredDemand(1000, 1001));
    }

    // ------------------------------------------------------------ §J14.4 consent (R44 freshness)

    @Test void consentIsPerBoutAndCapitalAware() {
        // Ordinary bout: consent recorded for THIS bout covers it; another bout's does not.
        assertTrue(CombatMath.consentCovers("B-1", "B-1", false, false, false));
        assertFalse(CombatMath.consentCovers("B-1", "B-2", false, false, false));
        assertFalse(CombatMath.consentCovers("", "B-1", false, false, false));
        // Standing/blanket consent covers ordinary bouts...
        assertTrue(CombatMath.consentCovers("", "B-1", false, true, false));
        // ...but NEVER a death bout (R44): fresh capital-aware consent, per capital bout.
        assertFalse(CombatMath.consentCovers("", "B-1", false, true, true));
        assertFalse(CombatMath.consentCovers("B-1", "B-1", false, false, true)); // not capital-aware
        assertTrue(CombatMath.consentCovers("B-1", "B-1", true, false, true));   // fresh + capital-aware
        assertFalse(CombatMath.consentCovers("B-1", "B-2", true, false, true));  // fresh for the WRONG bout
    }

    @Test void kinNeverFightKin() {
        Set<String> kin = Set.of("npc:a|npc:b");
        assertFalse(CombatMath.kinPairingOk("npc:a", "npc:b", kin));
        assertFalse(CombatMath.kinPairingOk("npc:b", "npc:a", kin)); // order-free
        assertTrue(CombatMath.kinPairingOk("npc:a", "npc:c", kin));
        assertTrue(CombatMath.kinPairingOk("npc:a", "npc:b", Set.of()));
    }

    @Test void mercenaryChampionsOneSideOnly() {
        // R46: a band's blade may champion a party; the same band never stands on both sides.
        assertTrue(CombatMath.mercenaryOneSideOk("Iron Band", "Iron Band", ""));
        assertTrue(CombatMath.mercenaryOneSideOk("Iron Band", "", "Iron Band"));
        assertFalse(CombatMath.mercenaryOneSideOk("Iron Band", "Iron Band", "Iron Band"));
        assertTrue(CombatMath.mercenaryOneSideOk("Iron Band", "Iron Band", "Other Band"));
        assertTrue(CombatMath.mercenaryOneSideOk("", "Iron Band", "Iron Band")); // no band named, no bar
    }

    // ------------------------------------------------------------ §J14.10 the yield rule (R44)

    @Test void deathBoutsAreCapitalOnly() {
        assertTrue(CombatMath.deathBout(Severity.CAPITAL, true));
        assertFalse(CombatMath.deathBout(Severity.SERIOUS, true));
        assertFalse(CombatMath.deathBout(Severity.MODERATE, true));
        assertFalse(CombatMath.deathBout(Severity.CAPITAL, false)); // Reading A: yield-always
    }

    // ------------------------------------------------------------ §J14.9 the Director line + precedence (R45)

    @Test void judgingPrecedenceHumanThenNpcJudgeThenDirector() {
        assertEquals("HUMAN", CombatMath.judgingPrecedence(true, true));
        assertEquals("HUMAN", CombatMath.judgingPrecedence(true, false));
        assertEquals("NPC_JUDGE", CombatMath.judgingPrecedence(false, true));
        assertEquals("DIRECTOR", CombatMath.judgingPrecedence(false, false));
        // An NPC judge is a PERSON: no MACHINE-SENTENCED flag on his verdicts.
        assertFalse(CombatMath.machineSentencedFlag("NPC_JUDGE"));
        assertFalse(CombatMath.machineSentencedFlag("HUMAN"));
        assertTrue(CombatMath.machineSentencedFlag("DIRECTOR"));
    }

    @Test void directorNeverList() {
        assertFalse(CombatMath.directorMayOriginateCombat());
        assertFalse(CombatMath.directorMayJudgeCombat());
        assertFalse(CombatMath.directorMayConsentForChampion());
        // Scheduling is administration: citizen- and human-demanded bouts only.
        assertTrue(CombatMath.directorMayScheduleCombat("CITIZEN"));
        assertTrue(CombatMath.directorMayScheduleCombat("HUMAN"));
        assertFalse(CombatMath.directorMayScheduleCombat("DIRECTOR"));
        assertFalse(CombatMath.directorMayScheduleCombat(""));
    }

    @Test void pendingDemandSuspendsMachineSentencing() {
        assertFalse(CombatMath.directorMaySentenceWithDemand(true, false, false)); // suspended
        assertTrue(CombatMath.directorMaySentenceWithDemand(true, true, false));   // withdrawn: the machine may proceed
        assertTrue(CombatMath.directorMaySentenceWithDemand(true, false, true));   // accused failed to appear: forfeit path
        assertTrue(CombatMath.directorMaySentenceWithDemand(false, false, false)); // no demand, no suspension
    }

    /** Parity pin (1.1.2, audit V6): the grounds list every surface offers
     *  (GUI buttons, text completion, usage line) must be EXACTLY the set
     *  refusalLawful recognises — a surface offering a narrower set records
     *  lawful refusals as unlawful. */
    @Test void refusalGroundsListIsExactlyTheLawfulSet() {
        assertEquals(8, CombatMath.LAWFUL_REFUSAL_GROUNDS.size());
        for (String g : CombatMath.LAWFUL_REFUSAL_GROUNDS) {
            assertTrue(CombatMath.refusalLawful(g), g + " must be lawful");
            assertTrue(CombatMath.refusalLawful(g.toLowerCase()), g + " must be lawful in any case");
        }
        assertFalse(CombatMath.refusalLawful("NONE"));      // the old GUI "OTHER" trap
        assertFalse(CombatMath.refusalLawful("SEDITION"));  // R43: no sedition ground exists
        assertFalse(CombatMath.refusalLawful(""));
        assertFalse(CombatMath.refusalLawful(null));
    }
}
