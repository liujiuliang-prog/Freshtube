package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure JVM unit tests for the FreshQueue ranking engine — no Android needed.
 * Covers the full spec §8 test matrix (de-dup, freshness tiers, one-shot intent).
 */
public class FeedRankingEngineTest {

    private static final long NOW = 1_700_000_000_000L; // fixed instant

    private static RankedVideo v(String id, String author) {
        RankedVideo v = new RankedVideo(id);
        v.author = author;
        v.source = RankedVideo.SOURCE_RECOMMENDED;
        v.isEvergreen = true;
        v.publishedAt = NOW - 2L * FeedRankingEngine.DAY_MS; // 2 days old by default
        v.ingestedAt = NOW;
        return v;
    }

    // ---------------- de-dup / anti-flood ----------------

    @Test
    public void dedupe_exposed47hUnclicked_halvesWeight() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        RankedVideo v = v("1", "a");
        v.lastSeenAt = NOW - 47L * 60 * 60 * 1000;
        v.exposureCount = 1;
        v.openCount = 0;
        assertEquals(cfg.penaltyFactor, FeedRankingEngine.dedupeFactor(v, NOW, cfg), 0.0001);
    }

    @Test
    public void dedupe_exposed49hUnclicked_noPenalty() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        RankedVideo v = v("1", "a");
        v.lastSeenAt = NOW - 49L * 60 * 60 * 1000;
        v.exposureCount = 1;
        v.openCount = 0;
        assertEquals(1.0, FeedRankingEngine.dedupeFactor(v, NOW, cfg), 0.0001);
    }

    @Test
    public void dedupe_twoExposures_noCooldown() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        RankedVideo v = v("1", "a");
        for (int i = 0; i < 2; i++) {
            FeedRankingEngine.recordExposure(v, NOW);
        }
        assertEquals(0L, v.cooldownUntil);
        assertFalse(FeedRankingEngine.isHardFiltered(v, NOW, cfg));
    }

    @Test
    public void dedupe_threeExposures_entersCooldown() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        RankedVideo v = v("1", "a");
        for (int i = 0; i < 3; i++) {
            FeedRankingEngine.recordExposure(v, NOW);
        }
        assertTrue(v.cooldownUntil > NOW);
        assertTrue(FeedRankingEngine.isHardFiltered(v, NOW, cfg));
    }

    @Test
    public void dedupe_cooldownExpired_resetsAndReenters() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        RankedVideo v = v("1", "a");
        for (int i = 0; i < 3; i++) {
            FeedRankingEngine.recordExposure(v, NOW);
        }
        long after14d = v.cooldownUntil + 1;
        // Trigger the reset branch of applyCooldown
        FeedRankingEngine.applyCooldown(v, after14d, cfg);
        assertEquals(0L, v.cooldownUntil);
        assertEquals(0, v.exposureCount);
        assertFalse(FeedRankingEngine.isHardFiltered(v, after14d, cfg));
    }

    @Test
    public void dedupe_openedVideo_noPenaltyNoCooldown() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        RankedVideo v = v("1", "a");
        FeedRankingEngine.recordOpen(v, NOW - 1000);
        for (int i = 0; i < 5; i++) {
            FeedRankingEngine.recordExposure(v, NOW);
        }
        assertEquals(1.0, FeedRankingEngine.dedupeFactor(v, NOW, cfg), 0.0001);
        assertEquals(0L, v.cooldownUntil);
    }

    // ---------------- per-author cap ----------------

    @Test
    public void authorCap_fourFromSameAuthor_keepsTwoInHead() {
        List<RankedVideo> sorted = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            RankedVideo v = v(String.valueOf(i), "a");
            v.score = 100 - i; // descending
            sorted.add(v);
        }
        List<RankedVideo> capped = FeedRankingEngine.capPerAuthor(sorted, 2);
        assertEquals("0", capped.get(0).id);
        assertEquals("1", capped.get(1).id);
        // the remaining two moved to tail (still visible)
        assertEquals("2", capped.get(2).id);
        assertEquals("3", capped.get(3).id);
        assertEquals(2, countHead(capped, "a", 2));
    }

    private static int countHead(List<RankedVideo> list, String author, int headSize) {
        int c = 0;
        for (int i = 0; i < Math.min(headSize, list.size()); i++) {
            if (author.equals(list.get(i).author)) {
                c++;
            }
        }
        return c;
    }

    // ---------------- freshness tiers ----------------

    @Test
    public void freshness_news8DaysPastThreshold_demoted() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config(); // threshold=7, demote
        RankedVideo v = v("news", "a");
        v.isEvergreen = false;
        v.publishedAt = NOW - 8L * FeedRankingEngine.DAY_MS;
        FeedRankingEngine.score(v, NOW, cfg);
        double f = FeedRankingEngine.freshnessFactor(v, NOW, cfg);
        assertEquals(0.05, f, 0.0001);
        assertTrue(v.reasons.contains("freshness:expired-demoted"));
    }

    @Test
    public void freshness_thresholdSwitch_3_7_30() {
        RankedVideo v = v("news", "a");
        v.isEvergreen = false;
        v.publishedAt = NOW - 8L * FeedRankingEngine.DAY_MS;

        FeedRankingEngine.Config c3 = new FeedRankingEngine.Config();
        c3.thresholdDays = 3;
        assertTrue(FeedRankingEngine.freshnessFactor(v, NOW, c3) <= 0.05);

        FeedRankingEngine.Config c30 = new FeedRankingEngine.Config();
        c30.thresholdDays = 30;
        assertTrue(FeedRankingEngine.freshnessFactor(v, NOW, c30) > 0.0);
    }

    @Test
    public void freshness_expiredHide_isHardFiltered() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        cfg.hideExpired = true;
        RankedVideo v = v("news", "a");
        v.isEvergreen = false;
        v.publishedAt = NOW - 8L * FeedRankingEngine.DAY_MS;
        assertTrue(FeedRankingEngine.isHardFiltered(v, NOW, cfg));
        assertTrue(FeedRankingEngine.rank(Collections.singletonList(v), NOW, cfg).isEmpty());
    }

    @Test
    public void freshness_evergreenSlowDecay() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        RankedVideo v = v("ever", "a");
        v.isEvergreen = true;
        v.publishedAt = NOW - 30L * FeedRankingEngine.DAY_MS;
        double f = FeedRankingEngine.freshnessFactor(v, NOW, cfg);
        // 30 days at 180-day half-life still well above zero
        assertTrue(f > 0.85);
    }

    // ---------------- classifier (evergreen vs time_sensitive) ----------------

    @Test
    public void classifier_yearOnly_isEvergreen() {
        assertTrue(FeedRankingEngine.isEvergreen("2024 经典电影合集", "", null));
        assertTrue(FeedRankingEngine.isEvergreen("Best of 2023 music", "", null));
    }

    @Test
    public void classifier_newsKeyword_isTimeSensitive() {
        assertFalse(FeedRankingEngine.isEvergreen("Breaking: major update announced", "", null));
        assertFalse(FeedRankingEngine.isEvergreen("发布会全程回顾", "", null));
    }

    @Test
    public void classifier_newsTopic_isTimeSensitive() {
        assertFalse(FeedRankingEngine.isEvergreen("A nice photo", "",
                Collections.singletonList("news")));
        assertFalse(FeedRankingEngine.isEvergreen("随手拍", "",
                Collections.singletonList("科技")));
    }

    // ---------------- one-shot intent ----------------

    @Test
    public void intent_within48h_getsBoost() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        RankedVideo v = v("1", "a");
        v.tags.add(new RankedVideo.Tag("降噪", RankedVideo.Tag.KIND_TEMP, NOW - 24 * 3600_000, 0));
        assertEquals(1.0 + cfg.boost, FeedRankingEngine.intentFactor(v, NOW, cfg), 0.0001);
    }

    @Test
    public void intent_after49h_noBoost() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        RankedVideo v = v("1", "a");
        v.tags.add(new RankedVideo.Tag("降噪", RankedVideo.Tag.KIND_TEMP, NOW - 49 * 3600_000, 0));
        assertEquals(1.0, FeedRankingEngine.intentFactor(v, NOW, cfg), 0.0001);
    }

    @Test
    public void intent_promoteOnTwoOpens_within3Days() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        RankedVideo v = v("1", "a");
        RankedVideo.Tag tag = new RankedVideo.Tag("降噪", RankedVideo.Tag.KIND_TEMP, NOW - 2 * FeedRankingEngine.DAY_MS, 2);
        v.tags.add(tag);
        FeedRankingEngine.processIntentLifecycle(Collections.singletonList(v), NOW, cfg, false);
        assertEquals(RankedVideo.Tag.KIND_PERMANENT, tag.kind);
    }

    @Test
    public void intent_promoteOnFollow() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        RankedVideo v = v("1", "a");
        RankedVideo.Tag tag = new RankedVideo.Tag("降噪", RankedVideo.Tag.KIND_TEMP, NOW, 0);
        v.tags.add(tag);
        FeedRankingEngine.processIntentLifecycle(Collections.singletonList(v), NOW, cfg, true);
        assertEquals(RankedVideo.Tag.KIND_PERMANENT, tag.kind);
    }

    @Test
    public void intent_clearAfter3DaysIfNotPromoted() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        RankedVideo v = v("1", "a");
        v.tags.add(new RankedVideo.Tag("降噪", RankedVideo.Tag.KIND_TEMP,
                NOW - 4 * FeedRankingEngine.DAY_MS, 1)); // 1 open < 2, past observe
        FeedRankingEngine.processIntentLifecycle(Collections.singletonList(v), NOW, cfg, false);
        assertTrue(v.tags.isEmpty());
    }

    // ---------------- pipeline end-to-end ----------------

    @Test
    public void rank_hardFilteredDoNotConsumeSlots() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        cfg.hideExpired = true;
        RankedVideo expired = v("expired", "a");
        expired.isEvergreen = false;
        expired.publishedAt = NOW - 30 * FeedRankingEngine.DAY_MS;

        RankedVideo good1 = v("g1", "a");
        RankedVideo good2 = v("g2", "b");
        List<RankedVideo> ranked = FeedRankingEngine.rank(
                Arrays.asList(expired, good1, good2), NOW, cfg);
        assertEquals(2, ranked.size());
        assertFalse(ranked.contains(expired));
    }

    @Test
    public void rank_deterministicOrder() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        RankedVideo a = v("a", "x");
        RankedVideo b = v("b", "y");
        RankedVideo c = v("c", "z");
        // same source/age -> equal score -> id ascending
        List<RankedVideo> ranked = FeedRankingEngine.rank(Arrays.asList(c, a, b), NOW, cfg);
        assertEquals("a", ranked.get(0).id);
        assertEquals("b", ranked.get(1).id);
        assertEquals("c", ranked.get(2).id);
    }
}
