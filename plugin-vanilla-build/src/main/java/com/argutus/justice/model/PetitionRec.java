package com.argutus.justice.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * §J6 NEGOTIATION: one petition from a prisoner's release panel,
 * filed against a CustodyRec. Channels: OWN_FACTION (ransom / rescue
 * / negotiation requests, one-click leader actions in /f), CAPTOR
 * (the holderFaction named here — payment, a labor pledge, an
 * information offer, or an oath of parole), and FAITH (co-religionist
 * factions and the priesthood intercede; Theocracies weigh it
 * heavily). Kinds: PAYMENT | LABOR_PLEDGE | INFO_OFFER |
 * PAROLE_OATH | EXCHANGE | RELEASE. amount carries the money on the
 * table where the kind has one (0 otherwise); text is the prisoner's
 * own words / the pledge terms.
 */
public final class PetitionRec {
    public String id;
    public String custodyId = "";
    public UUID holderFaction;              // the faction petitioned (usually the captor)
    public String channel = "CAPTOR";       // OWN_FACTION | CAPTOR | FAITH
    public String kind = "RELEASE";         // PAYMENT | LABOR_PLEDGE | INFO_OFFER | PAROLE_OATH | EXCHANGE | RELEASE
    public double amount;
    public String text = "";
    public String status = "PENDING";       // PENDING | ACCEPTED | REFUSED
    public long createdDay;

    public PetitionRec() {}

    public PetitionRec(String id, String custodyId, UUID holderFaction, String channel,
                       String kind, double amount, String text, long createdDay) {
        this.id = id; this.custodyId = custodyId; this.holderFaction = holderFaction;
        this.channel = channel; this.kind = kind; this.amount = amount;
        this.text = text; this.createdDay = createdDay;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("custodyId", custodyId);
        m.put("holderFaction", String.valueOf(holderFaction));
        m.put("channel", channel);
        m.put("kind", kind);
        m.put("amount", amount);
        m.put("text", text);
        m.put("status", status);
        m.put("createdDay", createdDay);
        return m;
    }

    public static PetitionRec fromMap(Map<String, Object> m) {
        if (m == null || m.get("id") == null) return null;
        PetitionRec r = new PetitionRec();
        r.id = String.valueOf(m.get("id"));
        r.custodyId = LawCodeRec.str(m.get("custodyId"), "");
        try { r.holderFaction = UUID.fromString(String.valueOf(m.get("holderFaction"))); } catch (Exception e) { return null; }
        r.channel = LawCodeRec.str(m.get("channel"), "CAPTOR");
        r.kind = LawCodeRec.str(m.get("kind"), "RELEASE");
        r.amount = OffenseRec.dbl(m.get("amount"), 0);
        r.text = LawCodeRec.str(m.get("text"), "");
        r.status = LawCodeRec.str(m.get("status"), "PENDING");
        r.createdDay = LawCodeRec.lng(m.get("createdDay"), 0);
        return r;
    }
}
