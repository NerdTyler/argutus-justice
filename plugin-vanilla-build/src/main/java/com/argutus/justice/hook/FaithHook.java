package com.argutus.justice.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusFaith (softdepend), via its public
 * plugin API: stateFaithOf, plus the best-effort tenet probes in
 * tenetsOf. Justice uses it for the Faith interlocks: heresy/
 * apostasy articles need a faith to offend (SPEC §J2), ecclesiastical
 * courts read the state faith (§J4), and the §J14.1 faith overlay
 * reads tenets. Without Faith, heresy/apostasy articles cannot be
 * enabled and faith inputs read none.
 *
 * 1.1.9: the hook now resolves exactly the API it calls. The
 * majorityFaithOf / religionName / censurePressure wrappers and the
 * whole temple-registry read (templesOfFaction /
 * templeClaimKeysOfFaction / holySites) were removed — grep proof:
 * zero callers in this repo or anywhere in the Argutus workspace;
 * the registry block was best-effort inside resolve(), so its
 * removal cannot change the hook's connect verdict.
 */
public final class FaithHook implements RetryableHook {

    private final Logger logger;
    private boolean resolved, ok;
    private boolean absentWarned, notReadyWarned;
    private Object plugin;
    private Method stateFaithOf;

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

}
