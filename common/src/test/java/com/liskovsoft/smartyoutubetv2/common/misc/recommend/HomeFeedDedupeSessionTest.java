package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure-JVM unit tests for {@link HomeFeedDedupeSession} (Freshtube v34.25).
 *
 * Regression: the same video appeared 2-3 times across Home shelves
 * ("Recommended", "Discover new videos", "More topics") because the old
 * seenVideoIds set was local to a single HomeFeedFilter.filter() call, so
 * async batches and continueGroup() continuations each got a fresh empty set.
 */
public class HomeFeedDedupeSessionTest {
    private static final long T0 = 1_000_000_000_000L;

    @Test
    public void firstClaimKeeps_secondClaimDrops() {
        HomeFeedDedupeSession session = new HomeFeedDedupeSession();
        assertFalse(session.claim("videoA", T0));
        assertTrue(session.claim("videoA", T0 + 1));
        assertEquals(1, session.size());
    }

    @Test
    public void earlierShelfClaimsFirst_laterShelfOnlyFillsNew() {
        HomeFeedDedupeSession session = new HomeFeedDedupeSession();
        // Shelf 1 "Recommended" claims A, B
        assertFalse(session.claim("A", T0));
        assertFalse(session.claim("B", T0));
        // Shelf 2 "Discover" has B (dup), C (new) -> B dropped, C kept
        assertTrue(session.claim("B", T0 + 1));
        assertFalse(session.claim("C", T0 + 1));
        // Shelf 3 "More topics" has A, B, C (all dup) and D
        assertTrue(session.claim("A", T0 + 2));
        assertTrue(session.claim("B", T0 + 2));
        assertTrue(session.claim("C", T0 + 2));
        assertFalse(session.claim("D", T0 + 2));
        assertEquals(4, session.size());
    }

    @Test
    public void continuationBatch_dropsVideosFromInitialBatch() {
        HomeFeedDedupeSession session = new HomeFeedDedupeSession();
        assertFalse(session.claim("A", T0));
        assertFalse(session.claim("B", T0));
        // Horizontal "more" continuation returns A, B again + E, F
        assertTrue(session.claim("A", T0 + 500));
        assertTrue(session.claim("B", T0 + 500));
        assertFalse(session.claim("E", T0 + 500));
        assertFalse(session.claim("F", T0 + 500));
        assertEquals(4, session.size());
    }

    @Test
    public void nullOrBlankVideoId_neverClaimsOrBlocks() {
        HomeFeedDedupeSession session = new HomeFeedDedupeSession();
        assertFalse(session.claim(null, T0));
        assertFalse(session.claim("", T0));
        assertFalse(session.claim("   ", T0));
        assertFalse(session.claim(null, T0 + 1));
        assertEquals(0, session.size());
    }

    @Test
    public void explicitReset_allowsPreviouslySeenVideosAgain() {
        HomeFeedDedupeSession session = new HomeFeedDedupeSession();
        assertFalse(session.claim("A", T0));
        assertTrue(session.claim("A", T0 + 1));
        session.reset(T0 + 2);
        assertEquals(0, session.size());
        assertFalse(session.claim("A", T0 + 3));
        assertTrue(session.claim("A", T0 + 3)); // second after reset is still a dup
        assertTrue(session.claim("A", T0 + 4));
    }

    @Test
    public void autoExpireAfterTtl_allowsPreviouslySeenVideosAgain() {
        HomeFeedDedupeSession session = new HomeFeedDedupeSession();
        assertFalse(session.claim("A", T0));
        assertTrue(session.claim("A", T0 + HomeFeedDedupeSession.TTL_MS - 1));
        // TTL elapsed -> session auto-resets
        assertFalse(session.claim("A", T0 + HomeFeedDedupeSession.TTL_MS));
        assertTrue(session.claim("A", T0 + HomeFeedDedupeSession.TTL_MS + 1));
    }

    @Test
    public void clockGoingBackwards_resetsSession() {
        HomeFeedDedupeSession session = new HomeFeedDedupeSession();
        assertFalse(session.claim("A", T0));
        assertFalse(session.claim("A", T0 - 1000)); // clock skew -> reset, A is fresh again
    }
}
