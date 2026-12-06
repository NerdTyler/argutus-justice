package com.argutus.justice;

import com.argutus.justice.command.JusticeCommand;
import com.argutus.justice.gui.JusticeHub;
import com.argutus.justice.hook.CompaniesHook;
import com.argutus.justice.hook.CoreHook;
import com.argutus.justice.hook.FactionsHook;
import com.argutus.justice.hook.FaithHook;
import com.argutus.justice.hook.NpcsHook;
import com.argutus.justice.hook.VaultHook;
import com.argutus.justice.logic.JusticeMath;
import com.argutus.justice.model.CustodyRec;
import com.argutus.justice.model.OffenseRec;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.UUID;

/**
 * ArgutusJustice 1.1.1 — the criminal-justice addon for the Argutus stack
 * (SPEC.md §J1–§J14). Separate jar, softdepends on ArgutusFactions /
 * ArgutusCore / ArgutusNpcs / ArgutusFaith / ArgutusCompanies / Vault and
 * degrades per the §J1 matrix: no Factions -> faction systems stay off with
 * a console note (law needs a lawgiver); no NPCs -> no citizens to
 * prosecute, player courts/prisons still work; no Faith -> heresy/apostasy
 * articles cannot be enabled; no Core -> skill-based ransom inputs read 0.
 *
 * First enable against an existing world is a CATCH-UP, not a green field:
 * every existing faction receives its government default law code flagged
 * law-pending, and NPCs' POW/criminal holds import as Justice custody
 * records (original capture day preserved). Justice SUPERSEDES NPCs'
 * minimal stockade holding when present; NPCs remains the fallback when
 * Justice is absent.
 *
 * PUBLIC API (consumed reflectively by sibling plugins — signatures
 * deliberately stay String/UUID/boolean):
 *   recordOffense, hasWarrant, custodyStatusOf, isImprisoned,
 *   docketExternalCase, companyMaySentence.
 * 1.1.11 adds the §J16 READ-ONLY law-read API (additive; the shipped
 * signatures above are unchanged):
 *   lawArticleEnacted, forbiddenWorkingEnacted,
 *   corruptedChurchesBanned, bannedSpellFamilies.
 * Phase 9's purges, coups and courts-martial sentence INTO this module
 * through docketExternalCase + the normal court flow (§J10).
 *
 * 1.1.0 adds §J14 TRIAL BY COMBAT (rulings R42–R47): the law-code
 * article and its §J14.2 government matrix (Republic criminal banned
 * by the eternity clause with a consented civil limb in; Technocracy
 * no duels at all), the informed wager against a sealed sentence,
 * champions with recorded per-bout consent (capital-aware for death
 * bouts), the R43 sedition commutation (win vs death = LIFE, never
 * acquittal), the §J14.7 refusal law, and the §J14.9 Director NEVER
 * list with the human -> NPC judge -> Director precedence.
 *
 * 1.1.1 is the audit-sweep release (2026-11-28 audit, HIGH-1/HIGH-3/
 * MED-7/MED-8/MED-14): every hook follows the NPCs 1.4.2 retry
 * discipline (transient outcomes never latch; genuine post-enable
 * signature failures hard-cache with a HARD-FAILED log line) driven
 * by an active HookRetryDriver; catchUpDone is set only after the
 * §J1 hook-dependent work actually ran; the daily watermark stamps
 * only after the cycle body succeeds; justice.yml saves are
 * temp-file + atomic rename; and today() shares the scheduler's
 * Detroit 04:00 day boundary. The public API below is unchanged and
 * still null-guards every entry point. No locked number or mechanic
 * changed.
 */
public final class ArgutusJustice extends JavaPlugin {
    private JusticeManager manager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        FactionsHook factions = new FactionsHook(getLogger());
        NpcsHook npcs = new NpcsHook(getLogger());
        FaithHook faith = new FaithHook(getLogger());
        CoreHook core = new CoreHook(getLogger());
        VaultHook vault = new VaultHook(getLogger());
        CompaniesHook companies = new CompaniesHook(getLogger());
        boolean fOk = factions.available();
        manager = new JusticeManager(this, factions, npcs, faith, core, vault, companies);
        manager.enable();
        JusticeHub hub = new JusticeHub(manager);
        getServer().getPluginManager().registerEvents(hub, this);
        JusticeCommand cmd = new JusticeCommand(hub, manager);
        // 1.1.8: the command is also a Listener — its quit handler clears
        // the text leg's Execute arm, so no arm survives a relog (audit NEW-2).
        getServer().getPluginManager().registerEvents(cmd, this);
        if (getCommand("justice") != null) {
            getCommand("justice").setExecutor(cmd);
            getCommand("justice").setTabCompleter(cmd);
        }
        getLogger().info("ArgutusJustice enabled - factionsHook=" + fOk
                + ", lawCodes=" + manager.data().lawCodes.size()
                + ", offenses=" + manager.data().offenses.size()
                + ", cases=" + manager.data().cases.size()
                + ", custody=" + manager.data().custody.size()
                + ", facilities=" + manager.data().facilities.size());
        if (!fOk) getLogger().warning("ArgutusJustice running WITHOUT ArgutusFactions: law needs a lawgiver - faction law/court/prison systems are disabled.");
    }

    @Override
    public void onDisable() { if (manager != null) manager.disable(); }

    /** House-pattern accessor for reflective consumers. */
    public JusticeManager manager() { return manager; }

    // ---------------------------------------------------------- public API

    /**
     * Record an offense under a faction's law code (§J3). Returns the
     * offense record id, or "" when the article is disabled/absent in that
     * faction's code. Used by sibling systems (NPCs atrocity mirror,
     * mercenary bribery/desertion records, Phase 9 duty offenses).
     */
    public String recordOffense(String factionUuid, String offenderKey, String offenderName, String offenseId) {
        if (manager == null || factionUuid == null) return "";
        UUID faction;
        try { faction = UUID.fromString(factionUuid); } catch (IllegalArgumentException e) { return ""; }
        OffenseRec rec = manager.recordOffense(faction, offenderKey, offenderName, offenseId, 1, 0.5, 0, "API");
        return rec == null ? "" : rec.id;
    }

    /** True when the subject carries an active warrant anywhere.
     *  §J15: with the seam on, the answer comes from the FRESH shared
     *  warrant scan — a warrant issued by EITHER server's Justice
     *  counts, and a settled/voided one stops counting at the write. */
    public boolean hasWarrant(String offenderKey) {
        if (manager == null || offenderKey == null) return false;
        return manager.hasWarrant(offenderKey);
    }

    /** §J15 read for sibling consumers: the shared warrant record for
     *  an offenseUuid (fresh load), or "" when none. Additive — the
     *  shipped API signatures above are unchanged. */
    public String warrantStatusOf(String offenseUuid) {
        if (manager == null || offenseUuid == null) return "";
        var w = manager.warrantRecord(offenseUuid);
        return w == null ? "" : w.status;
    }

    /** The subject's active custody status (HELD/ESCAPED/...), or "" when not held. */
    public String custodyStatusOf(String subjectKey) {
        if (manager == null || subjectKey == null) return "";
        CustodyRec c = manager.data().activeCustodyOf(subjectKey);
        return c == null ? "" : c.status;
    }

    public boolean isImprisoned(String subjectKey) { return "HELD".equals(custodyStatusOf(subjectKey)); }

    /**
     * §J10: docket a case from an external authority (courts-martial,
     * purge/coup outcomes) — the case then flows through the normal court,
     * sentencing and §J7 fallback rules like any other.
     */
    public String docketExternalCase(String factionUuid, String accusedKey, String accusedName,
                                     String offenseId, String severity) {
        if (manager == null || factionUuid == null) return "";
        UUID faction;
        try { faction = UUID.fromString(factionUuid); } catch (IllegalArgumentException e) { return ""; }
        var c = manager.docketExternalCase(faction, accusedKey, accusedName, offenseId, severity);
        return c == null ? "" : c.id;
    }

    /** HARD LINE (§J13): a company holds bodies, it never judges. Always false, by tested invariant. */
    public boolean companyMaySentence() { return JusticeMath.companyMaySentence(); }

    // ---------------------------------------------------------- §J16 law-read API (read-only)

    /**
     * §J16 READ-ONLY: is offenseId's article enacted and in force in
     * the faction's law code right now? False for an unknown faction
     * UUID, a faction with no stored code, a lawPending (unreviewed)
     * code, a disabled/absent article, or an article whose enactment
     * delay has not yet passed. Never creates a law code.
     */
    public boolean lawArticleEnacted(String factionUuid, String offenseId) {
        if (manager == null || factionUuid == null) return false;
        UUID faction;
        try { faction = UUID.fromString(factionUuid); } catch (IllegalArgumentException e) { return false; }
        return manager.lawArticleEnacted(faction, offenseId);
    }

    /**
     * §J16 READ-ONLY (Sorcery §6.2, Forbidden Working): is a sorcery
     * working of spellFamily banned in this faction's territory —
     * its blanket "forbidden-working" article, or a family-specific
     * "forbidden-working:<family>" article, is enacted and in force.
     * A null/blank spellFamily queries the blanket article only.
     */
    public boolean forbiddenWorkingEnacted(String factionUuid, String spellFamily) {
        if (manager == null || factionUuid == null) return false;
        UUID faction;
        try { faction = UUID.fromString(factionUuid); } catch (IllegalArgumentException e) { return false; }
        return manager.forbidsWorking(faction, spellFamily);
    }

    /**
     * §J16 READ-ONLY (Sorcery §6.2, Harboring a Corrupted Church):
     * has this faction banned corrupted churches in its territory
     * (its "harboring-corrupted-church" article is enacted and in
     * force) — the boolean Sorcery's OffenseLogic.isHarboring takes.
     */
    public boolean corruptedChurchesBanned(String factionUuid) {
        if (manager == null || factionUuid == null) return false;
        UUID faction;
        try { faction = UUID.fromString(factionUuid); } catch (IllegalArgumentException e) { return false; }
        return manager.bansCorruptedChurches(faction);
    }

    /**
     * §J16 READ-ONLY: the spell families this faction's code expressly
     * bans, comma-joined, sorted (e.g. "combat,riftwork"), or "" when
     * none. The blanket "forbidden-working" article is not a family
     * and is never listed — read it via forbiddenWorkingEnacted.
     */
    public String bannedSpellFamilies(String factionUuid) {
        if (manager == null || factionUuid == null) return "";
        UUID faction;
        try { faction = UUID.fromString(factionUuid); } catch (IllegalArgumentException e) { return ""; }
        return String.join(",", manager.bannedSpellFamilies(faction));
    }
}
