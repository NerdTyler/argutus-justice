package com.argutus.justice.logic;

import com.argutus.justice.model.BoutRec;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * GUI-flow rules (SPEC §J9 + the INTERFACE LAW; 1.1.6, GUI-flow
 * audit): the pure decisions the hub renders by — which civil bouts a viewer may walk to, how a two-click
 * arm resolves, and where a panel's Back button leads. Kept Bukkit-free
 * so the flow itself is unit-pinned, in the house style of JusticeMath.
 */
public final class FlowMath {

    private FlowMath() {}

    /**
     * A civil bout is walkable by its two parties and by an authority of
     * the arbitrating faction — nobody else has business on its panel.
     * Only live CIVIL bouts qualify: criminal bouts ride their case
     * panel, and a terminal bout has no consent or result left to give.
     */
    public static boolean civilBoutVisibleTo(BoutRec b, String viewerKey, boolean authorityOfBoutFaction) {
        if (b == null || !"CIVIL".equals(b.kind) || !b.isActive()) return false;
        if (viewerKey != null && (viewerKey.equals(b.accuserKey) || viewerKey.equals(b.accusedKey))) return true;
        return authorityOfBoutFaction;
    }

    /** The viewer's walkable civil bouts, in ledger order. */
    public static List<BoutRec> visibleCivilBouts(List<BoutRec> bouts, String viewerKey,
                                                    Set<UUID> authorityFactions) {
        List<BoutRec> out = new ArrayList<>();
        if (bouts == null) return out;
        for (BoutRec b : bouts) {
            boolean auth = b != null && b.faction != null && authorityFactions != null
                    && authorityFactions.contains(b.faction);
            if (civilBoutVisibleTo(b, viewerKey, auth)) out.add(b);
        }
        return out;
    }

    /**
     * The two-click arm (the Execute pattern, generalized): the first
     * click on a key ARMS it and returns false (nothing executes); the
     * second click on the same key DISARMS and returns true (execute).
     * Keys are independent — arming one act never arms another.
     */
    public static boolean armClick(Set<String> armed, String key) {
        if (armed.contains(key)) {
            armed.remove(key);
            return true;
        }
        armed.add(key);
        return false;
    }

    /** Is this exact act currently armed for its second click? */
    public static boolean isArmed(Set<String> armed, String key) {
        return armed != null && armed.contains(key);
    }

    /**
     * Session-state liveness (1.1.8, shipped-code audit NEW-2): a chat
     * capture or two-click arm stamped at {@code armedAtMillis} is live
     * at {@code nowMillis} only inside its TTL window — live strictly
     * before {@code armedAt + ttl}. A non-positive TTL means the state
     * never expires; an unstamped state (0) is never live under a
     * positive TTL. Expired state consumes nothing: a lapsed capture
     * lets the message post as ordinary chat, and a lapsed arm re-arms
     * instead of executing.
     */
    public static boolean stateLive(long armedAtMillis, long nowMillis, long ttlMillis) {
        if (ttlMillis <= 0) return true;
        return armedAtMillis > 0 && nowMillis - armedAtMillis < ttlMillis;
    }

    /**
     * The expiring two-click arm (1.1.8): the stamp map IS the armed
     * set (key -> armed-at millis). The first click arms and returns
     * false; a second click INSIDE the window disarms and returns true
     * (execute); a second click AFTER the window re-arms at
     * {@code nowMillis} and returns false — a stale arm never fires.
     */
    public static boolean armClickAt(java.util.Map<String, Long> stamps, String key,
                                     long nowMillis, long ttlMillis) {
        Long at = stamps.get(key);
        if (at != null && stateLive(at, nowMillis, ttlMillis)) {
            stamps.remove(key);
            return true;
        }
        stamps.put(key, nowMillis);
        return false;
    }

    /** Is this act armed AND still inside its window? (The render read for {@link #armClickAt}.) */
    public static boolean isArmedAt(java.util.Map<String, Long> stamps, String key,
                                    long nowMillis, long ttlMillis) {
        Long at = stamps == null ? null : stamps.get(key);
        return at != null && stateLive(at, nowMillis, ttlMillis);
    }

    /**
     * The Case panel's review render gate (1.1.8, shipped-code audit
     * NEW-3): the Uphold/Reduce/Void buttons render only when the
     * manager would act — the viewer is an authority of the case's
     * faction, the case awaits review, AND the faction's constitution
     * grants a court-review power ({@code JusticeManager.reviewCase}
     * refuses without one). The render now reads the same predicate
     * the act enforces; the manager's refusal stays as backstop.
     */
    public static boolean reviewRenderable(boolean authority, boolean awaitingReview,
                                           boolean constitutionReviewPower) {
        return authority && awaitingReview && constitutionReviewPower;
    }

    /**
     * Where a panel's Back button leads: the parent panel on the walked
     * path, not always the hub (GUI-flow audit S1). Panels not listed
     * here are hub children and keep "nav:HUB".
     */
    public static String parentAction(String view, String contextId) {
        if (view == null) return "nav:HUB";
        return switch (view) {
            case "OFFENSE" -> "nav:WARRANTS";
            case "CASE", "SENTENCE" -> contextId == null || contextId.isEmpty()
                    ? "nav:DOCKET" : parentOfCase(view, contextId);
            case "FACILITY", "CONTRACTS" -> "nav:PRISONS";
            case "CUSTODY" -> contextId == null || contextId.isEmpty()
                    ? "nav:PRISONS" : "facility:" + contextId;
            case "RAPSHEET" -> "nav:RECORDS";
            default -> "nav:HUB";
        };
    }

    private static String parentOfCase(String view, String contextId) {
        // Sentence's parent is its Case; a Case's parent is the Docket.
        return "SENTENCE".equals(view) ? "case:" + contextId : "nav:DOCKET";
    }

    /**
     * A FINAL case is DECIDED: a human sentence has landed and closed
     * it (1.1.7, GUI-flow re-audit NEW-1). The sentence leaves the
     * GUILTY verdict on the record, so the conviction test alone
     * re-admits a FINAL case — decidedness is its own question, and
     * it is asked first.
     */
    public static boolean caseDecided(String state) {
        return "FINAL".equals(state);
    }

    /**
     * The sentence gate the case panel renders by and
     * {@code JusticeManager.sentence} refuses by (1.1.7): a sentence
     * can land only on a case that stands convicted (HUMAN_TRIED, or
     * a GUILTY verdict on record) AND is not already decided — so the
     * button never offers what the manager will refuse, and a FINAL
     * case can never be sentenced (and fined) a second time.
     */
    public static boolean sentenceable(String state, String verdict) {
        return !caseDecided(state) && ("HUMAN_TRIED".equals(state) || "GUILTY".equals(verdict));
    }

    /**
     * Where a Case panel's Back leads, by the panel that OPENED the
     * case (1.1.7, GUI-flow re-audit NEW-2): the Docket is the
     * canonical parent, but a case opened from Your Case (the
     * accused's own rows) or the Records review queue backs to the
     * panel the player actually came from. Unknown origins keep the
     * Docket.
     */
    public static String caseParentAction(String origin) {
        if (origin == null) return "nav:DOCKET";
        return switch (origin) {
            case "YOURCASE" -> "nav:YOURCASE";
            case "RECORDS" -> "nav:RECORDS";
            default -> "nav:DOCKET";
        };
    }
}
