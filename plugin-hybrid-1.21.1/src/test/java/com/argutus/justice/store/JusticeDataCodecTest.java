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
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** JusticeData map codec round-trip: one of EVERY record type, field-by-field on the load-bearing fields. */
class JusticeDataCodecTest {

    @Test
    void roundTripPreservesEveryRecordType() {
        JusticeData d = new JusticeData();
        UUID faction = UUID.randomUUID(), other = UUID.randomUUID(), company = UUID.randomUUID();
        String juror = UUID.randomUUID().toString(), accused = UUID.randomUUID().toString();

        LawCodeRec code = new LawCodeRec(faction, true);
        code.privatePrisonBan = true;
        code.combatArticleState = "RESTRICTED";
        code.combatEnactedAtMillis = 333L;
        code.constitutionForbidsCombat = true;
        code.combatPrevArticleState = "ENABLED";
        code.combatPrevSet = true;
        code.articles.put("theft", new LawCodeRec.Article(true, "MODERATE", 111L));
        code.articles.put("sedition", new LawCodeRec.Article(false, "SERIOUS", 222L));
        d.lawCodes.add(code);

        OffenseRec offense = new OffenseRec("OF-1", faction, accused, "Steve", "theft", 5000L);
        offense.witnesses = 3; offense.traceStrength = 0.75; offense.guardObs = 2;
        offense.coldBonus = 4.5; offense.status = "WARRANT"; offense.bounty = 150;
        offense.warrantAtMillis = 6000L;
        d.offenses.add(offense);

        CaseRec kase = new CaseRec("CA-1", "OF-1", faction, accused, "Steve", "theft", "MODERATE", 7000L);
        kase.state = "MACHINE_SENTENCED"; kase.plea = "not-guilty"; kase.verdict = "GUILTY";
        kase.sentenceKind = "JAIL"; kase.fineAmount = 87.5; kase.termDays = 2; kase.termMinutes = 45;
        kase.decidedBy = "Faction Director"; kase.machineSentenced = true;
        kase.fallbackBranch = "WINDOW_LAPSED"; kase.decidedAtMillis = 8000L;
        kase.wrongful = true; kase.prosecutorStain = "thin-evidence conviction";
        kase.probationUntilDay = 40; kase.probationKind = "JAIL";
        kase.probationTermDays = 3; kase.probationTermMinutes = 60;
        kase.combatDemanded = true; kase.byCombat = true; kase.combatOutcome = "COMMUTED_TO_LIFE";
        kase.combatLifeSentence = true; kase.combatRefusedUnlawfully = true;
        kase.accuserKey = juror; kase.accuserName = "Accuser";
        kase.juryVotes.put(juror, true);
        d.cases.add(kase);

        BoutRec bout = new BoutRec("B-1", "CA-1", faction, "CRIMINAL", 10_000L);
        bout.state = "SCHEDULED"; bout.demandedBy = "ACCUSED"; bout.demandOrigin = "CITIZEN";
        bout.offenseId = "sedition"; bout.severity = "CAPITAL";
        bout.accusedKey = accused; bout.accusedName = "Steve";
        bout.accusedChampionKey = "npc:7"; bout.accusedChampionName = "Ser Brant";
        bout.accusedChampionKind = "CITIZEN";
        bout.accusedConsentBoutId = "B-1"; bout.accusedConsentCapitalAware = true;
        bout.accusedChampConsentBoutId = "B-1"; bout.accusedChampConsentCapitalAware = true;
        bout.courtChampionKey = "merc:Iron Band:Kol"; bout.courtChampionName = "Kol";
        bout.courtChampionKind = "MERCENARY"; bout.courtChampionBand = "Iron Band";
        bout.courtChampConsentBoutId = "B-1";
        bout.sealedKind = "EXECUTION"; bout.sealedDeath = true; bout.evidenceShown = 72.5;
        bout.capitalBout = true; bout.bondPosted = 1500; bout.blessedBy = "Father Anselm";
        bout.presidedBy = "NPC_JUDGE"; bout.judgeName = "citizen judge";
        bout.answerByMillis = 20_000L; bout.scheduledForMillis = 30_000L;
        d.bouts.add(bout);

        ChampionRec champ = new ChampionRec("CH-1", faction, "npc:7", "Ser Brant", "CITIZEN");
        champ.standing = true; champ.standingConsent = true;
        champ.wins = 3; champ.losses = 1; champ.withdrawals = 1; champ.lastBoutAtMillis = 40_000L;
        d.champions.add(champ);
        d.combatLossAt.put(accused, 50_000L);

        CustodyRec custody = new CustodyRec("CU-1", accused, "Steve", true, faction, "CRIME", 10, 9000L);
        custody.originFaction = other.toString(); custody.caseId = "CA-1"; custody.facilityId = "FA-1";
        custody.termEndDay = 12; custody.releaseAtMillis = 999_000L;
        custody.escapeProgress = 33.5; custody.escapeMethod = "TUNNEL"; custody.solitaryUntilDay = 11;
        custody.goodBehavior = true; custody.labor = true; custody.escapeAttempts = 1;
        custody.escapeBounty = 200; custody.ransomPaid = 12.5;
        d.custody.add(custody);

        FacilityRec facility = new FacilityRec("FA-1", "COMPANY", company, "PRISON", "world", 10, 64, -20, "world:0:-2");
        facility.clientFaction = faction; facility.alertness = 3; facility.corruption = 0.4;
        facility.laborTermsConceded = true; facility.lastAuditDay = 9; facility.deathsInCustody = 1;
        facility.escapes = 2; facility.riotPressure = 0.35; facility.guardsAssigned = 4; facility.fedToday = true;
        d.facilities.add(facility);

        PetitionRec petition = new PetitionRec("PE-1", "CU-1", faction, "CAPTOR", "PAYMENT", 300, "please", 10);
        d.petitions.add(petition);

        OathRec oath = new OathRec(accused, "Steve", faction, "no entry for 30 days", 10, 40);
        d.oaths.add(oath);
        OathRec brokenOath = new OathRec(accused, "Steve", other, "old oath", 1, 5);
        brokenOath.broken = true;
        d.oaths.add(brokenOath);

        ContractRec contract = new ContractRec("CT-1", faction, company, "Ironhold Corrections", 20, 8);
        contract.lastInspectionDay = 9; contract.status = "CURE"; contract.deaths = 1; contract.escapes = 2;
        d.contracts.add(contract);

        d.ledger.add("day 10|CA-1|Steve|JAIL 2d");
        d.deathsLedger.add("day 9|CU-9|starvation");
        d.importedKeys.add("npc-prisoner-7");
        d.oathBreaks.put(accused, 2);
        d.lastDailyDate = "2026-11-27";
        d.catchUpDone = true;
        d.offenseSeq = 1; d.caseSeq = 2; d.custodySeq = 3;
        d.facilitySeq = 4; d.petitionSeq = 5; d.contractSeq = 6;
        d.boutSeq = 7; d.championSeq = 8;

        JusticeData back = JusticeData.fromMap(d.toMap());

        // Law code + nested articles
        assertEquals(1, back.lawCodes.size());
        LawCodeRec lc = back.lawCodeOf(faction);
        assertNotNull(lc);
        assertTrue(lc.lawPending);
        assertTrue(lc.privatePrisonBan);
        assertEquals("RESTRICTED", lc.combatArticleState);
        assertEquals(333L, lc.combatEnactedAtMillis);
        assertTrue(lc.constitutionForbidsCombat);
        assertEquals("ENABLED", lc.combatPrevArticleState);
        assertTrue(lc.combatPrevSet);
        assertEquals(2, lc.articles.size());
        assertTrue(lc.articles.get("theft").enabled);
        assertEquals("MODERATE", lc.articles.get("theft").severity);
        assertEquals(111L, lc.articles.get("theft").enactedAtMillis);
        assertFalse(lc.articles.get("sedition").enabled);
        assertEquals("SERIOUS", lc.articles.get("sedition").severity);

        // Offense
        OffenseRec of = back.offenseById("OF-1");
        assertNotNull(of);
        assertEquals(faction, of.faction);
        assertEquals(accused, of.offenderKey);
        assertEquals("theft", of.offenseId);
        assertEquals(3, of.witnesses);
        assertEquals(0.75, of.traceStrength, 0.001);
        assertEquals(2, of.guardObs);
        assertEquals(4.5, of.coldBonus, 0.001);
        assertEquals("WARRANT", of.status);
        assertEquals(150, of.bounty, 0.001);
        assertEquals(6000L, of.warrantAtMillis);
        assertEquals(1, back.offensesOf(faction).size());

        // Case + jury votes
        CaseRec ca = back.caseById("CA-1");
        assertNotNull(ca);
        assertEquals("OF-1", ca.offenseRecId);
        assertEquals("MACHINE_SENTENCED", ca.state);
        assertEquals("GUILTY", ca.verdict);
        assertEquals("JAIL", ca.sentenceKind);
        assertEquals(87.5, ca.fineAmount, 0.001);
        assertEquals(2, ca.termDays);
        assertEquals(45, ca.termMinutes);
        assertTrue(ca.machineSentenced);
        assertEquals("WINDOW_LAPSED", ca.fallbackBranch);
        assertTrue(ca.wrongful);
        assertEquals("thin-evidence conviction", ca.prosecutorStain);
        assertEquals(40, ca.probationUntilDay);
        assertEquals("JAIL", ca.probationKind);
        assertEquals(3, ca.probationTermDays);
        assertEquals(60, ca.probationTermMinutes);
        assertEquals(Boolean.TRUE, ca.juryVotes.get(juror));
        assertEquals(1, back.casesOf(faction).size());
        assertTrue(ca.combatDemanded);
        assertTrue(ca.byCombat);
        assertEquals("COMMUTED_TO_LIFE", ca.combatOutcome);
        assertTrue(ca.combatLifeSentence);
        assertTrue(ca.combatRefusedUnlawfully);
        assertEquals(juror, ca.accuserKey);

        // Bout (§J14): the wager, both champions, the consents, the seal
        BoutRec bo = back.boutById("B-1");
        assertNotNull(bo);
        assertEquals("CA-1", bo.caseId);
        assertEquals("SCHEDULED", bo.state);
        assertTrue(bo.isActive());
        assertEquals("CITIZEN", bo.demandOrigin);
        assertEquals("sedition", bo.offenseId);
        assertEquals("npc:7", bo.accusedChampionKey);
        assertEquals("B-1", bo.accusedChampConsentBoutId);
        assertTrue(bo.accusedChampConsentCapitalAware);
        assertEquals("Iron Band", bo.courtChampionBand);
        assertEquals("EXECUTION", bo.sealedKind);
        assertTrue(bo.sealedDeath);
        assertEquals(72.5, bo.evidenceShown, 0.001);
        assertTrue(bo.capitalBout);
        assertEquals(1500, bo.bondPosted, 0.001);
        assertEquals("NPC_JUDGE", bo.presidedBy);
        assertEquals("B-1", back.boutForCase("CA-1").id);
        assertEquals("B-1", back.activeBoutForCase("CA-1").id);
        assertEquals(1, back.boutsOf(faction).size());

        // Champion (§J14.4): the standing posting + renown record
        ChampionRec ch = back.championOf(faction, "npc:7");
        assertNotNull(ch);
        assertTrue(ch.standing);
        assertTrue(ch.standingConsent);
        assertEquals(3, ch.wins);
        assertEquals(1, ch.withdrawals);
        assertEquals("CH-1", back.standingChampion(faction).id);
        assertEquals(50_000L, back.combatLossAt.get(accused));

        // Custody + lookups
        CustodyRec cu = back.custodyById("CU-1");
        assertNotNull(cu);
        assertTrue(cu.playerSubject);
        assertEquals(faction, cu.holderFaction);
        assertEquals(other.toString(), cu.originFaction);
        assertEquals("CRIME", cu.kind);
        assertEquals("CA-1", cu.caseId);
        assertEquals(12, cu.termEndDay);
        assertEquals(999_000L, cu.releaseAtMillis);
        assertEquals(33.5, cu.escapeProgress, 0.001);
        assertEquals("TUNNEL", cu.escapeMethod);
        assertEquals(1, cu.escapeAttempts);
        assertEquals(200, cu.escapeBounty, 0.001);
        assertEquals(12.5, cu.ransomPaid, 0.001);
        assertEquals("CU-1", back.activeCustodyOf(accused).id);
        assertEquals(1, back.custodyInFacility("FA-1").size());
        assertEquals(1, back.custodyHeldBy(faction).size());

        // Facility (company-run, client faction survives)
        FacilityRec fa = back.facilityById("FA-1");
        assertNotNull(fa);
        assertEquals("COMPANY", fa.operatorKind);
        assertEquals(company, fa.ownerId);
        assertEquals(faction, fa.clientFaction);
        assertEquals("PRISON", fa.tier);
        assertEquals(10, fa.x); assertEquals(64, fa.y); assertEquals(-20, fa.z);
        assertEquals("world:0:-2", fa.claimKey);
        assertEquals(3, fa.alertness);
        assertEquals(0.4, fa.corruption, 0.001);
        assertTrue(fa.laborTermsConceded);
        assertEquals(1, fa.deathsInCustody);
        assertEquals(2, fa.escapes);
        assertEquals(0.35, fa.riotPressure, 0.001);
        assertEquals(4, fa.guardsAssigned);
        assertTrue(fa.fedToday);

        // Petition
        PetitionRec pe = back.petitionById("PE-1");
        assertNotNull(pe);
        assertEquals("CU-1", pe.custodyId);
        assertEquals(faction, pe.holderFaction);
        assertEquals("PAYMENT", pe.kind);
        assertEquals(300, pe.amount, 0.001);
        assertEquals("PENDING", pe.status);
        assertEquals(1, back.petitionsFor("CU-1").size());

        // Oaths: the unbroken (last) oath is the standing one; the broken one stays on record
        assertEquals(2, back.oaths.size());
        OathRec standing = back.oathOf(accused);
        assertNotNull(standing);
        assertEquals(faction, standing.captorFaction);
        assertEquals("no entry for 30 days", standing.terms);
        assertEquals(40, standing.expiresDay);
        assertFalse(standing.broken);

        // Contract
        ContractRec ct = back.contractById("CT-1");
        assertNotNull(ct);
        assertEquals(faction, ct.factionId);
        assertEquals(company, ct.companyId);
        assertEquals("Ironhold Corrections", ct.companyName);
        assertEquals(20, ct.perDiem, 0.001);
        assertEquals("CURE", ct.status);
        assertEquals(1, ct.deaths);
        assertEquals(2, ct.escapes);

        // Ledgers, counters, scalars
        assertEquals(1, back.ledger.size());
        assertEquals(1, back.deathsLedger.size());
        assertEquals(1, back.importedKeys.size());
        assertEquals(2, back.oathBreaks.get(accused));
        assertEquals("2026-11-27", back.lastDailyDate);
        assertTrue(back.catchUpDone);
        assertEquals(1, back.offenseSeq);
        assertEquals(2, back.caseSeq);
        assertEquals(3, back.custodySeq);
        assertEquals(4, back.facilitySeq);
        assertEquals(5, back.petitionSeq);
        assertEquals(6, back.contractSeq);
        assertEquals(7, back.boutSeq);
        assertEquals(8, back.championSeq);
    }

    @Test
    void fromMapNullAndEmptyAreSafe() {
        JusticeData empty = JusticeData.fromMap(null);
        assertNotNull(empty);
        assertTrue(empty.lawCodes.isEmpty());
        assertTrue(empty.custody.isEmpty());
        assertEquals("", empty.lastDailyDate);
        assertNull(empty.lawCodeOf(UUID.randomUUID()));
        assertNull(empty.offenseById("nope"));
        assertNull(empty.activeCustodyOf("nobody"));
        assertNull(empty.oathOf("nobody"));
    }
}
