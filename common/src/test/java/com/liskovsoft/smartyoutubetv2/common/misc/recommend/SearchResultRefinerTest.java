package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import com.liskovsoft.mediaserviceinterfaces.data.SearchOptions;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure JVM unit tests for FreshTube search calibration — no Android needed.
 * Covers the two headline defects (time mismatch / keyword mismatch), the
 * never-blank guarantee, dedupe, author cap, and shared-kernel determinism.
 */
public class SearchResultRefinerTest {
    private static final long NOW = 1_700_000_000_000L;

    private static SearchResultRefiner.Candidate c(String id, String title, String desc, int ageDays) {
        SearchResultRefiner.Candidate c = new SearchResultRefiner.Candidate(id, title);
        c.description = desc;
        c.author = "ch-" + id;
        c.publishedAt = ageDays < 0 ? -1 : NOW - (long) ageDays * FeedRankingEngine.DAY_MS;
        return c;
    }

    // ---------------- time mismatch ----------------

    @Test
    public void timeWindow_strictlyDropsOldVideosRegardlessOfNativeOrder() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.maxAgeDays = 7;
        List<SearchResultRefiner.Candidate> in = Arrays.asList(
                c("old", "降噪耳机测评", "", 400),
                c("new", "降噪耳机测评", "", 2));
        SearchResultRefiner.Result r = SearchResultRefiner.refine(in, "降噪耳机", NOW, cfg);
        assertEquals(1, r.items.size());
        assertEquals("new", r.items.get(0).id);
    }

    @Test
    public void relativeTime_resolvesEnglishChineseJapanese() {
        assertEquals(0, SearchResultRefiner.parseRelativeAgeDays("3 hours ago"));
        assertEquals(2, SearchResultRefiner.parseRelativeAgeDays("2 days ago"));
        assertEquals(3, SearchResultRefiner.parseRelativeAgeDays("3天前"));
        assertEquals(1, SearchResultRefiner.parseRelativeAgeDays("昨天"));
        assertEquals(30, SearchResultRefiner.parseRelativeAgeDays("1か月前"));
        assertEquals(-1, SearchResultRefiner.parseRelativeAgeDays("some weird text"));
    }

    @Test
    public void unknownTime_keptWhenServerWindowTrusted() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.maxAgeDays = 7; // user explicitly chose "this week"
        SearchResultRefiner.Candidate unknown = c("unknown", "降噪耳机测评", "", -1);
        unknown.publishedAt = -1;
        unknown.productionDate = "未知时间";
        SearchResultRefiner.Candidate fresh = c("fresh", "降噪耳机测评", "", 1);
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(unknown, fresh), "降噪耳机", NOW, cfg);
        // v34.17: server-side time window is trusted, so unknown publication time is
        // kept (demoted by the ranking engine) rather than silently deleted.
        assertEquals(2, r.items.size());
    }

    @Test
    public void unknownTime_demotedWhenUserDidNotSetWindow() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.maxAgeDays = -1; // no explicit time window
        SearchResultRefiner.Candidate unknown = c("unknown", "降噪耳机测评", "", -1);
        unknown.publishedAt = -1;
        unknown.productionDate = "未知时间";
        SearchResultRefiner.Candidate fresh = c("fresh", "降噪耳机测评", "", 1);
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(unknown, fresh), "降噪耳机", NOW, cfg);
        assertEquals(2, r.items.size());
        assertEquals("fresh", r.items.get(0).id);
    }

    // ---------------- keyword mismatch ----------------

    @Test
    public void keyword_titleHitOutranksDescriptionOnly() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        SearchResultRefiner.Candidate descOnly = c("desc", "聊聊音质", "里面提到了降噪耳机这个东西", 3);
        SearchResultRefiner.Candidate titleHit = c("title", "降噪耳机开箱测评", "", 3);
        // Precision: description-only matches are capped at descOnlyCap (< minKeywordHard)
        // and dropped, so only the genuine title hit survives.
        assertTrue(SearchResultRefiner.keywordScore(descOnly.title, descOnly.description, "降噪耳机")
                <= cfg.descOnlyCap + 0.0001);
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(descOnly, titleHit), "降噪耳机", NOW, cfg);
        assertEquals(1, r.items.size());
        assertEquals("title", r.items.get(0).id);
    }

    @Test
    public void keyword_strictDropsIrrelevantBuzzwordResults() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.strength = SearchResultRefiner.Strength.STRICT;
        SearchResultRefiner.Candidate junk = c("junk", "今日热点速览", "娱乐八卦合集", 1);
        SearchResultRefiner.Candidate good = c("good", "降噪耳机横评", "", 1);
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(junk, good), "降噪耳机", NOW, cfg);
        assertEquals(1, r.items.size());
        assertEquals("good", r.items.get(0).id);
    }

    @Test
    public void tokenize_cjkBigramsAndLatinWords() {
        assertTrue(SearchResultRefiner.tokenize("降噪耳机").contains("降噪"));
        assertTrue(SearchResultRefiner.tokenize("降噪耳机").contains("耳机"));
        assertTrue(SearchResultRefiner.tokenize("Sony WH-1000XM5").contains("sony"));
        assertFalse(SearchResultRefiner.tokenize("the official video").contains("the"));
        assertEquals(1.0, SearchResultRefiner.keywordScore("降噪耳机 测评", "", "降噪耳机"), 0.0001);
    }

    // ---------------- dedupe / author cap ----------------

    @Test
    public void dedupe_mergesDuplicatesFromMultipleConditionQueries() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(c("v1", "降噪耳机 A", "", 1),
                        c("v2", "降噪耳机 B", "", 2),
                        c("v1", "降噪耳机 A", "", 1)),
                "降噪耳机", NOW, cfg);
        assertEquals(2, r.items.size());
    }

    @Test
    public void authorCap_movesExcessToTailInsteadOfDeleting() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.maxPerAuthor = 2;
        List<SearchResultRefiner.Candidate> in = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            SearchResultRefiner.Candidate x = c("v" + i, "降噪耳机 第" + i + "集", "", 1);
            x.author = "same-channel";
            in.add(x);
        }
        SearchResultRefiner.Result r = SearchResultRefiner.refine(in, "降噪耳机", NOW, cfg);
        assertEquals(4, r.items.size()); // never blank / never delete on cap
    }

    // ---------------- never-blank & banned ----------------

    @Test
    public void exactUserChoice_neverPadsWithOffWindowResult() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.maxAgeDays = 1; // user chose "today"
        List<SearchResultRefiner.Candidate> in = Collections.singletonList(
                c("only", "某老视频 关于降噪耳机", "", 1000));
        SearchResultRefiner.Result r = SearchResultRefiner.refine(in, "降噪耳机", NOW, cfg);
        assertFalse(r.bannedQuery);
        // Precision over padding: never smuggle a 1000-day-old video into "today".
        // Avoiding blank is handled upstream by combining more queries, not by
        // loosening the user's explicit choice.
        assertTrue(r.items.isEmpty());
    }

    @Test
    public void bannedQuery_returnsEmptyAndIsFlagged() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.bannedWords = new HashSet<>(Collections.singletonList("违禁X"));
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Collections.singletonList(c("v1", "随便", "", 1)), "如何制作违禁X", NOW, cfg);
        assertTrue(r.bannedQuery);
        assertTrue(r.items.isEmpty());
    }

    @Test
    public void hardBlocks_areRemovedEvenInRankOnly() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.strength = SearchResultRefiner.Strength.RANK_ONLY;
        SearchResultRefiner.Candidate blocked = c("blocked", "降噪耳机 屏蔽", "", 1);
        blocked.blocked = true;
        SearchResultRefiner.Candidate good = c("good", "降噪耳机 推荐", "", 1);
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(blocked, good), "降噪耳机", NOW, cfg);
        assertEquals(1, r.items.size());
        assertEquals("good", r.items.get(0).id);
    }

    /**
     * Negative feedback loop: once a video is hidden (written to BlockedVideoData),
     * multi-condition search may still surface it via another sp query. The shared
     * kernel must drop it every time, regardless of how many queries return it.
     */
    @Test
    public void negativeFeedbackLoop_hiddenVideoStaysHiddenAcrossConditions() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.strength = SearchResultRefiner.Strength.STANDARD;
        SearchResultRefiner.Candidate hidden = c("hidden-1", "降噪耳机 实测", "", 1);
        hidden.blocked = true;       // persisted from a prior "not interested" on a search hit
        hidden.blockReason = "watched-or-hidden";
        SearchResultRefiner.Candidate hiddenAgain = c("hidden-1", "降噪耳机 实测", "", 1);
        hiddenAgain.blocked = true;  // same id surfaced by a second condition
        hiddenAgain.blockReason = "watched-or-hidden";
        SearchResultRefiner.Candidate good = c("good-1", "降噪耳机 推荐", "", 2);
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(hidden, good, hiddenAgain), "降噪耳机", NOW, cfg);
        assertEquals(1, r.items.size());
        assertEquals("good-1", r.items.get(0).id);
    }

    // ---------------- exact user-choice contract ----------------

    /** No strength tier, including RANK_ONLY, may relax an explicit time window. */
    @Test
    public void exactTimeWindow_isNeverRelaxedByAnyStrength() {
        for (SearchResultRefiner.Strength strength : SearchResultRefiner.Strength.values()) {
            SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
            cfg.strength = strength;
            cfg.maxAgeDays = 7;
            SearchResultRefiner.Result r = SearchResultRefiner.refine(
                    Arrays.asList(c("old", "降噪耳机 测评", "", 60), c("fresh", "降噪耳机 测评", "", 2)),
                    "降噪耳机", NOW, cfg);
            assertEquals(strength + " must not relax time window", 1, r.items.size());
            assertEquals("fresh", r.items.get(0).id);
        }
    }

    /** Explicit duration window is enforced deterministically. */
    @Test
    public void exactDurationWindow_dropsOutsideDuration() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.minDurationSec = 240;   // > 4 min
        cfg.maxDurationSec = 1200;  // <= 20 min
        SearchResultRefiner.Candidate shortV = c("short", "降噪耳机 测评", "", 2);
        shortV.durationSec = 90;
        SearchResultRefiner.Candidate mid = c("mid", "降噪耳机 测评", "", 2);
        mid.durationSec = 600;
        SearchResultRefiner.Candidate longV = c("long", "降噪耳机 测评", "", 2);
        longV.durationSec = 2400;
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(shortV, mid, longV), "降噪耳机", NOW, cfg);
        assertEquals(1, r.items.size());
        assertEquals("mid", r.items.get(0).id);
    }

    /** RANK_ONLY still requires a genuine title hit; it never re-adds junk. */
    @Test
    public void exactKeyword_isNeverRelaxedByRankOnly() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.strength = SearchResultRefiner.Strength.RANK_ONLY;
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(c("junk", "今日热点速览", "", 1), c("good", "降噪耳机横评", "", 1)),
                "降噪耳机", NOW, cfg);
        assertEquals(1, r.items.size());
        assertEquals("good", r.items.get(0).id);
    }

    /** Intent defaults never override an explicit user selection. */
    @Test
    public void intentPreset_neverOverridesExplicitUserChoice() {
        int thisWeek = SearchOptions.UPLOAD_DATE_THIS_WEEK;
        int[] p = SearchIntents.applyOptionPreset(
                SearchIntents.Intent.LATEST_RELIABLE, 0, thisWeek, 0);
        assertEquals("user's THIS_WEEK must be preserved", thisWeek, p[1]);
        assertTrue("unset sort may be filled by intent", p[0] != 0);
    }

    // ---------------- intent templates (zero extra requests) ----------------

    @Test
    public void intentPreset_balancedKeepsUserFiltersOthersApplyPreset() {
        int[] balanced = SearchIntents.applyOptionPreset(
                SearchIntents.Intent.BALANCED, 0, 30, 0);
        assertEquals(0, balanced[0]);
        assertEquals(30, balanced[1]);
        assertEquals(0, balanced[2]);

        int[] latest = SearchIntents.applyOptionPreset(
                SearchIntents.Intent.LATEST_RELIABLE, 0, 0, 0);
        assertTrue((latest[0] & SearchOptions.SORT_BY_UPLOAD_DATE) != 0);
        assertTrue((latest[1] & SearchOptions.UPLOAD_DATE_THIS_MONTH) != 0);
    }

    /** LATEST_RELIABLE: nearer-term, on-topic upload beats an older one of equal quality. */
    @Test
    public void intentLatestReliable_favoursFreshOnTopic() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        SearchIntents.Spec spec = SearchIntents.spec(SearchIntents.Intent.LATEST_RELIABLE);
        cfg.intent = SearchIntents.Intent.LATEST_RELIABLE;
        cfg.freshnessHalfLifeDays = spec.freshnessHalfLifeDays;
        cfg.minKeywordScoreOverride = spec.minKeywordScore;

        List<SearchResultRefiner.Candidate> in = Arrays.asList(
                c("older", "降噪耳机 最新测评", "", 10),
                c("fresh", "降噪耳机 最新测评", "", 1));
        SearchResultRefiner.Result r = SearchResultRefiner.refine(in, "降噪耳机", NOW, cfg);
        assertEquals(2, r.items.size());
        assertEquals("fresh", r.items.get(0).id);
    }

    /** DIVERSE_VIEWS: one hit per channel up front, near-duplicate titles demoted. */
    @Test
    public void intentDiverseViews_spreadsChannels() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        SearchIntents.Spec spec = SearchIntents.spec(SearchIntents.Intent.DIVERSE_VIEWS);
        cfg.intent = SearchIntents.Intent.DIVERSE_VIEWS;
        cfg.maxPerAuthor = spec.maxPerAuthor;
        cfg.diversifyTitles = spec.diversifyTitles;

        SearchResultRefiner.Candidate a1 = c("a1", "降噪耳机 测评", "", 2);
        a1.author = "chan-A";
        SearchResultRefiner.Candidate a2 = c("a2", "降噪耳机 测评", "", 2);
        a2.author = "chan-A";
        SearchResultRefiner.Candidate b1 = c("b1", "降噪耳机 对比", "", 3);
        b1.author = "chan-B";

        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(a1, a2, b1), "降噪耳机", NOW, cfg);
        assertEquals(3, r.items.size());
        // Top two come from different channels; the excess same-channel hit is
        // pushed to the tail (never deleted), and near-duplicate titles are demoted.
        assertFalse("top two must be different channels",
                r.items.get(0).author.equals(r.items.get(1).author));
        assertEquals("chan-A", r.items.get(2).author);
    }

    /** ALL_VERSIONS: relaxes channel cap and pulls near-duplicate titles to the top. */
    @Test
    public void intentAllVersions_clustersSimilarTitles() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        SearchIntents.Spec spec = SearchIntents.spec(SearchIntents.Intent.ALL_VERSIONS);
        cfg.intent = SearchIntents.Intent.ALL_VERSIONS;
        cfg.maxPerAuthor = spec.maxPerAuthor;
        cfg.groupSimilarTitles = spec.groupSimilarTitles;

        SearchResultRefiner.Candidate v1 = c("v1", "肖邦 夜曲 全集 钢琴", "", 5);
        SearchResultRefiner.Candidate other = c("other", "肖邦 生平 传记", "", 5);
        SearchResultRefiner.Candidate v2 = c("v2", "肖邦 夜曲 全集 钢琴 教程", "", 6);
        v1.author = v2.author = other.author = "chan-X";

        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(v1, other, v2), "肖邦 夜曲", NOW, cfg);
        assertEquals(3, r.items.size());
        // The two similar versions stay in the top two, ahead of the unrelated biography.
        assertTrue("v1".equals(r.items.get(0).id) || "v2".equals(r.items.get(0).id));
        assertTrue("v1".equals(r.items.get(1).id) || "v2".equals(r.items.get(1).id));
    }

    /** Every intent keeps the never-blank guarantee and dedupes by id. */
    @Test
    public void intentTemplates_allRemainNeverBlankAndDeduped() {
        for (SearchIntents.Intent intent : SearchIntents.Intent.values()) {
            SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
            SearchIntents.Spec spec = SearchIntents.spec(intent);
            cfg.intent = intent;
            if (spec.maxPerAuthor != SearchIntents.KEEP_USER) {
                cfg.maxPerAuthor = spec.maxPerAuthor;
            }
            if (spec.minKeywordScore >= 0) {
                cfg.minKeywordScoreOverride = spec.minKeywordScore;
            }
            cfg.diversifyTitles = spec.diversifyTitles;
            cfg.groupSimilarTitles = spec.groupSimilarTitles;

            List<SearchResultRefiner.Candidate> in = Arrays.asList(
                    c("dup", "降噪耳机 测评", "", 2),
                    c("dup", "降噪耳机 测评", "", 2),
                    c("onTopic", "降噪耳机 对比", "", 3));
            SearchResultRefiner.Result r = SearchResultRefiner.refine(in, "降噪耳机", NOW, cfg);
            assertFalse(intent + " must never be blank", r.items.isEmpty());
            assertEquals(intent + " must dedupe", 2, r.items.size());
            java.util.Set<String> ids = new java.util.HashSet<>();
            for (SearchResultRefiner.Candidate item : r.items) {
                ids.add(item.id);
            }
            assertTrue(intent + " must keep both distinct ids",
                    ids.contains("dup") && ids.contains("onTopic"));
        }
    }

    // ---------------- v34.13 hard gates: subscriber tier & long/short video ----------------

    @Test
    public void subscriberGate_10K_dropsKnownSmallKeepsUnknown() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.minSubscriberCount = 10_000;
        SearchResultRefiner.Candidate big = c("big", "EUV光刻机中国突破", "", 5);
        big.subscriberCount = 250_000;
        SearchResultRefiner.Candidate small = c("small", "EUV光刻机中国解读", "", 5);
        small.subscriberCount = 5_210;
        SearchResultRefiner.Candidate hidden = c("hidden", "EUV光刻机中国分析", "", 5);
        hidden.subscriberCount = -1; // enrichment failed / hidden: cannot prove it fails

        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(big, small, hidden), "EUV光刻机中国", NOW, cfg);
        // v34.19: unknown subscriber count is KEPT (demoted by rank), only the
        // known-small channel is hard-dropped. Prevents all-empty when enrichment fails.
        assertEquals(2, r.items.size());
        assertEquals("big", r.items.get(0).id);
    }

    @Test
    public void subscriberGate_100K_strictThreshold() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.minSubscriberCount = 100_000;
        SearchResultRefiner.Candidate a = c("a", "EUV光刻机进展", "", 3);
        a.subscriberCount = 100_000; // ">" label: exactly 100K does NOT pass
        SearchResultRefiner.Candidate b = c("b", "EUV光刻机进展快评", "", 3);
        b.subscriberCount = 100_001;
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(a, b), "EUV光刻机", NOW, cfg);
        assertEquals(1, r.items.size());
        assertEquals("b", r.items.get(0).id);
    }

    @Test
    public void subscriberGate_any_keepsAllChannels() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.minSubscriberCount = 0;
        SearchResultRefiner.Candidate small = c("small", "EUV光刻机中国", "", 5);
        small.subscriberCount = 100;
        SearchResultRefiner.Candidate hidden = c("hidden", "EUV光刻机中国分析", "", 5);
        hidden.subscriberCount = -1;
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(small, hidden), "EUV光刻机中国", NOW, cfg);
        assertEquals(2, r.items.size());
    }

    @Test
    public void videoForm_long_keepsOnlyLongVideos() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.videoForm = 1;
        SearchResultRefiner.Candidate longV = c("long", "EUV光刻机深度解析", "", 4);
        longV.durationSec = 900;
        SearchResultRefiner.Candidate shortV = c("short", "EUV光刻机快讯", "", 4);
        shortV.durationSec = 45;
        SearchResultRefiner.Candidate flaggedShort = c("flagged", "EUV光刻机短片", "", 4);
        flaggedShort.durationSec = 300;
        flaggedShort.isShorts = true;
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(longV, shortV, flaggedShort), "EUV光刻机", NOW, cfg);
        assertEquals(1, r.items.size());
        assertEquals("long", r.items.get(0).id);
    }

    @Test
    public void videoForm_short_keepsOnlyShortVideos() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.videoForm = 2;
        SearchResultRefiner.Candidate longV = c("long", "EUV光刻机深度解析", "", 4);
        longV.durationSec = 900;
        SearchResultRefiner.Candidate shortV = c("short", "EUV光刻机快讯", "", 4);
        shortV.durationSec = 45;
        SearchResultRefiner.Candidate flaggedShort = c("flagged", "EUV光刻机短片", "", 4);
        flaggedShort.durationSec = 300;
        flaggedShort.isShorts = true;
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(longV, shortV, flaggedShort), "EUV光刻机", NOW, cfg);
        assertEquals(2, r.items.size());
        assertTrue(r.items.contains(shortV) && r.items.contains(flaggedShort));
    }

    @Test
    public void combinedGates_subscriberAndFormAreAnded() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.minSubscriberCount = 10_000;
        cfg.videoForm = 1;
        SearchResultRefiner.Candidate pass = c("pass", "EUV光刻机深度解析", "", 4);
        pass.subscriberCount = 50_000;
        pass.durationSec = 720;
        SearchResultRefiner.Candidate smallLong = c("smallLong", "EUV光刻机解读", "", 4);
        smallLong.subscriberCount = 2_000;
        smallLong.durationSec = 720;
        SearchResultRefiner.Candidate bigShort = c("bigShort", "EUV光刻机快讯", "", 4);
        bigShort.subscriberCount = 500_000;
        bigShort.durationSec = 30;
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(pass, smallLong, bigShort), "EUV光刻机", NOW, cfg);
        assertEquals(1, r.items.size());
        assertEquals("pass", r.items.get(0).id);
    }

    // ---------------- v34.15: quality soft preference + 4-min boundary ----------------

    @Test
    public void qualityPreference_4kBoostsWithoutDeleting() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.qualityPreference = 2; // prefer 4K
        // All identical except 4K flag; stable sort keeps input order, then soft boost
        // should float the 4K item up without removing any candidate.
        SearchResultRefiner.Candidate a = c("a", "EUV光刻机解析", "", 2);
        SearchResultRefiner.Candidate b = c("b", "EUV光刻机解析", "", 2);
        SearchResultRefiner.Candidate c4k = c("c", "EUV光刻机解析", "", 2);
        c4k.has4K = true;
        SearchResultRefiner.Candidate d = c("d", "EUV光刻机解析", "", 2);
        SearchResultRefiner.Candidate e = c("e", "EUV光刻机解析", "", 2);
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(a, b, c4k, d, e), "EUV光刻机", NOW, cfg);
        assertEquals(5, r.items.size());
        assertEquals("c", r.items.get(0).id); // 4K floated to the top
    }

    @Test
    public void qualityPreference_hdrBoostsWithoutDeleting() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.qualityPreference = 3; // prefer HDR
        SearchResultRefiner.Candidate a = c("a", "EUV光刻机解析", "", 2);
        SearchResultRefiner.Candidate b = c("b", "EUV光刻机解析", "", 2);
        SearchResultRefiner.Candidate hdr = c("h", "EUV光刻机解析", "", 2);
        hdr.hasHdr = true;
        SearchResultRefiner.Result r = SearchResultRefiner.refine(
                Arrays.asList(a, b, hdr), "EUV光刻机", NOW, cfg);
        assertEquals(3, r.items.size());
        assertEquals("h", r.items.get(0).id);
    }

    @Test
    public void detectQualitySignals_reads4kAndHdr() {
        assertEquals(1, SearchResultRefiner.detectQualitySignals("4K 超清演示", "", ""));
        assertEquals(2, SearchResultRefiner.detectQualitySignals("HDR 样片", "", ""));
        assertEquals(3, SearchResultRefiner.detectQualitySignals("普通视频", "4K HDR", ""));
        assertEquals(0, SearchResultRefiner.detectQualitySignals("普通视频", "", ""));
    }

    @Test
    public void videoForm_boundaryAtFourMinutes() {
        SearchResultRefiner.Config longCfg = new SearchResultRefiner.Config();
        longCfg.videoForm = 1;
        SearchResultRefiner.Candidate at4Min = c("4min", "EUV光刻机深度解析", "", 2);
        at4Min.durationSec = 240; // exactly 4 min => long
        SearchResultRefiner.Candidate under4Min = c("3min", "EUV光刻机快讯", "", 2);
        under4Min.durationSec = 239; // <4 min => short
        SearchResultRefiner.Result rLong = SearchResultRefiner.refine(
                Arrays.asList(at4Min, under4Min), "EUV光刻机", NOW, longCfg);
        assertEquals(1, rLong.items.size());
        assertEquals("4min", rLong.items.get(0).id);

        SearchResultRefiner.Config shortCfg = new SearchResultRefiner.Config();
        shortCfg.videoForm = 2;
        SearchResultRefiner.Result rShort = SearchResultRefiner.refine(
                Arrays.asList(at4Min, under4Min), "EUV光刻机", NOW, shortCfg);
        assertEquals(1, rShort.items.size());
        assertEquals("3min", rShort.items.get(0).id);
    }

    // ---------------- determinism / shared kernel ----------------

    @Test
    public void refine_isDeterministic() {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        List<SearchResultRefiner.Candidate> in = Arrays.asList(
                c("a", "降噪耳机测评", "", 2), c("b", "降噪耳机对比", "", 2),
                c("c", "降噪耳机 老视频", "", 200));
        SearchResultRefiner.Result r1 = SearchResultRefiner.refine(in, "降噪耳机", NOW, cfg);
        SearchResultRefiner.Result r2 = SearchResultRefiner.refine(in, "降噪耳机", NOW, cfg);
        assertEquals(r1.items.size(), r2.items.size());
        for (int i = 0; i < r1.items.size(); i++) {
            assertEquals(r1.items.get(i).id, r2.items.get(i).id);
        }
    }
}
