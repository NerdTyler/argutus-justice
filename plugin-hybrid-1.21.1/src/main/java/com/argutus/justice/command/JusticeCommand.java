package com.argutus.justice.command;

import com.argutus.justice.JusticeManager;
import com.argutus.justice.gui.JusticeHub;
import com.argutus.justice.hook.FactionsHook;
import com.argutus.justice.logic.CombatMath;
import com.argutus.justice.logic.FlowMath;
import com.argutus.justice.logic.JusticeMath;
import com.argutus.justice.logic.LawMath;
import com.argutus.justice.logic.PrisonMath;
import com.argutus.justice.model.CaseRec;
import com.argutus.justice.model.CustodyRec;
import com.argutus.justice.model.OffenseRec;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * /justice text command — INTERFACE LAW: full parity with the JusticeHub
 * GUI. Every panel has a readout here and every button an equivalent
 * subcommand with the same manager call behind it: law editing (§J2),
 * offense recording / warrants / arrests (§J3), pleas, jury votes,
 * trial, trial by combat, sentencing and machine-sentence review
 * (§J4/§J5/§J7), prisons, facilities, custody, the prisoner's three
 * release paths — escape, purchase, negotiation (§J6) — parole oaths
 * (§J6/§J8), private-prison contracts (§J13) and the records office
 * (§J5/§J8). Admin subcommands (argutusjustice.admin / console) cover
 * status, the daily cycle and review surfacing, in addition — never
 * instead (INTERFACE LAW).
 *
 * Replies are prefixed §e[Justice] (results) / §c[Justice] (errors),
 * the Justice house voice.
 */
public final class JusticeCommand implements CommandExecutor, TabCompleter, Listener {

    private final JusticeHub hub;
    private final JusticeManager manager;
    /** Custody execute is a two-step confirm on BOTH legs (parity fix
     *  1.1.2, audit V10): player -> custody id armed by a first
     *  invocation; a second identical invocation executes. Mirrors
     *  the GUI's executeArmed. 1.1.8 (shipped-code audit NEW-2): the
     *  arm is STAMPED and lives only inside flow.arm-ttl-seconds —
     *  a stale second invocation re-arms instead of executing — and
     *  quitting clears it: nothing armed survives a relog. */
    private final java.util.Map<UUID, String> executeArmed = new java.util.HashMap<>();
    private final java.util.Map<UUID, Long> executeArmedAt = new java.util.HashMap<>();

    public JusticeCommand(JusticeHub hub, JusticeManager manager) {
        this.hub = hub;
        this.manager = manager;
    }

    /** Two-click arm lifetime (1.1.8, audit NEW-2): flow.arm-ttl-seconds, default 120 — the GUI's window. */
    private long armTtlMillis() {
        return Math.max(1, manager.plugin().getConfig().getLong("flow.arm-ttl-seconds", 120)) * 1000L;
    }

    /** Nothing armed survives a relog (1.1.8, audit NEW-2): the text leg's arm clears on quit, like the hub's. */
    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        executeArmed.remove(e.getPlayer().getUniqueId());
        executeArmedAt.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------ helpers

    private FactionsHook.FactionInfo factionOf(Player p) {
        return manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
    }

    private static void ok(CommandSender s, String msg) { s.sendMessage("§e[Justice] " + msg); }
    private static void err(CommandSender s, String msg) { s.sendMessage("§c[Justice] " + msg); }
    private static void info(CommandSender s, String msg) { s.sendMessage("§7[Justice] " + msg); }

    private static String money(double v) { return String.format(Locale.US, "%.0f", v); }

    private boolean requireFaction(CommandSender sender, FactionsHook.FactionInfo f) {
        if (f == null) { err(sender, "You are not in a faction — Justice needs a lawgiver (§J1)."); return false; }
        return true;
    }

    private boolean requireAuthority(CommandSender sender, Player p, FactionsHook.FactionInfo f) {
        if (!requireFaction(sender, f)) return false;
        if (!manager.isAuthority(f, p.getUniqueId())) { err(sender, "Only a sentencing authority of your faction can do that."); return false; }
        return true;
    }

    private boolean requireLeader(CommandSender sender, Player p, FactionsHook.FactionInfo f) {
        if (!requireFaction(sender, f)) return false;
        if (!manager.isLeader(f, p.getUniqueId())) { err(sender, "Only your faction leader can do that."); return false; }
        return true;
    }

    /** ownerId/clientFaction identity compare that survives either UUID or String storage. */
    private static boolean sameId(UUID id, Object other) {
        return id != null && other != null && id.toString().equals(String.valueOf(other));
    }

    private CustodyRec ownCustody(Player p) {
        return manager.data().activeCustodyOf(p.getUniqueId().toString());
    }

    private JusticeMath.Severity severityOf(String s) {
        try { return JusticeMath.Severity.valueOf(s == null ? "MODERATE" : s.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException e) { return JusticeMath.Severity.MODERATE; }
    }

    private static Double parseDouble(String s) {
        try { return Double.parseDouble(s); } catch (NumberFormatException e) { return null; }
    }

    private static Integer parseInt(String s) {
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return null; }
    }

    // ------------------------------------------------------------ main dispatch

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("admin")) return admin(sender, args);
        if (!(sender instanceof Player p)) { info(sender, "Players use /justice in game; console: /justice admin status"); return true; }
        var f = factionOf(p);
        if (args.length == 0) { hub.openHub(p); return true; }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "help" -> help(p);
            case "law" -> law(p, f, args);
            case "report" -> report(p, f, args);
            case "offenses" -> offenses(p, f);
            case "warrant" -> {
                // No command pre-gate (parity fix 1.1.2, audit V7): the manager
                // itself checks JURISDICTION authority — an authority of any
                // other faction is refused there, exactly as the GUI refuses.
                if (args.length < 2) { info(p, "Usage: /justice warrant <offense record id> (see /justice offenses)"); return true; }
                ok(p, manager.issueWarrant(args[1], p));
            }
            case "arrest" -> {
                // No command pre-gate (parity fix 1.1.2, audit V8): the manager's
                // §J3 rule is the single rule on both legs — an active WARRANT
                // may be delivered by anyone (a non-member of the jurisdiction
                // is paid the bounty); without a warrant only a jurisdiction
                // authority may arrest. The old own-faction-authority pre-gate
                // blocked the bounty hunter the law pays and implied an
                // authority the manager never granted.
                if (args.length < 2) { info(p, "Usage: /justice arrest <offense record id>"); return true; }
                ok(p, manager.arrest(args[1], p));
            }
            case "bounty" -> bounty(p);
            case "docket" -> docket(p, f);
            case "plea" -> {
                if (args.length < 3) { info(p, "Usage: /justice plea <case id> <guilty|not-guilty|no-contest>"); return true; }
                ok(p, manager.enterPlea(args[1], args[2], p));
            }
            case "vote" -> {
                if (args.length < 3) { info(p, "Usage: /justice vote <case id> <convict|acquit>"); return true; }
                ok(p, manager.castJuryVote(args[1], p, args[2].equalsIgnoreCase("convict")));
            }
            case "trial" -> {
                if (args.length < 2) { info(p, "Usage: /justice trial <case id>"); return true; }
                ok(p, manager.holdTrial(args[1], p));
            }
            case "combat" -> combat(p, f, args);
            case "combatresult" -> {
                if (args.length < 3) { info(p, "Usage: /justice combatresult <case id> <win|lose>"); return true; }
                ok(p, manager.resolveCombat(args[1], args[2].equalsIgnoreCase("win"), p));
            }
            case "sentence" -> sentence(p, args);
            case "review" -> {
                if (args.length < 3) { info(p, "Usage: /justice review <case id> <uphold|reduce|void>"); return true; }
                ok(p, manager.reviewCase(args[1], p, args[2].toUpperCase(Locale.ROOT)));
            }
            case "prison" -> prison(p, f, args);
            case "facility" -> facility(p, f, args);
            case "custody" -> custody(p, args);
            case "case" -> yourCase(p);
            case "escape" -> {
                CustodyRec cu = ownCustody(p);
                if (cu == null) { err(p, "You are not in custody — there is nothing to escape from."); return true; }
                if (args.length < 2) { info(p, "Usage: /justice escape <tunnel|walkout|riot> — bribery is /justice bribe <amount>"); return true; }
                ok(p, manager.startEscape(cu.id, p, args[1].toUpperCase(Locale.ROOT)));
            }
            case "bribe" -> {
                CustodyRec cu = ownCustody(p);
                if (cu == null) { err(p, "You are not in custody — no guard here takes your money."); return true; }
                if (args.length < 2) { info(p, "Usage: /justice bribe <amount>"); return true; }
                Double amount = parseDouble(args[1]);
                if (amount == null) { err(p, "The bribe must be a number."); return true; }
                ok(p, manager.bribeGuard(cu.id, p, amount));
            }
            case "commute" -> {
                CustodyRec cu = ownCustody(p);
                if (cu == null) { err(p, "You are not in custody — no term to buy out."); return true; }
                double quote = manager.commutationQuote(cu);
                if (quote < 0) {
                    var holder = cu.holderFaction == null ? null : manager.factions().byId(cu.holderFaction);
                    err(p, "Your term is not purchasable under " + (holder == null ? "this government" : holder.governmentId()) + " (§J6).");
                    return true;
                }
                ok(p, manager.payCommutation(cu.id, p));
            }
            case "ransom" -> {
                CustodyRec cu = ownCustody(p);
                if (cu == null) { err(p, "You are not in custody — no ransom hangs over you."); return true; }
                ok(p, "Ransom value: " + money(manager.ransomQuote(cu)) + " — paying it now.");
                ok(p, manager.payRansom(cu.id, p));
            }
            case "petition" -> petition(p, args);
            case "oath" -> oath(p, args);
            case "amnesty" -> {
                if (!requireLeader(p, p, f)) return true;
                ok(p, manager.amnesty(p));
            }
            case "contract" -> contract(p, f, args);
            case "records" -> {
                if (args.length < 2) { info(p, "Usage: /justice records <player> — or open the Records panel in /justice"); hub.openRecords(p); return true; }
                String key = args[1];
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target != null) key = target.getUniqueId().toString();
                List<String> sheet = manager.rapSheet(key);
                if (sheet.isEmpty()) ok(p, args[1] + " — nothing on file. A clean sheet (§J8).");
                else for (String line : sheet) info(p, line);
            }
            case "ledger" -> ledger(p, f);
            default -> help(p);
        }
        return true;
    }

    // ------------------------------------------------------------ law (§J2)

    private void law(Player p, FactionsHook.FactionInfo f, String[] args) {
        if (args.length == 1 || (args.length > 1 && args[1].equalsIgnoreCase("list"))) {
            hub.openLaw(p);
            if (!requireFaction(p, f)) return;
            var code = manager.lawCodeOf(f.id());
            if (code == null) { info(p, "No law code on file for " + f.name() + " yet."); return; }
            ok(p, f.name() + " law code" + (code.lawPending ? " §7(law-pending — the government default, unreviewed, §J1)" : "") + ":");
            for (String offenseId : LawMath.OFFENSES) {
                var a = code.articles.get(offenseId);
                String gate = manager.articleGateReason(f.id(), offenseId);
                boolean gated = gate != null && !gate.isEmpty();
                info(p, " " + LawMath.label(offenseId) + " [" + offenseId + "] — "
                        + (gated ? "BARRED: " + gate
                        : a == null ? "not in the code"
                        : (a.enabled ? "ENABLED" : "disabled") + ", " + a.severity
                        + ", enacted " + (a.enactedAtMillis <= 0 ? "—"
                        : new java.text.SimpleDateFormat("yyyy-MM-dd").format(new java.util.Date(a.enactedAtMillis)))
                        + " (applies to offenses after enactment — no retroactivity, §J2)"));
            }
            String combatGate = manager.combatArticleGateReason(f.id());
            info(p, " Trial by Combat article (§J14) — "
                    + (combatGate != null && !combatGate.isEmpty() ? "LOCKED: " + combatGate
                    : manager.combatArticleStateOf(f.id()) + " (matrix: " + com.argutus.justice.logic.CombatMath.matrixPosition(f.governmentId()) + ")"
                    + (manager.faithForbidsCombat(f.id()) ? " · GREYED: the state faith forbids the ordeal (§J14.1)" : "")
                    + " — /justice law combat <ENABLED|RESTRICTED|DISABLED>"));
            if (f.governmentId() != null && f.governmentId().equalsIgnoreCase("republic"))
                info(p, " Constitution forbids the ordeal entirely: " + (code.constitutionForbidsCombat ? "YES — the civil limb is closed (R42)"
                        : "no — the civil limb stands between consenting parties") + " — /justice law combatforbid <on|off>.");
            if (f.governmentId() != null && f.governmentId().equalsIgnoreCase("anarchist"))
                info(p, " Anarchist code: imprisonment articles do not exist — restitution only (§J2).");
            if (f.governmentId() != null && f.governmentId().equalsIgnoreCase("republic"))
                info(p, " Private-prison ban article: " + (code.privatePrisonBan ? "ENACTED" : "not enacted")
                        + " — /justice law banprison <on|off> (§J13).");
            return;
        }
        String op = args[1].toLowerCase(Locale.ROOT);
        switch (op) {
            case "enable", "disable" -> {
                if (!requireLeader(p, p, f)) return;
                if (args.length < 3) { info(p, "Usage: /justice law " + op + " <offense id>"); return; }
                String offenseId = args[2].toLowerCase(Locale.ROOT);
                var code = manager.lawCodeOf(f.id());
                var a = code == null ? null : code.articles.get(offenseId);
                ok(p, manager.setArticle(f.id(), offenseId, op.equals("enable"),
                        a == null ? "MODERATE" : a.severity, p.getName()));
            }
            case "severity" -> {
                if (!requireLeader(p, p, f)) return;
                if (args.length < 4) { info(p, "Usage: /justice law severity <offense id> <MINOR|MODERATE|SERIOUS|CAPITAL>"); return; }
                String offenseId = args[2].toLowerCase(Locale.ROOT);
                var code = manager.lawCodeOf(f.id());
                var a = code == null ? null : code.articles.get(offenseId);
                ok(p, manager.setArticle(f.id(), offenseId, a != null && a.enabled,
                        args[3].toUpperCase(Locale.ROOT), p.getName()));
            }
            case "banprison" -> {
                if (!requireLeader(p, p, f)) return;
                if (args.length < 3) { info(p, "Usage: /justice law banprison <on|off> — the Republic's private-prison ban article (§J13)"); return; }
                ok(p, manager.setPrivatePrisonBan(f.id(), args[2].equalsIgnoreCase("on") || args[2].equalsIgnoreCase("true"), p));
            }
            case "combat" -> {
                if (!requireLeader(p, p, f)) return;
                if (args.length < 3) { info(p, "Usage: /justice law combat <ENABLED|RESTRICTED|DISABLED> — the trial-by-combat article (§J14.1)"); return; }
                ok(p, manager.setCombatArticle(f.id(), args[2].toUpperCase(Locale.ROOT), p.getName()));
            }
            case "combatforbid" -> {
                if (!requireLeader(p, p, f)) return;
                if (args.length < 3) { info(p, "Usage: /justice law combatforbid <on|off> — record that the constitution forbids the ordeal entirely (closes the civil limb, R42)"); return; }
                ok(p, manager.setConstitutionForbidsCombat(f.id(), args[2].equalsIgnoreCase("on") || args[2].equalsIgnoreCase("true"), p.getName()));
            }
            default -> info(p, "Law: /justice law [list] · enable <offense> · disable <offense> · severity <offense> <band> · banprison <on|off> · combat <ENABLED|RESTRICTED|DISABLED> · combatforbid <on|off>");
        }
    }

    // ------------------------------------------------------------ trial by combat (§J14)

    /**
     * §J14.11 text parity (full): every GUI combat surface has its
     * typed twin here — demand (the informed wager), confirm,
     * champion, consent, withdraw, status, the court's answer /
     * refusal, the Collective assembly vote, the Oligarchy bond, the
     * blessing, the referee's result, the standing-champion posting,
     * and the R42 civil limb. The bare legacy form
     * "/justice combat <case>" still demands, as it did in §J4.
     */
    private void combat(Player p, FactionsHook.FactionInfo f, String[] args) {
        if (args.length < 2) {
            info(p, "Combat: demand <case> · accuser <case> · confirm <case> · champion <case> <self|player|npc:id|merc:band:name>"
                    + " · consent [case|bout] · withdraw <case> · status <case|bout> · answer <case> · refuse <case> <grounds>"
                    + " · vote <case> <yes|no> · bond <case> · bless <case> · result <case> <win|lose|draw|accused-no-show|court-no-show>"
                    + " · post [name|none] · civil <player> [dispute…] · civilresult <bout> <winner>");
            return;
        }
        String op = args[1].toLowerCase(Locale.ROOT);
        // Legacy §J4 form: "/justice combat C-12" demands on that case.
        if (manager.caseById(args[1]) != null && manager.data().boutById(args[1]) == null) {
            ok(p, manager.lodgeCombatDemand(args[1], p));
            return;
        }
        switch (op) {
            case "demand" -> {
                if (args.length < 3) { info(p, "Usage: /justice combat demand <case id> — the informed wager prints before you confirm"); return; }
                ok(p, manager.lodgeCombatDemand(args[2], p));
            }
            case "accuser" -> {
                if (args.length < 3) { info(p, "Usage: /justice combat accuser <case id> — honor classes only (§J14.3)"); return; }
                ok(p, manager.lodgeAccuserCombatDemand(args[2], p));
            }
            case "confirm" -> {
                if (args.length < 3) { info(p, "Usage: /justice combat confirm <case id>"); return; }
                ok(p, manager.confirmCombatDemand(args[2], p));
            }
            case "champion" -> {
                if (args.length < 4) { info(p, "Usage: /justice combat champion <case id> <self|player|npc:id|merc:band:name>"); return; }
                ok(p, manager.nominateCombatChampion(args[2], p, String.join(" ", Arrays.copyOfRange(args, 3, args.length))));
            }
            case "consent" -> {
                if (args.length >= 3) { ok(p, manager.consentToCombat(args[2], p)); return; }
                // No target named: find the live bout awaiting THIS player's consent.
                String key = p.getUniqueId().toString();
                String found = null;
                for (var b : manager.data().bouts) {
                    if (b.isTerminal()) continue;
                    if ((key.equals(b.accusedChampionKey) && b.accusedChampConsentBoutId.isEmpty())
                            || (key.equals(b.courtChampionKey) && !key.equals(b.accuserKey) && b.courtChampConsentBoutId.isEmpty())
                            || (key.equals(b.accuserKey) && b.accuserConsentBoutId.isEmpty())
                            || ("CIVIL".equals(b.kind) && key.equals(b.accusedKey) && b.accusedConsentBoutId.isEmpty())) { found = b.id; break; }
                }
                if (found == null) { info(p, "No live bout awaits your consent. Name one: /justice combat consent <case|bout>"); return; }
                ok(p, manager.consentToCombat(found, p));
            }
            case "withdraw" -> {
                if (args.length < 3) { info(p, "Usage: /justice combat withdraw <case id>"); return; }
                ok(p, manager.withdrawCombat(args[2], p));
            }
            case "status" -> {
                if (args.length < 3) { info(p, "Usage: /justice combat status <case id|bout id>"); return; }
                for (String line : manager.combatStatusLines(args[2])) info(p, line);
            }
            case "answer" -> {
                if (args.length < 3) { info(p, "Usage: /justice combat answer <case id> — accept the demand and schedule (authority)"); return; }
                ok(p, manager.answerCombatDemand(args[2], p, true, ""));
            }
            case "refuse" -> {
                if (args.length < 4) { info(p, "Usage: /justice combat refuse <case id> <grounds> — lawful grounds: "
                        + String.join(" ", CombatMath.LAWFUL_REFUSAL_GROUNDS) + " (§J14.7; anything else is UNLAWFUL)"); return; }
                ok(p, manager.answerCombatDemand(args[2], p, false, args[3].toUpperCase(Locale.ROOT)));
            }
            case "vote" -> {
                if (args.length < 4) { info(p, "Usage: /justice combat vote <case id> <yes|no> — the Collective assembly vote (§J14.2)"); return; }
                ok(p, manager.recordAssemblyVote(args[2], p, args[3].equalsIgnoreCase("yes") || args[3].equalsIgnoreCase("approve")));
            }
            case "bond" -> {
                if (args.length < 3) { info(p, "Usage: /justice combat bond <case id> — post the Oligarchy combat bond (§J14.2)"); return; }
                ok(p, manager.postCombatBond(args[2], p));
            }
            case "bless" -> {
                if (args.length < 3) { info(p, "Usage: /justice combat bless <case id> — a Theocracy bout does not proceed unblessed (§J14.5)"); return; }
                ok(p, manager.blessCombatBout(args[2], p));
            }
            case "result" -> {
                if (args.length < 4) { info(p, "Usage: /justice combat result <case id> <win|lose|draw|accused-no-show|court-no-show>"); return; }
                String result = switch (args[3].toLowerCase(Locale.ROOT)) {
                    case "win" -> "ACCUSED_WIN";
                    case "lose" -> "ACCUSED_LOSS";
                    case "draw" -> "DRAW";
                    case "accused-no-show" -> "ACCUSED_NO_SHOW";
                    case "court-no-show" -> "COURT_NO_SHOW";
                    default -> args[3].toUpperCase(Locale.ROOT);
                };
                ok(p, manager.resolveCombatBout(args[2], result, p));
            }
            case "post" -> {
                if (!requireFaction(p, f)) return;
                if (args.length < 3) {
                    var sc = manager.data().standingChampion(f.id());
                    info(p, f.name() + "'s standing champion: " + (sc == null ? "(vacant)"
                            : sc.subjectName + " — renown " + sc.renown() + " (" + sc.wins + "W/" + sc.losses + "L, " + sc.withdrawals + " withdrawals)"));
                    info(p, "Set it: /justice combat post <self|player|npc:id|none> (authority, §J14.4)");
                    return;
                }
                ok(p, manager.setStandingChampion(p, String.join(" ", Arrays.copyOfRange(args, 2, args.length))));
            }
            case "civil" -> {
                if (args.length < 3) { info(p, "Usage: /justice combat civil <player> [dispute…] — binding arbitration, both parties consent, parties fight personally (R42)"); return; }
                String dispute = args.length > 3 ? String.join(" ", Arrays.copyOfRange(args, 3, args.length)) : "";
                ok(p, manager.demandCivilCombat(p, args[2], dispute));
            }
            case "civilresult" -> {
                if (args.length < 4) { info(p, "Usage: /justice combat civilresult <bout id> <winner name>"); return; }
                ok(p, manager.resolveCivilCombat(args[2], args[3], p));
            }
            default -> info(p, "Unknown combat action '" + args[1] + "' — /justice combat lists them all.");
        }
    }

    // ------------------------------------------------------------ offenses, warrants, bounty (§J3)

    private void report(Player p, FactionsHook.FactionInfo f, String[] args) {
        if (!requireAuthority(p, p, f)) return;
        if (args.length < 3) { info(p, "Usage: /justice report <player|npc:name> <offense id> [witnesses]"); return; }
        String offenderKey, offenderName;
        if (args[1].toLowerCase(Locale.ROOT).startsWith("npc:")) {
            offenderName = args[1].substring(4);
            offenderKey = args[1]; // citizen key, as the NPCs store names it
        } else {
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target != null) { offenderKey = target.getUniqueId().toString(); offenderName = target.getName(); }
            else { offenderKey = args[1]; offenderName = args[1]; }
        }
        int witnesses = 0;
        if (args.length > 3) {
            Integer w = parseInt(args[3]);
            if (w == null) { err(p, "Witnesses must be a whole number."); return; }
            witnesses = w;
        }
        OffenseRec rec = manager.recordOffense(f.id(), offenderKey, offenderName,
                args[2].toLowerCase(Locale.ROOT), witnesses, 0, 0, p.getName());
        if (rec == null) err(p, "The offense was not recorded — check the offense id and your faction's law code (§J2).");
        else ok(p, "Recorded " + rec.id + ": " + offenderName + " — " + LawMath.label(rec.offenseId)
                + ", evidence " + String.format(Locale.US, "%.1f", manager.evidenceOf(rec)) + " (§J3).");
    }

    private void offenses(Player p, FactionsHook.FactionInfo f) {
        hub.openWarrants(p);
        if (!requireFaction(p, f)) return;
        double threshold = manager.plugin().getConfig().getDouble("evidence.warrant-threshold", 50);
        boolean any = false;
        for (OffenseRec o : manager.data().offensesOf(f.id())) {
            if (!"OPEN".equals(o.status) && !"WARRANT".equals(o.status)) continue;
            any = true;
            double ev = manager.evidenceOf(o);
            info(p, o.id + " — " + o.offenderName + ", " + LawMath.label(o.offenseId) + ", " + o.status
                    + ", evidence " + String.format(Locale.US, "%.1f", ev) + "/" + money(threshold)
                    + (JusticeMath.warrantIssuable(ev, threshold) ? " (warrant issuable)" : " (below threshold)")
                    + ", bounty " + money(o.bounty));
        }
        if (!any) info(p, "No open offenses in " + f.name() + ".");
    }

    private void bounty(Player p) {
        hub.openWarrants(p);
        boolean any = false;
        for (OffenseRec o : manager.data().offenses) {
            if (!"WARRANT".equals(o.status)) continue;
            any = true;
            // The record id rides the readout (pre-deploy fix PD-1): the GUI
            // bounty panel prints it and /justice arrest requires it — a
            // text-only hunter could see the bounty but never the argument
            // his own command needs.
            info(p, "WANTED " + o.offenderName + " — " + LawMath.label(o.offenseId)
                    + ", record " + o.id
                    + ", jurisdiction " + manager.nameOf(o.faction) + ", bounty " + money(o.bounty)
                    + " (alive: full · dead: half, §J3 — /justice arrest " + o.id + ")");
        }
        if (!any) info(p, "The bounty board is empty. Nobody is wanted anywhere.");
    }

    // ------------------------------------------------------------ docket & sentencing (§J4/§J5/§J7)

    private void docket(Player p, FactionsHook.FactionInfo f) {
        hub.openDocket(p);
        if (!requireFaction(p, f)) return;
        double window = JusticeMath.effectiveFallbackWindowHours(
                manager.plugin().getConfig().getDouble("fallback.window-hours", 24));
        boolean any = false;
        for (CaseRec c : manager.data().casesOf(f.id())) {
            any = true;
            String chip = c.state;
            if ("AWAITING_HUMAN".equals(c.state)) {
                long leftMs = c.docketedAtMillis + (long) (window * 3_600_000L) - System.currentTimeMillis();
                chip += " (" + Math.max(0, (leftMs + 3_599_999L) / 3_600_000L) + "h left in the fallback window, §J7)";
            }
            if (c.machineSentenced) chip += " — Sentenced by the Faction Director, branch " + c.fallbackBranch + " (§J7)";
            info(p, c.id + " — " + c.accusedName + ", " + LawMath.label(c.offenseId) + " (" + c.severity + "), " + chip
                    + (c.plea.isEmpty() ? "" : ", plea " + c.plea));
        }
        if (!any) info(p, "The docket of " + f.name() + " is empty.");
    }

    private void sentence(Player p, String[] args) {
        if (args.length < 3) { info(p, "Usage: /justice sentence <case id> <kind> [fine] [days] [minutes] — kinds: FINE RESTITUTION LABOR JAIL PROBATION EXILE EXECUTION OUTLAWRY"); return; }
        CaseRec c = manager.caseById(args[1]);
        if (c == null) { err(p, "No such case: " + args[1]); return; }
        String kind = args[2].toUpperCase(Locale.ROOT);
        double[] band = JusticeMath.sentenceBand(severityOf(c.severity));
        double fine = (band[0] + band[1]) / 2.0;
        int days = (int) Math.round((band[2] + band[3]) / 2.0);
        int minutes = c.severity.equalsIgnoreCase("MINOR")
                ? manager.plugin().getConfig().getInt("sentences.player-term-minor-minutes", 30)
                : manager.plugin().getConfig().getInt("sentences.player-term-major-minutes", 120);
        if (args.length > 3) { Double v = parseDouble(args[3]); if (v == null) { err(p, "Fine must be a number."); return; } fine = v; }
        if (args.length > 4) { Integer v = parseInt(args[4]); if (v == null) { err(p, "Days must be a whole number."); return; } days = v; }
        if (args.length > 5) { Integer v = parseInt(args[5]); if (v == null) { err(p, "Minutes must be a whole number."); return; } minutes = v; }
        ok(p, manager.sentence(c.id, p, kind, fine, days, minutes));
    }

    // ------------------------------------------------------------ prisons, facilities, custody (§J6/§J13)

    private void prison(Player p, FactionsHook.FactionInfo f, String[] args) {
        hub.openPrisons(p);
        if (!requireFaction(p, f)) return;
        if (args.length > 1 && !args[1].equalsIgnoreCase("list")) { info(p, "Usage: /justice prison list"); return; }
        boolean any = false;
        // 1.1.9: per-facility held counts from one grouping pass, not a custody rescan per facility.
        var custodyByFacility = manager.data().custodyByFacility();
        for (var fac : manager.data().facilities) {
            boolean own = "FACTION".equals(fac.operatorKind) && sameId(f.id(), fac.ownerId);
            boolean companyForUs = "COMPANY".equals(fac.operatorKind) && sameId(f.id(), fac.clientFaction);
            if (!own && !companyForUs) continue;
            any = true;
            int held = custodyByFacility.getOrDefault(fac.id, java.util.List.of()).size();
            PrisonMath.Facility tier;
            try { tier = PrisonMath.Facility.valueOf(fac.tier.toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException e) { tier = PrisonMath.Facility.JAIL; }
            info(p, fac.id + " — " + fac.tier + " (" + fac.operatorKind + "), held " + held + "/" + PrisonMath.capacity(tier)
                    + ", guards " + fac.guardsAssigned + ", alertness " + fac.alertness
                    + ", corruption " + String.format(Locale.US, "%.0f", fac.corruption) + "%"
                    + ", riot " + String.format(Locale.US, "%.0f", fac.riotPressure * 100) + "%"
                    + ", fed " + (fac.fedToday ? "yes" : "NO")
                    + ", deaths in custody " + fac.deathsInCustody + ", escapes " + fac.escapes
                    + ", " + fac.status);
        }
        if (!any) info(p, "No facilities stand for " + f.name() + " — /justice facility designate <JAIL|STOCKADE|PRISON>.");
    }

    private void facility(Player p, FactionsHook.FactionInfo f, String[] args) {
        if (args.length < 2) { info(p, "Facility: designate <tier> · company <tier> · detail <id> · close <id> · audit <id> · riot <id> <feed|concede|force>"); return; }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "detail" -> {
                if (args.length < 3) { info(p, "Usage: /justice facility detail <facility id> — the facility's record and everyone it holds"); return; }
                facilityDetail(p, args[2]);
            }
            case "designate" -> {
                if (args.length < 3) { info(p, "Usage: /justice facility designate <JAIL|STOCKADE|PRISON> — at your location"); return; }
                ok(p, manager.designateFacility(p, args[2].toUpperCase(Locale.ROOT)));
            }
            case "company" -> {
                if (args.length < 3) { info(p, "Usage: /justice facility company <JAIL|STOCKADE|PRISON> — designate a company facility (CEO)"); return; }
                ok(p, manager.designateCompanyFacility(p, args[2].toUpperCase(Locale.ROOT)));
            }
            case "close" -> {
                if (args.length < 3) { info(p, "Usage: /justice facility close <facility id>"); return; }
                ok(p, manager.closeFacility(args[2], p));
            }
            case "audit" -> {
                if (args.length < 3) { info(p, "Usage: /justice facility audit <facility id>"); return; }
                ok(p, manager.auditFacility(args[2], p));
            }
            case "riot" -> {
                if (args.length < 4) { info(p, "Usage: /justice facility riot <facility id> <feed|concede|force>"); return; }
                ok(p, manager.suppressRiot(args[2], p, args[3].toUpperCase(Locale.ROOT)));
            }
            default -> info(p, "Facility: designate <tier> · company <tier> · detail <id> · close <id> · audit <id> · riot <id> <feed|concede|force>");
        }
    }

    /**
     * The facility detail's text readout (full-audit fix FA-J2): the
     * facility header the GUI detail prints, plus its held prisoners —
     * subject name, custody id, kind, captured day, escape attempts,
     * ransom. The text leg previously printed per-facility held COUNTS
     * only, and no subcommand tied a custody id to a facility or a name.
     */
    private void facilityDetail(Player p, String facilityId) {
        var fac = manager.data().facilityById(facilityId);
        if (fac == null) { err(p, "No such facility: " + facilityId); return; }
        var held = manager.data().custodyInFacility(fac.id);
        PrisonMath.Facility tier;
        try { tier = PrisonMath.Facility.valueOf(fac.tier.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException e) { tier = PrisonMath.Facility.JAIL; }
        ok(p, fac.tier + " — " + fac.id + " (" + fac.operatorKind + ") at " + fac.world + " " + fac.x + "," + fac.y + "," + fac.z
                + " (" + fac.claimKey + ")");
        info(p, " Held " + held.size() + "/" + PrisonMath.capacity(tier) + ", guards " + fac.guardsAssigned
                + ", alertness " + fac.alertness + ", corruption " + String.format(Locale.US, "%.0f", fac.corruption) + "%"
                + ", riot " + String.format(Locale.US, "%.0f", fac.riotPressure * 100) + "%"
                + ", fed " + (fac.fedToday ? "yes" : "NO") + ", last audit day " + fac.lastAuditDay
                + ", deaths in custody " + fac.deathsInCustody + ", escapes " + fac.escapes + ", " + fac.status);
        if (held.isEmpty()) { info(p, " This facility holds nobody."); return; }
        for (CustodyRec cu : held) {
            info(p, " " + cu.subjectName + " — custody " + cu.id + ", " + cu.kind
                    + ", captured day " + cu.capturedDay + ", escape attempts " + cu.escapeAttempts
                    + ", ransom " + money(manager.ransomQuote(cu)));
        }
    }

    private void custody(Player p, String[] args) {
        if (args.length < 2) { info(p, "Custody: assign <custody id> <facility id> · release <id> · pardon <id> · execute <id>"); return; }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "assign" -> {
                if (args.length < 4) { info(p, "Usage: /justice custody assign <custody id> <facility id>"); return; }
                ok(p, manager.assignCustody(args[2], args[3], p));
            }
            case "release" -> {
                if (args.length < 3) { info(p, "Usage: /justice custody release <custody id>"); return; }
                ok(p, manager.releaseCustody(args[2], p, "COMMAND"));
            }
            case "pardon" -> {
                if (args.length < 3) { info(p, "Usage: /justice custody pardon <custody id>"); return; }
                ok(p, manager.pardonCustody(args[2], p));
            }
            case "execute" -> {
                if (args.length < 3) { info(p, "Usage: /justice custody execute <custody id> — twice: the first run arms it, the second executes"); return; }
                // Two-step confirm, the GUI's safeguard on the text leg too
                // (parity fix 1.1.2, audit V10): the most irreversible action
                // in the plugin no longer fires on a single typed command.
                // 1.1.8 (audit NEW-2): the second invocation executes only
                // inside the arm window (FlowMath.stateLive) — a stale arm
                // re-arms below and never fires.
                Long armedAt = executeArmedAt.get(p.getUniqueId());
                boolean liveArm = args[2].equals(executeArmed.get(p.getUniqueId()))
                        && armedAt != null && FlowMath.stateLive(armedAt, System.currentTimeMillis(), armTtlMillis());
                if (!liveArm) {
                    executeArmed.put(p.getUniqueId(), args[2]);
                    executeArmedAt.put(p.getUniqueId(), System.currentTimeMillis());
                    CustodyRec target = manager.data().custodyById(args[2]);
                    if (target == null) { executeArmed.remove(p.getUniqueId()); executeArmedAt.remove(p.getUniqueId()); err(p, "No such custody record."); return; }
                    err(p, "EXECUTE " + target.subjectName + " (" + args[2] + ")? This is the worst atrocity class"
                            + " — deaths-ledgered, annals-posted, a grievance on your faction forever."
                            + " Run /justice custody execute " + args[2] + " again within " + (armTtlMillis() / 1000)
                            + "s to confirm — after that the arm lapses and the run only re-arms. There is no third step.");
                    return;
                }
                executeArmed.remove(p.getUniqueId());
                executeArmedAt.remove(p.getUniqueId());
                ok(p, manager.executeCustody(args[2], p));
            }
            default -> info(p, "Custody: assign <custody id> <facility id> · release <id> · pardon <id> · execute <id>");
        }
    }

    // ------------------------------------------------------------ your case: negotiation & oaths (§J6/§J8)

    private void yourCase(Player p) {
        hub.openYourCase(p);
        var d = manager.data();
        String key = p.getUniqueId().toString();
        boolean anything = false;
        for (OffenseRec o : d.offenses) {
            if (!o.offenderKey.equals(key)) continue;
            anything = true;
            info(p, "Offense " + o.id + " — " + LawMath.label(o.offenseId) + " in " + manager.nameOf(o.faction)
                    + ", " + o.status + ", evidence " + String.format(Locale.US, "%.1f", manager.evidenceOf(o))
                    + (o.bounty > 0 ? ", bounty on you " + money(o.bounty) : ""));
        }
        for (CaseRec c : d.cases) {
            if (!c.accusedKey.equals(key)) continue;
            anything = true;
            info(p, "Case " + c.id + " — " + LawMath.label(c.offenseId) + " (" + c.severity + "), " + c.state
                    + (c.plea.isEmpty() ? "" : ", plea " + c.plea)
                    + (c.machineSentenced ? " — Sentenced by the Faction Director — no human authority was available (branch "
                    + c.fallbackBranch + ", §J7)" : ""));
        }
        CustodyRec cu = d.activeCustodyOf(key);
        if (cu != null) {
            anything = true;
            long now = System.currentTimeMillis();
            double servedFrac = 0;
            if (cu.releaseAtMillis > cu.capturedAtMillis && cu.capturedAtMillis > 0)
                servedFrac = Math.max(0, Math.min(1, (now - cu.capturedAtMillis) / (double) (cu.releaseAtMillis - cu.capturedAtMillis)));
            double credibility = PrisonMath.petitionCredibility(d.oathBreaks.getOrDefault(key, 0));
            double comm = manager.commutationQuote(cu);
            ok(p, "IN CUSTODY (" + cu.kind + ") — held by " + manager.nameOf(cu.holderFaction)
                    + " at " + (cu.facilityId.isEmpty() ? "in transit" : cu.facilityId) + ".");
            // The release date rides the text readout too (full-audit fix
            // FA-J10): the GUI custody item has always printed it; it is
            // the single most actionable number a prisoner has.
            info(p, cu.releaseAtMillis > 0
                    ? " Release at: " + new java.text.SimpleDateFormat("yyyy-MM-dd").format(new java.util.Date(cu.releaseAtMillis)) + " (offline time counts, §J5)"
                    : " No fixed release — POW / indefinite holding");
            info(p, " Leverage (§J6, shown not hidden): ransom value " + money(manager.ransomQuote(cu))
                    + " · time served " + String.format(Locale.US, "%.0f", servedFrac * 100) + "%"
                    + " · petition credibility " + String.format(Locale.US, "%.2f", credibility)
                    + " · commutation " + (comm >= 0 ? money(comm) : "not purchasable under this government"));
            info(p, " Ways out: /justice escape <tunnel|walkout|riot> · /justice bribe <amount> · /justice commute · /justice ransom"
                    + " · /justice petition <channel> <kind> [amount] [words…] · /justice oath swear [terms…]");
            // Filed petitions + their answers (pre-deploy fix PD-2): the GUI
            // Your Case panel has always printed them from petitionsFor; the
            // text twin printed offenses/cases/custody only, so a text filer
            // could file a petition but never learn its answer. Same manager
            // data, same fields (kind → channel, words, status).
            for (var pet : d.petitionsFor(cu.id)) {
                info(p, " Petition " + pet.id + " — " + pet.kind + " → " + pet.channel
                        + ", status " + pet.status
                        + (pet.amount > 0 ? ", offers " + money(pet.amount) : "")
                        + (pet.text.isEmpty() ? "" : " — " + pet.text));
            }
        }
        if (!anything) ok(p, "Your record is clean — no offenses, no cases, no custody.");
    }

    private void petition(Player p, String[] args) {
        // Respond is the HOLDER side's act, not the prisoner's (parity fix
        // 1.1.2, audit V2): it must not pass the in-custody gate below.
        // The GUI custody panel has always answered petitions; the text
        // leg could only create them — its completer even carried a
        // petitionIds() helper nothing referenced.
        if (args.length >= 2 && args[1].equalsIgnoreCase("respond")) {
            if (args.length < 4) { info(p, "Usage: /justice petition respond <petition id> <accept|refuse> — answer a petition filed on a prisoner (holder-side authority, §J6)"); return; }
            String answer = args[3].toLowerCase(Locale.ROOT);
            if (!answer.equals("accept") && !answer.equals("refuse") && !answer.equals("deny")) {
                info(p, "Answer accept or refuse: /justice petition respond " + args[2] + " <accept|refuse>");
                return;
            }
            ok(p, manager.respondPetition(args[2], p, answer.equals("accept")));
            return;
        }
        CustodyRec cu = ownCustody(p);
        if (cu == null) { err(p, "You are not in custody — petitions are a prisoner's instrument (§J6)."); return; }
        if (args.length < 3) { info(p, "Usage: /justice petition <own|own-faction|captor|faith> <kind> [amount] [words…] — kinds: PAYMENT LABOR_PLEDGE INFO_OFFER PAROLE_OATH EXCHANGE RELEASE · or answer one: /justice petition respond <id> <accept|refuse>"); return; }
        String channel = switch (args[1].toLowerCase(Locale.ROOT)) {
            case "own", "own-faction", "own_faction", "faction" -> "OWN_FACTION";
            case "captor" -> "CAPTOR";
            case "faith" -> "FAITH";
            default -> args[1].toUpperCase(Locale.ROOT);
        };
        String kind = args[2].toUpperCase(Locale.ROOT);
        double amount = 0;
        int textFrom = 3;
        if (args.length > 3) {
            Double v = parseDouble(args[3]);
            if (v != null) { amount = v; textFrom = 4; }
        }
        String text = args.length > textFrom ? String.join(" ", Arrays.copyOfRange(args, textFrom, args.length)) : "";
        ok(p, manager.createPetition(cu.id, p, channel, kind, amount, text));
    }

    private void oath(Player p, String[] args) {
        if (args.length < 2) { info(p, "Oath: /justice oath swear [terms…] · /justice oath break <subject key>"); return; }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "swear" -> {
                CustodyRec cu = ownCustody(p);
                if (cu == null) { err(p, "You are not in custody — a parole oath is sworn from a cell (§J6)."); return; }
                String terms = args.length > 2 ? String.join(" ", Arrays.copyOfRange(args, 2, args.length)) : "";
                ok(p, manager.swearParoleOath(cu.id, p, terms));
            }
            case "break" -> {
                if (args.length < 3) { info(p, "Usage: /justice oath break <subject key> — record an oath-break (ledgered dishonor, §J6)"); return; }
                ok(p, manager.recordOathBreak(args[2], p));
            }
            default -> info(p, "Oath: /justice oath swear [terms…] · /justice oath break <subject key>");
        }
    }

    // ------------------------------------------------------------ contracts & ledgers (§J13/§J5)

    private void contract(Player p, FactionsHook.FactionInfo f, String[] args) {
        if (args.length < 2) { hub.openContracts(p); info(p, "Contract: sign <company> [perdiem] · inspect <id> · terminate <id> · list"); return; }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "sign" -> {
                if (!requireLeader(p, p, f)) return;
                if (args.length < 3) { info(p, "Usage: /justice contract sign <company name> [per-diem]"); return; }
                double perDiem = manager.plugin().getConfig().getDouble("private.per-diem-default", 20);
                int nameEnd = args.length;
                if (args.length > 3) {
                    Double v = parseDouble(args[args.length - 1]);
                    if (v != null) { perDiem = v; nameEnd = args.length - 1; }
                }
                String company = String.join(" ", Arrays.copyOfRange(args, 2, nameEnd));
                ok(p, manager.signContract(p, company, perDiem));
            }
            case "inspect" -> {
                if (args.length < 3) { info(p, "Usage: /justice contract inspect <contract id>"); return; }
                ok(p, manager.inspectContract(args[2], p));
            }
            case "terminate" -> {
                if (!requireLeader(p, p, f)) return;
                if (args.length < 3) { info(p, "Usage: /justice contract terminate <contract id>"); return; }
                ok(p, manager.terminateContract(args[2], p));
            }
            case "list" -> contractList(p, f);
            default -> info(p, "Contract: sign <company> [perdiem] · inspect <id> · terminate <id> · list");
        }
    }

    /**
     * The contract list's text readout (full-audit fix FA-J1): the same
     * records and fields the Contracts panel prints — id, company,
     * per-diem, status, since-day, deaths/escapes and the corrections
     * bid factor. The text leg previously opened the GUI and printed
     * nothing, so a text-only leader learned a contract's id only from
     * tab completion, with no terms attached.
     */
    private void contractList(Player p, FactionsHook.FactionInfo f) {
        hub.openContracts(p);
        if (!requireFaction(p, f)) return;
        boolean any = false;
        for (var ct : manager.data().contracts) {
            if (!f.id().equals(ct.factionId)) continue;
            any = true;
            double penalty = JusticeMath.correctionsBidPenalty(ct.deaths, ct.escapes);
            info(p, ct.id + " — " + ct.companyName + ", per-diem " + money(ct.perDiem) + "/prisoner/day, " + ct.status
                    + ", since day " + ct.sinceDay + ", deaths " + ct.deaths + ", escapes " + ct.escapes
                    + ", corrections bid factor " + String.format(Locale.US, "%.2f", penalty) + " (§J13)");
        }
        if (!any) info(p, "No private-prison contracts stand for " + f.name() + ".");
    }

    private void ledger(Player p, FactionsHook.FactionInfo f) {
        hub.openRecords(p);
        var d = manager.data();
        if (f != null) {
            List<String> mine = new ArrayList<>();
            for (String line : d.ledger)
                if (line.contains(f.id().toString()) || line.contains(f.name())) mine.add(line);
            List<String> show = mine.isEmpty() ? d.ledger : mine;
            ok(p, "Sentence ledger — " + f.name() + " (latest 10; sentences are public record, §J5):");
            for (int i = Math.max(0, show.size() - 10); i < show.size(); i++) info(p, " " + show.get(i));
            if (show.isEmpty()) info(p, " Nothing ledgered yet.");
        }
        ok(p, "Deaths in custody (always ledgered, with cause, §J6):");
        for (int i = Math.max(0, d.deathsLedger.size() - 10); i < d.deathsLedger.size(); i++) info(p, " " + d.deathsLedger.get(i));
        if (d.deathsLedger.isEmpty()) info(p, " None. May it stay that way.");
    }

    private void help(Player p) {
        p.sendMessage("§6[Justice] Law, courts and prisons — everything also lives in the /justice GUI (INTERFACE LAW).");
        p.sendMessage("§e/justice §7— hub · §e/justice law §7— your faction's code (§J2)");
        p.sendMessage("§e/justice law enable|disable <offense> §7· §e/justice law severity <offense> <band> §7· §e/justice law banprison <on|off> §7· §e/justice law combat <ENABLED|RESTRICTED|DISABLED> §7· §e/justice law combatforbid <on|off>");
        p.sendMessage("§e/justice report <player|npc:name> <offense> [witnesses] §7· §e/justice offenses §7· §e/justice warrant <id> §7· §e/justice arrest <id> §7· §e/justice bounty");
        p.sendMessage("§e/justice docket §7· §e/justice plea <case> <guilty|not-guilty|no-contest> §7· §e/justice vote <case> <convict|acquit> §7· §e/justice trial <case>");
        p.sendMessage("§e/justice combat demand|accuser|confirm|champion|consent|withdraw|status|answer|refuse|vote|bond|bless|result §7(§J14) · §e/justice combat civil <player> §7· §e/justice combat civilresult <bout> <winner> §7· §e/justice combatresult <case> <win|lose> §7· §e/justice combat post §7· §e/justice sentence <case> <kind> [fine] [days] [minutes] §7· §e/justice review <case> <uphold|reduce|void>");
        p.sendMessage("§e/justice prison list §7· §e/justice facility designate|company <tier> §7· §e/justice facility detail|close|audit <id> §7· §e/justice facility riot <id> <feed|concede|force>");
        p.sendMessage("§e/justice custody assign <custody> <facility> §7· §e/justice custody release|pardon <id> §7· §e/justice custody execute <id> §7(run twice — the first arms it) · §e/justice amnesty");
        p.sendMessage("§e/justice case §7— your own record (incl. your filed petitions + their answers) · §e/justice escape <tunnel|walkout|riot> §7· §e/justice bribe <amount> §7· §e/justice commute §7· §e/justice ransom");
        p.sendMessage("§e/justice petition <own|captor|faith> <kind> [amount] [words…] §7· §e/justice petition respond <id> <accept|refuse> §7· §e/justice oath swear [terms…] §7· §e/justice oath break <subject>");
        p.sendMessage("§e/justice contract sign <company> [perdiem] §7· §e/justice contract inspect|terminate <id> §7· §e/justice contract list §7· §e/justice records <player> §7· §e/justice ledger");
    }

    // ------------------------------------------------------------ admin (argutusjustice.admin / console)

    private boolean admin(CommandSender sender, String[] args) {
        if (sender instanceof Player && !sender.hasPermission("argutusjustice.admin")) {
            err(sender, "Admin only.");
            return true;
        }
        if (args.length < 2) {
            info(sender, "admin: status | daily | surface | combat");
            return true;
        }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "status" -> ok(sender, manager.statusLine());
            case "combat" -> {
                // §J14.11 admin/RCON readout: pending demands + scheduled bouts.
                // Read-only — no admin surface can order, judge or void a bout (§J14.9).
                boolean any = false;
                for (var b : manager.data().bouts) {
                    if (b.isTerminal()) continue;
                    any = true;
                    info(sender, "Bout " + b.id + " [" + b.kind + "] " + b.state + " — " + b.accusedName + " vs court of "
                            + manager.nameOf(b.faction) + (b.caseId.isEmpty() ? " (civil)" : ", case " + b.caseId)
                            + (b.capitalBout ? ", CAPITAL (death bout)" : "")
                            + ("SCHEDULED".equals(b.state) ? ", presiding " + (b.presidedBy.isEmpty() ? "referee/Director-scheduled" : b.presidedBy) : ""));
                }
                if (!any) info(sender, "No combat demands pending and no bouts scheduled (§J14).");
            }
            case "daily" -> { manager.runDailyCycle(); ok(sender, "Daily cycle run — facilities staffed, fed, audited; terms and releases processed (§J13)."); }
            case "surface" -> {
                if (sender instanceof Player p) {
                    List<String> lines = manager.surfaceReviews(p);
                    if (lines.isEmpty()) info(sender, "No machine-sentenced cases surface for you.");
                    else for (String line : lines) ok(sender, line);
                } else {
                    int total = 0;
                    for (Player online : Bukkit.getOnlinePlayers()) total += manager.surfaceReviews(online).size();
                    info(sender, total + " machine-sentenced review line(s) surface across online authority players (§J7).");
                }
            }
            default -> info(sender, "admin: status | daily | surface | combat");
        }
        return true;
    }

    // ------------------------------------------------------------ tab completion

    private static final List<String> SUBS = List.of("help", "law", "report", "offenses", "warrant", "arrest", "bounty",
            "docket", "plea", "vote", "trial", "combat", "combatresult", "sentence", "review", "prison", "facility",
            "custody", "case", "escape", "bribe", "commute", "ransom", "petition", "oath", "amnesty", "contract",
            "records", "ledger", "admin");
    private static final List<String> SEVERITIES = List.of("MINOR", "MODERATE", "SERIOUS", "CAPITAL");
    private static final List<String> TIERS = List.of("JAIL", "STOCKADE", "PRISON");
    private static final List<String> SENTENCE_KINDS = List.of("FINE", "RESTITUTION", "LABOR", "JAIL", "PROBATION",
            "EXILE", "EXECUTION", "OUTLAWRY");
    private static final List<String> PETITION_KINDS = List.of("PAYMENT", "LABOR_PLEDGE", "INFO_OFFER", "PAROLE_OATH",
            "EXCHANGE", "RELEASE");

    private static List<String> filter(List<String> options, String prefix) {
        List<String> out = new ArrayList<>();
        String low = prefix.toLowerCase(Locale.ROOT);
        for (String o : options) if (o.toLowerCase(Locale.ROOT).startsWith(low)) out.add(o);
        return out;
    }

    private List<String> offenseIds(String prefix) { return filter(new ArrayList<>(LawMath.OFFENSES), prefix); }

    /**
     * Warrant completion (full-audit fix FA-J5): the own-jurisdiction
     * records a warrant may still issue on, scoped by the same predicate
     * the manager enforces ({@link JusticeMath#warrantActionable} — OPEN
     * and WARRANT records only). The completion previously offered every
     * own-faction record, including DOCKETED and CLOSED ones the manager
     * now refuses. Jurisdiction scoping unchanged (the manager's warrant
     * rule is jurisdiction-only, PD-1).
     */
    private List<String> warrantRecIds(Player p, String prefix) {
        List<String> ids = new ArrayList<>();
        var f = p == null ? null : factionOf(p);
        var list = f != null ? manager.data().offensesOf(f.id()) : manager.data().offenses;
        for (OffenseRec o : list) if (JusticeMath.warrantActionable(o.status)) ids.add(o.id);
        return filter(ids, prefix);
    }

    /**
     * Arrest completion (pre-deploy fix PD-1): the ids THIS caller could
     * lawfully arrest on — every WARRANT record server-wide (the §J3 bounty
     * rule pays any deliverer) plus the caller's own jurisdiction's open
     * records when they hold authority there. Scoped by the same predicate
     * the manager enforces ({@link JusticeMath#arrestActionable}); the
     * warrant subcommand keeps its own-faction scoping above, because the
     * manager's warrant rule is jurisdiction-only.
     */
    private List<String> arrestRecIds(Player p, String prefix) {
        List<String> ids = new ArrayList<>();
        var f = p == null ? null : factionOf(p);
        boolean authority = f != null && manager.isAuthority(f, p.getUniqueId());
        for (OffenseRec o : manager.data().offenses) {
            boolean jurisdiction = authority && f != null && o.faction != null && o.faction.equals(f.id());
            if (JusticeMath.arrestActionable(o.status, jurisdiction)) ids.add(o.id);
        }
        return filter(ids, prefix);
    }

    private List<String> caseIds(Player p, String prefix) {
        List<String> ids = new ArrayList<>();
        var f = p == null ? null : factionOf(p);
        var list = f != null ? manager.data().casesOf(f.id()) : manager.data().cases;
        for (CaseRec c : list) ids.add(c.id);
        // Accused-side reach (full-audit fix FA-J9): the GUI reaches a case
        // where the caller is the ACCUSED in a foreign jurisdiction — Your
        // Case lists the caller's own cases server-wide and the case panel
        // renders plea / combat buttons there — and /justice case prints
        // those ids, so the acts work typed. Completion now offers them too.
        if (p != null) {
            String key = p.getUniqueId().toString();
            for (CaseRec c : manager.data().cases)
                if (key.equals(c.accusedKey) && !ids.contains(c.id)) ids.add(c.id);
        }
        return filter(ids, prefix);
    }

    /**
     * Combat status/consent completion (full-audit fix FA-J9): both
     * parsers accept a case id OR a bout id — consentToCombat and
     * combatStatusLines resolve either — so completion offers both
     * sets, not case ids only.
     */
    private List<String> caseAndBoutIds(Player p, String prefix) {
        List<String> ids = new ArrayList<>(caseIds(p, ""));
        for (var b : manager.data().bouts) if (!ids.contains(b.id)) ids.add(b.id);
        return filter(ids, prefix);
    }

    private List<String> custodyIds(String prefix) {
        List<String> ids = new ArrayList<>();
        for (CustodyRec cu : manager.data().custody) if ("HELD".equals(cu.status)) ids.add(cu.id);
        return filter(ids, prefix);
    }

    private List<String> facilityIds(String prefix) {
        List<String> ids = new ArrayList<>();
        for (var fac : manager.data().facilities) ids.add(fac.id);
        return filter(ids, prefix);
    }

    private List<String> contractIds(String prefix) {
        List<String> ids = new ArrayList<>();
        for (var ct : manager.data().contracts) ids.add(ct.id);
        return filter(ids, prefix);
    }

    private List<String> petitionIds(String prefix) {
        List<String> ids = new ArrayList<>();
        for (var pet : manager.data().petitions) if ("PENDING".equals(pet.status)) ids.add(pet.id);
        return filter(ids, prefix);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        Player p = sender instanceof Player pl ? pl : null;
        if (args.length == 1) return filter(SUBS, args[0]);
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            return switch (sub) {
                case "law" -> filter(List.of("list", "enable", "disable", "severity", "banprison", "combat", "combatforbid"), args[1]);
                // warrant stays jurisdiction-scoped and is now also
                // status-scoped (FA-J5); arrest completes the caller's
                // actionable set incl. foreign warrants (PD-1).
                case "warrant" -> warrantRecIds(p, args[1]);
                case "arrest" -> arrestRecIds(p, args[1]);
                case "combat" -> filter(List.of("demand", "accuser", "confirm", "champion", "consent", "withdraw", "status",
                        "answer", "refuse", "vote", "bond", "bless", "result", "post", "civil", "civilresult"), args[1]);
                case "plea", "vote", "trial", "combatresult", "sentence", "review" -> caseIds(p, args[1]);
                case "prison" -> filter(List.of("list"), args[1]);
                case "facility" -> filter(List.of("designate", "company", "detail", "close", "audit", "riot"), args[1]);
                case "custody" -> filter(List.of("assign", "release", "pardon", "execute"), args[1]);
                case "escape" -> filter(List.of("tunnel", "walkout", "riot"), args[1]);
                case "petition" -> filter(List.of("own", "captor", "faith", "respond"), args[1]);
                case "oath" -> filter(List.of("swear", "break"), args[1]);
                case "contract" -> filter(List.of("sign", "inspect", "terminate", "list"), args[1]);
                case "records" -> {
                    List<String> names = new ArrayList<>();
                    for (Player online : Bukkit.getOnlinePlayers()) names.add(online.getName());
                    yield filter(names, args[1]);
                }
                case "admin" -> filter(List.of("status", "daily", "surface", "combat"), args[1]);
                case "report" -> {
                    List<String> names = new ArrayList<>();
                    for (Player online : Bukkit.getOnlinePlayers()) names.add(online.getName());
                    yield filter(names, args[1]);
                }
                default -> List.of();
            };
        }
        if (args.length == 3) {
            return switch (sub) {
                case "combat" -> {
                    String cop = args[1].toLowerCase(Locale.ROOT);
                    if (cop.equals("civil") || cop.equals("post")) {
                        List<String> names = new ArrayList<>();
                        for (Player online : Bukkit.getOnlinePlayers()) names.add(online.getName());
                        if (cop.equals("post")) { names.add("self"); names.add("none"); }
                        yield filter(names, args[2]);
                    }
                    if (cop.equals("civilresult")) {
                        List<String> ids = new ArrayList<>();
                        for (var b : manager.data().bouts) if ("CIVIL".equals(b.kind)) ids.add(b.id);
                        yield filter(ids, args[2]);
                    }
                    // status/consent take a bout id as well as a case id (FA-J9).
                    if (cop.equals("status") || cop.equals("consent")) yield caseAndBoutIds(p, args[2]);
                    yield caseIds(p, args[2]);
                }
                case "law" -> {
                    if (args[1].equalsIgnoreCase("enable") || args[1].equalsIgnoreCase("disable")
                            || args[1].equalsIgnoreCase("severity")) yield offenseIds(args[2]);
                    if (args[1].equalsIgnoreCase("banprison") || args[1].equalsIgnoreCase("combatforbid")) yield filter(List.of("on", "off"), args[2]);
                    if (args[1].equalsIgnoreCase("combat")) yield filter(List.of("ENABLED", "RESTRICTED", "DISABLED"), args[2]);
                    yield List.of();
                }
                case "report" -> offenseIds(args[2]);
                case "plea" -> filter(List.of("guilty", "not-guilty", "no-contest"), args[2]);
                case "vote" -> filter(List.of("convict", "acquit"), args[2]);
                case "combatresult" -> filter(List.of("win", "lose"), args[2]);
                case "sentence" -> filter(SENTENCE_KINDS, args[2]);
                case "review" -> filter(List.of("uphold", "reduce", "void"), args[2]);
                case "facility" -> {
                    if (args[1].equalsIgnoreCase("designate") || args[1].equalsIgnoreCase("company")) yield filter(TIERS, args[2]);
                    if (args[1].equalsIgnoreCase("detail") || args[1].equalsIgnoreCase("close") || args[1].equalsIgnoreCase("audit")
                            || args[1].equalsIgnoreCase("riot")) yield facilityIds(args[2]);
                    yield List.of();
                }
                case "custody" -> {
                    if (args[1].equalsIgnoreCase("assign") || args[1].equalsIgnoreCase("release")
                            || args[1].equalsIgnoreCase("pardon") || args[1].equalsIgnoreCase("execute")) yield custodyIds(args[2]);
                    yield List.of();
                }
                case "petition" -> {
                    // "respond" wires the long-dead petitionIds() helper (V2).
                    if (args[1].equalsIgnoreCase("respond")) yield petitionIds(args[2]);
                    yield filter(PETITION_KINDS, args[2]);
                }
                case "oath" -> {
                    // V14: oath break's subject position completed nothing.
                    if (args[1].equalsIgnoreCase("break")) {
                        List<String> keys = new ArrayList<>();
                        for (var o : manager.data().oaths) if (!o.broken) keys.add(o.subjectKey);
                        yield filter(keys, args[2]);
                    }
                    yield List.of();
                }
                case "contract" -> {
                    if (args[1].equalsIgnoreCase("inspect") || args[1].equalsIgnoreCase("terminate")) yield contractIds(args[2]);
                    yield List.of();
                }
                default -> List.of();
            };
        }
        if (args.length == 4) {
            if (sub.equals("combat")) {
                return switch (args[1].toLowerCase(Locale.ROOT)) {
                    case "champion", "post" -> {
                        List<String> names = new ArrayList<>(List.of("self"));
                        for (Player online : Bukkit.getOnlinePlayers()) names.add(online.getName());
                        yield filter(names, args[3]);
                    }
                    case "result" -> filter(List.of("win", "lose", "draw", "accused-no-show", "court-no-show"), args[3]);
                    case "vote" -> filter(List.of("yes", "no"), args[3]);
                    case "refuse" -> filter(CombatMath.LAWFUL_REFUSAL_GROUNDS, args[3]);
                    case "civilresult" -> {
                        var b = manager.data().boutById(args[2]);
                        yield b == null ? List.of() : filter(List.of(b.accuserName, b.accusedName), args[3]);
                    }
                    default -> List.of();
                };
            }
            if (sub.equals("law") && args[1].equalsIgnoreCase("severity")) return filter(SEVERITIES, args[3]);
            if (sub.equals("facility") && args[1].equalsIgnoreCase("riot")) return filter(List.of("feed", "concede", "force"), args[3]);
            if (sub.equals("custody") && args[1].equalsIgnoreCase("assign")) return facilityIds(args[3]);
            if (sub.equals("petition") && args[1].equalsIgnoreCase("respond")) return filter(List.of("accept", "refuse"), args[3]);
        }
        return List.of();
    }
}
