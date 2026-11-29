package com.argutus.justice.hook;

import com.argutus.justice.logic.JusticeMath;
import com.argutus.justice.logic.PrisonMath;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusFactions (softdepend) — the house pattern,
 * adapted from ArgutusCrown's hook for Justice's needs: faction identity
 * and government, member ranks, war state, relations, treasury moves, and
 * the Factions 1.4.0 constitution surface (ConstitutionView +
 * constitutionHook) that gates law codes, imprisonment, private prisons,
 * commutation and court review (SPEC §J2/§J5/§J6/§J13). If Factions is
 * absent, available() is false and Justice does not enable its faction
 * systems (SPEC §J1: law needs a lawgiver).
 *
 * Resolved API (verified against Factions 1.4.0):
 *   ArgutusFactions#manager() -> FactionManager: factionOf(UUID), byId(UUID),
 *   factions(), wars(), relationBetween(Faction, Faction), save()
 *   ArgutusFactions#constitutionOf(UUID) -> ConstitutionView: government(),
 *   imprisonmentAllowed(), courtReviewPower(), statusOffenseAllowed(String)
 *   ArgutusFactions#constitutionHook() -> hook: privatePrisonAllowed(UUID,
 *   boolean), commutationAllowed(UUID, boolean), imprisonmentAllowed(UUID),
 *   courtReviewPower(UUID)
 *   Faction: id(), name(), governmentId(), leader(), members(), claims(),
 *   claimTimes(), treasury(), createdAt(), compositionStatus(),
 *   compositionRace(), compositionShare(), hasHome(), homeWorld/X/Z
 *   WarData (public fields): since, types, scoreA, scoreB, endedAt;
 *   method scoreFor(String pairKey, UUID factionId)
 *   TreasuryLedger: balance(), deposit(double), withdraw(double)
 *
 * The constitution methods are resolved tolerantly: an older Factions
 * build without them leaves every constitution*() accessor on its
 * JusticeMath / PrisonMath government fallback, never an exception.
 */
public final class FactionsHook implements RetryableHook {

    public record FactionInfo(UUID id, String name, String governmentId, UUID leader,
                              double treasuryBalance, Set<String> claims, Map<String, Long> claimTimes,
                              Map<UUID, Integer> memberRanks, long createdAt,
                              String compositionStatus, String compositionRace, double compositionShare,
                              String homeClaimKey) {
        public int memberCount() { return memberRanks.size(); }
        public int claimCount() { return claims.size(); }
    }

    public record WarInfo(UUID a, UUID b, long since, String types, double scoreA, double scoreB, long endedAt) {
        public double scoreFor(UUID factionId) { return factionId.equals(a) ? scoreA : scoreB; }
        public boolean active() { return endedAt <= 0; }
    }

    private final Logger logger;
    private boolean resolved, ok;
    private boolean absentWarned, notReadyWarned;
    private Object plugin;
    private Object manager;
    private Method factionOfMethod, byIdMethod, allFactionsMethod, warsMethod, relationMethod, saveMethod;
    private Method fId, fName, fGov, fLeader, fClaims, fClaimTimes, fTreasury, fMembers, fCreatedAt;
    private Method fCompositionStatus, fCompositionRace, fCompositionShare;
    private Method fHasHome, fHomeWorld, fHomeX, fHomeZ;
    private Method warScoreFor;
    private Field warSince, warTypes, warEndedAt;
    private Field memberRankField;
    private Method tBalance, tDeposit, tWithdraw;
    // Constitution surface (Factions 1.4.0) — all optional, resolved tolerantly.
    private Method constitutionOfMethod, constitutionHookMethod;
    private Object constitutionHookObj;
    private Method viewGovernment, viewImprisonment, viewCourtReview, viewStatusOffense;
    private Method hookPrivatePrison, hookCommutation, hookImprisonment, hookCourtReview;

    public FactionsHook(Logger logger) { this.logger = logger; }

    private boolean resolve() {
        if (resolved) return ok;
        // Audit sweep 1.1.1 (HIGH-1): NPCs 1.4.2 semantics — a TRANSIENT
        // outcome (target absent / not yet enabled / manager() still
        // null) is NEVER cached; only a genuine reflective failure
        // against an ENABLED target hard-caches, with a distinguishing
        // HARD-FAILED log line. Before 1.1.1 the first outcome was
        // latched permanently (resolved = true before the lookup).
        Plugin p = Bukkit.getPluginManager().getPlugin("ArgutusFactions");
        if (p == null) {
            if (!absentWarned) {
                absentWarned = true;
                logger.warning("ArgutusFactions not present (yet) - ArgutusJustice faction systems wait "
                        + "for it (law needs a lawgiver, SPEC J1); the hook will retry.");
            }
            return false;
        }
        if (!p.isEnabled()) {
            if (!notReadyWarned) {
                notReadyWarned = true;
                logger.info("ArgutusFactions present but not enabled yet - Justice factions hook will retry.");
            }
            return false;
        }
        resolved = true;
        try {
            plugin = p;
            manager = plugin.getClass().getMethod("manager").invoke(plugin);
            if (manager == null) {
                // Enabled but its manager is not built yet: transient null-seam.
                resolved = false;
                if (!notReadyWarned) {
                    notReadyWarned = true;
                    logger.info("ArgutusFactions enabled but manager() is null - Justice factions hook will retry.");
                }
                return false;
            }
            Class<?> mgr = manager.getClass();
            factionOfMethod = mgr.getMethod("factionOf", UUID.class);
            byIdMethod = mgr.getMethod("byId", UUID.class);
            allFactionsMethod = mgr.getMethod("factions");
            warsMethod = mgr.getMethod("wars");
            saveMethod = mgr.getMethod("save");
            Class<?> factionClass = Class.forName("com.argutus.factions.model.Faction");
            relationMethod = mgr.getMethod("relationBetween", factionClass, factionClass);
            fId = factionClass.getMethod("id");
            fName = factionClass.getMethod("name");
            fGov = factionClass.getMethod("governmentId");
            fLeader = factionClass.getMethod("leader");
            fClaims = factionClass.getMethod("claims");
            fClaimTimes = factionClass.getMethod("claimTimes");
            fTreasury = factionClass.getMethod("treasury");
            fMembers = factionClass.getMethod("members");
            fCreatedAt = factionClass.getMethod("createdAt");
            try { fCompositionStatus = factionClass.getMethod("compositionStatus"); } catch (NoSuchMethodException ignored) {}
            try { fCompositionRace = factionClass.getMethod("compositionRace"); } catch (NoSuchMethodException ignored) {}
            try { fCompositionShare = factionClass.getMethod("compositionShare"); } catch (NoSuchMethodException ignored) {}
            try { fHasHome = factionClass.getMethod("hasHome"); fHomeWorld = factionClass.getMethod("homeWorld");
                  fHomeX = factionClass.getMethod("homeX"); fHomeZ = factionClass.getMethod("homeZ"); }
            catch (NoSuchMethodException ignored) { fHasHome = null; }
            Class<?> warClass = Class.forName("com.argutus.factions.FactionManager$WarData");
            warScoreFor = warClass.getMethod("scoreFor", String.class, UUID.class);
            warSince = warClass.getField("since");
            warTypes = warClass.getField("types");
            warEndedAt = warClass.getField("endedAt");
            Class<?> memberDataClass = Class.forName("com.argutus.factions.model.Faction$MemberData");
            memberRankField = memberDataClass.getField("rank");
            // Constitution surface: present on Factions 1.4.0, absent on older
            // builds — absence is a fallback, not a hook failure.
            try { constitutionOfMethod = plugin.getClass().getMethod("constitutionOf", UUID.class); }
            catch (NoSuchMethodException ignored) { constitutionOfMethod = null; }
            try { constitutionHookMethod = plugin.getClass().getMethod("constitutionHook"); }
            catch (NoSuchMethodException ignored) { constitutionHookMethod = null; }
            ok = true;
            logger.info("ArgutusFactions hooked - Justice law codes, courts and prisons live"
                    + (constitutionOfMethod != null || constitutionHookMethod != null
                        ? " (constitution surface resolved)." : " (no constitution surface - government math fallbacks)."));
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("ArgutusFactions hook HARD-FAILED (" + e.getMessage() + ") - genuine signature "
                    + "failure against an enabled ArgutusFactions; cached for this session, Justice faction systems off.");
            ok = false;
            return false;
        }
    }

    public boolean available() { return resolve(); }

    @Override public String hookName() { return "ArgutusFactions"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return resolved && ok; }
    @Override public boolean isHardFailed() { return resolved && !ok; }

    private boolean resolveTreasury(Object faction) {
        if (tBalance != null) return true;
        try {
            Object treasury = fTreasury.invoke(faction);
            if (treasury == null) return false;
            Class<?> ledger = treasury.getClass();
            tBalance = ledger.getMethod("balance");
            tDeposit = ledger.getMethod("deposit", double.class);
            tWithdraw = ledger.getMethod("withdraw", double.class);
            return true;
        } catch (ReflectiveOperationException e) { return false; }
    }

    private static int rankLevel(Object rankEnum) {
        if (rankEnum == null) return 1;
        return switch (String.valueOf(rankEnum)) {
            case "LEADER" -> 3;
            case "OFFICER" -> 2;
            case "RECRUIT" -> 0;
            default -> 1; // MEMBER
        };
    }

    private FactionInfo info(Object faction) {
        if (faction == null) return null;
        try {
            double bal = 0;
            if (resolveTreasury(faction)) bal = ((Number) tBalance.invoke(fTreasury.invoke(faction))).doubleValue();
            Set<String> claims = new HashSet<>();
            if (fClaims.invoke(faction) instanceof Set<?> s) for (Object o : s) claims.add(String.valueOf(o));
            Map<String, Long> times = new HashMap<>();
            if (fClaimTimes.invoke(faction) instanceof Map<?, ?> mm) for (var e : mm.entrySet())
                if (e.getValue() instanceof Number n) times.put(String.valueOf(e.getKey()), n.longValue());
            Map<UUID, Integer> ranks = new HashMap<>();
            if (fMembers.invoke(faction) instanceof Map<?, ?> mm) for (var e : mm.entrySet()) {
                if (e.getKey() instanceof UUID u && e.getValue() != null)
                    ranks.put(u, rankLevel(memberRankField.get(e.getValue())));
            }
            String homeKey = null;
            if (fHasHome != null && Boolean.TRUE.equals(fHasHome.invoke(faction))) {
                String w = (String) fHomeWorld.invoke(faction);
                double x = ((Number) fHomeX.invoke(faction)).doubleValue();
                double z = ((Number) fHomeZ.invoke(faction)).doubleValue();
                homeKey = w + ":" + Math.floorDiv((int) Math.floor(x), 16) + ":" + Math.floorDiv((int) Math.floor(z), 16);
            }
            return new FactionInfo(
                    (UUID) fId.invoke(faction), (String) fName.invoke(faction), (String) fGov.invoke(faction),
                    (UUID) fLeader.invoke(faction), bal, claims, times, ranks,
                    ((Number) fCreatedAt.invoke(faction)).longValue(),
                    fCompositionStatus != null ? (String) fCompositionStatus.invoke(faction) : "",
                    fCompositionRace != null ? (String) fCompositionRace.invoke(faction) : null,
                    fCompositionShare != null ? ((Number) fCompositionShare.invoke(faction)).doubleValue() : 0,
                    homeKey);
        } catch (ReflectiveOperationException e) { return null; }
    }

    public FactionInfo factionOf(UUID player) {
        if (!resolve()) return null;
        try { return info(factionOfMethod.invoke(manager, player)); }
        catch (ReflectiveOperationException e) { return null; }
    }

    public FactionInfo byId(UUID factionId) {
        if (!resolve() || factionId == null) return null;
        try { return info(byIdMethod.invoke(manager, factionId)); }
        catch (ReflectiveOperationException e) { return null; }
    }

    public List<FactionInfo> allFactions() {
        if (!available()) return List.of();
        try {
            Object all = allFactionsMethod.invoke(manager);
            List<FactionInfo> out = new ArrayList<>();
            if (all instanceof Map<?, ?> map) for (Object f : map.values()) { var i = info(f); if (i != null) out.add(i); }
            else if (all instanceof Collection<?> col) for (Object f : col) { var i = info(f); if (i != null) out.add(i); }
            return out;
        } catch (ReflectiveOperationException e) { return List.of(); }
    }

    /** All wars currently on the Factions books (ended wars are removed by Factions at peace). */
    public List<WarInfo> wars() {
        if (!available()) return List.of();
        try {
            Object wars = warsMethod.invoke(manager);
            if (!(wars instanceof Map<?, ?> map)) return List.of();
            List<WarInfo> out = new ArrayList<>();
            for (var e : map.entrySet()) {
                String key = String.valueOf(e.getKey());
                String[] parts = key.split("\\|");
                if (parts.length != 2) continue;
                UUID a, b;
                try { a = UUID.fromString(parts[0]); b = UUID.fromString(parts[1]); } catch (IllegalArgumentException ex) { continue; }
                Object wd = e.getValue();
                double sa = ((Number) warScoreFor.invoke(wd, key, a)).doubleValue();
                double sb = ((Number) warScoreFor.invoke(wd, key, b)).doubleValue();
                out.add(new WarInfo(a, b, warSince.getLong(wd), (String) warTypes.get(wd), sa, sb, warEndedAt.getLong(wd)));
            }
            return out;
        } catch (ReflectiveOperationException e) { return List.of(); }
    }

    public boolean atWarBetween(UUID a, UUID b) {
        for (WarInfo w : wars()) if (w.active() && ((w.a().equals(a) && w.b().equals(b)) || (w.a().equals(b) && w.b().equals(a)))) return true;
        return false;
    }

    public boolean isAtWar(UUID factionId) {
        for (WarInfo w : wars()) if (w.active() && (w.a().equals(factionId) || w.b().equals(factionId))) return true;
        return false;
    }

    public String relationBetween(UUID aId, UUID bId) {
        if (!resolve() || aId == null || bId == null) return "NEUTRAL";
        try {
            Object a = byIdMethod.invoke(manager, aId), b = byIdMethod.invoke(manager, bId);
            if (a == null || b == null) return "NEUTRAL";
            Object rel = relationMethod.invoke(manager, a, b);
            return rel == null ? "NEUTRAL" : String.valueOf(rel);
        } catch (ReflectiveOperationException e) { return "NEUTRAL"; }
    }

    public double treasuryBalance(UUID factionId) {
        FactionInfo i = byId(factionId);
        return i == null ? 0 : i.treasuryBalance();
    }

    public boolean treasuryDeposit(UUID factionId, double amount) {
        if (!resolve() || amount <= 0) return false;
        try {
            Object faction = byIdMethod.invoke(manager, factionId);
            if (faction == null || !resolveTreasury(faction)) return false;
            tDeposit.invoke(fTreasury.invoke(faction), amount);
            saveMethod.invoke(manager);
            return true;
        } catch (ReflectiveOperationException e) { return false; }
    }

    public boolean treasuryWithdraw(UUID factionId, double amount) {
        if (!resolve() || amount <= 0) return false;
        try {
            Object faction = byIdMethod.invoke(manager, factionId);
            if (faction == null || !resolveTreasury(faction)) return false;
            Object t = fTreasury.invoke(faction);
            if (((Number) tBalance.invoke(t)).doubleValue() < amount) return false;
            Object result = tWithdraw.invoke(t, amount);
            saveMethod.invoke(manager);
            return !(result instanceof Boolean b) || b;
        } catch (ReflectiveOperationException e) { return false; }
    }

    /** Move money between treasuries; returns the amount actually moved (0 if the source cannot pay). */
    public double transfer(UUID fromId, UUID toId, double amount) {
        if (amount <= 0) return 0;
        double avail = treasuryBalance(fromId);
        double move = Math.min(amount, avail);
        if (move <= 0) return 0;
        if (!treasuryWithdraw(fromId, move)) return 0;
        if (!treasuryDeposit(toId, move)) { treasuryDeposit(fromId, move); return 0; }
        return move;
    }

    // ------------------------------------------------------------ constitution (Factions 1.4.0)

    /** The faction's raw government id ("" when the faction or Factions is absent) — the fallback input. */
    private String governmentOf(UUID factionId) {
        FactionInfo i = byId(factionId);
        return i == null || i.governmentId() == null ? "" : i.governmentId();
    }

    /** ConstitutionView for a faction, or null when Factions predates the surface / has none. */
    private Object constitutionView(UUID factionId) {
        if (!resolve() || factionId == null || constitutionOfMethod == null) return null;
        try {
            Object view = constitutionOfMethod.invoke(plugin, factionId);
            if (view == null) return null;
            // Each view method resolves independently until it succeeds
            // (1.1.1, HIGH-1): one missing method never blocks the rest.
            Class<?> vc = view.getClass();
            if (viewGovernment == null) try { viewGovernment = vc.getMethod("government"); } catch (NoSuchMethodException ignored) {}
            if (viewImprisonment == null) try { viewImprisonment = vc.getMethod("imprisonmentAllowed"); } catch (NoSuchMethodException ignored) {}
            if (viewCourtReview == null) try { viewCourtReview = vc.getMethod("courtReviewPower"); } catch (NoSuchMethodException ignored) {}
            if (viewStatusOffense == null) try { viewStatusOffense = vc.getMethod("statusOffenseAllowed", String.class); } catch (NoSuchMethodException ignored) {}
            return view;
        } catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }

    /**
     * The plugin-level constitution hook object, or null when absent.
     * Audit sweep 1.1.1 (HIGH-1): the old constitutionHookTried one-shot
     * latch is gone — a null return (hook object not built yet) or an
     * invoke failure is TRANSIENT and retried on the next call; only a
     * non-null hook object is cached, with its method set resolved
     * tolerantly exactly once.
     */
    private Object constitutionHook() {
        if (!resolve() || constitutionHookMethod == null) return null;
        if (constitutionHookObj != null) return constitutionHookObj;
        try {
            Object hookObj = constitutionHookMethod.invoke(plugin);
            if (hookObj == null) return null;
            Class<?> hc = hookObj.getClass();
            try { hookPrivatePrison = hc.getMethod("privatePrisonAllowed", UUID.class, boolean.class); } catch (NoSuchMethodException ignored) {}
            try { hookCommutation = hc.getMethod("commutationAllowed", UUID.class, boolean.class); } catch (NoSuchMethodException ignored) {}
            try { hookImprisonment = hc.getMethod("imprisonmentAllowed", UUID.class); } catch (NoSuchMethodException ignored) {}
            try { hookCourtReview = hc.getMethod("courtReviewPower", UUID.class); } catch (NoSuchMethodException ignored) {}
            constitutionHookObj = hookObj;
        } catch (ReflectiveOperationException | RuntimeException e) { return null; }
        return constitutionHookObj;
    }

    /** The constitution's government for a faction; falls back to the faction's own governmentId(). */
    public String constitutionGovernment(UUID factionId) {
        Object view = constitutionView(factionId);
        if (view != null && viewGovernment != null) {
            try {
                Object g = viewGovernment.invoke(view);
                if (g != null && !String.valueOf(g).isBlank()) return String.valueOf(g);
            } catch (ReflectiveOperationException | RuntimeException ignored) {}
        }
        return governmentOf(factionId);
    }

    /** May this faction's law code enable the given (status) offense? (§J2 constitutional greying.) */
    public boolean constitutionStatusOffenseAllowed(UUID factionId, String offenseId) {
        Object view = constitutionView(factionId);
        if (view != null && viewStatusOffense != null) {
            try { return Boolean.TRUE.equals(viewStatusOffense.invoke(view, offenseId)); }
            catch (ReflectiveOperationException | RuntimeException ignored) {}
        }
        return JusticeMath.statusOffenseEnabled(constitutionGovernment(factionId), offenseId);
    }

    /** May this faction imprison at all? Anarchist codes are restitution-only (§J2/§J5). */
    public boolean constitutionImprisonmentAllowed(UUID factionId) {
        Object hook = constitutionHook();
        if (hook != null && hookImprisonment != null) {
            try { return Boolean.TRUE.equals(hookImprisonment.invoke(hook, factionId)); }
            catch (ReflectiveOperationException | RuntimeException ignored) {}
        }
        Object view = constitutionView(factionId);
        if (view != null && viewImprisonment != null) {
            try { return Boolean.TRUE.equals(viewImprisonment.invoke(view)); }
            catch (ReflectiveOperationException | RuntimeException ignored) {}
        }
        return JusticeMath.imprisonmentAllowed(constitutionGovernment(factionId));
    }

    /** May a company run a prison for this faction? (§J13 constitution gates; banArticle = the Republic ban article.) */
    public boolean constitutionPrivatePrisonAllowed(UUID factionId, boolean banArticle) {
        Object hook = constitutionHook();
        if (hook != null && hookPrivatePrison != null) {
            try { return Boolean.TRUE.equals(hookPrivatePrison.invoke(hook, factionId, banArticle)); }
            catch (ReflectiveOperationException | RuntimeException ignored) {}
        }
        return JusticeMath.privatePrisonAllowed(constitutionGovernment(factionId), banArticle);
    }

    /** May a prisoner buy out the rest of a term in this faction? (§J6 commutation gates.) */
    public boolean constitutionCommutationAllowed(UUID factionId, boolean serious) {
        Object hook = constitutionHook();
        if (hook != null && hookCommutation != null) {
            try { return Boolean.TRUE.equals(hookCommutation.invoke(hook, factionId, serious)); }
            catch (ReflectiveOperationException | RuntimeException ignored) {}
        }
        return PrisonMath.commutationAllowed(constitutionGovernment(factionId), serious);
    }

    /** Does this faction's constitution carry a court-review power (appeals / §J7 auto-review)? Defaults open (true). */
    public boolean constitutionCourtReviewPower(UUID factionId) {
        Object view = constitutionView(factionId);
        if (view != null && viewCourtReview != null) {
            try { return Boolean.TRUE.equals(viewCourtReview.invoke(view)); }
            catch (ReflectiveOperationException | RuntimeException ignored) {}
        }
        Object hook = constitutionHook();
        if (hook != null && hookCourtReview != null) {
            try { return Boolean.TRUE.equals(hookCourtReview.invoke(hook, factionId)); }
            catch (ReflectiveOperationException | RuntimeException ignored) {}
        }
        return true;
    }
}
