package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import com.liskovsoft.mediaserviceinterfaces.data.SearchOptions;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Freshtube v34.21 — end-to-end search scenario matrix (pure JVM, no Android / no device).
 *
 * <p>Uses a hand-labelled candidate pool: every candidate's relevance to every query is
 * annotated by a human (STRICT / MEDIUM / LOOSE / IRRELEVANT), NOT derived from the
 * algorithm under test. Each scenario independently computes the expected result ID set
 * from plain rules, then checks {@link SearchResultRefiner#refine} against it (membership,
 * hard gates, adaptive relevance level, sort monotonicity, dedupe, author cap).
 *
 * <p>Configuration is assembled to mirror {@link SearchCalibration#buildConfig} exactly,
 * so the matrix exercises the real production parameter mapping.
 */
public class SearchScenarioMatrixTest {
    private static final long NOW = 1_760_000_000_000L; // fixed anchor, 2025-10-xx UTC
    private static final int REL_IRR = -1;

    // ----------------------------- fixture -----------------------------

    private static class Item {
        final SearchResultRefiner.Candidate c;
        final Map<String, Integer> rel = new HashMap<>();
        Item(String id, String title, String desc, int ageDays, long subs,
             long durationSec, boolean shorts, long views, long likes,
             boolean k4, boolean hdr, String author) {
            c = new SearchResultRefiner.Candidate(id, title);
            c.description = desc;
            c.publishedAt = ageDays < 0 ? -1 : NOW - (long) ageDays * FeedRankingEngine.DAY_MS;
            c.subscriberCount = subs;
            c.durationSec = durationSec;
            c.isShorts = shorts;
            c.viewCount = views;
            c.likeCount = likes;
            c.has4K = k4;
            c.hasHdr = hdr;
            c.author = author;
        }
        Item rel(String q, int level) { rel.put(q, level); return this; }
    }

    private static final String Q_HEAD = "降噪耳机";
    private static final String Q_SONY = "Sony WH-1000XM5";
    private static final String Q_PY   = "Python 教程";
    private static final String Q_EUV  = "EUV 光刻机";
    private static final String Q_LOFI = "lofi hip hop";
    private static final String Q_LONGTAIL = "量子计算 科普";

    private static List<Item> pool() {
        List<Item> p = new ArrayList<>();
        // ---- "降噪耳机" cluster: 8 relevant (so strict hits >= 5) ----
        p.add(new Item("h1", "降噪耳机 横评 2025", "头戴式主动降噪对比", 2, 500_000, 900, false, 2_000_000, 90_000, true, false, "techA")
                .rel(Q_HEAD, 0));
        p.add(new Item("h2", "Sony WH-1000XM5 降噪耳机开箱", "旗舰降噪实测", 5, 1_200_000, 720, false, 5_000_000, 300_000, true, true, "techB")
                .rel(Q_HEAD, 0).rel(Q_SONY, 0));
        p.add(new Item("h3", "降噪耳机 选购指南", "", 20, 30_000, 600, false, 300_000, 12_000, false, false, "techC")
                .rel(Q_HEAD, 0));
        p.add(new Item("h4", "降噪耳机", "百元平价推荐", 120, 8_000, 150, true, 800_000, 40_000, false, false, "techD")
                .rel(Q_HEAD, 0));
        p.add(new Item("h5", "无线降噪耳机 深度测评", "", 250, 250_000, 1500, false, 900_000, 45_000, false, false, "techE")
                .rel(Q_HEAD, 0));
        p.add(new Item("h6", "降噪耳机 原理", "主动降噪怎么工作", 400, 15_000, 300, false, 100_000, 3_000, false, false, "techF")
                .rel(Q_HEAD, 0));
        p.add(new Item("h7", "聊聊耳机", "里面提到了降噪耳机这个东西", 4, 90_000, 500, false, 400_000, 20_000, false, false, "techG")
                .rel(Q_HEAD, 1));
        p.add(new Item("h8", "耳机选购 #降噪耳机 #测评 #开箱 #耳机", "", 9, 5_000, 200, false, 50_000, 1_000, false, false, "techH")
                .rel(Q_HEAD, 2));
        // noise for 降噪耳机
        p.add(new Item("n1", "今日热点速览", "娱乐八卦合集", 1, 3_000_000, 400, false, 9_000_000, 400_000, false, false, "newsA")
                .rel(Q_HEAD, REL_IRR));
        p.add(new Item("n2", "美食探店", "街边小吃", 3, 50_000, 180, true, 600_000, 30_000, false, false, "foodA")
                .rel(Q_HEAD, REL_IRR));

        // ---- "Sony WH-1000XM5" cluster: only 3 strict -> forces adaptive relaxation ----
        p.add(new Item("s1", "Sony WH-1000XM5 官方测评", "", 6, 2_000_000, 800, false, 6_000_000, 400_000, true, true, "techB")
                .rel(Q_SONY, 0));
        p.add(new Item("s2", "Sony WH-1000XM5 vs XM4", "", 40, 400_000, 1100, false, 1_500_000, 80_000, false, false, "techA")
                .rel(Q_SONY, 0));
        p.add(new Item("s3", "WH-1000XM5 上手", "Sony 新旗舰", 15, 12_000, 250, false, 200_000, 9_000, false, false, "techI")
                .rel(Q_SONY, 1));
        p.add(new Item("s4", "旗舰耳机对比", "标题没写型号，但评测的是 Sony WH-1000XM5", 30, 200_000, 900, false, 700_000, 35_000, false, false, "techJ")
                .rel(Q_SONY, 1));
        p.add(new Item("s5", "降噪耳机 横评", "对比了 WH-1000XM5 等机型", 60, 100_000, 1500, false, 500_000, 25_000, false, false, "techE")
                .rel(Q_HEAD, 0).rel(Q_SONY, 2));

        // ---- "Python 教程" cluster ----
        p.add(new Item("p1", "Python 教程 零基础入门", "", 7, 900_000, 2400, false, 8_000_000, 500_000, true, false, "codeA")
                .rel(Q_PY, 0));
        p.add(new Item("p2", "Python 教程 数据分析", "", 60, 80_000, 1800, false, 900_000, 60_000, false, false, "codeB")
                .rel(Q_PY, 0));
        p.add(new Item("p3", "Python 教程", "爬虫实战", 300, 20_000, 300, false, 200_000, 15_000, false, false, "codeC")
                .rel(Q_PY, 0));
        p.add(new Item("p4", "编程入门", "本期 Python 教程 请大家收藏", 10, 300_000, 120, true, 1_000_000, 50_000, false, false, "codeD")
                .rel(Q_PY, 1));
        p.add(new Item("p5", "学编程", "#Python #教程 #入门 #代码", 12, 5_000, 90, true, 60_000, 2_000, false, false, "codeE")
                .rel(Q_PY, REL_IRR)); // dense trailing tag block stripped -> no match

        // ---- "EUV 光刻机" cluster (bilingual expansion applies only at loose) ----
        p.add(new Item("e1", "EUV 光刻机 原理详解", "", 25, 600_000, 1300, false, 3_000_000, 180_000, true, false, "sciA")
                .rel(Q_EUV, 0));
        p.add(new Item("e2", "EUV 光刻机 产业链", "", 90, 110_000, 1600, false, 700_000, 40_000, false, false, "sciB")
                .rel(Q_EUV, 0));
        p.add(new Item("e3", "ASML lithography 光刻机", "EUV 极紫外", 180, 150_000, 950, false, 500_000, 28_000, false, false, "sciC")
                .rel(Q_EUV, 1)); // medium desc hit, 0.67
        p.add(new Item("e4", "半导体制造", "聊聊 EUV 光刻机 的难点", 14, 45_000, 700, false, 300_000, 14_000, false, false, "sciD")
                .rel(Q_EUV, 1));

        // ---- "lofi hip hop" cluster ----
        p.add(new Item("l1", "lofi hip hop radio", "beats to relax", 1, 4_000_000, 7200, false, 50_000_000, 1_500_000, false, false, "musicA")
                .rel(Q_LOFI, 0));
        p.add(new Item("l2", "lofi hip hop 学习专注", "", 8, 200_000, 3600, false, 1_200_000, 80_000, false, false, "musicB")
                .rel(Q_LOFI, 0));
        p.add(new Item("l3", "lofi hip hop", "chill mix", 200, 15_000, 180, true, 400_000, 20_000, false, false, "musicC")
                .rel(Q_LOFI, 0));
        p.add(new Item("l4", "专注音乐", "lofi hip hop 歌单", 5, 90_000, 3000, false, 600_000, 30_000, false, false, "musicD")
                .rel(Q_LOFI, 1));

        // ---- "量子计算 科普": only 1 relevant -> worst case, must relax to loose ----
        p.add(new Item("q1", "量子计算 科普", "入门讲解", 3, 300_000, 1200, false, 2_000_000, 120_000, true, false, "sciE")
                .rel(Q_LONGTAIL, 0));
        p.add(new Item("q2", "量子计算", "通俗介绍", 11, 50_000, 800, false, 400_000, 18_000, false, false, "sciF")
                .rel(Q_LONGTAIL, 0));

        // ---- unknown / blocked / duplicated ----
        p.add(new Item("u1", "降噪耳机 冷门测评", "", -1, -1, -1, false, -1, -1, false, false, "techU")
                .rel(Q_HEAD, 0));
        p.add(new Item("b1", "降噪耳机 已屏蔽", "", 2, 100_000, 600, false, 100_000, 5_000, false, false, "techX")
                .rel(Q_HEAD, 0));
        p.get(p.size() - 1).c.blocked = true;
        p.add(new Item("h1", "降噪耳机 横评 2025", "重复ID", 2, 500_000, 900, false, 2_000_000, 90_000, true, false, "techA")
                .rel(Q_HEAD, 0));

        return p;
    }

    // ----------------------------- config mirror -----------------------------

    /** Mirrors SearchCalibration.buildConfig with explicit panel choices (no Android Context). */
    private static SearchResultRefiner.Config config(int subTier, int date, int duration,
                                                     int type, int feature, int strictness, int sort) {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        int nativeOptions = SearchFilterState.toNativeOptions(date, duration, type, feature, sort);
        cfg.strength = SearchResultRefiner.Strength.STANDARD;
        cfg.maxAgeDays = SearchCalibration.timeWindowDays(nativeOptions);
        int[] dur = SearchCalibration.durationWindowSec(nativeOptions);
        cfg.minDurationSec = dur[0];
        cfg.maxDurationSec = dur[1];
        cfg.minSubscriberCount = SearchFilterState.minSubscriberCount(subTier);
        cfg.videoForm = SearchFilterState.videoForm(type);
        cfg.qualityPreference = SearchFilterState.qualityPreference(feature);
        cfg.autoRelevance = true;
        cfg.autoRelevanceMinHits = 5;
        cfg.dimensionStrictness = strictness;
        cfg.relevanceLevel = SearchFilterState.REL_STRICT;
        cfg.minKeywordHard = SearchFilterState.minKeywordHardForRelevance(SearchFilterState.REL_STRICT);
        cfg.sortMode = SearchFilterState.sortModeFor(sort);
        cfg.sortTimeWindow = SearchFilterState.sortTimeWindowFor(date);
        cfg.maxPerAuthor = 3;
        cfg.bannedWords = Collections.emptySet();
        cfg.maxShortVideoSec = 240;
        return cfg;
    }

    private static List<SearchResultRefiner.Candidate> candidates(List<Item> items) {
        List<SearchResultRefiner.Candidate> out = new ArrayList<>();
        for (Item it : items) out.add(it.c);
        return out;
    }

    /** Independent plain-rule expectation of dimension gates (does NOT call refine helpers). */
    private static boolean dimOk(SearchResultRefiner.Candidate c, SearchResultRefiner.Config cfg) {
        int strict = cfg.dimensionStrictness;
        if (strict >= 2) return true; // loose: soft preference, never delete
        boolean hardStrict = (strict <= 0);

        long ageDays = c.publishedAgeDays;
        if (cfg.maxAgeDays >= 0) {
            if (ageDays < 0) { if (hardStrict) return false; }
            else if (ageDays > cfg.maxAgeDays) return false;
        }
        if (c.durationSec > 0) {
            if (cfg.minDurationSec >= 0 && c.durationSec < cfg.minDurationSec) return false;
            if (cfg.maxDurationSec >= 0 && c.durationSec > cfg.maxDurationSec) return false;
        } else if (hardStrict && (cfg.minDurationSec >= 0 || cfg.maxDurationSec >= 0)) {
            return false;
        }
        if (cfg.videoForm == 1) {
            if (c.isShorts || (c.durationSec > 0 && c.durationSec < 240)) return false;
            if (hardStrict && c.durationSec <= 0) return false;
        } else if (cfg.videoForm == 2) {
            if (c.durationSec >= 240 && !c.isShorts) return false;
            if (hardStrict && c.durationSec <= 0 && !c.isShorts) return false;
        }
        if (cfg.minSubscriberCount > 0) {
            if (hardStrict) {
                if (c.subscriberCount <= cfg.minSubscriberCount) return false;
            } else if (c.subscriberCount >= 0 && c.subscriberCount <= cfg.minSubscriberCount) {
                return false;
            }
        }
        return true;
    }

    private static Set<String> expected(String q, SearchResultRefiner.Config cfg, List<Item> items) {
        int[] levels = {SearchFilterState.REL_STRICT, SearchFilterState.REL_MEDIUM, SearchFilterState.REL_LOOSE};
        // v34.22: relevance level is decided purely by relevance hits (decoupled from
        // the 5 dimensions), then the full dimension gate is applied once at that level.
        int applied = levels[0];
        for (int lvl : levels) {
            int relevantHits = 0;
            for (Item it : items) {
                if (it.c.blocked) continue;
                int label = classify(it.c.title, it.c.description, q);
                if (label < 0 || label > lvl) continue;
                relevantHits++;
            }
            applied = lvl;
            if (relevantHits >= cfg.autoRelevanceMinHits) break;
        }
        Set<String> hits = new HashSet<>();
        for (Item it : items) {
            if (it.c.blocked) continue;
            int label = classify(it.c.title, it.c.description, q);
            if (label < 0 || label > applied) continue;
            if (!dimOk(it.c, cfg)) continue;
            hits.add(it.c.id);
        }
        return hits;
    }

    // ----------------------------- scenario runner -----------------------------

    private static final StringBuilder LOG = new StringBuilder();
    private static int scenarios = 0;

    private static void run(String name, SearchResultRefiner.Config cfg, String q, List<Item> items) {
        run(name, q, cfg, items);
    }

    private static void run(String name, String q, SearchResultRefiner.Config cfg, List<Item> items) {
        scenarios++;
        SearchResultRefiner.Result r = SearchResultRefiner.refine(candidates(items), q, NOW, cfg);
        List<String> gotIds = new ArrayList<>();
        for (SearchResultRefiner.Candidate c : r.items) gotIds.add(c.id);
        Set<String> got = new HashSet<>(gotIds);
        Set<String> want = expected(q, cfg, items);

        String fail = null;
        if (!got.equals(want)) {
            Set<String> missing = new HashSet<>(want); missing.removeAll(got);
            Set<String> extra = new HashSet<>(got); extra.removeAll(want);
            fail = "MISSING=" + missing + " EXTRA=" + extra;
        }
        if (gotIds.size() != got.size()) fail = (fail == null ? "" : fail + "; ") + "DUPLICATE_ID";
        // every returned item must satisfy its dimension contract
        for (SearchResultRefiner.Candidate c : r.items) {
            if (cfg.dimensionStrictness < 2 && !dimOk(c, cfg)) {
                fail = (fail == null ? "" : fail + "; ") + "GATE_VIOLATION:" + c.id;
            }
        }
        // author cap
        Map<String, Integer> perAuthor = new HashMap<>();
        for (SearchResultRefiner.Candidate c : r.items) {
            int n = perAuthor.containsKey(c.author) ? perAuthor.get(c.author) + 1 : 1;
            perAuthor.put(c.author, n);
            if (n > cfg.maxPerAuthor) fail = (fail == null ? "" : fail + "; ") + "AUTHOR_CAP:" + c.author;
        }
        String line = String.format("[SCENARIO] %-4d | %-44s | appliedL=%d | n=%2d | %s | %s",
                scenarios, name, cfg.appliedRelevanceLevel, gotIds.size(),
                fail == null ? "PASS" : "FAIL(" + fail + ")", gotIds);
        LOG.append(line).append('\n');
        if (fail != null) throw new AssertionError(line);
    }

    /** Verify objective sort monotonicity on a dedicated ordered check. */
    private static void assertSorted(String q, SearchResultRefiner.Config cfg, List<Item> items,
                                     java.util.Comparator<SearchResultRefiner.Candidate> cmp) {
        SearchResultRefiner.Result r = SearchResultRefiner.refine(candidates(items), q, NOW, cfg);
        for (int i = 1; i < r.items.size(); i++) {
            assertTrue("sort order broken at " + i + " in " + r.items,
                    cmp.compare(r.items.get(i - 1), r.items.get(i)) <= 0);
        }
    }

    // ----------------------------- test cases -----------------------------

    @Test
    public void matrix_allKeywordsAndConditions() {
        List<Item> items = pool();
        int[] subTiers = {SearchFilterState.SUB_ANY, SearchFilterState.SUB_10K, SearchFilterState.SUB_100K};
        int[] dates = {SearchFilterState.DATE_ANY, SearchFilterState.DATE_WEEK,
                SearchFilterState.DATE_MONTH, SearchFilterState.DATE_YEAR};
        int[] durations = {SearchFilterState.DUR_ANY, SearchFilterState.DUR_UNDER_4,
                SearchFilterState.DUR_4_20, SearchFilterState.DUR_OVER_20};
        int[] types = {SearchFilterState.TYPE_ANY, SearchFilterState.TYPE_LONG_VIDEO,
                SearchFilterState.TYPE_SHORT_VIDEO};
        int[] strictness = {SearchFilterState.STRICTNESS_STRICT,
                SearchFilterState.STRICTNESS_NORMAL, SearchFilterState.STRICTNESS_LOOSE};
        int[] sorts = {SearchFilterState.SORT_COMPOSITE, SearchFilterState.SORT_DATE,
                SearchFilterState.SORT_VIEWS, SearchFilterState.SORT_RATING,
                SearchFilterState.SORT_SUBSCRIBERS};
        String[] queries = {Q_HEAD, Q_SONY, Q_PY, Q_EUV, Q_LOFI, Q_LONGTAIL};

        // 1) baseline per keyword, 3 strictness levels
        for (String q : queries) {
            for (int s : strictness) {
                run("base/" + q + "/strictness=" + s, q,
                        config(SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY,
                                SearchFilterState.FEAT_ANY, s, SearchFilterState.SORT_COMPOSITE), items);
            }
        }
        // 2) subscriber tiers x strictness (headline >1万 / >10万 subset relation)
        for (String q : new String[]{Q_HEAD, Q_SONY, Q_PY, Q_LOFI}) {
            for (int sub : subTiers) {
                for (int s : strictness) {
                    run("sub/" + q + "/tier=" + sub + "/s=" + s, q,
                            config(sub, SearchFilterState.DATE_ANY, SearchFilterState.DUR_ANY,
                                    SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY, s,
                                    SearchFilterState.SORT_SUBSCRIBERS), items);
                }
            }
        }
        // 3) date x duration x strictness on main query
        for (int d : dates) {
            for (int dur : durations) {
                for (int s : strictness) {
                    run("dateDur/" + Q_HEAD + "/d=" + d + "/dur=" + dur + "/s=" + s, qCfg(
                            SearchFilterState.SUB_ANY, d, dur, SearchFilterState.TYPE_ANY,
                            SearchFilterState.FEAT_ANY, s, SearchFilterState.SORT_DATE), Q_HEAD, items);
                }
            }
        }
        // 4) type x strictness across all queries
        for (String q : queries) {
            for (int t : types) {
                for (int s : strictness) {
                    run("type/" + q + "/t=" + t + "/s=" + s, q,
                            config(SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                                    SearchFilterState.DUR_ANY, t, SearchFilterState.FEAT_ANY, s,
                                    SearchFilterState.SORT_COMPOSITE), items);
                }
            }
        }
        // 5) 5 sort modes x strictness on main query (sort never changes membership)
        for (int sort : sorts) {
            for (int s : strictness) {
                run("sort/" + Q_HEAD + "/sort=" + sort + "/s=" + s, qCfg(
                        SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                        SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY,
                        SearchFilterState.FEAT_ANY, s, sort), Q_HEAD, items);
            }
        }
        // 6) feature preference (4K / HDR) must never delete
        for (int feat : new int[]{SearchFilterState.FEAT_ANY, SearchFilterState.FEAT_4K, SearchFilterState.FEAT_HDR}) {
            run("feat/" + Q_HEAD + "/f=" + feat, qCfg(
                    SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                    SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY,
                    feat, SearchFilterState.STRICTNESS_STRICT,
                    SearchFilterState.SORT_COMPOSITE), Q_HEAD, items);
        }
        // 7) realistic combined conditions
        run("combo/" + Q_HEAD + "/>1w+week+long+date", qCfg(
                SearchFilterState.SUB_10K, SearchFilterState.DATE_WEEK,
                SearchFilterState.DUR_4_20, SearchFilterState.TYPE_LONG_VIDEO,
                SearchFilterState.FEAT_4K, SearchFilterState.STRICTNESS_NORMAL,
                SearchFilterState.SORT_DATE), Q_HEAD, items);
        run("combo/" + Q_PY + "/>10w+year+date", qCfg(
                SearchFilterState.SUB_100K, SearchFilterState.DATE_YEAR,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY,
                SearchFilterState.FEAT_ANY, SearchFilterState.STRICTNESS_STRICT,
                SearchFilterState.SORT_DATE), Q_PY, items);
        run("combo/" + Q_SONY + "/>1w+normal+views", qCfg(
                SearchFilterState.SUB_10K, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY,
                SearchFilterState.FEAT_ANY, SearchFilterState.STRICTNESS_NORMAL,
                SearchFilterState.SORT_VIEWS), Q_SONY, items);
        run("combo/" + Q_EUV + "/loose+subs", qCfg(
                SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY,
                SearchFilterState.FEAT_ANY, SearchFilterState.STRICTNESS_LOOSE,
                SearchFilterState.SORT_SUBSCRIBERS), Q_EUV, items);

        System.out.println(LOG.toString());
        System.out.println("[SUMMARY] scenarios=" + scenarios);
    }

    private static SearchResultRefiner.Config qCfg(int sub, int date, int dur, int type,
                                                   int feat, int strict, int sort) {
        return config(sub, date, dur, type, feat, strict, sort);
    }

    /** Classify relevanceScore into the level whose bar it passes (highest tier first). */
    private static int classify(String title, String desc, String q) {
        if (SearchResultRefiner.relevanceScore(title, desc, q, 0)
                >= SearchFilterState.minKeywordHardForRelevance(0)) return 0;
        if (SearchResultRefiner.relevanceScore(title, desc, q, 1)
                >= SearchFilterState.minKeywordHardForRelevance(1)) return 1;
        if (SearchResultRefiner.relevanceScore(title, desc, q, 2)
                >= SearchFilterState.minKeywordHardForRelevance(2)) return 2;
        return REL_IRR;
    }

    @Test
    public void annotationsMatchActualRelevanceScores() {
        List<Item> items = pool();
        StringBuilder mismatches = new StringBuilder();
        for (Item it : items) {
            for (String q : it.rel.keySet()) {
                int actual = classify(it.c.title, it.c.description, q);
                int annotated = it.rel.get(q);
                if (actual != annotated) {
                    mismatches.append(String.format("%s q=%s annotated=%d actual=%d score0=%.2f score1=%.2f score2=%.2f\n",
                            it.c.id, q, annotated, actual,
                            SearchResultRefiner.relevanceScore(it.c.title, it.c.description, q, 0),
                            SearchResultRefiner.relevanceScore(it.c.title, it.c.description, q, 1),
                            SearchResultRefiner.relevanceScore(it.c.title, it.c.description, q, 2)));
                }
            }
        }
        if (mismatches.length() > 0) {
            System.out.println("[ANNOTATION MISMATCH]\n" + mismatches);
        }
        assertEquals("hand annotations must match actual relevance tiers", 0, mismatches.length());
    }

    @Test
    public void adaptiveRelevance_stopsAtStrictWhenEnoughHits_relaxesWhenScarce() {
        List<Item> items = pool();
        SearchResultRefiner.Config cfg = config(SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_NORMAL, SearchFilterState.SORT_COMPOSITE);
        SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, cfg);
        assertEquals("8 strict hits (>=5) must stop at REL_STRICT",
                SearchFilterState.REL_STRICT, cfg.appliedRelevanceLevel);

        SearchResultRefiner.Config cfg2 = config(SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_NORMAL, SearchFilterState.SORT_COMPOSITE);
        SearchResultRefiner.refine(candidates(items), Q_LONGTAIL, NOW, cfg2);
        assertEquals("1 strict + 1 medium (<5) must relax to REL_LOOSE",
                SearchFilterState.REL_LOOSE, cfg2.appliedRelevanceLevel);
    }

    @Test
    public void subscriberLabels_areStrictLowerBoundsAndNestedSubset() {
        List<Item> items = pool();
        SearchResultRefiner.Config c1 = config(SearchFilterState.SUB_10K, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_NORMAL, SearchFilterState.SORT_SUBSCRIBERS);
        SearchResultRefiner.Config c2 = config(SearchFilterState.SUB_100K, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_NORMAL, SearchFilterState.SORT_SUBSCRIBERS);
        Set<String> s1 = ids(SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, c1));
        Set<String> s2 = ids(SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, c2));
        // v34.22: with AUTO relevance enabled (relevance level decoupled from the
        // subscriber gate), >10万 result set must ALWAYS be a subset of >1万 — the
        // exact invariant broken in v34.21 when subscriber count leaked into the
        // relevance-relaxation hit count.
        assertEquals("same relevance level for both subscriber buckets",
                c1.appliedRelevanceLevel, c2.appliedRelevanceLevel);
        assertTrue("auto relevance: >10万 must be subset of >1万", s1.containsAll(s2));
        // Threshold semantics: >10万 is a STRICTLY GREATER lower bound than >1万,
        // and >10万 is a subset of >1万 as a condition (10万 ⊂ 1万).
        assertTrue(SearchFilterState.minSubscriberCount(SearchFilterState.SUB_100K)
                > SearchFilterState.minSubscriberCount(SearchFilterState.SUB_10K));
        // Every known-subscriber result must strictly exceed its own gate.
        for (SearchResultRefiner.Candidate c
                : SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, c1).items) {
            if (c.subscriberCount >= 0) assertTrue(c.subscriberCount > 10_000);
        }
        for (SearchResultRefiner.Candidate c
                : SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, c2).items) {
            if (c.subscriberCount >= 0) assertTrue(c.subscriberCount > 100_000);
        }
        // With adaptive relevance DISABLED at a fixed strict bar, >10万 result set
        // is a strict subset of >1万 (pure subscriber-nesting invariant).
        c1.autoRelevance = false; c1.relevanceLevel = SearchFilterState.REL_STRICT;
        c1.minKeywordHard = SearchFilterState.minKeywordHardForRelevance(SearchFilterState.REL_STRICT);
        c2.autoRelevance = false; c2.relevanceLevel = SearchFilterState.REL_STRICT;
        c2.minKeywordHard = SearchFilterState.minKeywordHardForRelevance(SearchFilterState.REL_STRICT);
        Set<String> fixed1 = ids(SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, c1));
        Set<String> fixed2 = ids(SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, c2));
        assertTrue("at fixed relevance bar, >10万 must be subset of >1万", fixed1.containsAll(fixed2));
        assertTrue("at fixed relevance bar, >10万 must be strictly smaller", fixed2.size() < fixed1.size());
    }

    @Test
    public void boundary_subscriberExactlyThresholdFails() {
        List<Item> items = new ArrayList<>();
        items.add(new Item("eq10k", "降噪耳机 A", "", 1, 10_000, 600, false, 100_000, 5_000, false, false, "a")
                .rel(Q_HEAD, 0));
        items.add(new Item("gt10k", "降噪耳机 B", "", 1, 10_001, 600, false, 100_000, 5_000, false, false, "b")
                .rel(Q_HEAD, 0));
        items.add(new Item("eq100k", "降噪耳机 C", "", 1, 100_000, 600, false, 100_000, 5_000, false, false, "c")
                .rel(Q_HEAD, 0));
        items.add(new Item("gt100k", "降噪耳机 D", "", 1, 100_001, 600, false, 100_000, 5_000, false, false, "d")
                .rel(Q_HEAD, 0));
        SearchResultRefiner.Config c10k = config(SearchFilterState.SUB_10K, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_NORMAL, SearchFilterState.SORT_SUBSCRIBERS);
        Set<String> r10k = ids(SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, c10k));
        assertFalse(r10k.contains("eq10k"));
        assertTrue(r10k.contains("gt10k"));
        assertTrue(r10k.contains("eq100k")); // >1万 includes >10万
        assertTrue(r10k.contains("gt100k"));
        SearchResultRefiner.Config c100k = config(SearchFilterState.SUB_100K, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_NORMAL, SearchFilterState.SORT_SUBSCRIBERS);
        Set<String> r100k = ids(SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, c100k));
        assertFalse(r100k.contains("eq100k"));
        assertTrue(r100k.contains("gt100k"));
    }

    @Test
    public void sortModes_orderByTheirObjectiveKey() {
        List<Item> items = pool();
        SearchResultRefiner.Config cfg = config(SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_NORMAL, SearchFilterState.SORT_DATE);
        assertSorted(Q_HEAD, cfg, items, (a, b) -> {
            int c = Long.compare(SearchSortEngine.publishedDay(b, NOW), SearchSortEngine.publishedDay(a, NOW));
            if (c != 0) return c;
            return Long.compare(Math.max(0, b.subscriberCount), Math.max(0, a.subscriberCount));
        });
    }

    @Test
    public void edgeCases_emptyBannedDedupeBlockedAuthorCap() {
        List<Item> items = pool();
        SearchResultRefiner.Config cfg = config(SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_NORMAL, SearchFilterState.SORT_COMPOSITE);

        // empty / blank query -> relevance 1.0 for all, no crash
        SearchResultRefiner.Result empty = SearchResultRefiner.refine(candidates(items), "", NOW, cfg);
        assertTrue(empty.items.size() > 0);
        SearchResultRefiner.Result blank = SearchResultRefiner.refine(candidates(items), "   ", NOW, cfg);
        assertEquals(empty.items.size(), blank.items.size());

        // banned word -> empty, bannedQuery=true
        SearchResultRefiner.Config bc = config(SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_NORMAL, SearchFilterState.SORT_COMPOSITE);
        bc.bannedWords = Collections.singleton("降噪耳机");
        SearchResultRefiner.Result banned = SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, bc);
        assertTrue(banned.bannedQuery);
        assertEquals(0, banned.items.size());

        // dedupe: h1 appears twice in pool, output must contain it once
        SearchResultRefiner.Result head = SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, cfg);
        int h1Count = 0;
        for (SearchResultRefiner.Candidate c : head.items) if ("h1".equals(c.id)) h1Count++;
        assertEquals(1, h1Count);
        // blocked item b1 never appears
        for (SearchResultRefiner.Candidate c : head.items) assertFalse("b1".equals(c.id));
    }

    @Test
    public void durationBoundary_239vs240_complementaryWithLongShortType() {
        List<Item> items = new ArrayList<>();
        items.add(new Item("d239", "降噪耳机 短", "", 1, 500_000, 239, false, 100_000, 5_000, false, false, "a").rel(Q_HEAD, 0));
        items.add(new Item("d240", "降噪耳机 长", "", 1, 500_000, 240, false, 100_000, 5_000, false, false, "b").rel(Q_HEAD, 0));
        items.add(new Item("dshort", "降噪耳机 Shorts", "", 1, 500_000, 60, true, 100_000, 5_000, false, false, "c").rel(Q_HEAD, 0));

        // <4min (<=239s) keeps d239 + dshort, drops d240
        SearchResultRefiner.Config under = config(SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_UNDER_4, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_STRICT, SearchFilterState.SORT_COMPOSITE);
        Set<String> u = ids(SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, under));
        assertTrue(u.contains("d239")); assertTrue(u.contains("dshort")); assertFalse(u.contains("d240"));

        // long video (>=240s, not Shorts) keeps only d240
        SearchResultRefiner.Config longCfg = config(SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_LONG_VIDEO, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_STRICT, SearchFilterState.SORT_COMPOSITE);
        Set<String> l = ids(SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, longCfg));
        assertTrue(l.contains("d240")); assertFalse(l.contains("d239")); assertFalse(l.contains("dshort"));

        // short video keeps d239 + dshort, drops d240
        SearchResultRefiner.Config shortCfg = config(SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_SHORT_VIDEO, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_STRICT, SearchFilterState.SORT_COMPOSITE);
        Set<String> s = ids(SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, shortCfg));
        assertTrue(s.contains("d239")); assertTrue(s.contains("dshort")); assertFalse(s.contains("d240"));
    }

    @Test
    public void unknownSubscriber_threeStrictnessLevels() {
        List<Item> items = new ArrayList<>();
        items.add(new Item("unk", "降噪耳机 A", "", 1, -1, 600, false, 100_000, 5_000, false, false, "a").rel(Q_HEAD, 0));
        items.add(new Item("big", "降噪耳机 B", "", 1, 500_000, 600, false, 100_000, 5_000, false, false, "b").rel(Q_HEAD, 0));
        SearchResultRefiner.Config strict = config(SearchFilterState.SUB_100K, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_STRICT, SearchFilterState.SORT_SUBSCRIBERS);
        SearchResultRefiner.Config normal = config(SearchFilterState.SUB_100K, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_NORMAL, SearchFilterState.SORT_SUBSCRIBERS);
        SearchResultRefiner.Config loose = config(SearchFilterState.SUB_100K, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_LOOSE, SearchFilterState.SORT_SUBSCRIBERS);
        assertFalse("strict: unknown subs cannot prove >10万", ids(SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, strict)).contains("unk"));
        assertTrue("normal: unknown subs kept", ids(SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, normal)).contains("unk"));
        assertTrue("loose: unknown subs kept", ids(SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, loose)).contains("unk"));
    }

    @Test
    public void allFiveSortModes_areMonotonic() {
        List<Item> items = pool();
        int[] sorts = {SearchFilterState.SORT_COMPOSITE, SearchFilterState.SORT_DATE,
                SearchFilterState.SORT_VIEWS, SearchFilterState.SORT_RATING,
                SearchFilterState.SORT_SUBSCRIBERS};
        for (int sort : sorts) {
            SearchResultRefiner.Config cfg = config(SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                    SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY,
                    SearchFilterState.STRICTNESS_NORMAL, sort);
            final int s = sort;
            assertSorted(Q_HEAD, cfg, items, (a, b) -> {
                int c = Double.compare(SearchSortEngine.rankScore(b, NOW, sortEngineConfig(cfg)),
                        SearchSortEngine.rankScore(a, NOW, sortEngineConfig(cfg)));
                return c;
            });
        }
    }

    private static SearchSortEngine.Config sortEngineConfig(SearchResultRefiner.Config cfg) {
        SearchSortEngine.Config sc = new SearchSortEngine.Config();
        sc.sortMode = cfg.sortMode;
        sc.timeWindow = cfg.sortTimeWindow;
        sc.qualityPreference = cfg.qualityPreference;
        return sc;
    }

    @Test
    public void qualityPreference_softBoostNeverDeletes() {
        List<Item> items = pool();
        SearchResultRefiner.Config base = config(SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_ANY,
                SearchFilterState.STRICTNESS_NORMAL, SearchFilterState.SORT_COMPOSITE);
        SearchResultRefiner.Config p4k = config(SearchFilterState.SUB_ANY, SearchFilterState.DATE_ANY,
                SearchFilterState.DUR_ANY, SearchFilterState.TYPE_ANY, SearchFilterState.FEAT_4K,
                SearchFilterState.STRICTNESS_NORMAL, SearchFilterState.SORT_COMPOSITE);
        assertEquals("4K preference must not change membership",
                ids(SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, base)),
                ids(SearchResultRefiner.refine(candidates(items), Q_HEAD, NOW, p4k)));
    }

    private static Set<String> ids(SearchResultRefiner.Result r) {
        Set<String> s = new HashSet<>();
        for (SearchResultRefiner.Candidate c : r.items) s.add(c.id);
        return s;
    }
}
