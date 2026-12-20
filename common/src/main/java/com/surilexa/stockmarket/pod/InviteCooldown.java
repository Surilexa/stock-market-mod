package com.surilexa.stockmarket.pod;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Stops someone from inviting the same player over and over. Every time an invitation is taken back or
 * turned down, inviting that player again has to wait: a minute the first time, then longer. It counts
 * for all pods of the same creator. Pure Java so it can be unit tested.
 */
final class InviteCooldown {
    private static final long MINUTE = 60_000L;
    /** The wait after the first, second and any later time. */
    private static final long[] WAITS = {MINUTE, 10 * MINUTE, 60 * MINUTE};
    /** After this long without another one, it starts over. */
    static final long FORGET_MS = 24 * 60 * MINUTE;

    /** How often an invitation didn't work out, and when the last time was. */
    private record Undone(int times, long at) {}

    private record Pair(UUID by, UUID target) {}

    private final Map<Pair, Undone> undone = new HashMap<>();

    /** An open invitation was taken back or turned down. */
    void undone(UUID by, UUID target, long now) {
        undone.values().removeIf(u -> now - u.at() >= FORGET_MS);
        undone.merge(new Pair(by, target), new Undone(1, now), (before, one) -> new Undone(before.times() + 1, now));
    }

    /** How long until {@code by} may invite {@code target} again, or 0. */
    long left(UUID by, UUID target, long now) {
        Undone u = undone.get(new Pair(by, target));
        if (u == null) return 0;
        return Math.max(0, u.at() + WAITS[Math.min(u.times(), WAITS.length) - 1] - now);
    }
}
