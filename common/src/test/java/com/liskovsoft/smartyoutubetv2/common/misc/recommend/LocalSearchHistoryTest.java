package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Pure-JVM tests for {@link LocalSearchHistory} (Freshtube v34.25).
 *
 * Regression: the search page showed no history row when YouTube's empty-query
 * suggest endpoint returned an empty list (region / sign-in dependent), or when
 * the fixed filter bar's padding pushed the history row out of view.
 */
public class LocalSearchHistoryTest {

    @Test
    public void add_mostRecentFirst_deduplicates() {
        List<String> h = LocalSearchHistory.add(null, "alpha");
        h = LocalSearchHistory.add(h, "beta");
        h = LocalSearchHistory.add(h, "alpha");
        assertEquals(Arrays.asList("alpha", "beta"), h);
    }

    @Test
    public void add_ignoresBlankQuery() {
        List<String> h = LocalSearchHistory.add(null, "  ");
        assertTrue(h.isEmpty());
        h = LocalSearchHistory.add(h, null);
        assertTrue(h.isEmpty());
    }

    @Test
    public void add_boundsToMaxEntries() {
        List<String> h = Collections.emptyList();
        for (int i = 0; i < LocalSearchHistory.MAX_ENTRIES + 5; i++) {
            h = LocalSearchHistory.add(h, "q" + i);
        }
        assertEquals(LocalSearchHistory.MAX_ENTRIES, h.size());
        assertEquals("q" + (LocalSearchHistory.MAX_ENTRIES + 4), h.get(0));
    }

    @Test
    public void encodeDecode_roundTrip_preservesDelimiterInQuery() {
        List<String> original = Arrays.asList("euv光刻机|中国", "hello | world", "normal");
        String encoded = LocalSearchHistory.encode(original);
        assertEquals(original, LocalSearchHistory.decode(encoded));
    }

    @Test
    public void decode_nullOrEmpty_returnsEmpty() {
        assertTrue(LocalSearchHistory.decode(null).isEmpty());
        assertTrue(LocalSearchHistory.decode("").isEmpty());
        assertTrue(LocalSearchHistory.decode("   ").isEmpty());
    }

    @Test
    public void merge_localBeforeRemote_deduplicates() {
        List<String> merged = LocalSearchHistory.merge(
                Arrays.asList("recentA", "recentB"),
                Arrays.asList("recentA", "suggestC", "suggestD"));
        assertEquals(Arrays.asList("recentA", "recentB", "suggestC", "suggestD"), merged);
    }

    @Test
    public void merge_serverEmpty_stillShowsLocalHistory() {
        List<String> merged = LocalSearchHistory.merge(Arrays.asList("recentA", "recentB"), null);
        assertEquals(Arrays.asList("recentA", "recentB"), merged);
    }

    @Test
    public void merge_bothEmpty_returnsEmpty() {
        assertTrue(LocalSearchHistory.merge(null, null).isEmpty());
    }
}
