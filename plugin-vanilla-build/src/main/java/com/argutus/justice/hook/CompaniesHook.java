package com.argutus.justice.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusCompanies (softdepend), house pattern —
 * minimal corrections-industry surface for Justice (SPEC §J13): a
 * company in the security/corrections industry may hold a faction's
 * prisoners under contract, so Justice needs to enumerate companies,
 * identify them by id/name, and move per-diem money in and out of their
 * treasuries. The company holds bodies, it never judges — no sentencing
 * surface exists here, deliberately (JusticeMath.companyMaySentence is
 * a hard false).
 *
 * Resolved API (same shape ArgutusNpcs' CompaniesHook verifies):
 *   ArgutusCompanies#manager() -> CompanyManager: companies(), byId(UUID),
 *   save()
 *   Company: id(), name(), ceo(), industry(), treasury(),
 *   treasuryDeposit(double), treasuryWithdraw(double), memberCount()
 *
 * If Companies is absent: no private prisons; faction-run facilities
 * are unaffected.
 */
public final class CompaniesHook implements RetryableHook {

    public record CompanyInfo(UUID id, String name, UUID ceo, String industry, double treasury, int memberCount) {}

    private final Logger logger;
    private boolean resolved, ok;
    private boolean absentWarned, notReadyWarned;
    private Object manager;
    private Method companiesM, byIdM, saveM;
    private Method cId, cName, cCeo, cIndustry, cTreasury, cTreasuryDeposit, cTreasuryWithdraw, cMemberCount;

    public CompaniesHook(Logger logger) { this.logger = logger; }

    private boolean resolve() {
        if (resolved) return ok;
        // Audit sweep 1.1.1 (HIGH-1): NPCs 1.4.2 semantics — transients
        // (absent / not yet enabled / manager() still null) NEVER latch;
        // only a genuine reflective failure against an ENABLED target
        // hard-caches, with a distinguishing HARD-FAILED log line.
        Plugin plugin = Bukkit.getPluginManager().getPlugin("ArgutusCompanies");
        if (plugin == null) {
            if (!absentWarned) {
                absentWarned = true;
                logger.info("ArgutusCompanies not present (yet) - Justice private (company-run) prisons wait; the hook will retry.");
            }
            return false;
        }
        if (!plugin.isEnabled()) {
            if (!notReadyWarned) {
                notReadyWarned = true;
                logger.info("ArgutusCompanies present but not enabled yet - Justice companies hook will retry.");
            }
            return false;
        }
        resolved = true;
        try {
            Object mgrObj = plugin.getClass().getMethod("manager").invoke(plugin);
            if (mgrObj == null) {
                // Enabled but its manager is not built yet: transient null-seam.
                resolved = false;
                if (!notReadyWarned) {
                    notReadyWarned = true;
                    logger.info("ArgutusCompanies enabled but manager() is null - Justice companies hook will retry.");
                }
                return false;
            }
            manager = mgrObj;
            Class<?> mgr = manager.getClass();
            companiesM = mgr.getMethod("companies");
            byIdM = mgr.getMethod("byId", UUID.class);
            try { saveM = mgr.getMethod("save"); } catch (NoSuchMethodException ignored) { saveM = null; }
            Class<?> companyClass = Class.forName("com.argutus.companies.model.Company");
            cId = companyClass.getMethod("id");
            cName = companyClass.getMethod("name");
            cCeo = companyClass.getMethod("ceo");
            cIndustry = companyClass.getMethod("industry");
            cTreasury = companyClass.getMethod("treasury");
            cTreasuryDeposit = companyClass.getMethod("treasuryDeposit", double.class);
            cTreasuryWithdraw = companyClass.getMethod("treasuryWithdraw", double.class);
            cMemberCount = companyClass.getMethod("memberCount");
            ok = true;
            logger.info("ArgutusCompanies hooked - Justice corrections-industry contracts live.");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("ArgutusCompanies hook HARD-FAILED (" + e.getMessage() + ") - genuine signature "
                    + "failure against an enabled ArgutusCompanies; cached for this session, private prisons OFF.");
            ok = false;
            return false;
        }
    }

    public boolean available() { return resolve(); }

    @Override public String hookName() { return "ArgutusCompanies"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return resolved && ok; }
    @Override public boolean isHardFailed() { return resolved && !ok; }

    private CompanyInfo info(Object co) {
        if (co == null) return null;
        try {
            return new CompanyInfo((UUID) cId.invoke(co), (String) cName.invoke(co), (UUID) cCeo.invoke(co),
                    (String) cIndustry.invoke(co), ((Number) cTreasury.invoke(co)).doubleValue(),
                    ((Number) cMemberCount.invoke(co)).intValue());
        } catch (ReflectiveOperationException e) { return null; }
    }

    /** All companies on the Companies books (companies() may be a Map or a Collection). */
    public List<CompanyInfo> companies() {
        List<CompanyInfo> out = new ArrayList<>();
        if (!resolve()) return out;
        try {
            Object all = companiesM.invoke(manager);
            if (all instanceof Map<?, ?> map) for (Object co : map.values()) { CompanyInfo i = info(co); if (i != null) out.add(i); }
            else if (all instanceof Collection<?> col) for (Object co : col) { CompanyInfo i = info(co); if (i != null) out.add(i); }
        } catch (ReflectiveOperationException ignored) {}
        return out;
    }

    public CompanyInfo byId(UUID id) {
        if (!resolve() || id == null) return null;
        try { return info(byIdM.invoke(manager, id)); }
        catch (ReflectiveOperationException e) { return null; }
    }

    /** First company whose name matches, case-insensitive; null when none. */
    public CompanyInfo byName(String name) {
        if (name == null || name.isBlank()) return null;
        for (CompanyInfo c : companies()) if (c.name() != null && c.name().equalsIgnoreCase(name)) return c;
        return null;
    }

    public boolean treasuryDeposit(UUID companyId, double amount) {
        if (!resolve() || companyId == null || amount <= 0) return false;
        try {
            Object co = byIdM.invoke(manager, companyId);
            if (co == null) return false;
            Object r = cTreasuryDeposit.invoke(co, amount);
            if (r instanceof Boolean b && !b) return false;
            if (saveM != null) saveM.invoke(manager);
            return true;
        } catch (ReflectiveOperationException e) { return false; }
    }

    /** False when the company is absent or its treasury cannot cover the amount. */
    public boolean treasuryWithdraw(UUID companyId, double amount) {
        if (!resolve() || companyId == null || amount <= 0) return false;
        try {
            Object co = byIdM.invoke(manager, companyId);
            if (co == null) return false;
            if (((Number) cTreasury.invoke(co)).doubleValue() < amount) return false;
            Object r = cTreasuryWithdraw.invoke(co, amount);
            if (r instanceof Boolean b && !b) return false;
            if (saveM != null) saveM.invoke(manager);
            return true;
        } catch (ReflectiveOperationException e) { return false; }
    }
}
