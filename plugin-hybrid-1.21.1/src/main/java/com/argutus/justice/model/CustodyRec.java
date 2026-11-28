package com.argutus.justice.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * §J6: one body in custody — the single holding record for criminals
 * (kind CRIME, linked caseId), POWs, captured outlaws, political
 * prisoners (Phase 9 feeds these, §J10) and debtors. Justice is
 * authoritative for holds after the §J1 migration imports NPCs'
 * pre-Justice prisoner records (original capture day preserved).
 *
 * Terms: citizens are day-based (termEndDay, -1 = no fixed end —
 * e.g. a POW held for the war's duration); players are real-time
 * (releaseAtMillis, 0 = none/indefinite; offline time counts,
 * PrisonMath.playerReleaseAt). Escape is a PROJECT, not a roll:
 * escapeProgress accrues per PrisonMath.escapeProgressPerDay under
 * escapeMethod (TUNNEL / BRIBE / WALKOUT / RIOT / OUTSIDE_HELP);
 * discovery resets it, adds solitary and enhances the term (§J6).
 * A successful escape posts the captor-funded escapeBounty.
 */
public final class CustodyRec {
    public String id;
    public String subjectKey = "";    // player uuid string, or citizen key from ArgutusNPCs
    public String subjectName = "";
    public boolean playerSubject;
    public UUID holderFaction;
    public String originFaction = ""; // faction uuid string the subject belongs to ("" = none)
    public String kind = "CRIME";     // CRIME | POW | OUTLAW | POLITICAL | DEBT
    public String caseId = "";        // linked CaseRec for CRIME holds ("" otherwise)
    public String facilityId = "";    // FacilityRec currently holding the subject ("" = in transit)
    public long capturedDay;
    public long capturedAtMillis;
    public long termEndDay = -1;      // citizen term end (epoch day); -1 = none
    public long releaseAtMillis;      // player term end; 0 = none/indefinite
    public double escapeProgress;
    public String escapeMethod = "";
    public long solitaryUntilDay;
    public boolean goodBehavior;
    public boolean labor;
    public int escapeAttempts;
    public double escapeBounty;
    public String status = "HELD";    // HELD | ESCAPED | RELEASED | RANSOMED | EXCHANGED |
                                      // EXECUTED | DIED | TRANSFERRED
    public double ransomPaid;

    public CustodyRec() {}

    public CustodyRec(String id, String subjectKey, String subjectName, boolean playerSubject,
                      UUID holderFaction, String kind, long capturedDay, long capturedAtMillis) {
        this.id = id; this.subjectKey = subjectKey; this.subjectName = subjectName;
        this.playerSubject = playerSubject; this.holderFaction = holderFaction; this.kind = kind;
        this.capturedDay = capturedDay; this.capturedAtMillis = capturedAtMillis;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("subjectKey", subjectKey);
        m.put("subjectName", subjectName);
        m.put("playerSubject", playerSubject);
        m.put("holderFaction", String.valueOf(holderFaction));
        m.put("originFaction", originFaction);
        m.put("kind", kind);
        m.put("caseId", caseId);
        m.put("facilityId", facilityId);
        m.put("capturedDay", capturedDay);
        m.put("capturedAtMillis", capturedAtMillis);
        m.put("termEndDay", termEndDay);
        m.put("releaseAtMillis", releaseAtMillis);
        m.put("escapeProgress", escapeProgress);
        m.put("escapeMethod", escapeMethod);
        m.put("solitaryUntilDay", solitaryUntilDay);
        m.put("goodBehavior", goodBehavior);
        m.put("labor", labor);
        m.put("escapeAttempts", escapeAttempts);
        m.put("escapeBounty", escapeBounty);
        m.put("status", status);
        m.put("ransomPaid", ransomPaid);
        return m;
    }

    public static CustodyRec fromMap(Map<String, Object> m) {
        if (m == null || m.get("id") == null) return null;
        CustodyRec r = new CustodyRec();
        r.id = String.valueOf(m.get("id"));
        r.subjectKey = LawCodeRec.str(m.get("subjectKey"), "");
        r.subjectName = LawCodeRec.str(m.get("subjectName"), "");
        r.playerSubject = Boolean.TRUE.equals(m.get("playerSubject"));
        try { r.holderFaction = UUID.fromString(String.valueOf(m.get("holderFaction"))); } catch (Exception e) { return null; }
        r.originFaction = LawCodeRec.str(m.get("originFaction"), "");
        r.kind = LawCodeRec.str(m.get("kind"), "CRIME");
        r.caseId = LawCodeRec.str(m.get("caseId"), "");
        r.facilityId = LawCodeRec.str(m.get("facilityId"), "");
        r.capturedDay = LawCodeRec.lng(m.get("capturedDay"), 0);
        r.capturedAtMillis = LawCodeRec.lng(m.get("capturedAtMillis"), 0);
        r.termEndDay = LawCodeRec.lng(m.get("termEndDay"), -1);
        r.releaseAtMillis = LawCodeRec.lng(m.get("releaseAtMillis"), 0);
        r.escapeProgress = OffenseRec.dbl(m.get("escapeProgress"), 0);
        r.escapeMethod = LawCodeRec.str(m.get("escapeMethod"), "");
        r.solitaryUntilDay = LawCodeRec.lng(m.get("solitaryUntilDay"), 0);
        r.goodBehavior = Boolean.TRUE.equals(m.get("goodBehavior"));
        r.labor = Boolean.TRUE.equals(m.get("labor"));
        r.escapeAttempts = (int) LawCodeRec.lng(m.get("escapeAttempts"), 0);
        r.escapeBounty = OffenseRec.dbl(m.get("escapeBounty"), 0);
        r.status = LawCodeRec.str(m.get("status"), "HELD");
        r.ransomPaid = OffenseRec.dbl(m.get("ransomPaid"), 0);
        return r;
    }
}
