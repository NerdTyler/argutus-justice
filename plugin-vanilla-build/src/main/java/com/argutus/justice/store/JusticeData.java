package com.argutus.justice.store;

import com.argutus.justice.model.BoutRec;
import com.argutus.justice.model.CaseRec;
import com.argutus.justice.model.ChampionRec;
import com.argutus.justice.model.ContractRec;
import com.argutus.justice.model.CustodyRec;
import com.argutus.justice.model.FacilityRec;
import com.argutus.justice.model.LawCodeRec;
import com.argutus.justice.model.OathRec;
import com.argutus.justice.model.OffenseRec;
import com.argutus.justice.model.PetitionRec;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The whole Justice state as a pure in-memory model (no Bukkit types)
 * so the codec and the managers' bookkeeping stay unit-testable.
 * JusticeStore persists it to justice.yml (§J1: Justice owns law
 * codes, evidence, warrants, the docket, sentences/records,
 * facilities and the custody ledger).
 *
 * String ledgers (house pattern):
 *   ledger:       public sentence/event ledger lines (§J5: sentences
 *                 are public ledger records; §J9 gazette-tier events)
 *   deathsLedger: deaths in custody, ALWAYS ledgered with cause (§J6)
 *   importedKeys: §J1 migration markers — keys of NPCs prisoner
 *                 records already imported, so catch-up never
 *                 double-imports a hold
 *   oathBreaks:   subjectKey -> count of broken parole oaths, the
 *                 ledgered dishonor PrisonMath.petitionCredibility
 *                 discounts future petitions by (§J6)
 */
public final class JusticeData {
    public final List<LawCodeRec> lawCodes = new ArrayList<>();
    public final List<OffenseRec> offenses = new ArrayList<>();
    public final List<CaseRec> cases = new ArrayList<>();
    public final List<CustodyRec> custody = new ArrayList<>();
    public final List<FacilityRec> facilities = new ArrayList<>();
    public final List<PetitionRec> petitions = new ArrayList<>();
    public final List<OathRec> oaths = new ArrayList<>();
    public final List<ContractRec> contracts = new ArrayList<>();
    public final List<BoutRec> bouts = new ArrayList<>();
    public final List<ChampionRec> champions = new ArrayList<>();
    /** §J14.8: subjectKey -> millis of the accused's last LOST bout (the personal demand cooldown). */
    public final Map<String, Long> combatLossAt = new LinkedHashMap<>();

    public final List<String> ledger = new ArrayList<>();
    public final List<String> deathsLedger = new ArrayList<>();
    public final List<String> importedKeys = new ArrayList<>();
    public final Map<String, Integer> oathBreaks = new LinkedHashMap<>();
    /** 1.1.15 route-all-sinks: named justice purses — "works:<factionUuid>"
     *  (jurisdiction works fund, the documented prison-food seller),
     *  "auditors:<factionUuid>", "guard:<facilityId>" (guard purse),
     *  "heir:<subjectKey>" (champion household). Additive. */
    public final Map<String, Double> justiceFunds = new LinkedHashMap<>();
    /** 1.1.15: queued payouts/obligations — "kind|target|amount|source|reason|day".
     *  kind FACTION|PLAYER|CITIZEN|COMPANY|FUND. source="" = already debited,
     *  held for the target; source=<factionUuid> = obligation, debit it first
     *  on retry. Retried daily; never a silent burn. */
    public final List<String> pendingPayouts = new ArrayList<>();

    public double fundOf(String key) { return justiceFunds.getOrDefault(key, 0.0); }
    public void creditFund(String key, double amount) {
        if (key == null || amount <= 0) return;
        justiceFunds.merge(key, amount, Double::sum);
    }
    public void queuePayout(String kind, String target, double amount, String source, String reason, long day) {
        if (amount <= 0) return;
        pendingPayouts.add(kind + "|" + target + "|" + amount + "|" + (source == null ? "" : source)
                + "|" + String.valueOf(reason).replace('|','/') + "|" + day);
    }

    public String lastDailyDate = "";
    public boolean catchUpDone;
    /** §J17: the persistent law-shard migration marker. Once true, law
     *  codes live ONLY in the shared shards (SharedLawCodes) and the
     *  local justice.yml lawCodes section stays empty — this list then
     *  holds only the in-memory cache of the shard picture. */
    public boolean lawShardsMigrated;
    public int offenseSeq, caseSeq, custodySeq, facilitySeq, petitionSeq, contractSeq, boutSeq, championSeq;

    // ---- lookups ----

    public LawCodeRec lawCodeOf(UUID factionId) {
        if (factionId == null) return null;
        for (LawCodeRec r : lawCodes) if (factionId.equals(r.faction)) return r;
        return null;
    }

    public OffenseRec offenseById(String id) {
        if (id == null) return null;
        for (OffenseRec r : offenses) if (id.equals(r.id)) return r;
        return null;
    }

    public CaseRec caseById(String id) {
        if (id == null) return null;
        for (CaseRec r : cases) if (id.equals(r.id)) return r;
        return null;
    }

    public CustodyRec custodyById(String id) {
        if (id == null) return null;
        for (CustodyRec r : custody) if (id.equals(r.id)) return r;
        return null;
    }

    public FacilityRec facilityById(String id) {
        if (id == null) return null;
        for (FacilityRec r : facilities) if (id.equals(r.id)) return r;
        return null;
    }

    public PetitionRec petitionById(String id) {
        if (id == null) return null;
        for (PetitionRec r : petitions) if (id.equals(r.id)) return r;
        return null;
    }

    public ContractRec contractById(String id) {
        if (id == null) return null;
        for (ContractRec r : contracts) if (id.equals(r.id)) return r;
        return null;
    }

    public BoutRec boutById(String id) {
        if (id == null) return null;
        for (BoutRec r : bouts) if (id.equals(r.id)) return r;
        return null;
    }

    /** The latest bout recorded for a case (a case carries at most one demand ever, §J14.3). */
    public BoutRec boutForCase(String caseId) {
        if (caseId == null) return null;
        BoutRec found = null;
        for (BoutRec r : bouts) if (caseId.equals(r.caseId)) found = r;
        return found;
    }

    /** The case's live bout, if the demand is still in play (machine sentencing suspends on it, §J14.9). */
    public BoutRec activeBoutForCase(String caseId) {
        BoutRec r = boutForCase(caseId);
        return r != null && r.isActive() ? r : null;
    }

    public ChampionRec championOf(UUID factionId, String subjectKey) {
        if (factionId == null || subjectKey == null) return null;
        for (ChampionRec r : champions)
            if (factionId.equals(r.faction) && subjectKey.equals(r.subjectKey)) return r;
        return null;
    }

    /** The faction's standing champion (§J14.4): the court's default sword. */
    public ChampionRec standingChampion(UUID factionId) {
        if (factionId == null) return null;
        for (ChampionRec r : champions) if (factionId.equals(r.faction) && r.standing) return r;
        return null;
    }

    public List<BoutRec> boutsOf(UUID factionId) {
        List<BoutRec> out = new ArrayList<>();
        if (factionId == null) return out;
        for (BoutRec r : bouts) if (factionId.equals(r.faction)) out.add(r);
        return out;
    }

    /** The subject's live hold, if any — HELD only (an ESCAPED record is history, not custody). */
    public CustodyRec activeCustodyOf(String subjectKey) {
        if (subjectKey == null) return null;
        for (CustodyRec r : custody)
            if (subjectKey.equals(r.subjectKey) && "HELD".equals(r.status)) return r;
        return null;
    }

    public List<CustodyRec> custodyInFacility(String facilityId) {
        List<CustodyRec> out = new ArrayList<>();
        if (facilityId == null) return out;
        for (CustodyRec r : custody) if (facilityId.equals(r.facilityId)) out.add(r);
        return out;
    }

    /**
     * Every custody record grouped by its facility id, in ONE pass
     * (1.1.9): the daily facility/contract passes and the prison
     * panels used to rescan the whole custody list once per facility
     * via {@link #custodyInFacility} — O(facilities × custody). Group
     * order inside each bucket is custody-list order, exactly as
     * custodyInFacility returns it; records with a null facility id
     * sit under the null key, where no facility lookup ever reads.
     */
    public Map<String, List<CustodyRec>> custodyByFacility() {
        Map<String, List<CustodyRec>> out = new LinkedHashMap<>();
        for (CustodyRec r : custody) out.computeIfAbsent(r.facilityId, k -> new ArrayList<>()).add(r);
        return out;
    }

    public List<CustodyRec> custodyHeldBy(UUID factionId) {
        List<CustodyRec> out = new ArrayList<>();
        if (factionId == null) return out;
        for (CustodyRec r : custody) if (factionId.equals(r.holderFaction)) out.add(r);
        return out;
    }

    public List<CaseRec> casesOf(UUID factionId) {
        List<CaseRec> out = new ArrayList<>();
        if (factionId == null) return out;
        for (CaseRec r : cases) if (factionId.equals(r.faction)) out.add(r);
        return out;
    }

    public List<OffenseRec> offensesOf(UUID factionId) {
        List<OffenseRec> out = new ArrayList<>();
        if (factionId == null) return out;
        for (OffenseRec r : offenses) if (factionId.equals(r.faction)) out.add(r);
        return out;
    }

    public List<PetitionRec> petitionsFor(String custodyId) {
        List<PetitionRec> out = new ArrayList<>();
        if (custodyId == null) return out;
        for (PetitionRec r : petitions) if (custodyId.equals(r.custodyId)) out.add(r);
        return out;
    }

    /**
     * The subject's standing parole oath: the LAST unbroken oath on
     * record for the key (the most recently sworn). Expiry is a
     * caller check — compare expiresDay against the current epoch
     * day; this pure lookup carries no clock.
     */
    public OathRec oathOf(String subjectKey) {
        if (subjectKey == null) return null;
        OathRec found = null;
        for (OathRec r : oaths) if (subjectKey.equals(r.subjectKey) && !r.broken) found = r;
        return found;
    }

    // ---- codec ----

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        List<Map<String, Object>> l1 = new ArrayList<>(); lawCodes.forEach(r -> l1.add(r.toMap())); m.put("lawCodes", l1);
        List<Map<String, Object>> l2 = new ArrayList<>(); offenses.forEach(r -> l2.add(r.toMap())); m.put("offenses", l2);
        List<Map<String, Object>> l3 = new ArrayList<>(); cases.forEach(r -> l3.add(r.toMap())); m.put("cases", l3);
        List<Map<String, Object>> l4 = new ArrayList<>(); custody.forEach(r -> l4.add(r.toMap())); m.put("custody", l4);
        List<Map<String, Object>> l5 = new ArrayList<>(); facilities.forEach(r -> l5.add(r.toMap())); m.put("facilities", l5);
        List<Map<String, Object>> l6 = new ArrayList<>(); petitions.forEach(r -> l6.add(r.toMap())); m.put("petitions", l6);
        List<Map<String, Object>> l7 = new ArrayList<>(); oaths.forEach(r -> l7.add(r.toMap())); m.put("oaths", l7);
        List<Map<String, Object>> l8 = new ArrayList<>(); contracts.forEach(r -> l8.add(r.toMap())); m.put("contracts", l8);
        List<Map<String, Object>> l9 = new ArrayList<>(); bouts.forEach(r -> l9.add(r.toMap())); m.put("bouts", l9);
        List<Map<String, Object>> l10 = new ArrayList<>(); champions.forEach(r -> l10.add(r.toMap())); m.put("champions", l10);
        m.put("combatLossAt", new LinkedHashMap<>(combatLossAt));
        m.put("ledger", new ArrayList<>(ledger));
        m.put("deathsLedger", new ArrayList<>(deathsLedger));
        m.put("importedKeys", new ArrayList<>(importedKeys));
        m.put("oathBreaks", new LinkedHashMap<>(oathBreaks));
        m.put("justiceFunds", new LinkedHashMap<>(justiceFunds));
        m.put("pendingPayouts", new ArrayList<>(pendingPayouts));
        m.put("lastDailyDate", lastDailyDate);
        m.put("catchUpDone", catchUpDone);
        m.put("lawShardsMigrated", lawShardsMigrated);
        m.put("offenseSeq", offenseSeq);
        m.put("caseSeq", caseSeq);
        m.put("custodySeq", custodySeq);
        m.put("facilitySeq", facilitySeq);
        m.put("petitionSeq", petitionSeq);
        m.put("contractSeq", contractSeq);
        m.put("boutSeq", boutSeq);
        m.put("championSeq", championSeq);
        return m;
    }

    public static JusticeData fromMap(Map<String, Object> m) {
        JusticeData d = new JusticeData();
        if (m == null) return d;
        for (Map<String, Object> r : mapList(m.get("lawCodes"))) { LawCodeRec x = LawCodeRec.fromMap(r); if (x != null) d.lawCodes.add(x); }
        for (Map<String, Object> r : mapList(m.get("offenses"))) { OffenseRec x = OffenseRec.fromMap(r); if (x != null) d.offenses.add(x); }
        for (Map<String, Object> r : mapList(m.get("cases"))) { CaseRec x = CaseRec.fromMap(r); if (x != null) d.cases.add(x); }
        for (Map<String, Object> r : mapList(m.get("custody"))) { CustodyRec x = CustodyRec.fromMap(r); if (x != null) d.custody.add(x); }
        for (Map<String, Object> r : mapList(m.get("facilities"))) { FacilityRec x = FacilityRec.fromMap(r); if (x != null) d.facilities.add(x); }
        for (Map<String, Object> r : mapList(m.get("petitions"))) { PetitionRec x = PetitionRec.fromMap(r); if (x != null) d.petitions.add(x); }
        for (Map<String, Object> r : mapList(m.get("oaths"))) { OathRec x = OathRec.fromMap(r); if (x != null) d.oaths.add(x); }
        for (Map<String, Object> r : mapList(m.get("contracts"))) { ContractRec x = ContractRec.fromMap(r); if (x != null) d.contracts.add(x); }
        for (Map<String, Object> r : mapList(m.get("bouts"))) { BoutRec x = BoutRec.fromMap(r); if (x != null) d.bouts.add(x); }
        for (Map<String, Object> r : mapList(m.get("champions"))) { ChampionRec x = ChampionRec.fromMap(r); if (x != null) d.champions.add(x); }
        if (m.get("combatLossAt") instanceof Map<?, ?> map) for (var e : map.entrySet())
            if (e.getValue() instanceof Number n) d.combatLossAt.put(String.valueOf(e.getKey()), n.longValue());
        strList(m.get("ledger"), d.ledger);
        strList(m.get("deathsLedger"), d.deathsLedger);
        strList(m.get("importedKeys"), d.importedKeys);
        if (m.get("oathBreaks") instanceof Map<?, ?> map) for (var e : map.entrySet())
            if (e.getValue() instanceof Number n) d.oathBreaks.put(String.valueOf(e.getKey()), n.intValue());
        if (m.get("justiceFunds") instanceof Map<?, ?> map) for (var e : map.entrySet())
            if (e.getValue() instanceof Number n) d.justiceFunds.put(String.valueOf(e.getKey()), n.doubleValue());
        strList(m.get("pendingPayouts"), d.pendingPayouts);
        d.lastDailyDate = m.get("lastDailyDate") == null ? "" : String.valueOf(m.get("lastDailyDate"));
        d.catchUpDone = Boolean.TRUE.equals(m.get("catchUpDone"));
        d.lawShardsMigrated = Boolean.TRUE.equals(m.get("lawShardsMigrated"));
        d.offenseSeq = intOf(m.get("offenseSeq"));
        d.caseSeq = intOf(m.get("caseSeq"));
        d.custodySeq = intOf(m.get("custodySeq"));
        d.facilitySeq = intOf(m.get("facilitySeq"));
        d.petitionSeq = intOf(m.get("petitionSeq"));
        d.contractSeq = intOf(m.get("contractSeq"));
        d.boutSeq = intOf(m.get("boutSeq"));
        d.championSeq = intOf(m.get("championSeq"));
        return d;
    }

    private static int intOf(Object o) { return o instanceof Number n ? n.intValue() : 0; }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> mapList(Object o) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (o instanceof List<?> l) for (Object e : l) if (e instanceof Map<?, ?>) out.add((Map<String, Object>) e);
        return out;
    }

    private static void strList(Object o, List<String> into) {
        if (o instanceof List<?> l) for (Object e : l) if (e != null) into.add(String.valueOf(e));
    }
}
