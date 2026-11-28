package com.argutus.justice.logic;

import com.argutus.justice.model.LawCodeRec;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Law-code logic (ArgutusJustice SPEC §J2, §J6 negotiation, §J7).
 * Pure logic, sibling to JusticeMath (evidence/courts/sentences) and
 * PrisonMath (facilities/terms): this class owns the offense
 * catalogue, the per-government DEFAULT CODE assembly, the §J6
 * negotiation leverage number, and the §J7 "awaiting human authority"
 * clock. Constitutional gates are never re-implemented here — they
 * are read from JusticeMath, the one source of truth.
 */
public final class LawMath {
    private LawMath() {}

    private static String norm(String s) { return s == null ? "" : s.trim().toLowerCase(Locale.ROOT); }

    // ------------------------------------------------------------ the offense catalogue (§J2)

    /**
     * Every offense id in the world, in catalogue order: the §J2 base
     * list drawn from the world (theft through bribery), the arrest /
     * escape interlocks, then the three government-gated STATUS
     * offenses (heresy, apostasy, sedition) last.
     */
    public static final List<String> OFFENSES = List.of(
            "theft", "assault", "murder-of-civilian", "trespass", "smuggling",
            "toll-evasion", "tax-evasion", "vandalism", "desertion", "oath-breaking",
            "bribery", "resisting-arrest", "prison-break-assist",
            "heresy", "apostasy", "sedition");

    /** Display label for an offense id ("murder-of-civilian" -> "Murder of Civilian"). */
    public static String label(String offenseId) {
        String id = norm(offenseId);
        if (id.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (String word : id.split("-")) {
            if (word.isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            if (word.equals("of")) out.append(word);
            else out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return out.toString();
    }

    /** Status offenses are the government-gated identity crimes: heresy, apostasy, sedition (§J2). */
    public static boolean statusOffense(String offenseId) {
        String o = norm(offenseId);
        return o.equals("heresy") || o.equals("apostasy") || o.equals("sedition");
    }

    // ------------------------------------------------------------ default law codes (§J2)

    /**
     * Parse one config code entry, "offense-id:SEVERITY" (the §J2
     * table format in config.yml). Returns {offenseId, severity}
     * normalized — offense id lower-cased, severity upper-cased and
     * validated against JusticeMath.Severity, defaulting to MODERATE
     * on any bad input. A null/blank entry (or one with no offense id)
     * parses to {"", "MODERATE"} and is skipped by callers.
     */
    public static String[] parseEntry(String entry) {
        if (entry == null) return new String[]{"", "MODERATE"};
        String[] parts = entry.trim().split(":", 2);
        String offenseId = norm(parts[0]);
        String severity = "MODERATE";
        if (parts.length == 2) {
            String candidate = parts[1].trim().toUpperCase(Locale.ROOT);
            try {
                JusticeMath.Severity.valueOf(candidate);
                severity = candidate;
            } catch (IllegalArgumentException ignored) {
                // bad severity in config: the article still enacts, at MODERATE
            }
        }
        return new String[]{offenseId, severity};
    }

    /**
     * Assemble a government's DEFAULT LAW CODE (§J2, the config table):
     * start from the base entries, then layer the adds list registered
     * for this government (addsByGovernment is keyed by government id;
     * the lookup uses the lower-cased government id — an adds entry for
     * the same offense replaces the base article's severity). Every
     * article is then passed through the constitutional gate,
     * JusticeMath.statusOffenseEnabled: an article the government may
     * not enable is DROPPED, so a Republic never receives heresy /
     * apostasy / sedition even if a config adds list tried to give it
     * one — the gate wins over the table, always. All returned
     * articles are enabled=true, enacted at enactedAtMillis.
     */
    public static LinkedHashMap<String, LawCodeRec.Article> defaultCode(
            String governmentId, List<String> baseEntries,
            Map<String, List<String>> addsByGovernment, long enactedAtMillis) {
        LinkedHashMap<String, LawCodeRec.Article> out = new LinkedHashMap<>();
        if (baseEntries != null) for (String entry : baseEntries) putEntry(out, governmentId, entry, enactedAtMillis);
        List<String> adds = addsByGovernment == null ? null : addsByGovernment.get(norm(governmentId));
        if (adds != null) for (String entry : adds) putEntry(out, governmentId, entry, enactedAtMillis);
        return out;
    }

    private static void putEntry(LinkedHashMap<String, LawCodeRec.Article> out, String governmentId,
                                 String entry, long enactedAtMillis) {
        String[] parsed = parseEntry(entry);
        if (parsed[0].isEmpty()) return;
        if (!JusticeMath.statusOffenseEnabled(governmentId, parsed[0])) return; // constitutional gate wins
        out.put(parsed[0], new LawCodeRec.Article(true, parsed[1], enactedAtMillis));
    }

    // ------------------------------------------------------------ negotiation leverage (§J6)

    /**
     * LEVERAGE, the number the §J6 negotiation GUI shows the prisoner
     * (shown numbers, no hidden math). 0..100, rounded to 0.1:
     *
     *   leverage = 20 + 50 * need + 25 * served - (atWar ? 15 : 0)
     *
     * where need = prisonerValue / (prisonerValue + captorTreasury)
     * is the captor's NEED for the money: a broke captor holding a
     * valuable prisoner needs the deal (need -> 1, +50); a rich
     * captor barely feels the prisoner's value (need -> 0, +0).
     * served is the time-served fraction clamped to 0..1: the longer
     * the prisoner has already served, the less the captor gives up
     * by releasing (+25 at a fully-served term). War LOWERS leverage
     * (-15): a wartime captor holds POWs for exchange, not cash.
     * The result is clamped to 0..100.
     */
    public static double leverageScore(double prisonerValue, double captorTreasury,
                                       boolean atWar, double timeServedFraction) {
        double value = Math.max(0, prisonerValue);
        double treasury = Math.max(0, captorTreasury);
        double need = (value + treasury) <= 0 ? 0 : value / (value + treasury);
        double served = Math.max(0, Math.min(1, timeServedFraction));
        double score = 20 + 50 * need + 25 * served - (atWar ? 15 : 0);
        return Math.round(Math.max(0, Math.min(100, score)) * 10.0) / 10.0;
    }

    // ------------------------------------------------------------ fallback window (§J7)

    /**
     * True while a docketed player case is still AWAITING HUMAN
     * AUTHORITY under fallback branch (b): the elapsed real time since
     * docketing is inside the effective fallback window — the config
     * window with its hard 12h floor applied by
     * JusticeMath.effectiveFallbackWindowHours, so the floor cannot
     * be configured away.
     */
    public static boolean awaitingHuman(long docketedAtMillis, long nowMillis, double windowHours) {
        double elapsedHours = Math.max(0, nowMillis - docketedAtMillis) / 3_600_000.0;
        return elapsedHours < JusticeMath.effectiveFallbackWindowHours(windowHours);
    }
}
