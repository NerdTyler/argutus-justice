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
public final class CoreHook {

    private final Logger logger;
    private boolean resolved, ok;
    private Object corePlugin;
    private Method annalsMethod;

    public CoreHook(Logger logger) { this.logger = logger; }

    private boolean resolve() {
        if (resolved) return ok;
        resolved = true;
        try {
            Plugin p = Bukkit.getPluginManager().getPlugin("ArgutusCore");
            if (p == null) {
                logger.info("ArgutusCore not present - Justice writes its chronicle to the log only.");
                return false;
            }
            annalsMethod = p.getClass().getMethod("annals", String.class, String.class);
            corePlugin = p;
            ok = true;
            logger.info("ArgutusCore hooked - Justice events flow into the Annals.");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("ArgutusCore Annals hook failed (" + e.getMessage() + ") - log-only chronicle.");
            ok = false;
            return false;
        }
    }

    public boolean available() { return resolve(); }

    public void annals(String type, String text) {
        if (!resolve()) { logger.info("[Annals:" + type + "] " + text); return; }
        try { annalsMethod.invoke(corePlugin, type, text); }
        catch (ReflectiveOperationException e) { logger.info("[Annals:" + type + "] " + text); }
    }
}
