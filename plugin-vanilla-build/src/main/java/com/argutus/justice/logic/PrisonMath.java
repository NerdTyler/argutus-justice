package com.argutus.justice.logic;

/**
 * Prison system math (SPEC §J6 — custody, facilities, escapes;
 * §J13 — the daily prison loop; originally the §28.4 addendum,
 * Tyler 2026-11-27). One holding system, three facility tiers. Pure logic:
 * capacities, staffing security, escape projects, sentencing gates,
 * commutation, bribery, ransom value, riot pressure, term accrual.
 *
 * Government flavor is law here: a Republic cannot sentence without
 * a linked offense record; an Anarchist faction cannot run a prison;
 * buying your way out is gated by who governs you.
 */
public final class PrisonMath {
    private PrisonMath() {}

    public enum Facility { NONE, JAIL, STOCKADE, PRISON }

    private static String norm(String s) { return s == null ? "" : s.trim().toLowerCase(); }

    // ------------------------------------------------------------ facilities

    public static int capacity(Facility f) {
        return switch (f) { case NONE -> 0; case JAIL -> 4; case STOCKADE -> 8; case PRISON -> 16; };
    }

    /** Security multiplier on escape/discovery: bigger facilities with real staff are harder. */
    public static double securityFactor(Facility f) {
        return switch (f) { case NONE -> 1.4; case JAIL -> 1.0; case STOCKADE -> 1.2; case PRISON -> 0.7; };
    }

    /** Anarchists cannot build prisons (their flavor: resolve fast or let go). */
    public static boolean facilityAllowed(String governmentId, Facility f) {
        if (norm(governmentId).equals("anarchist")) return f == Facility.JAIL || f == Facility.NONE;
        return true;
    }

    /** Anarchist jail holds are capped at a day: then release, exile or ransom — never a term. */
    public static int maxHoldDays(String governmentId, Facility f) {
        if (norm(governmentId).equals("anarchist") && f == Facility.JAIL) return 1;
        return Integer.MAX_VALUE;
    }

    /** Staffing: guards per prisoner improves security (fewer escapes, more discoveries). */
    public static double staffingFactor(int guards, int prisoners) {
        if (prisoners <= 0) return 1.0;
        double ratio = guards / (double) prisoners;
        return Math.max(0.5, Math.min(1.5, 1.25 - ratio * 0.75));
    }

    // ------------------------------------------------------------ sentencing gates

    /**
     * Due-process gate: Republics (and only Republics, hard rule)
     * cannot enter a sentence without a linked offense record —
     * no record, no sentence, the GUI refuses.
     */
    public static boolean sentenceAllowed(String governmentId, boolean hasLinkedOffenseRecord, boolean isPow) {
        if (isPow) return true; // POW holding is war law, not criminal sentencing
        if (norm(governmentId).equals("republic")) return hasLinkedOffenseRecord;
        return true;
    }

    /** Theocracy heresy / Fascist+Junta sedition are government-gated offense classes (Phase 9 hooks). */
    public static boolean politicalOffenseAllowed(String governmentId, String offenseClass) {
        return switch (norm(offenseClass)) {
            case "heresy" -> norm(governmentId).equals("theocracy");
            case "sedition" -> norm(governmentId).equals("fascist") || norm(governmentId).equals("junta");
            default -> true;
        };
    }

    // ------------------------------------------------------------ terms

    /** Player terms are real-time and OFFLINE TIME COUNTS (prison is never a logout ban). */
    public static long playerReleaseAt(long sentencedAtMillis, int termMinutes) {
        return sentencedAtMillis + Math.max(0, termMinutes) * 60_000L;
    }

    public static boolean playerTermServed(long nowMillis, long releaseAtMillis) {
        return nowMillis >= releaseAtMillis;
    }

    /** Good behavior / prison labor shortens a term by a config fraction of time served. */
    public static double termRemaining(double termDays, double servedDays, boolean goodBehavior, double goodFraction) {
        double credit = goodBehavior ? servedDays * Math.max(0, Math.min(0.9, goodFraction)) : 0;
        return Math.max(0, termDays - servedDays - credit);
    }

    // ------------------------------------------------------------ escape project

    /**
     * Daily escape-project progress (0..100). Labor/tool access speeds
     * tunneling; alertness and staffing slow everything; a walkout
     * needs an outside-work assignment.
     */
    public static double escapeProgressPerDay(String method, Facility f, double staffing, int alertness,
                                              boolean laborAccess, boolean outsideWork) {
        double base = switch (norm(method)) {
            case "tunnel" -> laborAccess ? 14 : 7;
            case "walkout" -> outsideWork ? 20 : 3;
            case "bribe" -> 25;   // a bribed guard is a door at shift change
            case "riot" -> 40;    // opportunistic spike, resolved the day of the riot
            default -> 8;
        };
        double alertMult = Math.max(0.4, 1.0 - alertness * 0.08);
        return Math.round(base * securityFactor(f) * staffing * alertMult * 10.0) / 10.0;
    }

    /** Discovery chance per day while an escape project runs. */
    public static double discoveryChance(Facility f, double staffing, int alertness, boolean riotCover) {
        double base = 0.12 * (2.0 - securityFactor(f)) * (2.0 - staffing);
        base += Math.min(0.3, alertness * 0.03);
        if (riotCover) base *= 0.4;
        return Math.max(0.01, Math.min(0.9, base));
    }

    // ------------------------------------------------------------ purchase paths

    /** Commutation: buy out the remaining term at an escalating per-day rate. */
    public static double commutationPrice(double remainingDays, double basePerDay, double escalation) {
        double total = 0;
        for (int d = 0; d < Math.ceil(remainingDays); d++) {
            total += basePerDay * Math.pow(1.0 + escalation, d);
        }
        return Math.round(total * 100.0) / 100.0;
    }

    /**
     * Who may sell a term back, by government:
     * Republic — fines/minor only (serious terms are NOT purchasable);
     * Oligarchy — everything, at a discount; Collective — minor only
     * (equality: buying out while others serve is an unrest input);
     * Warband — weregild, always honored; others — leader discretion.
     */
    public static boolean commutationAllowed(String governmentId, boolean seriousOffense) {
        return switch (norm(governmentId)) {
            case "republic", "collective" -> !seriousOffense;
            default -> true;
        };
    }

    public static double commutationPriceFactor(String governmentId) {
        return norm(governmentId).equals("oligarchy") ? 0.75 : 1.0;
    }

    /**
     * Bribery acceptance: bribe vs the guard's wage satisfaction.
     * UNDERPAID GUARDS ARE BRIBABLE — captor payroll discipline is
     * prison security. Loyalty resists; Dread regimes' guards report.
     */
    public static boolean bribeAccepted(double bribe, double guardWage, double wageSatisfaction,
                                        boolean loyalTrait, String holderGovernment, double roll) {
        double sizeFactor = guardWage <= 0 ? 2.0 : bribe / guardWage;
        double p = 0.15 + Math.min(0.6, sizeFactor * 0.2) - Math.max(0, wageSatisfaction) * 0.35;
        if (loyalTrait) p -= 0.3;
        String g = norm(holderGovernment);
        if (g.equals("fascist") || g.equals("junta")) p -= 0.15; // feared regimes: guards report more
        p = Math.max(0.02, Math.min(0.9, p));
        return roll < p;
    }

    /** Prisoner VALUE model for ransom schedules: rank, skills, citizenship. */
    public static double ransomValue(String rankName, int skillTotal, boolean citizenOfHolderEnemy, double base) {
        double rankMult = switch (norm(rankName)) {
            case "general" -> 5.0; case "commander" -> 3.5; case "captain" -> 2.5;
            case "lieutenant" -> 1.8; case "sergeant" -> 1.3; case "officer" -> 2.5;
            case "leader-kin" -> 4.0;
            default -> 1.0;
        };
        double v = base * rankMult + skillTotal * 0.5;
        if (citizenOfHolderEnemy) v *= 1.1;
        return Math.round(v * 100.0) / 100.0;
    }

    // ------------------------------------------------------------ riots

    /** Riot pressure 0..1+: overcrowding + starvation + Dread, relieved by feeding and fair terms. */
    public static double riotPressure(double current, int held, Facility f, boolean fedToday,
                                      int dreadStacks, boolean laborTermsConceded) {
        double p = current;
        int cap = Math.max(1, capacity(f));
        if (held > cap) p += 0.12 * (held - cap);
        if (!fedToday) p += 0.15;
        p += Math.min(0.1, dreadStacks * 0.02);
        if (fedToday) p -= 0.08;
        if (laborTermsConceded) p -= 0.2;
        return Math.round(Math.max(0, Math.min(1.5, p)) * 1000.0) / 1000.0;
    }

    public static boolean riotOccurs(double pressure, double roll) {
        return pressure >= 0.6 && roll < (pressure - 0.5) * 0.5;
    }

    /**
     * The suppression floor (INTERFACE LAW single source, parity fix
     * 1.1.2, audit V11): suppression (FEED / CONCEDE / FORCE) may act
     * only while pressure is ABOVE this floor. The GUI rendered its
     * buttons only past 0.3 while the manager and the text command
     * acted at any pressure — FORCE at 0% rolled prisoner deaths over
     * no riot at all. Both legs now read this one predicate.
     */
    public static final double RIOT_SUPPRESSION_FLOOR = 0.3;

    public static boolean riotSuppressible(double pressure) {
        return pressure > RIOT_SUPPRESSION_FLOOR;
    }

    // ------------------------------------------------------------ escapes

    /**
     * The escape methods the law recognises (INTERFACE LAW single
     * source, parity fix 1.1.2, audit V5): the manager's validation,
     * the GUI buttons and the text completion/help all read this
     * list. RIOT was long accepted by the manager while neither
     * documented surface admitted it existed.
     */
    public static final java.util.List<String> ESCAPE_METHODS = java.util.List.of("TUNNEL", "WALKOUT", "RIOT");

    public static boolean isEscapeMethod(String method) {
        return method != null && ESCAPE_METHODS.contains(method.trim().toUpperCase(java.util.Locale.ROOT));
    }

    // ------------------------------------------------------------ parole oaths

    /** Oath-breaking is ledgered dishonor: infamy-lite plus a server-wide petition discount. */
    public static int oathBreakInfamy() { return 1; }

    public static double petitionCredibility(int oathBreaks) {
        return Math.max(0.25, 1.0 - oathBreaks * 0.25);
    }

    /**
     * Who may record an oath-break (1.1.8, shipped-code audit NEW-1):
     * a parole oath is sworn TO its captor faction — a bilateral
     * instrument whose breach wrongs the counterparty — so the break
     * may be ledgered only by an authority OF THE CAPTOR FACTION (the
     * plugin's {@code isAuthority}: leader, or officer rank >= 2),
     * the officers who hold the prisoner and witness the terms. The
     * oath must exist and not already stand broken. Pre-1.1.8 the
     * manager recorded any player's attestation against any subject.
     */
    public static boolean oathBreakRecordable(boolean oathExists, boolean alreadyBroken,
                                              boolean actorIsCaptorAuthority) {
        return oathExists && !alreadyBroken && actorIsCaptorAuthority;
    }
}
