package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Pure JVM unit tests for composable gate + priority search ranking — no Android.
 */
public class SearchRankProfileTest {
    private static final long NOW = 1_700_000_000_000L;

    private static SearchResultRefiner.Candidate c(String id, int ageDays, long views,
                                                   int relevanceRank, int viewRank, int ratingRank) {
        SearchResultRefiner.Candidate c = new SearchResultRefiner.Candidate(id, "Transformer 详解 " + id);
        c.author = "ch-" + id;
        c.publishedAt = ageDays < 0 ? -1 : NOW - (long) ageDays * FeedRankingEngine.DAY_MS;
        c.publishedAgeDays = ageDays;
        c.keywordScore = 0.9;
        c.viewCount = views;
        c.relevanceRank = relevanceRank;
        c.viewRank = viewRank;
        c.ratingRank = ratingRank;
        c.nativeRank = relevanceRank;
        return c;
    }

    // ---------------- primitives ----------------

    @Test
    public void viewCountParsesEnglishChineseJapaneseKorean() {
        assertEquals(1_200_000L, SearchRankProfile.parseViewCount("Some Channel • 1.2M views • 3 days ago"));
        assertEquals(340_000L, SearchRankProfile.parseViewCount("某频道 · 34万次观看 · 3天前"));
        assertEquals(120_000_000L, SearchRankProfile.parseViewCount("频道 · 1.2亿次观看"));
        assertEquals(1234L, SearchRankProfile.parseViewCount("Channel • 1,234 views"));
        assertEquals(120_000L, SearchRankProfile.parseViewCount("チャンネル · 12万回視聴"));
        assertEquals(12_000L, SearchRankProfile.parseViewCount("채널 · 조회수 1.2만회"));
        assertEquals(-1L, SearchRankProfile.parseViewCount("Some Channel • 3 days ago"));
        assertEquals(-1L, SearchRankProfile.parseViewCount(null));
    }

    @Test
    public void rankNormAndGateTierAreMonotonic() {
        assertTrue(SearchRankProfile.rankNorm(0) > SearchRankProfile.rankNorm(5));
        assertTrue(SearchRankProfile.rankNorm(5) > SearchRankProfile.rankNorm(-1));
        assertEquals(0.5, SearchRankProfile.rankNorm(-1), 1e-9);
        assertEquals(2, SearchRankProfile.gateTier(0.9, 0.5));
        assertEquals(1, SearchRankProfile.gateTier(0.6, 0.5));
        assertEquals(0, SearchRankProfile.gateTier(0.3, 0.5));
        assertEquals(1, SearchRankProfile.gateTier(0.1, 0.0)); // ungated = single tier
    }

    // ---------------- gate + priority semantics ----------------

    @Test
    public void higherPriorityGateBeatsLowerPriorityStrength() {
        // QUALITY_FIRST: RELEVANCE(1, gate .45) > RATING(2, gate .30) > VIEWS(3)
        // A has strong rating & views but fails the RELEVANCE gate; B clears it.
        SearchRankProfile.Config cfg = SearchRankProfile.Config.fromPreset(
                SearchRankProfile.Preset.QUALITY_FIRST);
        SearchResultRefiner.Candidate a = c("a", 30, 9_000_000L, 20, 0, 0);
        SearchResultRefiner.Candidate b = c("b", 30, 10_000L, 0, 20, 20);
        a.keywordScore = 0.4;  // below relevance gate 0.45
        b.keywordScore = 0.95; // above relevance gate

        Comparator<SearchResultRefiner.Candidate> cmp = cfg.comparator(NOW);
        assertTrue("P1 gate must dominate P2/P3 strength", cmp.compare(a, b) > 0);
    }

    @Test
    public void ungatedBalancedProfileStillUsesViewsAndRatingByPriority() {
        SearchRankProfile.Config cfg = SearchRankProfile.Config.fromPreset(
                SearchRankProfile.Preset.BALANCED);
        // Same relevance, different views -> higher views wins.
        SearchResultRefiner.Candidate highViews = c("hv", 10, 5_000_000L, 0, 0, 5);
        SearchResultRefiner.Candidate lowViews = c("lv", 10, 2_000L, 0, 5, 0);
        assertTrue(cfg.comparator(NOW).compare(lowViews, highViews) > 0);

        // Same relevance AND views, different rating -> higher rating (rank 0) wins.
        highViews.viewCount = lowViews.viewCount;
        highViews.viewRank = lowViews.viewRank;
        assertTrue(cfg.comparator(NOW).compare(highViews, lowViews) > 0);
    }

    @Test
    public void qualityAndPopularPresetsRankDifferently() {
        SearchResultRefiner.Candidate rated = c("rated", 30, 50_000L, 5, 10, 0);
        SearchResultRefiner.Candidate popular = c("popular", 30, 8_000_000L, 5, 0, 10);

        Comparator<SearchResultRefiner.Candidate> quality = SearchRankProfile.Config.fromPreset(
                SearchRankProfile.Preset.QUALITY_FIRST).comparator(NOW);
        Comparator<SearchResultRefiner.Candidate> pop = SearchRankProfile.Config.fromPreset(
                SearchRankProfile.Preset.POPULAR).comparator(NOW);

        assertTrue("QUALITY_FIRST prefers rating", quality.compare(rated, popular) < 0);
        assertTrue("POPULAR prefers views", pop.compare(popular, rated) < 0);
    }

    @Test
    public void freshFirstPresetPromotesNewWithinSameRelevance() {
        SearchRankProfile.Config cfg = SearchRankProfile.Config.fromPreset(
                SearchRankProfile.Preset.FRESH_FIRST);
        SearchResultRefiner.Candidate fresh = c("fresh", 1, 1_000L, 1, 10, 10);
        SearchResultRefiner.Candidate old = c("old", 400, 9_000_000L, 0, 0, 0);
        // Both clear the relevance gate (0.45); FRESHNESS is P1.
        assertTrue(cfg.comparator(NOW).compare(old, fresh) > 0);
    }

    @Test
    public void customOrderIsHonored() {
        SearchRankProfile.Config cfg = SearchRankProfile.Config.custom(
                new SearchRankProfile.Dimension[]{
                        SearchRankProfile.Dimension.RATING,
                        SearchRankProfile.Dimension.VIEWS,
                        SearchRankProfile.Dimension.RELEVANCE,
                        SearchRankProfile.Dimension.FRESHNESS},
                new double[]{0.3, 0.0, 0.0, 0.0});
        assertEquals(SearchRankProfile.Preset.CUSTOM, cfg.preset);
        assertEquals(SearchRankProfile.Dimension.RATING, cfg.orderedDimensions().get(0));
        SearchResultRefiner.Candidate rated = c("rated", 30, 50_000L, 10, 10, 0);
        SearchResultRefiner.Candidate popular = c("popular", 30, 8_000_000L, 0, 0, 10);
        assertTrue(cfg.comparator(NOW).compare(rated, popular) < 0);
    }

    // ---------------- end-to-end with refiner ----------------

    @Test
    public void refineAppliesProfileWithoutRelaxingExactUserConstraints() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.rankProfile = SearchRankProfile.Config.fromPreset(SearchRankProfile.Preset.POPULAR);
        cfg.maxAgeDays = 30;

        SearchResultRefiner.Candidate offWindow = c("off", 200, 99_000_000L, 0, 0, 0);
        SearchResultRefiner.Candidate popular = c("pop", 5, 5_000_000L, 1, 0, 2);
        SearchResultRefiner.Candidate rated = c("rated", 5, 60_000L, 0, 3, 0);

        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(offWindow, rated, popular), "Transformer", NOW, cfg);
        assertEquals(2, r.items.size());
        assertEquals("pop", r.items.get(0).id);   // POPULAR gate + views wins
        assertEquals("rated", r.items.get(1).id);
    }

    @Test
    public void profileComparatorIsDeterministic() {
        List<SearchResultRefiner.Candidate> in = new ArrayList<>(Arrays.asList(
                c("a", 3, 100_000L, 0, 2, 1),
                c("b", 3, 400_000L, 1, 1, 0),
                c("c", 3, 900_000L, 2, 0, 2)));
        Comparator<SearchResultRefiner.Candidate> cmp =
                SearchRankProfile.Config.fromPreset(SearchRankProfile.Preset.BALANCED).comparator(NOW);
        List<SearchResultRefiner.Candidate> first = new ArrayList<>(in);
        List<SearchResultRefiner.Candidate> second = new ArrayList<>(in);
        Collections.sort(first, cmp);
        Collections.sort(second, cmp);
        for (int i = 0; i < first.size(); i++) {
            assertEquals(first.get(i).id, second.get(i).id);
        }
    }
}
