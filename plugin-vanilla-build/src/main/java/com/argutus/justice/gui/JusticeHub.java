package com.argutus.justice.gui;

import com.argutus.justice.JusticeManager;
import com.argutus.justice.hook.FactionsHook;
import com.argutus.justice.logic.FlowMath;
import com.argutus.justice.logic.JusticeMath;
import com.argutus.justice.logic.LawMath;
import com.argutus.justice.logic.PrisonMath;
import com.argutus.justice.model.BoutRec;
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
import org.bukkit.event.player.PlayerQuitEvent;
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
     *  "petition:<custodyId>:<channel>:<kind>", "contract", "rap", "report",
     *  "civildemand", "oathbreak", "sentence:<caseId>:<kind>"). Crown idiom.
     *  1.1.8 (shipped-code audit NEW-2): every capture is STAMPED in
     *  pendingInputAt and lives only inside flow.capture-ttl-seconds —
     *  a lapsed capture consumes nothing (the message posts as chat),
     *  and quitting clears it: nothing armed survives a relog. */
    private final Map<UUID, String> pendingInput = new HashMap<>();
    private final Map<UUID, Long> pendingInputAt = new HashMap<>();
    /** The petition kind the player's next petition button will use (cycles in Your Case). */
    private final Map<UUID, String> petitionKind = new HashMap<>();
    /** Execute is a two-click confirm: player -> custody id armed for execution.
     *  1.1.8: stamped in executeArmedAt; the arm lives only inside
     *  flow.arm-ttl-seconds — a stale second click re-arms, never fires. */
    private final Map<UUID, String> executeArmed = new HashMap<>();
    private final Map<UUID, Long> executeArmedAt = new HashMap<>();
    /** Back targets (GUI-flow fix 1.1.6, audit S1): player -> the action the
     *  current panel's Back button dispatches — the PARENT panel on the
     *  walked path (FlowMath.parentAction), not always the hub. */
    private final Map<UUID, String> backOf = new HashMap<>();
    /** Two-click arms beyond Execute (audit S3): player -> armed action keys
     *  ("amnesty", "pardon:<id>", "terminate:<id>", "riot:<facilityId>",
     *  "sentence:<caseId>:<kind>") -> armed-at millis, resolved by
     *  FlowMath.armClickAt. 1.1.8 (audit NEW-2): the stamp map IS the
     *  armed set, so every arm carries its window (flow.arm-ttl-seconds)
     *  and a stale arm re-arms instead of executing. */
    private final Map<UUID, Map<String, Long>> armedOf = new HashMap<>();
    /** Where the Civil Arbitration list's Back leads: the panel that opened
     *  it ("nav:YOURCASE" or "nav:DOCKET"). */
    private final Map<UUID, String> civilParentOf = new HashMap<>();
    /** Where a Case panel's Back leads (1.1.7, re-audit NEW-2): the panel
     *  that OPENED the case — Docket by default, Your Case or Records
     *  when the case was opened from their rows (FlowMath.caseParentAction).
     *  The civilParentOf pattern, one panel deeper. */
    private final Map<UUID, String> caseParentOf = new HashMap<>();
    /** Panel pagination (parity fix 1.1.2, audit V13): player -> list key -> page.
     *  The GUI lists page over the SAME uncapped collections the text legs
     *  print in full — a page is a window, never a truncation. */
    private final Map<UUID, Map<String, Integer>> pageOf = new HashMap<>();
    /** The rap sheet currently open per player (subject + its lines), so the
     *  RAPSHEET pager can reopen the same sheet on the next page (N6). */
    private final Map<UUID, String> rapSubject = new HashMap<>();
    private final Map<UUID, List<String>> rapLines = new HashMap<>();

    private int page(Player p, String key) {
        Map<String, Integer> m = pageOf.get(p.getUniqueId());
        return m == null ? 0 : m.getOrDefault(key, 0);
    }

    /**
     * Render the pager controls for one list (the single pattern every
     * capped panel uses): prev/next arrows named with the list and its
     * page position, plus an optional indicator item. Renders nothing
     * when the list fits on one page.
     */
    private void pager(Player p, Inventory inv, String key, int total, int pageSize,
                       int prevSlot, int indSlot, int nextSlot, String label) {
        int pages = JusticeMath.pageCount(total, pageSize);
        if (pages <= 1) return;
        int page = JusticeMath.clampPage(page(p, key), total, pageSize);
        if (page > 0)
            act(p, inv, prevSlot, item(Material.ARROW, "§e← " + label + " — previous page",
                    "§7Page " + (page + 1) + " of " + pages), "page:" + key + ":prev");
        if (indSlot >= 0)
            inv.setItem(indSlot, item(Material.PAPER, "§7" + label + " — page " + (page + 1) + " of " + pages,
                    "§7" + total + " entries in full — paging windows the same list the text leg prints (§J9)"));
        if (page < pages - 1)
            act(p, inv, nextSlot, item(Material.ARROW, "§e" + label + " — next page →",
                    "§7Page " + (page + 1) + " of " + pages), "page:" + key + ":next");
    }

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
        // Back goes to the parent panel the opener recorded (audit S1);
        // panels that never record one are hub children and keep the hub.
        slotActions.get(p.getUniqueId()).put(inv.getSize() - 5,
                backOf.getOrDefault(p.getUniqueId(), "nav:HUB"));
    }

    /** The player's armed-action stamp map for the two-click confirms (audit S3, timed 1.1.8). */
    private Map<String, Long> armed(Player p) {
        return armedOf.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>());
    }

    /** Chat-capture lifetime (1.1.8, audit NEW-2): flow.capture-ttl-seconds, default 120. */
    private long captureTtlMillis() {
        return Math.max(1, manager.plugin().getConfig().getLong("flow.capture-ttl-seconds", 120)) * 1000L;
    }

    /** Two-click arm lifetime (1.1.8, audit NEW-2): flow.arm-ttl-seconds, default 120. */
    private long armTtlMillis() {
        return Math.max(1, manager.plugin().getConfig().getLong("flow.arm-ttl-seconds", 120)) * 1000L;
    }

    /** The arm-window wording every arm message carries (1.1.8): the window is part of the armed state. */
    private String armWindow() {
        return "§7(The arm lapses after " + (armTtlMillis() / 1000) + "s — a later click only re-arms.)";
    }

    /** Is this player's Execute arm on this custody live right now? (1.1.8: stamp-checked render + click read.) */
    private boolean executeArmedLive(Player p, String custodyId) {
        Long at = executeArmedAt.get(p.getUniqueId());
        return custodyId != null && custodyId.equals(executeArmed.get(p.getUniqueId()))
                && at != null && FlowMath.stateLive(at, System.currentTimeMillis(), armTtlMillis());
    }

    /** Record the Back target for the panel about to open (audit S1). */
    private void backTo(Player p, String action) { backOf.put(p.getUniqueId(), action); }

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
            // Records and the Bounty Board support a factionless viewer
            // (audit S6) — the panels handled f == null all along (§J3 pays
            // ANY hunter who delivers); only the doors were missing here.
            act(p, inv, 19, item(Material.CHEST, "§eRecords", "§7Rap sheets and the deaths-in-custody ledger (§J5/§J8)"), "nav:RECORDS");
            act(p, inv, 21, item(Material.IRON_SWORD, "§eBounty Board",
                    "§7Every active warrant on the server — §J3 pays ANY hunter",
                    "§7who delivers: alive pays full, dead pays half"), "nav:BOUNTY");
            if (myCustody != null)
                inv.setItem(22, item(Material.IRON_BARS, "§cYou are in custody",
                        "§7Held by §f" + manager.nameOf(myCustody.holderFaction) + " §7— see Your Case for the way out (§J6)"));
            p.openInventory(inv);
            return;
        }
        LawCodeRec code = manager.lawCodeOf(f.id());
        // 1.1.9: one scan of the faction's offenses feeds both counts (was two).
        var factionOffenses = d.offensesOf(f.id());
        long openOffenses = factionOffenses.stream()
                .filter(o -> "OPEN".equals(o.status) || "WARRANT".equals(o.status)).count();
        long warrants = factionOffenses.stream().filter(o -> "WARRANT".equals(o.status)).count();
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
        if (manager.isAuthority(f, p.getUniqueId()))
            act(p, inv, 20, item(Material.WRITABLE_BOOK, "§eRecord an Offense",
                    "§7Authority work (§J3): open a case file on a crime.",
                    "§7Click, then type in chat: §f<player|npc:name> <offense> [witnesses]",
                    "§7Text twin: /justice report"), "reportnew");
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
        backTo(p, FlowMath.parentAction("LAW", ""));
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
        backTo(p, FlowMath.parentAction("WARRANTS", ""));
        begin(p, "WARRANTS", inv);
        var d = manager.data();
        double threshold = warrantThreshold();
        boolean authority = manager.isAuthority(f, p.getUniqueId());
        // Own open offenses — paged over the full list (V13: was a silent 27 cap).
        List<OffenseRec> own = new ArrayList<>();
        for (OffenseRec o : d.offensesOf(f.id()))
            if ("OPEN".equals(o.status) || "WARRANT".equals(o.status)) own.add(o);
        int offPage = JusticeMath.clampPage(page(p, "WARRANTS_OFF"), own.size(), 27);
        int slot = 0;
        for (int i = JusticeMath.pageFrom(offPage, own.size(), 27); i < JusticeMath.pageTo(offPage, own.size(), 27); i++) {
            OffenseRec o = own.get(i);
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
        if (own.isEmpty()) inv.setItem(4, item(Material.WHITE_BANNER, "§aNo open offenses in " + f.name(),
                "§7The investigations ledger is empty. Peace, or good hiding."));
        pager(p, inv, "WARRANTS_OFF", own.size(), 27, 50, -1, 51, "Offenses");
        // The bounty board (§J3/§J12 QJ3): every active warrant, server-wide.
        inv.setItem(27, item(Material.OAK_SIGN, "§6— Bounty board —",
                "§7Every active warrant on the server. Delivering the wanted",
                "§7ALIVE pays the full bounty; dead pays half (§J3)."));
        List<OffenseRec> wanted = new ArrayList<>();
        for (OffenseRec o : d.offenses) if ("WARRANT".equals(o.status)) wanted.add(o);
        int bntPage = JusticeMath.clampPage(page(p, "WARRANTS_BNT"), wanted.size(), 21);
        slot = 28;
        for (int i = JusticeMath.pageFrom(bntPage, wanted.size(), 21); i < JusticeMath.pageTo(bntPage, wanted.size(), 21); i++) {
            OffenseRec o = wanted.get(i);
            boolean ownJ = o.faction != null && o.faction.equals(f.id());
            act(p, inv, slot++, item(Material.PLAYER_HEAD, "§cWANTED: " + o.offenderName,
                    "§7" + LawMath.label(o.offenseId) + " — jurisdiction: §f" + manager.nameOf(o.faction),
                    "§7Bounty: §f" + money(o.bounty) + " §7(alive: full · dead: half)",
                    ownJ ? "§eClick: warrant / arrest actions" : "§eClick: hunt information + bounty delivery"), "offense:" + o.id);
        }
        pager(p, inv, "WARRANTS_BNT", wanted.size(), 21, 52, -1, 53, "Bounty board");
        p.openInventory(inv);
    }

    public void openOffense(Player p, String recId) {
        var f = factionOf(p);
        // A factionless hunter reaches this panel from the Bounty Board
        // (audit S6) — the hunter branch below never needed a faction,
        // only the door was missing. Back leads to the board they came from.
        backTo(p, f == null ? "nav:BOUNTY" : FlowMath.parentAction("OFFENSE", recId));
        OffenseRec o = manager.data().offenseById(recId);
        if (o == null) { if (f == null) openBountyBoard(p); else openWarrants(p); return; }
        boolean own = f != null && o.faction != null && o.faction.equals(f.id());
        if (!own) { // a hunter reading the board (§J3)
            if (!"WARRANT".equals(o.status)) {
                p.sendMessage("§e[Justice] §f" + o.offenderName + " §7— an open record of " + manager.nameOf(o.faction)
                        + " for " + LawMath.label(o.offenseId) + ". No warrant stands — only "
                        + manager.nameOf(o.faction) + "'s authorities may act on it (§J3).");
                if (f == null) openBountyBoard(p); else openWarrants(p);
                return;
            }
            // The bounty-hunter's panel (parity fix 1.1.2, audit V8): §J3 pays
            // ANY non-member who delivers on a warrant — the GUI previously
            // showed hunt information only, so the paid delivery existed
            // solely in the manager and (behind a mismatched pre-gate) text.
            Inventory inv = inv("Bounty — " + o.offenderName, 27);
            begin(p, "OFFENSE", inv);
            inv.setItem(4, item(Material.PLAYER_HEAD, "§cWANTED: " + o.offenderName,
                    "§7" + LawMath.label(o.offenseId) + " — jurisdiction: §f" + manager.nameOf(o.faction),
                    "§7Record: §f" + o.id + " §7· Status: §fWARRANT",
                    "§7Bounty: §f" + money(o.bounty) + " §7— delivering them ALIVE pays full, dead pays half (§J3).",
                    "§7You hunt for " + manager.nameOf(o.faction) + "'s treasury, not your own faction's authority."));
            act(p, inv, 13, item(Material.IRON_BARS, "§eArrest — deliver for the bounty",
                    "§7Dockets the case in " + manager.nameOf(o.faction) + "'s court and pays the bounty (§J3)",
                    "§7Text twin: /justice arrest " + o.id), "deliver:" + o.id);
            p.openInventory(inv);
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

    /**
     * The bounty board for a FACTIONLESS hunter (GUI-flow fix 1.1.6, audit
     * S6): §J3 pays ANY non-member who delivers on a warrant, so the board
     * cannot live only inside the faction Warrants panel — an outsider
     * could be paid by the system yet never browse what pays. Same rows,
     * same hunter panel (openOffense), no faction required.
     */
    public void openBountyBoard(Player p) {
        Inventory inv = inv("Bounty Board", 54);
        backTo(p, FlowMath.parentAction("BOUNTY", ""));
        begin(p, "BOUNTY", inv);
        var d = manager.data();
        inv.setItem(4, item(Material.OAK_SIGN, "§6— Bounty board —",
                "§7Every active warrant on the server. Delivering the wanted",
                "§7ALIVE pays the full bounty; dead pays half (§J3).",
                "§7No faction needed to hunt — the poster's treasury pays."));
        List<OffenseRec> wanted = new ArrayList<>();
        for (OffenseRec o : d.offenses) if ("WARRANT".equals(o.status)) wanted.add(o);
        int bntPage = JusticeMath.clampPage(page(p, "BOUNTYBOARD"), wanted.size(), 36);
        int slot = 9;
        for (int i = JusticeMath.pageFrom(bntPage, wanted.size(), 36); i < JusticeMath.pageTo(bntPage, wanted.size(), 36); i++) {
            OffenseRec o = wanted.get(i);
            act(p, inv, slot++, item(Material.PLAYER_HEAD, "§cWANTED: " + o.offenderName,
                    "§7" + LawMath.label(o.offenseId) + " — jurisdiction: §f" + manager.nameOf(o.faction),
                    "§7Bounty: §f" + money(o.bounty) + " §7(alive: full · dead: half)",
                    "§eClick: hunt information + bounty delivery"), "offense:" + o.id);
        }
        if (wanted.isEmpty()) inv.setItem(13, item(Material.WHITE_BANNER, "§aNo warrants stand on the server",
                "§7The board is empty. Peace, or good hiding."));
        pager(p, inv, "BOUNTYBOARD", wanted.size(), 36, 50, -1, 51, "Bounty board");
        p.openInventory(inv);
    }

    // ------------------------------------------------------------ docket & case (§J4/§J7)

    public void openDocket(Player p) {
        var f = factionOf(p);
        if (f == null) { openHub(p); return; }
        Inventory inv = inv("Court Docket", 54);
        backTo(p, FlowMath.parentAction("DOCKET", ""));
        begin(p, "DOCKET", inv);
        var cases = manager.data().casesOf(f.id());
        int docketPage = JusticeMath.clampPage(page(p, "DOCKET"), cases.size(), 45);
        int slot = 0;
        for (int i = JusticeMath.pageFrom(docketPage, cases.size(), 45); i < JusticeMath.pageTo(docketPage, cases.size(), 45); i++) {
            CaseRec c = cases.get(i);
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
                    "§eClick: open the case"), "case:DOCKET:" + c.id);
        }
        if (cases.isEmpty()) inv.setItem(4, item(Material.WHITE_BANNER, "§aThe docket is empty",
                "§7No cases before the court of " + f.name() + "."));
        pager(p, inv, "DOCKET", cases.size(), 45, 50, 51, 53, "Docket");
        // The civil limb's front door (parity fix 1.1.2, audit V3): demanding a
        // civil bout existed only as text; the docket counted live civil bouts
        // but nothing here could create one. The manager gates the limb
        // (faction article / constitution / faith / R47) — the button asks.
        act(p, inv, 46, item(Material.IRON_SWORD, "§eDemand Civil Combat (R42)",
                "§7Binding arbitration by combat — both parties consent,",
                "§7both fight PERSONALLY, the result binds (§J14.2).",
                "§7Click, then type in chat: §f<player> [dispute…]",
                "§7Text twin: /justice combat civil <player> [dispute…]"), "civildemand");
        // §J14: pending demands ride the case rows above (COMBAT PENDING); the faction's
        // standing champion and its civil bouts are docket furniture too.
        var sc = manager.data().standingChampion(f.id());
        long civilLive = manager.data().boutsOf(f.id()).stream().filter(b -> "CIVIL".equals(b.kind) && b.isActive()).count();
        boolean authority = manager.isAuthority(f, p.getUniqueId());
        // The champion row is a read-only INFO item for non-authority
        // (audit S9): it used to be a live button whose only outcome for
        // them was a refusal, breaking the plugin's own info-item pattern
        // (cf. the offense panel's "authority work" paper).
        ItemStack championItem = item(Material.GOLDEN_HELMET, "§eStanding Champion (§J14.4)",
                sc == null ? "§7The posting is VACANT — the court fields whom it can, bout by bout."
                        : "§7" + sc.subjectName + " — renown §f" + sc.renown() + " §7(" + sc.wins + "W/" + sc.losses + "L, " + sc.withdrawals + " withdrawals)",
                "§7Blanket consent covers ordinary bouts — NEVER a death bout (R44).",
                civilLive > 0 ? "§7Civil arbitration bouts live: §f" + civilLive + " §7(R42 — the Civil Arbitration door below opens them)" : "§7No civil arbitration bouts live.",
                authority ? "§eClick: set the posting by chat (name, self, npc:<id>, or none)" : "§7Authority posts the champion.");
        if (authority) act(p, inv, 45, championItem, "championpost");
        else inv.setItem(45, championItem);
        // Civil arbitration door (audit L1): the bouts counted in the
        // champion lore above were display-only; this door opens the list
        // whose rows open the bout panel (consent / result).
        act(p, inv, 47, item(Material.NETHERITE_SWORD, "§eCivil Arbitration (R42)",
                "§7Civil bouts you are a party to — or judge: consent,",
                "§7scheduling and results (§J14.2)",
                "§7Live for this court: §f" + civilLive), "civil:DOCKET");
        p.openInventory(inv);
    }

    public void openCase(Player p, String caseId) {
        CaseRec c = manager.caseById(caseId);
        if (c == null) { openDocket(p); return; }
        var f = factionOf(p);
        var caseFaction = c.faction == null ? null : manager.factions().byId(c.faction);
        String gov = caseFaction == null ? "" : caseFaction.governmentId();
        Inventory inv = inv("Case", 54);
        backTo(p, caseParentOf.getOrDefault(p.getUniqueId(), FlowMath.parentAction("CASE", caseId)));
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
        // Sentence… renders as an ACTION only when a sentence can actually
        // land — the manager's own gate (audit S2, completed 1.1.7
        // re-audit NEW-1): FlowMath.sentenceable — the case stands
        // convicted (HUMAN_TRIED, or a GUILTY verdict on record) AND is
        // not already decided. A FINAL case keeps its GUILTY verdict on
        // the record, so without the decidedness half the button offered
        // a second sentence the manager now refuses; the slot explains
        // instead. On an untried case the slot likewise carries the
        // explanation instead of a button that can only be refused.
        if (authority && FlowMath.sentenceable(c.state, c.verdict))
            act(p, inv, 21, item(Material.ANVIL, "§eSentence…", "§7Open the sentence menu — bands are law (§J5)"), "sentenceopen:" + c.id);
        else if (authority && FlowMath.caseDecided(c.state))
            inv.setItem(21, item(Material.BARRIER, "§7Sentence — case decided",
                    "§7This case is FINAL: §f" + c.sentenceKind + " §7already imposed (§J5).",
                    "§7A decided case cannot be sentenced twice."));
        else if (authority && open)
            inv.setItem(21, item(Material.BARRIER, "§7Sentence — hold the trial first",
                    "§7The court sentences only a case that stands convicted (§J4).",
                    "§7Hold the trial above; the sentence menu opens once it lands."));
        if (authority && "COMBAT_PENDING".equals(c.state) && bout == null) {
            // Legacy §J4 reporting — only for a COMBAT_PENDING case with no §J14 bout record;
            // a bout record resolves in the bout panel under the referee's result set (§J14.6).
            act(p, inv, 22, item(Material.LIME_DYE, "§aReport combat: accused WON", "§7Win = acquitted (§J4)"), "combatresult:win:" + c.id);
            act(p, inv, 23, item(Material.RED_DYE, "§cReport combat: accused LOST", "§7The sentence stands — no doubling (§J4)"), "combatresult:lose:" + c.id);
        }
        // Review buttons render only when the manager would act (1.1.8,
        // shipped-code audit NEW-3): reviewCase ALSO refuses when the
        // faction's constitution grants no court-review power, and the
        // render never read that half — the buttons offered a click the
        // manager could only refuse. FlowMath.reviewRenderable is the
        // one gate both sides read; without the power the slot explains
        // instead (the sentence-slot pattern), and the manager's honest
        // refusal stays as backstop behind the click handler.
        boolean reviewState = c.machineSentenced || "UNDER_REVIEW".equals(c.state) || "MACHINE_SENTENCED".equals(c.state);
        boolean reviewPower = c.faction != null && manager.factions().constitutionCourtReviewPower(c.faction);
        if (FlowMath.reviewRenderable(authority, reviewState, reviewPower)) {
            act(p, inv, 24, item(Material.LIME_DYE, "§aReview: Uphold", "§7The Director's sentence stands (§J7)"), "review:uphold:" + c.id);
            act(p, inv, 25, item(Material.YELLOW_DYE, "§eReview: Reduce", "§7Halve what remains of the sentence (§J7)"), "review:reduce:" + c.id);
            act(p, inv, 26, item(Material.BARRIER, "§cReview: Void", "§7Void with compensation — the wrongful-conviction machinery (§J4/§J7)"), "review:void:" + c.id);
        } else if (authority && reviewState) {
            inv.setItem(24, item(Material.BARRIER, "§7Review — no court-review power",
                    "§7" + manager.nameOf(c.faction) + "'s constitution grants no court",
                    "§7review power, so this machine sentence cannot be",
                    "§7reviewed by its court (§J7). The sentence stands as imposed."));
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
        backTo(p, "CIVIL".equals(bout.kind) ? "nav:CIVIL"
                : c != null ? "case:" + c.id : "nav:DOCKET");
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
            // Every lawful ground gets its own button (parity fix 1.1.2, audit
            // V6): the panel once offered two grounds plus an "OTHER" wired to
            // NONE, so a lawful refusal on e.g. FORBIDDING_FAITH was recorded
            // UNLAWFUL — legitimacy event, grievance, evidence bar — where the
            // text leg recorded it lawfully. The buttons iterate CombatMath's
            // single list, the same list the text completion offers.
            int gslot = 21;
            for (String ground : com.argutus.justice.logic.CombatMath.LAWFUL_REFUSAL_GROUNDS) {
                act(p, inv, gslot++, item(Material.BARRIER, "§cRefuse: " + ground + " (lawful)",
                        "§7Ground: " + ground + " (§J14.7)"), "combatrefuse:" + ground + ":" + caseIdForActions);
            }
            act(p, inv, 29, item(Material.BARRIER, "§4Refuse: OTHER grounds (UNLAWFUL)",
                    "§7Any other ground is an UNLAWFUL REFUSAL — Crown legitimacy event + grievance + the machine evidence bar (§J14.7)",
                    "§7There is NO sedition refusal (R43)"), "combatrefuse:NONE:" + caseIdForActions);
            if ("collective".equalsIgnoreCase(govOfBout(bout))) {
                act(p, inv, 36, item(Material.LIME_DYE, "§aAssembly vote: APPROVE", "§7The people's court permits this demand (§J14.2)"), "combatvote:yes:" + caseIdForActions);
                act(p, inv, 37, item(Material.RED_DYE, "§cAssembly vote: REFUSE", "§7A refused vote is a LAWFUL refusal (§J14.7)"), "combatvote:no:" + caseIdForActions);
            }
        }
        if (accused && "AWAITING_COURT".equals(bout.state)
                && com.argutus.justice.logic.CombatMath.combatBondRequired(govOfBout(bout),
                        severityOf(c == null ? bout.severity : c.severity)))
            act(p, inv, 35, item(Material.GOLD_INGOT, "§ePost the combat bond",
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

    /**
     * Civil arbitration list (GUI-flow fix 1.1.6, audit L1): the door into
     * the CIVIL branch of openCombat, which previously hung only off case
     * panels a civil bout never has — the consent/result panel existed,
     * rendered, and was unreachable, and the invited party was told to
     * consent by text command. This list carries every live civil bout
     * the viewer is a party to (or judges, as an authority of the
     * arbitrating faction) — FlowMath.civilBoutVisibleTo is the one rule,
     * pinned in FlowMathTest. Doors: Your Case and the Docket.
     */
    public void openCivilBouts(Player p) {
        Inventory inv = inv("Civil Arbitration", 54);
        backTo(p, civilParentOf.getOrDefault(p.getUniqueId(), "nav:HUB"));
        begin(p, "CIVIL", inv);
        String key = p.getUniqueId().toString();
        java.util.Set<UUID> authFactions = new java.util.HashSet<>();
        for (BoutRec b : manager.data().bouts) {
            if (b.faction == null || authFactions.contains(b.faction)) continue;
            var bf = manager.factions().byId(b.faction);
            if (bf != null && manager.isAuthority(bf, p.getUniqueId())) authFactions.add(b.faction);
        }
        List<BoutRec> mine = FlowMath.visibleCivilBouts(manager.data().bouts, key, authFactions);
        inv.setItem(4, item(Material.NETHERITE_SWORD, "§6Civil arbitration (R42)",
                "§7Binding arbitration by combat — both parties consent,",
                "§7both fight PERSONALLY, the result binds (§J14.2)."));
        int civPage = JusticeMath.clampPage(page(p, "CIVILBOUTS"), mine.size(), 36);
        int slot = 9;
        for (int i = JusticeMath.pageFrom(civPage, mine.size(), 36); i < JusticeMath.pageTo(civPage, mine.size(), 36); i++) {
            BoutRec b = mine.get(i);
            List<String> lore = new ArrayList<>();
            for (String line : manager.combatStatusLines(b.id)) lore.add("§7" + line.trim());
            lore.add(key.equals(b.accusedKey) && b.accusedConsentBoutId.isEmpty() && "DEMANDED".equals(b.state)
                    ? "§eClick: the bout panel — your consent is the missing piece"
                    : "§eClick: the bout panel — consent, scheduling, the result");
            act(p, inv, slot++, item(Material.NETHERITE_SWORD,
                    "§e" + b.accuserName + " vs " + b.accusedName + " — bout " + b.id + " (" + b.state + ")",
                    lore.toArray(new String[0])), "combatpanel:" + b.id);
        }
        if (mine.isEmpty()) inv.setItem(13, item(Material.PAPER, "§7No civil arbitration involves you",
                "§7Demands you make or receive — and bouts of a faction you",
                "§7judge — gather here. Demand one from the Court Docket."));
        pager(p, inv, "CIVILBOUTS", mine.size(), 36, 50, -1, 51, "Civil bouts");
        p.openInventory(inv);
    }

    /** Sentence menu (§J5): kinds with their band ranges in lore; a click sentences at band-midpoint defaults. */
    public void openSentence(Player p, String caseId) {
        CaseRec c = manager.caseById(caseId);
        if (c == null) { openDocket(p); return; }
        Inventory inv = inv("Sentence", 27);
        backTo(p, FlowMath.parentAction("SENTENCE", caseId));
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
            // The click's full price is printed BEFORE the click (audit
            // S7): the band midpoint in citizen days AND the exact player
            // minutes the click applies — the same figure sentenceAtDefaults
            // reads, from the one helper. A first click ARMS the kind
            // (audit S3); the armed render is the confirm.
            boolean kindArmed = FlowMath.isArmedAt(armed(p), "sentence:" + c.id + ":" + kind, System.currentTimeMillis(), armTtlMillis());
            List<String> kindLore = new ArrayList<>();
            kindLore.add("§7Band (" + c.severity + "): fine §f" + money(band[0]) + "–" + money(band[1])
                    + " §7· jail §f" + (int) band[2] + "–" + (int) band[3] + " days");
            kindLore.add("§7Click sentences at the band midpoint: §f" + (int) Math.round((band[2] + band[3]) / 2.0)
                    + " citizen days §7· §f" + playerTermMinutes(c) + " minutes §7if the accused is a player (§J5)");
            if (kindArmed) kindLore.add("§cARMED — this click lands the sentence. There is no third click.");
            else kindLore.add("§7Two clicks, like Execute: the first arms, the second sentences.");
            kindLore.add("§eShift-click: exact numbers — type §f<fine> <days> <minutes> §ein chat");
            kindLore.add("§7Text twin: §f/justice sentence " + c.id + " " + kind + " <fine> <days> <minutes>");
            act(p, inv, slot++, item(m, (kindArmed ? "§c" : "§e") + kind, kindLore.toArray(new String[0])),
                    "dosentence:" + kind + ":" + c.id);
        }
        List<String> headLore = new ArrayList<>();
        headLore.add("§7Charge: §f" + LawMath.label(c.offenseId) + " §7(" + c.severity + ")");
        headLore.add("§7Bands are published law — the court sentences inside them (§J5).");
        if (!"HUMAN_TRIED".equals(c.state) && !"GUILTY".equals(c.verdict))
            headLore.add("§cNo sentence can land yet — this case does not stand convicted; hold the trial first (§J4).");
        if (FlowMath.caseDecided(c.state))
            headLore.add("§cThis case is FINAL — already sentenced. A decided case cannot be sentenced again (§J5).");
        inv.setItem(4, item(Material.WRITABLE_BOOK, "§eSentencing " + c.accusedName,
                headLore.toArray(new String[0])));
        p.openInventory(inv);
    }

    /**
     * The player-term minutes a sentence click applies (audit S7): ONE
     * helper, read by both the sentence panel's lore — which prints the
     * figure before the click — and the click itself, so the shown term
     * and the served term can never drift apart.
     */
    private int playerTermMinutes(CaseRec c) {
        return c.severity.equalsIgnoreCase("MINOR")
                ? manager.plugin().getConfig().getInt("sentences.player-term-minor-minutes", 30)
                : manager.plugin().getConfig().getInt("sentences.player-term-major-minutes", 120);
    }

    /** GUI sentencing defaults: band midpoints; player minutes from config by severity (§J5/§J6). */
    private void sentenceAtDefaults(Player p, CaseRec c, String kind) {
        double[] band = JusticeMath.sentenceBand(severityOf(c.severity));
        double fine = (band[0] + band[1]) / 2.0;
        int days = (int) Math.round((band[2] + band[3]) / 2.0);
        p.sendMessage("§e[Justice] " + manager.sentence(c.id, p, kind, fine, days, playerTermMinutes(c)));
    }

    // ------------------------------------------------------------ prisons (§J6/§J13)

    public void openPrisons(Player p) {
        var f = factionOf(p);
        if (f == null) { openHub(p); return; }
        Inventory inv = inv("Prisons", 54);
        backTo(p, FlowMath.parentAction("PRISONS", ""));
        begin(p, "PRISONS", inv);
        var d = manager.data();
        boolean leader = manager.isLeader(f, p.getUniqueId());
        boolean authority = manager.isAuthority(f, p.getUniqueId());
        // Facilities — paged over the full list (V13: was a silent 45 cap).
        // Page size is 36 here (not 45): this panel's bottom rows carry the
        // designate/amnesty/contracts furniture, so the pager takes 40/42/44.
        List<FacilityRec> ours = new ArrayList<>();
        for (FacilityRec fac : d.facilities) {
            boolean ownFaction = "FACTION".equals(fac.operatorKind) && sameId(f.id(), fac.ownerId);
            boolean companyForUs = "COMPANY".equals(fac.operatorKind) && sameId(f.id(), fac.clientFaction);
            if (ownFaction || companyForUs) ours.add(fac);
        }
        int facPage = JusticeMath.clampPage(page(p, "PRISONS"), ours.size(), 36);
        // 1.1.9: per-facility held counts come from one grouping pass, not a custody rescan per row.
        var custodyByFacility = d.custodyByFacility();
        int slot = 0;
        for (int i = JusticeMath.pageFrom(facPage, ours.size(), 36); i < JusticeMath.pageTo(facPage, ours.size(), 36); i++) {
            FacilityRec fac = ours.get(i);
            boolean companyForUs = "COMPANY".equals(fac.operatorKind) && sameId(f.id(), fac.clientFaction);
            int held = custodyByFacility.getOrDefault(fac.id, java.util.List.of()).size();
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
        if (ours.isEmpty()) inv.setItem(4, item(Material.PAPER, "§7No facilities stand for " + f.name(),
                "§7Designate one below — a jail in any claim, a stockade for war, a prison for long terms (§J6).",
                "§7The Director also builds on its own when prisoners overflow (§J13)."));
        pager(p, inv, "PRISONS", ours.size(), 36, 40, 42, 44, "Facilities");
        if (authority) {
            act(p, inv, 45, item(Material.STONE_BRICKS, "§eDesignate JAIL here", "§7Small holding at your feet — capacity 4 (§J6)"), "designate:JAIL");
            act(p, inv, 46, item(Material.OAK_FENCE, "§eDesignate STOCKADE here", "§7Wartime field holding — POWs, capacity 8 (§J6)"), "designate:STOCKADE");
            act(p, inv, 47, item(Material.BRICKS, "§eDesignate PRISON here", "§7Dedicated holding — capacity 16, long terms (§J6)"), "designate:PRISON");
        }
        // Amnesty renders for the LEADER only (parity fix 1.1.2, audit V12):
        // the manager and the text leg both require leader; the button used
        // to render for any authority, advertising an act that could only
        // be refused.
        // Amnesty is two-click armed, like Execute (audit S3): a faction-
        // wide, irreversible, gazette-posted act no longer fires on the
        // first click that finds it.
        if (leader) {
            boolean amnestyArmed = FlowMath.isArmedAt(armed(p), "amnesty", System.currentTimeMillis(), armTtlMillis());
            act(p, inv, 48, item(Material.GOLD_INGOT, amnestyArmed ? "§cAmnesty — click again to proclaim" : "§eAmnesty",
                    amnestyArmed ? "§7This is the second click. Every open case closes, every prisoner walks — no undo."
                            : "§7A general amnesty — the leader's proclamation, a gazette-posted event (§J8)",
                    amnestyArmed ? "§7Faction-wide and irreversible." : "§7Two clicks: the first arms, the second proclaims."), "amnesty");
        }
        act(p, inv, 50, item(Material.WRITABLE_BOOK, "§ePrivate contracts", "§7Company-run prisons holding for your faction (§J13)"), "nav:CONTRACTS");
        // Company designate renders for the CEO only (re-audit V12 residual):
        // the manager's rule is CEO of a security/corrections company
        // (manager.isCorrectionsCeo — the same scan designateCompanyFacility
        // acts on); the buttons used to render for any authority, advertising
        // an act that role could never complete.
        if (manager.isCorrectionsCeo(p)) {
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
        backTo(p, FlowMath.parentAction("FACILITY", facilityId));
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
        // Held prisoners page over the full list (re-audit N3: was a silent
        // 27 cap — prisoners past it had no GUI row to open).
        int heldPage = JusticeMath.clampPage(page(p, "FACILITY-" + fac.id), held.size(), 27);
        int slot = 9;
        for (int i = JusticeMath.pageFrom(heldPage, held.size(), 27); i < JusticeMath.pageTo(heldPage, held.size(), 27); i++) {
            CustodyRec cu = held.get(i);
            act(p, inv, slot++, item(Material.PLAYER_HEAD, "§e" + cu.subjectName,
                    "§7Custody: §f" + cu.id + " §7· Kind: §f" + cu.kind,
                    "§7Captured day " + cu.capturedDay + " §7· Escape attempts: §f" + cu.escapeAttempts,
                    "§7Ransom value: §f" + money(manager.ransomQuote(cu)),
                    "§eClick: custody actions"), "custody:" + cu.id);
        }
        pager(p, inv, "FACILITY-" + fac.id, held.size(), 27, 51, 52, 53, "Held prisoners");
        if (held.isEmpty()) inv.setItem(13, item(Material.PAPER, "§7This facility holds nobody."));
        boolean authority = f != null && manager.isAuthority(f, p.getUniqueId());
        if (authority) {
            act(p, inv, 45, item(Material.ENDER_EYE, "§eAudit", "§7Costs money, resets corruption, guard morale dips (§J6)"), "audit:" + fac.id);
            act(p, inv, 46, item(Material.BARRIER, "§cClose facility", "§7Shut it down — custody must be moved or released first"), "closefac:" + fac.id);
            if (PrisonMath.riotSuppressible(fac.riotPressure)) {
                act(p, inv, 47, item(Material.BREAD, "§aSuppress riot: FEED them", "§7Costs food, ends it (§J6)"), "riot:FEED:" + fac.id);
                act(p, inv, 48, item(Material.PAPER, "§eSuppress riot: CONCEDE terms", "§7Concede labour terms — pressure falls (§J6)"), "riot:CONCEDE:" + fac.id);
                boolean forceArmed = FlowMath.isArmedAt(armed(p), "riot:" + fac.id, System.currentTimeMillis(), armTtlMillis());
                act(p, inv, 50, item(Material.IRON_SWORD, forceArmed ? "§cSuppress riot: FORCE — click again" : "§cSuppress riot: FORCE",
                        forceArmed ? "§7This is the second click. Prisoner deaths in suppression are ledgered (§J6)."
                                : "§7Prisoner deaths in suppression are ledgered (§J6)",
                        forceArmed ? "§7The suppression happens on this click." : "§7Two clicks: the first arms, the second suppresses."), "riot:FORCE:" + fac.id);
            }
        }
        p.openInventory(inv);
    }

    public void openCustody(Player p, String custodyId) {
        CustodyRec cu = manager.data().custodyById(custodyId);
        if (cu == null) { openPrisons(p); return; }
        var f = factionOf(p);
        Inventory inv = inv("Custody", 54);
        backTo(p, FlowMath.parentAction("CUSTODY", cu.facilityId));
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
                boolean pardonArmed = FlowMath.isArmedAt(armed(p), "pardon:" + cu.id, System.currentTimeMillis(), armTtlMillis());
                act(p, inv, 11, item(Material.GOLDEN_APPLE, pardonArmed ? "§cPardon — click again to grant" : "§ePardon",
                        pardonArmed ? "§7This is the second click. The pardon lands — the record expunges (§J8)."
                                : "§7Leader pardon — political cost where the offense was public (§J8)",
                        pardonArmed ? "§7Irreversible." : "§7Two clicks: the first arms, the second grants."), "pardon:" + cu.id);
                boolean armed = executeArmedLive(p, cu.id);
                act(p, inv, 12, item(armed ? Material.NETHERITE_AXE : Material.IRON_AXE,
                        armed ? "§cEXECUTE — click again to confirm" : "§cExecute",
                        armed ? "§7This is the second click. There is no third." : "§7Two clicks. Executing a prisoner is the worst atrocity class (§J6).",
                        armed ? "§7The arm lapses after " + (armTtlMillis() / 1000) + "s — a later click only re-arms." : "§7The arm lapses after " + (armTtlMillis() / 1000) + "s."),
                        "execute:" + cu.id);
            }
        }
        // Assign-here lives on the custody side (§J9 tasking): pick the destination facility.
        // The list pages over every assignable facility (re-audit N4: was a
        // silent 18 cap — facilities past it could not be assigned to here).
        // The render gate is the MANAGER's assignCustody rule, not the
        // holder-only flag above (pre-deploy fix PD-3): the manager admits
        // TWO assigners — an authority of the holding faction, OR an
        // authority of the destination facility's operator side (its client
        // faction). The holder-only render locked the operator-side assigner
        // out of the GUI entirely while text reached the act; each facility
        // below now renders when either branch of the manager's predicate
        // admits this viewer for THAT facility. (The manager is unchanged —
        // it still refuses everyone else.)
        {
            List<FacilityRec> assignable = new ArrayList<>();
            for (FacilityRec fac : manager.data().facilities) {
                if (!"ACTIVE".equals(fac.status)) continue;
                if (fac.id.equals(cu.facilityId)) continue;
                boolean ours = f != null && (sameId(f.id(), fac.ownerId) || sameId(f.id(), fac.clientFaction));
                boolean operatorAuth = fac.clientFaction != null
                        && manager.isAuthority(manager.factions().byId(fac.clientFaction), p.getUniqueId());
                if ((authority && ours) || operatorAuth) assignable.add(fac);
            }
            int asPage = JusticeMath.clampPage(page(p, "CUSTODYA-" + cu.id), assignable.size(), 18);
            // 1.1.9: held counts from one grouping pass, not a custody rescan per row.
            var custodyByFacility = manager.data().custodyByFacility();
            int slot = 18;
            for (int i = JusticeMath.pageFrom(asPage, assignable.size(), 18); i < JusticeMath.pageTo(asPage, assignable.size(), 18); i++) {
                FacilityRec fac = assignable.get(i);
                act(p, inv, slot++, item(Material.IRON_BARS, "§eAssign to " + fac.tier + " " + fac.id,
                        "§7Held there now: §f" + custodyByFacility.getOrDefault(fac.id, java.util.List.of()).size()
                                + " / " + PrisonMath.capacity(tierOf(fac.tier))), "assign:" + fac.id + ":" + cu.id);
            }
            pager(p, inv, "CUSTODYA-" + cu.id, assignable.size(), 18, 45, 46, 47, "Facilities");
        }
        // Petitions on this custody (§J6 negotiation): the holder's authority answers them.
        // Pending petitions page in full (re-audit N5: was a silent 9 cap —
        // a 10th pending petition could not be answered from this panel).
        List<com.argutus.justice.model.PetitionRec> pending = new ArrayList<>();
        for (var pet : manager.data().petitionsFor(cu.id))
            if ("PENDING".equals(pet.status)) pending.add(pet);
        int petPage = JusticeMath.clampPage(page(p, "CUSTODYP-" + cu.id), pending.size(), 9);
        int slot = 36;
        for (int i = JusticeMath.pageFrom(petPage, pending.size(), 9); i < JusticeMath.pageTo(petPage, pending.size(), 9); i++) {
            var pet = pending.get(i);
            // The answer buttons render by the MANAGER's channel rule, not
            // the holder-only flag (full-audit fix FA-J8): mayAnswerPetition
            // admits the home authority on OWN_FACTION petitions and any
            // authority on FAITH ones — those answerers could act by text
            // but saw read-only rows here.
            if (manager.mayAnswerPetition(pet, p)) {
                act(p, inv, slot++, item(Material.WRITABLE_BOOK, "§ePetition: " + pet.kind + " via " + pet.channel,
                        "§7" + pet.text,
                        pet.amount > 0 ? "§7Offers: §f" + money(pet.amount) : "§7No money attached",
                        "§eClick: accept · §eShift-click: refuse"), "petresp:" + pet.id);
            } else {
                inv.setItem(slot++, item(Material.WRITABLE_BOOK, "§7Petition: " + pet.kind + " via " + pet.channel,
                        "§7" + pet.text, "§7Status: §f" + pet.status));
            }
        }
        pager(p, inv, "CUSTODYP-" + cu.id, pending.size(), 9, 51, 52, 53, "Petitions");
        p.openInventory(inv);
    }

    // ------------------------------------------------------------ contracts (§J13)

    public void openContracts(Player p) {
        var f = factionOf(p);
        if (f == null) { openHub(p); return; }
        Inventory inv = inv("Private Contracts", 54);
        backTo(p, FlowMath.parentAction("CONTRACTS", ""));
        begin(p, "CONTRACTS", inv);
        boolean leader = manager.isLeader(f, p.getUniqueId());
        // Own contracts — paged over the full list (V13: was a silent 45 cap).
        List<com.argutus.justice.model.ContractRec> mine = new ArrayList<>();
        for (var ct : manager.data().contracts) if (f.id().equals(ct.factionId)) mine.add(ct);
        int ctPage = JusticeMath.clampPage(page(p, "CONTRACTS"), mine.size(), 45);
        int slot = 0;
        for (int i = JusticeMath.pageFrom(ctPage, mine.size(), 45); i < JusticeMath.pageTo(ctPage, mine.size(), 45); i++) {
            var ct = mine.get(i);
            double penalty = JusticeMath.correctionsBidPenalty(ct.deaths, ct.escapes);
            List<String> lore = new ArrayList<>();
            lore.add("§7Contract: §f" + ct.id + " §7· Status: §f" + ct.status);
            lore.add("§7Company: §f" + ct.companyName);
            lore.add("§7Per-diem: §f" + money(ct.perDiem) + "/prisoner/day §7· Since day " + ct.sinceDay);
            lore.add("§7Deaths: §f" + ct.deaths + " §7· Escapes: §f" + ct.escapes
                    + " §7· Corrections bid factor: §f" + String.format(Locale.US, "%.2f", penalty) + " (§J13)");
            lore.add("§7The company holds bodies — it never judges (§J13).");
            if (leader) {
                lore.add("§eClick: inspect · §eShift-click: terminate");
                // Terminate is two-click armed (audit S3): the armed state
                // prints on the row itself, where the second click lands.
                if (FlowMath.isArmedAt(armed(p), "terminate:" + ct.id, System.currentTimeMillis(), armTtlMillis()))
                    lore.add("§cARMED — shift-click again to terminate this contract.");
                else lore.add("§7Termination takes two shift-clicks: the first arms, the second terminates.");
            }
            act(p, inv, slot++, item(Material.WRITABLE_BOOK, "§e" + ct.companyName + " — corrections contract",
                    lore.toArray(new String[0])), "contract:" + ct.id);
        }
        if (mine.isEmpty()) inv.setItem(4, item(Material.PAPER, "§7No private-prison contracts",
                "§7Your faction holds its own prisoners, or holds none."));
        pager(p, inv, "CONTRACTS", mine.size(), 45, 50, 51, 53, "Contracts");
        if (leader)
            act(p, inv, 45, item(Material.EMERALD, "§eSign a contract…",
                    "§7Type the company name in chat next — add a per-diem for an exact rate:",
                    "§7'<company> <per-diem>'; name alone takes the config default (private.per-diem-default)",
                    "§7Text twin: §f/justice contract sign <company> [perdiem]"), "signcontract");
        p.openInventory(inv);
    }

    // ------------------------------------------------------------ your case (§J6: the prisoner's own view)

    public void openYourCase(Player p) {
        Inventory inv = inv("Your Case", 54);
        backTo(p, FlowMath.parentAction("YOURCASE", ""));
        begin(p, "YOURCASE", inv);
        var d = manager.data();
        String key = p.getUniqueId().toString();
        boolean anything = false;
        // Your offenses and cases page over the same uncapped collections
        // the text twin prints in full (re-audit V13 residual: both rows
        // silently windowed — offenses at 9, cases at 18).
        List<OffenseRec> myOffenses = new ArrayList<>();
        for (OffenseRec o : d.offenses) if (o.offenderKey.equals(key)) myOffenses.add(o);
        int offPage = JusticeMath.clampPage(page(p, "YOURCASE_OFF"), myOffenses.size(), 9);
        int slot = 0;
        for (int i = JusticeMath.pageFrom(offPage, myOffenses.size(), 9); i < JusticeMath.pageTo(offPage, myOffenses.size(), 9); i++) {
            OffenseRec o = myOffenses.get(i);
            anything = true;
            inv.setItem(slot++, item(Material.PAPER, "§eOffense: " + LawMath.label(o.offenseId),
                    "§7Jurisdiction: §f" + manager.nameOf(o.faction) + " §7· Status: §f" + o.status,
                    "§7Evidence against you: §f" + String.format(Locale.US, "%.1f", manager.evidenceOf(o)),
                    o.bounty > 0 ? "§cBounty on you: §f" + money(o.bounty) : "§7No bounty posted"));
        }
        pager(p, inv, "YOURCASE_OFF", myOffenses.size(), 9, 18, 19, 20, "Your offenses");
        List<CaseRec> myCases = new ArrayList<>();
        for (CaseRec c : d.cases) if (c.accusedKey.equals(key)) myCases.add(c);
        int casePage = JusticeMath.clampPage(page(p, "YOURCASE_CASE"), myCases.size(), 9);
        slot = 9;
        for (int ci = JusticeMath.pageFrom(casePage, myCases.size(), 9); ci < JusticeMath.pageTo(casePage, myCases.size(), 9); ci++) {
            CaseRec c = myCases.get(ci);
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
            act(p, inv, slot++, item(Material.WRITABLE_BOOK, "§eCase: " + LawMath.label(c.offenseId), lore.toArray(new String[0])), "case:YOURCASE:" + c.id);
        }
        pager(p, inv, "YOURCASE_CASE", myCases.size(), 9, 23, 24, 25, "Your cases");
        // Civil arbitration door (audit L1): a civil bout has no case, so
        // it never appears in the rows above — this door is how a party
        // (above all the INVITED party) walks to the bout panel.
        {
            java.util.Set<UUID> authFactions = new java.util.HashSet<>();
            for (BoutRec b : d.bouts) {
                if (b.faction == null || authFactions.contains(b.faction)) continue;
                var bf = manager.factions().byId(b.faction);
                if (bf != null && manager.isAuthority(bf, p.getUniqueId())) authFactions.add(b.faction);
            }
            int civilMine = FlowMath.visibleCivilBouts(d.bouts, key, authFactions).size();
            act(p, inv, 21, item(Material.NETHERITE_SWORD, "§eCivil Arbitration (R42)",
                    "§7Binding combat arbitration you are a party to — or judge.",
                    civilMine > 0 ? "§6" + civilMine + " live bout(s) involve you — consent and results live here"
                            : "§7None live. Demands are made from the Court Docket (§J14.2)"), "civil:YOURCASE");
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
            act(p, inv, 31, item(Material.TNT, "§cESCAPE: Riot",
                    "§7Start a riot and slip out in the chaos (§J6)",
                    "§7Text twin: /justice escape riot"), "escape:RIOT:" + cu.id);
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
            // Petitions already filed on this custody, with their answers —
            // paged in full (re-audit V13 residual: was a silent 4 cap).
            var filed = d.petitionsFor(cu.id);
            int filedPage = JusticeMath.clampPage(page(p, "YOURCASE_PET"), filed.size(), 4);
            int pslot = 45;
            for (int i = JusticeMath.pageFrom(filedPage, filed.size(), 4); i < JusticeMath.pageTo(filedPage, filed.size(), 4); i++) {
                var pet = filed.get(i);
                inv.setItem(pslot++, item(Material.PAPER, "§7Petition " + pet.kind + " → " + pet.channel,
                        "§7" + pet.text, "§7Status: §f" + pet.status));
            }
            pager(p, inv, "YOURCASE_PET", filed.size(), 4, 50, 51, 52, "Filed petitions");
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
        backTo(p, FlowMath.parentAction("RECORDS", ""));
        begin(p, "RECORDS", inv);
        var d = manager.data();
        act(p, inv, 4, item(Material.NAME_TAG, "§eRap sheet lookup…",
                "§7Type a player name in chat — their record, as officials read it (§J8)"), "raplookup");
        act(p, inv, 5, item(Material.BOOK, "§eRecord an oath-break…",
                "§7Ledgered dishonor (§J6): type the subject's name or key in chat.",
                "§7Only an authority of the faction the oath was sworn",
                "§7to — its captor — may record the breaking (1.1.8).",
                "§7Text twin: /justice oath break <subject key>"), "oathbreak");
        int slot = 9;
        if (f != null) {
            List<String> mine = new ArrayList<>();
            for (String line : d.ledger)
                if (line.contains(f.id().toString()) || line.contains(f.name())) mine.add(line);
            List<String> show = mine.isEmpty() ? d.ledger : mine;
            inv.setItem(slot++, item(Material.BOOK, "§eSentence ledger — " + f.name(),
                    mine.isEmpty() ? "§7(No faction-tagged lines yet — showing the latest entries.)" : "§7Public record. Sentences are ledgered, always (§J5)."));
            // Both ledgers PAGE over the full record at the text leg's
            // labeled window — 10 a page, newest first (full-audit fix
            // FA-J3): page 1 is exactly the "latest 10" /justice ledger
            // prints, and no entry hides past a silent cap (the rows
            // previously stopped at ~17 with no pager and no label).
            List<String> sentNewest = new ArrayList<>();
            for (int i = show.size() - 1; i >= 0; i--) sentNewest.add(show.get(i));
            int sentPage = JusticeMath.clampPage(page(p, "RECORDS_SENT"), sentNewest.size(), 10);
            slot = 10;
            for (int i = JusticeMath.pageFrom(sentPage, sentNewest.size(), 10); i < JusticeMath.pageTo(sentPage, sentNewest.size(), 10); i++)
                inv.setItem(slot++, item(Material.PAPER, "§f" + trimLine(sentNewest.get(i)), "§7" + sentNewest.get(i)));
            pager(p, inv, "RECORDS_SENT", sentNewest.size(), 10, 24, 25, 26, "Sentence ledger");
        }
        inv.setItem(27, item(Material.SKELETON_SKULL, "§cDeaths in custody — ledger",
                "§7Deaths in custody are ALWAYS ledgered, with cause (§J6)."));
        List<String> deathsNewest = new ArrayList<>();
        for (int i = d.deathsLedger.size() - 1; i >= 0; i--) deathsNewest.add(d.deathsLedger.get(i));
        int deathsPage = JusticeMath.clampPage(page(p, "RECORDS_DEATHS"), deathsNewest.size(), 10);
        slot = 28;
        for (int i = JusticeMath.pageFrom(deathsPage, deathsNewest.size(), 10); i < JusticeMath.pageTo(deathsPage, deathsNewest.size(), 10); i++)
            inv.setItem(slot++, item(Material.PAPER, "§f" + trimLine(deathsNewest.get(i)), "§7" + deathsNewest.get(i)));
        pager(p, inv, "RECORDS_DEATHS", deathsNewest.size(), 10, 42, 43, 44, "Deaths ledger");
        if (f != null && manager.isAuthority(f, p.getUniqueId())) {
            // The review queue pages in full (re-audit N7: was a silent 4 cap).
            List<CaseRec> queue = new ArrayList<>();
            for (CaseRec c : d.casesOf(f.id())) {
                if (!c.machineSentenced && !"UNDER_REVIEW".equals(c.state) && !"MACHINE_SENTENCED".equals(c.state)) continue;
                queue.add(c);
            }
            int qPage = JusticeMath.clampPage(page(p, "RECORDS_QUEUE"), queue.size(), 4);
            slot = 45;
            for (int i = JusticeMath.pageFrom(qPage, queue.size(), 4); i < JusticeMath.pageTo(qPage, queue.size(), 4); i++) {
                CaseRec c = queue.get(i);
                act(p, inv, slot++, item(Material.ENDER_EYE, "§dReview queue: " + c.accusedName,
                        "§7" + LawMath.label(c.offenseId) + " — MACHINE-SENTENCED (" + c.fallbackBranch + ")",
                        "§eClick: open the case to uphold / reduce / void"), "case:RECORDS:" + c.id);
            }
            pager(p, inv, "RECORDS_QUEUE", queue.size(), 4, 50, 51, 52, "Review queue");
        }
        p.openInventory(inv);
    }

    public void openRapSheet(Player p, String subjectKey, List<String> lines) {
        rapSubject.put(p.getUniqueId(), subjectKey);
        rapLines.put(p.getUniqueId(), lines == null ? List.of() : lines);
        Inventory inv = inv("Rap Sheet", 54);
        backTo(p, FlowMath.parentAction("RAPSHEET", ""));
        begin(p, "RAPSHEET", inv);
        inv.setItem(4, item(Material.NAME_TAG, "§eRap sheet — " + subjectKey,
                "§7Records persist; expungement only via pardon / amnesty (§J8)."));
        List<String> sheet = lines == null ? List.of() : lines;
        int slot = 9;
        if (sheet.isEmpty())
            inv.setItem(slot, item(Material.PAPER, "§7Nothing on file. A clean sheet."));
        else {
            // The sheet pages over the full line list (re-audit N6: was a
            // silent 40-line cap; the text twin prints it uncapped).
            int rapPage = JusticeMath.clampPage(page(p, "RAPSHEET"), sheet.size(), 40);
            for (int i = JusticeMath.pageFrom(rapPage, sheet.size(), 40); i < JusticeMath.pageTo(rapPage, sheet.size(), 40); i++) {
                String line = sheet.get(i);
                inv.setItem(slot++, item(Material.PAPER, "§f" + trimLine(line), "§7" + line));
            }
            pager(p, inv, "RAPSHEET", sheet.size(), 40, 50, 51, 53, "Rap sheet");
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
        // Expiry first (1.1.8, audit NEW-2): a capture older than its
        // window consumes NOTHING — the event is left alone, the
        // message posts as ordinary chat, and the player is told the
        // window had closed instead of having a stale prompt eat it.
        Long stampedAt = pendingInputAt.get(p.getUniqueId());
        if (stampedAt == null || !FlowMath.stateLive(stampedAt, System.currentTimeMillis(), captureTtlMillis())) {
            pendingInput.remove(p.getUniqueId());
            pendingInputAt.remove(p.getUniqueId());
            Bukkit.getScheduler().runTask(manager.plugin(), () ->
                    p.sendMessage("§7[Justice] That input window had already closed — your message posted as chat. Reopen the panel to try again."));
            return;
        }
        e.setCancelled(true);
        pendingInput.remove(p.getUniqueId());
        pendingInputAt.remove(p.getUniqueId());
        String msg = e.getMessage().trim();
        Bukkit.getScheduler().runTask(manager.plugin(), () -> {
            if (msg.equalsIgnoreCase("cancel")) {
                p.sendMessage("§7[Justice] Cancelled.");
                reopenCaptureParent(p, mode);
                return;
            }
            String[] parts = mode.split(":");
            switch (parts[0]) {
                case "bribe" -> {
                    double amount;
                    try { amount = Double.parseDouble(msg.split("\\s+")[0]); }
                    catch (NumberFormatException ex) { p.sendMessage("§c[Justice] That is not an amount. Bribe cancelled."); openYourCase(p); return; }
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
                    // Optional exact per-diem (parity fix 1.1.2, audit V15): a
                    // trailing number is the rate, exactly as the text command
                    // parses it; name alone takes the config default.
                    double perDiem = manager.plugin().getConfig().getDouble("private.per-diem-default", 20);
                    String company = msg;
                    String[] toks = msg.split("\\s+");
                    if (toks.length > 1) {
                        try {
                            perDiem = Double.parseDouble(toks[toks.length - 1]);
                            company = String.join(" ", java.util.Arrays.copyOf(toks, toks.length - 1));
                        } catch (NumberFormatException ignored) { /* the whole message is the company name */ }
                    }
                    p.sendMessage("§e[Justice] " + manager.signContract(p, company, perDiem));
                }
                case "report" -> {
                    // Record an offense (V1): "<player|npc:name> <offense> [witnesses]",
                    // resolved exactly as /justice report resolves its target.
                    var rf = factionOf(p);
                    if (rf == null) { p.sendMessage("§c[Justice] You are not in a faction — Justice needs a lawgiver (§J1)."); openHub(p); return; }
                    String[] toks = msg.split("\\s+");
                    if (toks.length < 2) { p.sendMessage("§c[Justice] Name the offender and the offense: <player|npc:name> <offense> [witnesses]. Recording cancelled."); openWarrants(p); return; }
                    String offenderKey, offenderName;
                    if (toks[0].toLowerCase(Locale.ROOT).startsWith("npc:")) {
                        offenderName = toks[0].substring(4);
                        offenderKey = toks[0];
                    } else {
                        Player target = Bukkit.getPlayerExact(toks[0]);
                        if (target != null) { offenderKey = target.getUniqueId().toString(); offenderName = target.getName(); }
                        else { offenderKey = toks[0]; offenderName = toks[0]; }
                    }
                    int witnesses = 0;
                    if (toks.length > 2) {
                        try { witnesses = Integer.parseInt(toks[2]); }
                        catch (NumberFormatException ex) { p.sendMessage("§c[Justice] Witnesses must be a whole number. Recording cancelled."); openWarrants(p); return; }
                    }
                    var rec = manager.recordOffense(rf.id(), offenderKey, offenderName,
                            toks[1].toLowerCase(Locale.ROOT), witnesses, 0, 0, p.getName());
                    if (rec == null) p.sendMessage("§c[Justice] The offense was not recorded — check the offense id and your faction's law code (§J2).");
                    else p.sendMessage("§e[Justice] Recorded " + rec.id + ": " + offenderName + " — "
                            + LawMath.label(rec.offenseId) + ", evidence "
                            + String.format(Locale.US, "%.1f", manager.evidenceOf(rec)) + " (§J3).");
                    openWarrants(p);
                    return;
                }
                case "civildemand" -> {
                    // Civil combat demand (V3): "<player> [dispute…]" — the
                    // manager applies the limb's gates (article/constitution/
                    // faith/R47), the capture only names the other party.
                    String[] toks = msg.split("\\s+", 2);
                    String dispute = toks.length > 1 ? toks[1] : "";
                    long before = System.currentTimeMillis();
                    p.sendMessage("§e[Justice] " + manager.demandCivilCombat(p, toks[0], dispute));
                    // Land on the new bout's own panel (audit L1): the
                    // demander used to be dropped on the Docket and never
                    // saw the panel again. A refused demand creates no
                    // bout at/after `before` — the Docket is the fallback.
                    BoutRec fresh = null;
                    for (BoutRec b : manager.data().bouts) {
                        if (!"CIVIL".equals(b.kind)) continue;
                        if (!p.getUniqueId().toString().equals(b.accuserKey)) continue;
                        if (b.demandedAtMillis < before) continue;
                        if (fresh == null || b.demandedAtMillis >= fresh.demandedAtMillis) fresh = b;
                    }
                    if (fresh != null) { civilParentOf.put(p.getUniqueId(), "nav:DOCKET"); openCombat(p, fresh.id); }
                    else openDocket(p);
                    return;
                }
                case "oathbreak" -> {
                    // Record an oath-break (V4): a player name resolves to its
                    // key as the rap lookup resolves it; anything else is the
                    // raw subject key, exactly as the text command takes it.
                    String key = msg;
                    Player target = Bukkit.getPlayerExact(msg);
                    if (target != null) key = target.getUniqueId().toString();
                    p.sendMessage("§e[Justice] " + manager.recordOathBreak(key, p));
                    openRecords(p);
                    return;
                }
                case "sentence" -> {
                    // Exact sentencing (V15): "<fine> <days> <minutes>".
                    String[] toks = msg.split("\\s+");
                    try {
                        if (toks.length < 3) throw new NumberFormatException("arity");
                        double fine = Double.parseDouble(toks[0]);
                        int days = Integer.parseInt(toks[1]);
                        int minutes = Integer.parseInt(toks[2]);
                        p.sendMessage("§e[Justice] " + manager.sentence(parts[1], p, parts[2], fine, days, minutes));
                    } catch (NumberFormatException ex) {
                        p.sendMessage("§c[Justice] Exact sentencing needs three numbers: <fine> <days> <minutes>. Nothing was sentenced.");
                    }
                    openCase(p, parts[1]);
                    return;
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

    /**
     * Where a cancelled chat capture returns the player (audit S5): the
     * panel that owns the capture — never bare chat with the flow
     * abandoned. Success paths already reopen their panels; cancel (and
     * the bribe amount parse) now do too.
     */
    private void reopenCaptureParent(Player p, String mode) {
        String[] parts = mode.split(":");
        switch (parts[0]) {
            case "bribe", "oath", "petition" -> openYourCase(p);
            case "contract" -> openContracts(p);
            case "report" -> { if (factionOf(p) == null) openHub(p); else openWarrants(p); }
            case "civildemand", "championpost" -> { if (factionOf(p) == null) openHub(p); else openDocket(p); }
            case "oathbreak", "rap" -> openRecords(p);
            case "sentence" -> openCase(p, parts[1]);
            case "champname" -> openCombat(p, parts[1]);
            default -> openHub(p);
        }
    }

    private void beginCapture(Player p, String mode, String prompt) {
        pendingInput.put(p.getUniqueId(), mode);
        pendingInputAt.put(p.getUniqueId(), System.currentTimeMillis());
        p.closeInventory();
        // The armed state names its own window (1.1.8, audit NEW-2):
        // how long the capture lives, and that 'cancel' stops it.
        p.sendMessage("§e[Justice] " + prompt + " §7[" + (captureTtlMillis() / 1000) + "s — 'cancel' stops it; unanswered, it lapses]");
    }

    // ------------------------------------------------------------ events

    /** §J7 safeguard 5: machine sentences auto-surface the moment an authority logs in. */
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        for (String line : manager.surfaceReviews(p)) p.sendMessage("§e[Justice] " + line);
    }

    /**
     * Nothing armed survives a relog (1.1.8, shipped-code audit NEW-2):
     * every piece of per-player session state — captures, the Execute
     * arm, the two-click arms, panel bookkeeping — is dropped on quit,
     * so a returning player's first chat message is chat, never a
     * stale prompt's input, and no arm outlives its sitting.
     */
    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        viewOf.remove(u);
        slotActions.remove(u);
        pendingInput.remove(u);
        pendingInputAt.remove(u);
        petitionKind.remove(u);
        executeArmed.remove(u);
        executeArmedAt.remove(u);
        backOf.remove(u);
        armedOf.remove(u);
        civilParentOf.remove(u);
        caseParentOf.remove(u);
        pageOf.remove(u);
        rapSubject.remove(u);
        rapLines.remove(u);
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
                    case "BOUNTY" -> openBountyBoard(p);
                    case "CIVIL" -> openCivilBouts(p);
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
                p.sendMessage("§e[Justice] " + manager.setPrivatePrisonBan(f.id(), !code.privatePrisonBan, p));
                openLaw(p);
            }
            case "offense" -> openOffense(p, parts[1]);
            case "warrant" -> { p.sendMessage("§e[Justice] " + manager.issueWarrant(parts[1], p)); openOffense(p, parts[1]); }
            case "arrest" -> { p.sendMessage("§e[Justice] " + manager.arrest(parts[1], p)); openDocket(p); }
            case "deliver" -> { p.sendMessage("§e[Justice] " + manager.arrest(parts[1], p)); if (f == null) openBountyBoard(p); else openWarrants(p); }
            case "page" -> {
                // Pager controls (V13): adjust the stored page, reopen the owning panel.
                Map<String, Integer> pages = pageOf.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>());
                int cur = pages.getOrDefault(parts[1], 0);
                pages.put(parts[1], Math.max(0, cur + ("next".equals(parts[2]) ? 1 : -1)));
                switch (parts[1]) {
                    case "WARRANTS_OFF", "WARRANTS_BNT" -> openWarrants(p);
                    case "DOCKET" -> openDocket(p);
                    case "PRISONS" -> openPrisons(p);
                    case "CONTRACTS" -> openContracts(p);
                    case "YOURCASE_OFF", "YOURCASE_CASE", "YOURCASE_PET" -> openYourCase(p);
                    case "RECORDS_QUEUE", "RECORDS_SENT", "RECORDS_DEATHS" -> openRecords(p);
                    case "CIVILBOUTS" -> openCivilBouts(p);
                    case "BOUNTYBOARD" -> openBountyBoard(p);
                    case "RAPSHEET" -> openRapSheet(p,
                            rapSubject.getOrDefault(p.getUniqueId(), ""),
                            rapLines.getOrDefault(p.getUniqueId(), List.of()));
                    default -> {
                        // Id-carrying panels (re-audit mop-up): the page key
                        // names the panel + the record it was paging.
                        String key = parts[1];
                        if (key.startsWith("FACILITY-")) openFacility(p, key.substring("FACILITY-".length()));
                        else if (key.startsWith("CUSTODYA-")) openCustody(p, key.substring("CUSTODYA-".length()));
                        else if (key.startsWith("CUSTODYP-")) openCustody(p, key.substring("CUSTODYP-".length()));
                        else openHub(p);
                    }
                }
            }
            case "reportnew" -> {
                if (f == null || !manager.isAuthority(f, p.getUniqueId())) {
                    p.sendMessage("§c[Justice] Only a sentencing authority of your faction records offenses.");
                    return;
                }
                beginCapture(p, "report",
                        "Record an offense — type '<player|npc:name> <offense id> [witnesses]' in chat (or 'cancel'):");
            }
            case "civildemand" -> beginCapture(p, "civildemand",
                    "Demand civil combat — type '<player> [dispute…]' in chat (or 'cancel'):");
            case "civil" -> {
                // The Civil Arbitration door (audit L1): remember which
                // panel opened the list so its Back returns there.
                civilParentOf.put(p.getUniqueId(), "nav:" + parts[1]);
                openCivilBouts(p);
            }
            case "oathbreak" -> beginCapture(p, "oathbreak",
                    "Whose oath broke? Type a player name or the subject key in chat (or 'cancel'):");
            case "case" -> {
                // Origin-tagged rows (1.1.7, re-audit NEW-2) record the
                // panel that opened the case, so its Back returns there;
                // a plain "case:<id>" reopen (Sentence's Back, the bout
                // panel's Back) keeps the recorded parent.
                if (parts.length >= 3) {
                    caseParentOf.put(p.getUniqueId(), FlowMath.caseParentAction(parts[1]));
                    openCase(p, parts[2]);
                } else openCase(p, parts[1]);
            }
            case "plea" -> { p.sendMessage("§e[Justice] " + manager.enterPlea(parts[2], parts[1], p)); openCase(p, parts[2]); }
            case "vote" -> { p.sendMessage("§e[Justice] " + manager.castJuryVote(parts[2], p, parts[1].equals("convict"))); openCase(p, parts[2]); }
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
            case "civilresult" -> { p.sendMessage("§e[Justice] " + manager.resolveCivilCombat(parts[2], parts[1], p)); openCombat(p, parts[2]); }
            case "championpost" -> {
                if (f == null) return;
                if (!manager.isAuthority(f, p.getUniqueId())) { p.sendMessage("§c[Justice] Only an authority posts the faction champion."); return; }
                beginCapture(p, "championpost", "Name the standing champion — a player name, self, npc:<citizen id>, or none (or 'cancel'):");
            }
            case "trial" -> { p.sendMessage("§e[Justice] " + manager.holdTrial(parts[1], p)); openCase(p, parts[1]); }
            case "sentenceopen" -> openSentence(p, parts[1]);
            case "dosentence" -> {
                // Shift-click sentences at EXACT numbers by chat capture
                // (parity fix 1.1.2, audit V15); a plain click keeps the
                // band-midpoint defaults — behind the two-click arm since
                // 1.1.6 (audit S3): the first click arms the kind and
                // re-renders this panel with the armed state; only the
                // second click sentences.
                if (e.isShiftClick()) {
                    beginCapture(p, "sentence:" + parts[2] + ":" + parts[1],
                            "Exact sentence (" + parts[1] + ") — type '<fine> <days> <minutes>' in chat (or 'cancel'):");
                    return;
                }
                if (!FlowMath.armClickAt(armed(p), "sentence:" + parts[2] + ":" + parts[1], System.currentTimeMillis(), armTtlMillis())) {
                    p.sendMessage("§e[Justice] " + parts[1] + " armed — click it again to sentence at the band midpoint, or shift-click for exact numbers. " + armWindow());
                    openSentence(p, parts[2]);
                    return;
                }
                CaseRec c = manager.caseById(parts[2]);
                if (c != null) sentenceAtDefaults(p, c, parts[1]);
                openCase(p, parts[2]);
            }
            case "review" -> { p.sendMessage("§e[Justice] " + manager.reviewCase(parts[2], p, parts[1].toUpperCase(Locale.ROOT))); openCase(p, parts[2]); }
            case "facility" -> openFacility(p, parts[1]);
            case "custody" -> openCustody(p, parts[1]);
            case "designate" -> { p.sendMessage("§e[Justice] " + manager.designateFacility(p, parts[1])); openPrisons(p); }
            case "designateco" -> { p.sendMessage("§e[Justice] " + manager.designateCompanyFacility(p, parts[1])); openPrisons(p); }
            case "amnesty" -> {
                // Two-click arm (audit S3): the first click arms and
                // re-renders Prisons with the armed button; only the
                // second proclaims the amnesty.
                if (!FlowMath.armClickAt(armed(p), "amnesty", System.currentTimeMillis(), armTtlMillis())) {
                    p.sendMessage("§e[Justice] Amnesty armed — click Amnesty again to proclaim it. It cannot be undone. " + armWindow());
                    openPrisons(p);
                    return;
                }
                p.sendMessage("§e[Justice] " + manager.amnesty(p));
                openPrisons(p);
            }
            case "audit" -> { p.sendMessage("§e[Justice] " + manager.auditFacility(parts[1], p)); openFacility(p, parts[1]); }
            case "closefac" -> { p.sendMessage("§e[Justice] " + manager.closeFacility(parts[1], p)); openPrisons(p); }
            case "riot" -> {
                // Suppression by FORCE is two-click armed (audit S3) —
                // prisoners die in it; FEED and CONCEDE stay one click.
                if ("FORCE".equals(parts[1]) && !FlowMath.armClickAt(armed(p), "riot:" + parts[2], System.currentTimeMillis(), armTtlMillis())) {
                    p.sendMessage("§e[Justice] FORCE armed — click it again to suppress by force. Deaths will be ledgered. " + armWindow());
                    openFacility(p, parts[2]);
                    return;
                }
                p.sendMessage("§e[Justice] " + manager.suppressRiot(parts[2], p, parts[1]));
                openFacility(p, parts[2]);
            }
            case "assign" -> { p.sendMessage("§e[Justice] " + manager.assignCustody(parts[2], parts[1], p)); openCustody(p, parts[2]); }
            case "release" -> { p.sendMessage("§e[Justice] " + manager.releaseCustody(parts[1], p, "GUI")); openPrisons(p); }
            case "pardon" -> {
                // Two-click arm (audit S3): first click arms on the custody
                // panel; only the second grants the pardon.
                if (!FlowMath.armClickAt(armed(p), "pardon:" + parts[1], System.currentTimeMillis(), armTtlMillis())) {
                    p.sendMessage("§e[Justice] Pardon armed — click Pardon again to grant it. " + armWindow());
                    openCustody(p, parts[1]);
                    return;
                }
                p.sendMessage("§e[Justice] " + manager.pardonCustody(parts[1], p));
                openPrisons(p);
            }
            case "execute" -> {
                if (executeArmedLive(p, parts[1])) {
                    executeArmed.remove(p.getUniqueId());
                    executeArmedAt.remove(p.getUniqueId());
                    p.sendMessage("§e[Justice] " + manager.executeCustody(parts[1], p));
                    openPrisons(p);
                } else {
                    // First click — or a STALE arm's second click (1.1.8,
                    // audit NEW-2): (re)arm and re-stamp; a lapsed arm
                    // never executes.
                    executeArmed.put(p.getUniqueId(), parts[1]);
                    executeArmedAt.put(p.getUniqueId(), System.currentTimeMillis());
                    openCustody(p, parts[1]); // reopens with the confirm state armed
                }
            }
            case "petresp" -> {
                p.sendMessage("§e[Justice] " + manager.respondPetition(parts[1], p, !e.isShiftClick()));
                // Reopen the custody panel (audit S4): the answer used to
                // leave the stale panel on screen, the answered petition
                // still rendered PENDING and clickable. Every sibling
                // custody action already reopens its panel.
                var pet = manager.data().petitionById(parts[1]);
                if (pet != null && !pet.custodyId.isEmpty()) openCustody(p, pet.custodyId);
            }
            case "contract" -> {
                if (e.isShiftClick()) {
                    // Terminate is two-click armed (audit S3): the first
                    // shift-click arms (the row renders the armed state);
                    // only the second terminates.
                    if (!FlowMath.armClickAt(armed(p), "terminate:" + parts[1], System.currentTimeMillis(), armTtlMillis())) {
                        p.sendMessage("§e[Justice] Termination armed — shift-click the contract again to terminate it. " + armWindow());
                        openContracts(p);
                        return;
                    }
                    p.sendMessage("§e[Justice] " + manager.terminateContract(parts[1], p));
                }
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
