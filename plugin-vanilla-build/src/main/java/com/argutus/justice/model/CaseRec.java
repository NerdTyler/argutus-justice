package com.argutus.justice.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * §J4/§J7: one docketed court case, linked to the OffenseRec that
 * charged it. The docket state machine is the §J7 fallback
 * jurisdiction made visible:
 *
 *   OPEN -> AWAITING_HUMAN (a human sentencing authority exists and
 *   the fallback window is running) -> HUMAN_TRIED or
 *   MACHINE_SENTENCED (fallbackBranch names which branch authorized
 *   the Director: the record also carries branch (b) lapses as
 *   WINDOW_LAPSED and branch (a) as NO_AUTHORITY) -> UNDER_REVIEW
 *   (a human reviewer surfaced) -> FINAL. COMBAT_PENDING is the
 *   Warband trial-by-combat detour. ACQUITTED / DISMISSED are
 *   terminal non-conviction states.
 *
 * A MACHINE_SENTENCED case carries machineSentenced=true and is
 * provisional until reviewed (§J7 safeguard 5). A conviction later
 * found wrongful (JusticeMath.wrongfulConviction) sets wrongful and
 * prosecutorStain — the standing flag officials can see (§J4).
 * Probation fields record a suspended sentence: if the probation
 * window lapses clean the case closes; a violation executes the
 * recorded probation term (probationKind + term).
 */
public final class CaseRec {
    public String id;
    public String offenseRecId = "";
    public UUID faction;
    public String accusedKey = "";    // player uuid string, or citizen key from ArgutusNPCs
    public String accusedName = "";
    public String offenseId = "";     // one of LawMath.OFFENSES
    public String severity = "MODERATE";
    public String state = "OPEN";     // OPEN | AWAITING_HUMAN | COMBAT_PENDING | HUMAN_TRIED |
                                      // MACHINE_SENTENCED | UNDER_REVIEW | FINAL | ACQUITTED | DISMISSED
    public long docketedAtMillis;
    public String plea = "";          // "" | guilty | not-guilty | no-contest
    public String verdict = "";       // "" | GUILTY | NOT_GUILTY
    public String sentenceKind = "NONE"; // NONE | FINE | RESTITUTION | LABOR | JAIL | PROBATION |
                                         // EXILE | EXECUTION | OUTLAWRY
    public double fineAmount;
    public int termDays;              // citizen terms are day-based (§J6)
    public int termMinutes;           // player terms are real-time minutes, offline counts (§J5)
    public String decidedBy = "";     // human authority name, or the Director disclosure (§J7)
    public boolean machineSentenced;
    public String fallbackBranch = "NONE"; // NONE | NO_AUTHORITY | WINDOW_LAPSED
    public long decidedAtMillis;
    public boolean wrongful;
    public String prosecutorStain = "";
    public long probationUntilDay;
    public String probationKind = ""; // the sentence kind that executes on violation
    public int probationTermDays;
    public int probationTermMinutes;
    public final Map<String, Boolean> juryVotes = new LinkedHashMap<>(); // juror player uuid -> convict
    // §J14 trial by combat: the demand, the BY COMBAT verdict mark, the R43
    // commutation flag, and the unlawful-refusal flag that holds the case to
    // the machine-trial evidence bar (§J14.7). combatOutcome is "" or
    // ACQUITTED_BY_COMBAT | COMMUTED_TO_LIFE | SEALED_EXECUTED |
    // RETURNED_TO_EVIDENCE | COURT_FORFEIT_ACQUIT.
    public boolean combatDemanded;
    public boolean byCombat;
    public String combatOutcome = "";
    public boolean combatLifeSentence;
    public boolean combatRefusedUnlawfully;
    public String accuserKey = "";    // the demanding accuser in honor classes (§J14.3); "" when none
    public String accuserName = "";

    public CaseRec() {}

    public CaseRec(String id, String offenseRecId, UUID faction, String accusedKey, String accusedName,
                   String offenseId, String severity, long docketedAtMillis) {
        this.id = id; this.offenseRecId = offenseRecId; this.faction = faction;
        this.accusedKey = accusedKey; this.accusedName = accusedName; this.offenseId = offenseId;
        this.severity = severity; this.docketedAtMillis = docketedAtMillis;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("offenseRecId", offenseRecId);
        m.put("faction", String.valueOf(faction));
        m.put("accusedKey", accusedKey);
        m.put("accusedName", accusedName);
        m.put("offenseId", offenseId);
        m.put("severity", severity);
        m.put("state", state);
        m.put("docketedAtMillis", docketedAtMillis);
        m.put("plea", plea);
        m.put("verdict", verdict);
        m.put("sentenceKind", sentenceKind);
        m.put("fineAmount", fineAmount);
        m.put("termDays", termDays);
        m.put("termMinutes", termMinutes);
        m.put("decidedBy", decidedBy);
        m.put("machineSentenced", machineSentenced);
        m.put("fallbackBranch", fallbackBranch);
        m.put("decidedAtMillis", decidedAtMillis);
        m.put("wrongful", wrongful);
        m.put("prosecutorStain", prosecutorStain);
        m.put("probationUntilDay", probationUntilDay);
        m.put("probationKind", probationKind);
        m.put("probationTermDays", probationTermDays);
        m.put("probationTermMinutes", probationTermMinutes);
        m.put("combatDemanded", combatDemanded);
        m.put("byCombat", byCombat);
        m.put("combatOutcome", combatOutcome);
        m.put("combatLifeSentence", combatLifeSentence);
        m.put("combatRefusedUnlawfully", combatRefusedUnlawfully);
        m.put("accuserKey", accuserKey);
        m.put("accuserName", accuserName);
        m.put("juryVotes", new LinkedHashMap<>(juryVotes));
        return m;
    }

    public static CaseRec fromMap(Map<String, Object> m) {
        if (m == null || m.get("id") == null) return null;
        CaseRec r = new CaseRec();
        r.id = String.valueOf(m.get("id"));
        r.offenseRecId = LawCodeRec.str(m.get("offenseRecId"), "");
        try { r.faction = UUID.fromString(String.valueOf(m.get("faction"))); } catch (Exception e) { return null; }
        r.accusedKey = LawCodeRec.str(m.get("accusedKey"), "");
        r.accusedName = LawCodeRec.str(m.get("accusedName"), "");
        r.offenseId = LawCodeRec.str(m.get("offenseId"), "");
        r.severity = LawCodeRec.str(m.get("severity"), "MODERATE");
        r.state = LawCodeRec.str(m.get("state"), "OPEN");
        r.docketedAtMillis = LawCodeRec.lng(m.get("docketedAtMillis"), 0);
        r.plea = LawCodeRec.str(m.get("plea"), "");
        r.verdict = LawCodeRec.str(m.get("verdict"), "");
        r.sentenceKind = LawCodeRec.str(m.get("sentenceKind"), "NONE");
        r.fineAmount = OffenseRec.dbl(m.get("fineAmount"), 0);
        r.termDays = (int) LawCodeRec.lng(m.get("termDays"), 0);
        r.termMinutes = (int) LawCodeRec.lng(m.get("termMinutes"), 0);
        r.decidedBy = LawCodeRec.str(m.get("decidedBy"), "");
        r.machineSentenced = Boolean.TRUE.equals(m.get("machineSentenced"));
        r.fallbackBranch = LawCodeRec.str(m.get("fallbackBranch"), "NONE");
        r.decidedAtMillis = LawCodeRec.lng(m.get("decidedAtMillis"), 0);
        r.wrongful = Boolean.TRUE.equals(m.get("wrongful"));
        r.prosecutorStain = LawCodeRec.str(m.get("prosecutorStain"), "");
        r.probationUntilDay = LawCodeRec.lng(m.get("probationUntilDay"), 0);
        r.probationKind = LawCodeRec.str(m.get("probationKind"), "");
        r.probationTermDays = (int) LawCodeRec.lng(m.get("probationTermDays"), 0);
        r.probationTermMinutes = (int) LawCodeRec.lng(m.get("probationTermMinutes"), 0);
        r.combatDemanded = Boolean.TRUE.equals(m.get("combatDemanded"));
        r.byCombat = Boolean.TRUE.equals(m.get("byCombat"));
        r.combatOutcome = LawCodeRec.str(m.get("combatOutcome"), "");
        r.combatLifeSentence = Boolean.TRUE.equals(m.get("combatLifeSentence"));
        r.combatRefusedUnlawfully = Boolean.TRUE.equals(m.get("combatRefusedUnlawfully"));
        r.accuserKey = LawCodeRec.str(m.get("accuserKey"), "");
        r.accuserName = LawCodeRec.str(m.get("accuserName"), "");
        if (m.get("juryVotes") instanceof Map<?, ?> map) for (Map.Entry<?, ?> e : map.entrySet())
            r.juryVotes.put(String.valueOf(e.getKey()), Boolean.TRUE.equals(e.getValue()));
        return r;
    }
}
