package com.argutus.justice.gui;

import com.argutus.justice.JusticeManager;
import com.argutus.justice.hook.FactionsHook;
import com.argutus.justice.logic.JusticeMath;
import com.argutus.justice.logic.LawMath;
import com.argutus.justice.logic.PrisonMath;
import com.argutus.justice.model.CaseRec;
import com.argutus.justice.model.CustodyRec;
import com.argutus.justice.model.FacilityRec;
import com.argutus.justice.model.LawCodeRec;
import com.argutus.justice.model.OffenseRec;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * /justice GUI hub (SPEC §J9 + the INTERFACE LAW: the GUI is the primary
 * surface; the /justice text command carries full parity — every panel
 * here has a subcommand twin, every button a typed equivalent).
 *
 * Panels: the hub, the LAW CODE editor (§J2 — constitutional greying is
 * EXPLAINED, never silent: a gated article shows its gate reason in
 * lore, and every article shows its enactment date because no law
 * applies retroactively), WARRANTS &amp; the bounty board (§J3),
 * the COURT DOCKET (§J4 + the §J7 fallback-jurisdiction states),
 * the CASE panel (pleas, jury votes, trial by combat, sentencing,
 * machine-sentence review), PRISONS (§J6/§J13 — facilities, custody,
 * contracts), YOUR CASE (the prisoner's own view: the three release
 * paths of §J6 with honest numbers shown) and RECORDS (§J5/§J8 —
 * rap sheets and the ledgers).
 *
 * Structure mirrors CrownHub: title prefix, viewOf / slotActions maps,
 * begin()/act() helpers, a back button, chat capture for free-text
 * inputs. All state changes go through JusticeManager — this class
 * renders and dispatches, it never mutates records itself.
 */
public final class JusticeHub implements Listener {
    private static final String T = "§8Argutus Justice";
    private final JusticeManager manager;

    private final Map<UUID, String> viewOf = new HashMap<>();
    private final Map<UUID, Map<Integer, String>> slotActions = new HashMap<>();
    /** Chat capture: player -> mode string ("bribe:<custodyId>", "oath:<custodyId>",
     *  "petition:<custodyId>:<channel>:<kind>", "contract", "rap"). Crown idiom. */
    private final Map<UUID, String> pendingInput = new HashMap<>();
    /** The petition kind the player's next petition button will use (cycles in Your Case). */
    private final Map<UUID, String> petitionKind = new HashMap<>();
    /** Execute is a two-click confirm: player -> custody id armed for execution. */
    private final Map<UUID, String> executeArmed = new HashMap<>();

    private static final List<String> PETITION_KINDS =
            List.of("PAYMENT", "LABOR_PLEDGE", "INFO_OFFER", "PAROLE_OATH", "EXCHANGE", "RELEASE");
    private static final List<String> SENTENCE_KINDS =
            List.of("FINE", "RESTITUTION", "LABOR", "JAIL", "PROBATION", "EXILE", "EXECUTION", "OUTLAWRY");
    private static final List<String> SEVERITIES = List.of("MINOR", "MODERATE", "SERIOUS", "CAPITAL");

    public JusticeHub(JusticeManager manager) { this.manager = manager; }

    // ------------------------------------------------------------ helpers (Crown idiom)

    private static ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) { meta.setDisplayName(name); if (lore.length > 0) meta.setLore(List.of(lore)); it.setItemMeta(meta); }
        return it;
    }

    private static Inventory inv(String title, int size) { return Bukkit.createInventory(null, size, T + " · " + title); }

    private FactionsHook.FactionInfo factionOf(Player p) {
        return manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
    }

    private void begin(Player p, String view, Inventory inv) {
        viewOf.put(p.getUniqueId(), view);
        slotActions.put(p.getUniqueId(), new HashMap<>());
        inv.setItem(inv.getSize() - 5, item(Material.ARROW, "§e← Back"));
        slotActions.get(p.getUniqueId()).put(inv.getSize() - 5, "nav:HUB");
    }

    private void act(Player p, Inventory inv, int slot, ItemStack it, String action) {
        inv.setItem(slot, it);
        slotActions.get(p.getUniqueId()).put(slot, action);
    }

    /** ownerId/clientFaction identity compare that survives either UUID or String storage. */
    private static boolean sameId(UUID id, Object other) {
        return id != null && other != null && id.toString().equals(String.valueOf(other));
    }

    private static String date(long millis) {
        return millis <= 0 ? "—" : new SimpleDateFormat("yyyy-MM-dd").format(new Date(millis));
    }

    private static String money(double v) { return String.format(Locale.US, "%.0f", v); }

    private JusticeMath.Severity severityOf(String s) {
        try { return JusticeMath.Severity.valueOf(s == null ? "MODERATE" : s.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException e) { return JusticeMath.Severity.MODERATE; }
    }

    private PrisonMath.Facility tierOf(String tier) {
        try { return PrisonMath.Facility.valueOf(tier == null ? "JAIL" : tier.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException e) { return PrisonMath.Facility.JAIL; }
    }

    /** Court flavour line by government (§J4): the court you face is the constitution you live under. */
    private static String courtFlavor(String gov) {
        return switch (gov == null ? "" : gov.toLowerCase(Locale.ROOT)) {
            case "republic" -> "§7Court: §fJury of citizens — player members may sit and vote (§J4)";
            case "fascist" -> "§7Court: §fTribunal — fast, prosecution-weighted (§J4)";
            case "theocracy" -> "§7Court: §fEcclesiastical court — priests judge (§J4)";
            case "collective" -> "§7Court: §fPeople's court — assembly vote (§J4)";
            case "monarchy" -> "§7Court: §fRoyal justice — the leader or an appointed judge (§J4)";
            case "feudal" -> "§7Court: §fLord's court — the claim-holder judges (§J4)";
            case "warband" -> "§7Court: §fTrial by combat may be demanded (§J4)";
            case "junta" -> "§7Court: §fCourt-martial (§J4)";
            case "anarchist" -> "§7Court: §fRestorative circle — restitution or exile by vote (§J4)";
            default -> "§7Court: §fFaction court (§J4)";
        };
    }

    private double warrantThreshold() {
        return manager.plugin().getConfig().getDouble("evidence.warrant-threshold", 50);
    }

    /** §J7 state chip for the docket: the fallback window, shown honestly with its hours left. */
    private String stateChip(CaseRec c) {
        switch (c.state) {
            case "OPEN": return "§eOPEN";
            case "AWAITING_HUMAN": {
                double window = JusticeMath.effectiveFallbackWindowHours(
                        manager.plugin().getConfig().getDouble("fallback.window-hours", 24));
                long leftMs = c.docketedAtMillis + (long) (window * 3_600_000L) - System.currentTimeMillis();
                long hours = Math.max(0, (leftMs + 3_599_999L) / 3_600_000L);
                return "§eAWAITING HUMAN AUTHORITY §7(" + hours + "h left in the fallback window)";
            }
            case "COMBAT_PENDING": return "§cCOMBAT PENDING";
            case "HUMAN_TRIED": return "§aTRIED — awaiting sentence";
            case "MACHINE_SENTENCED": return "§dMACHINE-SENTENCED §7(branch: " + c.fallbackBranch + ")";
            case "UNDER_REVIEW": return "§dUNDER REVIEW";
            case "FINAL": return "§7FINAL";
            case "ACQUITTED": return "§aACQUITTED";
            case "DISMISSED": return "§7DISMISSED";
            default: return "§f" + c.state;
        }
    }

    // ------------------------------------------------------------ hub (§J9)

    public void openHub(Player p) {
        var f = factionOf(p);
        Inventory inv = inv("Justice", 27);
        viewOf.put(p.getUniqueId(), "HUB");
        slotActions.put(p.getUniqueId(), new HashMap<>());
        String key = p.getUniqueId().toString();
        var d = manager.data();
        CustodyRec myCustody = d.activeCustodyOf(key);
        if (f == null) {
            inv.setItem(4, item(Material.BARRIER, "§cYou are not in a faction",
                    "§7Justice needs a lawgiver (§J1). Law, courts and prisons",
                    "§7attach to factions — join or found one first.",
                    "§7Your own record is still yours to see:"));
            act(p, inv, 13, item(Material.PAPER, "§eYour Case", "§7Your offenses, cases and custody, if any"), "nav:YOURCASE");
            if (myCustody != null)
                inv.setItem(22, item(Material.IRON_BARS, "§cYou are in custody",
                        "§7Held by §f" + manager.nameOf(myCustody.holderFaction) + " §7— see Your Case for the way out (§J6)"));
            p.openInventory(inv);
            return;
        }
        LawCodeRec code = manager.lawCodeOf(f.id());
        long openOffenses = d.offensesOf(f.id()).stream()
                .filter(o -> "OPEN".equals(o.status) || "WARRANT".equals(o.status)).count();
        long warrants = d.offensesOf(f.id()).stream().filter(o -> "WARRANT".equals(o.status)).count();
        long docket = d.casesOf(f.id()).stream()
                .filter(c -> !"FINAL".equals(c.state) && !"ACQUITTED".equals(c.state) && !"DISMISSED".equals(c.state)).count();
        long held = d.custodyHeldBy(f.id()).stream().filter(c -> "HELD".equals(c.status)).count();
        List<String> reviews = manager.surfaceReviews(p);
        inv.setItem(4, item(Material.GOLDEN_HELMET, "§6" + f.name() + " — Justice",
                "§7" + manager.statusLine(),
                "§7Government: §f" + f.governmentId(),
                myCustody != null ? "§cYou are in custody — Your Case shows the way out (§J6)" : "§7Your record: see Your Case"));
        act(p, inv, 10, item(Material.WRITABLE_BOOK, "§eLaw Code",
                "§7Your faction's articles (§J2)",
                "§7" + (code == null ? 0 : code.articles.size()) + " articles on the books"), "nav:LAW");
        act(p, inv, 12, item(Material.IRON_SWORD, "§eWarrants & Bounties",
                "§7Open offenses, evidence, the bounty board (§J3)",
                "§7" + openOffenses + " open · " + warrants + " under warrant"), "nav:WARRANTS");
        act(p, inv, 14, item(Material.BOOK, "§eCourt Docket",
                "§7Cases and their §J7 states (§J4)",
                "§7" + docket + " on the docket"), "nav:DOCKET");
        act(p, inv, 16, item(Material.IRON_BARS, "§ePrisons",
                "§7Facilities, custody, private contracts (§J6/§J13)",
                "§7" + held + " held by your faction"), "nav:PRISONS");
        act(p, inv, 19, item(Material.PAPER, "§eYour Case",
                "§7Your offenses, cases, custody — and the three ways out (§J6)"), "nav:YOURCASE");
        act(p, inv, 21, item(Material.CHEST, "§eRecords",
                "§7Rap sheets, sentence ledger, deaths in custody (§J5/§J8)"), "nav:RECORDS");
        if (code != null && code.lawPending)
            inv.setItem(22, item(Material.BELL, "§e⚠ Your law code is the government default",
                    "§7Your law code is the government default — review it in the Law Code panel (§J1).",
                    "§7Nothing is auto-prosecuted under a code your faction hasn't seen."));
        if (!reviews.isEmpty() && manager.isAuthority(f, p.getUniqueId()))
            act(p, inv, 23, item(Material.ENDER_EYE, "§d⚠ Machine sentences await your review",
                    "§7" + reviews.size() + " MACHINE-SENTENCED case(s) surfaced (§J7 safeguard 5).",
                    "§7Click for the review queue in Records."), "nav:RECORDS");
        p.openInventory(inv);
    }

    // ------------------------------------------------------------ law code (§J2)

    public void openLaw(Player p) {
        var f = factionOf(p);
        if (f == null) { openHub(p); return; }
        Inventory inv = inv("Law Code", 54);
        begin(p, "LAW", inv);
        LawCodeRec code = manager.lawCodeOf(f.id());
        boolean leader = manager.isLeader(f, p.getUniqueId());
        String gov = f.governmentId() == null ? "" : f.governmentId().toLowerCase(Locale.ROOT);
        int slot = 0;
        for (String offenseId : LawMath.OFFENSES) {
            if (slot >= 45) break;
            LawCodeRec.Article a = code == null ? null : code.articles.get(offenseId);
            boolean enabled = a != null && a.enabled;
            String severity = a == null ? "MODERATE" : a.severity;
            long enacted = a == null ? 0 : a.enactedAtMillis;
            String gate = manager.articleGateReason(f.id(), offenseId);
            boolean gated = gate != null && !gate.isEmpty();
            Material m = gated ? Material.BARRIER : enabled ? Material.LIME_DYE : Material.GRAY_DYE;
            List<String> lore = new ArrayList<>();
            lore.add("§7Article: §f" + offenseId);
            lore.add("§7State: " + (gated ? "§cCONSTITUTIONALLY BARRED" : enabled ? "§aENABLED" : "§7disabled"));
            lore.add("§7Severity: §f" + severity);
            lore.add("§7Enacted: §f" + date(enacted));
            lore.add("§7Applies to offenses after §f" + date(enacted) + " §7— no retroactivity, anywhere (§J2)");
            if (gated) lore.add("§cWhy greyed: §f" + gate);
            if (!gated) {
                if (leader) {
                    lore.add("§eClick: " + (enabled ? "disable" : "enable") + " this article");
                    lore.add("§eShift-click: cycle severity MINOR→MODERATE→SERIOUS→CAPITAL");
                } else lore.add("§7Read-only — only the faction leader edits the code.");
            }
            act(p, inv, slot++, item(m, (enabled && !gated ? "§a" : "§7") + LawMath.label(offenseId),
                    lore.toArray(new String[0])), "law:" + offenseId);
        }
        if (gov.equals("anarchist"))
            inv.setItem(45, item(Material.PAPER, "§eRestitution only (§J2)",
                    "§7Anarchist codes carry no imprisonment articles — they do not exist to enable.",
                    "§7Every sentence here is restitution, labour-by-agreement, or exile-by-vote."));
        if (gov.equals("republic") && code != null) {
            if (leader) act(p, inv, 46, item(Material.IRON_BARS,
                    (code.privatePrisonBan ? "§a" : "§e") + "Private-prison ban article: " + (code.privatePrisonBan ? "ENACTED" : "not enacted"),
                    "§7A Republic may ban private imprisonment by law (§J13).",
                    "§eClick to " + (code.privatePrisonBan ? "lift" : "enact") + " the ban"), "lawban");
            else inv.setItem(46, item(Material.IRON_BARS, "§7Private-prison ban article: " + (code.privatePrisonBan ? "ENACTED" : "not enacted"),
                    "§7A Republic may ban private imprisonment by law (§J13). Leader edits only."));
        }
        if (code != null && code.lawPending)
            inv.setItem(47, item(Material.BELL, "§eThis code is still law-pending (§J1)",
                    "§7It arrived as your government's default. Reviewing it here is the settlement."));
        // The §J14 trial-by-combat article — its own row: it carries no severity band (§J14.1).
        {
            String cGate = manager.combatArticleGateReason(f.id());
            boolean cGated = cGate != null && !cGate.isEmpty();
            boolean faithGrey = !cGated && manager.faithForbidsCombat(f.id());
            String cState = manager.combatArticleStateOf(f.id());
            List<String> lore = new ArrayList<>();
            lore.add("§7Article: §ftrial-by-combat §7— a law-code article, not an offense (§J14.1)");
            lore.add("§7Government matrix: §f" + com.argutus.justice.logic.CombatMath.matrixPosition(gov));
            lore.add("§7State: " + (cGated ? "§cCONSTITUTIONALLY LOCKED" : faithGrey ? "§cGREYED — the state faith forbids the ordeal" : "§f" + cState));
            if (cGated) lore.add("§cWhy locked: §f" + cGate);
            if (faithGrey) lore.add("§cWhy greyed: §fthe state faith's doctrine forbids the ordeal (§J14.1).");
            if (gov.equals("republic")) {
                lore.add("§7Civil limb (R42): §fconsenting parties may arbitrate by combat"
                        + (code != null && code.constitutionForbidsCombat ? " — CLOSED: this constitution forbids the ordeal entirely" : ""));
                if (leader) lore.add("§eShift-click: toggle the constitution-forbids-ordeal record (R42 gate b)");
            }
            if (!cGated && leader) lore.add("§eClick: cycle ENABLED → RESTRICTED → DISABLED (enactment delay + no retroactivity, §J2)");
            else if (!cGated) lore.add("§7Read-only — only the faction leader edits the code.");
            act(p, inv, 48, item(cGated || faithGrey ? Material.BARRIER : Material.NETHERITE_SWORD,
                    (cGated ? "§7" : "§e") + "Trial by Combat (§J14)", lore.toArray(new String[0])), "lawcombat");
        }
        p.openInventory(inv);
    }

    // ------------------------------------------------------------ warrants & bounty board (§J3)

    public void openWarrants(Player p) {
        var f = factionOf(p);
        if (f == null) { openHub(p); return; }
        Inventory inv = inv("Warrants & Bounties", 54);
        begin(p, "WARRANTS", inv);
        var d = manager.data();
        double threshold = warrantThreshold();
        boolean authority = manager.isAuthority(f, p.getUniqueId());
        int slot = 0;
        for (OffenseRec o : d.offensesOf(f.id())) {
            if (!"OPEN".equals(o.status) && !"WARRANT".equals(o.status)) continue;
            if (slot >= 27) break;
            double ev = manager.evidenceOf(o);
            act(p, inv, slot++, item("WARRANT".equals(o.status) ? Material.IRON_SWORD : Material.PAPER,
                    "§e" + o.offenderName + " — " + LawMath.label(o.offenseId),
                    "§7Record: §f" + o.id,
                    "§7Evidence: §f" + String.format(Locale.US, "%.1f", ev) + " §7/ warrant threshold " + money(threshold)
                            + (ev >= threshold ? " §a(issuable)" : " §c(below — guards may watch, not arrest)"),
                    "§7Status: §f" + o.status + " §7· Bounty: §f" + money(o.bounty),
                    "§7Witnesses " + o.witnesses + " · traces " + String.format(Locale.US, "%.1f", o.traceStrength)
                            + " · guard obs " + o.guardObs,
                    authority ? "§eClick: warrant / arrest actions" : "§7Authority acts on these — you may read them."),
                    "offense:" + o.id);
        }
        if (slot == 0) inv.setItem(4, item(Material.WHITE_BANNER, "§aNo open offenses in " + f.name(),
                "§7The investigations ledger is empty. Peace, or good hiding."));
        // The bounty board (§J3/§J12 QJ3): every active warrant, server-wide.
        inv.setItem(27, item(Material.OAK_SIGN, "§6— Bounty board —",
                "§7Every active warrant on the server. Delivering the wanted",
                "§7ALIVE pays the full bounty; dead pays half (§J3)."));
        slot = 28;
        for (OffenseRec o : d.offenses) {
            if (!"WARRANT".equals(o.status)) continue;
            if (slot >= 49) break;
            boolean own = o.faction != null && o.faction.equals(f.id());
            act(p, inv, slot++, item(Material.PLAYER_HEAD, "§cWANTED: " + o.offenderName,
                    "§7" + LawMath.label(o.offenseId) + " — jurisdiction: §f" + manager.nameOf(o.faction),
                    "§7Bounty: §f" + money(o.bounty) + " §7(alive: full · dead: half)",
                    own ? "§eClick: warrant / arrest actions" : "§eClick: hunt information"), "offense:" + o.id);
        }
        p.openInventory(inv);
    }

    public void openOffense(Player p, String recId) {
        var f = factionOf(p);
        if (f == null) { openHub(p); return; }
        OffenseRec o = manager.data().offenseById(recId);
        if (o == null) { openWarrants(p); return; }
        boolean own = o.faction != null && o.faction.equals(f.id());
        if (!own) { // a hunter reading the board: the hunt information, nothing more (§J3)
            p.sendMessage("§e[Justice] §f" + o.offenderName + " §7— wanted by " + manager.nameOf(o.faction)
                    + " for " + LawMath.label(o.offenseId) + ". Bounty §f" + money(o.bounty)
                    + " §7— delivering them ALIVE pays full, dead pays half (§J3).");
            openWarrants(p);
            return;
        }
        Inventory inv = inv("Offense", 27);
        begin(p, "OFFENSE", inv);
        double ev = manager.evidenceOf(o);
        double threshold = warrantThreshold();
        inv.setItem(4, item(Material.PAPER, "§e" + o.offenderName + " — " + LawMath.label(o.offenseId),
                "§7Record: §f" + o.id + " §7· Status: §f" + o.status,
                "§7Evidence: §f" + String.format(Locale.US, "%.1f", ev) + " §7(threshold " + money(threshold) + ")",
                "§7" + (JusticeMath.warrantIssuable(ev, threshold) ? "§aWarrant issuable" : "§cBelow threshold — no warrant, no arrest"),
                "§7Bounty: §f" + money(o.bounty) + " §7· Recorded " + date(o.atMillis)));
        if (manager.isAuthority(f, p.getUniqueId())) {
            act(p, inv, 11, item(Material.IRON_SWORD, "§eIssue warrant", "§7Posts the bounty and lets guards arrest on sight (§J3)"), "warrant:" + o.id);
            act(p, inv, 15, item(Material.IRON_BARS, "§eArrest", "§7Arrest dockets the case for court (§J3/§J4)"), "arrest:" + o.id);
        } else inv.setItem(13, item(Material.PAPER, "§7Warrants and arrests are authority work."));
        p.openInventory(inv);
    }

    // ------------------------------------------------------------ docket & case (§J4/§J7)

    public void openDocket(Player p) {
        var f = factionOf(p);
        if (f == null) { openHub(p); return; }
        Inventory inv = inv("Court Docket", 54);
        begin(p, "DOCKET", inv);
        int slot = 0;
        for (CaseRec c : manager.data().casesOf(f.id())) {
            if (slot >= 45) break;
            Material m = switch (c.state) {
                case "MACHINE_SENTENCED", "UNDER_REVIEW" -> Material.ENDER_EYE;
                case "COMBAT_PENDING" -> Material.IRON_SWORD;
                case "ACQUITTED" -> Material.LIME_DYE;
                case "FINAL" -> Material.BOOK;
                default -> Material.WRITABLE_BOOK;
            };
            act(p, inv, slot++, item(m, "§e" + c.accusedName + " — " + LawMath.label(c.offenseId),
                    "§7Case: §f" + c.id,
                    "§7State: " + stateChip(c),
                    "§7Severity: §f" + c.severity + " §7· Plea: §f" + (c.plea.isEmpty() ? "not entered" : c.plea),
                    c.machineSentenced ? "§dSentenced by the Faction Director — no human authority was available (§J7)" : "§7Docketed " + date(c.docketedAtMillis),
                    "§eClick: open the case"), "case:" + c.id);
        }
        if (slot == 0) inv.setItem(4, item(Material.WHITE_BANNER, "§aThe docket is empty",
                "§7No cases before the court of " + f.name() + "."));
        // §J14: pending demands ride the case rows above (COMBAT PENDING); the faction's
        // standing champion and its civil bouts are docket furniture too.
        var sc = manager.data().standingChampion(f.id());
        long civilLive = manager.data().boutsOf(f.id()).stream().filter(b -> "CIVIL".equals(b.kind) && b.isActive()).count();
        boolean authority = manager.isAuthority(f, p.getUniqueId());
        act(p, inv, 45, item(Material.GOLDEN_HELMET, "§eStanding Champion (§J14.4)",
                sc == null ? "§7The posting is VACANT — the court fields whom it can, bout by bout."
                        : "§7" + sc.subjectName + " — renown §f" + sc.renown() + " §7(" + sc.wins + "W/" + sc.losses + "L, " + sc.withdrawals + " withdrawals)",
                "§7Blanket consent covers ordinary bouts — NEVER a death bout (R44).",
                civilLive > 0 ? "§7Civil arbitration bouts live: §f" + civilLive + " §7(R42 — see Records/ledger)" : "§7No civil arbitration bouts live.",
                authority ? "§eClick: set the posting by chat (name, self, npc:<id>, or none)" : "§7Authority posts the champion."),
                "championpost");
        p.openInventory(inv);
    }

    public void openCase(Player p, String caseId) {
        CaseRec c = manager.caseById(caseId);
        if (c == null) { openDocket(p); return; }
        var f = factionOf(p);
        var caseFaction = c.faction == null ? null : manager.factions().byId(c.faction);
        String gov = caseFaction == null ? "" : caseFaction.governmentId();
        Inventory inv = inv("Case", 54);
        begin(p, "CASE", inv);
        OffenseRec o = c.offenseRecId == null || c.offenseRecId.isEmpty() ? null : manager.data().offenseById(c.offenseRecId);
        double ev = o == null ? 0 : manager.evidenceOf(o);
        List<String> lore = new ArrayList<>();
        lore.add("§7Case: §f" + c.id + " §7· Jurisdiction: §f" + manager.nameOf(c.faction));
        lore.add(courtFlavor(gov));
        lore.add("§7Charge: §f" + LawMath.label(c.offenseId) + " §7(" + c.severity + ")");
        lore.add("§7Evidence: §f" + String.format(Locale.US, "%.1f", ev) + " §7— shown, not hidden (§J4)");
        lore.add("§7State: " + stateChip(c));
        lore.add("§7Plea: §f" + (c.plea.isEmpty() ? "not entered" : c.plea));
        if (!c.verdict.isEmpty()) lore.add("§7Verdict: §f" + c.verdict + " §7by " + c.decidedBy);
        if (!"NONE".equals(c.sentenceKind)) lore.add("§7Sentence: §f" + c.sentenceKind
                + (c.fineAmount > 0 ? " · fine " + money(c.fineAmount) : "")
                + (c.termDays > 0 ? " · " + c.termDays + "d" : "") + (c.termMinutes > 0 ? " · " + c.termMinutes + "m" : ""));
        if (c.machineSentenced) {
            lore.add("§dSentenced by the Faction Director — no human authority was available (§J7).");
            lore.add("§dFallback branch: §f" + c.fallbackBranch + " §d· Provisional until a human reviews it.");
        }
        if (c.wrongful) lore.add("§cWRONGFUL CONVICTION — the prosecutor's record is stained (§J4).");
        if (c.byCombat) lore.add("§6Verdict BY COMBAT (§J14) — outcome: §f" + c.combatOutcome
                + (c.combatLifeSentence ? " · LIFE IMPRISONMENT (R43 commutation)" : ""));
        if (c.combatRefusedUnlawfully) lore.add("§cThe court UNLAWFULLY REFUSED a combat demand here — this case is held to the machine-trial evidence bar (§J14.7).");
        inv.setItem(4, item(Material.WRITABLE_BOOK, "§e" + c.accusedName + " — " + LawMath.label(c.offenseId),
                lore.toArray(new String[0])));

        boolean accused = c.accusedKey.equals(p.getUniqueId().toString());
        boolean member = f != null && c.faction != null && c.faction.equals(f.id());
        boolean authority = f != null && member && manager.isAuthority(f, p.getUniqueId());
        boolean open = "OPEN".equals(c.state) || "AWAITING_HUMAN".equals(c.state) || "COMBAT_PENDING".equals(c.state);
        var bout = manager.data().boutForCase(c.id);
        if (accused && open) {
            act(p, inv, 10, item(Material.LIME_DYE, "§aPlead guilty", "§7Conviction certain — sentence discounted 25% (§J4)"), "plea:guilty:" + c.id);
            act(p, inv, 11, item(Material.IRON_SWORD, "§ePlead not guilty", "§7Trial on the evidence against the court's lean (§J4)"), "plea:not-guilty:" + c.id);
            act(p, inv, 12, item(Material.PAPER, "§eNo contest", "§7Trial at a lowered bar — threshold −10 (§J4)"), "plea:no-contest:" + c.id);
            if (bout == null) {
                // §J14.11: the demand action, greyed WITH THE REASON where ineligible (§J2 greying pattern).
                String block = manager.combatDemandBlock(c);
                if (block.isEmpty())
                    act(p, inv, 13, item(Material.NETHERITE_SWORD, "§cDemand Trial by Combat",
                            "§7Stake the case on a single refereed bout (§J14).",
                            "§7The sealed sentence prints first — you confirm the wager with open eyes (§J14.3).",
                            "§eClick: lodge the demand"), "combatdemand:" + c.id);
                else
                    inv.setItem(13, item(Material.BARRIER, "§7Demand Trial by Combat — unavailable",
                            "§cWhy: §f" + block));
            }
        }
        if (bout != null) {
            List<String> blore = new ArrayList<>();
            for (String line : manager.combatStatusLines(c.id)) blore.add("§7" + line.trim());
            blore.add("§eClick: the bout panel — champions, consent, the court's answer, the result");
            act(p, inv, 13, item(Material.NETHERITE_SWORD, "§6Trial by Combat — bout " + bout.id + " (" + bout.state + ")",
                    blore.toArray(new String[0])), "combatpanel:" + c.id);
        } else if (member && !accused && open
                && com.argutus.justice.logic.CombatMath.accuserDemandAllowed(gov == null ? "" : gov, c.offenseId,
                        manager.plugin().getConfig().getStringList("trial-by-combat.honor-offenses"))) {
            act(p, inv, 14, item(Material.IRON_SWORD, "§cAccuser: demand trial by combat",
                    "§7Honor classes only (§J14.3). You fight personally;",
                    "§7if the accused's side wins, the case dies and YOU take a false-accusation record."), "combataccuser:" + c.id);
        }
        if (member && !accused && gov != null && gov.equalsIgnoreCase("republic") && open) {
            long convict = c.juryVotes.values().stream().filter(Boolean::booleanValue).count();
            act(p, inv, 15, item(Material.RED_DYE, "§cVote: convict",
                    "§7Jury tally so far: §f" + convict + " convict / " + (c.juryVotes.size() - convict) + " acquit",
                    "§7One juror, one vote, no privilege (§J4)"), "vote:convict:" + c.id);
            act(p, inv, 16, item(Material.LIME_DYE, "§aVote: acquit",
                    "§7Jury tally so far: §f" + convict + " convict / " + (c.juryVotes.size() - convict) + " acquit"), "vote:acquit:" + c.id);
        }
        if (authority && open)
            act(p, inv, 20, item(Material.BOOK, "§eHold trial", "§7Sit the court and decide on plea + evidence (§J4)"), "trial:" + c.id);
        if (authority && ("HUMAN_TRIED".equals(c.state) || "OPEN".equals(c.state) || "AWAITING_HUMAN".equals(c.state)))
            act(p, inv, 21, item(Material.ANVIL, "§eSentence…", "§7Open the sentence menu — bands are law (§J5)"), "sentenceopen:" + c.id);
        if (authority && "COMBAT_PENDING".equals(c.state) && bout == null) {
            // Legacy §J4 reporting — only for a COMBAT_PENDING case with no §J14 bout record;
            // a bout record resolves in the bout panel under the referee's result set (§J14.6).
            act(p, inv, 22, item(Material.LIME_DYE, "§aReport combat: accused WON", "§7Win = acquitted (§J4)"), "combatresult:win:" + c.id);
            act(p, inv, 23, item(Material.RED_DYE, "§cReport combat: accused LOST", "§7The sentence stands — no doubling (§J4)"), "combatresult:lose:" + c.id);
        }
        if (authority && (c.machineSentenced || "UNDER_REVIEW".equals(c.state) || "MACHINE_SENTENCED".equals(c.state))) {
            act(p, inv, 24, item(Material.LIME_DYE, "§aReview: Uphold", "§7The Director's sentence stands (§J7)"), "review:uphold:" + c.id);
            act(p, inv, 25, item(Material.YELLOW_DYE, "§eReview: Reduce", "§7Halve what remains of the sentence (§J7)"), "review:reduce:" + c.id);
            act(p, inv, 26, item(Material.BARRIER, "§cReview: Void", "§7Void with compensation — the wrongful-conviction machinery (§J4/§J7)"), "review:void:" + c.id);
        }
        p.openInventory(inv);
    }

    /**
     * The §J14 bout panel: the informed wager, champion nomination +
     * consent, the court's answer and refusal grounds, the Collective
     * vote, the Oligarchy bond, the blessing, scheduling state, and
     * the referee's result set. Every button has its /justice combat
     * text twin (INTERFACE LAW).
     */
    public void openCombat(Player p, String caseId) {
        CaseRec c = manager.caseById(caseId);
        var bout = c == null ? manager.data().boutById(caseId) : manager.data().boutForCase(c.id);
        if (bout == null) { if (c != null) openCase(p, c.id); else openDocket(p); return; }
        if (c == null && !bout.caseId.isBlank()) c = manager.caseById(bout.caseId);
        Inventory inv = inv("Trial by Combat", 54);
        begin(p, "COMBAT", inv);
        var f = factionOf(p);
        String key = p.getUniqueId().toString();
        boolean accused = bout.accusedKey.equals(key);
        boolean accuser = bout.accuserKey.equals(key);
        boolean authority = f != null && bout.faction != null && bout.faction.equals(f.id())
                && manager.isAuthority(f, p.getUniqueId());
        boolean member = f != null && bout.faction != null && bout.faction.equals(f.id());
        List<String> lore = new ArrayList<>();
        for (String line : manager.combatStatusLines(bout.id)) lore.add("§7" + line.trim());
        inv.setItem(4, item(Material.NETHERITE_SWORD, "§6Bout " + bout.id + " — " + bout.state, lore.toArray(new String[0])));
        String caseIdForActions = c != null ? c.id : bout.id;
        if ("CIVIL".equals(bout.kind)) {
            if (accused && bout.accusedConsentBoutId.isEmpty() && "DEMANDED".equals(bout.state))
                act(p, inv, 10, item(Material.LIME_DYE, "§aConsent to the arbitration",
                        "§7Both parties must consent (R42). You fight PERSONALLY — no champions.",
                        "§7Consenting schedules the bout; the result is binding."), "combatconsent:" + bout.id);
            if ("SCHEDULED".equals(bout.state) && (accused || accuser || authority)) {
                act(p, inv, 20, item(Material.LIME_DYE, "§aResult: " + bout.accuserName + " wins", "§7Binding arbitration (§J14.2)"), "civilresult:" + bout.accuserName + ":" + bout.id);
                act(p, inv, 21, item(Material.LIME_DYE, "§aResult: " + bout.accusedName + " wins", "§7Binding arbitration (§J14.2)"), "civilresult:" + bout.accusedName + ":" + bout.id);
            }
            p.openInventory(inv);
            return;
        }
        if (accused && "DEMANDED".equals(bout.state) && "ACCUSED".equals(bout.demandedBy))
            act(p, inv, 10, item(Material.LIME_DYE, "§aCONFIRM the wager",
                    "§7Sealed sentence if the evidence track convicts: §f" + "see the bout summary above",
                    bout.capitalBout ? "§cTHIS BOUT IS TO THE DEATH (§J14.10, R44)" : "§7Yield rule applies (§T5) — nobody dies in this class",
                    "§7Confirming records your consent" + (bout.capitalBout ? ", CAPITAL-AWARE" : "") + " (§J14.4)"), "combatconfirm:" + caseIdForActions);
        if ((accused || authority || accuser) && "AWAITING_COURT".equals(bout.state)) {
            act(p, inv, 11, item(Material.IRON_SWORD, "§eChampion: fight personally", "§7No champion — the principal's own sword"), "combatchamp:self:" + caseIdForActions);
            act(p, inv, 12, item(Material.PAPER, "§eChampion: name…",
                    "§7Type in chat: a player name, npc:<citizen id>, or merc:<band>:<name>",
                    "§7A named player must consent themselves — consent is absolute (§J14.4)"), "combatchampname:" + caseIdForActions);
        }
        boolean namedChamp = (key.equals(bout.accusedChampionKey) && bout.accusedChampConsentBoutId.isEmpty())
                || (key.equals(bout.courtChampionKey) && !accuser && bout.courtChampConsentBoutId.isEmpty());
        if (namedChamp && !bout.isTerminal())
            act(p, inv, 13, item(Material.LIME_DYE, "§aCONSENT to fight in this bout",
                    bout.capitalBout ? "§cCAPITAL-AWARE: this bout is TO THE DEATH (R44)" : "§7Yield rule applies — nobody dies in this class",
                    "§7Your consent is recorded for THIS bout only (§J14.4)"), "combatconsent:" + bout.id);
        if ((accused && "ACCUSED".equals(bout.demandedBy)) || (accuser && "ACCUSER".equals(bout.demandedBy))
                || key.equals(bout.accusedChampionKey) || key.equals(bout.courtChampionKey)) {
            if (!bout.isTerminal())
                act(p, inv, 14, item(Material.YELLOW_DYE, "§eWithdraw",
                        accused || accuser ? "§7The demander withdraws — the demand is spent, at no cost (§J14.7)"
                                : "§7A champion withdraws — the demand fails back to the evidence track; the withdrawal is recorded (§J14.4)"),
                        "combatwithdraw:" + caseIdForActions);
        }
        if (member && "AWAITING_COURT".equals(bout.state)) {
            boolean theocracy = "theocracy".equalsIgnoreCase(govOfBout(bout));
            act(p, inv, 15, item(Material.GLOW_BERRIES, theocracy ? "§eBless the bout (priest)" : "§eBless the bout",
                    theocracy ? "§7A Theocracy ordeal does NOT proceed unblessed (§J14.5)"
                            : "§7An officiant of the faith may bless on request (§J14.5) — recorded, no mechanical effect"),
                    "combatbless:" + caseIdForActions);
        }
        if (authority && "AWAITING_COURT".equals(bout.state)) {
            act(p, inv, 20, item(Material.LIME_DYE, "§aAnswer: ACCEPT & schedule",
                    "§7Reads the extra gates first (vote / consent / bond / blessing)"), "combatanswer:" + caseIdForActions);
            act(p, inv, 21, item(Material.BARRIER, "§cRefuse: INELIGIBLE (lawful)", "§7Ground: INELIGIBLE_BAND (§J14.7)"), "combatrefuse:INELIGIBLE_BAND:" + caseIdForActions);
            act(p, inv, 22, item(Material.BARRIER, "§cRefuse: SERIAL DEMAND (lawful)", "§7Ground: SERIAL_DEMAND (§J14.7)"), "combatrefuse:SERIAL_DEMAND:" + caseIdForActions);
            act(p, inv, 23, item(Material.BARRIER, "§cRefuse: OTHER grounds",
                    "§7Any other ground is an UNLAWFUL REFUSAL — Crown legitimacy event + grievance + the machine evidence bar (§J14.7)",
                    "§7There is NO sedition refusal (R43)"), "combatrefuse:NONE:" + caseIdForActions);
            if ("collective".equalsIgnoreCase(govOfBout(bout))) {
                act(p, inv, 24, item(Material.LIME_DYE, "§aAssembly vote: APPROVE", "§7The people's court permits this demand (§J14.2)"), "combatvote:yes:" + caseIdForActions);
                act(p, inv, 25, item(Material.RED_DYE, "§cAssembly vote: REFUSE", "§7A refused vote is a LAWFUL refusal (§J14.7)"), "combatvote:no:" + caseIdForActions);
            }
        }
        if (accused && "AWAITING_COURT".equals(bout.state)
                && com.argutus.justice.logic.CombatMath.combatBondRequired(govOfBout(bout),
                        severityOf(c == null ? bout.severity : c.severity)))
            act(p, inv, 26, item(Material.GOLD_INGOT, "§ePost the combat bond",
                    "§7Oligarchy SERIOUS/CAPITAL demands post a bond (§J14.2) — returned on acquittal, forfeit on conviction"), "combatbond:" + caseIdForActions);
        if (authority && "SCHEDULED".equals(bout.state)) {
            act(p, inv, 30, item(Material.LIME_DYE, "§aResult: accused's side WINS", "§7Acquittal — or the R43 commutation on a state-security capital case"), "combatresult2:ACCUSED_WIN:" + caseIdForActions);
            act(p, inv, 31, item(Material.RED_DYE, "§cResult: accused's side LOSES", "§7The SEALED sentence executes — no doubling (§J14.6)"), "combatresult2:ACCUSED_LOSS:" + caseIdForActions);
            act(p, inv, 32, item(Material.PAPER, "§eResult: DRAW", "§7The god gave no answer — back to the evidence track"), "combatresult2:DRAW:" + caseIdForActions);
            act(p, inv, 33, item(Material.YELLOW_DYE, "§eResult: accused NO-SHOW", "§7The demand is waived; the evidence track proceeds"), "combatresult2:ACCUSED_NO_SHOW:" + caseIdForActions);
            act(p, inv, 34, item(Material.GOLDEN_APPLE, "§aResult: court NO-SHOW", "§7The court was asked and did not come — ACQUITTAL"), "combatresult2:COURT_NO_SHOW:" + caseIdForActions);
        }
        p.openInventory(inv);
    }

    private String govOfBout(com.argutus.justice.model.BoutRec bout) {
        var bf = bout.faction == null ? null : manager.factions().byId(bout.faction);
        return bf == null || bf.governmentId() == null ? "" : bf.governmentId();
    }

    /** Sentence menu (§J5): kinds with their band ranges in lore; a click sentences at band-midpoint defaults. */
    public void openSentence(Player p, String caseId) {
        CaseRec c = manager.caseById(caseId);
        if (c == null) { openDocket(p); return; }
        Inventory inv = inv("Sentence", 27);
        begin(p, "SENTENCE", inv);
        JusticeMath.Severity sev = severityOf(c.severity);
        double[] band = JusticeMath.sentenceBand(sev);
        int slot = 9;
        for (String kind : SENTENCE_KINDS) {
            if (kind.equals("EXECUTION") && sev != JusticeMath.Severity.CAPITAL) continue; // execution is capital-only (§J5)
            if (slot >= 18) break;
            Material m = switch (kind) {
                case "FINE" -> Material.GOLD_INGOT;
                case "RESTITUTION" -> Material.EMERALD;
                case "LABOR" -> Material.IRON_PICKAXE;
                case "JAIL" -> Material.IRON_BARS;
                case "PROBATION" -> Material.PAPER;
                case "EXILE" -> Material.OAK_DOOR;
                case "EXECUTION" -> Material.NETHERITE_AXE;
                default -> Material.BARRIER; // OUTLAWRY
            };
            act(p, inv, slot++, item(m, "§e" + kind,
                    "§7Band (" + c.severity + "): fine §f" + money(band[0]) + "–" + money(band[1])
                            + " §7· jail §f" + (int) band[2] + "–" + (int) band[3] + " days",
                    "§7Click sentences at the band midpoint (citizen days; player minutes from config).",
                    "§7For exact numbers use §f/justice sentence " + c.id + " " + kind + " <fine> <days> <minutes>"),
                    "dosentence:" + kind + ":" + c.id);
        }
        inv.setItem(4, item(Material.WRITABLE_BOOK, "§eSentencing " + c.accusedName,
                "§7Charge: §f" + LawMath.label(c.offenseId) + " §7(" + c.severity + ")",
                "§7Bands are published law — the court sentences inside them (§J5)."));
        p.openInventory(inv);
    }

    /** GUI sentencing defaults: band midpoints; player minutes from config by severity (§J5/§J6). */
    private void sentenceAtDefaults(Player p, CaseRec c, String kind) {
        double[] band = JusticeMath.sentenceBand(severityOf(c.severity));
        double fine = (band[0] + band[1]) / 2.0;
        int days = (int) Math.round((band[2] + band[3]) / 2.0);
        int minutes = c.severity.equalsIgnoreCase("MINOR")
                ? manager.plugin().getConfig().getInt("sentences.player-term-minor-minutes", 30)
                : manager.plugin().getConfig().getInt("sentences.player-term-major-minutes", 120);
        p.sendMessage("§e[Justice] " + manager.sentence(c.id, p, kind, fine, days, minutes));
    }

    // ------------------------------------------------------------ prisons (§J6/§J13)

    public void openPrisons(Player p) {
        var f = factionOf(p);
        if (f == null) { openHub(p); return; }
        Inventory inv = inv("Prisons", 54);
        begin(p, "PRISONS", inv);
        var d = manager.data();
        boolean leader = manager.isLeader(f, p.getUniqueId());
        boolean authority = manager.isAuthority(f, p.getUniqueId());
        int slot = 0;
        for (FacilityRec fac : d.facilities) {
            boolean ownFaction = "FACTION".equals(fac.operatorKind) && sameId(f.id(), fac.ownerId);
            boolean companyForUs = "COMPANY".equals(fac.operatorKind) && sameId(f.id(), fac.clientFaction);
            if (!ownFaction && !companyForUs) continue;
            if (slot >= 45) break;
            int held = d.custodyInFacility(fac.id).size();
            int cap = PrisonMath.capacity(tierOf(fac.tier));
            int required = JusticeMath.guardsRequired(held,
                    manager.plugin().getConfig().getDouble("prisons.prisoners-per-guard-" + fac.tier.toLowerCase(Locale.ROOT), 4));
            act(p, inv, slot++, item(Material.IRON_BARS, "§e" + fac.tier + " — " + fac.id,
                    "§7Operator: §f" + fac.operatorKind + (companyForUs ? " (company, for your faction)" : ""),
                    "§7Held: §f" + held + " / " + cap + " §7· Guards: §f" + fac.guardsAssigned + " / " + required + " required",
                    "§7Alertness: §f" + fac.alertness + " §7· Corruption: §f" + String.format(Locale.US, "%.0f", fac.corruption) + "%",
                    "§7Riot pressure: §f" + riotBar(fac.riotPressure),
                    "§7Fed today: §f" + (fac.fedToday ? "yes" : "NO — prisoners eat last, but they eat (§J6)"),
                    "§7Status: §f" + fac.status + " §7· Deaths in custody: §f" + fac.deathsInCustody + " §7· Escapes: §f" + fac.escapes,
                    "§eClick: manage"), "facility:" + fac.id);
        }
        if (slot == 0) inv.setItem(4, item(Material.PAPER, "§7No facilities stand for " + f.name(),
                "§7Designate one below — a jail in any claim, a stockade for war, a prison for long terms (§J6).",
                "§7The Director also builds on its own when prisoners overflow (§J13)."));
        if (authority) {
            act(p, inv, 45, item(Material.STONE_BRICKS, "§eDesignate JAIL here", "§7Small holding at your feet — capacity 4 (§J6)"), "designate:JAIL");
            act(p, inv, 46, item(Material.OAK_FENCE, "§eDesignate STOCKADE here", "§7Wartime field holding — POWs, capacity 8 (§J6)"), "designate:STOCKADE");
            act(p, inv, 47, item(Material.BRICKS, "§eDesignate PRISON here", "§7Dedicated holding — capacity 16, long terms (§J6)"), "designate:PRISON");
            act(p, inv, 48, item(Material.GOLD_INGOT, "§eAmnesty", "§7A general amnesty — a gazette-posted event (§J8)"), "amnesty");
        }
        act(p, inv, 50, item(Material.WRITABLE_BOOK, "§ePrivate contracts", "§7Company-run prisons holding for your faction (§J13)"), "nav:CONTRACTS");
        if (authority) {
            act(p, inv, 51, item(Material.STONE_BRICKS, "§7Designate company JAIL", "§7A company facility on this spot (CEO action)"), "designateco:JAIL");
            act(p, inv, 52, item(Material.OAK_FENCE, "§7Designate company STOCKADE", "§7A company facility on this spot (CEO action)"), "designateco:STOCKADE");
            act(p, inv, 53, item(Material.BRICKS, "§7Designate company PRISON", "§7A company facility on this spot (CEO action)"), "designateco:PRISON");
        }
        p.openInventory(inv);
    }

    private static String riotBar(double pressure) {
        int filled = (int) Math.round(Math.max(0, Math.min(1, pressure)) * 10);
        return "§c" + "█".repeat(filled) + "§7" + "█".repeat(10 - filled) + " §f" + String.format(Locale.US, "%.0f", pressure * 100) + "%";
    }

    public void openFacility(Player p, String facilityId) {
        var f = factionOf(p);
        FacilityRec fac = manager.data().facilityById(facilityId);
        if (fac == null) { openPrisons(p); return; }
        Inventory inv = inv("Facility", 54);
        begin(p, "FACILITY", inv);
        var d = manager.data();
        var held = d.custodyInFacility(fac.id);
        int cap = PrisonMath.capacity(tierOf(fac.tier));
        inv.setItem(4, item(Material.IRON_BARS, "§e" + fac.tier + " — " + fac.id,
                "§7At §f" + fac.world + " " + fac.x + "," + fac.y + "," + fac.z + " §7(" + fac.claimKey + ")",
                "§7Held: §f" + held.size() + " / " + cap + " §7· Guards: §f" + fac.guardsAssigned,
                "§7Alertness: §f" + fac.alertness + " §7· Corruption: §f" + String.format(Locale.US, "%.0f", fac.corruption) + "%",
                "§7Riot pressure: §f" + riotBar(fac.riotPressure),
                "§7Fed today: §f" + (fac.fedToday ? "yes" : "NO") + " §7· Last audit day: §f" + fac.lastAuditDay,
                "§7Deaths in custody: §f" + fac.deathsInCustody + " §7· Escapes: §f" + fac.escapes + " §7· Status: §f" + fac.status));
        int slot = 9;
        for (CustodyRec cu : held) {
            if (slot >= 36) break;
            act(p, inv, slot++, item(Material.PLAYER_HEAD, "§e" + cu.subjectName,
                    "§7Custody: §f" + cu.id + " §7· Kind: §f" + cu.kind,
                    "§7Captured day " + cu.capturedDay + " §7· Escape attempts: §f" + cu.escapeAttempts,
                    "§7Ransom value: §f" + money(manager.ransomQuote(cu)),
                    "§eClick: custody actions"), "custody:" + cu.id);
        }
        if (held.isEmpty()) inv.setItem(13, item(Material.PAPER, "§7This facility holds nobody."));
        boolean authority = f != null && manager.isAuthority(f, p.getUniqueId());
        if (authority) {
            act(p, inv, 45, item(Material.ENDER_EYE, "§eAudit", "§7Costs money, resets corruption, guard morale dips (§J6)"), "audit:" + fac.id);
            act(p, inv, 46, item(Material.BARRIER, "§cClose facility", "§7Shut it down — custody must be moved or released first"), "closefac:" + fac.id);
            if (fac.riotPressure > 0.3) {
                act(p, inv, 47, item(Material.BREAD, "§aSuppress riot: FEED them", "§7Costs food, ends it (§J6)"), "riot:FEED:" + fac.id);
                act(p, inv, 48, item(Material.PAPER, "§eSuppress riot: CONCEDE terms", "§7Concede labour terms — pressure falls (§J6)"), "riot:CONCEDE:" + fac.id);
                act(p, inv, 50, item(Material.IRON_SWORD, "§cSuppress riot: FORCE", "§7Prisoner deaths in suppression are ledgered (§J6)"), "riot:FORCE:" + fac.id);
            }
        }
        p.openInventory(inv);
    }

    public void openCustody(Player p, String custodyId) {
        CustodyRec cu = manager.data().custodyById(custodyId);
        if (cu == null) { openPrisons(p); return; }
        var f = factionOf(p);
        Inventory inv = inv("Custody", 54);
        begin(p, "CUSTODY", inv);
        boolean authority = f != null && cu.holderFaction != null && cu.holderFaction.equals(f.id())
                && manager.isAuthority(f, p.getUniqueId());
        boolean leader = f != null && cu.holderFaction != null && cu.holderFaction.equals(f.id())
                && manager.isLeader(f, p.getUniqueId());
        List<String> lore = new ArrayList<>();
        lore.add("§7Custody: §f" + cu.id + " §7· Kind: §f" + cu.kind + " §7· Status: §f" + cu.status);
        lore.add("§7Held by: §f" + manager.nameOf(cu.holderFaction));
        lore.add("§7Captured day " + cu.capturedDay + " §7· Facility: §f" + (cu.facilityId.isEmpty() ? "in transit" : cu.facilityId));
        lore.add("§7Ransom value: §f" + money(manager.ransomQuote(cu)) + " §7— the price of the body (§J6)");
        double comm = manager.commutationQuote(cu);
        lore.add(comm >= 0 ? "§7Commutation (buy the term out): §f" + money(comm)
                : "§7Commutation: §cnot purchasable under this government (§J6)");
        lore.add("§7Escape attempts: §f" + cu.escapeAttempts + " §7· Good behaviour: §f" + cu.goodBehavior);
        inv.setItem(4, item(Material.PLAYER_HEAD, "§e" + cu.subjectName, lore.toArray(new String[0])));
        if (authority) {
            act(p, inv, 10, item(Material.OAK_DOOR, "§aRelease", "§7Walk them out — recorded in the ledger (§J6)"), "release:" + cu.id);
            if (leader) {
                act(p, inv, 11, item(Material.GOLDEN_APPLE, "§ePardon", "§7Leader pardon — political cost where the offense was public (§J8)"), "pardon:" + cu.id);
                boolean armed = cu.id.equals(executeArmed.get(p.getUniqueId()));
                act(p, inv, 12, item(armed ? Material.NETHERITE_AXE : Material.IRON_AXE,
                        armed ? "§cEXECUTE — click again to confirm" : "§cExecute",
                        armed ? "§7This is the second click. There is no third." : "§7Two clicks. Executing a prisoner is the worst atrocity class (§J6)."),
                        "execute:" + cu.id);
            }
        }
        // Assign-here lives on the custody side (§J9 tasking): pick the destination facility.
        int slot = 18;
        if (authority) {
            for (FacilityRec fac : manager.data().facilities) {
                if (!"ACTIVE".equals(fac.status)) continue;
                boolean ours = sameId(f.id(), fac.ownerId) || sameId(f.id(), fac.clientFaction);
                if (!ours || fac.id.equals(cu.facilityId)) continue;
                if (slot >= 36) break;
                act(p, inv, slot++, item(Material.IRON_BARS, "§eAssign to " + fac.tier + " " + fac.id,
                        "§7Held there now: §f" + manager.data().custodyInFacility(fac.id).size()
                                + " / " + PrisonMath.capacity(tierOf(fac.tier))), "assign:" + fac.id + ":" + cu.id);
            }
        }
        // Petitions on this custody (§J6 negotiation): the holder's authority answers them.
        slot = 36;
        for (var pet : manager.data().petitionsFor(cu.id)) {
            if (!"PENDING".equals(pet.status)) continue;
            if (slot >= 45) break;
            if (authority) {
                act(p, inv, slot++, item(Material.WRITABLE_BOOK, "§ePetition: " + pet.kind + " via " + pet.channel,
                        "§7" + pet.text,
                        pet.amount > 0 ? "§7Offers: §f" + money(pet.amount) : "§7No money attached",
                        "§eClick: accept · §eShift-click: refuse"), "petresp:" + pet.id);
            } else {
                inv.setItem(slot++, item(Material.WRITABLE_BOOK, "§7Petition: " + pet.kind + " via " + pet.channel,
                        "§7" + pet.text, "§7Status: §f" + pet.status));
            }
        }
        p.openInventory(inv);
    }

    // ------------------------------------------------------------ contracts (§J13)

    public void openContracts(Player p) {
        var f = factionOf(p);
        if (f == null) { openHub(p); return; }
        Inventory inv = inv("Private Contracts", 54);
        begin(p, "CONTRACTS", inv);
        boolean leader = manager.isLeader(f, p.getUniqueId());
        int slot = 0;
        for (var ct : manager.data().contracts) {
            if (!f.id().equals(ct.factionId)) continue;
            if (slot >= 45) break;
            double penalty = JusticeMath.correctionsBidPenalty(ct.deaths, ct.escapes);
            List<String> lore = new ArrayList<>();
            lore.add("§7Contract: §f" + ct.id + " §7· Status: §f" + ct.status);
            lore.add("§7Company: §f" + ct.companyName);
            lore.add("§7Per-diem: §f" + money(ct.perDiem) + "/prisoner/day §7· Since day " + ct.sinceDay);
            lore.add("§7Deaths: §f" + ct.deaths + " §7· Escapes: §f" + ct.escapes
                    + " §7· Corrections bid factor: §f" + String.format(Locale.US, "%.2f", penalty) + " (§J13)");
            lore.add("§7The company holds bodies — it never judges (§J13).");
            if (leader) lore.add("§eClick: inspect · §eShift-click: terminate");
            act(p, inv, slot++, item(Material.WRITABLE_BOOK, "§e" + ct.companyName + " — corrections contract",
                    lore.toArray(new String[0])), "contract:" + ct.id);
        }
        if (slot == 0) inv.setItem(4, item(Material.PAPER, "§7No private-prison contracts",
                "§7Your faction holds its own prisoners, or holds none."));
        if (leader)
            act(p, inv, 45, item(Material.EMERALD, "§eSign a contract…",
                    "§7Type the company name in chat next; the per-diem is the config default",
                    "§7(private.per-diem-default). Exact rates: §f/justice contract sign <company> <perdiem>"), "signcontract");
        p.openInventory(inv);
    }

    // ------------------------------------------------------------ your case (§J6: the prisoner's own view)

    public void openYourCase(Player p) {
        Inventory inv = inv("Your Case", 54);
        begin(p, "YOURCASE", inv);
        var d = manager.data();
        String key = p.getUniqueId().toString();
        boolean anything = false;
        int slot = 0;
        for (OffenseRec o : d.offenses) {
            if (!o.offenderKey.equals(key)) continue;
            if (slot >= 9) break;
            anything = true;
            inv.setItem(slot++, item(Material.PAPER, "§eOffense: " + LawMath.label(o.offenseId),
                    "§7Jurisdiction: §f" + manager.nameOf(o.faction) + " §7· Status: §f" + o.status,
                    "§7Evidence against you: §f" + String.format(Locale.US, "%.1f", manager.evidenceOf(o)),
                    o.bounty > 0 ? "§cBounty on you: §f" + money(o.bounty) : "§7No bounty posted"));
        }
        for (CaseRec c : d.cases) {
            if (!c.accusedKey.equals(key)) continue;
            if (slot >= 18) break;
            anything = true;
            List<String> lore = new ArrayList<>();
            lore.add("§7Case: §f" + c.id + " §7· Court of §f" + manager.nameOf(c.faction));
            lore.add("§7State: " + stateChip(c));
            if (!c.plea.isEmpty()) lore.add("§7Your plea: §f" + c.plea);
            if (c.machineSentenced) {
                lore.add("§dSentenced by the Faction Director — no human authority was available (§J7).");
                lore.add("§dBranch: §f" + c.fallbackBranch + " §d— provisional; it auto-surfaces for human review.");
            }
            if (!"NONE".equals(c.sentenceKind)) lore.add("§7Sentence: §f" + c.sentenceKind
                    + (c.fineAmount > 0 ? " · fine " + money(c.fineAmount) : "")
                    + (c.termMinutes > 0 ? " · " + c.termMinutes + " minutes" : "") + (c.termDays > 0 ? " · " + c.termDays + " days" : ""));
            var myBout = d.boutForCase(c.id);
            if (myBout != null) lore.add("§6Trial by combat (§J14): §f" + myBout.state
                    + ("DEMANDED".equals(myBout.state) ? " — the wager awaits YOUR confirmation in the case panel" : "")
                    + (myBout.capitalBout ? " · CAPITAL — to the death" : ""));
            if (c.byCombat) lore.add("§6Decided BY COMBAT: §f" + c.combatOutcome);
            lore.add("§eClick: open your case — pleas and votes live there");
            act(p, inv, slot++, item(Material.WRITABLE_BOOK, "§eCase: " + LawMath.label(c.offenseId), lore.toArray(new String[0])), "case:" + c.id);
        }
        CustodyRec cu = d.activeCustodyOf(key);
        if (cu != null) {
            anything = true;
            long now = System.currentTimeMillis();
            double servedFrac = 0;
            if (cu.releaseAtMillis > cu.capturedAtMillis && cu.capturedAtMillis > 0)
                servedFrac = Math.max(0, Math.min(1, (now - cu.capturedAtMillis) / (double) (cu.releaseAtMillis - cu.capturedAtMillis)));
            int breaks = d.oathBreaks.getOrDefault(key, 0);
            double credibility = PrisonMath.petitionCredibility(breaks);
            double ransom = manager.ransomQuote(cu);
            double comm = manager.commutationQuote(cu);
            var holder = cu.holderFaction == null ? null : manager.factions().byId(cu.holderFaction);
            inv.setItem(22, item(Material.IRON_BARS, "§cYou are in custody — " + cu.kind,
                    "§7Held by: §f" + manager.nameOf(cu.holderFaction) + " §7at §f" + (cu.facilityId.isEmpty() ? "in transit" : cu.facilityId),
                    "§7— LEVERAGE, shown not hidden (§J6) —",
                    "§7Your ransom value: §f" + money(ransom),
                    "§7Time served: §f" + String.format(Locale.US, "%.0f", servedFrac * 100) + "% of the term",
                    cu.releaseAtMillis > 0 ? "§7Release at: §f" + date(cu.releaseAtMillis) + " (offline time counts, §J5)" : "§7No fixed release — POW / indefinite holding",
                    "§7Your petition credibility: §f" + String.format(Locale.US, "%.2f", credibility)
                            + (breaks > 0 ? " §c(oath-breaking is ledgered dishonor, §J6)" : ""),
                    "§7Escape progress is yours alone — the captor never sees it (§J6)"));
            // Path 1 — ESCAPE (§J6)
            act(p, inv, 28, item(Material.IRON_PICKAXE, "§cESCAPE: Tunnel",
                    "§7Slow, spoil matters, discovery resets it + solitary (§J6)"), "escape:TUNNEL:" + cu.id);
            act(p, inv, 29, item(Material.LEATHER_BOOTS, "§cESCAPE: Walkout",
                    "§7Disguise / work-detail exit at a shift change (§J6)"), "escape:WALKOUT:" + cu.id);
            act(p, inv, 30, item(Material.GOLD_NUGGET, "§cBRIBE a guard…",
                    "§7Type the amount in chat. Underpaid guards are bribable;",
                    "§7caught = term enhanced, guard jailed (§J6)"), "bribe:" + cu.id);
            // Path 2 — PURCHASE (§J6)
            if (comm >= 0) act(p, inv, 32, item(Material.EMERALD, "§aPURCHASE: Commutation — " + money(comm),
                    "§7Buy out the remaining term, paid to the captor treasury (§J6)"), "commute:" + cu.id);
            else inv.setItem(32, item(Material.BARRIER, "§cPURCHASE: Commutation refused",
                    "§7Not purchasable under " + (holder == null ? "this government" : holder.governmentId())
                            + " — serious terms are not for sale there (§J6)"));
            act(p, inv, 33, item(Material.GOLD_INGOT, "§aPURCHASE: Ransom — " + money(ransom),
                    "§7Pay your ransom value and walk (§J6)"), "ransom:" + cu.id);
            // Path 3 — NEGOTIATION (§J6): petitions + the parole oath
            String kind = petitionKind.getOrDefault(p.getUniqueId(), "PAYMENT");
            act(p, inv, 37, item(Material.PAPER, "§ePetition kind: " + kind, "§eClick: cycle the kind your petitions carry"), "petkind:" + cu.id);
            act(p, inv, 38, item(Material.WRITABLE_BOOK, "§ePetition MY FACTION",
                    "§7Ransom / rescue / negotiation — one-click for your leader (§J6)",
                    "§7Kind: §f" + kind + " §7· then type amount + words in chat"), "petition:OWN_FACTION:" + cu.id);
            act(p, inv, 39, item(Material.WRITABLE_BOOK, "§ePetition my CAPTOR",
                    "§7Payment, a labour pledge, information, or an oath (§J6)",
                    "§7Kind: §f" + kind + " §7· then type amount + words in chat"), "petition:CAPTOR:" + cu.id);
            act(p, inv, 40, item(Material.WRITABLE_BOOK, "§ePetition my FAITH",
                    "§7The priesthood intercedes; theocracies weigh it heavily (§J6)",
                    "§7Kind: §f" + kind + " §7· then type amount + words in chat"), "petition:FAITH:" + cu.id);
            act(p, inv, 41, item(Material.BOOK, "§eSwear a PAROLE OATH…",
                    "§7Type the terms in chat. Breaking them is ledgered dishonor (§J6)"), "oath:" + cu.id);
            // Petitions already filed on this custody, with their answers
            int pslot = 45;
            for (var pet : d.petitionsFor(cu.id)) {
                if (pslot >= 49) break;
                inv.setItem(pslot++, item(Material.PAPER, "§7Petition " + pet.kind + " → " + pet.channel,
                        "§7" + pet.text, "§7Status: §f" + pet.status));
            }
        }
        if (!anything)
            inv.setItem(22, item(Material.LIME_DYE, "§aYour record is clean",
                    "§7No offenses, no cases, no custody. The law has nothing on you — yet."));
        p.openInventory(inv);
    }

    // ------------------------------------------------------------ records (§J5/§J8)

    public void openRecords(Player p) {
        var f = factionOf(p);
        Inventory inv = inv("Records", 54);
        begin(p, "RECORDS", inv);
        var d = manager.data();
        act(p, inv, 4, item(Material.NAME_TAG, "§eRap sheet lookup…",
                "§7Type a player name in chat — their record, as officials read it (§J8)"), "raplookup");
        int slot = 9;
        if (f != null) {
            List<String> mine = new ArrayList<>();
            for (String line : d.ledger)
                if (line.contains(f.id().toString()) || line.contains(f.name())) mine.add(line);
            List<String> show = mine.isEmpty() ? d.ledger : mine;
            inv.setItem(slot++, item(Material.BOOK, "§eSentence ledger — " + f.name(),
                    mine.isEmpty() ? "§7(No faction-tagged lines yet — showing the latest entries.)" : "§7Public record. Sentences are ledgered, always (§J5)."));
            for (int i = show.size() - 1; i >= 0 && slot < 27; i--)
                inv.setItem(slot++, item(Material.PAPER, "§f" + trimLine(show.get(i)), "§7" + show.get(i)));
        }
        inv.setItem(27, item(Material.SKELETON_SKULL, "§cDeaths in custody — ledger",
                "§7Deaths in custody are ALWAYS ledgered, with cause (§J6)."));
        slot = 28;
        for (int i = d.deathsLedger.size() - 1; i >= 0 && slot < 45; i--)
            inv.setItem(slot++, item(Material.PAPER, "§f" + trimLine(d.deathsLedger.get(i)), "§7" + d.deathsLedger.get(i)));
        if (f != null && manager.isAuthority(f, p.getUniqueId())) {
            slot = 45;
            for (CaseRec c : d.casesOf(f.id())) {
                if (!c.machineSentenced && !"UNDER_REVIEW".equals(c.state) && !"MACHINE_SENTENCED".equals(c.state)) continue;
                if (slot >= 49) break;
                act(p, inv, slot++, item(Material.ENDER_EYE, "§dReview queue: " + c.accusedName,
                        "§7" + LawMath.label(c.offenseId) + " — MACHINE-SENTENCED (" + c.fallbackBranch + ")",
                        "§eClick: open the case to uphold / reduce / void"), "case:" + c.id);
            }
        }
        p.openInventory(inv);
    }

    public void openRapSheet(Player p, String subjectKey, List<String> lines) {
        Inventory inv = inv("Rap Sheet", 54);
        begin(p, "RAPSHEET", inv);
        inv.setItem(4, item(Material.NAME_TAG, "§eRap sheet — " + subjectKey,
                "§7Records persist; expungement only via pardon / amnesty (§J8)."));
        int slot = 9;
        if (lines == null || lines.isEmpty())
            inv.setItem(slot, item(Material.PAPER, "§7Nothing on file. A clean sheet."));
        else for (String line : lines) {
            if (slot >= 49) break;
            inv.setItem(slot++, item(Material.PAPER, "§f" + trimLine(line), "§7" + line));
        }
        p.openInventory(inv);
    }

    private static String trimLine(String s) {
        if (s == null) return "";
        return s.length() <= 42 ? s : s.substring(0, 42) + "…";
    }

    // ------------------------------------------------------------ chat capture (Crown idiom)

    @EventHandler
    public void onChat(AsyncPlayerChatEvent e) {
        Player p = e.getPlayer();
        String mode = pendingInput.get(p.getUniqueId());
        if (mode == null) return;
        e.setCancelled(true);
        pendingInput.remove(p.getUniqueId());
        String msg = e.getMessage().trim();
        Bukkit.getScheduler().runTask(manager.plugin(), () -> {
            if (msg.equalsIgnoreCase("cancel")) { p.sendMessage("§7[Justice] Cancelled."); return; }
            String[] parts = mode.split(":");
            switch (parts[0]) {
                case "bribe" -> {
                    double amount;
                    try { amount = Double.parseDouble(msg.split("\\s+")[0]); }
                    catch (NumberFormatException ex) { p.sendMessage("§c[Justice] That is not an amount. Bribe cancelled."); return; }
                    p.sendMessage("§e[Justice] " + manager.bribeGuard(parts[1], p, amount));
                }
                case "oath" -> p.sendMessage("§e[Justice] " + manager.swearParoleOath(parts[1], p, msg));
                case "petition" -> {
                    // parts: petition:<custodyId>:<channel>:<kind> — input is "[amount] words…"
                    double amount = 0;
                    String text = msg;
                    String[] words = msg.split("\\s+", 2);
                    try { amount = Double.parseDouble(words[0]); text = words.length > 1 ? words[1] : ""; }
                    catch (NumberFormatException ignored) { /* the whole message is the text */ }
                    p.sendMessage("§e[Justice] " + manager.createPetition(parts[1], p, parts[2], parts[3], amount, text));
                }
                case "contract" -> {
                    double perDiem = manager.plugin().getConfig().getDouble("private.per-diem-default", 20);
                    p.sendMessage("§e[Justice] " + manager.signContract(p, msg, perDiem));
                }
                case "champname" -> {
                    p.sendMessage("§e[Justice] " + manager.nominateCombatChampion(parts[1], p, msg));
                    openCombat(p, parts[1]);
                    return;
                }
                case "championpost" -> {
                    p.sendMessage("§e[Justice] " + manager.setStandingChampion(p, msg));
                    openDocket(p);
                    return;
                }
                case "rap" -> {
                    String key = msg;
                    Player target = Bukkit.getPlayerExact(msg);
                    if (target != null) key = target.getUniqueId().toString();
                    openRapSheet(p, target != null ? target.getName() : msg, manager.rapSheet(key));
                    return; // rap sheet opens its own panel; no reopen below
                }
                default -> { return; }
            }
            if (mode.startsWith("contract")) openContracts(p);
            else openYourCase(p);
        });
    }

    private void beginCapture(Player p, String mode, String prompt) {
        pendingInput.put(p.getUniqueId(), mode);
        p.closeInventory();
        p.sendMessage("§e[Justice] " + prompt);
    }

    // ------------------------------------------------------------ events

    /** §J7 safeguard 5: machine sentences auto-surface the moment an authority logs in. */
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        for (String line : manager.surfaceReviews(p)) p.sendMessage("§e[Justice] " + line);
    }

    /** Deaths feed the system: a bounty delivered dead pays half (§J3); custody deaths are ledgered (§J6). */
    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        manager.onPlayerDeath(victim, victim.getKiller());
    }

    // ------------------------------------------------------------ clicks

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        String title = e.getView().getTitle();
        if (!title.startsWith(T)) return;
        e.setCancelled(true);
        if (e.getCurrentItem() == null) return;
        Map<Integer, String> actions = slotActions.get(p.getUniqueId());
        if (actions == null) return;
        String action = actions.get(e.getSlot());
        if (action == null) return;
        var f = factionOf(p);
        String[] parts = action.split(":", 3);
        switch (parts[0]) {
            case "nav" -> {
                switch (parts[1]) {
                    case "HUB" -> openHub(p);
                    case "LAW" -> openLaw(p);
                    case "WARRANTS" -> openWarrants(p);
                    case "DOCKET" -> openDocket(p);
                    case "PRISONS" -> openPrisons(p);
                    case "YOURCASE" -> openYourCase(p);
                    case "RECORDS" -> openRecords(p);
                    case "CONTRACTS" -> openContracts(p);
                    default -> openHub(p);
                }
            }
            case "law" -> {
                if (f == null) return;
                String offenseId = parts[1];
                String gate = manager.articleGateReason(f.id(), offenseId);
                if (gate != null && !gate.isEmpty()) {
                    p.sendMessage("§c[Justice] That article is constitutionally barred: " + gate);
                    openLaw(p);
                    return;
                }
                if (!manager.isLeader(f, p.getUniqueId())) {
                    p.sendMessage("§c[Justice] Only your faction leader edits the law code.");
                    openLaw(p);
                    return;
                }
                LawCodeRec code = manager.lawCodeOf(f.id());
                LawCodeRec.Article a = code == null ? null : code.articles.get(offenseId);
                boolean enabled = a != null && a.enabled;
                String severity = a == null ? "MODERATE" : a.severity;
                if (e.isShiftClick()) {
                    int idx = SEVERITIES.indexOf(severity.toUpperCase(Locale.ROOT));
                    String next = SEVERITIES.get((idx + 1) % SEVERITIES.size());
                    p.sendMessage("§e[Justice] " + manager.setArticle(f.id(), offenseId, enabled, next, p.getName()));
                } else {
                    p.sendMessage("§e[Justice] " + manager.setArticle(f.id(), offenseId, !enabled, severity, p.getName()));
                }
                openLaw(p);
            }
            case "lawban" -> {
                if (f == null) return;
                LawCodeRec code = manager.lawCodeOf(f.id());
                if (code == null) return;
                p.sendMessage("§e[Justice] " + manager.setPrivatePrisonBan(f.id(), !code.privatePrisonBan, p.getName()));
                openLaw(p);
            }
            case "offense" -> openOffense(p, parts[1]);
            case "warrant" -> { p.sendMessage("§e[Justice] " + manager.issueWarrant(parts[1], p.getName())); openOffense(p, parts[1]); }
            case "arrest" -> { p.sendMessage("§e[Justice] " + manager.arrest(parts[1], p)); openDocket(p); }
            case "case" -> openCase(p, parts[1]);
            case "plea" -> { p.sendMessage("§e[Justice] " + manager.enterPlea(parts[2], parts[1], p)); openCase(p, parts[2]); }
            case "vote" -> { p.sendMessage("§e[Justice] " + manager.castJuryVote(parts[2], p, parts[1].equals("convict"))); openCase(p, parts[2]); }
            case "combat" -> { p.sendMessage("§e[Justice] " + manager.demandCombat(parts[1], p)); openCase(p, parts[1]); }
            case "combatresult" -> { p.sendMessage("§e[Justice] " + manager.resolveCombat(parts[2], parts[1].equals("win"), p)); openCase(p, parts[2]); }
            case "lawcombat" -> {
                if (f == null) return;
                String cGate = manager.combatArticleGateReason(f.id());
                LawCodeRec lcode = manager.lawCodeOf(f.id());
                if (e.isShiftClick() && "republic".equalsIgnoreCase(f.governmentId())) {
                    if (!manager.isLeader(f, p.getUniqueId())) { p.sendMessage("§c[Justice] Only your faction leader edits the code."); openLaw(p); return; }
                    p.sendMessage("§e[Justice] " + manager.setConstitutionForbidsCombat(f.id(),
                            !(lcode != null && lcode.constitutionForbidsCombat), p.getName()));
                    openLaw(p);
                    return;
                }
                if (cGate != null && !cGate.isEmpty()) {
                    p.sendMessage("§c[Justice] The trial-by-combat article is constitutionally locked: " + cGate);
                    openLaw(p);
                    return;
                }
                if (!manager.isLeader(f, p.getUniqueId())) {
                    p.sendMessage("§c[Justice] Only your faction leader edits the law code.");
                    openLaw(p);
                    return;
                }
                String cur = manager.combatArticleStateOf(f.id());
                String next = switch (cur) { case "ENABLED" -> "RESTRICTED"; case "RESTRICTED" -> "DISABLED"; default -> "ENABLED"; };
                p.sendMessage("§e[Justice] " + manager.setCombatArticle(f.id(), next, p.getName()));
                openLaw(p);
            }
            case "combatdemand" -> { p.sendMessage("§e[Justice] " + manager.lodgeCombatDemand(parts[1], p)); openCombat(p, parts[1]); }
            case "combataccuser" -> { p.sendMessage("§e[Justice] " + manager.lodgeAccuserCombatDemand(parts[1], p)); openCombat(p, parts[1]); }
            case "combatpanel" -> openCombat(p, parts[1]);
            case "combatconfirm" -> { p.sendMessage("§e[Justice] " + manager.confirmCombatDemand(parts[1], p)); openCombat(p, parts[1]); }
            case "combatchamp" -> { p.sendMessage("§e[Justice] " + manager.nominateCombatChampion(parts[2], p, parts[1])); openCombat(p, parts[2]); }
            case "combatchampname" -> beginCapture(p, "champname:" + parts[1],
                    "Name the champion — a player name, npc:<citizen id>, or merc:<band>:<name> (or 'cancel'):");
            case "combatconsent" -> { p.sendMessage("§e[Justice] " + manager.consentToCombat(parts[1], p)); openCombat(p, parts[1]); }
            case "combatwithdraw" -> { p.sendMessage("§e[Justice] " + manager.withdrawCombat(parts[1], p)); openCase(p, parts[1]); }
            case "combatbless" -> { p.sendMessage("§e[Justice] " + manager.blessCombatBout(parts[1], p)); openCombat(p, parts[1]); }
            case "combatanswer" -> { p.sendMessage("§e[Justice] " + manager.answerCombatDemand(parts[1], p, true, "")); openCombat(p, parts[1]); }
            case "combatrefuse" -> { p.sendMessage("§e[Justice] " + manager.answerCombatDemand(parts[2], p, false, parts[1])); openCombat(p, parts[2]); }
            case "combatvote" -> { p.sendMessage("§e[Justice] " + manager.recordAssemblyVote(parts[2], p, parts[1].equals("yes"))); openCombat(p, parts[2]); }
            case "combatbond" -> { p.sendMessage("§e[Justice] " + manager.postCombatBond(parts[1], p)); openCombat(p, parts[1]); }
            case "combatresult2" -> { p.sendMessage("§e[Justice] " + manager.resolveCombatBout(parts[2], parts[1], p)); openCase(p, parts[2]); }
            case "civilresult" -> { p.sendMessage("§e[Justice] " + manager.resolveCivilCombat(parts[2], parts[1], p)); openDocket(p); }
            case "championpost" -> {
                if (f == null) return;
                if (!manager.isAuthority(f, p.getUniqueId())) { p.sendMessage("§c[Justice] Only an authority posts the faction champion."); return; }
                beginCapture(p, "championpost", "Name the standing champion — a player name, self, npc:<citizen id>, or none (or 'cancel'):");
            }
            case "trial" -> { p.sendMessage("§e[Justice] " + manager.holdTrial(parts[1], p)); openCase(p, parts[1]); }
            case "sentenceopen" -> openSentence(p, parts[1]);
            case "dosentence" -> {
                CaseRec c = manager.caseById(parts[2]);
                if (c != null) sentenceAtDefaults(p, c, parts[1]);
                openCase(p, parts[2]);
            }
            case "review" -> { p.sendMessage("§e[Justice] " + manager.reviewCase(parts[2], p, parts[1].toUpperCase(Locale.ROOT))); openCase(p, parts[2]); }
            case "facility" -> openFacility(p, parts[1]);
            case "custody" -> openCustody(p, parts[1]);
            case "designate" -> { p.sendMessage("§e[Justice] " + manager.designateFacility(p, parts[1])); openPrisons(p); }
            case "designateco" -> { p.sendMessage("§e[Justice] " + manager.designateCompanyFacility(p, parts[1])); openPrisons(p); }
            case "amnesty" -> { p.sendMessage("§e[Justice] " + manager.amnesty(p)); openPrisons(p); }
            case "audit" -> { p.sendMessage("§e[Justice] " + manager.auditFacility(parts[1], p)); openFacility(p, parts[1]); }
            case "closefac" -> { p.sendMessage("§e[Justice] " + manager.closeFacility(parts[1], p)); openPrisons(p); }
            case "riot" -> { p.sendMessage("§e[Justice] " + manager.suppressRiot(parts[2], p, parts[1])); openFacility(p, parts[2]); }
            case "assign" -> { p.sendMessage("§e[Justice] " + manager.assignCustody(parts[2], parts[1], p)); openCustody(p, parts[2]); }
            case "release" -> { p.sendMessage("§e[Justice] " + manager.releaseCustody(parts[1], p, "GUI")); openPrisons(p); }
            case "pardon" -> { p.sendMessage("§e[Justice] " + manager.pardonCustody(parts[1], p)); openPrisons(p); }
            case "execute" -> {
                if (parts[1].equals(executeArmed.get(p.getUniqueId()))) {
                    executeArmed.remove(p.getUniqueId());
                    p.sendMessage("§e[Justice] " + manager.executeCustody(parts[1], p));
                    openPrisons(p);
                } else {
                    executeArmed.put(p.getUniqueId(), parts[1]);
                    openCustody(p, parts[1]); // reopens with the confirm state armed
                }
            }
            case "petresp" -> { p.sendMessage("§e[Justice] " + manager.respondPetition(parts[1], p, !e.isShiftClick())); }
            case "contract" -> {
                if (e.isShiftClick()) p.sendMessage("§e[Justice] " + manager.terminateContract(parts[1], p));
                else p.sendMessage("§e[Justice] " + manager.inspectContract(parts[1], p));
                openContracts(p);
            }
            case "signcontract" -> beginCapture(p, "contract",
                    "Name the corrections company to sign with (type it in chat, or 'cancel'):");
            case "raplookup" -> beginCapture(p, "rap",
                    "Whose rap sheet? Type a player name in chat (or 'cancel'):");
            case "escape" -> { p.sendMessage("§e[Justice] " + manager.startEscape(parts[2], p, parts[1])); openYourCase(p); }
            case "bribe" -> beginCapture(p, "bribe:" + parts[1],
                    "How much do you offer the guard? Type an amount in chat (or 'cancel'):");
            case "commute" -> { p.sendMessage("§e[Justice] " + manager.payCommutation(parts[1], p)); openYourCase(p); }
            case "ransom" -> { p.sendMessage("§e[Justice] " + manager.payRansom(parts[1], p)); openYourCase(p); }
            case "petkind" -> {
                String cur = petitionKind.getOrDefault(p.getUniqueId(), "PAYMENT");
                int idx = PETITION_KINDS.indexOf(cur);
                petitionKind.put(p.getUniqueId(), PETITION_KINDS.get((idx + 1) % PETITION_KINDS.size()));
                openYourCase(p);
            }
            case "petition" -> {
                String kind = petitionKind.getOrDefault(p.getUniqueId(), "PAYMENT");
                beginCapture(p, "petition:" + parts[2] + ":" + parts[1] + ":" + kind,
                        "Your petition to " + parts[1] + " (" + kind + "): type '[amount] your words' in chat (or 'cancel'):");
            }
            case "oath" -> beginCapture(p, "oath:" + parts[1],
                    "Speak the terms of your parole oath in chat (or 'cancel'):");
            default -> { /* unknown action: ignore */ }
        }
    }
}
