package com.argutus.justice.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * §J3: one recorded offense (the evidence record). Crimes generate
 * these; a recorded NPCs atrocity is automatically an offense record
 * (offenseId murder-of-civilian). Evidence inputs are stored raw —
 * witnesses present, physical trace strength, guard observations —
 * and composed into the single strength number the court sees by
 * JusticeMath.evidenceStrength (with coldBonus added by the
 * investigations ledger as patrols / a Sheriff desk build the case,
 * JusticeMath.coldCaseProgress).
 *
 * Status flow: OPEN (unsolved / below warrant threshold) -> WARRANT
 * (evidence at threshold, bounty posted) -> ARRESTED -> DOCKETED
 * (a CaseRec exists) -> CLOSED.
 */
public final class OffenseRec {
    public String id;
    public UUID faction;
    public String offenderKey = "";   // player uuid string, or citizen key from ArgutusNPCs
    public String offenderName = "";
    public String offenseId = "";     // one of LawMath.OFFENSES
    public long atMillis;
    public int witnesses;
    public double traceStrength;
    public int guardObs;
    public double coldBonus;
    public String status = "OPEN";    // OPEN | WARRANT | ARRESTED | DOCKETED | CLOSED
    public double bounty;
    public long warrantAtMillis;

    public OffenseRec() {}

    public OffenseRec(String id, UUID faction, String offenderKey, String offenderName,
                      String offenseId, long atMillis) {
        this.id = id; this.faction = faction; this.offenderKey = offenderKey;
        this.offenderName = offenderName; this.offenseId = offenseId; this.atMillis = atMillis;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("faction", String.valueOf(faction));
        m.put("offenderKey", offenderKey);
        m.put("offenderName", offenderName);
        m.put("offenseId", offenseId);
        m.put("atMillis", atMillis);
        m.put("witnesses", witnesses);
        m.put("traceStrength", traceStrength);
        m.put("guardObs", guardObs);
        m.put("coldBonus", coldBonus);
        m.put("status", status);
        m.put("bounty", bounty);
        m.put("warrantAtMillis", warrantAtMillis);
        return m;
    }

    public static OffenseRec fromMap(Map<String, Object> m) {
        if (m == null || m.get("id") == null) return null;
        OffenseRec r = new OffenseRec();
        r.id = String.valueOf(m.get("id"));
        try { r.faction = UUID.fromString(String.valueOf(m.get("faction"))); } catch (Exception e) { return null; }
        r.offenderKey = LawCodeRec.str(m.get("offenderKey"), "");
        r.offenderName = LawCodeRec.str(m.get("offenderName"), "");
        r.offenseId = LawCodeRec.str(m.get("offenseId"), "");
        r.atMillis = LawCodeRec.lng(m.get("atMillis"), 0);
        r.witnesses = (int) LawCodeRec.lng(m.get("witnesses"), 0);
        r.traceStrength = dbl(m.get("traceStrength"), 0);
        r.guardObs = (int) LawCodeRec.lng(m.get("guardObs"), 0);
        r.coldBonus = dbl(m.get("coldBonus"), 0);
        r.status = LawCodeRec.str(m.get("status"), "OPEN");
        r.bounty = dbl(m.get("bounty"), 0);
        r.warrantAtMillis = LawCodeRec.lng(m.get("warrantAtMillis"), 0);
        return r;
    }

    static double dbl(Object o, double def) { return o instanceof Number n ? n.doubleValue() : def; }
}
