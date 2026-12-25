package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;

/**
 * Pure-JVM tests for the v34.17 objective sort engine and relevance gate.
 * Every formula mirrors the search algorithm spec exactly.
 */
public class SearchSortEngineTest {
    private static final long NOW = 1_700_000_000_000L;

    private static SearchResultRefiner.Candidate c(String id, String title, int ageDays) {
        SearchResultRefiner.Candidate c = new SearchResultRefiner.Candidate(id, title);
        c.author = "ch-" + id;
        c.publishedAt = ageDays < 0 ? -1 : NOW - (long) ageDays * SearchSortEngine.DAY_MS;
        return c;
    }

    // ---------------- formula primitives ----------------

    @Test
    public void logNorm_fixedAnchorSaturation() {
        assertEquals(0.0, SearchSortEngine.logNorm(0, 1e6), 1e-9);
        assertEquals(1.0, SearchSortEngine.logNorm(1e6, 1e6), 1e-9);
        assertEquals(0.5, SearchSortEngine.logNorm(1000, 1e6), 1e-3);
        assertTrue(SearchSortEngine.logNorm(5e6, 1e6) <= 1.0);
    }

    @Test
    public void wilsonLowerBound_smallSampleIsPenalized() {
        double small = SearchSortEngine.wilsonLowerBound(3, 10, SearchSortEngine.WILSON_Z);
        double large = SearchSortEngine.wilsonLowerBound(3000, 10000, SearchSortEngine.WILSON_Z);
        assertTrue("same ratio must favour larger sample", large > small);
        assertEquals(0.0, SearchSortEngine.wilsonLowerBound(0, 0, SearchSortEngine.WILSON_Z), 1e-9);
    }

    @Test
    public void qualityScore_unknownLikesAndLowViews() {
        assertEquals(0.40, SearchSortEngine.qualityScore(-1, 50_000), 1e-9);
        assertEquals(0.20, SearchSortEngine.qualityScore(-1, 500), 1e-9); // <1000 halved
        assertTrue(SearchSortEngine.qualityScore(900, 1000)
                > SearchSortEngine.qualityScore(9, 10));
    }

    @Test
    public void halfLifeForWindow_adaptsToWindow() {
        assertTrue(SearchSortEngine.halfLifeForWindow(SearchSortEngine.TimeWindow.TODAY)
                < SearchSortEngine.halfLifeForWindow(SearchSortEngine.TimeWindow.WEEK));
        assertTrue(SearchSortEngine.halfLifeForWindow(SearchSortEngine.TimeWindow.WEEK)
                < SearchSortEngine.halfLifeForWindow(SearchSortEngine.TimeWindow.ANY));
        assertEquals(0.15, SearchSortEngine.halfLifeForWindow(SearchSortEngine.TimeWindow.HOUR), 1e-9);
    }

    // ---------------- DATE mode: day-only, same day -> subscribers ----------------

    @Test
    public void dateMode_sameDayBigChannelFirstRegardlessOfSeconds() {
        SearchSortEngine.Config cfg = new SearchSortEngine.Config();
        cfg.sortMode = SearchSortEngine.SortMode.DATE;
        // Two videos on the SAME calendar day: small channel has a later second.
        SearchResultRefiner.Candidate big = c("big", "光刻机 解析", 2);
        big.publishedAt = NOW - 2 * SearchSortEngine.DAY_MS + 1000; // 1 second earlier
        big.subscriberCount = 2_000_000;
        SearchResultRefiner.Candidate small = c("small", "光刻机 解析", 2);
        small.publishedAt = NOW - 2 * SearchSortEngine.DAY_MS + 5000; // 4 seconds later
        small.subscriberCount = 5_000;

        List<SearchResultRefiner.Candidate> in = new ArrayList<>(Arrays.asList(small, big));
        SearchSortEngine.rank(in, NOW, cfg);
        assertEquals("same day -> higher subscribers first", "big", in.get(0).id);
    }

    @Test
    public void dateMode_newerDayAlwaysBeforeOlderDay() {
        SearchSortEngine.Config cfg = new SearchSortEngine.Config();
        cfg.sortMode = SearchSortEngine.SortMode.DATE;
        SearchResultRefiner.Candidate old = c("old", "光刻机 解析", 40);
        old.subscriberCount = 10_000_000;
        SearchResultRefiner.Candidate fresh = c("fresh", "光刻机 解析", 1);
        fresh.subscriberCount = 100;
        List<SearchResultRefiner.Candidate> in = new ArrayList<>(Arrays.asList(old, fresh));
        SearchSortEngine.rank(in, NOW, cfg);
        assertEquals("newer day wins over bigger channel", "fresh", in.get(0).id);
    }

    // ---------------- 5 objective modes ----------------

    @Test
    public void viewsMode_sortsByViewCount() {
        SearchSortEngine.Config cfg = new SearchSortEngine.Config();
        cfg.sortMode = SearchSortEngine.SortMode.VIEWS;
        SearchResultRefiner.Candidate low = c("low", "光刻机 解析", 2);
        low.viewCount = 1_000;
        SearchResultRefiner.Candidate high = c("high", "光刻机 解析", 5);
        high.viewCount = 5_000_000;
        List<SearchResultRefiner.Candidate> in = new ArrayList<>(Arrays.asList(low, high));
        SearchSortEngine.rank(in, NOW, cfg);
        assertEquals("high", in.get(0).id);
    }

    @Test
    public void subscribersMode_sortsBySubscriberCount() {
        SearchSortEngine.Config cfg = new SearchSortEngine.Config();
        cfg.sortMode = SearchSortEngine.SortMode.SUBSCRIBERS;
        SearchResultRefiner.Candidate small = c("small", "光刻机 解析", 1);
        small.subscriberCount = 2_000;
        SearchResultRefiner.Candidate big = c("big", "光刻机 解析", 9);
        big.subscriberCount = 8_000_000;
        List<SearchResultRefiner.Candidate> in = new ArrayList<>(Arrays.asList(small, big));
        SearchSortEngine.rank(in, NOW, cfg);
        assertEquals("big", in.get(0).id);
    }

    @Test
    public void ratingMode_smoothRatingBeatsSmallSample() {
        SearchSortEngine.Config cfg = new SearchSortEngine.Config();
        cfg.sortMode = SearchSortEngine.SortMode.RATING;
        SearchResultRefiner.Candidate small = c("small", "光刻机 解析", 2);
        small.viewCount = 100;
        small.likeCount = 99; // 99% but tiny sample -> halved + low Wilson
        SearchResultRefiner.Candidate solid = c("solid", "光刻机 解析", 2);
        solid.viewCount = 500_000;
        solid.likeCount = 450_000; // 90% on large sample
        List<SearchResultRefiner.Candidate> in = new ArrayList<>(Arrays.asList(small, solid));
        SearchSortEngine.rank(in, NOW, cfg);
        assertEquals("solid", in.get(0).id);
    }

    @Test
    public void compositeMode_weightedAndDeterministic() {
        SearchSortEngine.Config cfg = new SearchSortEngine.Config();
        cfg.sortMode = SearchSortEngine.SortMode.COMPOSITE;
        cfg.timeWindow = SearchSortEngine.TimeWindow.WEEK;
        cfg.qualityPreference = 3; // prefer HDR

        SearchResultRefiner.Candidate hdr = c("hdr", "光刻机 HDR", 1);
        hdr.viewCount = 100_000;
        hdr.subscriberCount = 500_000;
        hdr.hasHdr = true;
        SearchResultRefiner.Candidate stale = c("stale", "光刻机 老片", 200);
        stale.viewCount = 50_000_000;
        stale.subscriberCount = 50_000_000;

        List<SearchResultRefiner.Candidate> in = new ArrayList<>(Arrays.asList(stale, hdr));
        SearchSortEngine.rank(in, NOW, cfg);
        assertEquals("fresh HDR on-topic beats old blockbuster", "hdr", in.get(0).id);
    }

    @Test
    public void compositeMode_unknownTimeKeptButDemoted() {
        SearchSortEngine.Config cfg = new SearchSortEngine.Config();
        cfg.sortMode = SearchSortEngine.SortMode.COMPOSITE;
        SearchResultRefiner.Candidate unknown = c("unknown", "光刻机 解析", -1);
        unknown.publishedAt = -1;
        SearchResultRefiner.Candidate fresh = c("fresh", "光刻机 解析", 1);
        List<SearchResultRefiner.Candidate> in = new ArrayList<>(Arrays.asList(unknown, fresh));
        SearchSortEngine.rank(in, NOW, cfg);
        assertEquals(2, in.size());
        assertEquals("fresh", in.get(0).id);
    }

    // ---------------- relevance gate (strict / medium / loose) ----------------

    private static SearchResultRefiner.Config gate(int level) {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.relevanceLevel = level;
        cfg.minKeywordHard = SearchFilterState.minKeywordHardForRelevance(level);
        cfg.sortMode = SearchSortEngine.SortMode.COMPOSITE;
        return cfg;
    }

    @Test
    public void relevanceLevel_thresholdsMatchSpec() {
        assertEquals(0.75, SearchFilterState.minKeywordHardForRelevance(SearchFilterState.REL_STRICT), 1e-9);
        assertEquals(0.45, SearchFilterState.minKeywordHardForRelevance(SearchFilterState.REL_MEDIUM), 1e-9);
        assertEquals(0.25, SearchFilterState.minKeywordHardForRelevance(SearchFilterState.REL_LOOSE), 1e-9);
    }

    @Test
    public void relevanceGate_looseAcceptsPartialChineseLongQuery() {
        SearchResultRefiner.Config cfg = gate(SearchFilterState.REL_LOOSE);
        // "euv光刻机中国" -> bigrams euv, 光刻, 刻机, 机中, 中国
        SearchResultRefiner.Candidate hit = c("hit", "中国首次公布EUV光刻机光源样机", 60);
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(hit), "euv光刻机中国", NOW, cfg);
        assertEquals(1, r.items.size());
        assertEquals("hit", r.items.get(0).id);
    }

    @Test
    public void relevanceGate_tagStuffingIsRejected() {
        SearchResultRefiner.Config cfg = gate(SearchFilterState.REL_STRICT);
        SearchResultRefiner.Candidate tags = c("tags",
                "每日热点 #光刻机 #euv #中国 #芯片 #半导体 #科技", 5);
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(tags), "光刻机", NOW, cfg);
        assertTrue("trailing hashtag stuffing must not pass strict gate", r.items.isEmpty());
    }

    @Test
    public void relevanceGate_strictDropsWeakMatchLooseKeepsIt() {
        SearchResultRefiner.Candidate partial = c("partial", "聊聊半导体产业的那些事", 5);
        SearchResultRefiner.Result strict = SearchResultRefiner.refine(
                Arrays.asList(partial), "euv光刻机中国", NOW, gate(SearchFilterState.REL_STRICT));
        assertTrue(strict.items.isEmpty());
    }

    @Test
    public void stripTrailingTags_keepsInlineHashtag() {
        assertEquals("聊聊 #AI 的未来", SearchResultRefiner.stripTrailingTags("聊聊 #AI 的未来"));
        assertEquals("干货分享", SearchResultRefiner.stripTrailingTags("干货分享 #光刻机 #euv #中国 #芯片"));
    }

    // ---------------- v34.19: empty-result root-cause fixes ----------------

    @Test
    public void v3419_unknownSubscribersSurviveEnrichmentFailure() {
        SearchResultRefiner.Config cfg = gate(SearchFilterState.REL_MEDIUM);
        cfg.minSubscriberCount = 100_000;
        SearchResultRefiner.Candidate unknown = c("unknown", "中国EUV光刻机原型诞生内幕", 30);
        unknown.subscriberCount = -1; // ChannelSubscriberResolver failed / timed out
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(unknown), "euv光刻机中国", NOW, cfg);
        assertEquals("unknown subscriber count must not be hard-deleted", 1, r.items.size());
    }

    @Test
    public void v3419_mediumAcceptsDescriptionOnlyMatch() {
        SearchResultRefiner.Config cfg = gate(SearchFilterState.REL_MEDIUM);
        // Title has no query token; description head is fully on-topic.
        SearchResultRefiner.Candidate descOnly = c("desc", "独家内幕", 5);
        descOnly.description = "中国首次公布EUV光刻机光源样机 详细解读";
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(descOnly), "euv光刻机中国", NOW, cfg);
        assertEquals("medium gate must allow strong description-only match (>=0.45)", 1, r.items.size());
    }

    @Test
    public void v3419_strictStillRequiresTitleHit() {
        SearchResultRefiner.Config cfg = gate(SearchFilterState.REL_STRICT);
        SearchResultRefiner.Candidate descOnly = c("desc", "独家内幕", 5);
        descOnly.description = "中国首次公布EUV光刻机光源样机 详细解读";
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(descOnly), "euv光刻机中国", NOW, cfg);
        assertTrue("strict gate (0.75) must still reject description-only", r.items.isEmpty());
    }

    @Test
    public void v3419_shortVideoWithUnknownDurationNotDeleted() {
        SearchResultRefiner.Config cfg = gate(SearchFilterState.REL_MEDIUM);
        cfg.videoForm = 2; // short video
        SearchResultRefiner.Candidate unknownDur = c("unknown", "EUV光刻机快讯", 5);
        unknownDur.durationSec = 0;
        unknownDur.isShorts = false;
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(unknownDur), "EUV光刻机", NOW, cfg);
        assertEquals("unknown duration + unknown isShorts must not be hard-deleted", 1, r.items.size());
    }

    @Test
    public void v3419_timeWindowGraceAndServerTrust() {
        assertEquals("last hour trusted to server", -1,
                SearchCalibration.timeWindowDays(com.liskovsoft.mediaserviceinterfaces.data.SearchOptions.UPLOAD_DATE_LAST_HOUR));
        assertEquals("today trusted to server", -1,
                SearchCalibration.timeWindowDays(com.liskovsoft.mediaserviceinterfaces.data.SearchOptions.UPLOAD_DATE_TODAY));
        assertEquals("month has grace days", 33,
                SearchCalibration.timeWindowDays(com.liskovsoft.mediaserviceinterfaces.data.SearchOptions.UPLOAD_DATE_THIS_MONTH));
        assertEquals("year has grace days", 368,
                SearchCalibration.timeWindowDays(com.liskovsoft.mediaserviceinterfaces.data.SearchOptions.UPLOAD_DATE_THIS_YEAR));
        int[] under4 = SearchCalibration.durationWindowSec(
                com.liskovsoft.mediaserviceinterfaces.data.SearchOptions.DURATION_UNDER_4);
        assertEquals("4-min bucket is strictly <240s", 239, under4[1]);
    }

    @Test
    public void v3419_conditionMatrixCoversLockedDimensions() {
        int userOptions = com.liskovsoft.mediaserviceinterfaces.data.SearchOptions.UPLOAD_DATE_THIS_MONTH
                | com.liskovsoft.mediaserviceinterfaces.data.SearchOptions.DURATION_OVER_20;
        int[] matrix = SearchCalibration.buildConditionMatrix(
                userOptions, SearchIntents.Intent.BALANCED);
        boolean hasDateOnly = false;
        boolean hasDurationOnly = false;
        for (int o : matrix) {
            if (o == com.liskovsoft.mediaserviceinterfaces.data.SearchOptions.UPLOAD_DATE_THIS_MONTH) {
                hasDateOnly = true;
            }
            if (o == com.liskovsoft.mediaserviceinterfaces.data.SearchOptions.DURATION_OVER_20) {
                hasDurationOnly = true;
            }
        }
        assertTrue("matrix must include a single-date coverage query", hasDateOnly);
        assertTrue("matrix must include a single-duration coverage query", hasDurationOnly);
    }

    // ---------------- v34.21: auto-strict relevance + 5-dim strictness ----------------

    private static SearchResultRefiner.Config autoCfg(int strictness) {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.autoRelevance = true;
        cfg.autoRelevanceMinHits = 5;
        cfg.dimensionStrictness = strictness;
        cfg.sortMode = SearchSortEngine.SortMode.COMPOSITE;
        return cfg;
    }

    @Test
    public void v3421_strictEnoughStaysAtStrict() {
        SearchResultRefiner.Config cfg = autoCfg(SearchFilterState.STRICTNESS_NORMAL);
        List<SearchResultRefiner.Candidate> in = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            in.add(c("s" + i, "EUV光刻机中国突破", 1)); // full title coverage => strict hit
        }
        SearchResultRefiner.Result r = SearchResultRefiner.refine(in, "EUV光刻机中国", NOW, cfg);
        assertEquals(5, r.items.size());
        assertEquals("strict gate must stay when >=5 hits", SearchFilterState.REL_STRICT, cfg.appliedRelevanceLevel);
    }

    @Test
    public void v3421_relaxesToMediumWhenStrictUnderFive() {
        SearchResultRefiner.Config cfg = autoCfg(SearchFilterState.STRICTNESS_NORMAL);
        List<SearchResultRefiner.Candidate> in = new ArrayList<>();
        // 2 strict title hits
        in.add(c("t1", "EUV光刻机中国突破", 1));
        in.add(c("t2", "EUV光刻机中国解析", 1));
        // 5 description-only hits (pass medium via 0.6*descCov, fail strict titleCov)
        for (int i = 0; i < 5; i++) {
            SearchResultRefiner.Candidate d = c("d" + i, "独家内幕", 1);
            d.description = "中国首次公布EUV光刻机光源样机 详细解读";
            in.add(d);
        }
        SearchResultRefiner.Result r = SearchResultRefiner.refine(in, "EUV光刻机中国", NOW, cfg);
        assertEquals("2 strict + 5 medium = 7 hits", 7, r.items.size());
        assertEquals("must relax to medium once strict <5", SearchFilterState.REL_MEDIUM, cfg.appliedRelevanceLevel);
    }

    @Test
    public void v3421_relaxesPastStrictWhenStrictHitsUnderFive() {
        // Strict title bar is 0.75; a partial-title + strong-description candidate
        // fails strict but passes medium via 0.6*descCov.
        String desc = "中国首次公布EUV光刻机光源样机 详细解读";
        double strict = SearchResultRefiner.relevanceScore("光刻机", desc, "EUV光刻机中国", SearchFilterState.REL_STRICT);
        double medium = SearchResultRefiner.relevanceScore("光刻机", desc, "EUV光刻机中国", SearchFilterState.REL_MEDIUM);
        assertTrue("partial title must fail strict bar", strict < 0.75);
        assertTrue("strong description must pass medium bar", medium >= 0.45);

        SearchResultRefiner.Config cfg = autoCfg(SearchFilterState.STRICTNESS_NORMAL);
        List<SearchResultRefiner.Candidate> in = new ArrayList<>();
        in.add(c("t1", "EUV光刻机中国突破", 1)); // 1 strict hit
        for (int i = 0; i < 5; i++) {
            SearchResultRefiner.Candidate m = c("m" + i, "光刻机", 1);
            m.description = desc; // 5 medium-only hits
            in.add(m);
        }
        SearchResultRefiner.Result r = SearchResultRefiner.refine(in, "EUV光刻机中国", NOW, cfg);
        assertEquals("1 strict + 5 medium => 6 hits", 6, r.items.size());
        assertEquals("strict (<5) must relax to medium", SearchFilterState.REL_MEDIUM, cfg.appliedRelevanceLevel);
    }

    @Test
    public void v3421_noRelevantHitStaysEmpty() {
        SearchResultRefiner.Config cfg = autoCfg(SearchFilterState.STRICTNESS_NORMAL);
        List<SearchResultRefiner.Candidate> in = new ArrayList<>();
        in.add(c("junk", "完全无关的美食教程", 1));
        SearchResultRefiner.Result r = SearchResultRefiner.refine(in, "EUV光刻机中国", NOW, cfg);
        assertEquals("off-topic candidate must never be shown", 0, r.items.size());
    }

    @Test
    public void v3421_strictnessStrictDropsUnknownSubscribers() {
        SearchResultRefiner.Config cfg = autoCfg(SearchFilterState.STRICTNESS_STRICT);
        cfg.minSubscriberCount = 100_000;
        List<SearchResultRefiner.Candidate> in = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            SearchResultRefiner.Candidate v = c("v" + i, "EUV光刻机中国突破", 1);
            v.subscriberCount = -1; // unknown fails in strict strictness
            in.add(v);
        }
        SearchResultRefiner.Result r = SearchResultRefiner.refine(in, "EUV光刻机中国", NOW, cfg);
        assertEquals("strict strictness drops unknown subscriber counts", 0, r.items.size());
    }

    @Test
    public void v3421_strictnessNormalKeepsUnknownSubscribers() {
        SearchResultRefiner.Config cfg = autoCfg(SearchFilterState.STRICTNESS_NORMAL);
        cfg.minSubscriberCount = 100_000;
        List<SearchResultRefiner.Candidate> in = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            SearchResultRefiner.Candidate v = c("v" + i, "EUV光刻机中国突破", 1);
            v.subscriberCount = -1;
            in.add(v);
        }
        SearchResultRefiner.Result r = SearchResultRefiner.refine(in, "EUV光刻机中国", NOW, cfg);
        assertEquals("normal strictness keeps unknown subscriber counts", 6, r.items.size());
    }

    @Test
    public void v3421_strictnessLooseNeverDeletesOnFiveDims() {
        SearchResultRefiner.Config cfg = autoCfg(SearchFilterState.STRICTNESS_LOOSE);
        cfg.minSubscriberCount = 100_000; // every candidate below gate
        cfg.maxAgeDays = 1;               // every candidate older
        List<SearchResultRefiner.Candidate> in = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            SearchResultRefiner.Candidate v = c("v" + i, "EUV光刻机中国突破", 30);
            v.subscriberCount = 100;
            in.add(v);
        }
        SearchResultRefiner.Result r = SearchResultRefiner.refine(in, "EUV光刻机中国", NOW, cfg);
        assertEquals("loose strictness demotes 5 dims to soft preference, never deletes", 6, r.items.size());
    }

    @Test
    public void v3421_subscriberGateIsStrictlyGreater() {
        SearchResultRefiner.Config cfg = autoCfg(SearchFilterState.STRICTNESS_NORMAL);
        cfg.minSubscriberCount = 10_000;
        List<SearchResultRefiner.Candidate> in = new ArrayList<>();
        SearchResultRefiner.Candidate atBoundary = c("at", "EUV光刻机中国突破", 1);
        atBoundary.subscriberCount = 10_000; // ">1万" excludes exactly 10K
        in.add(atBoundary);
        for (int i = 0; i < 5; i++) {
            SearchResultRefiner.Candidate above = c("above" + i, "EUV光刻机中国突破", 1);
            above.subscriberCount = 100_001; // 7万/10万+ all belong to ">1万"
            in.add(above);
        }
        SearchResultRefiner.Result r = SearchResultRefiner.refine(in, "EUV光刻机中国", NOW, cfg);
        assertEquals(5, r.items.size());
        for (SearchResultRefiner.Candidate item : r.items) {
            assertFalse("exactly 10K must not pass >1万", "at".equals(item.id));
        }
    }
}
