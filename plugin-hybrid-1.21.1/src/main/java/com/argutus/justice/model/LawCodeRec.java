package com.argutus.justice.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * §J2: one faction's LAW CODE — the set of offense articles it may
 * prosecute, each enabled/disabled with a severity band
 * (MINOR / MODERATE / SERIOUS / CAPITAL, see JusticeMath.sentenceBand)
 * and the millis it was enacted at (no retroactivity anywhere:
 * JusticeMath.lawAppliesToOffense reads enactedAtMillis).
 *
 * lawPending is the §J1 first-run flag: the faction received its
 * government default code on migration and its leader has not yet
 * reviewed/customized it in the /f Justice page. Nothing is
 * auto-prosecuted under a code the faction hasn't seen.
 *
 * privatePrisonBan is the Republic's §J13 ban article on private
 * imprisonment (JusticeMath.privatePrisonAllowed reads it; Collective
 * bans private prisons outright, article or not).
 *
 * The §J14 trial-by-combat article is NOT an offense article: it
 * carries no severity band of its own and lives in its own fields.
 * combatArticleState is "" (unset — the government's §J14.2 default
 * reads) or ENABLED / RESTRICTED / DISABLED, with
 * combatEnactedAtMillis carrying the §J2 enactment stamp (no
 * retroactivity: the article as it stood at docketing governs the
 * case). constitutionForbidsCombat is the R42 gate (b) record: a
 * constitution that forbids the ordeal entirely closes even the
 * Republic's consented civil limb.
 */
public final class LawCodeRec {
    public UUID faction;
    public boolean lawPending;
    public boolean privatePrisonBan;
    public String combatArticleState = ""; // "" | ENABLED | RESTRICTED | DISABLED (§J14.1)
    public long combatEnactedAtMillis;
    public boolean constitutionForbidsCombat;
    // The article state the current one replaced (meaningful only when
    // combatPrevSet): a case docketed before combatEnactedAtMillis is
    // tried under the code as it stood at docketing (§J14.1 no-retroactivity).
    public String combatPrevArticleState = "";
    public boolean combatPrevSet;
    // §J17 shard fields: the revision-checked shared shard carries these.
    // revision starts at 1 on the first shard write and bumps on every
    // merge-on-write mutation; updatedAtMillis is the last-amended stamp
    // the §J17 migration conflict rule compares. Pre-shard local records
    // carry revision 0 / updatedAtMillis 0 until the migration stamps them.
    public long revision;
    public String writer = "";
    public long updatedAtMillis;
    public final LinkedHashMap<String, Article> articles = new LinkedHashMap<>();

    /** One article of the code: an offense id's on/off state, severity band and enactment time. */
    public static final class Article {
        public boolean enabled;
        public String severity = "MODERATE";
        public long enactedAtMillis;

        public Article() {}

        public Article(boolean enabled, String severity, long enactedAtMillis) {
            this.enabled = enabled;
            this.severity = severity;
            this.enactedAtMillis = enactedAtMillis;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("enabled", enabled);
            m.put("severity", severity);
            m.put("enactedAtMillis", enactedAtMillis);
            return m;
        }

        public static Article fromMap(Map<String, Object> m) {
            if (m == null) return null;
            Article a = new Article();
            a.enabled = Boolean.TRUE.equals(m.get("enabled"));
            a.severity = str(m.get("severity"), "MODERATE");
            a.enactedAtMillis = lng(m.get("enactedAtMillis"), 0);
            return a;
        }
    }

    public LawCodeRec() {}

    public LawCodeRec(UUID faction, boolean lawPending) {
        this.faction = faction;
        this.lawPending = lawPending;
    }

    public LawCodeRec copy() { return fromMap(toMap()); }

    /** §J17: overwrite this record's whole state (shard fields included)
     *  with {@code other}'s — the merge-on-write mutator's copy step. */
    public void absorb(LawCodeRec other) {
        if (other == null) return;
        LawCodeRec c = other.copy();
        this.faction = c.faction;
        this.lawPending = c.lawPending;
        this.privatePrisonBan = c.privatePrisonBan;
        this.combatArticleState = c.combatArticleState;
        this.combatEnactedAtMillis = c.combatEnactedAtMillis;
        this.constitutionForbidsCombat = c.constitutionForbidsCombat;
        this.combatPrevArticleState = c.combatPrevArticleState;
        this.combatPrevSet = c.combatPrevSet;
        this.revision = c.revision;
        this.writer = c.writer;
        this.updatedAtMillis = c.updatedAtMillis;
        this.articles.clear();
        this.articles.putAll(c.articles);
    }

    /**
     * §J17: the code's last-amended stamp for the migration conflict
     * rule — the recorded updatedAtMillis when the record carries one,
     * else the latest article/combat enactment stamp it does carry
     * (pre-shard local records were never stamped, but their articles
     * were). 0 when the record carries no time at all.
     */
    public long lastAmendedMillis() {
        long t = updatedAtMillis;
        if (t > 0) return t;
        for (Article a : articles.values()) t = Math.max(t, a.enactedAtMillis);
        return Math.max(t, combatEnactedAtMillis);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("faction", String.valueOf(faction));
        m.put("revision", revision);
        m.put("writer", writer);
        m.put("updatedAtMillis", updatedAtMillis);
        m.put("lawPending", lawPending);
        m.put("privatePrisonBan", privatePrisonBan);
        m.put("combatArticleState", combatArticleState);
        m.put("combatEnactedAtMillis", combatEnactedAtMillis);
        m.put("constitutionForbidsCombat", constitutionForbidsCombat);
        m.put("combatPrevArticleState", combatPrevArticleState);
        m.put("combatPrevSet", combatPrevSet);
        Map<String, Object> arts = new LinkedHashMap<>();
        for (Map.Entry<String, Article> e : articles.entrySet()) arts.put(e.getKey(), e.getValue().toMap());
        m.put("articles", arts);
        return m;
    }

    @SuppressWarnings("unchecked")
    public static LawCodeRec fromMap(Map<String, Object> m) {
        if (m == null || m.get("faction") == null) return null;
        LawCodeRec r = new LawCodeRec();
        try { r.faction = UUID.fromString(String.valueOf(m.get("faction"))); } catch (Exception e) { return null; }
        r.revision = lng(m.get("revision"), 0);
        r.writer = str(m.get("writer"), "");
        r.updatedAtMillis = lng(m.get("updatedAtMillis"), 0);
        r.lawPending = Boolean.TRUE.equals(m.get("lawPending"));
        r.privatePrisonBan = Boolean.TRUE.equals(m.get("privatePrisonBan"));
        r.combatArticleState = str(m.get("combatArticleState"), "");
        r.combatEnactedAtMillis = lng(m.get("combatEnactedAtMillis"), 0);
        r.constitutionForbidsCombat = Boolean.TRUE.equals(m.get("constitutionForbidsCombat"));
        r.combatPrevArticleState = str(m.get("combatPrevArticleState"), "");
        r.combatPrevSet = Boolean.TRUE.equals(m.get("combatPrevSet"));
        if (m.get("articles") instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getValue() instanceof Map<?, ?> inner) {
                    Article a = Article.fromMap((Map<String, Object>) inner);
                    if (a != null) r.articles.put(String.valueOf(e.getKey()), a);
                }
            }
        }
        return r;
    }

    static String str(Object o, String def) { return o == null ? def : String.valueOf(o); }
    static long lng(Object o, long def) { return o instanceof Number n ? n.longValue() : def; }
}
