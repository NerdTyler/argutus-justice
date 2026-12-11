package com.argutus.justice;

import com.argutus.justice.hook.CompaniesHook;
import com.argutus.justice.hook.CoreHook;
import com.argutus.justice.hook.FactionsHook;
import com.argutus.justice.hook.FaithHook;
import com.argutus.justice.hook.HookRetryDriver;
import com.argutus.justice.hook.NpcsHook;
import com.argutus.justice.hook.RetryableHook;
import com.argutus.justice.hook.VaultHook;
import com.argutus.justice.logic.CombatMath;
import com.argutus.justice.logic.DayMath;
import com.argutus.justice.logic.FlowMath;
import com.argutus.justice.logic.JusticeMath;
import com.argutus.justice.logic.LawMath;
import com.argutus.justice.logic.LawRead;
import com.argutus.justice.logic.PrisonMath;
import com.argutus.justice.model.BoutRec;
import com.argutus.justice.model.CaseRec;
import com.argutus.justice.model.ChampionRec;
import com.argutus.justice.model.ContractRec;
import com.argutus.justice.model.CustodyRec;
import com.argutus.justice.model.FacilityRec;
import com.argutus.justice.model.LawCodeRec;
import com.argutus.justice.logic.WarrantRules;
import com.argutus.justice.model.OffenseRec;
import com.argutus.justice.model.WarrantRec;
import com.argutus.justice.store.LawShardMigration;
import com.argutus.justice.store.LawShardPaths;
import com.argutus.justice.store.SharedLawCodes;
import com.argutus.justice.store.SharedWarrants;
import com.argutus.justice.model.OathRec;
import com.argutus.justice.model.PetitionRec;
import com.argutus.justice.store.JusticeData;
import com.argutus.justice.store.JusticeStore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Container;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * ArgutusJustice's engine (SPEC §J1–§J13). Law codes, evidence,
 * warrants, courts, sentences and prisons for the Argutus stack —
 * one holding system, three facility tiers, and the §J7 fallback
 * jurisdiction that lets the Director sentence a PLAYER only when
 * no human sentencing authority is available (branch a) or the
 * case sat untouched past the fallback window (branch b), always
 * at/below band midpoint, never capital, always disclosed and
 * always provisional pending human review.
 *
 * §J13 LAW: the prison loop — detect, staff, feed, sentence (where
 * lawful), release, audit — runs on the daily cycle with zero
 * player clicks. Companies HOLD prisoners under contract; they
 * never sentence ({@link JusticeMath#companyMaySentence()} is a
 * tested hard false and this class never calls a company path for
 * a verdict).
 *
 * Authority inside this manager comes from FactionInfo.memberRanks
 * (LEADER=3, OFFICER=2, MEMBER=1, RECRUIT=0). Player subjects are
 * keyed by their UUID string; citizen subjects are "npc:&lt;id&gt;"
 * or "npc-name:&lt;name&gt;" (the crime-log import shape, where the
 * citizen id is unknown).
 *
 * CONTRACT GAPS BRIDGED (see the build report): LawMath and several
 * model/store classes were still being built by sibling workers
 * when this file was written; every call below follows the agreed
 * contract signatures exactly.
 */
public final class JusticeManager {

    private final JavaPlugin plugin;
    private final FactionsHook factions;
    private final NpcsHook npcs;
    private final FaithHook faith;
    private final CoreHook core;
    private final VaultHook vault;
    private final CompaniesHook companies;
    private JusticeStore store;
    private JusticeData data;
    private HookRetryDriver hookDriver;

    // §J15 cross-server warrant seam: the shared warrant store + this
    // server's id (§11 config twin of Letters §L17). crossEnabled=false
    // is the §11 twin: 1.1.10 behaves as 1.1.9, stores untouched (pin 24).
    private SharedWarrants warrants;
    private boolean crossEnabled;
    private String serverId = "";

    // §J17 law-code shards: the shared per-faction law-code store.
    // data.lawCodes is only a CACHE of the shard picture once this is
    // up; every law read/write goes through the shards (see lawCodeOf,
    // storedCode, persistLawCode). Down = the pre-1.1.12 local fallback
    // runs and the migration retries on the next boot.
    private SharedLawCodes lawShards;

    // Audit sweep 1.1.1 (MED-14): the Justice day boundary — the
    // scheduler's zone + reset time, captured from config at enable so
    // the static today() and the daily trigger can never disagree.
    // Before 1.1.1 today() was a UTC epoch-day while the trigger is
    // America/Detroit 04:00, so term days / probation / expiry rolled
    // at 19:00–20:00 Detroit instead of at the reset.
    private static volatile ZoneId dayZone = ZoneId.of("America/Detroit");
    private static volatile LocalTime dayReset = LocalTime.of(4, 0);

    // Transient (never persisted): last confinement warning per player prisoner.
    private final Map<String, Long> lastConfinementWarn = new HashMap<>();

    public JusticeManager(JavaPlugin plugin, FactionsHook factions, NpcsHook npcs, FaithHook faith,
                          CoreHook core, VaultHook vault, CompaniesHook companies) {
        this.plugin = plugin;
        this.factions = factions;
        this.npcs = npcs;
        this.faith = faith;
        this.core = core;
        this.vault = vault;
        this.companies = companies;
    }

    public void enable() {
        store = new JusticeStore(plugin.getDataFolder());
        data = store.load();
        try { dayZone = ZoneId.of(cfgS("timezone", "America/Detroit")); }
        catch (Exception ignored) { /* keep the Detroit default */ }
        try { dayReset = LocalTime.parse(cfgS("daily-reset-time", "04:00")); }
        catch (Exception ignored) { /* keep the 04:00 default */ }
        initCrossServer();
        initLawShards();
        if (!data.catchUpDone) catchUp();
        // Audit sweep 1.1.1 (HIGH-1): the ACTIVE hook retry driver
        // (NPCs 1.4.2 pattern) — guarantees the later available() calls
        // the lazy hook resolution depends on, so a hook that loses the
        // enable race by seconds still connects on a quiet server, and
        // its late-connect callback re-runs a deferred catch-up (HIGH-3).
        // The enable-path available() verdicts above/below are log-only
        // now: with transient outcomes uncached they cannot poison state.
        hookDriver = new HookRetryDriver(plugin, retryableHooks(),
                plugin.getConfig().getLong("hooks.retry-interval-ticks", 300L),
                plugin.getConfig().getInt("hooks.retry-max-attempts", 40),
                this::onHookLateConnected);
        hookDriver.start(100L);
        startScheduler();
    }

    public void disable() {
        if (hookDriver != null) hookDriver.stop();
        save();
    }

    /** Audit sweep 1.1.1 (HIGH-1): every hook in the package, in driver order. */
    public List<RetryableHook> retryableHooks() {
        return List.of(factions, npcs, faith, core, vault, companies);
    }

    /**
     * A hook that was down at enable just connected. Subsystems that
     * read available() dynamically need nothing — their next call
     * simply succeeds. What WAS deferred at enable is the §J1 catch-up
     * (HIGH-3), re-run here when either of its hook dependencies lands.
     */
    private void onHookLateConnected(String hookName) {
        if (!"ArgutusFactions".equals(hookName) && !"ArgutusNpcs".equals(hookName)) return;
        if (data == null || data.catchUpDone) return;
        plugin.getLogger().info(hookName + " late connect: re-running the deferred Justice catch-up "
                + "(§J1 NPCs import + law-code seeding).");
        catchUp();
    }

    public void save() {
        if (store == null || data == null) return;
        // §J15: sharedView offenses are renders of FOREIGN warrants —
        // they are never persisted into this server's justice.yml.
        List<OffenseRec> views = new ArrayList<>();
        data.offenses.removeIf(o -> { if (o.sharedView) { views.add(o); return true; } return false; });
        try { store.save(data); }
        catch (Exception e) { plugin.getLogger().warning("Justice save failed: " + e.getMessage()); }
        finally { data.offenses.addAll(views); }
    }

    // ---------------------------------------------------------------
    // §J15: the warrant seam (Letters §L17 brief §7)
    // ---------------------------------------------------------------

    private void initCrossServer() {
        crossEnabled = plugin.getConfig().getBoolean("justice.cross-server.enabled", true);
        serverId = cfgS("justice.cross-server.server-id", "");
        if (!crossEnabled) { plugin.getLogger().info("Justice §J15 cross-server DISABLED — per-server world (1.1.9 behavior)."); return; }
        String dir = cfgS("justice.cross-server.shared-dir", "");
        if (dir == null || dir.isBlank() || serverId == null || serverId.isBlank()) {
            plugin.getLogger().warning("Justice §J15: cross-server enabled but shared-dir/server-id unset — shared mode REFUSED (§9.6); warrant issues will refuse honestly.");
            warrants = null;
            return;
        }
        warrants = new SharedWarrants(java.nio.file.Path.of(dir), serverId,
                cfgI("justice.cross-server.lock-stale-seconds", 30));
        if (warrants.init()) {
            plugin.getLogger().info("Justice §J15 cross-server UP — server-id=" + serverId + ", shared-dir=" + dir);
            refreshSharedWarrants();
        } else {
            plugin.getLogger().warning("Justice §J15: shared dir unreachable at " + dir + " — degraded mode (§9.6): no shadow warrants, issues refuse.");
        }
    }

    public boolean crossEnabled() { return crossEnabled; }
    public boolean sharedUp() { return warrants != null && warrants.up(); }
    public String serverId() { return serverId; }
    public SharedWarrants warrants() { return warrants; }

    // ---------------------------------------------------------------
    // §J17: law-code shards (registry-shard conversion of §J2 codes)
    // ---------------------------------------------------------------

    public boolean lawsUp() { return lawShards != null && lawShards.up(); }
    public SharedLawCodes lawShards() { return lawShards; }

    /**
     * §J17 addressing, the Faith-registry convention (§F15): the config
     * path `laws.shared-dir` (default "shared/justice-laws") resolves
     * RELATIVE to the server data root — the plugin data folder's
     * grandparent — so the default lands at /data/shared/justice-laws
     * in the containers, the same shared volume the §J15 warrant root
     * is bind-mounted from; an absolute path is honored as-is. The
     * shard MECHANICS are §J15's (ShardFiles/ShardCodec, per-record
     * lock, revision-checked merge-on-write); only the addressing
     * follows Faith, because law codes must resolve even where the
     * Letters-root warrant config is unset.
     */
    private void initLawShards() {
        // §J17.1 (1.1.13): resolution + store boot live in the guarded,
        // unit-tested LawShardPaths.open — it NEVER throws. (1.1.12
        // resolved the relative default inline via
        // dataFolder.toPath().getParent().getParent(), which NPE'd on
        // Paper's RELATIVE data folder "plugins/ArgutusJustice" — its
        // grandparent is null — and disabled the whole plugin on the
        // live server, whose old config has no laws section at all.)
        String writer = serverId == null || serverId.isBlank() ? "local" : serverId;
        lawShards = LawShardPaths.open(plugin.getDataFolder().toPath(),
                cfgS("laws.shared-dir", LawShardPaths.DEFAULT_DIR), writer,
                cfgI("justice.cross-server.lock-stale-seconds", 30), plugin.getLogger());
        if (lawShards == null) return; // degraded local-only; open() already logged the WARNING
        plugin.getLogger().info("Justice §J17 law shards UP — writer=" + writer + ", laws-dir=" + lawShards.root());
        try {
            migrateLawCodesToShards();
            refreshLawCodesFromShards();
        } catch (Throwable t) {
            // §J17.1: a shard failure must NEVER disable Justice — the
            // whole init degrades to local-only with a loud WARNING.
            lawShards = null;
            plugin.getLogger().warning("Justice §J17: law-shard migration/refresh FAILED (" + t
                    + ") — DEGRADED: law codes run LOCAL-only this boot (pre-1.1.12 behavior) and the shard migration retries next boot.");
        }
    }

    /**
     * §J17 ONE-TIME MIGRATION, at first enable with shards up and no
     * marker: (a) justice.yml is FIRST copied to
     * justice.yml.bak-<timestamp>-preshard; (b) LawShardMigration
     * decides per faction against the shards already on disk; every
     * decision is appended to law-migration-report.txt in the data
     * folder AND logged; (c) the local section is emptied, the
     * persistent marker set, and justice.yml saved — a second boot
     * sees the marker and does nothing. When the shards are DOWN the
     * migration does not run at all: local codes stay live and the
     * whole thing retries on a later boot.
     */
    private void migrateLawCodesToShards() {
        if (data.lawShardsMigrated) return;
        String stamp = java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        List<String> report = new ArrayList<>();
        report.add("=== §J17 law-shard migration " + stamp + " (writer=" + lawShards.serverId() + ") ===");
        // (a) the pre-shard backup, before anything moves
        try {
            java.io.File live = store.file();
            if (live.isFile()) {
                java.nio.file.Path bak = live.toPath().resolveSibling("justice.yml.bak-" + stamp + "-preshard");
                java.nio.file.Files.copy(live.toPath(), bak, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                report.add("BACKUP: justice.yml -> " + bak.getFileName());
            } else report.add("BACKUP: no live justice.yml yet — nothing to copy.");
        } catch (Exception e) {
            // A failed backup ABORTS the migration: never move the only
            // copy of the codes without the safety copy landing first.
            plugin.getLogger().warning("Justice §J17 migration ABORTED — pre-shard backup failed: " + e.getMessage());
            return;
        }
        // (b) per-faction decisions against the shards already on disk
        Map<UUID, LawCodeRec> existing = new LinkedHashMap<>();
        for (LawCodeRec c : lawShards.scanCodes()) existing.put(c.faction, c);
        var outcome = LawShardMigration.migrate(data.lawCodes, existing, false, lawShards.serverId());
        report.addAll(outcome.report());
        int written = 0;
        for (LawCodeRec w : outcome.writes()) if (lawShards.saveCode(w)) written++;
        if (written != outcome.writes().size()) {
            plugin.getLogger().warning("Justice §J17 migration INCOMPLETE — " + written + "/" + outcome.writes().size()
                    + " shard writes landed; marker NOT set, local codes kept, retry next boot.");
            appendLawMigrationReport(report);
            return;
        }
        // (c) local section migrated: emptied + persistent marker
        data.lawCodes.clear();
        data.lawShardsMigrated = true;
        report.add("DONE: local lawCodes section emptied, marker lawShardsMigrated=true set; "
                + existing.size() + " shard(s) pre-existed, " + written + " written this boot.");
        appendLawMigrationReport(report);
        for (String line : report) plugin.getLogger().info("Justice §J17 migration: " + line);
        save();
    }

    private void appendLawMigrationReport(List<String> lines) {
        try {
            java.nio.file.Path f = plugin.getDataFolder().toPath().resolve("law-migration-report.txt");
            java.nio.file.Files.write(f, lines, java.nio.charset.StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception e) {
            plugin.getLogger().warning("Justice §J17: migration report append failed: " + e.getMessage());
        }
    }

    /** Replace the in-memory cache with the fresh shard picture. */
    public void refreshLawCodesFromShards() {
        if (!lawsUp()) return;
        data.lawCodes.clear();
        data.lawCodes.addAll(lawShards.scanCodes());
    }

    /**
     * §J17 READ: the faction's code, FRESH from its shard when shards
     * are up (the other server's amendments are visible on the next
     * read, never from a stale boot cache); the cache otherwise. Never
     * creates a code. This is the read every consumer — §J16 LawRead
     * included — goes through.
     */
    public LawCodeRec storedCode(UUID factionId) {
        if (factionId == null) return null;
        if (lawsUp()) {
            LawCodeRec fresh = lawShards.loadCode(factionId);
            if (fresh != null) {
                data.lawCodes.removeIf(c -> factionId.equals(c.faction));
                data.lawCodes.add(fresh);
                return fresh;
            }
            // No shard: the faction has no shared code. A cached entry
            // can only be a degraded-window local seed — drop it from
            // the picture so reads stay honest once shards are up.
            data.lawCodes.removeIf(c -> factionId.equals(c.faction));
            return null;
        }
        return data.lawCodeOf(factionId);
    }

    /**
     * §J17 WRITE: push a mutated cached code through the shard's
     * revision-checked merge-on-write (the mutator re-applies the
     * caller's state onto the FRESH disk record under the lock, so a
     * concurrent amendment on the other server is merged, not lost),
     * then refresh the cache entry from the written record. No-op when
     * shards are down — the local save() carries the code as before.
     */
    private void persistLawCode(LawCodeRec mutated) {
        if (!lawsUp() || mutated == null || mutated.faction == null) return;
        LawCodeRec snapshot = mutated.copy();
        var mr = lawShards.mutateCode(mutated.faction, mutated.revision, fresh -> { fresh.absorb(snapshot); return ""; });
        if (mr.ok() && mr.rec() != null) {
            data.lawCodes.removeIf(c -> mutated.faction.equals(c.faction));
            data.lawCodes.add(mr.rec());
            mutated.absorb(mr.rec());
            if (mr.lockStolen()) plugin.getLogger().warning("Justice §J17: law-code lock for " + mutated.faction
                    + " was stale-stolen — the other server's writer had died mid-amendment (§J15 JC-10 discipline).");
        } else {
            plugin.getLogger().warning("Justice §J17: law amendment for " + mutated.faction
                    + " did NOT land in the shard: " + mr.refusal());
        }
    }

    /** Fresh view: foreign shared warrants become transient OffenseRec
     *  renders (the bounty board and text legs read ONE list, as
     *  shipped); local offenses keep their own records — their
     *  judgments read the WarrantRec fresh, never the snapshot (§7.1). */
    public void refreshSharedWarrants() {
        if (!sharedUp()) return;
        data.offenses.removeIf(o -> o.sharedView);
        for (WarrantRec w : warrants.scanWarrants()) {
            boolean local = false;
            for (OffenseRec o : data.offenses) if (!o.offenseUuid.isEmpty() && o.offenseUuid.equals(w.offenseUuid)) { local = true; break; }
            if (local) continue;
            OffenseRec view = new OffenseRec(
                    w.legacyOffenseId == null || w.legacyOffenseId.isEmpty() ? w.recordUuid : w.legacyOffenseId,
                    w.jurisdictionFaction, w.offenderKey, w.offenderName, w.offenseId, w.warrantAtMillis);
            view.offenseUuid = w.offenseUuid;
            view.sharedView = true;
            view.status = switch (w.status) {
                case "WARRANT" -> "WARRANT";
                case "ARRESTED" -> "ARRESTED";
                default -> "CLOSED"; // SETTLED-DEAD / VOIDED / EXPIRED-RESERVED render closed
            };
            view.bounty = w.bounty;
            view.warrantAtMillis = w.warrantAtMillis;
            data.offenses.add(view);
        }
    }

    /** §7.3: hasWarrant answers from the FRESH shared scan when the
     *  seam is on — either server's warrants count; the local snapshot
     *  is never consulted (pin 16/21). Custody answers stay local. */
    public boolean hasWarrant(String offenderKey) {
        if (offenderKey == null) return false;
        if (crossEnabled) return sharedUp() && WarrantRules.hasWarrantIn(warrants.scanWarrants(), offenderKey);
        for (OffenseRec o : data.offenses)
            if (o.offenderKey.equals(offenderKey) && "WARRANT".equals(o.status)) return true;
        return false;
    }

    /** §7.3 internal read: warrantRecord(offenseUuid) — fresh load or null. */
    public WarrantRec warrantRecord(String offenseUuid) {
        return sharedUp() ? warrants.byOffenseUuid(offenseUuid) : null;
    }

    /** Shard a warrant at ISSUE (§7.1): mint the offense's shared
     *  identity if it has none, write the WarrantRec. False (and the
     *  caller reverts the local issue) when the seam is on but the
     *  write cannot land — no shadow warrant (JC-14). */
    public boolean shardWarrant(OffenseRec o) {
        if (!crossEnabled) return true;
        if (!sharedUp()) return false;
        if (o.offenseUuid == null || o.offenseUuid.isEmpty()) o.offenseUuid = UUID.randomUUID().toString();
        WarrantRec existing = warrants.byOffenseUuid(o.offenseUuid);
        if (existing != null) {
            // §J15 fix J-3: a re-issue over an already-sharded warrant
            // REFRESHES the standing record's bounty/warrantAt through
            // the revision-checked seam write — the shared figure is
            // the one hunters are paid from, so leaving it stale would
            // pay the old bounty on the far server. A settled/voided
            // record has nothing standing to refresh.
            if (!"WARRANT".equals(existing.status)) return true;
            if (existing.bounty == o.bounty && existing.warrantAtMillis == o.warrantAtMillis) return true;
            var mr = warrants.mutateWarrant(existing.recordUuid, existing.revision,
                    fresh -> WarrantRules.refreshStanding(fresh, o.bounty, o.warrantAtMillis));
            return mr.ok();
        }
        WarrantRec w = new WarrantRec();
        w.recordUuid = UUID.randomUUID().toString();
        w.offenseUuid = o.offenseUuid;
        w.legacyOffenseId = o.id;
        w.jurisdictionFaction = o.faction;
        w.offenderKey = o.offenderKey;
        w.offenderName = o.offenderName;
        w.offenseId = o.offenseId;
        w.status = "WARRANT";
        w.bounty = o.bounty;
        w.warrantAtMillis = o.warrantAtMillis;
        w.originServer = serverId;
        w.revision = 1;
        w.writer = serverId;
        return warrants.saveWarrant(w);
    }

    /** The escape twin: an escape bounty posts as a WarrantRec linked
     *  to its custody record (§7.1/§8.5). Degraded seam = the escape
     *  stands (a local custody fact) and no cross-server bounty posts. */
    public void postEscapeWarrant(CustodyRec cu) {
        if (!crossEnabled) return;
        if (!sharedUp()) {
            plugin.getLogger().warning("Justice §J15: escape bounty for " + cu.subjectName + " NOT posted cross-server — shared post unreachable (§9.6).");
            return;
        }
        if (warrants.byOffenseUuid("escape:" + cu.id) != null) return;
        WarrantRec w = new WarrantRec();
        w.recordUuid = UUID.randomUUID().toString();
        w.offenseUuid = "escape:" + cu.id;
        w.jurisdictionFaction = cu.holderFaction;
        w.offenderKey = cu.subjectKey;
        w.offenderName = cu.subjectName;
        w.offenseId = "escape";
        w.status = "WARRANT";
        w.bounty = cu.escapeBounty;
        w.warrantAtMillis = System.currentTimeMillis();
        w.originServer = serverId;
        w.revision = 1;
        w.writer = serverId;
        w.escapeCustodyId = cu.id;
        warrants.saveWarrant(w);
    }

    /** VOID (§7.1): the owner's structural revocation — pardon /
     *  amnesty / wrongful-conviction answers route here. A voided
     *  warrant is void on the far server at its next fresh read.
     *  §J15 fix J-2: returns FALSE when the void did NOT happen —
     *  above all when the seam is down, where the pre-fix code
     *  returned silently and the pardon/amnesty proceeded as if the
     *  warrant were gone while it still stood claimable cross-server.
     *  The failure is logged here and reported by the caller. True
     *  when the warrant is void, already settled, or was never
     *  sharded (nothing stands to void). */
    public boolean voidSharedWarrant(OffenseRec o) {
        if (!crossEnabled || o == null || o.offenseUuid == null || o.offenseUuid.isEmpty()) return true;
        String refusal = WarrantRules.voidRefusal(crossEnabled, sharedUp(), true);
        if (!refusal.isEmpty()) {
            plugin.getLogger().warning("Justice §J15: warrant VOID for offense " + o.id + " REFUSED — " + refusal);
            return false;
        }
        WarrantRec w = warrants.byOffenseUuid(o.offenseUuid);
        if (w == null) return true;
        if (!WarrantRules.voidAllowed(w, serverId)) {
            if (!"WARRANT".equals(w.status)) return true; // already settled — nothing stands
            plugin.getLogger().warning("Justice §J15: warrant VOID for offense " + o.id
                    + " REFUSED — VOID is the owner server's write (" + w.originServer + "), this is " + serverId + ".");
            return false;
        }
        var mr = warrants.mutateWarrant(w.recordUuid, w.revision, fresh -> {
            if (!"WARRANT".equals(fresh.status)) return "already settled";
            fresh.status = "VOIDED";
            fresh.bounty = 0;
            return "";
        });
        if (!mr.ok()) plugin.getLogger().warning("Justice §J15: warrant VOID for offense " + o.id + " FAILED — " + mr.refusal());
        return mr.ok();
    }

    public JusticeData data() { return data; }
    public JavaPlugin plugin() { return plugin; }
    public FactionsHook factions() { return factions; }
    public NpcsHook npcs() { return npcs; }
    public FaithHook faith() { return faith; }
    public CompaniesHook companies() { return companies; }
    public VaultHook vault() { return vault; }

    /**
     * The current Justice day (MED-14, 1.1.1): an epoch-day in the
     * scheduler's zone, rolling at the daily reset time (Detroit
     * 04:00 by default) — the same boundary the daily trigger uses,
     * so term days, probation and expiry roll at the reset, not at
     * 19:00–20:00 Detroit as the old UTC epoch-day did.
     */
    public static long today() {
        return DayMath.epochDayAt(System.currentTimeMillis(), dayZone, dayReset);
    }

    /** The Justice day containing an instant (same boundary as today()). */
    static long dayOfMillis(long millis) {
        return DayMath.epochDayAt(millis, dayZone, dayReset);
    }

    private double cfg(String path, double def) { return plugin.getConfig().getDouble(path, def); }
    private int cfgI(String path, int def) { return plugin.getConfig().getInt(path, def); }
    private boolean cfgB(String path, boolean def) { return plugin.getConfig().getBoolean(path, def); }
    private String cfgS(String path, String def) { return plugin.getConfig().getString(path, def); }

    // ------------------------------------------------------------------
    // Small shared helpers
    // ------------------------------------------------------------------

    static UUID parseUuid(String s) {
        if (s == null || s.isBlank()) return null;
        try { return UUID.fromString(s.trim()); } catch (Exception e) { return null; }
    }

    /** A subject key is a player when it is a bare UUID string (citizens carry npc:/npc-name: prefixes). */
    static boolean isPlayerKey(String key) {
        return key != null && !key.startsWith("npc:") && !key.startsWith("npc-name:") && parseUuid(key) != null;
    }

    private String govOf(UUID factionId) {
        FactionsHook.FactionInfo f = factionId == null ? null : factions.byId(factionId);
        return f == null || f.governmentId() == null ? "" : f.governmentId();
    }

    private static String norm(String s) { return s == null ? "" : s.trim().toLowerCase(Locale.ROOT); }
    private static String up(String s) { return s == null ? "" : s.trim().toUpperCase(Locale.ROOT); }

    public String nameOf(UUID factionId) {
        if (factionId == null) return "?";
        FactionsHook.FactionInfo f = factions.byId(factionId);
        return f == null ? factionId.toString().substring(0, 8) : f.name();
    }

    public boolean isLeader(FactionsHook.FactionInfo f, UUID player) {
        return f != null && player != null && player.equals(f.leader());
    }

    /** Sentencing/judicial authority: the leader, or any officer (rank &gt;= 2). */
    public boolean isAuthority(FactionsHook.FactionInfo f, UUID player) {
        if (f == null || player == null) return false;
        if (isLeader(f, player)) return true;
        Integer r = f.memberRanks() == null ? null : f.memberRanks().get(player);
        return r != null && r >= 2;
    }

    /** §J7 branch (a) test: does ANY member of this faction hold a sentencing role at all? */
    public boolean anyAuthority(FactionsHook.FactionInfo f) {
        if (f == null) return false;
        if (f.leader() != null) return true;
        if (f.memberRanks() != null)
            for (int r : f.memberRanks().values()) if (r >= 2) return true;
        return false;
    }

    private boolean isMember(FactionsHook.FactionInfo f, UUID player) {
        return f != null && player != null && f.memberRanks() != null && f.memberRanks().containsKey(player);
    }

    /** Public ledger line: "day|factionUuid|TYPE|text" (§J5: sentences are public records). */
    private void ledger(UUID factionId, String type, String text) {
        data.ledger.add(today() + "|" + factionId + "|" + type + "|" + text);
    }

    /** Deaths in custody are ALWAYS ledgered with cause (§J6). Format: "day|holderUuid|subjectName|cause". */
    private void deathLedger(UUID holder, String subjectName, String cause) {
        data.deathsLedger.add(today() + "|" + holder + "|" + subjectName + "|" + cause);
    }

    /** Gazette/annals discipline (§J9): major events only — petty fines and minor releases stay ledger-only. */
    private void annals(String text) {
        try { core.annals("justice", text); } catch (Exception ignored) { /* Core absent: the ledger still carries it */ }
    }

    private void notifyPlayer(String subjectKey, String message) {
        UUID id = parseUuid(subjectKey);
        if (id == null) return;
        Player p = Bukkit.getPlayer(id);
        if (p != null) p.sendMessage("§6[Justice] §f" + message);
    }

    // ---- 1.1.15 route-all-sinks helpers (Tyler: route all, no burned money) ----
    /** Queue a payout/obligation loud; retried daily. source null = already debited. */
    private void queuePayout(String kind, String target, double amount, UUID source, String reason) {
        if (amount <= 0) return;
        data.queuePayout(kind, target, amount, source == null ? "" : source.toString(), reason, today());
        plugin.getLogger().warning("[Justice] PAYOUT QUEUED kind=" + kind + " target=" + target + " amount=" + amount
                + " source=" + source + " reason=" + reason + " — retry daily, money is NOT burned.");
        ledger(source, "PAYOUT-QUEUED", amount + " queued to " + kind + " " + target + " (" + reason + ").");
    }
    public double fundOf(String key) { return data.fundOf(key); }
    static UUID citizenUuidOf(String key) {
        if (key == null) return null;
        String s = key.startsWith("npc:") ? key.substring(4) : key;
        return parseUuid(s);
    }
    /** Credit a subject key (player vault / citizen purse); false = caller queues. */
    private boolean creditSubject(String key, double amount) {
        if (amount <= 0) return true;
        if (isPlayerKey(key)) return vault.deposit(parseUuid(key), amount);
        UUID cid = citizenUuidOf(key);
        return cid != null && npcs.available() && npcs.depositCitizenPurse(cid, amount);
    }
    /** Daily retry: obligations debit their source first; held payouts just credit. */
    public void retryPendingPayouts() {
        if (data.pendingPayouts.isEmpty()) return;
        java.util.List<String> keep = new java.util.ArrayList<>();
        for (String line : data.pendingPayouts) {
            String[] p = line.split("\\|", -1);
            boolean done = false;
            try {
                double amt = Double.parseDouble(p[2]);
                UUID source = p[3].isBlank() ? null : UUID.fromString(p[3]);
                if (source != null && !factions.treasuryWithdraw(source, amt)) { keep.add(line); continue; }
                done = switch (p[0]) {
                    case "FACTION" -> factions.treasuryDeposit(UUID.fromString(p[1]), amt);
                    case "PLAYER" -> vault.deposit(UUID.fromString(p[1]), amt);
                    case "CITIZEN" -> npcs.available() && npcs.depositCitizenPurse(UUID.fromString(p[1]), amt);
                    case "COMPANY" -> companies.treasuryDeposit(UUID.fromString(p[1]), amt);
                    case "FUND" -> { data.creditFund(p[1], amt); yield true; }
                    default -> false;
                };
                if (!done && source != null && !factions.treasuryDeposit(source, amt)) {
                    // debit landed, credit+refund both failed: now HELD for target
                    data.queuePayout(p[0], p[1], amt, "", p[4] + " (refund failed)", today());
                    done = true; // replaced by the held entry above
                }
                if (done) plugin.getLogger().info("[Justice] queued payout settled: " + line);
            } catch (RuntimeException e) { done = false; }
            if (!done) keep.add(line);
        }
        data.pendingPayouts.clear(); data.pendingPayouts.addAll(keep);
        if (!keep.isEmpty()) plugin.getLogger().warning("[Justice] " + keep.size() + " payout(s) still queued.");
    }

    /** Pay out of a faction treasury to a player's Vault balance, capped at what the treasury holds.
     *  1.1.15: a failed vault credit QUEUES the amount for the player (loud), never burns it. */
    private double payFromTreasury(UUID factionId, UUID player, double amount) {
        if (factionId == null || player == null || amount <= 0) return 0;
        double pay = Math.min(amount, Math.max(0, factions.treasuryBalance(factionId)));
        if (pay <= 0) return 0;
        if (!factions.treasuryWithdraw(factionId, pay)) return 0;
        if (!vault.deposit(player, pay))
            queuePayout("PLAYER", player.toString(), pay, null, "treasury payout vault credit failed");
        return pay;
    }

    /** Move money faction-treasury -> faction-treasury, capped at the source balance. Returns what moved.
     *  1.1.15: failed destination credit refunds the source; failed refund queues. */
    private double moveTreasury(UUID from, UUID to, double amount) {
        if (from == null || to == null || amount <= 0) return 0;
        double pay = Math.min(amount, Math.max(0, factions.treasuryBalance(from)));
        if (pay <= 0) return 0;
        if (!factions.treasuryWithdraw(from, pay)) return 0;
        if (!factions.treasuryDeposit(to, pay)) {
            if (!factions.treasuryDeposit(from, pay))
                queuePayout("FACTION", from.toString(), pay, null, "treasury move destination+refund failed");
            return 0;
        }
        return pay;
    }
    /** Checked treasury credit for money already debited from a payer: queue loud on failure. */
    private void creditTreasuryOrQueue(UUID faction, double amount, String reason) {
        if (amount <= 0) return;
        if (faction == null || !factions.treasuryDeposit(faction, amount))
            queuePayout("FACTION", String.valueOf(faction), amount, null, reason);
    }

    private JusticeMath.Severity severityOf(String severity) {
        try { return JusticeMath.Severity.valueOf(up(severity)); }
        catch (Exception e) { return JusticeMath.Severity.MODERATE; }
    }

    private String severityOfOffense(OffenseRec o) {
        if (o == null) return "MODERATE";
        LawCodeRec code = storedCode(o.faction);
        if (code != null) {
            LawCodeRec.Article a = code.articles.get(o.offenseId);
            if (a != null && a.severity != null) return a.severity;
        }
        return "MODERATE";
    }

    private double bountyFor(String severity) {
        return cfg("bounties." + norm(severity), 50);
    }

    private PrisonMath.Facility tierOf(FacilityRec f) {
        if (f == null) return PrisonMath.Facility.NONE;
        try { return PrisonMath.Facility.valueOf(up(f.tier)); }
        catch (Exception e) { return PrisonMath.Facility.NONE; }
    }

    private double perGuardFor(PrisonMath.Facility tier) {
        return switch (tier) {
            case JAIL -> cfg("prisons.prisoners-per-guard-jail", 4);
            case STOCKADE -> cfg("prisons.prisoners-per-guard-stockade", 6);
            case PRISON -> cfg("prisons.prisoners-per-guard-prison", 8);
            default -> cfg("prisons.prisoners-per-guard-jail", 4);
        };
    }

    /** HELD records of one facility, one pass over the custody list (1.1.9: was a two-pass build via custodyInFacility). */
    private List<CustodyRec> heldIn(String facilityId) {
        List<CustodyRec> out = new ArrayList<>();
        if (facilityId == null) return out;
        for (CustodyRec c : data.custody) if (facilityId.equals(c.facilityId) && "HELD".equals(c.status)) out.add(c);
        return out;
    }

    /**
     * HELD records grouped by facility id, one pass (1.1.9). The
     * daily facility and contract passes take their per-facility
     * lists from this snapshot instead of rescanning the custody
     * list once per facility. Snapshot safety: each custody record
     * belongs to exactly one facility, and neither pass reassigns a
     * record's facilityId or changes the HELD status of a record
     * outside the facility currently being processed — so every
     * facility's snapshot list equals what heldIn(facilityId) would
     * return at the moment that facility is processed. (The custody
     * pass is deliberately NOT snapshotted: releases there change
     * the HELD count a later escape in the same facility must see,
     * so processEscape keeps its live heldIn call.)
     */
    private Map<String, List<CustodyRec>> heldByFacility() {
        Map<String, List<CustodyRec>> out = new LinkedHashMap<>();
        for (CustodyRec c : data.custody)
            if ("HELD".equals(c.status)) out.computeIfAbsent(c.facilityId, k -> new ArrayList<>()).add(c);
        return out;
    }

    private CustodyRec custodyForCase(String caseId) {
        for (CustodyRec c : data.custody) if (caseId.equals(c.caseId) && "HELD".equals(c.status)) return c;
        for (CustodyRec c : data.custody) if (caseId.equals(c.caseId)) return c;
        return null;
    }

    private void releaseLinkedCustody(CaseRec c, String status) {
        CustodyRec cu = custodyForCase(c.id);
        if (cu != null && "HELD".equals(cu.status)) cu.status = status;
    }

    // ------------------------------------------------------------------
    // §J1/J2: law codes
    // ------------------------------------------------------------------

    /**
     * Get-or-create a faction's law code. Defaults come from config
     * laws.defaults via {@link LawMath#defaultCode} — never built by
     * hand here. A code created while the §J1 catch-up is still open
     * (the faction existed before Justice installed) is flagged
     * lawPending; codes for factions founded afterwards are not.
     */
    public LawCodeRec lawCodeOf(UUID factionId) {
        LawCodeRec existing = storedCode(factionId);
        if (existing != null) return existing;
        FactionsHook.FactionInfo f = factions.byId(factionId);
        String gov = f == null || f.governmentId() == null ? "" : f.governmentId();
        List<String> base = plugin.getConfig().getStringList("laws.defaults.base");
        Map<String, List<String>> adds = new LinkedHashMap<>();
        var section = plugin.getConfig().getConfigurationSection("laws.defaults");
        if (section != null) for (String key : section.getKeys(false)) {
            if ("base".equals(key)) continue;
            adds.put(key, plugin.getConfig().getStringList("laws.defaults." + key));
        }
        LawCodeRec code = new LawCodeRec(factionId, !data.catchUpDone);
        code.articles.putAll(LawMath.defaultCode(gov, base, adds, System.currentTimeMillis()));
        // §J17: a NEW code is born in its shard (rev 1) when shards are
        // up — if the other server seeded the same faction first, ITS
        // shard is the code and this seed is discarded, never written.
        if (lawsUp()) {
            LawCodeRec created = lawShards.createCode(code);
            if (created != null) {
                data.lawCodes.removeIf(c -> factionId.equals(c.faction));
                data.lawCodes.add(created);
                return created;
            }
            plugin.getLogger().warning("Justice §J17: law-code seed for " + factionId
                    + " could not land in its shard — carrying it locally this boot.");
        }
        data.lawCodes.add(code);
        save();
        return code;
    }

    // ------------------------------------------------------------------
    // §J16: read-only law reads (published seam — see LawRead)
    // ------------------------------------------------------------------

    /**
     * §J16 READ-ONLY: is offenseId's article enacted and in force in
     * this faction's law code right now? Reads the STORED code via
     * storedCode (§J17: fresh from the faction's shared shard) — never
     * the get-or-create lawCodeOf above — so a
     * read creates no code, seeds no defaults and saves nothing; a
     * faction Justice has no code for reads as enacting nothing.
     */
    public boolean lawArticleEnacted(UUID factionId, String offenseId) {
        return lawArticleEnactedAt(factionId, offenseId, System.currentTimeMillis());
    }

    /** §J16 READ-ONLY: as {@link #lawArticleEnacted}, judged at atMillis (no retroactivity, §J2). */
    public boolean lawArticleEnactedAt(UUID factionId, String offenseId, long atMillis) {
        return LawRead.articleEnacted(storedCode(factionId), offenseId, atMillis);
    }

    /**
     * §J16 READ-ONLY (Sorcery §6.2, Forbidden Working): is a working of
     * spellFamily banned in this faction's territory right now — the
     * blanket "forbidden-working" article, or a family-specific
     * "forbidden-working:<family>" article? A null/blank family queries
     * the blanket article only.
     */
    public boolean forbidsWorking(UUID factionId, String spellFamily) {
        return LawRead.forbidsWorking(storedCode(factionId), spellFamily, System.currentTimeMillis());
    }

    /**
     * §J16 READ-ONLY (Sorcery §6.2, Harboring a Corrupted Church): has
     * this faction banned corrupted churches in its territory — the
     * boolean Sorcery's OffenseLogic.isHarboring verdict takes?
     */
    public boolean bansCorruptedChurches(UUID factionId) {
        return LawRead.corruptedChurchesBanned(storedCode(factionId), System.currentTimeMillis());
    }

    /** §J16 READ-ONLY: the spell families this faction's code expressly bans (sorted; blanket article not listed). */
    public Set<String> bannedSpellFamilies(UUID factionId) {
        return LawRead.bannedSpellFamilies(storedCode(factionId), System.currentTimeMillis());
    }

    /**
     * §J2 constitutional greying, EXPLAINED: "" when the article may
     * be enabled, else the human reason it may not. Republics cannot
     * enable status offenses (rule-of-law identity); heresy/apostasy
     * need a Theocracy AND ArgutusFaith present; sedition needs
     * Fascist/Junta.
     */
    public String articleGateReason(UUID factionId, String offenseId) {
        String id = norm(offenseId);
        if (!LawMath.statusOffense(id)) return "";
        String gov = norm(govOf(factionId));
        boolean constAllowed = true;
        try { constAllowed = factions.constitutionStatusOffenseAllowed(factionId, id); }
        catch (Exception ignored) { /* hook absent: the government rules below still govern */ }
        if ("republic".equals(gov))
            return "A Republic cannot enable status offenses — rule-of-law identity (SPEC §J2).";
        if (id.equals("heresy") || id.equals("apostasy")) {
            if (!faith.available()) return "Heresy and apostasy need ArgutusFaith — no faith data, no faith offenses.";
            if (!"theocracy".equals(gov)) return "Only a Theocracy may enable " + id + ".";
        }
        if (id.equals("sedition") && !"fascist".equals(gov) && !"junta".equals(gov))
            return "Only Fascist or Junta governments may enable sedition.";
        if (!constAllowed) return "The constitution of " + nameOf(factionId) + " forbids the " + id + " article.";
        return "";
    }

    /**
     * §J2: enact or repeal one article. Enabling a gated article
     * refuses with the gate reason. A change sets enactedAtMillis =
     * now + the enactment delay (laws.enactment-delay-hours, or the
     * -fast delay for Fascist/Junta) — and a changed article never
     * applies to older offenses (no retroactivity, §J2). §J18: the
     * §J16 Sorcery articles (forbidden-working, its family form
     * forbidden-working:<family>, harboring-corrupted-church) enact
     * through this same flow — they are plain articles with no
     * government gate (articleGateReason reads "" for them).
     */
    public String setArticle(UUID factionId, String offenseId, Boolean enabled, String severity, String actorName) {
        String id = norm(offenseId);
        // §J18: the catalogue plus the family-parameterized §J16 articles
        // (LawMath.enactable) — every other id is still an unknown offense.
        if (!LawMath.enactable(id)) return "Unknown offense: " + offenseId;
        LawCodeRec code = lawCodeOf(factionId);
        LawCodeRec.Article a = code.articles.get(id);
        boolean wantEnabled = enabled != null ? enabled : (a == null || a.enabled);
        if (wantEnabled) {
            String gate = articleGateReason(factionId, id);
            if (!gate.isEmpty()) return gate;
        }
        String gov = norm(govOf(factionId));
        long delayHours = ("fascist".equals(gov) || "junta".equals(gov))
                ? cfgI("laws.enactment-delay-hours-fast", 12) : cfgI("laws.enactment-delay-hours", 24);
        // The mutation itself is LawMath.applyArticleChange — the one
        // enactment step (delay stamp + lawPending settlement, §J1).
        LawMath.applyArticleChange(code, id, wantEnabled, severity, System.currentTimeMillis(), delayHours);
        a = code.articles.get(id);
        String line = nameOf(factionId) + ": article " + LawMath.label(id) + " "
                + (wantEnabled ? "ENACTED" : "REPEALED") + " at " + a.severity
                + " by " + actorName + " (applies to offenses from " + delayHours + "h hence; never retroactively)";
        ledger(factionId, "LAW", line);
        annals(line + ".");
        persistLawCode(code);
        save();
        return line + ".";
    }

    /**
     * §J14.1: the trial-by-combat article's constitutional greying,
     * EXPLAINED like every other gate. "" when the faction may set the
     * article freely; otherwise the reason it may not — the eternity
     * clause (Republic), the total ban (Technocracy, R47), the
     * Warband's constitutional court, or a forbidding state faith.
     */
    public String combatArticleGateReason(UUID factionId) {
        String gov = norm(govOf(factionId));
        if (gov.equals("technocracy"))
            return "Technocracy gets NO duels at all (R47) — verdict by evidence and expertise is the regime's identity. The article is not enable-able.";
        if (gov.equals("republic"))
            return "Criminal trial by combat is constitutionally BANNED in a Republic — jury trial is an eternity clause (R42). The civil limb stands separately, between consenting parties.";
        if (gov.equals("warband"))
            return "Trial by combat is CONSTITUTIONAL in a Warband — the §J4 Warband court IS this chapter. It cannot be banned short of ceasing to be a Warband.";
        if (faithForbidsCombat(factionId))
            return "The state faith of " + nameOf(factionId) + " forbids the ordeal (§J14.1) — the article is greyed by doctrine.";
        return "";
    }

    /**
     * §J14.1: set the trial-by-combat article (ENABLED / RESTRICTED /
     * DISABLED), §J2 machinery unchanged — public record, enactment
     * delay, and NO RETROACTIVITY: the replaced state is kept so a
     * case docketed before the change is tried under the code as it
     * stood at docketing (combatArticleStateForCase reads it).
     */
    public String setCombatArticle(UUID factionId, String state, String actorName) {
        String want = up(state);
        if (!want.equals("ENABLED") && !want.equals("RESTRICTED") && !want.equals("DISABLED"))
            return "Article state must be ENABLED, RESTRICTED or DISABLED.";
        String gate = combatArticleGateReason(factionId);
        if (!gate.isEmpty()) return gate;
        LawCodeRec code = lawCodeOf(factionId);
        String gov = norm(govOf(factionId));
        long delayHours = ("fascist".equals(gov) || "junta".equals(gov))
                ? cfgI("laws.enactment-delay-hours-fast", 12) : cfgI("laws.enactment-delay-hours", 24);
        code.combatPrevArticleState = code.combatArticleState;
        code.combatPrevSet = true;
        code.combatArticleState = want;
        code.combatEnactedAtMillis = System.currentTimeMillis() + delayHours * 3_600_000L;
        code.lawPending = false;
        String line = nameOf(factionId) + ": trial-by-combat article set " + want + " by " + actorName
                + " (applies to cases docketed from " + delayHours + "h hence; never retroactively, §J14.1)";
        ledger(factionId, "LAW", line);
        annals(line + ".");
        persistLawCode(code);
        save();
        return line + ".";
    }

    /** R42 gate (b): record (or lift) the constitutional stance that forbids the ordeal entirely — it closes even the civil limb. */
    public String setConstitutionForbidsCombat(UUID factionId, boolean forbids, String actorName) {
        LawCodeRec code = lawCodeOf(factionId);
        code.constitutionForbidsCombat = forbids;
        code.lawPending = false;
        String line = nameOf(factionId) + ": constitution " + (forbids ? "FORBIDS the ordeal entirely — even the civil limb is closed (R42)"
                : "no longer forbids the ordeal outright") + " [recorded by " + actorName + "]";
        ledger(factionId, "LAW", line);
        persistLawCode(code);
        save();
        return line + ".";
    }

    /**
     * §J13: the Republic's ban article on private imprisonment
     * (Collective bans outright in the math). LEADER-gated here in the
     * manager (re-audit N2): the text leg always required leader, but
     * the GUI lawban handler called this setter bare — the gate now
     * lives with the act, so every caller inherits it.
     */
    public String setPrivatePrisonBan(UUID factionId, boolean ban, Player actor) {
        if (!isLeader(factions.byId(factionId), actor.getUniqueId()))
            return "Only the leader of " + nameOf(factionId) + " enacts or repeals a law article.";
        LawCodeRec code = lawCodeOf(factionId);
        code.privatePrisonBan = ban;
        code.lawPending = false;
        String line = nameOf(factionId) + ": private-prison ban article " + (ban ? "ENACTED" : "REPEALED") + " by " + actor.getName();
        ledger(factionId, "LAW", line);
        annals(line + ".");
        persistLawCode(code);
        save();
        return line + ".";
    }

    // ------------------------------------------------------------------
    // §J3: crime & evidence
    // ------------------------------------------------------------------

    /** The single evidence number the court sees (§J3): witnesses dominate, traces decay, guards are steady, cold-case work adds. */
    public double evidenceOf(OffenseRec o) {
        if (o == null) return 0;
        double ageHours = Math.max(0, (System.currentTimeMillis() - o.atMillis) / 3_600_000.0);
        double fresh = JusticeMath.traceFreshness(ageHours, cfg("evidence.trace-half-life-hours", 48)) * o.traceStrength;
        double v = JusticeMath.evidenceStrength(o.witnesses, fresh, o.guardObs) + o.coldBonus;
        return Math.max(0, Math.min(100, Math.round(v * 10.0) / 10.0));
    }

    /**
     * Record an offense against a faction's code. Returns null when
     * the article is disabled or absent — there is no crime without
     * a law. At/above the warrant threshold a WARRANT issues with
     * the severity bounty posted. A subject on probation (a FINAL
     * case whose probation window is still open) has the original
     * suspended sentence executed on the spot (§J5/§J8).
     */
    public OffenseRec recordOffense(UUID factionId, String offenderKey, String offenderName, String offenseId,
                                    int witnesses, double traceStrength, int guardObs, String actorName) {
        LawCodeRec code = lawCodeOf(factionId);
        String id = norm(offenseId);
        LawCodeRec.Article a = code.articles.get(id);
        if (a == null || !a.enabled) return null;
        long now = System.currentTimeMillis();
        OffenseRec o = new OffenseRec("O-" + (++data.offenseSeq), factionId, offenderKey, offenderName, id, now);
        o.witnesses = witnesses;
        o.traceStrength = traceStrength;
        o.guardObs = guardObs;
        o.status = "OPEN";
        double ev = evidenceOf(o);
        if (JusticeMath.warrantIssuable(ev, cfg("evidence.warrant-threshold", 50))) {
            o.status = "WARRANT";
            o.bounty = bountyFor(a.severity);
            o.warrantAtMillis = now;
        }
        data.offenses.add(o);
        // §J15: a warrant is BORN shared — if the seam is on and the
        // shard cannot land, the warrant does not issue (the offense
        // stands OPEN; no shadow warrant, JC-14).
        if ("WARRANT".equals(o.status) && crossEnabled && !shardWarrant(o)) {
            o.status = "OPEN"; o.bounty = 0; o.warrantAtMillis = 0;
            plugin.getLogger().warning("Justice §J15: warrant on " + o.id + " NOT issued — shared post unreachable (§9.6).");
        }
        ledger(factionId, "OFFENSE", offenderName + " — " + LawMath.label(id) + " (" + a.severity
                + "), evidence " + ev + ", status " + o.status + " [recorded by " + actorName + "]");
        if ("murder-of-civilian".equals(id))
            ledger(factionId, "ATROCITY-MIRROR", offenderName + " stands recorded for the murder of a civilian (NPCs atrocity ledger mirror).");

        // §J8 probation supervision: a new offense inside the window executes the suspended sentence.
        for (CaseRec pc : data.casesOf(factionId)) {
            if (!offenderKey.equals(pc.accusedKey) || !"FINAL".equals(pc.state)) continue;
            if (pc.probationUntilDay < today() || pc.probationKind == null || pc.probationKind.isBlank()) continue;
            CustodyRec cu = applyCustodySentence(pc, pc.probationKind, pc.probationTermDays, pc.probationTermMinutes);
            String note = offenderName + " violated probation on case " + pc.id + " — the suspended "
                    + pc.probationKind + " sentence executes" + (cu != null ? " (custody " + cu.id + ")" : "") + ".";
            ledger(factionId, "PROBATION", note);
            annals(note);
            pc.probationUntilDay = 0;
            pc.probationKind = "";
            break;
        }
        save();
        return o;
    }

    /**
     * Issue (or re-issue) a warrant on an offense record — refuses
     * below the evidence threshold (§J3). The jurisdiction gate lives
     * HERE (parity fix 1.1.2, audit V7): only an authority of the
     * offense's OWN jurisdiction may issue on it. The GUI always
     * enforced this by rendering; the manager checked nothing, so
     * the text leg let an authority of any faction warrant any
     * faction's records.
     */
    public String issueWarrant(String offenseRecId, Player actor) {
        OffenseRec o = data.offenseById(offenseRecId);
        if (o == null) return "No such offense record.";
        if (!isAuthority(factions.byId(o.faction), actor.getUniqueId()))
            return "Warrants on " + nameOf(o.faction) + "'s records are issued by " + nameOf(o.faction)
                    + "'s own authorities — you hold no authority there.";
        // Status guard (full-audit fix FA-J5): a DOCKETED record is already
        // before the court and a CLOSED one is spent — neither flips back to
        // WARRANT. arrest() always refused those states; the warrant leg
        // checked nothing, so the text path could re-warrant a docketed
        // offense the GUI's filtered lists never reach.
        if (!JusticeMath.warrantActionable(o.status))
            return "That offense is already " + o.status.toLowerCase(Locale.ROOT) + " — no warrant stands on it.";
        String actorName = actor.getName();
        double ev = evidenceOf(o);
        double threshold = cfg("evidence.warrant-threshold", 50);
        if (!JusticeMath.warrantIssuable(ev, threshold))
            return "Evidence " + ev + " is below the warrant threshold " + threshold + " — guards may watch, not arrest.";
        // §J15 §9.6: enabled-but-unreachable refuses BEFORE any state change.
        String degraded = WarrantRules.degradedRefusal(crossEnabled, sharedUp(), "warrant issue");
        if (!degraded.isEmpty()) return degraded;
        String prevStatus = o.status; double prevBounty = o.bounty; long prevAt = o.warrantAtMillis;
        o.status = "WARRANT";
        if (o.bounty <= 0) o.bounty = bountyFor(severityOfOffense(o));
        o.warrantAtMillis = System.currentTimeMillis();
        if (crossEnabled && !shardWarrant(o)) {
            o.status = prevStatus; o.bounty = prevBounty; o.warrantAtMillis = prevAt;
            return "The shared warrant post refused the issue (§J15) — the warrant was NOT posted.";
        }
        ledger(o.faction, "WARRANT", "Warrant issued on " + o.offenderName + " (" + LawMath.label(o.offenseId)
                + "), bounty " + o.bounty + " [by " + actorName + "]");
        save();
        return "Warrant issued on " + o.offenderName + " — bounty " + o.bounty + ". Capture, not kill: dead pays half.";
    }

    /**
     * §J3 arrest: requires an active warrant, OR the arrester being
     * an authority of the jurisdiction faction (in-claim arrest on
     * their own ground). Creates the pre-trial custody + the court
     * case (AWAITING_HUMAN when the accused is a player and a human
     * authority exists, else OPEN). A bounty hunter — anyone NOT of
     * the jurisdiction faction — delivering on a warrant is paid in
     * full from the faction treasury (capture alive).
     */
    public String arrest(String offenseRecId, Player arrester) {
        OffenseRec o = data.offenseById(offenseRecId);
        if (o == null) return "No such offense record.";
        // §J15 §7.2: a sharded warrant is judged from the FRESH shared
        // record — never the local snapshot (pin 16) — and the CLAIM
        // settlement (one revision-checked write) lands BEFORE any
        // payment or custody: only the server that lands it pays.
        if (crossEnabled && (o.sharedView || (o.offenseUuid != null && !o.offenseUuid.isEmpty()))) {
            if (!sharedUp()) return "The shared warrant post is unreachable (§J15) — this arrest cannot be judged honestly right now.";
            WarrantRec w = warrants.byOffenseUuid(o.offenseUuid);
            if (w == null) return "That offense's shared warrant record cannot be read (§J15) — the arrest is refused rather than judged from a local snapshot.";
            FactionsHook.FactionInfo jur0 = factions.byId(o.faction);
            boolean authority0 = isAuthority(jur0, arrester.getUniqueId());
            if (!WarrantRules.claimActionable(w, authority0)) {
                if ("VOIDED".equals(w.status)) return "That warrant was VOIDED by its jurisdiction — it pays nothing and arrests no one (§J15).";
                if (!"WARRANT".equals(w.status)) return "That warrant was settled moments ago — " + w.settledBy + " on " + w.settledServer + " (§J15).";
                return "No warrant on " + o.offenderName + ", and you hold no authority in " + nameOf(o.faction) + " — that arrest would itself be actionable.";
            }
            if ("WARRANT".equals(w.status)) {
                double postedBounty = w.bounty;
                String hunterKey = arrester.getUniqueId().toString();
                var mr = warrants.mutateWarrant(w.recordUuid, w.revision, fresh ->
                        WarrantRules.applyClaim(fresh, hunterKey, serverId, true, System.currentTimeMillis()));
                if (!mr.ok()) return mr.refusal().isEmpty()
                        ? "That warrant was settled moments ago (§J15)." : mr.refusal();
                // The settlement has landed; the shipped body below now
                // runs custody + payment LOCALLY (§7.2 step 5), reading
                // the warrant's figures through the offense view.
                o.status = "WARRANT";
                o.bounty = postedBounty;
            }
        }
        if ("DOCKETED".equals(o.status) || "CLOSED".equals(o.status)) return "That offense is already " + o.status.toLowerCase(Locale.ROOT) + ".";
        FactionsHook.FactionInfo jur = factions.byId(o.faction);
        boolean hadWarrant = "WARRANT".equals(o.status);
        boolean authorityArrest = isAuthority(jur, arrester.getUniqueId());
        if (!hadWarrant && !authorityArrest)
            return "No warrant on " + o.offenderName + ", and you hold no authority in " + nameOf(o.faction) + " — that arrest would itself be actionable.";

        long now = System.currentTimeMillis();
        boolean playerAccused = isPlayerKey(o.offenderKey);
        String severity = severityOfOffense(o);
        CaseRec c = new CaseRec("C-" + (++data.caseSeq), o.id, o.faction, o.offenderKey, o.offenderName,
                o.offenseId, severity, now);
        c.state = playerAccused && anyAuthority(jur) ? "AWAITING_HUMAN" : "OPEN";
        if (!playerAccused) c.plea = evidenceOf(o) >= 75 ? "guilty" : "not-guilty"; // citizens plead by the evidence (Director-run)
        data.cases.add(c);

        String kind = LawMath.statusOffense(o.offenseId) ? "POLITICAL" : "CRIME";
        CustodyRec cu = new CustodyRec("CU-" + (++data.custodySeq), o.offenderKey, o.offenderName,
                playerAccused, o.faction, kind, today(), now);
        cu.caseId = c.id;
        cu.goodBehavior = true;
        UUID accusedUuid = parseUuid(o.offenderKey);
        if (accusedUuid != null) {
            FactionsHook.FactionInfo home = factions.factionOf(accusedUuid);
            if (home != null) cu.originFaction = home.id().toString();
        }
        data.custody.add(cu);
        o.status = "DOCKETED";

        String paid = "";
        if (hadWarrant && o.bounty > 0 && !isMember(jur, arrester.getUniqueId())) {
            double pay = payFromTreasury(o.faction, arrester.getUniqueId(), JusticeMath.bountyPayout(o.bounty, true));
            paid = " Bounty paid: " + pay + " of " + o.bounty + " (treasury pays what it holds).";
            ledger(o.faction, "BOUNTY", arrester.getName() + " delivered " + o.offenderName + " ALIVE — bounty " + pay + " paid.");
            o.bounty = 0;
        }
        ledger(o.faction, "ARREST", o.offenderName + " arrested by " + arrester.getName() + " — case " + c.id
                + " (" + c.state + "), custody " + cu.id + "." + paid);
        save();
        return o.offenderName + " is in custody. Case " + c.id + " docketed (" + c.state + ")." + paid;
    }

    /**
     * §J10 external docketing: courts-martial, purge and coup outcomes and
     * admin flows open a case WITHOUT a Justice offense record (offenseRecId
     * stays empty — the Republic no-record-no-sentence gate in
     * PrisonMath.sentenceAllowed therefore applies to imprisonment from
     * such cases, by design). The case then flows through the normal
     * court, sentencing and §J7 fallback rules like any other.
     */
    public CaseRec docketExternalCase(UUID factionId, String accusedKey, String accusedName,
                                      String offenseId, String severity) {
        if (factionId == null || accusedKey == null) return null;
        FactionsHook.FactionInfo jur = factions.byId(factionId);
        String sev = severity == null ? "MODERATE" : severity.trim().toUpperCase(Locale.ROOT);
        try { JusticeMath.Severity.valueOf(sev); } catch (IllegalArgumentException e) { sev = "MODERATE"; }
        long now = System.currentTimeMillis();
        boolean playerAccused = isPlayerKey(accusedKey);
        CaseRec c = new CaseRec("C-" + (++data.caseSeq), "", factionId, accusedKey,
                accusedName == null ? accusedKey : accusedName,
                offenseId == null ? "assault" : offenseId.trim().toLowerCase(Locale.ROOT), sev, now);
        c.state = playerAccused && anyAuthority(jur) ? "AWAITING_HUMAN" : "OPEN";
        if (!playerAccused) c.plea = "not-guilty";
        data.cases.add(c);
        ledger(factionId, "DOCKET", accusedName + " docketed externally (" + c.offenseId + ", " + sev
                + ") — case " + c.id + " (" + c.state + "), no linked offense record.");
        save();
        return c;
    }

    /** §J3: delivering a wanted subject DEAD pays half and raises questions (ledgered verbatim). */
    public void onPlayerDeath(Player victim, Player killer) {
        if (victim == null || killer == null || killer.equals(victim)) return;
        String key = victim.getUniqueId().toString();
        refreshSharedWarrants(); // §J15: the kill path judges fresh shared warrants
        for (OffenseRec o : new ArrayList<>(data.offenses)) {
            // §J15: a sharded warrant settles DEAD through the shared
            // write at half bounty; losing the race pays NOTHING.
            if (crossEnabled && (o.sharedView || (o.offenseUuid != null && !o.offenseUuid.isEmpty()))) {
                if (!key.equals(o.offenderKey)) continue;
                if (!sharedUp()) return;
                WarrantRec w = warrants.byOffenseUuid(o.offenseUuid);
                if (w == null || !"WARRANT".equals(w.status)) continue;
                FactionsHook.FactionInfo jurS = factions.byId(o.faction);
                if (isMember(jurS, killer.getUniqueId())) continue;
                double payAmt = WarrantRules.claimPayout(w, false);
                var mr = warrants.mutateWarrant(w.recordUuid, w.revision, fresh ->
                        WarrantRules.applyClaim(fresh, killer.getUniqueId().toString(), serverId, false, System.currentTimeMillis()));
                if (!mr.ok()) return; // settled by the other server a moment ago — no second payment
                double paidDead = payFromTreasury(o.faction, killer.getUniqueId(), payAmt);
                ledger(o.faction, "BOUNTY", killer.getName() + " delivered " + o.offenderName
                        + " dead — questions raised. Half bounty paid: " + paidDead + " (settled cross-server, §J15).");
                if (!o.sharedView) { o.bounty = 0; o.status = "CLOSED"; }
                save();
                return;
            }
            if (!key.equals(o.offenderKey) || !"WARRANT".equals(o.status)) continue;
            FactionsHook.FactionInfo jur = factions.byId(o.faction);
            if (isMember(jur, killer.getUniqueId())) continue; // their own guards killing their own warrant earns nothing
            double pay = payFromTreasury(o.faction, killer.getUniqueId(), JusticeMath.bountyPayout(o.bounty, false));
            ledger(o.faction, "BOUNTY", killer.getName() + " delivered " + o.offenderName
                    + " dead — questions raised. Half bounty paid: " + pay + ".");
            o.bounty = 0;
            o.status = "CLOSED";
            save();
            return;
        }
    }

    // ------------------------------------------------------------------
    // §J4: courts
    // ------------------------------------------------------------------

    public CaseRec caseById(String id) { return data.caseById(id); }

    private double evidenceOfCase(CaseRec c) {
        OffenseRec o = c.offenseRecId == null || c.offenseRecId.isBlank() ? null : data.offenseById(c.offenseRecId);
        return o == null ? 0 : evidenceOf(o);
    }

    /** The accused pleads: guilty (sentence discount), not-guilty (trial on the evidence), no-contest (threshold −10). */
    public String enterPlea(String caseId, Player accused) { return enterPlea(caseId, "", accused); }

    public String enterPlea(String caseId, String plea, Player accused) {
        CaseRec c = data.caseById(caseId);
        if (c == null) return "No such case.";
        // Plea window (full-audit fix FA-J6): the manager admits a plea only
        // in the states the GUI renders plea buttons in — OPEN, AWAITING_HUMAN,
        // COMBAT_PENDING. The old refusal named only FINAL/ACQUITTED, so the
        // text leg could enter or CHANGE a plea on tried, machine-sentenced,
        // under-review and dismissed cases the GUI offers no plea on.
        if (!JusticeMath.pleaActionable(c.state)) {
            if ("FINAL".equals(c.state) || "ACQUITTED".equals(c.state)) return "Case " + c.id + " is already decided.";
            return "Case " + c.id + " stands " + c.state + " — pleas are entered while a case is OPEN, AWAITING_HUMAN or COMBAT_PENDING (§J4).";
        }
        boolean playerAccused = isPlayerKey(c.accusedKey);
        if (playerAccused) {
            if (!c.accusedKey.equals(accused.getUniqueId().toString()))
                return "Only the accused may enter their own plea.";
        } else {
            // NPC accused: an authority of the trying faction enters the plea on the record.
            if (!isAuthority(factions.byId(c.faction), accused.getUniqueId()))
                return "For a citizen accused, an authority of " + nameOf(c.faction) + " enters the plea.";
        }
        String p = norm(plea);
        if (p.isEmpty()) p = "not-guilty";
        if (!p.equals("guilty") && !p.equals("not-guilty") && !p.equals("no-contest"))
            return "Plea must be guilty, not-guilty or no-contest.";
        c.plea = p;
        ledger(c.faction, "PLEA", c.accusedName + " pleads " + p + " on " + LawMath.label(c.offenseId) + " (case " + c.id + ").");
        save();
        return c.accusedName + " pleads " + p + ".";
    }

    /** Republic jury (§J4): a member of the trying faction votes — not the accused, never twice. One juror, one vote. */
    public String castJuryVote(String caseId, Player juror, boolean convict) {
        CaseRec c = data.caseById(caseId);
        if (c == null) return "No such case.";
        // Case-state check (full-audit fix FA-J7): votes land only while the
        // case stands in the GUI's open window — the manager checked
        // government, membership and double-voting but never the state, so
        // the text leg could record a vote on an already-decided case.
        if (!JusticeMath.juryVoteActionable(c.state))
            return "Case " + c.id + " stands " + c.state + " — the jury votes only while the case stands open (§J4).";
        if (!"republic".equals(norm(govOf(c.faction)))) return "Only a Republic empanels a jury.";
        FactionsHook.FactionInfo f = factions.byId(c.faction);
        if (!isMember(f, juror.getUniqueId())) return "Jurors are drawn from " + nameOf(c.faction) + "'s own members.";
        if (c.accusedKey.equals(juror.getUniqueId().toString())) return "The accused does not sit on their own jury.";
        String key = juror.getUniqueId().toString();
        if (c.juryVotes.containsKey(key)) return "You have already voted on case " + c.id + ".";
        c.juryVotes.put(key, convict);
        save();
        return "Vote recorded (" + (convict ? "convict" : "acquit") + ") — " + c.juryVotes.size() + " player vote(s) on case " + c.id + ".";
    }

    /**
     * Resolve a demanded combat (§J4 shape kept for the hub's legacy
     * buttons): with a §J14 BoutRec on the case this routes into the
     * bout machinery (resolveCombatBout); the bare §J4 path below it
     * survives only for a COMBAT_PENDING case with no bout record.
     * BOTH paths are authority-gated here in the manager (re-audit N1:
     * the bare path checked nothing and the text leg called it open —
     * any player could decide a no-bout case by command).
     */
    public String resolveCombat(String caseId, boolean accusedWon, Player reporter) {
        CaseRec c = data.caseById(caseId);
        if (c == null) return "No such case.";
        if (data.boutForCase(c.id) != null)
            return resolveCombatBout(caseId, accusedWon ? "ACCUSED_WIN" : "ACCUSED_LOSS", reporter);
        if (!"COMBAT_PENDING".equals(c.state)) return "Case " + c.id + " has no combat pending.";
        if (!isAuthority(factions.byId(c.faction), reporter.getUniqueId()))
            return "Only an authority of " + nameOf(c.faction) + " records the combat result.";
        if (JusticeMath.trialByCombatAcquits(accusedWon)) {
            c.verdict = "NOT_GUILTY";
            c.state = "ACQUITTED";
            c.decidedBy = reporter.getName();
            c.decidedAtMillis = System.currentTimeMillis();
            OffenseRec o = data.offenseById(c.offenseRecId);
            if (o != null) o.status = "CLOSED";
            releaseLinkedCustody(c, "RELEASED");
            ledger(c.faction, "COMBAT", c.accusedName + " WINS trial by combat — acquitted (case " + c.id + ").");
            annals(c.accusedName + " wins trial by combat in " + nameOf(c.faction) + " and walks free.");
            save();
            return c.accusedName + " wins — acquitted, custody released.";
        }
        c.verdict = "GUILTY";
        c.state = "HUMAN_TRIED";
        c.decidedBy = reporter.getName();
        ledger(c.faction, "COMBAT", c.accusedName + " LOSES trial by combat — verdict GUILTY, sentence stands to be imposed (case " + c.id + ").");
        save();
        return c.accusedName + " loses — verdict GUILTY. The sentence stands to be imposed (no doubling).";
    }

    /**
     * Hold the trial. The judge must be an authority of the case
     * faction. Flavor by government (§J4): Republic = jury math
     * (citizen jurors fill the panel to courts.jury-size, each
     * convicting with probability evidence/100; player juror votes
     * count one-for-one); Warband without a combat demand and all
     * other governments roll {@link JusticeMath#convicted} against
     * the court's lean. A conviction on evidence below the warrant
     * threshold is wrongful on its face (§J4) and flagged for the
     * appeals machinery.
     */
    public String holdTrial(String caseId, Player judge) {
        CaseRec c = data.caseById(caseId);
        if (c == null) return "No such case.";
        if (!isAuthority(factions.byId(c.faction), judge.getUniqueId()))
            return "Only an authority of " + nameOf(c.faction) + " may hold this trial.";
        if ("COMBAT_PENDING".equals(c.state)) return "Trial by combat demanded — the arena decides case " + c.id + ", not the bench.";
        if (data.activeBoutForCase(c.id) != null) return "A trial-by-combat demand is live on case " + c.id + " — the ordeal decides it, or fails back here (§J14).";
        if ("FINAL".equals(c.state) || "ACQUITTED".equals(c.state) || "HUMAN_TRIED".equals(c.state)
                || "MACHINE_SENTENCED".equals(c.state))
            return "Case " + c.id + " has already been tried (" + c.state + ").";
        String gov = govOf(c.faction);
        double ev = evidenceOfCase(c);
        // §J14.7: a court that unlawfully refused the ordeal is held to the
        // machine-trial evidence bar for the case it refused.
        double threshold = c.combatRefusedUnlawfully
                ? JusticeMath.machineConvictionThreshold(gov, cfg("fallback.machine-evidence-margin", 10))
                : JusticeMath.convictionThreshold(gov);
        boolean convicted;
        String how;
        if ("guilty".equals(norm(c.plea))) {
            convicted = true;
            how = "guilty plea";
        } else if ("republic".equals(norm(gov))) {
            int playerFor = 0;
            for (boolean v : c.juryVotes.values()) if (v) playerFor++;
            int playerTotal = c.juryVotes.size();
            int citTotal = Math.max(0, cfgI("courts.jury-size", 7) - playerTotal);
            int citFor = 0;
            for (int i = 0; i < citTotal; i++)
                if (ThreadLocalRandom.current().nextDouble() < ev / 100.0) citFor++;
            convicted = JusticeMath.juryConvicts(citFor, citTotal, playerFor, playerTotal);
            how = "jury " + (citFor + playerFor) + "/" + (citTotal + playerTotal) + " to convict";
        } else {
            convicted = JusticeMath.convicted(gov, ev, c.plea);
            how = norm(gov) + " court, threshold " + threshold;
        }
        c.decidedBy = judge.getName();
        c.decidedAtMillis = System.currentTimeMillis();
        if (!convicted) {
            c.verdict = "NOT_GUILTY";
            c.state = "ACQUITTED";
            OffenseRec o = data.offenseById(c.offenseRecId);
            if (o != null) o.status = "CLOSED";
            releaseLinkedCustody(c, "RELEASED");
            ledger(c.faction, "TRIAL", c.accusedName + " ACQUITTED of " + LawMath.label(c.offenseId)
                    + " — evidence " + ev + " vs threshold " + threshold + " (" + how + ").");
            save();
            return c.accusedName + " ACQUITTED — evidence " + ev + " vs threshold " + threshold + " (" + how + "). Custody released.";
        }
        c.verdict = "GUILTY";
        c.state = "HUMAN_TRIED";
        if (JusticeMath.wrongfulConviction(ev, cfg("evidence.warrant-threshold", 50))) {
            c.wrongful = true;
            c.prosecutorStain = judge.getName() + " (conviction on evidence " + ev + ", below the warrant threshold)";
        }
        ledger(c.faction, "TRIAL", c.accusedName + " CONVICTED of " + LawMath.label(c.offenseId)
                + " — evidence " + ev + " vs threshold " + threshold + " (" + how + ")"
                + (c.wrongful ? " — WRONGFUL on its face (below warrant threshold)" : "") + ". Awaiting sentence.");
        save();
        return c.accusedName + " CONVICTED — evidence " + ev + " vs threshold " + threshold + " (" + how + ")"
                + (c.wrongful ? " — flagged WRONGFUL (evidence below the warrant threshold)" : "")
                + ". Awaiting sentence.";
    }

    // ------------------------------------------------------------------
    // §J5: sentences
    // ------------------------------------------------------------------

    /**
     * Impose a sentence. Gates, in order: the judge's authority; the
     * case must not already be decided (FINAL — a human sentence has
     * landed; {@link FlowMath#caseDecided}, 1.1.7 re-audit NEW-1);
     * the case must stand convicted (HUMAN_TRIED, or a guilty plea);
     * {@link PrisonMath#sentenceAllowed} (a Republic JAIL/LABOR
     * sentence without a linked offense record REFUSES — no record,
     * no sentence); the constitution's imprisonment gate (Anarchist
     * = restitution/fine/exile only); the published band
     * ({@link JusticeMath#sentenceBand}) for fines, with the guilty
     * plea discount applied to the charged amount; EXECUTION only
     * for CAPITAL severity.
     */
    public String sentence(String caseId, Player judge, String kind, double fine, int termDays, int termMinutes) {
        CaseRec c = data.caseById(caseId);
        if (c == null) return "No such case.";
        if (!isAuthority(factions.byId(c.faction), judge.getUniqueId()))
            return "Only an authority of " + nameOf(c.faction) + " may sentence.";
        if (FlowMath.caseDecided(c.state))
            return "Case " + c.id + " is already FINAL — a decided case cannot be sentenced again.";
        String k = up(kind);
        if (!"HUMAN_TRIED".equals(c.state) && !"GUILTY".equals(c.verdict))
            return "Case " + c.id + " does not stand convicted — hold the trial first.";
        String gov = govOf(c.faction);
        boolean hasRecord = c.offenseRecId != null && !c.offenseRecId.isBlank() && data.offenseById(c.offenseRecId) != null;
        if (!PrisonMath.sentenceAllowed(gov, hasRecord, false))
            return "REFUSED: a Republic cannot sentence without a linked offense record (SPEC §J6). No record, no sentence.";
        if ((k.equals("JAIL") || k.equals("LABOR")) && !factions.constitutionImprisonmentAllowed(c.faction))
            return "REFUSED: " + nameOf(c.faction) + "'s constitution allows no imprisonment — restitution, fine or exile only.";
        JusticeMath.Severity sev = severityOf(c.severity);
        double[] band = JusticeMath.sentenceBand(sev);
        if (k.equals("EXECUTION") && sev != JusticeMath.Severity.CAPITAL)
            return "REFUSED: execution is reserved for CAPITAL severity — this case is " + sev + ".";
        double charge = fine;
        if (k.equals("FINE") || k.equals("RESTITUTION")) {
            if (band[1] > 0 && (fine < band[0] || fine > band[1]))
                return "REFUSED: the " + sev + " band for fines is " + band[0] + "–" + band[1] + " — " + fine + " falls outside it.";
            charge = JusticeMath.discountedFine(fine, c.plea, cfg("courts.plea-discount", 0.25));
        }
        // Default terms when the bench names none.
        int useMinutes = termMinutes;
        int useDays = termDays;
        if (k.equals("JAIL") || k.equals("LABOR") || k.equals("PROBATION")) {
            if (useMinutes <= 0 && isPlayerKey(c.accusedKey)) {
                useMinutes = (sev == JusticeMath.Severity.MINOR || sev == JusticeMath.Severity.MODERATE)
                        ? cfgI("sentences.player-term-minor-minutes", 30) : cfgI("sentences.player-term-major-minutes", 120);
            }
            if (sev != JusticeMath.Severity.CAPITAL)
                useMinutes = Math.min(useMinutes, cfgI("sentences.player-term-major-minutes", 120));
            if (useDays <= 0 && !isPlayerKey(c.accusedKey))
                useDays = (int) Math.round((band[2] + band[3]) / 2.0);
        }
        applySentence(c, k, charge, useDays, useMinutes, judge.getName(), false);
        save();
        return "Sentenced: " + c.accusedName + " — " + k
                + (charge > 0 ? ", fine " + charge : "")
                + (useDays > 0 && !isPlayerKey(c.accusedKey) ? ", " + useDays + " day(s)" : "")
                + (useMinutes > 0 && isPlayerKey(c.accusedKey) ? ", " + useMinutes + " minute(s)" : "")
                + ". Case " + c.id + " is FINAL.";
    }

    /**
     * The shared sentence-effects path — human sentences and the
     * §J7 Director's machine sentences both land here, so a machine
     * sentence can never do something a human sentence cannot.
     * Machine sentences leave the case MACHINE_SENTENCED
     * (provisional); human ones close it FINAL.
     */
    private void applySentence(CaseRec c, String kind, double fine, int termDays, int termMinutes,
                               String decidedBy, boolean machine) {
        String k = up(kind);
        c.sentenceKind = k;
        c.fineAmount = fine;
        c.termDays = termDays;
        c.termMinutes = termMinutes;
        c.decidedBy = decidedBy;
        c.decidedAtMillis = System.currentTimeMillis();
        c.state = machine ? "MACHINE_SENTENCED" : "FINAL";
        long now = System.currentTimeMillis();
        switch (k) {
            case "FINE", "RESTITUTION" -> {
                // 1.1.15 route-all-sinks: fines/restitution are ACTUALLY collected
                // (player vault / citizen purse) and routed — RESTITUTION to the
                // victim (accuser) when named, else the jurisdiction treasury;
                // FINE to the jurisdiction treasury. Shortfall stays a debt;
                // failed credits queue loud. No ledger-fiction.
                double paid = 0;
                if (fine > 0 && isPlayerKey(c.accusedKey)) {
                    UUID accused = parseUuid(c.accusedKey);
                    double want = Math.min(fine, Math.max(0, vault.balance(accused)));
                    if (want > 0 && vault.withdraw(accused, want)) paid = want;
                } else if (fine > 0) {
                    UUID cid = citizenUuidOf(c.accusedKey);
                    if (cid != null && npcs.available()) {
                        double want = Math.min(fine, Math.max(0, npcs.citizenPurse(cid)));
                        if (want > 0 && npcs.withdrawCitizenPurse(cid, want)) paid = want;
                    }
                }
                String recipient;
                if (paid > 0 && k.equals("RESTITUTION") && c.accuserKey != null && !c.accuserKey.isBlank()
                        && !c.accuserKey.equals(c.accusedKey)) {
                    if (!creditSubject(c.accuserKey, paid))
                        queuePayout(isPlayerKey(c.accuserKey) ? "PLAYER" : "CITIZEN",
                                String.valueOf(isPlayerKey(c.accuserKey) ? parseUuid(c.accuserKey) : citizenUuidOf(c.accuserKey)),
                                paid, null, "restitution to victim credit failed, case " + c.id);
                    recipient = "victim " + (c.accuserName == null || c.accuserName.isBlank() ? c.accuserKey : c.accuserName);
                } else {
                    if (paid > 0) creditTreasuryOrQueue(c.faction, paid, k.toLowerCase(Locale.ROOT) + " treasury credit failed, case " + c.id);
                    recipient = nameOf(c.faction) + " treasury";
                }
                if (paid < fine) ledger(c.faction, "DEBT", c.accusedName + " owes " + (fine - paid)
                        + " of a " + fine + " " + k.toLowerCase(Locale.ROOT) + " on case " + c.id + " (shortfall recorded as debt).");
                ledger(c.faction, "SENTENCE", c.accusedName + " — " + k + " " + fine + " on case " + c.id
                        + " (" + paid + " collected, paid to " + recipient + ").");
                releaseLinkedCustody(c, "RELEASED");
            }
            case "JAIL", "LABOR" -> applyCustodySentence(c, k, termDays, termMinutes);
            case "PROBATION" -> {
                // The suspended sentence is a JAIL term held over the accused (§J5/J8):
                // probationKind/terms record what executes on violation.
                c.probationKind = "JAIL";
                c.probationTermDays = termDays > 0 ? termDays : (int) Math.round(
                        (JusticeMath.sentenceBand(severityOf(c.severity))[2] + JusticeMath.sentenceBand(severityOf(c.severity))[3]) / 2.0);
                c.probationTermMinutes = termMinutes > 0 ? termMinutes : cfgI("sentences.player-term-major-minutes", 120);
                c.probationUntilDay = today() + 30;
                ledger(c.faction, "SENTENCE", c.accusedName + " — PROBATION on case " + c.id
                        + ": a suspended JAIL term (" + c.probationTermDays + "d / " + c.probationTermMinutes
                        + "m) executes on any new offense before day " + c.probationUntilDay + ".");
                releaseLinkedCustody(c, "RELEASED");
            }
            case "LIFE" -> {
                // §J14.6 (R43): the commuted death sentence — imprisonment without a
                // release date. termEndDay -1 / releaseAtMillis 0 read as "no release"
                // in every release path; parole/pardon machinery (§J6/J8) still applies.
                CustodyRec cu = applyCustodySentence(c, "JAIL", termDays, termMinutes);
                if (cu != null) { cu.termEndDay = -1; cu.releaseAtMillis = 0; }
                ledger(c.faction, "SENTENCE", c.accusedName + " — LIFE IMPRISONMENT on case " + c.id
                        + " (no release date; clemency machinery reads it as a life sentence from today).");
            }
            case "EXILE" -> {
                ledger(c.faction, "SENTENCE", c.accusedName + " — EXILE on case " + c.id
                        + ". (Banishment is enforced through Factions' claims; Justice records the sentence of record.)");
                releaseLinkedCustody(c, "RELEASED");
            }
            case "OUTLAWRY" -> {
                ledger(c.faction, "SENTENCE", c.accusedName + " — OUTLAWRY on case " + c.id + " (existing outlaw system carries enforcement).");
                releaseLinkedCustody(c, "RELEASED");
            }
            case "EXECUTION" -> {
                CustodyRec cu = custodyForCase(c.id);
                if (cu != null) {
                    cu.status = "EXECUTED";
                }
                // For a citizen accused the custody record IS the sentence of record — NPCs owns
                // the citizen entity and Justice never tries to kill it directly.
                deathLedger(c.faction, c.accusedName, "EXECUTION");
                ledger(c.faction, "SENTENCE", c.accusedName + " — EXECUTION on case " + c.id + ".");
                annals(c.accusedName + " is executed by sentence of " + nameOf(c.faction) + " (" + LawMath.label(c.offenseId) + ").");
            }
            default -> ledger(c.faction, "SENTENCE", c.accusedName + " — " + k + " on case " + c.id + ".");
        }
        if (severityOf(c.severity) == JusticeMath.Severity.SERIOUS || severityOf(c.severity) == JusticeMath.Severity.CAPITAL)
            annals(nameOf(c.faction) + " convicts " + c.accusedName + " of " + LawMath.label(c.offenseId)
                    + " (" + c.severity + ") — sentence: " + k + (machine ? " [MACHINE-SENTENCED by the Director]" : "") + ".");
    }

    /** Create or update the custody that serves a JAIL/LABOR (or executed probation) term. */
    private CustodyRec applyCustodySentence(CaseRec c, String kind, int termDays, int termMinutes) {
        CustodyRec cu = custodyForCase(c.id);
        long now = System.currentTimeMillis();
        if (cu == null || !"HELD".equals(cu.status)) {
            cu = new CustodyRec("CU-" + (++data.custodySeq), c.accusedKey, c.accusedName,
                    isPlayerKey(c.accusedKey), c.faction,
                    LawMath.statusOffense(c.offenseId) ? "POLITICAL" : "CRIME", today(), now);
            cu.caseId = c.id;
            cu.goodBehavior = true;
            UUID accusedUuid = parseUuid(c.accusedKey);
            if (accusedUuid != null) {
                FactionsHook.FactionInfo home = factions.factionOf(accusedUuid);
                if (home != null) cu.originFaction = home.id().toString();
            }
            data.custody.add(cu);
        }
        cu.labor = "LABOR".equals(up(kind));
        if (cu.playerSubject) {
            int minutes = termMinutes > 0 ? termMinutes : cfgI("sentences.player-term-major-minutes", 120);
            cu.releaseAtMillis = PrisonMath.playerReleaseAt(now, minutes);
            cu.termEndDay = -1;
        } else {
            int days = termDays > 0 ? termDays : 2;
            long served = Math.max(0, today() - cu.capturedDay);
            double remaining = PrisonMath.termRemaining(days, served, true, 0.25);
            cu.termEndDay = today() + (long) Math.ceil(remaining);
            cu.releaseAtMillis = 0;
        }
        ledger(c.faction, "SENTENCE", c.accusedName + " — " + up(kind) + " term on case " + c.id
                + (cu.playerSubject ? ", release at millis " + cu.releaseAtMillis : ", term ends day " + cu.termEndDay)
                + " (custody " + cu.id + ").");
        return cu;
    }

    // ------------------------------------------------------------------
    // §J7 safeguard 5: review of machine sentences
    // ------------------------------------------------------------------

    /**
     * Surface provisional machine sentences the moment a sentencing
     * authority is present (§J7): every MACHINE_SENTENCED case in a
     * faction where p holds authority flips to UNDER_REVIEW and a
     * notification line is returned (also called at join).
     */
    public List<String> surfaceReviews(Player p) {
        List<String> lines = new ArrayList<>();
        for (CaseRec c : data.cases) {
            if (!"MACHINE_SENTENCED".equals(c.state)) continue;
            if (!isAuthority(factions.byId(c.faction), p.getUniqueId())) continue;
            c.state = "UNDER_REVIEW";
            lines.add("Case " + c.id + " (" + c.accusedName + ", " + LawMath.label(c.offenseId)
                    + ") was MACHINE-SENTENCED by the Director [" + c.fallbackBranch + "] and awaits your review: uphold, reduce or void.");
        }
        if (!lines.isEmpty()) save();
        return lines;
    }

    /**
     * Human review of a machine (or under-review) sentence (§J7):
     * UPHOLD closes it FINAL; REDUCE halves what remains (fine
     * partially refunded); VOID runs the §J4 wrongful-conviction
     * machinery — custody released, fine refunded in full, and
     * term-served-scaled compensation from the treasury, with the
     * prosecutor's record stained.
     */
    public String reviewCase(String caseId, Player reviewer, String action) {
        CaseRec c = data.caseById(caseId);
        if (c == null) return "No such case.";
        if (!isAuthority(factions.byId(c.faction), reviewer.getUniqueId()))
            return "Only an authority of " + nameOf(c.faction) + " may review case " + c.id + ".";
        if (!factions.constitutionCourtReviewPower(c.faction))
            return nameOf(c.faction) + "'s constitution grants no court review power.";
        if (!"MACHINE_SENTENCED".equals(c.state) && !"UNDER_REVIEW".equals(c.state))
            return "Case " + c.id + " is not awaiting review (" + c.state + ").";
        String act = up(action);
        double factor = cfg("sentences.review-reduction-factor", 0.5);
        long now = System.currentTimeMillis();
        switch (act) {
            case "UPHOLD" -> {
                c.state = "FINAL";
                ledger(c.faction, "REVIEW", "Case " + c.id + " machine sentence UPHELD by " + reviewer.getName() + ".");
                save();
                return "Case " + c.id + " upheld — the Director's sentence stands, FINAL.";
            }
            case "REDUCE" -> {
                CustodyRec cu = custodyForCase(c.id);
                if (cu != null && "HELD".equals(cu.status)) {
                    if (cu.playerSubject && cu.releaseAtMillis > now)
                        cu.releaseAtMillis = now + (long) ((cu.releaseAtMillis - now) * factor);
                    else if (!cu.playerSubject && cu.termEndDay > today())
                        cu.termEndDay = today() + (long) Math.ceil((cu.termEndDay - today()) * factor);
                }
                double refund = 0;
                if (c.fineAmount > 0 && isPlayerKey(c.accusedKey)) {
                    refund = Math.round(c.fineAmount * factor * 100.0) / 100.0;
                    payFromTreasury(c.faction, parseUuid(c.accusedKey), refund);
                    c.fineAmount -= refund;
                }
                c.state = "FINAL";
                ledger(c.faction, "REVIEW", "Case " + c.id + " machine sentence REDUCED by " + reviewer.getName()
                        + " (remaining term halved" + (refund > 0 ? ", fine refund " + refund : "") + ").");
                save();
                return "Case " + c.id + " reduced — remaining sentence halved" + (refund > 0 ? ", " + refund + " refunded" : "") + ". FINAL.";
            }
            case "VOID" -> {
                CustodyRec cu = custodyForCase(c.id);
                double servedDays;
                if (cu != null && cu.playerSubject) {
                    long servedMillis = Math.max(0, now - Math.max(c.decidedAtMillis, cu.capturedAtMillis));
                    servedDays = servedMillis / 86_400_000.0;
                    cu.status = "RELEASED";
                } else if (cu != null) {
                    servedDays = Math.max(0, today() - cu.capturedDay);
                    cu.status = "RELEASED";
                } else {
                    servedDays = Math.max(0, (now - c.decidedAtMillis) / 86_400_000.0);
                }
                double refunded = 0;
                if (isPlayerKey(c.accusedKey)) {
                    UUID accused = parseUuid(c.accusedKey);
                    if (c.fineAmount > 0) refunded = payFromTreasury(c.faction, accused, c.fineAmount);
                    double comp = Math.round(servedDays * cfg("sentences.wrongful-compensation-per-day", 50) * 100.0) / 100.0;
                    if (comp > 0) payFromTreasury(c.faction, accused, comp);
                    ledger(c.faction, "REVIEW", "Case " + c.id + " VOIDED by " + reviewer.getName()
                            + " — wrongful conviction: fine refunded " + refunded + ", compensation " + comp
                            + " for " + servedDays + " day(s) served.");
                    c.fineAmount = 0;
                } else {
                    ledger(c.faction, "REVIEW", "Case " + c.id + " VOIDED by " + reviewer.getName()
                            + " — wrongful conviction (citizen): custody released, compensation ledgered for " + servedDays + " day(s).");
                }
                c.wrongful = true;
                c.prosecutorStain = c.machineSentenced
                        ? "DIRECTOR (machine sentence voided on review)"
                        : (c.decidedBy == null || c.decidedBy.isBlank() ? "prosecutor" : c.decidedBy) + " (sentence voided on review)";
                c.state = "FINAL";
                annals("The conviction of " + c.accusedName + " in " + nameOf(c.faction) + " is VOIDED on review — a wrongful conviction, compensated.");
                save();
                return "Case " + c.id + " VOIDED — wrongful conviction. Custody released, fine refunded, compensation paid. The prosecutor's record is stained.";
            }
            default -> {
                return "Review action must be UPHOLD, REDUCE or VOID.";
            }
        }
    }

    // ------------------------------------------------------------------
    // §J14: trial by combat (Tyler, 2026-11-27 — rulings R42–R47)
    //
    // The verdict by combat REPLACES the evidence verdict. The whole
    // chapter runs on BoutRec + CombatMath: the government matrix,
    // the informed wager (the sentence is SEALED before the demand
    // confirms), recorded per-bout consent (capital-aware for death
    // bouts, R44), champions incl. one-side mercenaries (R46), the
    // refusal law, and the §J14.9 Director NEVER list — the Director
    // may SCHEDULE a citizen-demanded bout in the daily cycle and
    // nothing more; judging precedence is human -> NPC judge ->
    // Director fallback (R45), and an NPC judge's verdict carries no
    // MACHINE-SENTENCED flag because a citizen judge is a person.
    // ------------------------------------------------------------------

    private List<String> honorClasses() { return plugin.getConfig().getStringList("trial-by-combat.honor-offenses"); }

    private java.util.Set<String> kinPairs() { return new java.util.HashSet<>(plugin.getConfig().getStringList("trial-by-combat.kin-pairs")); }

    private long answerWindowMillis() { return cfgI("trial-by-combat.answer-window-hours", 24) * 3_600_000L; }

    /** §J14.1 faith overlay: the trying faction's STATE faith forbids the ordeal (tenets read at build). */
    public boolean faithForbidsCombat(UUID factionId) {
        if (factionId == null || !faith.available()) return false;
        String religion = faith.stateFaithOf(factionId);
        if (religion == null || religion.isBlank()) return false;
        List<String> tenets = new ArrayList<>(faith.tenetsOf(religion));
        tenets.addAll(plugin.getConfig().getStringList("trial-by-combat.faith-tenets." + religion));
        return CombatMath.faithForbidsCombat(tenets,
                plugin.getConfig().getStringList("trial-by-combat.faith-forbidding-tenets"),
                plugin.getConfig().getStringList("trial-by-combat.faith-never-forbids-tenets"));
    }

    /** The article state in force for a faction's NEXT case (§J14.1). */
    public String combatArticleStateOf(UUID factionId) {
        LawCodeRec code = lawCodeOf(factionId);
        return CombatMath.effectiveArticleState(govOf(factionId), code == null ? "" : code.combatArticleState);
    }

    /** The article state as it stood when THIS case was docketed — no retroactivity (§J14.1). */
    private String combatArticleStateForCase(CaseRec c) {
        LawCodeRec code = lawCodeOf(c.faction);
        if (code == null) return CombatMath.effectiveArticleState(govOf(c.faction), "");
        if (code.combatEnactedAtMillis > c.docketedAtMillis && code.combatPrevSet)
            return CombatMath.effectiveArticleState(govOf(c.faction), code.combatPrevArticleState);
        return CombatMath.effectiveArticleState(govOf(c.faction), code.combatArticleState);
    }

    /** Why a demand fails the §J14.2/J14.3 gate in THIS case — explained, like every constitutional greying. */
    private String combatIneligibleReason(CaseRec c, String gov, boolean faithForbids) {
        String g = norm(gov);
        if (g.equals("technocracy"))
            return "Technocracy gets NO duels at all (R47) — verdict by evidence and expertise is the regime's identity; the ordeal is a category error.";
        if (g.equals("republic"))
            return "A Republic's jury trial is an ETERNITY CLAUSE — a combat verdict can never replace a jury's (R42). Only the civil limb exists: /justice combat civil <player>.";
        if (faithForbids)
            return "The state faith of " + nameOf(c.faction) + " forbids the ordeal (§J14.1) — no demand lies while that doctrine holds the article greyed.";
        if (severityOf(c.severity) == JusticeMath.Severity.MINOR)
            return "MINOR cases are never worth blood (§J14.3) — a demand on a minor case is refused as ineligible, lawfully, at no cost.";
        if (combatArticleStateForCase(c).equals("DISABLED"))
            return nameOf(c.faction) + "'s law code has the trial-by-combat article DISABLED (§J14.1) — refusal by law is never an unlawful refusal.";
        return "Under a RESTRICTED article, SERIOUS/CAPITAL demands need the article fully ENABLED (§J14.2/J14.3) — "
                + nameOf(c.faction) + "'s article is RESTRICTED (MODERATE demands still lie).";
    }

    /** The sealed sentence (§J14.3): what the evidence track would impose on conviction, recorded BEFORE the demand confirms. */
    private record Seal(String kind, double fine, int days, int minutes, boolean death) {}

    private Seal sealFor(CaseRec c) {
        JusticeMath.Severity sev = severityOf(c.severity);
        double[] band = JusticeMath.sentenceBand(sev);
        double fine = (band[0] + band[1]) / 2.0;
        int days = (int) Math.round((band[2] + band[3]) / 2.0);
        int minutes = (sev == JusticeMath.Severity.MINOR || sev == JusticeMath.Severity.MODERATE)
                ? cfgI("sentences.player-term-minor-minutes", 30) : cfgI("sentences.player-term-major-minutes", 120);
        return switch (sev) {
            case CAPITAL -> new Seal("EXECUTION", 0, days, minutes, true);
            case MINOR -> new Seal("FINE", fine, 0, 0, false);
            default -> new Seal("JAIL", 0, days, minutes, false);
        };
    }

    private String sealedText(BoutRec b) {
        if (b.sealedDeath) return "EXECUTION — death";
        if ("FINE".equals(b.sealedKind)) return "FINE " + Math.round(b.sealedFine);
        if ("LIFE".equals(b.sealedKind)) return "LIFE IMPRISONMENT";
        return b.sealedKind + (b.sealedTermDays > 0 ? " " + b.sealedTermDays + "d" : "")
                + (b.sealedTermMinutes > 0 ? " " + b.sealedTermMinutes + "m" : "");
    }

    private double bondAmount(CaseRec c) {
        return severityOf(c.severity) == JusticeMath.Severity.CAPITAL
                ? cfg("trial-by-combat.oligarchy-bond-capital", 1500) : cfg("trial-by-combat.oligarchy-bond-serious", 500);
    }

    private String fighterKey(BoutRec b, boolean accusedSide) {
        if (accusedSide) return !b.accusedChampionKey.isBlank() ? b.accusedChampionKey : b.accusedKey;
        return !b.courtChampionKey.isBlank() ? b.courtChampionKey : b.accuserKey;
    }

    private String fighterName(BoutRec b, boolean accusedSide) {
        String key = fighterKey(b, accusedSide);
        if (key.isBlank()) return "(no fighter fielded)";
        if (accusedSide) return !b.accusedChampionKey.isBlank() ? b.accusedChampionName : b.accusedName;
        return !b.courtChampionKey.isBlank() ? b.courtChampionName : b.accuserName;
    }

    private ChampionRec championRecord(UUID factionId, String key, String name) {
        ChampionRec r = data.championOf(factionId, key);
        if (r != null) { if (name != null && !name.isBlank()) r.subjectName = name; return r; }
        r = new ChampionRec("CH-" + (++data.championSeq), factionId, key,
                name == null || name.isBlank() ? key : name, isPlayerKey(key) ? "PLAYER" : "CITIZEN");
        data.champions.add(r);
        return r;
    }

    /** A citizen consents or refuses by disposition and faith (§J14.4): a forbidding faith refuses; kin never fight kin. */
    private boolean citizenConsents(BoutRec b, String citizenKey, String opponentKey) {
        if (faithForbidsCombat(b.faction)) return false;
        return CombatMath.kinPairingOk(citizenKey, opponentKey, kinPairs());
    }

    /** Is this side fielded with consent that covers THIS bout (CombatMath.consentCovers reads the records)? */
    private boolean sideReady(BoutRec b, boolean accusedSide) {
        if (accusedSide) {
            if (!CombatMath.consentCovers(b.accusedConsentBoutId, b.id, b.accusedConsentCapitalAware, false, b.capitalBout))
                return false; // the principal's own wager consent
            if (b.accusedChampionKey.isBlank()) return true;
            return CombatMath.consentCovers(b.accusedChampConsentBoutId, b.id, b.accusedChampConsentCapitalAware, false, b.capitalBout);
        }
        if (!b.courtChampionKey.isBlank()) {
            ChampionRec ch = data.championOf(b.faction, b.courtChampionKey);
            boolean standing = ch != null && ch.standing && ch.standingConsent;
            return CombatMath.consentCovers(b.courtChampConsentBoutId, b.id, b.courtChampConsentCapitalAware, standing, b.capitalBout);
        }
        if (!b.accuserKey.isBlank())
            return CombatMath.consentCovers(b.accuserConsentBoutId, b.id, b.accuserConsentCapitalAware, false, b.capitalBout);
        return false;
    }

    private void returnCaseToEvidence(CaseRec c) {
        if (c == null) return;
        c.state = isPlayerKey(c.accusedKey) && anyAuthority(factions.byId(c.faction)) ? "AWAITING_HUMAN" : "OPEN";
    }

    // ---------------------------------------------------------- the demand (§J14.3)

    /** The accused's demand — the primary right, and its logic is a wager. Routes the §J4 Warband right too. */
    /**
     * Trial by combat (§J4, generalized by §J14): the accused — and
     * only the accused — may demand it. The §J4 Warband right is the
     * EMBRACED row of the §J14.2 matrix; the demand routes through
     * the full machinery — sealed sentence, informed wager,
     * champions, consent. (The pre-§J14 one-line demandCombat
     * shortcut was removed in 1.1.9: zero callers workspace-wide.)
     */
    public String lodgeCombatDemand(String caseId, Player demander) { return lodgeDemand(caseId, demander, false); }

    /** The accuser's demand — honor classes only, Theocracy/Fascist/Junta/Warband only (§J14.3). */
    public String lodgeAccuserCombatDemand(String caseId, Player demander) { return lodgeDemand(caseId, demander, true); }

    private String lodgeDemand(String caseId, Player demander, boolean accuserDemand) {
        CaseRec c = data.caseById(caseId);
        if (c == null) return "No such case.";
        String key = demander.getUniqueId().toString();
        if (!accuserDemand && !c.accusedKey.equals(key)) return "Only the accused may demand trial by combat — the demand is the defendant's wager (§J14.3).";
        if (accuserDemand && c.accusedKey.equals(key)) return "The accused demands for themselves — /justice combat demand " + c.id + ".";
        if (!c.verdict.isBlank() || "FINAL".equals(c.state) || "ACQUITTED".equals(c.state) || "HUMAN_TRIED".equals(c.state)
                || "MACHINE_SENTENCED".equals(c.state) || "UNDER_REVIEW".equals(c.state) || "DISMISSED".equals(c.state))
            return "Case " + c.id + " already carries a verdict — a decided case is §J8's (appeals/pardons), not this chapter's.";
        if (!CombatMath.demandTimely(c.state))
            return "A demand is timely at docketing or at the hearing, before the evidence verdict (§J14.3). Case " + c.id + " is " + c.state + ".";
        if (data.boutForCase(c.id) != null)
            return "One demand per case, ever (§J14.3) — case " + c.id + " already carries bout " + data.boutForCase(c.id).id + ".";
        String gov = govOf(c.faction);
        long now = System.currentTimeMillis();
        if (accuserDemand) {
            if (!isMember(factions.byId(c.faction), demander.getUniqueId()))
                return "An accuser's demand comes from the wronged side within " + nameOf(c.faction) + " — you are not of the trying faction.";
            if (!CombatMath.accuserDemandAllowed(gov, c.offenseId, honorClasses()))
                return "Accusers may demand only in HONOR classes (config: assault, oath-breaking) and only in Theocracy / Fascist / Junta / Warband codes (§J14.3). "
                        + LawMath.label(c.offenseId) + " under " + gov + " is not one.";
        } else {
            long lastLoss = data.combatLossAt.getOrDefault(c.accusedKey, 0L);
            if (!CombatMath.demandCooldownOk(lastLoss, now, cfgI("trial-by-combat.demand-cooldown-days", 7)))
                return c.accusedName + " lost a bout too recently — the personal cooldown (§J14.8, "
                        + cfgI("trial-by-combat.demand-cooldown-days", 7) + " days) still runs. Winning carries no cooldown; losing does.";
        }
        Seal seal = sealFor(c);
        boolean faithForbids = faithForbidsCombat(c.faction);
        if (!CombatMath.trialByCombatAllowed(gov, combatArticleStateForCase(c), severityOf(c.severity), faithForbids))
            return combatIneligibleReason(c, gov, faithForbids);
        if (!CombatMath.seditionDemandAllowed(c.offenseId, seal.death()))
            return "A sedition demand lies ONLY against a death sentence (R43) — this case's sealed sentence is "
                    + seal.kind() + ", so no ordeal lies. Against death, winning would commute to LIFE IMPRISONMENT, never acquittal.";

        BoutRec b = new BoutRec("B-" + (++data.boutSeq), c.id, c.faction, "CRIMINAL", now);
        b.offenseId = c.offenseId;
        b.severity = c.severity;
        b.accusedKey = c.accusedKey;
        b.accusedName = c.accusedName;
        b.sealedKind = seal.kind();
        b.sealedFine = seal.fine();
        b.sealedTermDays = seal.days();
        b.sealedTermMinutes = seal.minutes();
        b.sealedDeath = seal.death();
        b.evidenceShown = evidenceOfCase(c);
        b.capitalBout = CombatMath.deathBout(severityOf(c.severity), cfgB("trial-by-combat.capital-death-bouts", true));
        b.answerByMillis = now + answerWindowMillis();
        b.demandOrigin = "HUMAN";
        c.combatDemanded = true;
        if (accuserDemand) {
            b.demandedBy = "ACCUSER";
            b.accuserKey = key;
            b.accuserName = demander.getName();
            c.accuserKey = key;
            c.accuserName = demander.getName();
            // The accuser fights personally (honor classes, §J14.4) and consents by demanding.
            b.courtChampionKey = key;
            b.courtChampionName = demander.getName();
            b.courtChampionKind = "SELF";
            b.accuserConsentBoutId = b.id;
            b.transition("AWAITING_COURT");
            c.state = "COMBAT_PENDING";
            data.bouts.add(b);
            ledger(c.faction, "COMBAT", demander.getName() + " (accuser) demands TRIAL BY COMBAT on " + LawMath.label(c.offenseId)
                    + " (case " + c.id + ", honor class). If the accused's side wins, the case dies and the accuser takes a false-accusation record.");
            annals(demander.getName() + " demands trial by combat against " + c.accusedName + " in " + nameOf(c.faction) + " — an honor demand.");
            save();
            return "Honor demand lodged (bout " + b.id + "). You fight personally for the court. " + c.accusedName
                    + " may name a champion; if their side wins, the case dies and YOU take the false-accusation record (§J14.3).";
        }
        data.bouts.add(b);
        ledger(c.faction, "COMBAT", c.accusedName + " demands TRIAL BY COMBAT on " + LawMath.label(c.offenseId)
                + " (case " + c.id + ", bout " + b.id + ") — sealed sentence recorded: " + sealedText(b) + ".");
        save();
        // THE INFORMED WAGER (§J14.3): the accused confirms with open eyes or not at all.
        return "THE INFORMED WAGER — bout " + b.id + " on case " + c.id + ": charge " + LawMath.label(c.offenseId)
                + " (" + c.severity + "), evidence against you " + b.evidenceShown
                + ". The sentence the evidence track would impose on conviction is SEALED: " + sealedText(b) + "."
                + (b.capitalBout ? " THIS IS A CAPITAL BOUT — fought TO THE DEATH (§J14.10, R44). Citizens can die in it." : "")
                + (CombatMath.stateSecurityCapital(c.offenseId, b.sealedDeath)
                        ? " State-security terms (R43): WINNING commutes death to LIFE IMPRISONMENT — it does not acquit." : "")
                + " Confirm with /justice combat confirm " + c.id + " — an unconfirmed demand lapses and wagers nothing.";
    }

    /**
     * "" when the accused may lodge a demand on this case right now,
     * else the explained block — the §J2 greying pattern for the GUI's
     * Demand button (the same gates lodgeDemand enforces).
     */
    public String combatDemandBlock(CaseRec c) {
        if (c == null) return "No such case.";
        if (!c.verdict.isBlank() || "FINAL".equals(c.state) || "ACQUITTED".equals(c.state) || "HUMAN_TRIED".equals(c.state)
                || "MACHINE_SENTENCED".equals(c.state) || "UNDER_REVIEW".equals(c.state) || "DISMISSED".equals(c.state))
            return "Already decided — §J8 appeals/pardons, not this chapter.";
        if (!CombatMath.demandTimely(c.state)) return "The verdict window has passed (§J14.3).";
        if (data.boutForCase(c.id) != null) return "One demand per case, ever (§J14.3) — bout " + data.boutForCase(c.id).id + " stands.";
        long lastLoss = data.combatLossAt.getOrDefault(c.accusedKey, 0L);
        if (!CombatMath.demandCooldownOk(lastLoss, System.currentTimeMillis(), cfgI("trial-by-combat.demand-cooldown-days", 7)))
            return "Personal cooldown after a lost bout (§J14.8).";
        String gov = govOf(c.faction);
        boolean faithForbids = faithForbidsCombat(c.faction);
        if (!CombatMath.trialByCombatAllowed(gov, combatArticleStateForCase(c), severityOf(c.severity), faithForbids))
            return combatIneligibleReason(c, gov, faithForbids);
        if (!CombatMath.seditionDemandAllowed(c.offenseId, sealFor(c).death()))
            return "A sedition demand lies only against a death sentence (R43).";
        return "";
    }

    /** Confirm the wager: the accused's own consent is recorded here — capital-aware when the bout is to the death. */
    public String confirmCombatDemand(String caseId, Player accused) {
        CaseRec c = data.caseById(caseId);
        if (c == null) return "No such case.";
        BoutRec b = data.boutForCase(c.id);
        if (b == null || !"DEMANDED".equals(b.state) || !"ACCUSED".equals(b.demandedBy))
            return "No unconfirmed accused demand stands on case " + c.id + ".";
        if (!c.accusedKey.equals(accused.getUniqueId().toString())) return "Only the accused confirms their own wager.";
        b.accusedConsentBoutId = b.id;
        b.accusedConsentCapitalAware = b.capitalBout; // the wager panel stated the death terms; confirming IS the capital-aware act
        b.transition("AWAITING_COURT");
        c.state = "COMBAT_PENDING";
        ChampionRec sc = data.standingChampion(c.faction);
        String courtLine = "The court must field its side within " + cfgI("trial-by-combat.answer-window-hours", 24) + "h or the demand is UNANSWERED.";
        if (sc != null && b.courtChampionKey.isBlank()) {
            b.courtChampionKey = sc.subjectKey;
            b.courtChampionName = sc.subjectName;
            b.courtChampionKind = sc.kind;
            courtLine = "The court's standing champion is " + sc.subjectName
                    + (b.capitalBout ? " — a death bout still needs their FRESH capital-aware consent (R44)." : " (standing consent covers this bout).");
        }
        ledger(c.faction, "COMBAT", c.accusedName + " CONFIRMS the wager (bout " + b.id + ") — consent recorded"
                + (b.capitalBout ? ", capital-aware" : "") + ". " + courtLine);
        save();
        return "Wager confirmed — bout " + b.id + " awaits the court. " + courtLine
                + " Name a champion with /justice combat champion " + c.id + " <name>, or fight personally.";
    }

    // ---------------------------------------------------------- champions & consent (§J14.4)

    /**
     * Name a champion. spec forms: self · an online player's name ·
     * npc:<citizen id> · merc:<band>:<name>. The actor's side is
     * theirs: the accused names for the accused's side; an authority
     * (or the demanding accuser) names for the court's side. A named
     * PLAYER must consent themselves (/justice combat consent) —
     * nobody is fielded without recorded consent to THIS bout.
     */
    public String nominateCombatChampion(String caseId, Player actor, String spec) {
        BoutRec b = data.boutForCase(caseId);
        if (b == null) b = data.boutById(caseId);
        if (b == null) return "No bout on " + caseId + ".";
        if ("CIVIL".equals(b.kind)) return "Civil parties fight PERSONALLY — no champions (§J14.2, R42).";
        if (!"AWAITING_COURT".equals(b.state)) return "Champions are named while the court answers the demand — bout " + b.id + " is " + b.state + ".";
        CaseRec c = data.caseById(b.caseId);
        String actorKey = actor.getUniqueId().toString();
        boolean accusedSide;
        if (actorKey.equals(b.accusedKey)) accusedSide = true;
        else if (actorKey.equals(b.accuserKey) || (c != null && isAuthority(factions.byId(c.faction), actor.getUniqueId()))) accusedSide = false;
        else return "You hold no side in bout " + b.id + " — the accused names theirs, the court's authority names the court's.";
        String s = spec == null ? "" : spec.trim();
        String low = norm(s);
        String key, name, kind;
        boolean consentNow = false;
        if (low.equals("self")) {
            key = actorKey; name = actor.getName();
            kind = (accusedSide && actorKey.equals(b.accusedKey)) || (!accusedSide && actorKey.equals(b.accuserKey)) ? "SELF" : "PLAYER";
            consentNow = true;
        } else if (low.startsWith("merc:")) {
            String rest = s.substring(5);
            String[] parts = rest.split(":", 2);
            String band = parts[0].trim();
            name = parts.length > 1 && !parts[1].isBlank() ? parts[1].trim() : band + " champion";
            key = "merc:" + band + ":" + name;
            kind = "MERCENARY";
            String otherBand = accusedSide ? b.courtChampionBand : b.accusedChampionBand;
            if (!otherBand.isBlank() && !CombatMath.mercenaryOneSideOk(band,
                    accusedSide ? band : otherBand, accusedSide ? otherBand : band))
                return "The band " + band + " already stands on the other side — a band's blade serves ONE side only (R46).";
            consentNow = true; // the champion contract IS the recorded consent (§J14.4, QJ9)
            if (accusedSide) b.accusedChampionBand = band; else b.courtChampionBand = band;
        } else if (low.startsWith("npc:")) {
            String npcId = s.substring(4).trim();
            key = "npc:" + npcId;
            String cn = npcs.available() ? npcs.citizenName(npcId) : null;
            name = cn == null || cn.isBlank() ? npcId : cn;
            kind = "CITIZEN";
            String opponent = fighterKey(b, !accusedSide);
            if (!citizenConsents(b, key, opponent))
                return name + " will NOT consent — a citizen of a forbidding faith refuses the ordeal, and kin never fight kin (§J14.4). The refusal is theirs and final.";
            consentNow = true; // disposition consent, evaluated and recorded
        } else {
            Player t = Bukkit.getPlayerExact(s);
            if (t == null) return "No fighter named '" + spec + "' — an online player, self, npc:<citizen id>, or merc:<band>:<name>.";
            key = t.getUniqueId().toString(); name = t.getName();
            kind = key.equals(accusedSide ? b.accusedKey : b.accuserKey) ? "SELF" : "PLAYER";
            consentNow = key.equals(actorKey);
        }
        String opponent = fighterKey(b, !accusedSide);
        if (!opponent.isBlank() && !CombatMath.kinPairingOk(key, opponent, kinPairs()))
            return "Kin never fight kin (§J14.4) — the referee's pairing check refuses " + name + " against " + fighterName(b, !accusedSide) + ".";
        if ("SELF".equals(kind)) {
            if (accusedSide) { b.accusedChampionKey = ""; b.accusedChampionName = ""; b.accusedChampionKind = "SELF"; }
            else { b.courtChampionKey = b.accuserKey; b.courtChampionName = b.accuserName; b.courtChampionKind = "SELF"; }
            ledger(b.faction, "COMBAT", (accusedSide ? b.accusedName : "The court's side") + " fights PERSONALLY in bout " + b.id + ".");
            save();
            return "Fighting personally — no champion. Consent is the principal's own, already recorded.";
        }
        if (accusedSide) {
            b.accusedChampionKey = key; b.accusedChampionName = name; b.accusedChampionKind = kind;
            if (consentNow) { b.accusedChampConsentBoutId = b.id; b.accusedChampConsentCapitalAware = b.capitalBout; }
            else { b.accusedChampConsentBoutId = ""; b.accusedChampConsentCapitalAware = false; }
        } else {
            b.courtChampionKey = key; b.courtChampionName = name; b.courtChampionKind = kind;
            if (consentNow) { b.courtChampConsentBoutId = b.id; b.courtChampConsentCapitalAware = b.capitalBout; }
            else { b.courtChampConsentBoutId = ""; b.courtChampConsentCapitalAware = false; }
        }
        championRecord(b.faction, key, name);
        ledger(b.faction, "COMBAT", name + " is named champion for the " + (accusedSide ? "accused's" : "court's")
                + " side in bout " + b.id + " (" + kind + ")" + (consentNow ? " — consent recorded." : " — consent PENDING (theirs to give)."));
        save();
        return name + " named champion (" + kind + ") for the " + (accusedSide ? "accused's" : "court's") + " side in bout " + b.id + "."
                + (consentNow ? " Consent recorded" + (b.capitalBout ? " — capital-aware: this bout is TO THE DEATH." : ".")
                        : " They must consent themselves: /justice combat consent " + b.caseId
                        + (b.capitalBout ? " — and the consent must be capital-aware: this bout is TO THE DEATH (R44)." : "."));
    }

    /**
     * Record a fighter's consent to a bout: a named champion's own
     * act, a civil party's consent (which completes the R42 limb), or
     * an Anarchist accuser's consent. Capital bouts record the
     * consent as capital-aware — the consent surface states the
     * death terms, so consenting IS the informed act (R44).
     */
    public String consentToCombat(String idArg, Player player) {
        BoutRec b = data.boutForCase(idArg);
        if (b == null) b = data.boutById(idArg);
        if (b == null) return "No bout on " + idArg + ".";
        if (b.isTerminal()) return "Bout " + b.id + " is over (" + b.state + ").";
        String key = player.getUniqueId().toString();
        boolean done = false;
        String role = "";
        if (key.equals(b.accusedChampionKey) && b.accusedChampConsentBoutId.isBlank()) {
            b.accusedChampConsentBoutId = b.id; b.accusedChampConsentCapitalAware = b.capitalBout; done = true; role = "champion for the accused";
        } else if (key.equals(b.courtChampionKey) && !key.equals(b.accuserKey) && b.courtChampConsentBoutId.isBlank()) {
            b.courtChampConsentBoutId = b.id; b.courtChampConsentCapitalAware = b.capitalBout; done = true; role = "champion for the court";
        } else if (key.equals(b.accuserKey) && b.accuserConsentBoutId.isBlank()) {
            b.accuserConsentBoutId = b.id; b.accuserConsentCapitalAware = b.capitalBout; done = true; role = "accuser";
        } else if ("CIVIL".equals(b.kind) && key.equals(b.accusedKey) && b.accusedConsentBoutId.isBlank()) {
            b.accusedConsentBoutId = b.id; b.accusedConsentCapitalAware = b.capitalBout; done = true; role = "civil party";
            // Both gates of the limb are now read (R42): consent ×2 + constitution.
            LawCodeRec code = lawCodeOf(b.faction);
            if (CombatMath.civilCombatAllowed(govOf(b.faction), combatArticleStateOf(b.faction),
                    code != null && code.constitutionForbidsCombat, faithForbidsCombat(b.faction), true, true)
                    && b.transition("SCHEDULED")) {
                b.scheduledForMillis = System.currentTimeMillis() + cfgI("trial-by-combat.schedule-delay-hours", 24) * 3_600_000L;
                FactionsHook.FactionInfo f = factions.byId(b.faction);
                b.presidedBy = anyAuthority(f) ? "HUMAN" : (npcs.available() && npcs.citizensOf(b.faction) > 0 ? "NPC_JUDGE" : "");
                b.judgeName = "HUMAN".equals(b.presidedBy) ? "" : "NPC_JUDGE".equals(b.presidedBy) ? "citizen judge of " + nameOf(b.faction) : "";
                ledger(b.faction, "COMBAT", "Civil bout " + b.id + " is SCHEDULED — both parties consented; the arbitration is binding (§J14.2).");
                annals(b.accuserName + " and " + b.accusedName + " will settle their dispute by combat in " + nameOf(b.faction) + " — binding arbitration.");
            }
        }
        if (!done) {
            if (key.equals(b.accusedKey) && "DEMANDED".equals(b.state) && "CRIMINAL".equals(b.kind))
                return "You are the accused — your consent is the wager itself: /justice combat confirm " + b.caseId + ".";
            return "No consent of yours is awaited on bout " + b.id + " — you are not a named, unconsented fighter on it.";
        }
        ledger(b.faction, "COMBAT", player.getName() + " CONSENTS to bout " + b.id + " as " + role
                + (b.capitalBout ? " — CAPITAL-AWARE: the bout is to the death (R44)." : "."));
        save();
        return "Consent recorded — " + player.getName() + " stands as " + role + " in bout " + b.id
                + (b.capitalBout ? ". You have consented to a bout TO THE DEATH." : ".")
                + ("SCHEDULED".equals(b.state) ? " The bout is SCHEDULED." : "");
    }

    /** Withdrawal: the accused takes back their demand (spent, costs nothing), or a champion withdraws (the demand fails back, the withdrawal is recorded). */
    public String withdrawCombat(String caseId, Player actor) {
        BoutRec b = data.boutForCase(caseId);
        if (b == null) b = data.boutById(caseId);
        if (b == null) return "No bout on " + caseId + ".";
        if (b.isTerminal()) return "Bout " + b.id + " is already over (" + b.state + ").";
        CaseRec c = b.caseId.isBlank() ? null : data.caseById(b.caseId);
        String key = actor.getUniqueId().toString();
        boolean demander = (key.equals(b.accusedKey) && "ACCUSED".equals(b.demandedBy))
                || (key.equals(b.accuserKey) && "ACCUSER".equals(b.demandedBy));
        boolean champion = key.equals(b.accusedChampionKey) || key.equals(b.courtChampionKey);
        if (!demander && !champion) return "You have nothing to withdraw on bout " + b.id + ".";
        if (!b.transition("WITHDRAWN")) return "Bout " + b.id + " can no longer be withdrawn (" + b.state + ").";
        if (champion && !demander) {
            ChampionRec rec = championRecord(b.faction, key, actor.getName());
            rec.withdrawals++;
            b.notes = "champion " + actor.getName() + " withdrew before the bout";
            returnCaseToEvidence(c);
            ledger(b.faction, "COMBAT", actor.getName() + " WITHDRAWS as champion from bout " + b.id
                    + " — the demand fails back to the evidence track; the withdrawal is on their record (§J14.4).");
            save();
            return actor.getName() + " withdraws — bout " + b.id + " collapses back to the evidence track. The withdrawal is recorded (a pattern is reputation).";
        }
        returnCaseToEvidence(c);
        ledger(b.faction, "COMBAT", actor.getName() + " withdraws the demand on bout " + b.id + " — spent, at no cost (§J14.7). The evidence track proceeds.");
        save();
        return "Demand withdrawn — bout " + b.id + " is spent (one demand per case, ever). The case returns to the evidence track.";
    }

    // ---------------------------------------------------------- the court's answer (§J14.7)

    /** Collective only: the people's court votes to permit EACH demand — a refused vote is a LAWFUL refusal. */
    public String recordAssemblyVote(String caseId, Player authority, boolean approve) {
        CaseRec c = data.caseById(caseId);
        if (c == null) return "No such case.";
        BoutRec b = data.boutForCase(c.id);
        if (b == null || !"AWAITING_COURT".equals(b.state)) return "No demand awaits an answer on case " + c.id + ".";
        if (!"collective".equals(norm(govOf(c.faction)))) return "Only a Collective's people's court votes on demands (§J14.2).";
        if (!isAuthority(factions.byId(c.faction), authority.getUniqueId()))
            return "Only an authority of " + nameOf(c.faction) + " records the assembly's vote.";
        if (approve) {
            b.assemblyVote = "APPROVED";
            ledger(c.faction, "COMBAT", "The people's court APPROVES the combat demand on case " + c.id + " (bout " + b.id + ").");
            save();
            return "The assembly approves — the court may now answer and schedule bout " + b.id + ".";
        }
        b.assemblyVote = "REFUSED";
        b.refusalGrounds = "ASSEMBLY_VOTE";
        b.transition("REFUSED_LAWFUL");
        returnCaseToEvidence(c);
        ledger(c.faction, "COMBAT", "The people's court REFUSES the combat demand on case " + c.id + " — a lawful refusal (§J14.7). The evidence track proceeds.");
        save();
        return "The assembly refuses — lawful refusal, no cost. Case " + c.id + " proceeds on the evidence.";
    }

    /** Oligarchy: the accused posts the combat bond for a SERIOUS/CAPITAL demand (§J14.2). */
    public String postCombatBond(String caseId, Player payer) {
        CaseRec c = data.caseById(caseId);
        if (c == null) return "No such case.";
        BoutRec b = data.boutForCase(c.id);
        if (b == null || b.isTerminal()) return "No live bout on case " + c.id + " to post a bond against.";
        if (!c.accusedKey.equals(payer.getUniqueId().toString())) return "Only the accused posts their own combat bond.";
        if (!CombatMath.combatBondRequired(govOf(c.faction), severityOf(c.severity)))
            return "No bond is required for this demand (Oligarchy SERIOUS/CAPITAL only, §J14.2).";
        double amount = bondAmount(c);
        if (b.bondPosted >= amount) return "The bond is already posted (" + b.bondPosted + ").";
        if (vault.balance(payer.getUniqueId()) < amount || !vault.withdraw(payer.getUniqueId(), amount))
            return "You cannot post the " + amount + " bond — money buys the finest champions in the world, but the bond comes first (§J14.2).";
        if (!factions.treasuryDeposit(c.faction, amount)) {
            // 1.1.15: escrow credit failed — refund the payer, queue loud if that fails.
            if (!vault.deposit(payer.getUniqueId(), amount))
                queuePayout("PLAYER", payer.getUniqueId().toString(), amount, null, "combat bond escrow+refund failed");
            save();
            return "The bond escrow could not be credited — your " + amount + " was refunded (or queued loud).";
        }
        b.bondPosted = amount;
        ledger(c.faction, "COMBAT", c.accusedName + " posts the combat bond of " + amount + " on bout " + b.id + " (Oligarchy restriction, §J14.2).");
        save();
        return "Bond posted: " + amount + " held by " + nameOf(c.faction) + "'s treasury. It returns on acquittal; it is forfeit on conviction.";
    }

    /** §J14.5: the officiant's blessing — in a Theocracy a priest MUST bless or the bout does not proceed. No mechanical effect. */
    public String blessCombatBout(String caseId, Player officiant) {
        BoutRec b = data.boutForCase(caseId);
        if (b == null) b = data.boutById(caseId);
        if (b == null) return "No bout on " + caseId + ".";
        if (b.isTerminal()) return "Bout " + b.id + " is over.";
        FactionsHook.FactionInfo f = factions.byId(b.faction);
        if (!isMember(f, officiant.getUniqueId()) && !isAuthority(f, officiant.getUniqueId()))
            return "The blessing comes from within " + nameOf(b.faction) + " — its priesthood, not a stranger.";
        b.blessedBy = officiant.getName();
        ledger(b.faction, "FAITH", officiant.getName() + " blesses bout " + b.id + " — the blessing is recorded; the gods do not take config values (§J14.5).");
        save();
        return "Bout " + b.id + " is blessed by " + officiant.getName() + ". It is recorded in the faith's books; it moves no numbers.";
    }

    /**
     * The court answers: accept (the extra gates read — Collective
     * vote, Anarchist consent, Oligarchy bond, Theocracy blessing —
     * then the bout schedules) or refuse. A refusal on any ground
     * outside §J14.7's list is UNLAWFUL: a Crown legitimacy event
     * (doubled for Fascist codes), a grievance, and the case proceeds
     * under the machine-trial evidence bar. There is NO sedition
     * refusal (R43).
     */
    public String answerCombatDemand(String caseId, Player authority, boolean accept, String grounds) {
        CaseRec c = data.caseById(caseId);
        if (c == null) return "No such case.";
        BoutRec b = data.boutForCase(c.id);
        if (b == null || !"AWAITING_COURT".equals(b.state)) return "No demand awaits the court's answer on case " + c.id + ".";
        if (!isAuthority(factions.byId(c.faction), authority.getUniqueId()))
            return "Only an authority of " + nameOf(c.faction) + " answers a combat demand.";
        String gov = govOf(c.faction);
        if (!accept) {
            String g = up(grounds);
            if (CombatMath.refusalLawful(g)) {
                b.refusalGrounds = g;
                b.transition("REFUSED_LAWFUL");
                returnCaseToEvidence(c);
                ledger(c.faction, "COMBAT", "The court refuses the demand on case " + c.id + " lawfully (" + g + ", §J14.7). The evidence track proceeds.");
                save();
                return "Refused lawfully (" + g + ") — no cost attaches. Case " + c.id + " proceeds on the evidence track.";
            }
            b.refusalGrounds = g.isBlank() ? "NONE STATED" : g;
            b.transition("REFUSED_UNLAWFUL");
            c.combatRefusedUnlawfully = true;
            returnCaseToEvidence(c);
            int mult = CombatMath.refusalCostMultiplier(gov);
            ledger(c.faction, "CROWN-LEGITIMACY", "UNLAWFUL REFUSAL of trial by combat on case " + c.id
                    + " — legitimacy event AGAINST " + nameOf(c.faction) + " x" + mult
                    + (mult > 1 ? " (doubled: a Fascist tribunal's honor is the stated reason, §J14.7)" : "") + ".");
            ledger(c.faction, "GRIEVANCE", c.accusedName + "'s side holds a grievance against " + nameOf(c.faction)
                    + " for the unlawful refusal (case " + c.id + ") — and the case now proceeds under the MACHINE-TRIAL evidence bar (§J14.7).");
            annals(nameOf(c.faction) + " refuses " + c.accusedName + "'s lawful demand for trial by combat — an UNLAWFUL REFUSAL, ledgered against its legitimacy.");
            save();
            return "That ground is not on §J14.7's lawful list — the refusal is UNLAWFUL. A Crown legitimacy event (x" + mult
                    + ") and a grievance are ledgered, and case " + c.id + " proceeds under the machine-trial evidence bar.";
        }
        if (CombatMath.assemblyVoteRequired(gov) && !"APPROVED".equals(b.assemblyVote))
            return "The people's court must vote to permit this demand first — /justice combat vote " + c.id + " <yes|no> (§J14.2).";
        if ("anarchist".equals(norm(gov)) && b.accuserConsentBoutId.isBlank())
            return "The Anarchist consent limb has not closed — the accuser has not consented (§J14.2). No compulsion exists to answer with.";
        if (CombatMath.combatBondRequired(gov, severityOf(c.severity)) && b.bondPosted < bondAmount(c))
            return "The accused must post the combat bond (" + bondAmount(c) + ") before the court schedules — /justice combat bond " + c.id + " (§J14.2).";
        String r = scheduleBout(b, "HUMAN", authority.getName());
        save();
        return r;
    }

    /**
     * Schedule a bout whose sides are fielded and consented. The
     * presiding seat follows R45's precedence — the caller names it:
     * a human authority, an NPC citizen judge, or "" when a Director
     * schedules (administration only; the Director never presides).
     */
    private String scheduleBout(BoutRec b, String presidedBy, String judgeName) {
        // Citizen fighters' disposition consent is evaluated at scheduling (§J14.4).
        for (boolean side : new boolean[]{true, false}) {
            String fk = fighterKey(b, side);
            if (fk.isBlank() || !fk.startsWith("npc:")) continue;
            boolean champ = side ? !b.accusedChampionKey.isBlank() : !b.courtChampionKey.isBlank();
            boolean recorded = side ? (champ ? !b.accusedChampConsentBoutId.isBlank() : !b.accusedConsentBoutId.isBlank())
                    : (champ ? !b.courtChampConsentBoutId.isBlank() : !b.accuserConsentBoutId.isBlank());
            if (recorded) continue;
            if (!citizenConsents(b, fk, fighterKey(b, !side))) continue;
            if (side) { if (champ) { b.accusedChampConsentBoutId = b.id; b.accusedChampConsentCapitalAware = b.capitalBout; }
                        else { b.accusedConsentBoutId = b.id; b.accusedConsentCapitalAware = b.capitalBout; } }
            else { if (champ) { b.courtChampConsentBoutId = b.id; b.courtChampConsentCapitalAware = b.capitalBout; }
                   else { b.accuserConsentBoutId = b.id; b.accuserConsentCapitalAware = b.capitalBout; } }
        }
        if (!sideReady(b, true))
            return "The accused's side is not fielded with recorded consent — a champion must consent to THIS bout"
                    + (b.capitalBout ? ", capital-aware (a standing consent NEVER covers a death bout, R44)" : "") + ".";
        if (!sideReady(b, false))
            return "The court has not fielded a consented fighter — name one (/justice combat champion " + b.caseId + " <name>)"
                    + (b.capitalBout ? "; a death bout needs FRESH capital-aware consent, standing consent does not cover it (R44)" : "") + ".";
        String fa = fighterKey(b, true), fc = fighterKey(b, false);
        if (!CombatMath.kinPairingOk(fa, fc, kinPairs()))
            return "Kin never fight kin (§J14.4) — the pairing " + fighterName(b, true) + " vs " + fighterName(b, false) + " is refused by the referee.";
        if ("theocracy".equals(norm(govOf(b.faction))) && b.blessedBy.isBlank())
            return "A priest must bless this ordeal or it does not proceed — an unblessed ordeal is just a fight (§J14.5). /justice combat bless " + b.caseId;
        b.presidedBy = presidedBy;
        b.judgeName = judgeName;
        b.scheduledForMillis = System.currentTimeMillis() + cfgI("trial-by-combat.schedule-delay-hours", 24) * 3_600_000L;
        if (!b.transition("SCHEDULED")) return "Bout " + b.id + " cannot be scheduled from " + b.state + ".";
        ledger(b.faction, "COMBAT", "Bout " + b.id + " SCHEDULED: " + fighterName(b, true) + " vs " + fighterName(b, false)
                + (b.capitalBout ? " — TO THE DEATH" : "") + ", court kit " + cfgS("trial-by-combat.combat-kit", "justice.combat-kit")
                + ", presiding: " + (presidedBy.isBlank() ? "the mechanical referee (Director scheduled only)" : presidedBy + " " + judgeName) + ".");
        annals("Trial by combat in " + nameOf(b.faction) + ": " + fighterName(b, true) + " vs " + fighterName(b, false)
                + " for case " + b.caseId + (b.capitalBout ? " — a death bout." : "."));
        return "Bout " + b.id + " SCHEDULED: " + fighterName(b, true) + " vs " + fighterName(b, false)
                + (b.capitalBout ? " — TO THE DEATH." : ".") + " The referee is Tournaments §T5's, cited whole; the court kit is "
                + cfgS("trial-by-combat.combat-kit", "justice.combat-kit") + ".";
    }

    // ---------------------------------------------------------- resolution (§J14.6)

    /** Record the referee's result on a scheduled criminal bout (authority-held surface; the sim path calls resolveBout directly). */
    public String resolveCombatBout(String caseId, String result, Player reporter) {
        CaseRec c = data.caseById(caseId);
        if (c == null) return "No such case.";
        BoutRec b = data.boutForCase(c.id);
        if (b == null) return "No bout stands on case " + c.id + ".";
        if (!"SCHEDULED".equals(b.state)) return "Bout " + b.id + " is not scheduled (" + b.state + ") — the referee has nothing to judge yet.";
        if (!isAuthority(factions.byId(c.faction), reporter.getUniqueId()))
            return "Only an authority of " + nameOf(c.faction) + " records the referee's result. (No admin surface can order, judge or void a bout — §J14.9.)";
        return resolveBout(b, up(result), "HUMAN", reporter.getName());
    }

    private String resolveBout(BoutRec b, String result, String presidedBy, String judgeName) {
        CaseRec c = b.caseId.isBlank() ? null : data.caseById(b.caseId);
        long now = System.currentTimeMillis();
        b.result = result;
        b.resolvedAtMillis = now;
        if (b.presidedBy.isBlank()) { b.presidedBy = presidedBy; b.judgeName = judgeName; }
        String judge = b.judgeName == null || b.judgeName.isBlank() ? presidedBy : b.judgeName;
        switch (result) {
            case "DRAW" -> {
                b.transition("DRAWN");
                b.outcome = "RETURN_TO_EVIDENCE";
                returnCaseToEvidence(c);
                ledger(b.faction, "COMBAT", "Bout " + b.id + " is a DRAW — the god gave no answer. Case "
                        + (c == null ? "" : c.id) + " returns to the evidence track; the demand is spent.");
                annals("The ordeal for " + (c == null ? "" : c.accusedName) + " in " + nameOf(b.faction) + " ends in a draw — no answer from the god.");
                save();
                return "Draw — the god gave no answer. The case returns to the evidence track; the demand is spent.";
            }
            case "ACCUSED_NO_SHOW" -> {
                b.transition("FORFEIT_ACCUSED");
                b.outcome = "RETURN_TO_EVIDENCE";
                returnCaseToEvidence(c);
                ledger(b.faction, "COMBAT", "Bout " + b.id + ": the accused's side did not come — the demand is WAIVED, the evidence track proceeds (§J14.6).");
                save();
                return "Accused-side forfeit — the demand is waived and the evidence track proceeds.";
            }
            case "COURT_NO_SHOW" -> {
                b.transition("FORFEIT_COURT");
                b.outcome = "COURT_FORFEIT_ACQUIT";
                renown(b, "ACCUSED_WIN");
                if (c != null) acquitByCombat(c, b, "COURT_FORFEIT_ACQUIT", judge);
                ledger(b.faction, "COMBAT", "Bout " + b.id + ": the COURT did not come — ACQUITTAL. The court was asked and did not come (§J14.6).");
                annals((c == null ? "" : c.accusedName) + " is ACQUITTED in " + nameOf(b.faction) + " — the court failed to appear for its own ordeal.");
                save();
                return "The court did not come — ACQUITTED. Custody released, warrants lift.";
            }
            case "ACCUSED_WIN", "ACCUSED_LOSS" -> {
                b.transition("RESOLVED");
                CombatMath.Outcome outcome = CombatMath.resolveOutcome(result,
                        CombatMath.stateSecurityCapital(b.offenseId, b.sealedDeath));
                b.outcome = outcome.name();
                renown(b, result);
                championDeathCheck(b, result);
                if (c != null && "ACCUSED_LOSS".equals(result)) data.combatLossAt.put(c.accusedKey, now);
                bondDisposition(b, c, outcome);
                String summary;
                switch (outcome) {
                    case ACQUIT -> {
                        if (c != null) {
                            acquitByCombat(c, b, "ACQUITTED_BY_COMBAT", judge);
                            if ("ACCUSER".equals(b.demandedBy)) {
                                c.prosecutorStain = b.accuserName + " — demanded trial by combat and LOST: false-accusation record (§J14.3)";
                                ledger(b.faction, "GRIEVANCE", b.accuserName + " takes a false-accusation record — the accused's side holds the grievance (§J14.3).");
                            }
                        }
                        summary = (c == null ? "" : c.accusedName) + " WINS the ordeal — ACQUITTED BY COMBAT. The evidence record is sealed, never re-prosecutable for the same act.";
                    }
                    case COMMUTE_TO_LIFE -> {
                        if (c != null) {
                            c.verdict = "GUILTY";
                            c.byCombat = true;
                            c.combatOutcome = "COMMUTED_TO_LIFE";
                            c.combatLifeSentence = true;
                            applySentence(c, "LIFE", 0, 0, 0, judge, false);
                        }
                        summary = (c == null ? "" : c.accusedName) + " WINS the ordeal — but this is a state-security capital case (R43): the death sentence is COMMUTED TO LIFE IMPRISONMENT. The god spared the neck, not the freedom. Final and unappealable both ways.";
                    }
                    default -> { // EXECUTE_SEALED
                        if (c != null) {
                            c.verdict = "GUILTY";
                            c.byCombat = true;
                            c.combatOutcome = "SEALED_EXECUTED";
                            applySentence(c, b.sealedKind, b.sealedFine, b.sealedTermDays, b.sealedTermMinutes, judge, false);
                            String gov = norm(govOf(b.faction));
                            if (gov.equals("theocracy"))
                                ledger(b.faction, "FAITH", c.accusedName + " is recorded GOD-JUDGED by the faith (case " + c.id + ") — a standing record, NO extra sentence (§J14.6).");
                            else if (gov.equals("fascist") || gov.equals("junta"))
                                ledger(b.faction, "COMBAT", c.accusedName + " carries the dishonor record of a lost ordeal (case " + c.id + ") — officials-visible, NO extra sentence (§J14.6).");
                        }
                        summary = (c == null ? "" : c.accusedName) + " LOSES the ordeal — the SEALED sentence executes exactly as recorded: "
                                + sealedText(b) + ". No doubling, ever (§J14.6).";
                    }
                }
                ledger(b.faction, "COMBAT", "Bout " + b.id + " (" + fighterName(b, true) + " vs " + fighterName(b, false) + "): " + summary);
                annals("Verdict BY COMBAT in " + nameOf(b.faction) + " — " + summary);
                save();
                return summary;
            }
            default -> { return "Result must be ACCUSED_WIN, ACCUSED_LOSS, DRAW, ACCUSED_NO_SHOW or COURT_NO_SHOW."; }
        }
    }

    /** The acquittal path, shared by a won bout and a court forfeit: verdict replaced, record sealed, custody released (§J14.6). */
    private void acquitByCombat(CaseRec c, BoutRec b, String outcomeLabel, String judge) {
        c.verdict = "NOT_GUILTY";
        c.state = "ACQUITTED";
        c.byCombat = true;
        c.combatOutcome = outcomeLabel;
        c.decidedBy = judge;
        c.decidedAtMillis = System.currentTimeMillis();
        OffenseRec o = data.offenseById(c.offenseRecId);
        if (o != null) o.status = "CLOSED";
        releaseLinkedCustody(c, "RELEASED");
    }

    /** Renown (§J14.4/§T8): both fighters' records move — wins weigh, losses tell. */
    private void renown(BoutRec b, String result) {
        String winnerKey = "ACCUSED_WIN".equals(result) ? fighterKey(b, true) : fighterKey(b, false);
        String loserKey = "ACCUSED_WIN".equals(result) ? fighterKey(b, false) : fighterKey(b, true);
        if (!winnerKey.isBlank()) {
            ChampionRec w = championRecord(b.faction, winnerKey, "ACCUSED_WIN".equals(result) ? fighterName(b, true) : fighterName(b, false));
            w.wins++; w.lastBoutAtMillis = System.currentTimeMillis();
        }
        if (!loserKey.isBlank()) {
            ChampionRec l = championRecord(b.faction, loserKey, "ACCUSED_WIN".equals(result) ? fighterName(b, false) : fighterName(b, true));
            l.losses++; l.lastBoutAtMillis = System.currentTimeMillis();
        }
    }

    /**
     * A champion's death (§J14.4): possible only in a capital bout.
     * Ledgered as death-in-ordeal with the case named, the estate and
     * household consequences run on the NPCs side, and the fielding
     * faction owes honor compensation. The champion's death is NEVER
     * added to the accused's sentence — a principal's own death in a
     * capital bout is the sentence's business (the execution), not
     * this ledger.
     */
    private void championDeathCheck(BoutRec b, String result) {
        if (!b.capitalBout) return;
        boolean accusedSideLost = "ACCUSED_LOSS".equals(result);
        boolean loserIsChampion = accusedSideLost ? !b.accusedChampionKey.isBlank() : !b.courtChampionKey.isBlank();
        if (!loserIsChampion) return;
        String loserKey = fighterKey(b, accusedSideLost);
        String loserName = fighterName(b, accusedSideLost);
        if (isPlayerKey(loserKey)) {
            ledger(b.faction, "COMBAT", loserName + " falls in the ordeal (bout " + b.id + ") — a player, returned by the world's mercy; the death is on the bout record.");
            return;
        }
        deathLedger(b.faction, loserName, "death-in-ordeal (case " + b.caseId + ", bout " + b.id + ")");
        // 1.1.15: honor compensation ACTUALLY PAID by the fielding faction to
        // the champion's household purse (heir fund; citizen purse if it still
        // answers). Treasury shortfall queues as an obligation — never fiction.
        double comp = cfg("trial-by-combat.champion-death-compensation", 250);
        double compPaid = 0;
        if (comp > 0) {
            double avail = Math.min(comp, Math.max(0, factions.treasuryBalance(b.faction)));
            if (avail > 0 && factions.treasuryWithdraw(b.faction, avail)) {
                compPaid = avail;
                if (!creditSubject(loserKey, avail)) data.creditFund("heir:" + loserKey, avail);
            }
            if (compPaid < comp)
                queuePayout("FUND", "heir:" + loserKey, comp - compPaid, b.faction,
                        "champion death compensation shortfall, bout " + b.id);
        }
        ledger(b.faction, "COMBAT", loserName + " DIES in the ordeal (bout " + b.id + ") — death-in-ordeal. Honor compensation of "
                + comp + " PAID to the household by " + nameOf(b.faction) + " (" + compPaid + " now"
                + (compPaid < comp ? ", remainder queued" : "") + "; §J14.4, the weregild pattern).");
        annals(loserName + " dies in trial by combat in " + nameOf(b.faction) + " — the ordeal claims its price.");
    }

    /** The Oligarchy bond's disposition: returned on acquittal, forfeit to the treasury on conviction (commutation included). */
    private void bondDisposition(BoutRec b, CaseRec c, CombatMath.Outcome outcome) {
        if (b.bondPosted <= 0 || c == null) return;
        if (outcome == CombatMath.Outcome.ACQUIT || outcome == CombatMath.Outcome.COURT_FORFEIT_ACQUIT) {
            double paid = 0;
            UUID accused = parseUuid(c.accusedKey);
            if (accused != null) paid = payFromTreasury(b.faction, accused, b.bondPosted);
            ledger(b.faction, "COMBAT", "The combat bond on bout " + b.id + " is RETURNED (" + paid + " paid of " + b.bondPosted + " posted).");
        } else {
            ledger(b.faction, "COMBAT", "The combat bond on bout " + b.id + " (" + b.bondPosted + ") is FORFEIT to " + nameOf(b.faction) + "'s treasury.");
        }
        b.bondPosted = 0;
    }

    // ---------------------------------------------------------- the civil limb (R42)

    /**
     * Republic civil limb / Anarchist circle: one party demands
     * binding-arbitration combat against another PLAYER. Gate (a) —
     * both parties consent — completes in consentToCombat; gate (b) —
     * the constitution does not forbid the ordeal — is read here.
     * Technocracy has no limb at all (R47).
     */
    public String demandCivilCombat(Player partyA, String otherName, String dispute) {
        FactionsHook.FactionInfo f = factions.factionOf(partyA.getUniqueId());
        if (f == null) return "Civil arbitration rides on a faction's law article — you are in no faction.";
        Player partyB = Bukkit.getPlayerExact(otherName);
        if (partyB == null) return "The other party must be online to be asked — consent cannot be taken from an empty chair.";
        if (partyB.equals(partyA)) return "You cannot arbitrate against yourself.";
        String gov = govOf(f.id());
        if ("technocracy".equals(norm(gov)))
            return "Technocracy gets NO duels at all (R47) — not criminal, not civil, no limb, no exception.";
        LawCodeRec code = lawCodeOf(f.id());
        if (code != null && code.constitutionForbidsCombat)
            return nameOf(f.id()) + "'s constitution forbids the ordeal entirely — the civil limb is closed (R42 gate b).";
        if (faithForbidsCombat(f.id()))
            return "The state faith forbids the ordeal (§J14.1) — the civil limb is greyed by doctrine.";
        if (!"republic".equals(norm(gov)) && !"anarchist".equals(norm(gov))
                && CombatMath.effectiveArticleState(gov, code == null ? "" : code.combatArticleState).equals("DISABLED"))
            return nameOf(f.id()) + "'s trial-by-combat article is DISABLED — the civil limb rides on the article (§J14.2).";
        long now = System.currentTimeMillis();
        BoutRec b = new BoutRec("B-" + (++data.boutSeq), "", f.id(), "CIVIL", now);
        b.demandedBy = "ACCUSER";
        b.demandOrigin = "HUMAN";
        b.accuserKey = partyA.getUniqueId().toString();
        b.accuserName = partyA.getName();
        b.accusedKey = partyB.getUniqueId().toString();
        b.accusedName = partyB.getName();
        b.offenseId = "civil-dispute";
        b.dispute = dispute == null ? "" : dispute;
        b.accuserConsentBoutId = b.id; // demanding IS party A's consent
        data.bouts.add(b);
        ledger(f.id(), "COMBAT", partyA.getName() + " demands CIVIL COMBAT arbitration against " + partyB.getName()
                + " (bout " + b.id + (b.dispute.isBlank() ? "" : ", re: " + b.dispute) + ") — parties fight personally; both must consent (R42).");
        notifyPlayer(b.accusedKey, partyA.getName() + " demands to settle a dispute by combat (binding arbitration, bout " + b.id
                + "). Consent in the /justice GUI — Your Case → Civil Arbitration (or /justice combat consent " + b.id
                + ") — or refuse by silence; no consent, no bout.");
        save();
        return "Civil combat demanded (bout " + b.id + ") against " + partyB.getName()
                + ". Both parties fight PERSONALLY — no champions. It schedules only when " + partyB.getName()
                + " consents — in the /justice GUI under Your Case → Civil Arbitration (or /justice combat consent " + b.id
                + "). The result is binding arbitration.";
    }

    /** Record a civil bout's result: a party or a faction authority reports who won; the arbitration is binding. */
    public String resolveCivilCombat(String boutId, String winnerSpec, Player reporter) {
        BoutRec b = data.boutById(boutId);
        if (b == null || !"CIVIL".equals(b.kind)) return "No civil bout " + boutId + ".";
        if (!"SCHEDULED".equals(b.state)) return "Civil bout " + b.id + " is not scheduled (" + b.state + ").";
        String rk = reporter.getUniqueId().toString();
        FactionsHook.FactionInfo f = factions.byId(b.faction);
        if (!rk.equals(b.accuserKey) && !rk.equals(b.accusedKey) && !isAuthority(f, reporter.getUniqueId()))
            return "A party to the bout, or an authority of " + nameOf(b.faction) + ", records the arbitration's result.";
        String w = norm(winnerSpec);
        boolean aWins = w.equals("a") || w.equals(norm(b.accuserName)) || w.equals(b.accuserKey);
        boolean bWins = w.equals("b") || w.equals(norm(b.accusedName)) || w.equals(b.accusedKey);
        if (!aWins && !bWins) return "Name the winner: " + b.accuserName + " or " + b.accusedName + ".";
        b.result = aWins ? "PARTY_A_WIN" : "PARTY_B_WIN";
        b.outcome = aWins ? "CIVIL_A_WINS" : "CIVIL_B_WINS";
        b.resolvedAtMillis = System.currentTimeMillis();
        b.transition("RESOLVED");
        ChampionRec winner = championRecord(b.faction, aWins ? b.accuserKey : b.accusedKey, aWins ? b.accuserName : b.accusedName);
        winner.wins++; winner.lastBoutAtMillis = b.resolvedAtMillis;
        ChampionRec loser = championRecord(b.faction, aWins ? b.accusedKey : b.accuserKey, aWins ? b.accusedName : b.accuserName);
        loser.losses++; loser.lastBoutAtMillis = b.resolvedAtMillis;
        String line = "Civil combat " + b.id + ": " + (aWins ? b.accuserName : b.accusedName) + " prevails over "
                + (aWins ? b.accusedName : b.accuserName) + " — the arbitration is BINDING" + (b.dispute.isBlank() ? "." : " (re: " + b.dispute + ").");
        ledger(b.faction, "COMBAT", line);
        annals(line);
        save();
        return line;
    }

    // ---------------------------------------------------------- the standing champion (§J14.4)

    /** Set (or clear, spec "none") the faction's standing champion — the court's default sword, alongside the Sheriff desk. */
    public String setStandingChampion(Player actor, String spec) {
        FactionsHook.FactionInfo f = factions.factionOf(actor.getUniqueId());
        if (f == null) return "You are not in a faction.";
        if (!isAuthority(f, actor.getUniqueId())) return "Only an authority of " + f.name() + " posts the faction champion.";
        for (ChampionRec r : data.champions) if (f.id().equals(r.faction)) r.standing = false;
        if (spec == null || norm(spec).equals("none") || norm(spec).equals("clear")) {
            ledger(f.id(), "COMBAT", f.name() + "'s Champion posting stands VACANT [by " + actor.getName() + "].");
            save();
            return f.name() + "'s Champion posting is vacant — the court fields whom it can, bout by bout.";
        }
        String s = spec.trim(), low = norm(s);
        String key, name, kind;
        if (low.equals("self")) { key = actor.getUniqueId().toString(); name = actor.getName(); kind = "PLAYER"; }
        else if (low.startsWith("npc:")) {
            String npcId = s.substring(4).trim();
            key = "npc:" + npcId;
            String cn = npcs.available() ? npcs.citizenName(npcId) : null;
            name = cn == null || cn.isBlank() ? npcId : cn;
            kind = "CITIZEN";
        } else {
            Player t = Bukkit.getPlayerExact(s);
            if (t == null) return "No champion named '" + spec + "' — an online player, self, npc:<citizen id>, or none.";
            key = t.getUniqueId().toString(); name = t.getName(); kind = "PLAYER";
        }
        ChampionRec rec = championRecord(f.id(), key, name);
        rec.kind = kind;
        rec.standing = true;
        rec.standingConsent = true; // the posting carries blanket consent to ORDINARY bouts — never capital (R44)
        ledger(f.id(), "COMBAT", name + " is posted STANDING CHAMPION of " + f.name() + " [by " + actor.getName()
                + "] — renown " + rec.renown() + " (" + rec.wins + "W/" + rec.losses + "L).");
        save();
        return name + " is " + f.name() + "'s standing champion. Their blanket consent covers ordinary bouts; a CAPITAL bout still takes fresh capital-aware consent (R44).";
    }

    // ---------------------------------------------------------- readouts

    /** The §J14.11 status readout for a case or bout — the same lines back the GUI panel and the text command. */
    public List<String> combatStatusLines(String idArg) {
        List<String> lines = new ArrayList<>();
        BoutRec b = data.boutById(idArg);
        CaseRec c = data.caseById(idArg);
        if (b == null && c != null) b = data.boutForCase(c.id);
        if (b == null) {
            if (c == null) { lines.add("No case or bout '" + idArg + "'."); return lines; }
            String gov = govOf(c.faction);
            boolean faithForbids = faithForbidsCombat(c.faction);
            boolean allowed = CombatMath.trialByCombatAllowed(gov, combatArticleStateForCase(c), severityOf(c.severity), faithForbids)
                    && CombatMath.demandTimely(c.state) && c.verdict.isBlank();
            lines.add("Case " + c.id + " — no combat demand stands.");
            lines.add(" Government: " + gov + " (" + CombatMath.matrixPosition(gov) + ") · article: " + combatArticleStateForCase(c)
                    + " · band: " + c.severity + (faithForbids ? " · state faith FORBIDS the ordeal" : ""));
            lines.add(allowed ? " The accused MAY demand: /justice combat demand " + c.id
                    : " Demand would fail: " + combatIneligibleReason(c, gov, faithForbids));
            return lines;
        }
        lines.add("Bout " + b.id + " — " + b.kind + ", state " + b.state + (b.caseId.isBlank() ? "" : ", case " + b.caseId));
        if ("CIVIL".equals(b.kind)) {
            lines.add(" Parties: " + b.accuserName + " vs " + b.accusedName + " (personal — no champions)"
                    + (b.dispute.isBlank() ? "" : " · re: " + b.dispute));
            lines.add(" Consents: " + b.accuserName + " " + (b.accuserConsentBoutId.isBlank() ? "—" : "YES")
                    + " · " + b.accusedName + " " + (b.accusedConsentBoutId.isBlank() ? "awaited" : "YES"));
        } else {
            lines.add(" Charge: " + LawMath.label(b.offenseId) + " (" + b.severity + ") · demanded by " + b.demandedBy
                    + " · evidence shown " + b.evidenceShown);
            lines.add(" Sealed sentence (the wager): " + sealedText(b) + (b.capitalBout ? " · CAPITAL BOUT — to the death" : ""));
            lines.add(" Accused's side: " + fighterName(b, true) + " (" + b.accusedChampionKind + ")"
                    + " · Court's side: " + fighterName(b, false) + " (" + b.courtChampionKind + ")");
            lines.add(" Consents: accused " + (b.accusedConsentBoutId.isBlank() ? "awaited" : "recorded")
                    + " · accused's champion " + (b.accusedChampionKey.isBlank() ? "—" : b.accusedChampConsentBoutId.isBlank() ? "AWAITED" : "recorded")
                    + " · court's champion " + (b.courtChampionKey.isBlank() ? "not fielded" : b.courtChampConsentBoutId.isBlank() ? "standing/fresh read at scheduling" : "recorded"));
            if (b.bondPosted > 0) lines.add(" Bond posted: " + b.bondPosted);
            if (!b.assemblyVote.isBlank()) lines.add(" Assembly vote: " + b.assemblyVote);
            if (!b.blessedBy.isBlank()) lines.add(" Blessed by " + b.blessedBy);
            if (!b.refusalGrounds.isBlank()) lines.add(" Refusal grounds: " + b.refusalGrounds);
        }
        if ("SCHEDULED".equals(b.state))
            lines.add(" Scheduled for " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(new java.util.Date(b.scheduledForMillis))
                    + " · presiding: " + (b.presidedBy.isBlank() ? "mechanical referee (Director scheduled only, §J14.9)" : b.presidedBy + " " + b.judgeName));
        if (!b.result.isBlank()) lines.add(" Result: " + b.result + " → " + b.outcome);
        return lines;
    }

    // ---------------------------------------------------------- the daily combat pass (§J14.9)

    /**
     * The Director's ONLY combat work, all of it administration:
     * citizen-disposition demands ORIGINATE from citizens (never the
     * Director); unconfirmed demands lapse; demands the court never
     * fielded anyone against go UNANSWERED; citizen-demanded bouts
     * with no human authority to take them are SCHEDULED (precedence:
     * human -> NPC judge -> Director scheduling, R45); and a
     * scheduled citizen-vs-citizen bout whose hour has come resolves
     * through the mechanical referee (REAL_THEN_SIM, §J14.5). A bout
     * involving a PLAYER is never simmed.
     */
    private void dailyCombat() {
        long now = System.currentTimeMillis();
        dailyCitizenCombatDemands(now);
        for (BoutRec b : new ArrayList<>(data.bouts)) {
            if (!b.isActive()) continue;
            CaseRec c = b.caseId.isBlank() ? null : data.caseById(b.caseId);
            if ("DEMANDED".equals(b.state) && "CRIMINAL".equals(b.kind)
                    && CombatMath.unansweredDemand(b.demandedAtMillis + answerWindowMillis(), now)) {
                b.transition("WITHDRAWN");
                b.notes = "demand lapsed unconfirmed";
                returnCaseToEvidence(c);
                ledger(b.faction, "COMBAT", "The demand on case " + b.caseId + " lapsed unconfirmed — nothing was wagered, nothing is spent but the demand itself.");
                continue;
            }
            if ("AWAITING_COURT".equals(b.state) && c != null && fighterKey(b, false).isBlank()
                    && CombatMath.unansweredDemand(b.answerByMillis, now)) {
                b.transition("UNANSWERED");
                returnCaseToEvidence(c);
                ledger(b.faction, "COMBAT", "The demand on case " + c.id + " is UNANSWERED — the court fielded no one within the window. "
                        + "The case returns to the evidence track: not an acquittal (the god was never properly asked), not a refusal (§J14.4).");
                continue;
            }
            if ("AWAITING_COURT".equals(b.state) && c != null && "CITIZEN".equals(b.demandOrigin)) {
                FactionsHook.FactionInfo f = factions.byId(b.faction);
                if (!anyAuthority(f)) { // humans first (R45 precedence): a faction WITH authority answers its own demands
                    if (b.courtChampionKey.isBlank()) {
                        ChampionRec sc = data.standingChampion(b.faction);
                        if (sc != null) { b.courtChampionKey = sc.subjectKey; b.courtChampionName = sc.subjectName; b.courtChampionKind = sc.kind; }
                    }
                    if (!"theocracy".equals(norm(govOf(b.faction))) || !b.blessedBy.isBlank()) {
                        boolean npcJudge = npcs.available() && npcs.citizensOf(b.faction) > 0;
                        scheduleBout(b, npcJudge ? "NPC_JUDGE" : "", npcJudge ? "citizen judge of " + nameOf(b.faction) : "");
                        if ("SCHEDULED".equals(b.state))
                            ledger(b.faction, "COMBAT", "The Director SCHEDULES bout " + b.id + " — administration only; originating and judging are never the Director's (§J14.9).");
                    }
                }
                continue;
            }
            if ("SCHEDULED".equals(b.state) && c != null && b.scheduledForMillis > 0 && now >= b.scheduledForMillis
                    && !isPlayerKey(fighterKey(b, true)) && !isPlayerKey(fighterKey(b, false))) {
                double p = simWinChance(b);
                String result = ThreadLocalRandom.current().nextDouble() < p ? "ACCUSED_WIN" : "ACCUSED_LOSS";
                resolveBout(b, result, b.presidedBy.isBlank() ? "NPC_JUDGE" : b.presidedBy,
                        b.judgeName == null || b.judgeName.isBlank() ? "the mechanical referee" : b.judgeName);
            }
        }
    }

    /** Citizen disposition originates demands (§J14.9): a citizen accused in a SERIOUS/CAPITAL case, facing strong evidence, may wager. */
    private void dailyCitizenCombatDemands(long now) {
        for (CaseRec c : new ArrayList<>(data.cases)) {
            if (!"OPEN".equals(c.state) && !"AWAITING_HUMAN".equals(c.state)) continue;
            if (isPlayerKey(c.accusedKey) || !c.verdict.isBlank()) continue;
            if (data.boutForCase(c.id) != null) continue;
            JusticeMath.Severity sev = severityOf(c.severity);
            if (sev != JusticeMath.Severity.SERIOUS && sev != JusticeMath.Severity.CAPITAL) continue;
            String gov = govOf(c.faction);
            CombatMath.Position pos = CombatMath.matrixPosition(gov);
            if (pos != CombatMath.Position.EMBRACED && pos != CombatMath.Position.PERMITTED) continue;
            if (!CombatMath.trialByCombatAllowed(gov, combatArticleStateForCase(c), sev, faithForbidsCombat(c.faction))) continue;
            if (evidenceOfCase(c) < cfg("trial-by-combat.citizen-demand-evidence", 60)) continue;
            Seal seal = sealFor(c);
            if (!CombatMath.seditionDemandAllowed(c.offenseId, seal.death())) continue;
            BoutRec b = new BoutRec("B-" + (++data.boutSeq), c.id, c.faction, "CRIMINAL", now);
            b.offenseId = c.offenseId;
            b.severity = c.severity;
            b.accusedKey = c.accusedKey;
            b.accusedName = c.accusedName;
            b.sealedKind = seal.kind();
            b.sealedFine = seal.fine();
            b.sealedTermDays = seal.days();
            b.sealedTermMinutes = seal.minutes();
            b.sealedDeath = seal.death();
            b.evidenceShown = evidenceOfCase(c);
            b.capitalBout = CombatMath.deathBout(sev, cfgB("trial-by-combat.capital-death-bouts", true));
            b.answerByMillis = now + answerWindowMillis();
            b.demandedBy = "ACCUSED";
            b.demandOrigin = "CITIZEN"; // the demand is the CITIZEN's, by disposition — never the Director's (§J14.9)
            b.accusedConsentBoutId = b.id; // disposition IS the citizen's confirmation
            b.accusedConsentCapitalAware = b.capitalBout;
            b.transition("AWAITING_COURT");
            data.bouts.add(b);
            c.combatDemanded = true;
            c.state = "COMBAT_PENDING";
            ledger(c.faction, "COMBAT", c.accusedName + " (citizen) demands TRIAL BY COMBAT by disposition on " + LawMath.label(c.offenseId)
                    + " (case " + c.id + ", bout " + b.id + ") — sealed sentence: " + sealedText(b) + ".");
        }
    }

    /** REAL_THEN_SIM (§J14.5): a citizen bout sims on renown — the famous champion is a real strategic asset. */
    private double simWinChance(BoutRec b) {
        ChampionRec a = data.championOf(b.faction, fighterKey(b, true));
        ChampionRec d = data.championOf(b.faction, fighterKey(b, false));
        int ra = a == null ? 0 : a.renown();
        int rd = d == null ? 0 : d.renown();
        return Math.max(0.1, Math.min(0.9, 0.5 + (ra - rd) * 0.02));
    }

    // ------------------------------------------------------------------
    // §J6/J13: facilities
    // ------------------------------------------------------------------

    private String claimKeyOf(Location loc) {
        return loc.getWorld().getName() + ":" + Math.floorDiv(loc.getBlockX(), 16) + ":" + Math.floorDiv(loc.getBlockZ(), 16);
    }

    private FacilityRec newFacility(String operatorKind, UUID ownerId, UUID clientFaction, String tier, Location loc) {
        FacilityRec f = new FacilityRec();
        f.id = "F-" + (++data.facilitySeq);
        f.operatorKind = operatorKind;
        f.ownerId = ownerId;
        f.clientFaction = clientFaction;
        f.tier = up(tier);
        f.world = loc.getWorld().getName();
        f.x = loc.getBlockX();
        f.y = loc.getBlockY();
        f.z = loc.getBlockZ();
        f.claimKey = claimKeyOf(loc);
        f.alertness = 0;
        f.corruption = 0;
        f.laborTermsConceded = false;
        f.lastAuditDay = today();
        f.deathsInCustody = 0;
        f.escapes = 0;
        f.riotPressure = 0;
        f.guardsAssigned = 0;
        f.fedToday = true;
        f.status = "ACTIVE";
        data.facilities.add(f);
        return f;
    }

    /**
     * Designate a faction facility at the actor's feet (§J6). Tier
     * gates run through {@link PrisonMath#facilityAllowed}
     * (Anarchist: JAIL only); PRISON tier requires the faction to
     * hold &gt;= 10 claims (the Town-tier proxy, stated in the
     * result); the spot must sit inside the faction's own claims.
     */
    public String designateFacility(Player actor, String tier) {
        FactionsHook.FactionInfo f = factions.factionOf(actor.getUniqueId());
        if (f == null) return "You hold no faction — a facility needs a lawgiver.";
        if (!isAuthority(f, actor.getUniqueId())) return "Only an authority of " + f.name() + " may designate a facility.";
        String t = up(tier);
        if (!t.equals("JAIL") && !t.equals("STOCKADE") && !t.equals("PRISON")) return "Tier must be JAIL, STOCKADE or PRISON.";
        if (!PrisonMath.facilityAllowed(f.governmentId(), PrisonMath.Facility.valueOf(t)))
            return "REFUSED: " + f.name() + "'s government may not build a " + t + " (Anarchist factions: JAIL only — resolve fast or let go).";
        if (t.equals("PRISON") && f.claimCount() < 10)
            return "REFUSED: a PRISON is a Town-tier building — " + f.name() + " holds " + f.claimCount()
                    + " claims (Town-tier proxy: 10 required).";
        Location loc = actor.getLocation();
        String key = claimKeyOf(loc);
        if (f.claims() == null || !f.claims().contains(key))
            return "REFUSED: this spot (" + key + ") is not inside " + f.name() + "'s claims.";
        FacilityRec rec = newFacility("FACTION", f.id(), f.id(), t, loc);
        ledger(f.id(), "FACILITY", actor.getName() + " designated " + t + " " + rec.id + " at " + key
                + " (capacity " + PrisonMath.capacity(tierOf(rec)) + ").");
        save();
        return "Facility " + rec.id + " designated: " + t + " at " + key + ", capacity " + PrisonMath.capacity(tierOf(rec)) + ".";
    }

    /**
     * The security/corrections company this actor heads, if any (§J13)
     * — the single company-designate rule: designateCompanyFacility
     * acts on it, and the hub renders its company-designate buttons
     * only for an actor this returns non-null for (re-audit V12
     * residual: the buttons rendered for any authority while the act
     * itself requires the CEO).
     */
    public CompaniesHook.CompanyInfo correctionsCompanyOf(Player actor) {
        if (companies.available()) for (CompaniesHook.CompanyInfo ci : companies.companies()) {
            if (!actor.getUniqueId().equals(ci.ceo())) continue;
            String ind = norm(ci.industry());
            if (ind.contains("security") || ind.contains("corrections")) return ci;
        }
        return null;
    }

    /** True when the actor heads a security/corrections company (the §J13 company-designate rule). */
    public boolean isCorrectionsCeo(Player actor) { return correctionsCompanyOf(actor) != null; }

    /**
     * Designate a COMPANY facility (§J13): the actor must be the CEO
     * of a security/corrections company (found by scanning
     * CompaniesHook.companies() for ceo == actor — the hook exposes
     * no companyOf(player) lookup). The company holds; it never
     * sentences.
     */
    public String designateCompanyFacility(Player actor, String tier) {
        CompaniesHook.CompanyInfo company = correctionsCompanyOf(actor);
        if (company == null) return "You are not the CEO of a security/corrections company — no company facility can be designated.";
        String t = up(tier);
        if (!t.equals("JAIL") && !t.equals("STOCKADE") && !t.equals("PRISON")) return "Tier must be JAIL, STOCKADE or PRISON.";
        FactionsHook.FactionInfo mine = factions.factionOf(actor.getUniqueId());
        String gov = mine == null ? "" : mine.governmentId();
        if (!PrisonMath.facilityAllowed(gov, PrisonMath.Facility.valueOf(t)))
            return "REFUSED: a " + t + " is not permitted under " + gov + " rules (Anarchist: JAIL only).";
        FacilityRec rec = newFacility("COMPANY", company.id(), mine == null ? null : mine.id(), t, actor.getLocation());
        UUID logFaction = rec.clientFaction != null ? rec.clientFaction : company.id();
        ledger(logFaction, "FACILITY", company.name() + " designated company " + t + " " + rec.id + " at " + rec.claimKey
                + " (operator holds bodies only — sentencing stays with the courts).");
        save();
        return "Company facility " + rec.id + " designated for " + company.name() + ": " + t + ", capacity "
                + PrisonMath.capacity(tierOf(rec)) + ". The company HOLDs — it never sentences.";
    }

    /**
     * Close a facility — refused while it still holds prisoners.
     * Authority gate (parity fix 1.1.2, audit V9): the same operating-
     * faction authority {@link #auditFacility} and {@link #suppressRiot}
     * require. The manager previously checked nothing at all, so the
     * text leg let ANY player close ANY empty facility while the GUI
     * presented closing as authority work.
     */
    public String closeFacility(String facilityId, Player actor) {
        FacilityRec f = data.facilityById(facilityId);
        if (f == null) return "No such facility.";
        UUID who = f.clientFaction != null ? f.clientFaction : f.ownerId;
        if (who == null || !isAuthority(factions.byId(who), actor.getUniqueId()))
            return "Only an authority of the operating faction may close facility " + f.id + ".";
        List<CustodyRec> held = heldIn(f.id);
        if (!held.isEmpty()) return "REFUSED: facility " + f.id + " still holds " + held.size() + " prisoner(s) — transfer or release them first.";
        f.status = "CLOSED";
        UUID logFaction = f.clientFaction != null ? f.clientFaction : f.ownerId;
        if (logFaction != null) ledger(logFaction, "FACILITY", actor.getName() + " closed facility " + f.id + " (" + f.tier + ").");
        save();
        return "Facility " + f.id + " closed.";
    }

    /** Assign a held body to a facility, capacity-checked against the tier (§J6). */
    public String assignCustody(String custodyId, String facilityId, Player actor) {
        CustodyRec cu = data.custodyById(custodyId);
        if (cu == null) return "No such custody record.";
        FacilityRec f = data.facilityById(facilityId);
        if (f == null) return "No such facility.";
        if (!"ACTIVE".equals(f.status)) return "Facility " + f.id + " is not active.";
        boolean holderAuth = isAuthority(factions.byId(cu.holderFaction), actor.getUniqueId());
        boolean operatorAuth = f.clientFaction != null && isAuthority(factions.byId(f.clientFaction), actor.getUniqueId());
        if (!holderAuth && !operatorAuth) return "Only an authority of the holding faction (or the facility operator) may assign custody.";
        int cap = PrisonMath.capacity(tierOf(f));
        int held = heldIn(f.id).size();
        if (held >= cap) return "REFUSED: facility " + f.id + " is full (" + held + "/" + cap + ").";
        cu.facilityId = f.id;
        ledger(cu.holderFaction, "CUSTODY", cu.subjectName + " assigned to facility " + f.id + " (" + f.tier + ") by " + actor.getName() + ".");
        save();
        return cu.subjectName + " assigned to " + f.id + " (" + (held + 1) + "/" + cap + ").";
    }

    /** Release a held body by authority of the holder (§J6 release paths run through here and the daily cycle). */
    public String releaseCustody(String custodyId, Player actor, String reason) {
        CustodyRec cu = data.custodyById(custodyId);
        if (cu == null) return "No such custody record.";
        if (!isAuthority(factions.byId(cu.holderFaction), actor.getUniqueId()))
            return "Only an authority of " + nameOf(cu.holderFaction) + " may release their prisoners.";
        if (!"HELD".equals(cu.status)) return cu.subjectName + " is not held (" + cu.status + ").";
        cu.status = "RELEASED";
        ledger(cu.holderFaction, "RELEASE", cu.subjectName + " released by " + actor.getName() + " — " + reason + ".");
        save();
        return cu.subjectName + " released.";
    }

    /**
     * Execute a prisoner (leader only). §J5/§28.4: this is the worst
     * atrocity class — deaths-ledgered, annals-posted, and a
     * grievance line goes on the holder's record.
     */
    public String executeCustody(String custodyId, Player actor) {
        CustodyRec cu = data.custodyById(custodyId);
        if (cu == null) return "No such custody record.";
        if (!isLeader(factions.byId(cu.holderFaction), actor.getUniqueId()))
            return "Only the leader of " + nameOf(cu.holderFaction) + " may order an execution.";
        if (!"HELD".equals(cu.status)) return cu.subjectName + " is not held (" + cu.status + ").";
        cu.status = "EXECUTED";
        deathLedger(cu.holderFaction, cu.subjectName, "EXECUTION");
        ledger(cu.holderFaction, "GRIEVANCE", "Executing the prisoner " + cu.subjectName + " is the worst atrocity class (§28.4) — ordered by " + actor.getName() + ".");
        ledger(cu.holderFaction, "EXECUTION", cu.subjectName + " executed in custody by order of " + actor.getName() + ".");
        annals(nameOf(cu.holderFaction) + " executes its prisoner " + cu.subjectName + ". The world will remember.");
        save();
        return cu.subjectName + " executed. It is on the deaths ledger, the annals, and your faction's grievance record — forever.";
    }

    // ------------------------------------------------------------------
    // §J6 purchase paths: ransom & commutation; the unofficial bribe
    // ------------------------------------------------------------------

    /** Prisoner VALUE model (§J6): rank, skills (Core absent-safe: 0), citizenship of the holder's enemy. */
    public double ransomQuote(CustodyRec c) {
        if (c == null) return 0;
        String rank = "";
        if (c.playerSubject) {
            UUID origin = parseUuid(c.originFaction);
            UUID subject = parseUuid(c.subjectKey);
            FactionsHook.FactionInfo of = origin == null ? null : factions.byId(origin);
            if (of != null && subject != null && subject.equals(of.leader())) rank = "leader-kin";
        }
        boolean enemyCitizen = c.originFaction != null && !c.originFaction.isBlank()
                && !c.originFaction.equals(String.valueOf(c.holderFaction));
        return PrisonMath.ransomValue(rank, 0, enemyCitizen, cfg("prisons.ransom-base", 150));
    }

    /** Pay a ransom: the payer's own money (Vault) to the holder's treasury; the body walks (RANSOMED). */
    public String payRansom(String custodyId, Player payer) {
        CustodyRec cu = data.custodyById(custodyId);
        if (cu == null) return "No such custody record.";
        if (!"HELD".equals(cu.status)) return cu.subjectName + " is not held (" + cu.status + ").";
        double quote = ransomQuote(cu);
        if (vault.balance(payer.getUniqueId()) < quote)
            return "Ransom for " + cu.subjectName + " is " + quote + " — you hold " + vault.balance(payer.getUniqueId()) + ".";
        if (!vault.withdraw(payer.getUniqueId(), quote)) return "The ransom payment failed.";
        if (!factions.treasuryDeposit(cu.holderFaction, quote)) {
            if (!vault.deposit(payer.getUniqueId(), quote))
                queuePayout("PLAYER", payer.getUniqueId().toString(), quote, null, "ransom treasury credit+refund failed");
            save();
            return "The holder's treasury could not be credited — ransom refunded (or queued loud); " + cu.subjectName + " is still held.";
        }
        cu.status = "RANSOMED";
        cu.ransomPaid = quote;
        ledger(cu.holderFaction, "RANSOM", cu.subjectName + " ransomed for " + quote + " by " + payer.getName() + ".");
        save();
        return cu.subjectName + " ransomed for " + quote + ". They walk.";
    }

    /**
     * Commutation quote (§J6), or -1 when the purchase is not
     * available: POWs ransom, they never commute; the government
     * gate ({@link PrisonMath#commutationAllowed} via the
     * constitution hook) refuses serious terms under Republic /
     * Collective rule. Price = the escalating per-day curve × the
     * government factor (Oligarchy 0.75).
     */
    public double commutationQuote(CustodyRec c) {
        if (c == null || !"HELD".equals(c.status)) return -1;
        if ("POW".equals(c.kind)) return -1;
        CaseRec linked = c.caseId == null || c.caseId.isBlank() ? null : data.caseById(c.caseId);
        boolean serious = linked != null && (severityOf(linked.severity) == JusticeMath.Severity.SERIOUS
                || severityOf(linked.severity) == JusticeMath.Severity.CAPITAL);
        String gov = govOf(c.holderFaction);
        boolean allowed = PrisonMath.commutationAllowed(gov, serious);
        try { allowed = allowed && factions.constitutionCommutationAllowed(c.holderFaction, serious); }
        catch (Exception ignored) { /* hook absent: the math gate still governs */ }
        if (!allowed) return -1;
        double remaining;
        if (c.playerSubject) {
            if (c.releaseAtMillis <= 0) return -1;
            remaining = (c.releaseAtMillis - System.currentTimeMillis()) / 86_400_000.0;
        } else {
            if (c.termEndDay < 0) return -1;
            double total = Math.max(0, c.termEndDay - c.capturedDay);
            double served = Math.max(0, today() - c.capturedDay);
            remaining = PrisonMath.termRemaining(total, served, c.goodBehavior, 0.25);
        }
        if (remaining <= 0) return 0;
        return Math.round(PrisonMath.commutationPrice(remaining, cfg("prisons.commutation-base-per-day", 40),
                cfg("prisons.commutation-escalation", 0.10)) * PrisonMath.commutationPriceFactor(gov) * 100.0) / 100.0;
    }

    /** Buy out the remaining term (official path): payer -> holder treasury, body released. Gazette-posted. */
    public String payCommutation(String custodyId, Player payer) {
        CustodyRec cu = data.custodyById(custodyId);
        if (cu == null) return "No such custody record.";
        double quote = commutationQuote(cu);
        if (quote < 0) return "Commutation is not available for " + cu.subjectName + " (POWs ransom; serious terms are not purchasable under this government).";
        if (vault.balance(payer.getUniqueId()) < quote)
            return "Commutation for " + cu.subjectName + " is " + quote + " — you hold " + vault.balance(payer.getUniqueId()) + ".";
        if (quote > 0 && !vault.withdraw(payer.getUniqueId(), quote)) return "The commutation payment failed.";
        if (quote > 0 && !factions.treasuryDeposit(cu.holderFaction, quote)) {
            if (!vault.deposit(payer.getUniqueId(), quote))
                queuePayout("PLAYER", payer.getUniqueId().toString(), quote, null, "commutation treasury credit+refund failed");
            save();
            return "The holder's treasury could not be credited — commutation refunded (or queued loud); the term stands.";
        }
        cu.status = "RELEASED";
        String line = cu.subjectName + "'s term was commuted for " + quote + " paid to " + nameOf(cu.holderFaction) + " by " + payer.getName() + ".";
        ledger(cu.holderFaction, "COMMUTATION", line);
        annals(line);
        save();
        return line;
    }

    // ------------------------------------------------------------------
    // §J6: escapes — a project, not a roll
    // ------------------------------------------------------------------

    /**
     * Start an escape project (player prisoners start their own;
     * citizens start autonomously in the daily cycle). Bribery is
     * NOT an escape start — it goes through {@link #bribeGuard}.
     */
    public String startEscape(String custodyId, Player prisoner, String method) {
        CustodyRec cu = data.custodyById(custodyId);
        if (cu == null) return "No such custody record.";
        if (!cu.subjectKey.equals(prisoner.getUniqueId().toString())) return "Only the prisoner may start their own escape.";
        if (!"HELD".equals(cu.status)) return "You are not held.";
        String m = norm(method);
        if (m.equals("bribe")) return "Bribery is not a project — offer the guard money directly (bribe action).";
        if (!PrisonMath.isEscapeMethod(m))
            return "Escape methods: tunnel, walkout, riot (bribery is separate).";
        if (!cu.escapeMethod.isBlank()) return "An escape project is already running (" + cu.escapeMethod + ").";
        cu.escapeMethod = up(m);
        cu.escapeProgress = 0;
        save();
        return "Escape project started: " + m + ". Progress is hidden from your captors; discovery means solitary and a longer term.";
    }

    /**
     * Offer a guard money (§J6, the unofficial door). Acceptance is
     * wage-discipline math — underpaid guards are bribable, feared
     * regimes' guards report. Accepted: the money is taken, the
     * project completes (walks out at the next cycle), and the
     * facility's corruption rises. Reported: corruption still rises
     * a little, the player's term is enhanced, and the attempt is
     * the §29-recorded bribery — an offense record against the
     * briber in the HOLDER faction when its code carries the article.
     */
    public String bribeGuard(String custodyId, Player prisoner, double amount) {
        CustodyRec cu = data.custodyById(custodyId);
        if (cu == null) return "No such custody record.";
        if (!cu.subjectKey.equals(prisoner.getUniqueId().toString())) return "Only the prisoner may bribe their guard.";
        if (!"HELD".equals(cu.status)) return "You are not held.";
        if (amount <= 0) return "Name a real amount.";
        if (vault.balance(prisoner.getUniqueId()) < amount) return "You do not hold " + amount + ".";
        FacilityRec f = cu.facilityId == null || cu.facilityId.isBlank() ? null : data.facilityById(cu.facilityId);
        double roll = ThreadLocalRandom.current().nextDouble();
        boolean accepted = PrisonMath.bribeAccepted(amount, cfg("prisons.guard-wage", 20),
                cfg("prisons.guard-wage-satisfaction", 0.5), false, govOf(cu.holderFaction), roll);
        if (accepted) {
            if (!vault.withdraw(prisoner.getUniqueId(), amount)) return "The payment failed — the guard keeps his hands clean.";
            // 1.1.15: the bribe lands in the facility guard purse, never burned.
            data.creditFund("guard:" + (f != null ? f.id : cu.holderFaction), amount);
            cu.escapeMethod = "BRIBE";
            cu.escapeProgress = 100;
            if (f != null) f.corruption = Math.min(1.0, f.corruption + 0.2);
            ledger(cu.holderFaction, "BRIBERY", cu.subjectName + " bribed a guard (" + amount + ", paid into the guard purse) — the door opens at shift change.");
            save();
            return "The guard looks away. You walk at the next shift change — the money is gone either way.";
        }
        if (f != null) f.corruption = Math.min(1.0, f.corruption + 0.05);
        if (cu.playerSubject && cu.releaseAtMillis > 0)
            cu.releaseAtMillis += (long) (cfgI("prisons.escape-enhancement-minutes", 30) / 2) * 60_000L;
        ledger(cu.holderFaction, "BRIBERY", "Bribery attempt recorded: " + cu.subjectName + " offered " + amount + " and was REPORTED.");
        recordOffense(cu.holderFaction, cu.subjectKey, cu.subjectName, "bribery", 1, 0.5, 1, "guard report");
        save();
        return "The guard reports you. The bribery attempt is on your record, your term is enhanced, and the facility's corruption file grows.";
    }

    /** Leader audit (§J6): costs money from the treasury, resets corruption, stamps the audit day. */
    public String auditFacility(String facilityId, Player actor) {
        FacilityRec f = data.facilityById(facilityId);
        if (f == null) return "No such facility.";
        UUID who = f.clientFaction != null ? f.clientFaction : f.ownerId;
        if (who == null || !isAuthority(factions.byId(who), actor.getUniqueId()))
            return "Only an authority of the operating faction may audit facility " + f.id + ".";
        double cost = cfg("prisons.audit-cost", 100);
        if (factions.treasuryBalance(who) < cost || !factions.treasuryWithdraw(who, cost))
            return "An audit costs " + cost + " from the treasury — " + nameOf(who) + " cannot cover it.";
        data.creditFund("auditors:" + who, cost); // 1.1.15: auditors are paid, never burned
        f.corruption = 0;
        f.lastAuditDay = today();
        ledger(who, "AUDIT", actor.getName() + " audited facility " + f.id + " — corruption reset, guard morale dips. Audit fee " + cost + " paid to the auditors' fund.");
        save();
        return "Facility " + f.id + " audited: corruption reset to 0 (fee paid to the auditors). The guards stand a little straighter, and like it a little less.";
    }

    /**
     * Suppress a riot (§J6): FEED pays the food bill and ends it;
     * CONCEDE grants labor terms (pressure × 0.4); FORCE rolls a
     * death chance per prisoner — deaths are ledgered, always.
     */
    public String suppressRiot(String facilityId, Player actor, String mode) {
        FacilityRec f = data.facilityById(facilityId);
        if (f == null) return "No such facility.";
        UUID who = f.clientFaction != null ? f.clientFaction : f.ownerId;
        if (who == null || !isAuthority(factions.byId(who), actor.getUniqueId()))
            return "Only an authority of the operating faction may act on facility " + f.id + ".";
        // The suppression floor (parity fix 1.1.2, audit V11): the GUI offered
        // suppression only past the floor while text acted at any pressure —
        // FORCE at 0% rolled prisoner deaths over no riot at all. One floor, here.
        if (!PrisonMath.riotSuppressible(f.riotPressure))
            return "There is no riot to suppress at facility " + f.id + " — pressure is at "
                    + Math.round(f.riotPressure * 100) + "% (suppression acts above "
                    + Math.round(PrisonMath.RIOT_SUPPRESSION_FLOOR * 100) + "%).";
        List<CustodyRec> held = heldIn(f.id);
        String m = up(mode);
        switch (m) {
            case "FEED" -> {
                double cost = cfg("prisons.food-price-per-prisoner-day", 6) * held.size() * 2;
                if (cost > 0 && (factions.treasuryBalance(who) < cost || !factions.treasuryWithdraw(who, cost)))
                    return "Feeding " + held.size() + " prisoners costs " + cost + " — the treasury cannot cover it.";
                // 1.1.15: food seller = the jurisdiction works fund (documented recipient).
                if (cost > 0) data.creditFund("works:" + who, cost);
                f.riotPressure = 0;
                f.fedToday = true;
                ledger(who, "RIOT", "Riot at " + f.id + " suppressed by FEEDING (" + cost + " paid to the jurisdiction works fund, the food seller).");
                save();
                return "The prisoners are fed. The riot dies with full bellies.";
            }
            case "CONCEDE" -> {
                f.laborTermsConceded = true;
                f.riotPressure = Math.round(f.riotPressure * 0.4 * 1000.0) / 1000.0;
                ledger(who, "RIOT", "Riot at " + f.id + " suppressed by CONCEDING labor terms.");
                save();
                return "Labor terms conceded. Pressure falls — and the concession is on the record.";
            }
            case "FORCE" -> {
                int deaths = 0;
                for (CustodyRec cu : held) {
                    if (ThreadLocalRandom.current().nextDouble() < cfg("prisons.riot-force-death-chance", 0.25)) {
                        cu.status = "DIED";
                        f.deathsInCustody++;
                        deaths++;
                        deathLedger(cu.holderFaction, cu.subjectName, "RIOT_SUPPRESSION");
                    }
                }
                f.riotPressure = 0.2;
                ledger(who, "RIOT", "Riot at " + f.id + " suppressed by FORCE — " + deaths + " prisoner death(s), all ledgered.");
                annals("A riot at " + nameOf(who) + "'s " + f.tier + " is put down by force — " + deaths + " prisoner(s) die. The deaths are on the ledger.");
                save();
                return "Force ends the riot. " + deaths + " prisoner(s) died — every death ledgered with its cause.";
            }
            default -> {
                return "Riot suppression modes: FEED, CONCEDE, FORCE.";
            }
        }
    }

    // ------------------------------------------------------------------
    // §J8: pardons & amnesty
    // ------------------------------------------------------------------

    /** Leader pardon (leader only). Pardoning an atrocity-linked prisoner spikes grievance — publicly. */
    public String pardonCustody(String custodyId, Player leader) {
        CustodyRec cu = data.custodyById(custodyId);
        if (cu == null) return "No such custody record.";
        if (!isLeader(factions.byId(cu.holderFaction), leader.getUniqueId()))
            return "The pardon power belongs to the leader of " + nameOf(cu.holderFaction) + " alone.";
        if (!"HELD".equals(cu.status)) return cu.subjectName + " is not held (" + cu.status + ").";
        CaseRec linked = cu.caseId == null || cu.caseId.isBlank() ? null : data.caseById(cu.caseId);
        boolean atrocity = linked != null && "murder-of-civilian".equals(linked.offenseId);
        boolean voided = true;
        if (linked != null && linked.offenseRecId != null && !linked.offenseRecId.isBlank()) {
            OffenseRec lo = data.offenseById(linked.offenseRecId);
            if (lo != null) voided = voidSharedWarrant(lo); // §J15: the pardon VOIDs the shared warrant
        }
        cu.status = "RELEASED";
        ledger(cu.holderFaction, "PARDON", leader.getName() + " pardons " + cu.subjectName + ".");
        if (!voided) // §J15 fix J-2: the failed void is on the record, never silent
            ledger(cu.holderFaction, "PARDON_VOID_FAILED", "The shared warrant for " + cu.subjectName
                    + " could NOT be voided — the shared post is unreachable; it still stands cross-server.");
        if (atrocity) {
            ledger(cu.holderFaction, "GRIEVANCE", "Pardoning " + cu.subjectName + ", held for the murder of a civilian, spikes grievance against " + nameOf(cu.holderFaction) + ".");
            annals(leader.getName() + " pardons " + cu.subjectName + " — held for the murder of a civilian. Grievance spikes.");
        }
        save();
        return cu.subjectName + " pardoned and released." + (atrocity ? " The offense was public: grievance spikes, and the annals carry it." : "")
                + (!voided ? " WARNING: the shared warrant could NOT be voided (shared post unreachable) — it still stands cross-server until the void lands." : "");
    }

    /** General amnesty (leader only): MINOR/MODERATE custody walks, cases close FINAL as amnestied. A gazette event. */
    public String amnesty(Player leader) {
        FactionsHook.FactionInfo f = factions.factionOf(leader.getUniqueId());
        if (f == null) return "You hold no faction.";
        if (!isLeader(f, leader.getUniqueId())) return "A general amnesty is the leader's proclamation alone.";
        int freed = 0, voidFailed = 0;
        for (CustodyRec cu : data.custodyHeldBy(f.id())) {
            if (!"HELD".equals(cu.status)) continue;
            CaseRec linked = cu.caseId == null || cu.caseId.isBlank() ? null : data.caseById(cu.caseId);
            if (linked == null) continue;
            JusticeMath.Severity sev = severityOf(linked.severity);
            if (sev != JusticeMath.Severity.MINOR && sev != JusticeMath.Severity.MODERATE) continue;
            cu.status = "RELEASED";
            if (linked.offenseRecId != null && !linked.offenseRecId.isBlank()) {
                OffenseRec lo = data.offenseById(linked.offenseRecId);
                if (lo != null && !voidSharedWarrant(lo)) voidFailed++; // §J15: amnesty VOIDs the shared warrant (J-2: failures counted + reported, never silent)
            }
            linked.state = "FINAL";
            linked.sentenceKind = "NONE";
            linked.decidedBy = leader.getName() + " (amnesty)";
            linked.decidedAtMillis = System.currentTimeMillis();
            freed++;
        }
        ledger(f.id(), "AMNESTY", leader.getName() + " proclaims a general amnesty — " + freed + " minor/moderate prisoner(s) freed.");
        if (voidFailed > 0) // §J15 fix J-2: failed voids are ledgered + reported, never silent
            ledger(f.id(), "AMNESTY_VOID_FAILED", voidFailed + " shared warrant(s) could NOT be voided — the shared post is unreachable; they still stand cross-server.");
        annals(nameOf(f.id()) + " proclaims a GENERAL AMNESTY — " + freed + " prisoner(s) walk free.");
        save();
        return "Amnesty proclaimed: " + freed + " minor/moderate prisoner(s) freed, their cases closed."
                + (voidFailed > 0 ? " WARNING: " + voidFailed + " shared warrant void(s) did NOT happen (shared post unreachable) — those warrants still stand cross-server." : "");
    }

    // ------------------------------------------------------------------
    // §J6 negotiation: petitions & parole oaths
    // ------------------------------------------------------------------

    /**
     * File a petition from the release panel (§J6 NEGOTIATION):
     * channels OWN_FACTION / CAPTOR / FAITH (FAITH needs ArgutusFaith
     * present), kinds PAYMENT / LABOR_PLEDGE / INFO_OFFER /
     * PAROLE_OATH / EXCHANGE / RELEASE. The subject's petition
     * credibility (oath-break discounted, §J6) is shown in the result
     * — reputation is a currency and everyone can see the exchange rate.
     */
    public String createPetition(String custodyId, Player from, String channel, String kind, double amount, String text) {
        CustodyRec cu = data.custodyById(custodyId);
        if (cu == null) return "No such custody record.";
        if (!"HELD".equals(cu.status)) return cu.subjectName + " is not held.";
        String ch = up(channel), k = up(kind);
        if (!ch.equals("OWN_FACTION") && !ch.equals("CAPTOR") && !ch.equals("FAITH"))
            return "Petition channels: OWN_FACTION, CAPTOR, FAITH.";
        if (!k.equals("PAYMENT") && !k.equals("LABOR_PLEDGE") && !k.equals("INFO_OFFER")
                && !k.equals("PAROLE_OATH") && !k.equals("EXCHANGE") && !k.equals("RELEASE"))
            return "Petition kinds: PAYMENT, LABOR_PLEDGE, INFO_OFFER, PAROLE_OATH, EXCHANGE, RELEASE.";
        if (ch.equals("FAITH") && !faith.available())
            return "The FAITH channel needs ArgutusFaith — no priesthood is listening on this server.";
        PetitionRec p = new PetitionRec();
        p.id = "PT-" + (++data.petitionSeq);
        p.custodyId = cu.id;
        p.holderFaction = cu.holderFaction;
        p.channel = ch;
        p.kind = k;
        p.amount = amount;
        p.text = text == null ? "" : text;
        p.status = "PENDING";
        p.createdDay = today();
        data.petitions.add(p);
        double cred = PrisonMath.petitionCredibility(data.oathBreaks.getOrDefault(cu.subjectKey, 0));
        ledger(cu.holderFaction, "PETITION", cu.subjectName + " petitions via " + ch + " (" + k
                + (amount > 0 ? ", " + amount : "") + ") — credibility " + cred + ".");
        save();
        return "Petition " + p.id + " filed (" + ch + " / " + k + "). Petitioner credibility: " + cred
                + (cred < 1.0 ? " — oath-breaks discount every future petition, server-wide." : ".");
    }

    /**
     * Who may answer a petition — the channel rule, stated once
     * (full-audit fix FA-J8): CAPTOR petitions are answered by the
     * holder's authority, OWN_FACTION by the subject's home authority,
     * FAITH by any authority (holder, home, or the viewer's own).
     * respondPetition enforces it at execution; the custody panel
     * renders its accept/refuse buttons by this same predicate — the
     * render previously keyed on holder-faction authority alone, so
     * home-faction and faith-channel answerers the manager admits saw
     * read-only rows (the PD-3 shape, one panel over).
     */
    public boolean mayAnswerPetition(PetitionRec p, Player viewer) {
        if (p == null || viewer == null) return false;
        CustodyRec cu = data.custodyById(p.custodyId);
        if (cu == null) return false;
        UUID origin = parseUuid(cu.originFaction);
        return switch (p.channel) {
            case "CAPTOR" -> isAuthority(factions.byId(cu.holderFaction), viewer.getUniqueId());
            case "OWN_FACTION" -> origin != null && isAuthority(factions.byId(origin), viewer.getUniqueId());
            default -> isAuthority(factions.byId(cu.holderFaction), viewer.getUniqueId())
                    || (origin != null && isAuthority(factions.byId(origin), viewer.getUniqueId()))
                    || isAuthority(factions.factionOf(viewer.getUniqueId()), viewer.getUniqueId());
        };
    }

    /**
     * Answer a petition. Who may answer follows the channel: CAPTOR
     * petitions are answered by the holder's authority, OWN_FACTION
     * by the subject's home authority, FAITH by any authority.
     * Accept effects by kind: PAYMENT settles as a ransom deal at
     * the petition amount (origin treasury -> holder treasury);
     * LABOR_PLEDGE / PAROLE_OATH release under a sworn oath;
     * EXCHANGE releases both named bodies; RELEASE simply releases;
     * INFO_OFFER is accepted onto the record (the information is
     * the payment — release stays the captor's choice).
     */
    public String respondPetition(String petitionId, Player responder, boolean accept) {
        PetitionRec p = data.petitionById(petitionId);
        if (p == null) return "No such petition.";
        if (!"PENDING".equals(p.status)) return "Petition " + p.id + " is already " + p.status + ".";
        CustodyRec cu = data.custodyById(p.custodyId);
        if (cu == null) return "The custody behind petition " + p.id + " is gone.";
        UUID origin = parseUuid(cu.originFaction);
        if (!mayAnswerPetition(p, responder)) return "You hold no authority that may answer a " + p.channel + " petition.";
        if (!accept) {
            p.status = "REFUSED";
            ledger(cu.holderFaction, "PETITION", "Petition " + p.id + " (" + p.kind + " for " + cu.subjectName + ") REFUSED by " + responder.getName() + ".");
            save();
            return "Petition " + p.id + " refused. The refusal is on the record.";
        }
        switch (p.kind) {
            case "PAYMENT" -> {
                if (origin == null) return "PAYMENT needs the petitioner's home faction treasury — none is recorded.";
                double moved = moveTreasury(origin, cu.holderFaction, p.amount);
                if (moved < p.amount) {
                    // 1.1.15: a refused deal refunds the partial take in full.
                    if (moved > 0) {
                        double back = moveTreasury(cu.holderFaction, origin, moved);
                        if (back < moved) queuePayout("FACTION", origin.toString(), moved - back, cu.holderFaction,
                                "petition partial-take refund shortfall");
                    }
                    save();
                    return nameOf(origin) + "'s treasury could only cover " + moved + " of " + p.amount
                            + " — the deal fails and the partial payment was refunded.";
                }
                cu.status = "RANSOMED";
                cu.ransomPaid = p.amount;
                p.status = "ACCEPTED";
                ledger(cu.holderFaction, "PETITION", "Petition " + p.id + " ACCEPTED: " + cu.subjectName + " ransomed by deal for " + p.amount + ".");
            }
            case "LABOR_PLEDGE", "PAROLE_OATH" -> {
                cu.status = "RELEASED";
                OathRec o = new OathRec();
                o.subjectKey = cu.subjectKey;
                o.subjectName = cu.subjectName;
                o.captorFaction = cu.holderFaction;
                o.terms = p.text;
                o.swornDay = today();
                o.expiresDay = today() + 30;
                o.broken = false;
                data.oaths.add(o);
                p.status = "ACCEPTED";
                ledger(cu.holderFaction, "PETITION", "Petition " + p.id + " ACCEPTED: " + cu.subjectName
                        + " released under oath (" + p.kind + ") until day " + o.expiresDay + ".");
            }
            case "EXCHANGE" -> {
                String otherId = p.text == null ? "" : p.text.trim().split("\\s+")[0];
                CustodyRec other = data.custodyById(otherId);
                if (other == null || !"HELD".equals(other.status) || other.holderFaction.equals(cu.holderFaction))
                    return "EXCHANGE needs the other custody's id in the petition text — '" + otherId + "' is not a body held by the other side.";
                cu.status = "EXCHANGED";
                other.status = "EXCHANGED";
                p.status = "ACCEPTED";
                ledger(cu.holderFaction, "EXCHANGE", cu.subjectName + " exchanged for " + other.subjectName + " (petition " + p.id + ").");
                annals(cu.subjectName + " and " + other.subjectName + " are exchanged between " + nameOf(cu.holderFaction)
                        + " and " + nameOf(other.holderFaction) + ".");
            }
            case "RELEASE" -> {
                cu.status = "RELEASED";
                p.status = "ACCEPTED";
                ledger(cu.holderFaction, "PETITION", "Petition " + p.id + " ACCEPTED: " + cu.subjectName + " released outright.");
            }
            default -> { // INFO_OFFER
                p.status = "ACCEPTED";
                ledger(cu.holderFaction, "PETITION", "Petition " + p.id + " ACCEPTED: " + cu.subjectName
                        + "'s information offer is taken onto the record; release remains the captor's choice.");
            }
        }
        save();
        return "Petition " + p.id + " accepted — " + cu.subjectName + ": " + cu.status + ".";
    }

    /** Swear a parole oath (§J6): the prisoner walks under sworn terms, 30 days, ledgered. */
    public String swearParoleOath(String custodyId, Player prisoner, String terms) {
        CustodyRec cu = data.custodyById(custodyId);
        if (cu == null) return "No such custody record.";
        if (!cu.subjectKey.equals(prisoner.getUniqueId().toString())) return "Only the prisoner may swear their own parole oath.";
        if (!"HELD".equals(cu.status)) return "You are not held.";
        cu.status = "RELEASED";
        OathRec o = new OathRec();
        o.subjectKey = cu.subjectKey;
        o.subjectName = cu.subjectName;
        o.captorFaction = cu.holderFaction;
        o.terms = terms == null ? "" : terms;
        o.swornDay = today();
        o.expiresDay = today() + 30;
        o.broken = false;
        data.oaths.add(o);
        ledger(cu.holderFaction, "OATH", cu.subjectName + " swears a parole oath: \"" + o.terms + "\" — expires day " + o.expiresDay + ".");
        save();
        return "Oath sworn. You walk — under terms, until day " + o.expiresDay + ". Breaking it is ledgered dishonor, everywhere, forever.";
    }

    /**
     * Record an oath-break (§J6): ledgered dishonor — infamy-lite, and
     * every future petition is discounted. AUTHORITY GATE (1.1.8,
     * shipped-code audit NEW-1): the oath was sworn TO its captor
     * faction, so only an authority of THAT faction — the counterparty
     * whose officers witness the sworn terms, the same holder-side
     * authority that gates custody acts on the record the oath came
     * from — may ledger its breaking ({@link PrisonMath#oathBreakRecordable}).
     * Pre-1.1.8 any player could brand any oath-holder from either leg.
     */
    public String recordOathBreak(String subjectKey, Player actor) {
        OathRec o = data.oathOf(subjectKey);
        boolean captorAuthority = o != null
                && isAuthority(factions.byId(o.captorFaction), actor.getUniqueId());
        if (!PrisonMath.oathBreakRecordable(o != null, o != null && o.broken, captorAuthority)) {
            if (o == null) return "No oath on record for that subject.";
            if (o.broken) return o.subjectName + "'s oath is already recorded broken.";
            return "Only an authority of " + nameOf(o.captorFaction)
                    + " — the faction this oath was sworn to — may record its breaking (§J6).";
        }
        o.broken = true;
        int breaks = data.oathBreaks.merge(subjectKey, 1, Integer::sum);
        String line = o.subjectName + " BREAKS their parole oath to " + nameOf(o.captorFaction)
                + " (infamy +" + PrisonMath.oathBreakInfamy() + "; petition credibility now "
                + PrisonMath.petitionCredibility(breaks) + "). Recorded by " + actor.getName() + ".";
        ledger(o.captorFaction, "OATH-BREAK", line);
        annals(line);
        save();
        return line;
    }

    // ------------------------------------------------------------------
    // §J13: private prisons — companies HOLD, never sentence
    // ------------------------------------------------------------------

    /**
     * Sign a private-prison contract (client leader only). The
     * constitution gate runs first
     * ({@link JusticeMath#privatePrisonAllowed} + the constitution
     * hook — Collective bans outright, a Republic with the ban
     * article winds contracts down). The result states the hard
     * line out loud: the company HOLDs bodies; sentencing stays
     * with the faction's courts, always.
     */
    public String signContract(Player leader, String companyNameOrUuid, double perDiem) {
        FactionsHook.FactionInfo f = factions.factionOf(leader.getUniqueId());
        if (f == null) return "You hold no faction.";
        if (!isLeader(f, leader.getUniqueId())) return "Only the faction leader signs a corrections contract.";
        CompaniesHook.CompanyInfo company = null;
        UUID cid = parseUuid(companyNameOrUuid);
        if (cid != null) company = companies.byId(cid);
        if (company == null) company = companies.byName(companyNameOrUuid);
        if (company == null) return "No such company: " + companyNameOrUuid;
        LawCodeRec code = lawCodeOf(f.id());
        boolean allowed = JusticeMath.privatePrisonAllowed(f.governmentId(), code.privatePrisonBan);
        try { allowed = allowed && factions.constitutionPrivatePrisonAllowed(f.id(), code.privatePrisonBan); }
        catch (Exception ignored) { /* hook absent: the math gate still governs */ }
        if (!allowed)
            return "REFUSED: " + f.name() + "'s constitution forbids private imprisonment"
                    + (code.privatePrisonBan ? " (its law code carries the ban article)" : "") + ".";
        double rate = perDiem > 0 ? perDiem : cfg("private.per-diem-default", 20);
        ContractRec ct = new ContractRec();
        ct.id = "CT-" + (++data.contractSeq);
        ct.factionId = f.id();
        ct.companyId = company.id();
        ct.companyName = company.name();
        ct.perDiem = rate;
        ct.sinceDay = today();
        ct.lastInspectionDay = today();
        ct.status = "ACTIVE";
        ct.deaths = 0;
        ct.escapes = 0;
        data.contracts.add(ct);
        ledger(f.id(), "CONTRACT", f.name() + " signs corrections contract " + ct.id + " with " + company.name()
                + " at " + rate + "/prisoner/day. The company HOLDs — it never sentences.");
        save();
        return "Contract " + ct.id + " signed with " + company.name() + " at " + rate + "/prisoner/day. "
                + "NOTE: companies HOLD, never sentence — JusticeMath.companyMaySentence is a hard false, in contract and in code.";
    }

    /** Inspect a contract (§J13): the ledgers are the truth — deaths, escapes, and the bid penalty they carry everywhere. */
    public String inspectContract(String contractId, Player inspector) {
        ContractRec ct = data.contractById(contractId);
        if (ct == null) return "No such contract.";
        if (!isAuthority(factions.byId(ct.factionId), inspector.getUniqueId()))
            return "Only an authority of the client faction may inspect contract " + ct.id + ".";
        int deaths = 0, escapes = 0;
        for (FacilityRec fac : data.facilities) {
            if (!"COMPANY".equals(fac.operatorKind) || !ct.companyId.equals(fac.ownerId)) continue;
            if (ct.factionId != null && !ct.factionId.equals(fac.clientFaction)) continue;
            deaths += fac.deathsInCustody;
            escapes += fac.escapes;
        }
        ct.deaths = deaths;
        ct.escapes = escapes;
        ct.lastInspectionDay = today();
        double penalty = JusticeMath.correctionsBidPenalty(deaths, escapes);
        String scandal = "";
        if (deaths >= 3) {
            ct.status = "CURE";
            scandal = " Deaths in custody have reached " + deaths + " — the contract enters CURE and the scandal is ledgered.";
            ledger(ct.factionId, "SCANDAL", ct.companyName + "'s contract " + ct.id + " enters CURE: " + deaths
                    + " deaths in custody on inspection by " + inspector.getName() + ".");
            annals("Inspection of " + ct.companyName + "'s prisons finds " + deaths + " deaths in custody — the contract enters CURE.");
        }
        ledger(ct.factionId, "INSPECTION", inspector.getName() + " inspected contract " + ct.id + " (" + ct.companyName
                + "): deaths " + deaths + ", escapes " + escapes + ", bid penalty factor " + penalty + ".");
        save();
        return "Contract " + ct.id + " (" + ct.companyName + "): deaths in custody " + deaths + ", escapes " + escapes
                + ", corrections bid penalty ×" + penalty + " on all future bids." + scandal;
    }

    /** Terminate a contract (client leader): held bodies transfer to the faction's own facilities, or to transit (""). */
    public String terminateContract(String contractId, Player actor) {
        ContractRec ct = data.contractById(contractId);
        if (ct == null) return "No such contract.";
        if (!isLeader(factions.byId(ct.factionId), actor.getUniqueId()))
            return "Only the client faction's leader may terminate contract " + ct.id + ".";
        String ownFacility = "";
        for (FacilityRec fac : data.facilities)
            if ("FACTION".equals(fac.operatorKind) && "ACTIVE".equals(fac.status) && ct.factionId.equals(fac.clientFaction)) { ownFacility = fac.id; break; }
        int moved = 0;
        for (FacilityRec fac : data.facilities) {
            if (!"COMPANY".equals(fac.operatorKind) || !ct.companyId.equals(fac.ownerId)) continue;
            for (CustodyRec cu : heldIn(fac.id)) { cu.facilityId = ownFacility; moved++; }
        }
        ct.status = "TERMINATED";
        ledger(ct.factionId, "CONTRACT", "Contract " + ct.id + " with " + ct.companyName + " TERMINATED by " + actor.getName()
                + " — " + moved + " prisoner(s) transferred to " + (ownFacility.isEmpty() ? "faction transit" : "facility " + ownFacility) + ".");
        save();
        return "Contract " + ct.id + " terminated. " + moved + " prisoner(s) transferred"
                + (ownFacility.isEmpty() ? " to faction transit (no own facility active)." : " to facility " + ownFacility + ".");
    }

    // ------------------------------------------------------------------
    // §J5/J8: the rap sheet — records persist; expungement only via pardon/amnesty
    // ------------------------------------------------------------------

    /** Every offense, case (MACHINE-SENTENCED and wrongful flags shown), custody episode and oath for one subject. */
    public List<String> rapSheet(String subjectKey) {
        List<String> lines = new ArrayList<>();
        for (OffenseRec o : data.offenses) if (subjectKey.equals(o.offenderKey))
            lines.add("OFFENSE " + o.id + " — " + LawMath.label(o.offenseId) + " in " + nameOf(o.faction)
                    + ", evidence " + evidenceOf(o) + ", status " + o.status + (o.bounty > 0 ? ", bounty " + o.bounty : ""));
        for (CaseRec c : data.cases) if (subjectKey.equals(c.accusedKey))
            lines.add("CASE " + c.id + " — " + LawMath.label(c.offenseId) + " (" + c.severity + "), state " + c.state
                    + (c.verdict.isBlank() ? "" : ", verdict " + c.verdict)
                    + (c.sentenceKind.equals("NONE") ? "" : ", sentence " + c.sentenceKind)
                    + (c.machineSentenced ? " [MACHINE-SENTENCED " + c.fallbackBranch + "]" : "")
                    + (c.wrongful ? " [WRONGFUL]" : "")
                    + (c.prosecutorStain.isBlank() ? "" : " [stain: " + c.prosecutorStain + "]")
                    + (c.probationUntilDay >= today() && !c.probationKind.isBlank() ? " [ON PROBATION until day " + c.probationUntilDay + "]" : ""));
        for (CustodyRec cu : data.custody) if (subjectKey.equals(cu.subjectKey))
            lines.add("CUSTODY " + cu.id + " — " + cu.kind + " held by " + nameOf(cu.holderFaction)
                    + " since day " + cu.capturedDay + ", status " + cu.status
                    + (cu.escapeAttempts > 0 ? ", escape attempts " + cu.escapeAttempts : "")
                    + (cu.ransomPaid > 0 ? ", ransomed for " + cu.ransomPaid : ""));
        OathRec o = data.oathOf(subjectKey);
        if (o != null)
            lines.add("OATH — sworn to " + nameOf(o.captorFaction) + " day " + o.swornDay + ", expires day " + o.expiresDay
                    + (o.broken ? " [BROKEN — dishonor ledgered]" : "") + ": \"" + o.terms + "\"");
        int breaks = data.oathBreaks.getOrDefault(subjectKey, 0);
        if (breaks > 0) lines.add("OATH-BREAKS: " + breaks + " — petition credibility " + PrisonMath.petitionCredibility(breaks) + ".");
        if (lines.isEmpty()) lines.add("No record. A clean sheet — so far.");
        return lines;
    }

    /** One-line admin status: the whole system's vital signs. */
    public String statusLine() {
        long openOff = data.offenses.stream().filter(o -> "OPEN".equals(o.status)).count();
        long warrants = data.offenses.stream().filter(o -> "WARRANT".equals(o.status)).count();
        long openCases = data.cases.stream().filter(c -> "OPEN".equals(c.state) || "AWAITING_HUMAN".equals(c.state)).count();
        long machine = data.cases.stream().filter(c -> "MACHINE_SENTENCED".equals(c.state) || "UNDER_REVIEW".equals(c.state)).count();
        long combatPending = data.bouts.stream().filter(b -> b.isActive() && !"SCHEDULED".equals(b.state)).count();
        long combatScheduled = data.bouts.stream().filter(b -> "SCHEDULED".equals(b.state)).count();
        long held = data.custody.stream().filter(c -> "HELD".equals(c.status)).count();
        long facs = data.facilities.stream().filter(f -> "ACTIVE".equals(f.status)).count();
        long contracts = data.contracts.stream().filter(c -> "ACTIVE".equals(c.status)).count();
        return "Justice: " + data.lawCodes.size() + " law codes | offenses " + data.offenses.size()
                + " (" + openOff + " open, " + warrants + " warrant) | cases " + data.cases.size()
                + " (" + openCases + " awaiting, " + machine + " machine/review) | custody held " + held
                + " | facilities " + facs + " | contracts " + contracts
                + " | combat: " + combatPending + " demand(s) pending, " + combatScheduled + " bout(s) scheduled (§J14)"
                + " | ledger " + data.ledger.size() + " lines, deaths ledger " + data.deathsLedger.size()
                + " | §J15 shared=" + (crossEnabled ? (sharedUp() ? "UP" : "DOWN-DEGRADED") : "disabled")
                + " server=" + serverId
                + (sharedUp() ? " sharedWarrants=" + this.warrants.scanWarrants().size() + " quarantined=" + this.warrants.quarantined() : "")
                + " | §J17 lawShards=" + (lawsUp() ? "UP" : "DOWN-LOCAL") + " migrated=" + data.lawShardsMigrated
                + (lawsUp() ? " shardCodes=" + lawShards.scanCodes().size() + " quarantined=" + lawShards.quarantined() : "") + ".";
    }

    // ------------------------------------------------------------------
    // Scheduler: the house 1-minute timer — daily watermark, player-term
    // releases, and player confinement to the facility anchor (§J6).
    // ------------------------------------------------------------------

    public void startScheduler() {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            try {
                var nowZ = java.time.ZonedDateTime.now(dayZone);
                String todayStr = LocalDate.now(dayZone).toString();
                if (!todayStr.equals(data.lastDailyDate) && !nowZ.toLocalTime().isBefore(dayReset)) {
                    // Audit sweep 1.1.1 (MED-7): the watermark is stamped
                    // ONLY after the cycle body succeeds. Before 1.1.1 it
                    // was assigned first, so an exception mid-cycle (or a
                    // dead Factions hook failing the body) converted a
                    // transient failure into a permanently skipped day.
                    try {
                        runDailyCycle();
                        data.lastDailyDate = todayStr;
                        save();
                    } catch (Exception cycleEx) {
                        plugin.getLogger().warning("Justice daily cycle failed (" + cycleEx.getMessage()
                                + ") - day NOT marked done; will retry on the next minute tick.");
                    }
                }
            } catch (Exception e) {
                plugin.getLogger().warning("Justice daily check failed: " + e.getMessage());
            }
            try { processPlayerTerms(); } catch (Exception e) {
                plugin.getLogger().warning("Justice player-term check failed: " + e.getMessage());
            }
            try { processConfinement(); } catch (Exception e) {
                plugin.getLogger().warning("Justice confinement check failed: " + e.getMessage());
            }
        }, 1200L, 1200L);
    }

    /** Player terms are real-time and offline time counts (§J5): release the minute the term is served. */
    private void processPlayerTerms() {
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (CustodyRec cu : data.custody) {
            if (!cu.playerSubject || !"HELD".equals(cu.status) || cu.releaseAtMillis <= 0) continue;
            if (!PrisonMath.playerTermServed(now, cu.releaseAtMillis)) continue;
            cu.status = "RELEASED";
            ledger(cu.holderFaction, "RELEASE", cu.subjectName + "'s term is served — released on time, automatically.");
            notifyPlayer(cu.subjectKey, "Your term is served. You are released.");
            changed = true;
        }
        if (changed) save();
    }

    /** Boundary confinement (§J6): an online player prisoner straying past the radius (+2 slack) is returned to the anchor. */
    private void processConfinement() {
        double radius = cfg("prisons.confinement-radius", 12) + 2;
        long now = System.currentTimeMillis();
        for (CustodyRec cu : data.custody) {
            if (!cu.playerSubject || !"HELD".equals(cu.status)) continue;
            if (cu.facilityId == null || cu.facilityId.isBlank()) continue;
            FacilityRec f = data.facilityById(cu.facilityId);
            if (f == null || !"ACTIVE".equals(f.status)) continue;
            UUID id = parseUuid(cu.subjectKey);
            if (id == null) continue;
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            World w = Bukkit.getWorld(f.world);
            if (w == null) continue;
            Location anchor = new Location(w, f.x + 0.5, f.y + 1.0, f.z + 0.5);
            boolean stray = !p.getWorld().equals(w) || p.getLocation().distance(anchor) > radius;
            if (!stray) continue;
            p.teleport(anchor);
            Long last = lastConfinementWarn.get(cu.subjectKey);
            if (last == null || now - last > 60_000L) {
                lastConfinementWarn.put(cu.subjectKey, now);
                p.sendMessage("§6[Justice] §fYou are confined to " + f.tier + " " + f.id + " until your term ends.");
            }
        }
    }

    // ------------------------------------------------------------------
    // §J1 catch-up + the NPCs imports (run at enable AND at the head of
    // every daily cycle — new holds/crimes since yesterday ride in too,
    // deduped through importedKeys).
    // ------------------------------------------------------------------

    private void catchUp() {
        boolean factionsReady = factions.available();
        int codes = 0;
        if (factionsReady) {
            for (FactionsHook.FactionInfo f : factions.allFactions()) { lawCodeOf(f.id()); codes++; }
        }
        boolean npcsReady = npcs.available();
        int[] imported = importNpcsRecords();
        // Audit sweep 1.1.1 (HIGH-3): catchUpDone is set ONLY after the
        // hook-dependent work actually ran. Before 1.1.1 it was set
        // unconditionally, so if npcs.available() was dead at first
        // enable the §J1 import of NPCs POW holds / caught crimes NEVER
        // happened — on any later boot either — and law codes created
        // afterwards got the wrong lawPending flag (lawCodeOf derives
        // it from !catchUpDone). A missing hook now leaves catchUpDone
        // false and catch-up retries: on the hook retry driver's
        // late-connect callback, at the head of the next daily cycle,
        // and on the next boot. Partial progress is saved either way —
        // imports dedupe through importedKeys and law codes through
        // lawCodeOf, so a retry never double-imports.
        if (!factionsReady || !npcsReady) {
            save();
            plugin.getLogger().warning("ArgutusJustice catch-up DEFERRED (factionsHook=" + factionsReady
                    + ", npcsHook=" + npcsReady + ") - catchUpDone stays false and will retry; "
                    + codes + " law codes seeded so far, " + imported[0] + " NPCs holds imported, "
                    + imported[1] + " caught crimes imported.");
            return;
        }
        data.catchUpDone = true;
        save();
        plugin.getLogger().info("ArgutusJustice catch-up: " + codes + " pre-existing factions received default law codes (law-pending), "
                + imported[0] + " NPCs holds imported, " + imported[1] + " caught crimes imported.");
    }

    /** Returns {holdsImported, crimesImported}. */
    private int[] importNpcsRecords() {
        int holds = 0, crimes = 0;
        // 1.1.9: dedupe membership is judged against a HashSet snapshot
        // of data.importedKeys — the persisted list grows forever and
        // List.contains made every daily import O(records × keys).
        // The list stays the persisted form (append-only, order kept);
        // the set mirrors every add below, so a key minted earlier in
        // this same import is skipped exactly as the list check did.
        java.util.Set<String> imported = new java.util.HashSet<>(data.importedKeys);
        if (npcs.available()) {
            // Existing holds migrate (§J1): Justice supersedes NPCs' minimal stockade record.
            try {
                for (Map.Entry<String, Map<String, Object>> e : npcs.prisonerHolds().entrySet()) {
                    String npcId = e.getKey();
                    String dedupe = "hold:" + npcId;
                    if (imported.contains(dedupe)) continue;
                    Map<String, Object> h = e.getValue();
                    if (h == null) continue;
                    UUID holder = parseUuid(String.valueOf(h.get("holder")));
                    if (holder == null) continue; // unparseable holder: the hold stays NPCs' problem, never guessed
                    long capturedDay;
                    long capturedAtMillis = 0;
                    Object cap = h.get("capturedAt");
                    if (cap instanceof Number n) {
                        // Millis -> Justice day on the MED-14 boundary (was a raw UTC epoch-day).
                        if (n.longValue() > 100_000L) { capturedAtMillis = n.longValue(); capturedDay = dayOfMillis(capturedAtMillis); }
                        else capturedDay = n.longValue();
                    } else capturedDay = today();
                    if (capturedAtMillis == 0) capturedAtMillis = capturedDay * 86_400_000L;
                    String citizenName = npcs.citizenName(npcId);
                    if (citizenName == null || citizenName.isBlank()) citizenName = npcId;
                    CustodyRec cu = new CustodyRec("CU-" + (++data.custodySeq), "npc:" + npcId,
                            citizenName, false, holder,
                            Boolean.TRUE.equals(h.get("domestic")) ? "CRIME" : "POW", capturedDay, capturedAtMillis);
                    cu.originFaction = h.get("origin") == null ? "" : String.valueOf(h.get("origin"));
                    cu.status = "HELD";
                    cu.goodBehavior = true;
                    if (h.get("jailDays") instanceof Number jd && jd.longValue() > 0)
                        cu.termEndDay = capturedDay + jd.longValue();
                    data.custody.add(cu);
                    data.importedKeys.add(dedupe);
                    imported.add(dedupe);
                    holds++;
                }
            } catch (Exception ex) {
                plugin.getLogger().warning("Justice NPCs hold import failed: " + ex.getMessage());
            }
            // Caught crimes from the NPCs crime log: "THEFT|caught|<name>|<value>|<factionUuid>|<day>" (other shapes skipped silently).
            try {
                for (String line : npcs.crimeLog()) {
                    String dedupe = "crimelog:" + line;
                    if (imported.contains(dedupe)) continue;
                    String[] parts = line.split("\\|", -1);
                    if (parts.length < 6 || !"caught".equalsIgnoreCase(parts[1].trim())) continue;
                    String offenseId = switch (parts[0].trim().toUpperCase(Locale.ROOT)) {
                        case "THEFT" -> "theft";
                        case "SMUGGLE" -> "smuggling";
                        default -> null;
                    };
                    if (offenseId == null) continue;
                    UUID faction = parseUuid(parts[4].trim());
                    if (faction == null) continue;
                    long day;
                    try { day = Long.parseLong(parts[5].trim()); } catch (Exception ex2) { continue; }
                    String name = parts[2].trim();
                    OffenseRec o = new OffenseRec("O-" + (++data.offenseSeq), faction,
                            "npc-name:" + name, name, offenseId, day * 86_400_000L);
                    o.witnesses = 1;
                    o.traceStrength = 0.5;
                    o.guardObs = 1;
                    o.status = "OPEN";
                    data.offenses.add(o);
                    data.importedKeys.add(dedupe);
                    imported.add(dedupe);
                    crimes++;
                }
            } catch (Exception ex) {
                plugin.getLogger().warning("Justice NPCs crime-log import failed: " + ex.getMessage());
            }
        }
        return new int[]{holds, crimes};
    }

    // ------------------------------------------------------------------
    // THE DAILY CYCLE (§J13): imports -> cold cases -> fallback
    // jurisdiction -> citizen Director cases -> custody processing ->
    // facility operation (feeding / riots / staffing / audits) ->
    // private contracts. Zero player clicks; the ledger carries it all.
    // ------------------------------------------------------------------

    public void runDailyCycle() {
        // Audit sweep 1.1.1 (HIGH-3): a deferred catch-up retries here
        // too — the daily cycle is the guaranteed later caller if the
        // retry driver's window passed with a hook still down.
        if (!data.catchUpDone) catchUp();
        retryPendingPayouts(); // 1.1.15: queued credits/obligations retry daily
        importNpcsRecords();
        dailyColdCases();
        dailyCombat();
        dailyFallbackJurisdiction();
        dailyCitizenDirector();
        dailyCustody();
        dailyFacilities();
        dailyContracts();
        save();
        plugin.getLogger().info("ArgutusJustice daily cycle complete (day " + today() + "). " + statusLine());
    }

    /** Investigations ledger (§J3): patrols and a Sheriff desk slowly build cold cases until a warrant issues. */
    private void dailyColdCases() {
        double threshold = cfg("evidence.warrant-threshold", 50);
        for (OffenseRec o : data.offenses) {
            if (!"OPEN".equals(o.status)) continue;
            boolean investigator = npcs.available() && npcs.citizensOf(o.faction) >= 5;
            o.coldBonus = JusticeMath.coldCaseProgress(o.coldBonus, investigator, cfgI("evidence.cold-case-patrols", 1));
            if (JusticeMath.warrantIssuable(evidenceOf(o), threshold)) {
                o.status = "WARRANT";
                o.bounty = bountyFor(severityOfOffense(o));
                o.warrantAtMillis = System.currentTimeMillis();
                // §J15: the promotion is an ISSUE — born shared or not at all (JC-14).
                if (crossEnabled && !shardWarrant(o)) {
                    o.status = "OPEN"; o.bounty = 0; o.warrantAtMillis = 0;
                    continue;
                }
                ledger(o.faction, "WARRANT", "Cold case built to a warrant: " + o.offenderName
                        + " (" + LawMath.label(o.offenseId) + "), bounty " + o.bounty + ".");
            }
        }
    }

    /**
     * §J7 FALLBACK JURISDICTION scan: player cases still awaiting a
     * verdict. While a human authority exists and the window runs,
     * the case shows AWAITING_HUMAN (LawMath.awaitingHuman). When
     * {@link JusticeMath#directorMaySentencePlayer} authorizes —
     * branch (a) NO_AUTHORITY or branch (b) WINDOW_LAPSED — the
     * Director tries it under the machine rules.
     */
    private void dailyFallbackJurisdiction() {
        long now = System.currentTimeMillis();
        for (CaseRec c : new ArrayList<>(data.cases)) {
            if (!"OPEN".equals(c.state) && !"AWAITING_HUMAN".equals(c.state)) continue;
            if (!isPlayerKey(c.accusedKey) || !c.verdict.isBlank()) continue;
            // §J14.9 NEVER #3: a lawful combat demand pending SUSPENDS machine
            // sentencing — the docket stays AWAITING HUMAN AUTHORITY.
            if (data.activeBoutForCase(c.id) != null) { c.state = "AWAITING_HUMAN"; continue; }
            FactionsHook.FactionInfo f = factions.byId(c.faction);
            boolean anyAuth = anyAuthority(f);
            double hours = (now - c.docketedAtMillis) / 3_600_000.0;
            if (LawMath.awaitingHuman(c.docketedAtMillis, now, cfg("fallback.window-hours", 24)) && anyAuth) {
                c.state = "AWAITING_HUMAN";
                continue;
            }
            if (!JusticeMath.directorMaySentencePlayer(anyAuth, false, hours, cfg("fallback.window-hours", 24))) continue;
            machineTrial(c, anyAuth ? "WINDOW_LAPSED" : "NO_AUTHORITY", true);
        }
    }

    /** Citizen Director cases (§J7/J13): NPC accused, MINOR/MODERATE, same machine path — but the
     *  machineSentenced flag is a PLAYER protection, so citizen verdicts close FINAL with it unset. */
    private void dailyCitizenDirector() {
        for (CaseRec c : new ArrayList<>(data.cases)) {
            if (!"OPEN".equals(c.state) && !"AWAITING_HUMAN".equals(c.state)) continue;
            if (isPlayerKey(c.accusedKey) || !c.verdict.isBlank()) continue;
            if (data.activeBoutForCase(c.id) != null) continue; // §J14.9: a pending ordeal is a live process, not an abandoned docket
            JusticeMath.Severity sev = severityOf(c.severity);
            if (sev != JusticeMath.Severity.MINOR && sev != JusticeMath.Severity.MODERATE) continue;
            machineTrial(c, "NONE", false);
        }
    }

    /**
     * One machine trial (§J7 safeguards, all of them): conviction
     * needs evidence ABOVE the normal bar by the config margin;
     * the sentence sits at/below the band midpoint
     * (machineFineCap / machineTermCapDays); NEVER capital — a
     * CAPITAL case takes the top non-capital JAIL term and is held
     * for human review. Player verdicts are disclosed with the
     * branch named and stay provisional (MACHINE_SENTENCED).
     */
    private void machineTrial(CaseRec c, String branch, boolean playerCase) {
        String gov = govOf(c.faction);
        double ev = evidenceOfCase(c);
        long now = System.currentTimeMillis();
        c.fallbackBranch = branch;
        if (!JusticeMath.machineConvicted(gov, ev, cfg("fallback.machine-evidence-margin", 10))) {
            c.verdict = "NOT_GUILTY";
            c.state = "ACQUITTED";
            c.decidedBy = "DIRECTOR";
            c.decidedAtMillis = now;
            OffenseRec o = data.offenseById(c.offenseRecId);
            if (o != null) o.status = "CLOSED";
            releaseLinkedCustody(c, "RELEASED");
            ledger(c.faction, "DIRECTOR", "Director ACQUITS " + c.accusedName + " (" + LawMath.label(c.offenseId)
                    + ") — evidence " + ev + " under the machine bar [" + branch + "].");
            if (playerCase) notifyPlayer(c.accusedKey, "The Faction Director acquitted you — the evidence did not clear the machine bar.");
            return;
        }
        c.verdict = "GUILTY";
        if (playerCase) c.machineSentenced = true;
        JusticeMath.Severity sev = severityOf(c.severity);
        String kind;
        double fine = 0;
        int termDays = 0, termMinutes = 0;
        if (sev == JusticeMath.Severity.MINOR) {
            kind = "FINE";
            fine = JusticeMath.machineFineCap(sev);
        } else if (sev == JusticeMath.Severity.CAPITAL) {
            // NO CAPITAL, ever (machineMayImposeCapital is a tested false): the top
            // non-capital JAIL term, flagged held-for-review for a human authority.
            kind = "JAIL";
            termDays = (int) Math.ceil(JusticeMath.machineTermCapDays(JusticeMath.Severity.SERIOUS));
            termMinutes = cfgI("sentences.player-term-major-minutes", 120);
            ledger(c.faction, "DIRECTOR", "Capital case " + c.id + " (" + c.accusedName
                    + ") is HELD FOR HUMAN REVIEW at the top non-capital term — the Director may never impose capital.");
        } else {
            kind = "JAIL";
            termDays = (int) Math.ceil(JusticeMath.machineTermCapDays(sev));
            termMinutes = sev == JusticeMath.Severity.MODERATE
                    ? cfgI("sentences.player-term-minor-minutes", 30) : cfgI("sentences.player-term-major-minutes", 120);
        }
        applySentence(c, kind, fine, termDays, termMinutes, "DIRECTOR", playerCase);
        if (!playerCase) c.state = "FINAL"; // citizen Director verdicts are final; the flag stays unset
        ledger(c.faction, "DIRECTOR", "Director sentences " + c.accusedName + " (" + LawMath.label(c.offenseId)
                + ", " + sev + ") — " + kind + " at/below band midpoint [" + branch + "]"
                + (playerCase ? ", MACHINE-SENTENCED, provisional pending human review." : "."));
        if (playerCase) notifyPlayer(c.accusedKey,
                "Sentenced by the Faction Director — no human authority was available. [Branch: " + branch
                        + "] The sentence is provisional: any sentencing authority of " + nameOf(c.faction) + " may review it.");
    }

    /** Custody processing: on-time releases + overholding compensation, POW war-end release, escape projects, citizen auto-escapes. */
    private void dailyCustody() {
        long today = today();
        long now = System.currentTimeMillis();
        for (CustodyRec cu : new ArrayList<>(data.custody)) {
            if (!"HELD".equals(cu.status)) continue;

            // POW war-end release (§J6: POWs are held for the war's duration — when it ends, they walk).
            if ("POW".equals(cu.kind)) {
                UUID origin = parseUuid(cu.originFaction);
                if (origin != null && factions.byId(origin) != null && !factions.atWarBetween(cu.holderFaction, origin)) {
                    cu.status = "RELEASED";
                    ledger(cu.holderFaction, "RELEASE", "POW " + cu.subjectName + " released — the war with " + nameOf(origin) + " is over.");
                    annals("POW " + cu.subjectName + " is released by " + nameOf(cu.holderFaction) + " — the war is over.");
                    continue;
                }
            }

            // Escape projects run before term checks: a finished tunnel beats a finished term.
            if (!cu.escapeMethod.isBlank()) {
                if (processEscape(cu, today)) continue;
                if (!"HELD".equals(cu.status)) continue;
            }

            // Citizen term ends: releases execute ON TIME (§J13). Holding past term fines the OPERATOR.
            if (!cu.playerSubject && cu.termEndDay >= 0 && JusticeMath.releaseDue(today, cu.termEndDay)) {
                if (today > cu.termEndDay) {
                    double comp = JusticeMath.overholdingCompensation(today, cu.termEndDay,
                            cfg("prisons.overholding-compensation-per-day", 25));
                    // 1.1.15: citizen compensation ACTUALLY PAID to the citizen purse.
                    double paidComp = 0;
                    if (comp > 0) {
                        double avail = Math.min(comp, Math.max(0, factions.treasuryBalance(cu.holderFaction)));
                        if (avail > 0 && factions.treasuryWithdraw(cu.holderFaction, avail)) {
                            paidComp = avail;
                            if (!creditSubject(cu.subjectKey, avail))
                                queuePayout("CITIZEN", String.valueOf(citizenUuidOf(cu.subjectKey)), avail, null,
                                        "citizen overholding compensation purse credit failed");
                        }
                        if (paidComp < comp)
                            queuePayout("CITIZEN", String.valueOf(citizenUuidOf(cu.subjectKey)), comp - paidComp,
                                    cu.holderFaction, "citizen overholding compensation shortfall");
                    }
                    ledger(cu.holderFaction, "OVERHOLDING", cu.subjectName + " was held " + (today - cu.termEndDay)
                            + " day(s) past term — the OPERATOR paid " + paidComp + " of " + comp + " compensation to the citizen's purse.");
                }
                cu.status = "RELEASED";
                ledger(cu.holderFaction, "RELEASE", cu.subjectName + "'s term is complete — released on time, automatically.");
                continue;
            }

            // Player overholding (the minute scheduler normally catches the exact release).
            if (cu.playerSubject && cu.releaseAtMillis > 0 && now > cu.releaseAtMillis) {
                double overdueDays = (now - cu.releaseAtMillis) / 86_400_000.0;
                cu.status = "RELEASED";
                if (overdueDays >= 1) {
                    double comp = Math.round(overdueDays * cfg("prisons.overholding-compensation-per-day", 25) * 100.0) / 100.0;
                    UUID id = parseUuid(cu.subjectKey);
                    if (id != null) payFromTreasury(cu.holderFaction, id, comp);
                    ledger(cu.holderFaction, "OVERHOLDING", cu.subjectName + " was held past term — the OPERATOR paid " + comp + " compensation.");
                } else {
                    ledger(cu.holderFaction, "RELEASE", cu.subjectName + "'s term is served — released.");
                }
                notifyPlayer(cu.subjectKey, "Your term is served. You are released.");
                continue;
            }

            // Citizen auto-escape (§J6): desperation crosses the threshold in a pressure-cooked facility.
            if (!cu.playerSubject && cu.escapeMethod.isBlank() && cu.solitaryUntilDay < today) {
                FacilityRec f = cu.facilityId == null || cu.facilityId.isBlank() ? null : data.facilityById(cu.facilityId);
                if (f != null && f.riotPressure >= 0.5) {
                    cu.escapeMethod = "TUNNEL";
                    cu.escapeProgress = 0;
                    ledger(cu.holderFaction, "ESCAPE", cu.subjectName + " begins digging in facility " + f.id + " (riot pressure " + f.riotPressure + "). [captor-blind]");
                }
            }
        }
    }

    /** One day of one escape project. Returns true when the custody left HELD state this cycle. */
    private boolean processEscape(CustodyRec cu, long today) {
        FacilityRec f = cu.facilityId == null || cu.facilityId.isBlank() ? null : data.facilityById(cu.facilityId);
        PrisonMath.Facility tier = tierOf(f);
        int held = f == null ? 1 : Math.max(1, heldIn(f.id).size());
        double staffing = PrisonMath.staffingFactor(f == null ? 0 : f.guardsAssigned, held);
        int alertness = f == null ? 0 : f.alertness;

        // A bribed guard IS a door at shift change (§J6): progress already 100, no discovery roll.
        if ("BRIBE".equals(up(cu.escapeMethod)) && cu.escapeProgress >= 100) {
            cu.status = "ESCAPED";
            cu.escapeMethod = "";
            cu.escapeProgress = 0;
            if (f != null) f.escapes++;
            cu.escapeBounty = Math.round(ransomQuote(cu) * 0.5 * 100.0) / 100.0;
            ledger(cu.holderFaction, "ESCAPE", cu.subjectName + " walked out through a bribed door. Escape bounty posted: " + cu.escapeBounty + ".");
            annals(cu.subjectName + " escapes from " + nameOf(cu.holderFaction) + " — a guard was bought. The captor funds the bounty: " + cu.escapeBounty + ".");
            postEscapeWarrant(cu); // §J15: the escape bounty posts to the shared warrant store
            return true;
        }

        cu.escapeProgress += PrisonMath.escapeProgressPerDay(cu.escapeMethod, tier, staffing, alertness, cu.labor, cu.labor);
        double discovery = PrisonMath.discoveryChance(tier, staffing, alertness, "RIOT".equals(up(cu.escapeMethod)));
        if (ThreadLocalRandom.current().nextDouble() < discovery) {
            cu.escapeProgress = 0;
            cu.escapeMethod = "";
            cu.escapeAttempts++;
            cu.solitaryUntilDay = today + cfgI("prisons.solitary-days", 3);
            if (f != null) f.alertness++;
            if (cu.playerSubject && cu.releaseAtMillis > 0)
                cu.releaseAtMillis += (long) cfgI("prisons.escape-enhancement-minutes", 30) * 60_000L;
            else if (!cu.playerSubject && cu.termEndDay >= 0)
                cu.termEndDay += cfgI("prisons.escape-enhancement-days", 2);
            ledger(cu.holderFaction, "ESCAPE", cu.subjectName + "'s escape attempt DISCOVERED — solitary until day "
                    + cu.solitaryUntilDay + ", term enhanced, facility alertness rises.");
            return false;
        }
        if (cu.escapeProgress >= 100) {
            cu.status = "ESCAPED";
            cu.escapeMethod = "";
            cu.escapeProgress = 0;
            cu.escapeAttempts++;
            if (f != null) f.escapes++;
            cu.escapeBounty = Math.round(ransomQuote(cu) * 0.5 * 100.0) / 100.0;
            ledger(cu.holderFaction, "ESCAPE", cu.subjectName + " ESCAPED. Captor-funded bounty posted: " + cu.escapeBounty + ".");
            annals(cu.subjectName + " escapes from " + nameOf(cu.holderFaction) + ". The captor funds the bounty on their own escapee: " + cu.escapeBounty + ".");
            postEscapeWarrant(cu); // §J15
            return true;
        }
        return false;
    }

    /** Facility operation (§J13): feeding, riot pressure, staffing auto-fill, alertness decay, scheduled audits. */
    private void dailyFacilities() {
        long today = today();
        Map<String, List<CustodyRec>> heldByFacility = heldByFacility();
        for (FacilityRec f : data.facilities) {
            if (!"ACTIVE".equals(f.status)) continue;
            List<CustodyRec> held = heldByFacility.getOrDefault(f.id, List.of());
            int heldN = held.size();
            PrisonMath.Facility tier = tierOf(f);
            UUID operator = f.clientFaction != null ? f.clientFaction : f.ownerId;

            // Feeding: prisoners eat from the food chest, fed LAST (§J6); the operator buys
            // BEFORE anyone starves (§J13) — a starvation day is ledgered against the operator.
            int units = foodUnitsInChest(f, heldN);
            if (JusticeMath.shouldOrderFood(units, heldN, cfgI("prisons.food-buffer-days", 2))) {
                double cost = cfg("prisons.food-price-per-prisoner-day", 6) * heldN;
                if (heldN > 0 && operator != null && factions.treasuryBalance(operator) >= cost
                        && factions.treasuryWithdraw(operator, cost)) {
                    // 1.1.15: seller = jurisdiction works fund (documented recipient).
                    data.creditFund("works:" + operator, cost);
                    f.fedToday = true;
                    ledger(operator, "FOOD", "Facility " + f.id + " food purchase: " + cost + " for " + heldN
                            + " prisoner(s) — paid to the jurisdiction works fund (food seller), bought before the chest ran dry.");
                } else if (heldN > 0) {
                    f.fedToday = false;
                    ledger(operator != null ? operator : ctFallbackUuid(f),
                            "STARVATION-WARNING", "Facility " + f.id + " could NOT be fed — the operator's treasury failed its prisoners. This failure is the operator's, and it is on the record.");
                }
            } else {
                f.fedToday = true;
            }

            // Riot pressure (§J6): overcrowding + starvation + dread, relieved by food and fair terms.
            f.riotPressure = PrisonMath.riotPressure(f.riotPressure, heldN, tier, f.fedToday, 0, f.laborTermsConceded);
            if (PrisonMath.riotOccurs(f.riotPressure, ThreadLocalRandom.current().nextDouble())) {
                int escaped = 0;
                for (CustodyRec cu : held) {
                    if (ThreadLocalRandom.current().nextDouble() < 0.25) {
                        cu.status = "ESCAPED";
                        cu.escapeBounty = Math.round(ransomQuote(cu) * 0.5 * 100.0) / 100.0;
                        postEscapeWarrant(cu); // §J15: riot escapees are wanted on both servers
                        escaped++;
                    }
                }
                f.escapes += escaped;
                f.riotPressure = 0.3;
                if (operator != null) ledger(operator, "RIOT", "RIOT at facility " + f.id + " — " + escaped + " prisoner(s) escaped in the chaos.");
                annals("A RIOT erupts at " + (operator != null ? nameOf(operator) : f.ownerId) + "'s " + f.tier
                        + " — " + escaped + " prisoner(s) escape in the chaos.");
            }

            // Staffing auto-fill (§J13): faction facilities draw on the citizen guard pool; company facilities staff to ratio.
            int required = JusticeMath.guardsRequired(heldN, perGuardFor(tier));
            if ("COMPANY".equals(f.operatorKind)) {
                f.guardsAssigned = required;
            } else if (f.clientFaction != null) {
                int pool = npcs.available() ? Math.max(0, npcs.citizensOf(f.clientFaction) / 3) : 0;
                f.guardsAssigned = Math.min(required, pool);
            }

            // 1.1.15: guard wages ACTUALLY PAID — operator treasury -> facility
            // guard purse, guardsAssigned x prisons.guard-wage. Shortfall queues
            // as an obligation (loud), never silently unpaid.
            if (operator != null && f.guardsAssigned > 0) {
                double wages = cfg("prisons.guard-wage", 20) * f.guardsAssigned;
                double avail = Math.min(wages, Math.max(0, factions.treasuryBalance(operator)));
                double paidWages = 0;
                if (avail > 0 && factions.treasuryWithdraw(operator, avail)) {
                    paidWages = avail;
                    data.creditFund("guard:" + f.id, avail);
                }
                if (paidWages < wages)
                    queuePayout("FUND", "guard:" + f.id, wages - paidWages, operator,
                            "guard wages shortfall facility " + f.id);
                else ledger(operator, "WAGES", "Facility " + f.id + " guard wages: " + wages
                        + " paid to the guard purse (" + f.guardsAssigned + " guard(s)).");
            }

            // Alertness decays over weeks (§J6).
            if (today % 14 == 0 && f.alertness > 0) f.alertness--;

            // Scheduled audits (§J13): the Director audits its own facilities on schedule.
            if (today - f.lastAuditDay >= cfgI("prisons.audit-interval-days", 7)) {
                f.corruption = 0;
                f.lastAuditDay = today;
                if (operator != null) ledger(operator, "AUDIT", "Director audit of facility " + f.id + " — corruption reset on schedule.");
            }
        }
    }

    /** Ledger faction for a facility whose operator id is not a faction UUID (company fallback). */
    private UUID ctFallbackUuid(FacilityRec f) {
        UUID u = f.ownerId;
        return u != null ? u : new UUID(0L, 0L);
    }

    /**
     * Count edible units in the facility operator's food chest. The
     * chest ref comes from NPCs ("world,x,y,z"); an unreadable or
     * absent ref assumes stocked (NPCs present or not — the daily
     * purchase check above is the real starvation guard).
     */
    private int foodUnitsInChest(FacilityRec f, int heldN) {
        int stocked = heldN * Math.max(1, cfgI("prisons.food-buffer-days", 2));
        try {
            String ownerKey = "COMPANY".equals(f.operatorKind) ? String.valueOf(f.ownerId)
                    : (f.clientFaction == null ? String.valueOf(f.ownerId) : f.clientFaction.toString());
            String ref = npcs.foodChestRef(ownerKey);
            if (ref == null || ref.isBlank()) return stocked;
            String[] parts = ref.split(",");
            if (parts.length != 4) return stocked;
            World w = Bukkit.getWorld(parts[0].trim());
            if (w == null) return stocked;
            int x = Integer.parseInt(parts[1].trim()), y = Integer.parseInt(parts[2].trim()), z = Integer.parseInt(parts[3].trim());
            if (!(w.getBlockAt(x, y, z).getState() instanceof Container container)) return stocked;
            Inventory inv = container.getInventory();
            int units = 0;
            for (ItemStack item : inv.getContents())
                if (item != null && item.getType().isEdible()) units += item.getAmount();
            return units;
        } catch (Exception e) {
            return stocked;
        }
    }

    /** Private contracts (§J13): per-diem billing escrowed daily, scheduled inspections reading the ledgers. */
    private void dailyContracts() {
        long today = today();
        Map<String, List<CustodyRec>> heldByFacility = heldByFacility();
        for (ContractRec ct : data.contracts) {
            if (!"ACTIVE".equals(ct.status) && !"CURE".equals(ct.status)) continue;
            int held = 0;
            int deaths = 0, escapes = 0;
            for (FacilityRec fac : data.facilities) {
                if (!"COMPANY".equals(fac.operatorKind) || !ct.companyId.equals(fac.ownerId)) continue;
                if (ct.factionId != null && !ct.factionId.equals(fac.clientFaction)) continue;
                held += heldByFacility.getOrDefault(fac.id, List.of()).size();
                deaths += fac.deathsInCustody;
                escapes += fac.escapes;
            }
            if (held > 0) {
                double amount = ct.perDiem * held;
                if (factions.treasuryWithdraw(ct.factionId, amount)) {
                    // 1.1.15: private.labor-revenue-share WIRED — labor prisoners'
                    // output (valued at their per-diem) splits: share back to the
                    // sentencing/client faction, remainder to the company.
                    // Debit == credits exactly; failed credits queue loud.
                    int laborHeld = 0;
                    for (FacilityRec fac : data.facilities) {
                        if (!"COMPANY".equals(fac.operatorKind) || !ct.companyId.equals(fac.ownerId)) continue;
                        if (ct.factionId != null && !ct.factionId.equals(fac.clientFaction)) continue;
                        for (CustodyRec cu : heldByFacility.getOrDefault(fac.id, List.of())) if (cu.labor) laborHeld++;
                    }
                    double share = Math.round(ct.perDiem * laborHeld
                            * Math.max(0, Math.min(1, cfg("private.labor-revenue-share", 0.25))) * 100.0) / 100.0;
                    double toCompany = amount - share;
                    if (toCompany > 0 && !companies.treasuryDeposit(ct.companyId, toCompany))
                        queuePayout("COMPANY", ct.companyId.toString(), toCompany, null,
                                "contract per-diem company credit failed, contract " + ct.id);
                    if (share > 0) creditTreasuryOrQueue(ct.factionId, share,
                            "labor revenue share credit failed, contract " + ct.id);
                    ledger(ct.factionId, "CONTRACT", "Contract " + ct.id + " per-diem billed: " + amount
                            + " for " + held + " prisoner(s) held by " + ct.companyName
                            + " (" + toCompany + " to the company"
                            + (share > 0 ? ", " + share + " labor revenue share to " + nameOf(ct.factionId) : "") + ").");
                } else {
                    ct.status = "CURE";
                    ledger(ct.factionId, "CONTRACT", "Contract " + ct.id + ": " + nameOf(ct.factionId)
                            + " could NOT pay the per-diem (" + amount + ") — contract enters CURE.");
                }
            }
            String gov = govOf(ct.factionId);
            int interval = JusticeMath.inspectionIntervalDays(gov, cfgI("private.inspection-interval-days", 7));
            if (today - ct.lastInspectionDay >= interval) {
                ct.deaths = deaths;
                ct.escapes = escapes;
                ct.lastInspectionDay = today;
                ledger(ct.factionId, "INSPECTION", "Scheduled inspection of contract " + ct.id + " (" + ct.companyName
                        + "): deaths " + deaths + ", escapes " + escapes + ", bid penalty ×"
                        + JusticeMath.correctionsBidPenalty(deaths, escapes) + ".");
            }
        }
    }
}
