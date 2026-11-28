package com.argutus.justice.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * §J14.4: one champion's record in a faction — the standing-champion
 * posting (alongside the §J3 Sheriff desk) and the renown ledger.
 * Champion renown accrues on the same fame ledger idea as the
 * Tournaments §T8 record: wins/losses here ARE the court-dress fame
 * of the person the whole server knows by name.
 *
 * standingConsent is the blanket consent a standing champion gives
 * the office — it covers ordinary bouts only. It NEVER covers a
 * capital bout (R44): a death bout takes fresh, capital-aware,
 * per-bout consent, recorded on the BoutRec itself.
 * Withdrawals are recorded (§J14.4): visible to officials, a pattern
 * is reputation.
 */
public final class ChampionRec {
    public String id;
    public UUID faction;
    public String subjectKey = "";   // player uuid string, or citizen key from ArgutusNPCs
    public String subjectName = "";
    public String kind = "PLAYER";   // PLAYER | CITIZEN
    public boolean standing;         // holds the faction's Champion posting
    public boolean standingConsent;  // blanket consent to ordinary bouts as the court's sword
    public int wins;
    public int losses;
    public int withdrawals;
    public long lastBoutAtMillis;

    public ChampionRec() {}

    public ChampionRec(String id, UUID faction, String subjectKey, String subjectName, String kind) {
        this.id = id; this.faction = faction; this.subjectKey = subjectKey;
        this.subjectName = subjectName; this.kind = kind;
    }

    /** Renown: wins weigh, losses and withdrawals tell against — the §T8 fame shape, court dress. */
    public int renown() { return wins * 10 - losses * 3 - withdrawals * 2; }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("faction", String.valueOf(faction));
        m.put("subjectKey", subjectKey);
        m.put("subjectName", subjectName);
        m.put("kind", kind);
        m.put("standing", standing);
        m.put("standingConsent", standingConsent);
        m.put("wins", wins);
        m.put("losses", losses);
        m.put("withdrawals", withdrawals);
        m.put("lastBoutAtMillis", lastBoutAtMillis);
        return m;
    }

    public static ChampionRec fromMap(Map<String, Object> m) {
        if (m == null || m.get("id") == null) return null;
        ChampionRec r = new ChampionRec();
        r.id = String.valueOf(m.get("id"));
        try { r.faction = UUID.fromString(String.valueOf(m.get("faction"))); } catch (Exception e) { return null; }
        r.subjectKey = LawCodeRec.str(m.get("subjectKey"), "");
        r.subjectName = LawCodeRec.str(m.get("subjectName"), "");
        r.kind = LawCodeRec.str(m.get("kind"), "PLAYER");
        r.standing = Boolean.TRUE.equals(m.get("standing"));
        r.standingConsent = Boolean.TRUE.equals(m.get("standingConsent"));
        r.wins = (int) LawCodeRec.lng(m.get("wins"), 0);
        r.losses = (int) LawCodeRec.lng(m.get("losses"), 0);
        r.withdrawals = (int) LawCodeRec.lng(m.get("withdrawals"), 0);
        r.lastBoutAtMillis = LawCodeRec.lng(m.get("lastBoutAtMillis"), 0);
        return r;
    }
}
