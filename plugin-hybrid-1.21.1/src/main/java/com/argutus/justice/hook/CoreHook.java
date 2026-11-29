package com.argutus.justice.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusCore's Annals (softdepend): the append-only
 * world chronicle. Justice records its significant events (laws enacted,
 * major verdicts, executions, amnesties, escapes, commutations, prisoner
 * exchanges, parole-oath breaks) through ArgutusCore.annals(
 * String type, String text) — the same write path ArgutusNpcs uses.
 * Without Core, events go to the server log only.
 */
public final class CoreHook implements RetryableHook {

    private final Logger logger;
    private boolean resolved, ok;
    private boolean absentWarned, notReadyWarned;
    private Object corePlugin;
    private Method annalsMethod;

    public CoreHook(Logger logger) { this.logger = logger; }

    private boolean resolve() {
        if (resolved) return ok;
        // Audit sweep 1.1.1 (HIGH-1): NPCs 1.4.2 semantics — transients
        // (absent / not yet enabled) NEVER latch; only a genuine
        // reflective failure against an ENABLED target hard-caches,
        // with a distinguishing HARD-FAILED log line.
        Plugin p = Bukkit.getPluginManager().getPlugin("ArgutusCore");
        if (p == null) {
            if (!absentWarned) {
                absentWarned = true;
                logger.info("ArgutusCore not present (yet) - Justice writes its chronicle to the log only; the hook will retry.");
            }
            return false;
        }
        if (!p.isEnabled()) {
            if (!notReadyWarned) {
                notReadyWarned = true;
                logger.info("ArgutusCore present but not enabled yet - Justice core hook will retry.");
            }
            return false;
        }
        resolved = true;
        try {
            annalsMethod = p.getClass().getMethod("annals", String.class, String.class);
            corePlugin = p;
            ok = true;
            logger.info("ArgutusCore hooked - Justice events flow into the Annals.");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("ArgutusCore Annals hook HARD-FAILED (" + e.getMessage() + ") - genuine signature "
                    + "failure against an enabled ArgutusCore; cached for this session, log-only chronicle.");
            ok = false;
            return false;
        }
    }

    public boolean available() { return resolve(); }

    @Override public String hookName() { return "ArgutusCore"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return resolved && ok; }
    @Override public boolean isHardFailed() { return resolved && !ok; }

    public void annals(String type, String text) {
        if (!resolve()) { logger.info("[Annals:" + type + "] " + text); return; }
        try { annalsMethod.invoke(corePlugin, type, text); }
        catch (ReflectiveOperationException e) { logger.info("[Annals:" + type + "] " + text); }
    }
}
