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
     * escape interlocks, the two §J16 Sorcery articles (§J18:
     * forbidden-working, harboring-corrupted-church — plain articles,
     * no government gate), then the three government-gated STATUS
     * offenses (heresy, apostasy, sedition) last.
     */
    public static final List<String> OFFENSES = List.of(
            "theft", "assault", "murder-of-civilian", "trespass", "smuggling",
            "toll-evasion", "tax-evasion", "vandalism", "desertion", "oath-breaking",
            "bribery", "resisting-arrest", "prison-break-assist",
            "forbidden-working", "harboring-corrupted-church",
            "heresy", "apostasy", "sedition");

    /**
     * §J18: may this id be enacted through the §J2 law-code flow
     * (JusticeManager.setArticle)? True for every catalogue id in
     * {@link #OFFENSES}, and for a family-specific Forbidden Working
     * article — "forbidden-working:" + a spell family, the exact
     * shape {@link LawRead#FORBIDDEN_FAMILY_PREFIX} reads. The family
     * is an open set (Sorcery's SpellBook names them), so it cannot
     * sit in OFFENSES; it must be a well-formed slug: lower-case
     * letters/digits in hyphen-separated words, no empty word, no
     * leading/trailing hyphen. Anything else is not an article.
     */
    public static boolean enactable(String offenseId) {
        String id = norm(offenseId);
        if (id.isEmpty()) return false;
        if (OFFENSES.contains(id)) return true;
        if (!id.startsWith(LawRead.FORBIDDEN_FAMILY_PREFIX)) return false;
        String family = id.substring(LawRead.FORBIDDEN_FAMILY_PREFIX.length());
        return family.matches("[a-z0-9]+(-[a-z0-9]+)*");
    }

    /** Display label for an offense id ("murder-of-civilian" -> "Murder of Civilian",
     *  "forbidden-working:combat" -> "Forbidden Working: Combat"). */
    public static String label(String offenseId) {
        String id = norm(offenseId);
        if (id.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (String word : id.split("-")) {
            if (word.isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            int colon = word.indexOf(':');
            if (colon >= 0) {
                appendWord(out, word.substring(0, colon));
                out.append(": ");
                appendWord(out, word.substring(colon + 1));
            } else appendWord(out, word);
        }
        return out.toString();
    }

    private static void appendWord(StringBuilder out, String word) {
        if (word.isEmpty()) return;
        if (word.equals("of")) out.append(word);
        else out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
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

    // ------------------------------------------------------------ enactment (§J2, §J18)

    /**
     * §J2 enactment, the mutation half of JusticeManager.setArticle,
     * stated purely so the manager and the tests walk the ONE path:
     * set one article of {@code code} to {@code wantEnabled} (a null
     * severity keeps an existing article's band, or MODERATE for a
     * new one), stamp it enactedAtMillis = nowMillis + the enactment
     * delay (so the change never applies to older offenses — no
     * retroactivity), and clear lawPending (the leader has now seen
     * and touched the code, §J1). Returns false — and changes
     * nothing — when the id is not {@link #enactable}: no article is
     * created for an unknown or malformed id.
     */
    public static boolean applyArticleChange(LawCodeRec code, String offenseId, boolean wantEnabled,
                                             String severity, long nowMillis, long delayHours) {
        if (code == null || !enactable(offenseId)) return false;
        String id = norm(offenseId);
        LawCodeRec.Article a = code.articles.get(id);
        long enactedAt = nowMillis + delayHours * 3_600_000L;
        if (a == null) {
            a = new LawCodeRec.Article(wantEnabled,
                    severity != null ? severity.trim().toUpperCase(Locale.ROOT) : "MODERATE", enactedAt);
            code.articles.put(id, a);
        } else {
            a.enabled = wantEnabled;
            if (severity != null) a.severity = severity.trim().toUpperCase(Locale.ROOT);
            a.enactedAtMillis = enactedAt;
        }
        code.lawPending = false;
        return true;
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
