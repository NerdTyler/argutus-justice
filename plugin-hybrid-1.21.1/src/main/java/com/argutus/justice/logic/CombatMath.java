package com.argutus.justice.logic;

import java.util.Collection;
import java.util.Locale;
import java.util.Set;

/**
 * Trial-by-combat logic (ArgutusJustice SPEC §J14, rulings R42–R47).
 * Pure logic, sibling to JusticeMath / LawMath / PrisonMath: this class
 * owns the §J14.2 government matrix, the §J14.3 eligibility gates, the
 * §J14.4 consent rules, the §J14.6 outcome table, the §J14.7 refusal
 * law, the §J14.8 cooldown, the §J14.9 Director NEVER list and judging
 * precedence, and the §J14.10 yield rule. The §J14.12 inventory names
 * five functions — trialByCombatAllowed, demandTimely,
 * demandCooldownOk, refusalLawful, unansweredDemand — all here, and
 * JusticeMath carries delegating one-liners so the inventory also
 * reads from the §J11 home of trialByCombatAcquits (extended, never
 * replaced).
 *
 * Article states are the §J2 three: ENABLED / RESTRICTED / DISABLED.
 * A faction whose code has never set the article reads its
 * government's DEFAULT (defaultArticleState).
 */
public final class CombatMath {
    private CombatMath() {}

    private static String norm(String s) { return s == null ? "" : s.trim().toLowerCase(Locale.ROOT); }
    private static String up(String s) { return s == null ? "" : s.trim().toUpperCase(Locale.ROOT); }

    // ------------------------------------------------------------ the government matrix (§J14.2)

    /** A government's constitutional posture toward the ordeal. */
    public enum Position { EMBRACED, PERMITTED, RESTRICTED, BANNED_CRIMINAL_CIVIL_LIMB, BANNED_TOTAL }

    public static Position matrixPosition(String governmentId) {
        return switch (norm(governmentId)) {
            case "theocracy", "warband" -> Position.EMBRACED;
            case "fascist", "junta", "monarchy", "feudal" -> Position.PERMITTED;
            case "oligarchy", "collective", "anarchist" -> Position.RESTRICTED;
            case "republic" -> Position.BANNED_CRIMINAL_CIVIL_LIMB; // R42: jury trial is an eternity clause
            case "technocracy" -> Position.BANNED_TOTAL;             // R47: no duels at all, not enable-able
            default -> Position.RESTRICTED; // an unknown constitution restricts rather than permits blood
        };
    }

    /**
     * The article state a government reads when its code has never set
     * one (§J14.2 "Default" column). Warband is constitutional — the
     * article is ENABLED and cannot be banned short of ceasing to be a
     * Warband (articleStateLocked reads that). Republic's criminal
     * article is DISABLED by the eternity clause; its civil limb is a
     * separate gate (civilCombatAllowed). Technocracy is DISABLED and
     * locked. Collective defaults OFF but is enable-able.
     */
    public static String defaultArticleState(String governmentId) {
        return switch (norm(governmentId)) {
            case "theocracy", "warband", "fascist", "junta", "monarchy", "feudal", "oligarchy", "anarchist" -> "ENABLED";
            case "collective" -> "DISABLED";
            case "republic", "technocracy" -> "DISABLED";
            default -> "DISABLED";
        };
    }

    /** True when the constitution fixes the article state and the law editor may not move it. */
    public static boolean articleStateLocked(String governmentId) {
        String g = norm(governmentId);
        return g.equals("warband") || g.equals("technocracy") || g.equals("republic");
    }

    /** The state in force: an explicit code state wins unless the constitution locks it. */
    public static String effectiveArticleState(String governmentId, String articleState) {
        if (articleStateLocked(governmentId)) return defaultArticleState(governmentId);
        String s = up(articleState);
        if (s.equals("ENABLED") || s.equals("RESTRICTED") || s.equals("DISABLED")) return s;
        return defaultArticleState(governmentId);
    }

    // ------------------------------------------------------------ eligibility (§J14.3, §J14.12)

    /**
     * THE §J14.12 constitutional gate: may an accused in this case
     * stake it on a bout? MINOR is never worth blood. EMBRACED and
     * PERMITTED governments allow MODERATE/SERIOUS/CAPITAL wherever
     * the article is on (ENABLED, or RESTRICTED read as the
     * government's own restriction limb). RESTRICTED governments
     * allow MODERATE always (their limb), SERIOUS/CAPITAL only under
     * the article's ENABLED state — under RESTRICTED the extra gates
     * (Oligarchy bond, Collective vote, Anarchist consent) are
     * enforced by the bout machinery, and CAPITAL follows the same
     * restriction (§J14.3). A forbidding state faith closes the gate
     * for every government (§J14.1). Republic (criminal) and
     * Technocracy never pass.
     */
    public static boolean trialByCombatAllowed(String governmentId, String articleState,
                                               JusticeMath.Severity offenseBand, boolean faithForbids) {
        if (faithForbids) return false;
        if (offenseBand == null || offenseBand == JusticeMath.Severity.MINOR) return false;
        Position pos = matrixPosition(governmentId);
        if (pos == Position.BANNED_TOTAL || pos == Position.BANNED_CRIMINAL_CIVIL_LIMB) return false;
        String state = effectiveArticleState(governmentId, articleState);
        if (state.equals("DISABLED")) return false;
        if (pos == Position.RESTRICTED) {
            // The restriction limb: MODERATE runs wherever the article is on at all;
            // SERIOUS/CAPITAL need the article fully ENABLED (plus their per-government
            // extra gate — bond / assembly vote / consent — in the bout machinery).
            if (offenseBand == JusticeMath.Severity.MODERATE) return true;
            return state.equals("ENABLED");
        }
        return true; // EMBRACED / PERMITTED with the article on
    }

    /**
     * R43 — sedition (the state-security offense): NO tribunal refusal
     * exception exists, but the demand itself lies ONLY where the
     * sealed sentence is DEATH. A lesser sedition conviction carries
     * no ordeal at all.
     */
    public static boolean seditionDemandAllowed(String offenseId, boolean sealedSentenceIsDeath) {
        return norm(offenseId).equals("sedition") ? sealedSentenceIsDeath : true;
    }

    /** State-security capital posture: a sedition case whose sealed sentence is death (§J14.6 exception). */
    public static boolean stateSecurityCapital(String offenseId, boolean sealedSentenceIsDeath) {
        return norm(offenseId).equals("sedition") && sealedSentenceIsDeath;
    }

    /** Honor classes (config subset; default assault + oath-breaking) — the only classes an ACCUSER may demand in. */
    public static boolean honorOffense(String offenseId, Collection<String> honorClasses) {
        if (honorClasses == null) return false;
        String id = norm(offenseId);
        for (String h : honorClasses) if (id.equals(norm(h))) return true;
        return false;
    }

    /** Accuser demands live only in honor classes and only in Theocracy / Fascist / Junta / Warband codes (§J14.3). */
    public static boolean accuserDemandAllowed(String governmentId, String offenseId, Collection<String> honorClasses) {
        if (!honorOffense(offenseId, honorClasses)) return false;
        String g = norm(governmentId);
        return g.equals("theocracy") || g.equals("fascist") || g.equals("junta") || g.equals("warband");
    }

    /** §J14.12: a demand is timely at docketing or at the hearing — before any verdict exists. */
    public static boolean demandTimely(String caseStage) {
        String s = up(caseStage);
        return s.equals("OPEN") || s.equals("AWAITING_HUMAN");
    }

    /** §J14.12 / §J14.8: after LOSING a bout the accused waits out the cooldown; winning carries none. */
    public static boolean demandCooldownOk(long lastLostBoutAtMillis, long nowMillis, int cooldownDays) {
        if (lastLostBoutAtMillis <= 0) return true;
        long wait = Math.max(0, cooldownDays) * 86_400_000L;
        return nowMillis - lastLostBoutAtMillis >= wait;
    }

    // ------------------------------------------------------------ the civil limb (R42 / R47)

    /**
     * Civil combat as binding arbitration. Republic (R42): IN only
     * with BOTH parties' consent AND only where the constitution does
     * not forbid the ordeal entirely — the eternity clause protects
     * criminal jury trial and does not by itself bar consented civil
     * arbitration. Technocracy (R47): NO duels at all — the limb does
     * not exist and is not enable-able. Anarchist: consented
     * arbitration inside the restorative circle (all parties consent).
     * Everywhere else the criminal article's state governs civil use.
     */
    public static boolean civilCombatAllowed(String governmentId, String articleState,
                                             boolean constitutionForbidsCombat, boolean faithForbids,
                                             boolean partyAConsent, boolean partyBConsent) {
        if (faithForbids) return false;
        if (!partyAConsent || !partyBConsent) return false; // consent is the limb's foundation everywhere
        String g = norm(governmentId);
        if (g.equals("technocracy")) return false;         // R47 — total ban, no exception
        if (constitutionForbidsCombat) return false;       // R42 gate (b)
        if (g.equals("republic")) return true;              // R42 gate (a) already read above
        if (g.equals("anarchist")) return true;             // consent limb (§J14.2)
        return !effectiveArticleState(governmentId, articleState).equals("DISABLED");
    }

    /** Republic civil parties and Anarchist circle parties fight PERSONALLY — no champions (§J14.2). */
    public static boolean civilPartiesFightPersonally(String governmentId) {
        String g = norm(governmentId);
        return g.equals("republic") || g.equals("anarchist");
    }

    // ------------------------------------------------------------ faith overlay (§J14.1)

    /**
     * A state faith FORBIDS the ordeal when its tenet set carries a
     * sanctity-of-life / nonviolence doctrine — UNLESS it carries an
     * Undeath tenet: an Undeath faith NEVER forbids (death is its
     * sacrament). War/Warlike tenets bless; they never forbid.
     */
    public static boolean faithForbidsCombat(Collection<String> tenets,
                                             Collection<String> forbiddingTenets,
                                             Collection<String> neverForbidsTenets) {
        if (tenets == null || tenets.isEmpty()) return false;
        if (neverForbidsTenets != null)
            for (String t : tenets) if (containsNorm(neverForbidsTenets, t)) return false;
        if (forbiddingTenets == null) return false;
        for (String t : tenets) if (containsNorm(forbiddingTenets, t)) return true;
        return false;
    }

    private static boolean containsNorm(Collection<String> set, String value) {
        String v = norm(value);
        for (String s : set) if (v.equals(norm(s))) return true;
        return false;
    }

    // ------------------------------------------------------------ champions & consent (§J14.4)

    /**
     * CONSENT IS ABSOLUTE AND RECORDED — and per-bout. A consent
     * covers a bout only when it was recorded FOR that bout; a
     * CAPITAL bout additionally requires capital-aware consent
     * (R44): a standing champion's blanket consent NEVER covers a
     * death bout, so standingConsent is honoured only for
     * non-capital bouts.
     */
    public static boolean consentCovers(String consentBoutId, String boutId,
                                        boolean capitalAware, boolean standingConsent, boolean capitalBout) {
        if (capitalBout) return capitalAware && boutId != null && boutId.equals(consentBoutId);
        if (standingConsent) return true; // blanket consent covers ordinary bouts only — read above
        return boutId != null && boutId.equals(consentBoutId);
    }

    /** Kin never fight kin (NPCs §28 family loyalty): the referee's pairing check. Pairs are "keyA|keyB", order-free. */
    public static boolean kinPairingOk(String fighterAKey, String fighterBKey, Set<String> kinPairs) {
        if (fighterAKey == null || fighterBKey == null || kinPairs == null) return true;
        if (fighterAKey.equals(fighterBKey)) return true; // same person is a different problem, not kinship
        String ab = fighterAKey + "|" + fighterBKey;
        String ba = fighterBKey + "|" + fighterAKey;
        for (String pair : kinPairs) if (ab.equals(pair) || ba.equals(pair)) return false;
        return true;
    }

    /**
     * R46 — mercenary champions: a §29 band's blade may champion ONE
     * side of a bout. The contract-loyal invariant binds: a band
     * under contract to one side fields no champion for the other.
     */
    public static boolean mercenaryOneSideOk(String band, String accusedSideBand, String courtSideBand) {
        if (band == null || band.isBlank()) return true;
        String b = norm(band);
        boolean forAccused = b.equals(norm(accusedSideBand));
        boolean forCourt = b.equals(norm(courtSideBand));
        return !(forAccused && forCourt);
    }

    /** Oligarchy's restriction: SERIOUS/CAPITAL demands post a combat bond (§J14.2). */
    public static boolean combatBondRequired(String governmentId, JusticeMath.Severity band) {
        return norm(governmentId).equals("oligarchy")
                && (band == JusticeMath.Severity.SERIOUS || band == JusticeMath.Severity.CAPITAL);
    }

    /** Collective: the people's court votes to permit EACH demand (§J14.2). */
    public static boolean assemblyVoteRequired(String governmentId) {
        return norm(governmentId).equals("collective");
    }

    // ------------------------------------------------------------ refusal (§J14.7)

    /**
     * The lawful refusal grounds — the complete list. Anything else
     * is an UNLAWFUL REFUSAL. There is NO sedition ground (R43 struck
     * it): a Fascist tribunal answers a capital sedition demand like
     * any other, on §J14.6's commutation terms.
     *
     * This list is the SINGLE source for every surface (INTERFACE
     * LAW): the GUI refusal buttons, the text tab-completion and the
     * refusal usage line all read it, so no leg can offer a narrower
     * set than the law recognises (parity fix 1.1.2, audit V6).
     */
    public static final java.util.List<String> LAWFUL_REFUSAL_GROUNDS = java.util.List.of(
            "INELIGIBLE_BAND", "INELIGIBLE_CLASS", "SERIAL_DEMAND", "FORBIDDING_FAITH",
            "ASSEMBLY_VOTE", "CONSENT_LIMB_FAILED", "ARTICLE_BANNED", "CONSTITUTION");

    public static boolean refusalLawful(String grounds) {
        return LAWFUL_REFUSAL_GROUNDS.contains(up(grounds));
    }

    /** Unlawful refusal costs legitimacy through the Crown ledger — DOUBLED for Fascist codes (§J14.7). */
    public static int refusalCostMultiplier(String governmentId) {
        return norm(governmentId).equals("fascist") ? 2 : 1;
    }

    /** §J14.12: the court's answer window — past it with no champion fielded, the demand is UNANSWERED. */
    public static boolean unansweredDemand(long answerByMillis, long nowMillis) {
        return answerByMillis > 0 && nowMillis > answerByMillis;
    }

    // ------------------------------------------------------------ outcomes (§J14.6)

    /** What a finished bout does to the case. */
    public enum Outcome { ACQUIT, COMMUTE_TO_LIFE, EXECUTE_SEALED, RETURN_TO_EVIDENCE, COURT_FORFEIT_ACQUIT }

    /**
     * The outcome table. A win acquits — EXCEPT the R43
     * state-security capital case (sedition, sealed death), where a
     * win COMMUTES death to LIFE IMPRISONMENT, never acquittal. A
     * loss executes the sealed sentence exactly as recorded (no
     * doubling, ever). A draw returns the case to the evidence track;
     * an accused-side forfeit waives the demand the same way; a
     * court-side failure to appear ACQUITS (the court was asked and
     * did not come).
     */
    public static Outcome resolveOutcome(String boutResult, boolean stateSecurityCapital) {
        return switch (up(boutResult)) {
            case "ACCUSED_WIN" -> stateSecurityCapital ? Outcome.COMMUTE_TO_LIFE : Outcome.ACQUIT;
            case "ACCUSED_LOSS" -> Outcome.EXECUTE_SEALED;
            case "COURT_NO_SHOW" -> Outcome.COURT_FORFEIT_ACQUIT;
            default -> Outcome.RETURN_TO_EVIDENCE; // DRAW, ACCUSED_NO_SHOW, anything unreadable
        };
    }

    // ------------------------------------------------------------ the yield rule (§J14.10, R44)

    /**
     * Reading B (the shipped default, confirmed by R44): the §T5
     * yield rule holds in MODERATE/SERIOUS; in CAPITAL classes only
     * the bout is fought TO THE DEATH — citizens CAN die, under
     * fresh capital-aware consent. Reading A (config off) is
     * yield-always.
     */
    public static boolean deathBout(JusticeMath.Severity band, boolean capitalDeathBouts) {
        return capitalDeathBouts && band == JusticeMath.Severity.CAPITAL;
    }

    // ------------------------------------------------------------ judging & the Director (§J14.9, R45)

    /** The precedence, stated once: human authority → NPC citizen judge → Director fallback. */
    public static String judgingPrecedence(boolean humanAuthorityPresent, boolean npcJudgePresent) {
        if (humanAuthorityPresent) return "HUMAN";
        if (npcJudgePresent) return "NPC_JUDGE";
        return "DIRECTOR";
    }

    /** An NPC citizen judge is a PERSON of the faction: his verdict carries NO machine-sentenced flag (R45). */
    public static boolean machineSentencedFlag(String presidedBy) {
        return up(presidedBy).equals("DIRECTOR");
    }

    /** The Director may SCHEDULE a bout a citizen or human demanded — administration only (R45). */
    public static boolean directorMayScheduleCombat(String demandOrigin) {
        String o = up(demandOrigin);
        return o.equals("CITIZEN") || o.equals("HUMAN");
    }

    /** NEVER list: the Director never originates a demand... */
    public static boolean directorMayOriginateCombat() { return false; }

    /** ...never judges one... */
    public static boolean directorMayJudgeCombat() { return false; }

    /** ...and never consents for a champion or answers a demand on the court's behalf. */
    public static boolean directorMayConsentForChampion() { return false; }

    /**
     * NEVER list #3: a Director may not SENTENCE a case in which a
     * lawful combat demand is pending — the timely demand SUSPENDS
     * machine sentencing (the docket stays AWAITING HUMAN AUTHORITY)
     * until the demand is withdrawn or the accused himself fails to
     * appear (the §J14.6 accused-side forfeit).
     */
    public static boolean directorMaySentenceWithDemand(boolean demandPending, boolean demandWithdrawn,
                                                        boolean accusedFailedToAppear) {
        if (!demandPending) return true;
        return demandWithdrawn || accusedFailedToAppear;
    }
}
