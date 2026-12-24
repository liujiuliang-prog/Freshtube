package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure-JVM unit tests for the home feed channel frequency cap (Rule 6).
 *
 * Regression: the "Japanese pop" row showed 3 videos from the same visible
 * channel (Utada Hikaru). Root cause — the cap only counted channelId, which is
 * frequently missing on music/recommendation items, and the topic-based de-dup
 * fallback is disabled because the shipped channel_topics.txt is an empty
 * template. The cap now also counts the channel display name (author).
 */
public class HomeFeedFilterChannelCapTest {

    @Test
    public void sameChannelId_thirdVideoDropped() {
        Map<String, Integer> counts = new HashMap<>();
        assertFalse(HomeFeedFilter.applyChannelCap(counts, "UCutada", "宇多田ヒカル"));
        assertFalse(HomeFeedFilter.applyChannelCap(counts, "UCutada", "宇多田ヒカル"));
        assertTrue(HomeFeedFilter.applyChannelCap(counts, "UCutada", "宇多田ヒカル"));
    }

    @Test
    public void missingChannelId_capByAuthorName() {
        Map<String, Integer> counts = new HashMap<>();
        assertFalse(HomeFeedFilter.applyChannelCap(counts, null, "宇多田ヒカル"));
        assertFalse(HomeFeedFilter.applyChannelCap(counts, "", "宇多田ヒカル"));
        assertTrue(HomeFeedFilter.applyChannelCap(counts, null, "宇多田ヒカル"));
    }

    @Test
    public void sameAuthorDifferentChannelIds_thirdVideoDropped() {
        // Official / VEVO / regional duplicate channel ids, one visible artist.
        Map<String, Integer> counts = new HashMap<>();
        assertFalse(HomeFeedFilter.applyChannelCap(counts, "UCutadaOfficial", "宇多田ヒカル"));
        assertFalse(HomeFeedFilter.applyChannelCap(counts, "UCutadaVEVO", "宇多田ヒカル"));
        assertTrue(HomeFeedFilter.applyChannelCap(counts, "UCutadaRegional", "宇多田ヒカル"));
    }

    @Test
    public void authorNameCaseAndWhitespaceNormalized() {
        Map<String, Integer> counts = new HashMap<>();
        assertFalse(HomeFeedFilter.applyChannelCap(counts, null, "  Utada Hikaru "));
        assertFalse(HomeFeedFilter.applyChannelCap(counts, null, "UTADA HIKARU"));
        assertTrue(HomeFeedFilter.applyChannelCap(counts, null, "utada hikaru"));
    }

    @Test
    public void differentAuthorsIndependent() {
        Map<String, Integer> counts = new HashMap<>();
        assertFalse(HomeFeedFilter.applyChannelCap(counts, "UCa", " artist A "));
        assertFalse(HomeFeedFilter.applyChannelCap(counts, "UCb", "artist B"));
        assertFalse(HomeFeedFilter.applyChannelCap(counts, "UCc", "artist C"));
        // A hits its own cap without affecting B/C counters.
        assertFalse(HomeFeedFilter.applyChannelCap(counts, "UCa2", "artist A"));
        assertTrue(HomeFeedFilter.applyChannelCap(counts, "UCa3", "artist A"));
    }

    @Test
    public void droppedItemDoesNotConsumeOtherDimensionQuota() {
        // channel "UCx" already at cap with author "Z". An item with channelId
        // "UCx" but a fresh author "Y" is dropped by the channel dimension; it
        // must NOT consume author Y's quota.
        Map<String, Integer> counts = new HashMap<>();
        assertFalse(HomeFeedFilter.applyChannelCap(counts, "UCx", "Z"));
        assertFalse(HomeFeedFilter.applyChannelCap(counts, "UCx", "Z"));
        // Dropped by channel dimension (UCx at 2), author Y not yet counted.
        assertTrue(HomeFeedFilter.applyChannelCap(counts, "UCx", "Y"));
        assertFalse("dropped item must not consume author Y quota", counts.containsKey("author:y"));
        // So Y still has a full allowance of 2.
        assertFalse(HomeFeedFilter.applyChannelCap(counts, "UCy1", "Y"));
        assertFalse(HomeFeedFilter.applyChannelCap(counts, "UCy2", "Y"));
        assertTrue(HomeFeedFilter.applyChannelCap(counts, "UCy3", "Y"));
        assertEquals(2, counts.get("author:y").intValue());
    }
}
