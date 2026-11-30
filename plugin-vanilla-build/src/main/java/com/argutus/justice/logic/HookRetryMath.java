package com.argutus.justice.logic;

import java.util.Collection;

/**
 * The hook retry driver's decision logic (SPEC §J1: the hook seams
 * and their degradation matrix), pure and tested. Audit sweep 1.1.1
 * (HIGH-1). Ported from ArgutusNPCs 1.4.2 (§34), where the same
 * disease bit first: lazy hook resolution alone is not enough, because
 * nothing guarantees a later available() call on a quiet server — the
 * driver is the guaranteed caller.
 *
 * The driver attempts each PENDING hook on an interval until the hook
 * reaches a terminal state:
 *   CONNECTED  — resolve() succeeded;
 *   FAILED     — resolve() cached a genuine failure (real signature
 *                problem against an enabled target): never retried;
 *   EXHAUSTED  — the attempt budget ran out (target plugin absent or
 *                never enabled): never retried, so the driver cannot
 *                spin forever on a hook that will never connect.
 * When every tracked hook is terminal, the task cancels itself.
 */
public final class HookRetryMath {

    public enum State { PENDING, CONNECTED, FAILED, EXHAUSTED }

    private HookRetryMath() {}

    /** Terminal states are never attempted again. */
    public static boolean isDone(State s) { return s != State.PENDING; }

    /**
     * State after one attempt. {@code attemptsMade} counts the attempt
     * just performed (1-based). Connected wins over everything; a hard
     * failure stops the hook even with budget left; otherwise the hook
     * stays PENDING until the budget is spent.
     */
    public static State afterAttempt(boolean connected, boolean hardFailed, int attemptsMade, int maxAttempts) {
        if (connected) return State.CONNECTED;
        if (hardFailed) return State.FAILED;
        if (attemptsMade >= Math.max(1, maxAttempts)) return State.EXHAUSTED;
        return State.PENDING;
    }

    /**
     * Is an attempt due for a PENDING hook? {@code lastAttemptTick < 0}
     * means never attempted — due immediately.
     */
    public static boolean attemptDue(State s, long lastAttemptTick, long nowTick, long intervalTicks) {
        if (s != State.PENDING) return false;
        if (lastAttemptTick < 0) return true;
        return nowTick - lastAttemptTick >= Math.max(1, intervalTicks);
    }

    /** True when every hook is in a terminal state (driver may cancel). */
    public static boolean allDone(Collection<State> states) {
        for (State s : states) if (!isDone(s)) return false;
        return true;
    }
}
