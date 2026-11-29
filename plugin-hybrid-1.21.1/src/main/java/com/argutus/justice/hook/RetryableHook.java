package com.argutus.justice.hook;

/**
 * Audit sweep 1.1.1 (HIGH-1) — the contract the hook retry driver
 * drives, ported from ArgutusNPCs 1.4.2's proven pattern. Every hook
 * in this package implements it with the same semantics:
 *
 *   - a TRANSIENT outcome (target plugin absent, present but not yet
 *     enabled, or its manager() still null) is NEVER cached — the
 *     next attempt retries;
 *   - a GENUINE failure (reflective signature problem against an
 *     ENABLED target) IS cached, with a distinguishing HARD-FAILED
 *     log line, and is terminal;
 *   - success is cached and terminal.
 *
 * attemptConnect() is the hook's existing available(); isConnected()
 * and isHardFailed() read the cached resolution state WITHOUT
 * triggering a new attempt, so the driver can classify the outcome of
 * the attempt it just made via HookRetryMath.
 */
public interface RetryableHook {

    /** Display name for driver log lines (the target plugin / seam). */
    String hookName();

    /** Trigger (or read) a resolution attempt; true when connected. */
    boolean attemptConnect();

    /** True only when resolution has completed successfully. */
    boolean isConnected();

    /** True only when resolution has completed with a cached genuine failure. */
    boolean isHardFailed();
}
