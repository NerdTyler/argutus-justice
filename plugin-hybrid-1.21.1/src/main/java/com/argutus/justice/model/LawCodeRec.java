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
 */
public final class LawCodeRec {
    public UUID faction;
    public boolean lawPending;
    public boolean privatePrisonBan;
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

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("faction", String.valueOf(faction));
        m.put("lawPending", lawPending);
        m.put("privatePrisonBan", privatePrisonBan);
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
        r.lawPending = Boolean.TRUE.equals(m.get("lawPending"));
        r.privatePrisonBan = Boolean.TRUE.equals(m.get("privatePrisonBan"));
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
