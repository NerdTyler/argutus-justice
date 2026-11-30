package com.argutus.justice.logic;

/**
 * Criminal-justice math (ArgutusJustice SPEC §J3–§J5). Pure logic.
 * Evidence is a number the court can see; juries are composition
 * math; sentences live in bands the constitution gates. The prison
 * half of the system lives in PrisonMath (same package).
 */
public final class JusticeMath {
    private JusticeMath() {}

    private static String norm(String s) { return s == null ? "" : s.trim().toLowerCase(); }

    // ------------------------------------------------------------ evidence (§J3)

    /** Evidence strength 0..100: witnesses dominate, traces decay, guard observations are steady. */
    public static double evidenceStrength(int witnesses, double traceFreshness, int guardObservations) {
        double w = Math.min(45, witnesses * 15);
        double t = Math.max(0, Math.min(1, traceFreshness)) * 30;
        double g = Math.min(25, guardObservations * 8);
        return Math.round(Math.min(100, w + t + g) * 10.0) / 10.0;
    }

    // ------------------------------------------------------------ GUI pagination (INTERFACE LAW)

    /**
     * Panel pagination (parity fix 1.1.2, audit V13): the GUI lists
     * and their text twins read the SAME uncapped collections; a
     * panel shows one page of it, never a silent truncation. These
     * three functions are the single paging arithmetic every capped
     * panel uses — page counts, clamping a stored page into range,
     * and the [from, to) window of a page.
     */
    public static int pageCount(int total, int pageSize) {
        if (pageSize <= 0) return 1;
        return Math.max(1, (Math.max(0, total) + pageSize - 1) / pageSize);
    }

    public static int clampPage(int page, int total, int pageSize) {
        return Math.max(0, Math.min(page, pageCount(total, pageSize) - 1));
    }

    /** Start index (inclusive) of a page within a collection of the given size. */
    public static int pageFrom(int page, int total, int pageSize) {
        return Math.min(clampPage(page, total, pageSize) * Math.max(1, pageSize), Math.max(0, total));
    }

    /** End index (exclusive) of a page within a collection of the given size. */
    public static int pageTo(int page, int total, int pageSize) {
        return Math.min(pageFrom(page, total, pageSize) + Math.max(1, pageSize), Math.max(0, total));
    }

    /** Physical traces decay: freshness halves every config half-life of hours. */
    public static double traceFreshness(double ageHours, double halfLifeHours) {
        if (halfLifeHours <= 0) return 0;
        return Math.pow(0.5, Math.max(0, ageHours) / halfLifeHours);
    }

    /** A warrant issues at the evidence threshold — below it, guards may watch but not arrest. */
    public static boolean warrantIssuable(double evidenceStrength, double threshold) {
        return evidenceStrength >= threshold;
    }

    /** Cold cases build slowly under patrol/investigator attention. */
    public static double coldCaseProgress(double current, boolean investigatorAssigned, int patrolsInArea) {
        double gain = (investigatorAssigned ? 3.0 : 0.5) + Math.min(3, patrolsInArea) * 0.5;
        return Math.min(100, current + gain);
    }

    // ------------------------------------------------------------ verdicts (§J4)

    /**
     * Trial roll: the evidence is compared against the court's
     * prosecution lean. Fascist tribunals lean prosecution; Republic
     * juries lean defense (proof beyond doubt); a guilty plea always
     * convicts (with the sentence discount below).
     */
    public static double convictionThreshold(String governmentId) {
        return switch (norm(governmentId)) {
            case "fascist", "junta" -> 40;      // tribunal: prosecution-weighted
            case "theocracy" -> 50;             // ecclesiastical court
            case "collective" -> 55;            // people's court
            case "republic" -> 65;             // jury: hardest to convict
            default -> 55;
        };
    }

    public static boolean convicted(String governmentId, double evidenceStrength, String plea) {
        if (norm(plea).equals("guilty")) return true;
        if (norm(plea).equals("no-contest")) return evidenceStrength >= convictionThreshold(governmentId) - 10;
        return evidenceStrength >= convictionThreshold(governmentId);
    }

    /** A conviction on evidence BELOW the warrant threshold is wrongful on its face (appeals/compensation). */
    public static boolean wrongfulConviction(double evidenceStrength, double warrantThreshold) {
        return evidenceStrength < warrantThreshold;
    }

    /**
     * Republic jury composition: jurors drawn from citizens; the
     * verdict share blends citizen disposition with any player-juror
     * votes (suffrage interlock — player jurors vote individually,
     * NPCs SPEC §25.10 rules: one juror, one vote, no privilege).
     */
    public static boolean juryConvicts(int citizenJurorsFor, int citizenJurorsTotal,
                                       int playerJurorsFor, int playerJurorsTotal) {
        int forTotal = citizenJurorsFor + playerJurorsFor;
        int total = citizenJurorsTotal + playerJurorsTotal;
        return total > 0 && forTotal * 2 > total; // strict majority
    }

    /** Warband trial by combat: win acquits, lose serves (the sentence stands). */
    public static boolean trialByCombatAcquits(boolean accusedWon) { return accusedWon; }

    // ------------------------------------------------------------ trial by combat (§J14, rulings R42–R47)
    // The §J14.12 inventory. Canonical implementations live in CombatMath
    // (the §J14 chapter's own math home); these delegates EXTEND the
    // shipped trialByCombatAcquits above rather than replacing it.

    /** §J14.12: the constitutional gate — government matrix × article state × offense band × state faith. */
    public static boolean trialByCombatAllowed(String governmentId, String articleState,
                                               Severity offenseBand, boolean faithForbids) {
        return CombatMath.trialByCombatAllowed(governmentId, articleState, offenseBand, faithForbids);
    }

    /** §J14.12: a demand is timely at docketing or at the hearing — before any verdict exists. */
    public static boolean demandTimely(String caseStage) { return CombatMath.demandTimely(caseStage); }

    /** §J14.12: after LOSING a bout the accused waits out the cooldown (§J14.8); winning carries none. */
    public static boolean demandCooldownOk(long lastLostBoutAtMillis, long nowMillis, int cooldownDays) {
        return CombatMath.demandCooldownOk(lastLostBoutAtMillis, nowMillis, cooldownDays);
    }

    /** §J14.12: refusal is lawful only on the stated grounds — there is NO sedition ground (R43). */
    public static boolean refusalLawful(String grounds) { return CombatMath.refusalLawful(grounds); }

    /** §J14.12: past the answer window with no court side fielded, the demand is UNANSWERED (§J14.4). */
    public static boolean unansweredDemand(long answerByMillis, long nowMillis) {
        return CombatMath.unansweredDemand(answerByMillis, nowMillis);
    }

    // ------------------------------------------------------------ sentences (§J5)

    public enum Severity { MINOR, MODERATE, SERIOUS, CAPITAL }

    /** Sentence band for a severity: [fineMin, fineMax, jailDaysMin, jailDaysMax]. */
    public static double[] sentenceBand(Severity s) {
        return switch (s) {
            case MINOR -> new double[]{10, 100, 0, 1};
            case MODERATE -> new double[]{50, 300, 1, 4};
            case SERIOUS -> new double[]{150, 800, 3, 10};
            case CAPITAL -> new double[]{0, 0, 7, 30}; // capital = execution-eligible band, fines n/a
        };
    }

    /** Guilty pleas discount the sentence (config fraction, default 25%). */
    public static double pleaDiscount(String plea, double discountFraction) {
        return norm(plea).equals("guilty") ? Math.max(0, Math.min(0.9, discountFraction)) : 0;
    }

    public static double discountedFine(double fine, String plea, double discountFraction) {
        return Math.round(fine * (1.0 - pleaDiscount(plea, discountFraction)) * 100.0) / 100.0;
    }

    /**
     * Constitutional sentence gates: Anarchist codes are
     * restitution-only (no imprisonment sentences exist); Republics
     * cannot impose status-offense sentences at all (the offense
     * cannot be enabled — see SPEC §J2).
     */
    public static boolean imprisonmentAllowed(String governmentId) {
        return !norm(governmentId).equals("anarchist");
    }

    public static boolean statusOffenseEnabled(String governmentId, String offenseId) {
        String o = norm(offenseId);
        boolean status = o.equals("heresy") || o.equals("apostasy") || o.equals("sedition");
        if (!status) return true;
        if (norm(governmentId).equals("republic") || norm(governmentId).equals("anarchist")) return false;
        if (o.equals("heresy") || o.equals("apostasy")) return norm(governmentId).equals("theocracy");
        return norm(governmentId).equals("fascist") || norm(governmentId).equals("junta"); // sedition
    }

    /** Bounty hunters: delivering the wanted ALIVE pays full; dead pays half and raises questions. */
    public static double bountyPayout(double bounty, boolean deliveredAlive) {
        return deliveredAlive ? bounty : Math.round(bounty * 0.5 * 100.0) / 100.0;
    }

    /**
     * §J3 arrest reach — the manager's single arrest rule, stated purely so
     * both legs' DISCOVERY surfaces can mirror it (pre-deploy fix PD-1): a
     * record is arrest-actionable for a caller when a WARRANT stands on it
     * (anyone may deliver on it — the bounty rule), or the caller holds
     * authority in the record's jurisdiction (arrest on their own ground
     * without a warrant). Records already DOCKETED or CLOSED are terminal
     * for arrest whoever asks. The manager enforces this in arrest(); the
     * text completion offers exactly the ids this predicate admits.
     */
    public static boolean arrestActionable(String status, boolean jurisdictionAuthority) {
        if (status == null) return false;
        if ("DOCKETED".equals(status) || "CLOSED".equals(status)) return false;
        return "WARRANT".equals(status) || jurisdictionAuthority;
    }

    /**
     * §J3 warrant reach — the manager's warrant rule, stated purely
     * (full-audit fix FA-J5): a warrant may issue (or re-issue) only on a
     * record still standing OPEN or WARRANT. A DOCKETED record is already
     * before the court and a CLOSED one is spent — flipping either back to
     * WARRANT would prosecute the same offense twice, so the manager
     * refuses them exactly as arrest() always did. The text completion
     * offers exactly the ids this predicate admits.
     */
    public static boolean warrantActionable(String status) {
        return "OPEN".equals(status) || "WARRANT".equals(status);
    }

    /**
     * §J4 plea window — the states in which a plea may be entered or
     * changed (full-audit fix FA-J6): the case must still stand OPEN,
     * AWAITING_HUMAN or COMBAT_PENDING — the exact set the GUI renders
     * plea buttons in. Once a case is tried, machine-sentenced, under
     * review, dismissed or decided, the plea is history and the manager
     * refuses on both legs.
     */
    public static boolean pleaActionable(String state) {
        return "OPEN".equals(state) || "AWAITING_HUMAN".equals(state) || "COMBAT_PENDING".equals(state);
    }

    /**
     * §J4 jury-vote window (full-audit fix FA-J7): a Republic juror's
     * vote counts only while the case stands in the same open window
     * the GUI renders vote buttons in ({@link #pleaActionable}) — a
     * vote recorded after the verdict would land in the tally of a
     * decided case, so the manager refuses it.
     */
    public static boolean juryVoteActionable(String state) {
        return pleaActionable(state);
    }

    /** Ex post facto is an infamy input everywhere: law changes never apply retroactively. */
    public static boolean lawAppliesToOffense(long lawEnactedAtMillis, long offenseAtMillis) {
        return offenseAtMillis >= lawEnactedAtMillis;
    }

    // ------------------------------------------------------------ Director fallback jurisdiction (§J7, Tyler amendment 2026-11-27)

    /** The fallback window can never be configured below 12h — "no players around" must not be gameable. */
    public static double effectiveFallbackWindowHours(double configuredHours) {
        return Math.max(12.0, configuredHours);
    }

    /**
     * FALLBACK JURISDICTION: the Director may sentence a PLAYER only
     * when (a) the faction has NO player holding a sentencing role at
     * all, or (b) authority exists but nobody took the case within
     * the fallback window from docketing. While a human authority is
     * available and the window runs, the case waits ("awaiting human
     * authority").
     */
    public static boolean directorMaySentencePlayer(boolean anyHumanAuthorityExists,
                                                    boolean caseTakenByHuman,
                                                    double hoursSinceDocketed, double configuredWindowHours) {
        if (caseTakenByHuman) return false;
        if (!anyHumanAuthorityExists) return true; // branch (a): pure NPC faction — the alternative is absurd
        return hoursSinceDocketed >= effectiveFallbackWindowHours(configuredWindowHours); // branch (b)
    }

    /** Machine trials use a HIGHER evidence bar: a thin case a human jury might convict on must acquit. */
    public static double machineConvictionThreshold(String governmentId, double margin) {
        return Math.min(100, convictionThreshold(governmentId) + Math.max(0, margin));
    }

    public static boolean machineConvicted(String governmentId, double evidenceStrength, double margin) {
        return evidenceStrength >= machineConvictionThreshold(governmentId, margin);
    }

    /** STRICT BANDS: a Director's sentence may not exceed the band MIDPOINT for fine or term. No discretion upward. */
    public static double machineFineCap(Severity s) {
        double[] b = sentenceBand(s);
        return (b[0] + b[1]) / 2.0;
    }

    public static double machineTermCapDays(Severity s) {
        double[] b = sentenceBand(s);
        return (b[2] + b[3]) / 2.0;
    }

    /** NO CAPITAL: a Director can never sentence a player to execution, whatever the band says. */
    public static boolean machineMayImposeCapital() { return false; }

    // ------------------------------------------------------------ autonomous operation (§J13)

    /** Guards required to meet a tier's staffing ratio (auto-assigned from the guard pool). */
    public static int guardsRequired(int prisoners, double prisonersPerGuard) {
        if (prisoners <= 0) return 0;
        return (int) Math.ceil(prisoners / Math.max(1.0, prisonersPerGuard));
    }

    /** Food: the operator posts buy contracts BEFORE prisoners starve — shortfall is a system failure. */
    public static boolean shouldOrderFood(int foodUnitsInChest, int prisoners, int daysBuffer) {
        return foodUnitsInChest < prisoners * Math.max(1, daysBuffer);
    }

    /** Releases execute ON TIME. Holding past term is an offense BY THE OPERATOR, compensated to the prisoner. */
    public static boolean releaseDue(long nowDay, long termEndDay) { return nowDay >= termEndDay; }

    public static double overholdingCompensation(long nowDay, long termEndDay, double perDayRate) {
        return Math.max(0, nowDay - termEndDay) * Math.max(0, perDayRate);
    }

    /** HARD LINE: a company holds bodies, it never judges — no private sentencing, even under fallback jurisdiction. */
    public static boolean companyMaySentence() { return false; }

    /**
     * Constitution gates on PRIVATE (company-run) imprisonment:
     * Collective bans it outright; Republic bans it only if its law
     * code carries the ban article; Oligarchy favors it (bid bonus);
     * Fascist permits it under a state commissar (inspections x2).
     */
    public static boolean privatePrisonAllowed(String governmentId, boolean republicBanArticle) {
        return switch (norm(governmentId)) {
            case "collective" -> false;
            case "republic" -> !republicBanArticle;
            default -> true;
        };
    }

    public static double privateBidFactor(String governmentId) {
        return norm(governmentId).equals("oligarchy") ? 1.15 : 1.0;
    }

    public static int inspectionIntervalDays(String governmentId, int baseDays) {
        return norm(governmentId).equals("fascist") ? Math.max(1, baseDays / 2) : baseDays;
    }

    /** Inspection reads the ledgers: a corrections record with deaths/escapes bids at a disadvantage everywhere. */
    public static double correctionsBidPenalty(int deathsInCustody, int escapes) {
        return Math.max(0.5, 1.0 - deathsInCustody * 0.1 - escapes * 0.03);
    }
}
