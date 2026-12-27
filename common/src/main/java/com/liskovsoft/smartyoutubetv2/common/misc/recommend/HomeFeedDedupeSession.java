package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import java.util.HashSet;
import java.util.Set;

/**
 * Freshtube v34.25: session-scoped global video-id dedupe for the Home feed.
 *
 * <p>Previously {@code HomeFeedFilter.filter()} kept its {@code seenVideoIds} as a
 * local HashSet that only lived for a single filter call. YouTube's home feed
 * ({@code browseId=default}) routinely places the same video in several shelves
 * ("Recommended", "Discover new videos", "More topics"), and rows can arrive in
 * multiple async batches or via {@code continueGroup()} horizontal loading — all
 * of which bypassed that local set, so a video appeared 2–3 times across rows.</p>
 *
 * <p>This class owns a single session-level set shared by the initial whole-feed
 * filter and every continuation batch. Rows are consumed in order, so earlier
 * shelves (e.g. Recommended) claim a video first and later shelves only fill in
 * videos not already shown. It auto-expires after {@link #TTL_MS} and is explicitly
 * reset on account switch, pull-to-refresh and Home section re-entry.</p>
 *
 * <p>Pure JVM (no Android imports) so cross-batch / continuation / reset / TTL
 * semantics are all unit-testable.</p>
 */
public final class HomeFeedDedupeSession {
    /** Auto-reset after 3 hours so a long-lived session doesn't permanently suppress videos. */
    public static final long TTL_MS = 3 * 60 * 60 * 1000L;

    private final Set<String> mSeenVideoIds = new HashSet<>();
    private long mLastResetMs = Long.MIN_VALUE;

    /**
     * Claim a video id for display.
     *
     * @return {@code true} if the video was already seen (should be dropped),
     *         {@code false} if it is new and has now been recorded.
     *         A null/blank video id is never claimed and never blocks (returns false).
     */
    public synchronized boolean claim(String videoId, long nowMs) {
        if (mLastResetMs == Long.MIN_VALUE || nowMs - mLastResetMs >= TTL_MS || nowMs < mLastResetMs) {
            reset(nowMs);
        }
        if (videoId == null || videoId.trim().isEmpty()) {
            return false;
        }
        return !mSeenVideoIds.add(videoId);
    }

    /** Explicitly clear the session (account switch / refresh / Home re-entry). */
    public synchronized void reset(long nowMs) {
        mSeenVideoIds.clear();
        mLastResetMs = nowMs;
    }

    /** Number of distinct video ids claimed in the current session (for tests). */
    public synchronized int size() {
        return mSeenVideoIds.size();
    }
}
