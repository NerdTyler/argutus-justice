package com.argutus.justice.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * §J6/§J13: one holding facility — one system, three tiers
 * (PrisonMath.Facility capacities/security): JAIL (any claim, ~4,
 * short holds), STOCKADE (wartime field variant, POWs only), PRISON
 * (Town-tier+ dedicated building, ~16+, long terms and POW camps).
 *
 * The operator is either a FACTION (ownerId = faction uuid,
 * clientFaction null) or a COMPANY running a private prison under
 * contract (ownerId = company uuid, clientFaction = the sentencing
 * faction whose prisoners are held — the company holds bodies, it
 * never judges, JusticeMath.companyMaySentence).
 *
 * The operating stats are the transparency the system is policed by
 * (§J6/§J13): alertness (rises on discovered escape attempts, decays
 * over weeks), corruption (bribery exposure; a leader AUDIT resets
 * it), riotPressure (PrisonMath.riotPressure), deathsInCustody and
 * escapes — the ledgers inspections read their truth from.
 * x/y/z + claimKey locate the designated cell/door point in world.
 */
public final class FacilityRec {
    public String id;
    public String operatorKind = "FACTION"; // FACTION | COMPANY
    public UUID ownerId;                    // faction uuid, or company uuid when operatorKind=COMPANY
    public UUID clientFaction;              // company facilities only; null for faction facilities
    public String tier = "JAIL";            // JAIL | STOCKADE | PRISON
    public String world = "";
    public int x, y, z;
    public String claimKey = "";            // "world:x:z" chunk key the facility stands in
    public int alertness;
    public double corruption;
    public boolean laborTermsConceded;
    public long lastAuditDay;
    public int deathsInCustody;
    public int escapes;
    public double riotPressure;
    public int guardsAssigned;
    public boolean fedToday;
    public String status = "ACTIVE";        // ACTIVE | CLOSED

    public FacilityRec() {}

    public FacilityRec(String id, String operatorKind, UUID ownerId, String tier,
                       String world, int x, int y, int z, String claimKey) {
        this.id = id; this.operatorKind = operatorKind; this.ownerId = ownerId; this.tier = tier;
        this.world = world; this.x = x; this.y = y; this.z = z; this.claimKey = claimKey;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("operatorKind", operatorKind);
        m.put("ownerId", String.valueOf(ownerId));
        m.put("clientFaction", clientFaction == null ? "" : String.valueOf(clientFaction));
        m.put("tier", tier);
        m.put("world", world);
        m.put("x", x);
        m.put("y", y);
        m.put("z", z);
        m.put("claimKey", claimKey);
        m.put("alertness", alertness);
        m.put("corruption", corruption);
        m.put("laborTermsConceded", laborTermsConceded);
        m.put("lastAuditDay", lastAuditDay);
        m.put("deathsInCustody", deathsInCustody);
        m.put("escapes", escapes);
        m.put("riotPressure", riotPressure);
        m.put("guardsAssigned", guardsAssigned);
        m.put("fedToday", fedToday);
        m.put("status", status);
        return m;
    }

    public static FacilityRec fromMap(Map<String, Object> m) {
        if (m == null || m.get("id") == null) return null;
        FacilityRec r = new FacilityRec();
        r.id = String.valueOf(m.get("id"));
        r.operatorKind = LawCodeRec.str(m.get("operatorKind"), "FACTION");
        try { r.ownerId = UUID.fromString(String.valueOf(m.get("ownerId"))); } catch (Exception e) { return null; }
        String client = LawCodeRec.str(m.get("clientFaction"), "");
        if (!client.isEmpty()) {
            try { r.clientFaction = UUID.fromString(client); } catch (Exception e) { r.clientFaction = null; }
        }
        r.tier = LawCodeRec.str(m.get("tier"), "JAIL");
        r.world = LawCodeRec.str(m.get("world"), "");
        r.x = (int) LawCodeRec.lng(m.get("x"), 0);
        r.y = (int) LawCodeRec.lng(m.get("y"), 0);
        r.z = (int) LawCodeRec.lng(m.get("z"), 0);
        r.claimKey = LawCodeRec.str(m.get("claimKey"), "");
        r.alertness = (int) LawCodeRec.lng(m.get("alertness"), 0);
        r.corruption = OffenseRec.dbl(m.get("corruption"), 0);
        r.laborTermsConceded = Boolean.TRUE.equals(m.get("laborTermsConceded"));
        r.lastAuditDay = LawCodeRec.lng(m.get("lastAuditDay"), 0);
        r.deathsInCustody = (int) LawCodeRec.lng(m.get("deathsInCustody"), 0);
        r.escapes = (int) LawCodeRec.lng(m.get("escapes"), 0);
        r.riotPressure = OffenseRec.dbl(m.get("riotPressure"), 0);
        r.guardsAssigned = (int) LawCodeRec.lng(m.get("guardsAssigned"), 0);
        r.fedToday = Boolean.TRUE.equals(m.get("fedToday"));
        r.status = LawCodeRec.str(m.get("status"), "ACTIVE");
        return r;
    }
}
