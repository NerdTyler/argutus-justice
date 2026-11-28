package com.argutus.justice.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * §J14: one trial-by-combat bout — the demand, the wager, the
 * champions, the consents, the schedule and the referee's result.
 * The verdict by combat REPLACES the evidence verdict; it is not an
 * appeal. A CRIMINAL bout hangs off a CaseRec (caseId set); a CIVIL
 * bout (R42 Republic arbitration / Anarchist circle) stands alone
 * with caseId "" and the two parties in the accuser/accused slots.
 *
 * State machine (transitions enforced by {@link #transition}):
 *
 *   DEMANDED -> AWAITING_COURT (accused confirms the informed wager)
 *   DEMANDED -> WITHDRAWN (the demander takes it back — spent)
 *   AWAITING_COURT -> SCHEDULED (both sides fielded + consented,
 *                                bond/vote/blessing gates read)
 *   AWAITING_COURT -> REFUSED_LAWFUL | REFUSED_UNLAWFUL (the court answers no)
 *   AWAITING_COURT -> UNANSWERED (the answer window lapsed, §J14.4)
 *   AWAITING_COURT -> WITHDRAWN (a champion withdraws — the demand
 *                                fails back to the evidence track)
 *   SCHEDULED -> RESOLVED (the referee's result is in)
 *   SCHEDULED -> DRAWN (clock decision tie — the god gave no answer)
 *   SCHEDULED -> FORFEIT_ACCUSED | FORFEIT_COURT (a side did not come)
 *
 * Consent is recorded PER BOUT and per fighter (§J14.4): the consent
 * fields carry the bout id they were given for and whether the
 * consent was CAPITAL-AWARE — a standing/blanket consent never
 * covers a death bout (R44, CombatMath.consentCovers reads them).
 */
public final class BoutRec {
    public String id;
    public String caseId = "";        // "" for a civil bout
    public UUID faction;              // the trying faction (civil: the arbitrating faction)
    public String kind = "CRIMINAL";  // CRIMINAL | CIVIL
    public String state = "DEMANDED"; // see the state machine above
    public String demandedBy = "ACCUSED"; // ACCUSED | ACCUSER
    public String demandOrigin = "HUMAN"; // HUMAN | CITIZEN — the Director may schedule either, originate neither (§J14.9)
    public long demandedAtMillis;
    public long answerByMillis;       // court must field a side by here (§J14.4)
    public long scheduledForMillis;   // when the bout is set to be fought
    public long resolvedAtMillis;

    public String offenseId = "";     // criminal: the charged offense; civil: "civil-dispute"
    public String severity = "MODERATE";
    public String dispute = "";       // civil: the matter under arbitration

    // The accused's side (civil: party B, the respondent).
    public String accusedKey = "";
    public String accusedName = "";
    public String accusedChampionKey = "";   // "" = fights personally (championKind SELF)
    public String accusedChampionName = "";
    public String accusedChampionKind = "SELF"; // SELF | PLAYER | CITIZEN | MERCENARY
    public String accusedChampionBand = "";     // MERCENARY: the §29 band's name
    public String accusedConsentBoutId = "";    // consent recorded for THIS bout id
    public boolean accusedConsentCapitalAware;
    public String accusedChampConsentBoutId = "";
    public boolean accusedChampConsentCapitalAware;

    // The court's side (civil: party A, the claimant — always personal).
    public String accuserKey = "";    // criminal honor demands: the accuser; civil: party A
    public String accuserName = "";
    public String courtChampionKey = "";
    public String courtChampionName = "";
    public String courtChampionKind = "SELF";
    public String courtChampionBand = "";
    public String accuserConsentBoutId = "";    // civil party A / anarchist accuser consent
    public boolean accuserConsentCapitalAware;
    public String courtChampConsentBoutId = "";
    public boolean courtChampConsentCapitalAware;

    // The informed wager (§J14.3): the sealed sentence, recorded BEFORE the demand confirms.
    public String sealedKind = "NONE";
    public double sealedFine;
    public int sealedTermDays;
    public int sealedTermMinutes;
    public boolean sealedDeath;
    public double evidenceShown;

    public boolean capitalBout;       // §J14.10 Reading B: CAPITAL + config -> fought to the death
    public double bondPosted;         // Oligarchy SERIOUS/CAPITAL bond (§J14.2)
    public String assemblyVote = "";  // Collective: "" | APPROVED | REFUSED (§J14.2)
    public String blessedBy = "";     // §J14.5 officiant (a Theocracy bout does not proceed unblessed)
    public String presidedBy = "";    // "" | HUMAN | NPC_JUDGE — never DIRECTOR (§J14.9, R45)
    public String judgeName = "";
    public String refusalGrounds = "";
    public String result = "";        // ACCUSED_WIN | ACCUSED_LOSS | DRAW | ACCUSED_NO_SHOW | COURT_NO_SHOW
    public String outcome = "";       // CombatMath.Outcome name, once resolved
    public String notes = "";

    private static final Map<String, Set<String>> LEGAL = Map.of(
            "DEMANDED", Set.of("AWAITING_COURT", "SCHEDULED", "WITHDRAWN"),
            "AWAITING_COURT", Set.of("SCHEDULED", "REFUSED_LAWFUL", "REFUSED_UNLAWFUL", "UNANSWERED", "WITHDRAWN"),
            "SCHEDULED", Set.of("RESOLVED", "DRAWN", "FORFEIT_ACCUSED", "FORFEIT_COURT", "WITHDRAWN"));

    public BoutRec() {}

    public BoutRec(String id, String caseId, UUID faction, String kind, long demandedAtMillis) {
        this.id = id; this.caseId = caseId; this.faction = faction; this.kind = kind;
        this.demandedAtMillis = demandedAtMillis;
    }

    public boolean isTerminal() {
        return switch (state) {
            case "RESOLVED", "DRAWN", "FORFEIT_ACCUSED", "FORFEIT_COURT",
                 "REFUSED_LAWFUL", "REFUSED_UNLAWFUL", "UNANSWERED", "WITHDRAWN" -> true;
            default -> false;
        };
    }

    /** Active = the demand is live: lodged, awaiting the court, or scheduled. Machine sentencing suspends on these (§J14.9). */
    public boolean isActive() { return !isTerminal(); }

    public boolean canTransition(String to) {
        Set<String> allowed = LEGAL.get(state);
        return allowed != null && allowed.contains(to);
    }

    public boolean transition(String to) {
        if (!canTransition(to)) return false;
        state = to;
        return true;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("caseId", caseId);
        m.put("faction", String.valueOf(faction));
        m.put("kind", kind);
        m.put("state", state);
        m.put("demandedBy", demandedBy);
        m.put("demandOrigin", demandOrigin);
        m.put("demandedAtMillis", demandedAtMillis);
        m.put("answerByMillis", answerByMillis);
        m.put("scheduledForMillis", scheduledForMillis);
        m.put("resolvedAtMillis", resolvedAtMillis);
        m.put("offenseId", offenseId);
        m.put("severity", severity);
        m.put("dispute", dispute);
        m.put("accusedKey", accusedKey);
        m.put("accusedName", accusedName);
        m.put("accusedChampionKey", accusedChampionKey);
        m.put("accusedChampionName", accusedChampionName);
        m.put("accusedChampionKind", accusedChampionKind);
        m.put("accusedChampionBand", accusedChampionBand);
        m.put("accusedConsentBoutId", accusedConsentBoutId);
        m.put("accusedConsentCapitalAware", accusedConsentCapitalAware);
        m.put("accusedChampConsentBoutId", accusedChampConsentBoutId);
        m.put("accusedChampConsentCapitalAware", accusedChampConsentCapitalAware);
        m.put("accuserKey", accuserKey);
        m.put("accuserName", accuserName);
        m.put("courtChampionKey", courtChampionKey);
        m.put("courtChampionName", courtChampionName);
        m.put("courtChampionKind", courtChampionKind);
        m.put("courtChampionBand", courtChampionBand);
        m.put("accuserConsentBoutId", accuserConsentBoutId);
        m.put("accuserConsentCapitalAware", accuserConsentCapitalAware);
        m.put("courtChampConsentBoutId", courtChampConsentBoutId);
        m.put("courtChampConsentCapitalAware", courtChampConsentCapitalAware);
        m.put("sealedKind", sealedKind);
        m.put("sealedFine", sealedFine);
        m.put("sealedTermDays", sealedTermDays);
        m.put("sealedTermMinutes", sealedTermMinutes);
        m.put("sealedDeath", sealedDeath);
        m.put("evidenceShown", evidenceShown);
        m.put("capitalBout", capitalBout);
        m.put("bondPosted", bondPosted);
        m.put("assemblyVote", assemblyVote);
        m.put("blessedBy", blessedBy);
        m.put("presidedBy", presidedBy);
        m.put("judgeName", judgeName);
        m.put("refusalGrounds", refusalGrounds);
        m.put("result", result);
        m.put("outcome", outcome);
        m.put("notes", notes);
        return m;
    }

    public static BoutRec fromMap(Map<String, Object> m) {
        if (m == null || m.get("id") == null) return null;
        BoutRec r = new BoutRec();
        r.id = String.valueOf(m.get("id"));
        r.caseId = LawCodeRec.str(m.get("caseId"), "");
        try { r.faction = UUID.fromString(String.valueOf(m.get("faction"))); } catch (Exception e) { return null; }
        r.kind = LawCodeRec.str(m.get("kind"), "CRIMINAL");
        r.state = LawCodeRec.str(m.get("state"), "DEMANDED");
        r.demandedBy = LawCodeRec.str(m.get("demandedBy"), "ACCUSED");
        r.demandOrigin = LawCodeRec.str(m.get("demandOrigin"), "HUMAN");
        r.demandedAtMillis = LawCodeRec.lng(m.get("demandedAtMillis"), 0);
        r.answerByMillis = LawCodeRec.lng(m.get("answerByMillis"), 0);
        r.scheduledForMillis = LawCodeRec.lng(m.get("scheduledForMillis"), 0);
        r.resolvedAtMillis = LawCodeRec.lng(m.get("resolvedAtMillis"), 0);
        r.offenseId = LawCodeRec.str(m.get("offenseId"), "");
        r.severity = LawCodeRec.str(m.get("severity"), "MODERATE");
        r.dispute = LawCodeRec.str(m.get("dispute"), "");
        r.accusedKey = LawCodeRec.str(m.get("accusedKey"), "");
        r.accusedName = LawCodeRec.str(m.get("accusedName"), "");
        r.accusedChampionKey = LawCodeRec.str(m.get("accusedChampionKey"), "");
        r.accusedChampionName = LawCodeRec.str(m.get("accusedChampionName"), "");
        r.accusedChampionKind = LawCodeRec.str(m.get("accusedChampionKind"), "SELF");
        r.accusedChampionBand = LawCodeRec.str(m.get("accusedChampionBand"), "");
        r.accusedConsentBoutId = LawCodeRec.str(m.get("accusedConsentBoutId"), "");
        r.accusedConsentCapitalAware = Boolean.TRUE.equals(m.get("accusedConsentCapitalAware"));
        r.accusedChampConsentBoutId = LawCodeRec.str(m.get("accusedChampConsentBoutId"), "");
        r.accusedChampConsentCapitalAware = Boolean.TRUE.equals(m.get("accusedChampConsentCapitalAware"));
        r.accuserKey = LawCodeRec.str(m.get("accuserKey"), "");
        r.accuserName = LawCodeRec.str(m.get("accuserName"), "");
        r.courtChampionKey = LawCodeRec.str(m.get("courtChampionKey"), "");
        r.courtChampionName = LawCodeRec.str(m.get("courtChampionName"), "");
        r.courtChampionKind = LawCodeRec.str(m.get("courtChampionKind"), "SELF");
        r.courtChampionBand = LawCodeRec.str(m.get("courtChampionBand"), "");
        r.accuserConsentBoutId = LawCodeRec.str(m.get("accuserConsentBoutId"), "");
        r.accuserConsentCapitalAware = Boolean.TRUE.equals(m.get("accuserConsentCapitalAware"));
        r.courtChampConsentBoutId = LawCodeRec.str(m.get("courtChampConsentBoutId"), "");
        r.courtChampConsentCapitalAware = Boolean.TRUE.equals(m.get("courtChampConsentCapitalAware"));
        r.sealedKind = LawCodeRec.str(m.get("sealedKind"), "NONE");
        r.sealedFine = OffenseRec.dbl(m.get("sealedFine"), 0);
        r.sealedTermDays = (int) LawCodeRec.lng(m.get("sealedTermDays"), 0);
        r.sealedTermMinutes = (int) LawCodeRec.lng(m.get("sealedTermMinutes"), 0);
        r.sealedDeath = Boolean.TRUE.equals(m.get("sealedDeath"));
        r.evidenceShown = OffenseRec.dbl(m.get("evidenceShown"), 0);
        r.capitalBout = Boolean.TRUE.equals(m.get("capitalBout"));
        r.bondPosted = OffenseRec.dbl(m.get("bondPosted"), 0);
        r.assemblyVote = LawCodeRec.str(m.get("assemblyVote"), "");
        r.blessedBy = LawCodeRec.str(m.get("blessedBy"), "");
        r.presidedBy = LawCodeRec.str(m.get("presidedBy"), "");
        r.judgeName = LawCodeRec.str(m.get("judgeName"), "");
        r.refusalGrounds = LawCodeRec.str(m.get("refusalGrounds"), "");
        r.result = LawCodeRec.str(m.get("result"), "");
        r.outcome = LawCodeRec.str(m.get("outcome"), "");
        r.notes = LawCodeRec.str(m.get("notes"), "");
        return r;
    }
}
