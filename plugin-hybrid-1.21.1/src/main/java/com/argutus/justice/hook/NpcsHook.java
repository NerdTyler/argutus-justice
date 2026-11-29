package com.argutus.justice.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusNpcs (softdepend) — same resolution path as
 * ArgutusCrown's hook: ArgutusNpcs#manager() (or the manager field) ->
 * NpcManager#records() of NpcRecord (id/kind/role/ownerType/ownerId/name/
 * state), plus NpcManager#town() -> TownStore, whose PUBLIC FIELDS carry
 * the pre-Justice holding record Justice migrates from and syncs against
 * (SPEC §J1): prisoners, crimeLog, atrocity and the designated stores
 * (food chests feed prisoners, §J6). Without NPCs there are no citizens
 * to prosecute or hold, but player crime/courts/prisons still work.
 *
 * TownStore fields are read reflectively by name (getField on the town
 * object) so a store-shape change degrades one read at a time instead of
 * failing the whole hook. All map/list reads return snapshot copies —
 * callers never mutate NPCs' live structures through this hook.
 */
public final class NpcsHook implements RetryableHook {

    private final Logger logger;
    private boolean resolved, ok;
    private boolean absentWarned, notReadyWarned;
    private Object manager;
    private Method recordsMethod, townMethod;
    private Method rKind, rOwnerType, rOwnerId, rState, rId, rName;
    private Field townPrisoners, townCrimeLog, townAtrocity, townStores;

    public NpcsHook(Logger logger) { this.logger = logger; }

    private boolean resolve() {
        if (resolved) return ok;
        // Audit sweep 1.1.1 (HIGH-1 / HIGH-3): NPCs 1.4.2 semantics — a
        // TRANSIENT outcome (NPCs absent / not yet enabled / manager
        // still null) is NEVER cached, so the §J1 import seam can heal
        // when NPCs late-connects; only a genuine reflective failure
        // against an ENABLED NPCs hard-caches (HARD-FAILED log line).
        // Before 1.1.1 the first outcome was latched permanently, and a
        // dead hook at first enable silently killed the POW/crime
        // import for the life of the JVM.
        Plugin plugin = Bukkit.getPluginManager().getPlugin("ArgutusNpcs");
        if (plugin == null) {
            if (!absentWarned) {
                absentWarned = true;
                logger.info("ArgutusNpcs not present (yet) - Justice has no citizens to prosecute; "
                        + "player courts/prisons still work; the hook will retry.");
            }
            return false;
        }
        if (!plugin.isEnabled()) {
            if (!notReadyWarned) {
                notReadyWarned = true;
                logger.info("ArgutusNpcs present but not enabled yet - Justice NPCs hook will retry.");
            }
            return false;
        }
        resolved = true;
        try {
            Object mgr;
            try { mgr = plugin.getClass().getMethod("manager").invoke(plugin); }
            catch (NoSuchMethodException e) {
                // Fall back to the manager field, like Faith's hook tolerates.
                var f = plugin.getClass().getDeclaredField("manager");
                f.setAccessible(true);
                mgr = f.get(plugin);
            }
            if (mgr == null) {
                // Enabled but its manager is not built yet: transient null-seam.
                resolved = false;
                if (!notReadyWarned) {
                    notReadyWarned = true;
                    logger.info("ArgutusNpcs enabled but its manager is null - Justice NPCs hook will retry.");
                }
                return false;
            }
            manager = mgr;
            recordsMethod = manager.getClass().getMethod("records");
            try { townMethod = manager.getClass().getMethod("town"); } catch (NoSuchMethodException ignored) { townMethod = null; }
            Object probe = recordsMethod.invoke(manager);
            if (!(probe instanceof Collection<?> col) || col.isEmpty()) {
                // Class shape unknown until a record exists; resolve record methods lazily.
                ok = true;
                logger.info("ArgutusNpcs hooked (no citizen records yet).");
                return true;
            }
            ensureRecordMethods(col.iterator().next());
            ok = true;
            logger.info("ArgutusNpcs hooked - Justice citizen prosecutions + prisoner migration live.");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("ArgutusNpcs hook HARD-FAILED (" + e.getMessage() + ") - genuine signature "
                    + "failure against an enabled ArgutusNpcs; cached for this session, citizen inputs read as empty.");
            ok = false;
            return false;
        }
    }

    public boolean available() { return resolve(); }

    @Override public String hookName() { return "ArgutusNpcs"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return resolved && ok; }
    @Override public boolean isHardFailed() { return resolved && !ok; }

    private void ensureRecordMethods(Object rec) throws ReflectiveOperationException {
        if (rKind != null) return;
        Class<?> recClass = rec.getClass();
        rKind = recClass.getMethod("kind");
        rOwnerType = recClass.getMethod("ownerType");
        rOwnerId = recClass.getMethod("ownerId");
        try { rState = recClass.getMethod("state"); } catch (NoSuchMethodException ignored) { rState = null; }
        try { rId = recClass.getMethod("id"); } catch (NoSuchMethodException ignored) { rId = null; }
        try { rName = recClass.getMethod("name"); } catch (NoSuchMethodException ignored) { rName = null; }
    }

    private Collection<?> recordsRaw() {
        if (!resolve()) return List.of();
        try {
            Object all = recordsMethod.invoke(manager);
            return all instanceof Collection<?> col ? col : List.of();
        } catch (ReflectiveOperationException e) { return List.of(); }
    }

    /** Alive CITIZEN records per owning faction (ownerType FACTION). */
    public Map<UUID, Integer> citizensPerFaction() {
        Map<UUID, Integer> out = new HashMap<>();
        for (Object rec : recordsRaw()) {
            if (rec == null) continue;
            try {
                ensureRecordMethods(rec);
                if (!"CITIZEN".equalsIgnoreCase(String.valueOf(rKind.invoke(rec)))) continue;
                if (!"FACTION".equalsIgnoreCase(String.valueOf(rOwnerType.invoke(rec)))) continue;
                if (rState != null) {
                    String st = String.valueOf(rState.invoke(rec));
                    if ("DEAD".equals(st) || "QUIT".equals(st)) continue;
                }
                try {
                    UUID owner = UUID.fromString(String.valueOf(rOwnerId.invoke(rec)));
                    out.merge(owner, 1, Integer::sum);
                } catch (IllegalArgumentException ignored) {}
            } catch (ReflectiveOperationException ignored) {}
        }
        return out;
    }

    public int citizensOf(UUID factionId) {
        return citizensPerFaction().getOrDefault(factionId, 0);
    }

    /** The record whose id() matches npcId, or null. Ids are UUIDs in NPCs; compare as strings either way. */
    private Object recordById(String npcId) {
        if (npcId == null || npcId.isBlank()) return null;
        for (Object rec : recordsRaw()) {
            if (rec == null) continue;
            try {
                ensureRecordMethods(rec);
                if (rId == null) return null;
                if (npcId.equals(String.valueOf(rId.invoke(rec)))) return rec;
            } catch (ReflectiveOperationException ignored) { return null; }
        }
        return null;
    }

    public boolean citizenExists(String npcId) {
        return recordById(npcId) != null;
    }

    /** Display name of a citizen record, or null when the record (or NPCs) is absent. */
    public String citizenName(String npcId) {
        Object rec = recordById(npcId);
        if (rec == null || rName == null) return null;
        try {
            Object n = rName.invoke(rec);
            return n == null ? null : String.valueOf(n);
        } catch (ReflectiveOperationException e) { return null; }
    }

    // ------------------------------------------------------------ TownStore reads (§J1 migration / daily sync)

    /** The live TownStore object, or null when NPCs / the town() accessor is absent. */
    private Object town() {
        if (!resolve() || townMethod == null) return null;
        try { return townMethod.invoke(manager); }
        catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }

    private void ensureTownFields(Object town) {
        // Audit sweep 1.1.1 (HIGH-1): the townFieldsTried one-shot latch
        // is gone — each field is probed until it resolves; a field
        // genuinely absent from the TownStore shape stays null and its
        // read degrades, exactly as before, but a first-call miss can
        // never freeze the other fields out.
        Class<?> tc = town.getClass();
        if (townPrisoners == null) try { townPrisoners = tc.getField("prisoners"); } catch (NoSuchFieldException ignored) {}
        if (townCrimeLog == null) try { townCrimeLog = tc.getField("crimeLog"); } catch (NoSuchFieldException ignored) {}
        if (townAtrocity == null) try { townAtrocity = tc.getField("atrocity"); } catch (NoSuchFieldException ignored) {}
        if (townStores == null) try { townStores = tc.getField("stores"); } catch (NoSuchFieldException ignored) {}
    }

    private static Map<String, Map<String, Object>> snapshotMapOfMaps(Object raw) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        if (raw instanceof Map<?, ?> map) for (var e : map.entrySet()) {
            Map<String, Object> inner = new LinkedHashMap<>();
            if (e.getValue() instanceof Map<?, ?> im) for (var ie : im.entrySet())
                inner.put(String.valueOf(ie.getKey()), ie.getValue());
            out.put(String.valueOf(e.getKey()), inner);
        }
        return out;
    }

    /**
     * Snapshot of NPCs' prisoner holds: npcId -> {holder, origin,
     * capturedAt, jailDays, domestic}. This is the §J1 migration source —
     * Justice imports these as holding records on first run and reads
     * them on the daily sync; NPCs stays the fallback holder when
     * Justice is absent. Empty map when NPCs is absent.
     */
    public Map<String, Map<String, Object>> prisonerHolds() {
        Object town = town();
        if (town == null) return Map.of();
        ensureTownFields(town);
        if (townPrisoners == null) return Map.of();
        try { return snapshotMapOfMaps(townPrisoners.get(town)); }
        catch (ReflectiveOperationException | RuntimeException e) { return Map.of(); }
    }

    /** Copy of NPCs' crime log lines ("date|factionId|text"). Empty when NPCs is absent. */
    public List<String> crimeLog() {
        Object town = town();
        if (town == null) return List.of();
        ensureTownFields(town);
        if (townCrimeLog == null) return List.of();
        try {
            Object raw = townCrimeLog.get(town);
            List<String> out = new ArrayList<>();
            if (raw instanceof Collection<?> col) for (Object o : col) if (o != null) out.add(String.valueOf(o));
            return out;
        } catch (ReflectiveOperationException | RuntimeException e) { return List.of(); }
    }

    /**
     * Snapshot of NPCs' atrocity ledger: playerUuid -> {infamy,
     * lastDecay, outlawUntil, debt, debtOwnerType, debtOwnerId,
     * killLog}. A recorded atrocity is automatically an offense record
     * (§J2 murder-of-civilian mirror). Empty when NPCs is absent.
     */
    public Map<String, Map<String, Object>> atrocity() {
        Object town = town();
        if (town == null) return Map.of();
        ensureTownFields(town);
        if (townAtrocity == null) return Map.of();
        try { return snapshotMapOfMaps(townAtrocity.get(town)); }
        catch (ReflectiveOperationException | RuntimeException e) { return Map.of(); }
    }

    /** The food-chest reference designated for an owner key (prisoners eat from it, fed last — §J6), or null. */
    public String foodChestRef(String ownerKey) {
        if (ownerKey == null) return null;
        Object town = town();
        if (town == null) return null;
        ensureTownFields(town);
        if (townStores == null) return null;
        try {
            Object raw = townStores.get(town);
            if (!(raw instanceof Map<?, ?> stores)) return null;
            Object store = stores.get(ownerKey);
            if (!(store instanceof Map<?, ?> sm)) return null;
            Object food = sm.get("food");
            if (food == null) return null;
            String ref = String.valueOf(food);
            return ref.isBlank() ? null : ref;
        } catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }
}
