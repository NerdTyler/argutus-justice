package com.argutus.justice.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * §J6: a PAROLE OATH sworn to a captor faction — the sworn terms
 * (not fighting in the current war, no entry to captor territory for
 * X days, a labor pledge) that bought a release. Oath-breaking is
 * LEDGERED dishonor: the JusticeData.oathBreaks counter feeds
 * PrisonMath.petitionCredibility, so a breaker's future petitions
 * are discounted server-wide — reputation is a currency. An oath
 * binds from swornDay until expiresDay; broken flips on violation
 * and never flips back.
 */
public final class OathRec {
    public String subjectKey = "";    // player uuid string, or citizen key from ArgutusNPCs
    public String subjectName = "";
    public UUID captorFaction;
    public String terms = "";
    public long swornDay;
    public long expiresDay;
    public boolean broken;

    public OathRec() {}

    public OathRec(String subjectKey, String subjectName, UUID captorFaction,
                   String terms, long swornDay, long expiresDay) {
        this.subjectKey = subjectKey; this.subjectName = subjectName; this.captorFaction = captorFaction;
        this.terms = terms; this.swornDay = swornDay; this.expiresDay = expiresDay;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("subjectKey", subjectKey);
        m.put("subjectName", subjectName);
        m.put("captorFaction", String.valueOf(captorFaction));
        m.put("terms", terms);
        m.put("swornDay", swornDay);
        m.put("expiresDay", expiresDay);
        m.put("broken", broken);
        return m;
    }

    public static OathRec fromMap(Map<String, Object> m) {
        if (m == null || m.get("subjectKey") == null) return null;
        OathRec r = new OathRec();
        r.subjectKey = String.valueOf(m.get("subjectKey"));
        r.subjectName = LawCodeRec.str(m.get("subjectName"), "");
        try { r.captorFaction = UUID.fromString(String.valueOf(m.get("captorFaction"))); } catch (Exception e) { return null; }
        r.terms = LawCodeRec.str(m.get("terms"), "");
        r.swornDay = LawCodeRec.lng(m.get("swornDay"), 0);
        r.expiresDay = LawCodeRec.lng(m.get("expiresDay"), 0);
        r.broken = Boolean.TRUE.equals(m.get("broken"));
        return r;
    }
}
