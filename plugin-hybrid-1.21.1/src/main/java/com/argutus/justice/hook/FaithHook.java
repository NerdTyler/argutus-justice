package com.argutus.justice.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusFaith (softdepend), via its public plugin
 * API (stateFaithOf / majorityFaithOf / religionName / censurePressure /
 * isHolySiteHeldBy) plus the manager's temple registry for holy-site
 * claim computation (Temple: religionId(), factionId(), locRef()
 * "world;x;y;z", holySite(), tier()). Justice uses it for the Faith
 * interlocks: heresy/apostasy articles need a faith to offend (SPEC §J2),
 * ecclesiastical courts read the state faith (§J4), and faith
 * intercession weighs on release negotiations (§J6). Without Faith,
 * heresy/apostasy articles cannot be enabled and faith inputs read none.
 */
public final class FaithHook implements RetryableHook {

    public record HolySite(String religionId, UUID holderFaction, String claimKey, String tier) {}

    private final Logger logger;
    private boolean resolved, ok;
    private boolean absentWarned, notReadyWarned;
    private Object plugin;
    private Method stateFaithOf, majorityFaithOf, religionName, censurePressure;
    private Method managerMethod, managerData;
    private Field dataTemples;
    private Method tReligion, tFaction, tLocRef, tHoly, tTier;

    public FaithHook(Logger logger) { this.logger = logger; }

    private boolean resolve() {
        if (resolved) return ok;
        // Audit sweep 1.1.1 (HIGH-1): NPCs 1.4.2 semantics — transients
        // (absent / not yet enabled) NEVER latch; only a genuine
        // reflective failure against an ENABLED target hard-caches,
        // with a distinguishing HARD-FAILED log line.
        Plugin p = Bukkit.getPluginManager().getPlugin("ArgutusFaith");
        if (p == null) {
            if (!absentWarned) {
                absentWarned = true;
                logger.info("ArgutusFaith not present (yet) - Justice heresy/apostasy articles cannot be "
                        + "enabled (no faith data); the hook will retry.");
            }
            return false;
        }
        if (!p.isEnabled()) {
            if (!notReadyWarned) {
                notReadyWarned = true;
                logger.info("ArgutusFaith present but not enabled yet - Justice faith hook will retry.");
            }
            return false;
        }
        resolved = true;
        try {
            plugin = p;
            Class<?> pc = p.getClass();
            stateFaithOf = pc.getMethod("stateFaithOf", UUID.class);
            majorityFaithOf = pc.getMethod("majorityFaithOf", UUID.class);
            religionName = pc.getMethod("religionName", String.class);
            censurePressure = pc.getMethod("censurePressure", UUID.class);
            // Temple registry via manager().data().temples (best effort; holy claims degrade without it).
            try {
                managerMethod = pc.getMethod("manager");
                Object mgr = managerMethod.invoke(p);
                if (mgr == null) throw new IllegalStateException("manager() null");
                managerData = mgr.getClass().getMethod("data");
                Object data = managerData.invoke(mgr);
                if (data == null) throw new IllegalStateException("data() null");
                dataTemples = data.getClass().getField("temples");
                Object temples = dataTemples.get(data);
                if (temples instanceof Map<?, ?> map && !map.isEmpty()) {
                    Object t = map.values().iterator().next();
                    Class<?> tc = t.getClass();
                    tReligion = tc.getMethod("religionId");
                    tFaction = tc.getMethod("factionId");
                    tLocRef = tc.getMethod("locRef");
                    tHoly = tc.getMethod("holySite");
                    tTier = tc.getMethod("tier");
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) { /* holy-site claims degrade */ }
            ok = true;
            logger.info("ArgutusFaith hooked - Justice faith interlocks (heresy/apostasy, ecclesiastical courts) live.");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("ArgutusFaith hook HARD-FAILED (" + e.getMessage() + ") - genuine signature "
                    + "failure against an enabled ArgutusFaith; cached for this session, faith inputs off.");
            ok = false;
            return false;
        }
    }

    public boolean available() { return resolve(); }

    @Override public String hookName() { return "ArgutusFaith"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return resolved && ok; }
    @Override public boolean isHardFailed() { return resolved && !ok; }

    public String stateFaithOf(UUID factionId) {
        if (!resolve() || factionId == null) return "";
        try { Object r = stateFaithOf.invoke(plugin, factionId); return r == null ? "" : String.valueOf(r); }
        catch (ReflectiveOperationException e) { return ""; }
    }

    public String majorityFaithOf(UUID factionId) {
        if (!resolve() || factionId == null) return "";
        try { Object r = majorityFaithOf.invoke(plugin, factionId); return r == null ? "" : String.valueOf(r); }
        catch (ReflectiveOperationException e) { return ""; }
    }

    public String religionName(String id) {
        if (!resolve() || id == null || id.isEmpty()) return id == null ? "" : id;
        try { Object r = religionName.invoke(plugin, id); return r == null ? id : String.valueOf(r); }
        catch (ReflectiveOperationException e) { return id; }
    }

    /**
     * The tenet set of a religion (§J14.1 faith overlay), best effort:
     * ArgutusFaith's public API carries no tenet accessor in the build
     * Justice 1.0.0 hooked, so this tries the plausible accessor names
     * reflectively and reads EMPTY when none answers — an unreadable
     * tenet set never forbids the ordeal on a guess. Justice's own
     * config (trial-by-combat.faith-tenets.<religion-id>) supplements
     * whatever this returns.
     */
    public List<String> tenetsOf(String religionId) {
        List<String> out = new ArrayList<>();
        if (!resolve() || religionId == null || religionId.isBlank()) return out;
        for (String name : new String[]{"tenetsOf", "religionTenets", "tenets"}) {
            try {
                Method m = plugin.getClass().getMethod(name, String.class);
                Object r = m.invoke(plugin, religionId);
                if (r instanceof Iterable<?> it) for (Object o : it) if (o != null) out.add(String.valueOf(o));
                else if (r instanceof String[] arr) for (String s : arr) if (s != null) out.add(s);
                else if (r instanceof String str && !str.isBlank()) for (String t : str.split(",")) out.add(t.trim());
                if (!out.isEmpty()) return out;
            } catch (ReflectiveOperationException | RuntimeException ignored) { /* try the next name */ }
        }
        return out;
    }

    /** Faith's censure pressure on a faction's ruler (0 = the faith is at peace with the ruler). */
    public double censurePressure(UUID factionId) {
        if (!resolve() || factionId == null) return 0;
        try { return ((Number) censurePressure.invoke(plugin, factionId)).doubleValue(); }
        catch (ReflectiveOperationException e) { return 0; }
    }

    /** Temples of any faith registered to a faction. */
    public int templesOfFaction(UUID factionId) {
        int count = 0;
        for (var t : allTemplesRaw()) if (factionId.equals(t.holder)) count++;
        return count;
    }

    private record TempleRaw(String religionId, UUID holder, String locRef, boolean holy, String tier) {}

    private List<TempleRaw> allTemplesRaw() {
        List<TempleRaw> out = new ArrayList<>();
        if (!resolve() || managerMethod == null) return out;
        try {
            if (tReligion == null) { // registry was empty at resolve time; try once more now
                Object mgr = managerMethod.invoke(plugin);
                Object data = managerData.invoke(mgr);
                Object temples = dataTemples.get(data);
                if (temples instanceof Map<?, ?> map && !map.isEmpty()) {
                    Object t = map.values().iterator().next();
                    Class<?> tc = t.getClass();
                    tReligion = tc.getMethod("religionId");
                    tFaction = tc.getMethod("factionId");
                    tLocRef = tc.getMethod("locRef");
                    tHoly = tc.getMethod("holySite");
                    tTier = tc.getMethod("tier");
                } else return out;
            }
            Object mgr = managerMethod.invoke(plugin);
            Object data = managerData.invoke(mgr);
            Object temples = dataTemples.get(data);
            if (temples instanceof Map<?, ?> map) for (Object t : map.values()) {
                out.add(new TempleRaw((String) tReligion.invoke(t), (UUID) tFaction.invoke(t),
                        (String) tLocRef.invoke(t), Boolean.TRUE.equals(tHoly.invoke(t)), (String) tTier.invoke(t)));
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {}
        return out;
    }

    /** Claim keys of every chunk holding a temple registered to the faction. */
    public java.util.Set<String> templeClaimKeysOfFaction(UUID factionId) {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (var t : allTemplesRaw()) if (factionId.equals(t.holder)) {
            String key = claimKeyOf(t.locRef);
            if (key != null) out.add(key);
        }
        return out;
    }

    /** All registered holy sites, with the claim key of the chunk they stand in. */
    public List<HolySite> holySites() {
        List<HolySite> out = new ArrayList<>();
        for (TempleRaw t : allTemplesRaw()) {
            if (!t.holy()) continue;
            String key = claimKeyOf(t.locRef());
            if (key != null) out.add(new HolySite(t.religionId(), t.holder, key, t.tier()));
        }
        return out;
    }

    /** Faith locRef "world;blockX;blockY;blockZ" -> Factions claim key "world:chunkX:chunkZ". */
    static String claimKeyOf(String locRef) {
        if (locRef == null) return null;
        String[] p = locRef.split(";");
        if (p.length != 4) return null;
        try {
            int x = Integer.parseInt(p[1].trim()), z = Integer.parseInt(p[3].trim());
            return p[0] + ":" + Math.floorDiv(x, 16) + ":" + Math.floorDiv(z, 16);
        } catch (NumberFormatException e) { return null; }
    }
}
