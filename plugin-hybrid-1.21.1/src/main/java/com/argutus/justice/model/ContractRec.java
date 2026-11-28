package com.argutus.justice.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * §J13: a PRIVATE-PRISON contract — a corrections company holds a
 * client faction's prisoners at a per-prisoner-per-day rate
 * (perDiem). The sentencing stays with the faction's courts; the
 * company holds bodies, it never judges (JusticeMath.companyMaySentence
 * is a tested hard false).
 *
 * The contract carries standards the client INSPECTS against the
 * ledgers (lastInspectionDay; Fascist commissar contracts inspect at
 * double frequency, JusticeMath.inspectionIntervalDays). deaths and
 * escapes are this contract's corrections record — the numbers
 * JusticeMath.correctionsBidPenalty reads, visible to every future
 * bid. Breaches run ACTIVE -> CURE (cure window) -> TERMINATED
 * (prisoners transfer, the operator's record stays stained).
 */
public final class ContractRec {
    public String id;
    public UUID factionId;                // the client (sentencing) faction
    public UUID companyId;                // the corrections company holding the bodies
    public String companyName = "";
    public double perDiem;
    public long sinceDay;
    public long lastInspectionDay;
    public String status = "ACTIVE";      // ACTIVE | CURE | TERMINATED
    public int deaths;
    public int escapes;

    public ContractRec() {}

    public ContractRec(String id, UUID factionId, UUID companyId, String companyName,
                       double perDiem, long sinceDay) {
        this.id = id; this.factionId = factionId; this.companyId = companyId;
        this.companyName = companyName; this.perDiem = perDiem; this.sinceDay = sinceDay;
        this.lastInspectionDay = sinceDay;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("factionId", String.valueOf(factionId));
        m.put("companyId", String.valueOf(companyId));
        m.put("companyName", companyName);
        m.put("perDiem", perDiem);
        m.put("sinceDay", sinceDay);
        m.put("lastInspectionDay", lastInspectionDay);
        m.put("status", status);
        m.put("deaths", deaths);
        m.put("escapes", escapes);
        return m;
    }

    public static ContractRec fromMap(Map<String, Object> m) {
        if (m == null || m.get("id") == null) return null;
        ContractRec r = new ContractRec();
        r.id = String.valueOf(m.get("id"));
        try { r.factionId = UUID.fromString(String.valueOf(m.get("factionId"))); } catch (Exception e) { return null; }
        try { r.companyId = UUID.fromString(String.valueOf(m.get("companyId"))); } catch (Exception e) { return null; }
        r.companyName = LawCodeRec.str(m.get("companyName"), "");
        r.perDiem = OffenseRec.dbl(m.get("perDiem"), 0);
        r.sinceDay = LawCodeRec.lng(m.get("sinceDay"), 0);
        r.lastInspectionDay = LawCodeRec.lng(m.get("lastInspectionDay"), r.sinceDay);
        r.status = LawCodeRec.str(m.get("status"), "ACTIVE");
        r.deaths = (int) LawCodeRec.lng(m.get("deaths"), 0);
        r.escapes = (int) LawCodeRec.lng(m.get("escapes"), 0);
        return r;
    }
}
