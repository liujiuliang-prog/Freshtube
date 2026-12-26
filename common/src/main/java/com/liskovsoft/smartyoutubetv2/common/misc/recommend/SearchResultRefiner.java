package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * FreshTube search calibration engine: turns raw YouTube native search results
 * into a result list that actually matches the user's query and time intent.
 *
 * <p>Design contract (shared with the home recommendation pipeline):
 * <ul>
 *   <li>YouTube is responsible for "finding" (candidate pool); FreshTube is
 *       responsible for "calibrating" (dedupe -> verify -> re-rank). We never
 *       claim to return results YouTube did not serve.</li>
 *   <li>Reuses {@link FeedRankingEngine} as the shared scoring/ranking kernel,
 *       so search and home feed are calibrated by the same rules.</li>
 *   <li>Pure Java, Android-free and deterministic given {@code now}, so the
 *       whole pipeline is JVM-unit-testable.</li>
 * </ul>
 *
 * <p>Two deterministic checks fix the two most infuriating native-search defects:
 * <ol>
 *   <li><b>Time mismatch</b>: absolute {@code publishedAt} first, else localized
 *       relative-time parsing ("3 days ago" / "3天前" / "3日前"), then a strict
 *       client-side window check that does not trust the server's {@code sp} filter.</li>
 *   <li><b>Keyword mismatch</b>: CJK bigram + Latin tokenization, title-hit
 *       coverage weighting, and a hard cap on "only mentioned in description"
 *       results.</li>
 * </ol>
 *
 * <p><b>Never-blank guarantee</b>: filtering never yields an empty list unless the
 * query itself is a banned term. When a strength tier filters everything out, we
 * step down STRICT -> STANDARD -> RANK_ONLY -> raw time-ordered dedupe.
 */
public final class SearchResultRefiner {
    private static final long DAY_MS = FeedRankingEngine.DAY_MS;

    public enum Strength {
        STRICT,     // aggressive: drop low keyword hit, drop out-of-window, drop unknown time
        STANDARD,   // default: drop low keyword hit & out-of-window, keep unknown time demoted
        RANK_ONLY   // safety net: demote instead of delete (except hard user blocks)
    }

    /** Tunables. Defaults are conservative and can be persisted later. */
    public static class Config {
        public Strength strength = Strength.STANDARD;
        public int maxAgeDays = -1;                // -1 = no time window; 1/7/30/365 = user window
        public double minKeywordScoreStrict = 0.45;
        public double minKeywordScoreStandard = 0.18;
        public int maxPerAuthor = 3;               // prevent one channel from flooding search
        public boolean unknownTimeDemote = true;   // demote (never delete) unknown publication time
        public double unknownTimeFactor = 0.7;
        public double descOnlyCap = 0.35;          // cap for "only in description" matches
        public Set<String> bannedWords = new HashSet<>();
        public boolean useSharedRankingKernel = true;

        // ---- Intent template tunables (defaults reproduce the pre-template behaviour) ----
        public SearchIntents.Intent intent = SearchIntents.Intent.BALANCED;
        public double freshnessHalfLifeDays = 14.0;   // smaller = fresher results favoured
        public double minKeywordScoreOverride = -1.0; // >=0 overrides STANDARD tier's keyword bar
        public boolean diversifyTitles = false;       // demote near-duplicate titles
        public boolean groupSimilarTitles = false;    // pull near-duplicate titles together

        // ---- Exact user-choice contract ----
        // These encode what the user explicitly selected in search settings. They are
        // enforced ONCE, up front, and are NEVER relaxed by the strength ladder or the
        // never-blank fallback. Precision beats padding: a result that cannot be proven
        // to match the user's choice must not be shown just to avoid an empty list.
        // "Never blank" is achieved upstream by combining complementary queries, not by
        // loosening the user's own constraints.
        public double minKeywordHard = 0.36;          // > descOnlyCap -> title must truly hit
        public int minDurationSec = -1;               // -1 = user did not constrain duration
        public int maxDurationSec = -1;
        // v34.17: unknown publication time is KEPT (server-side time window is trusted),
        // demoted by the ranking engine rather than silently deleted.
        public boolean unknownTimeDroppedWhenWindowSet = false;

        // ---- v34.13 visual filter panel hard gates (local, never relaxed) ----
        // YouTube search has no native parameter for creator subscriber count, so
        // the panel's "10K+ / 100K+" gate is enforced here as an exact AND filter.
        public long minSubscriberCount = 0;          // 0 = any; 10_000 / 100_000
        public int videoForm = 0;                    // 0 = any, 1 = long video, 2 = short video
        // v34.15: aligned with the "under 4 min" duration bucket so the Type
        // long/short boundary never conflicts with the Duration dimension.
        public int maxShortVideoSec = 240;           // <4 min = short; >=4 min = long (when isShorts flag unavailable)
        // v34.15: 4K/HDR downgraded to a soft quality preference (boost, never delete).
        // 0 = none, 2 = prefer 4K, 3 = prefer HDR (matches SearchFilterState.FEAT_*).
        public int qualityPreference = 0;

        // ---- Composable gate + priority ranking (null = legacy shared-kernel order) ----
        // Non-null activates the multi-dimensional sort that unlocks YouTube's
        // mutually exclusive relevance/views/rating/date sorts. Step 0 hard
        // constraints are untouched; gates only bucket, never delete.
        public SearchRankProfile.Config rankProfile = null;

        // ---- v34.17: relevance gate level + objective 5-mode sort engine ----
        // relevanceLevel: -1 = legacy keywordScore; 0 = strict, 1 = medium, 2 = loose.
        // sortMode: null = legacy rankProfile/kernel; non-null = SearchSortEngine modes.
        public int relevanceLevel = -1;
        public SearchSortEngine.SortMode sortMode = null;
        public SearchSortEngine.TimeWindow sortTimeWindow = SearchSortEngine.TimeWindow.ANY;
        // True when the caller applies an explicit upload-date window (drives composite T half-life).
        public boolean tagStuffingGuard = false;

        // ---- v34.21: auto-strict relevance + configurable 5-dimension strictness ----
        // Relevance is no longer a user-chosen tier: the engine starts at REL_STRICT
        // and only relaxes to medium/loose when fewer than autoRelevanceMinHits survive.
        public boolean autoRelevance = false;
        public int autoRelevanceMinHits = 5;
        // Strictness of the OTHER 5 panel dimensions (subscribers/date/duration/type/feature):
        // 0 = strict (all hard gates, unknown = fail), 1 = normal (unknown kept, v34.19 policy),
        // 2 = loose (5 dims demoted to a soft ranking preference, never delete).
        // Persisted via the former relevance dimension slot (SearchData index 23).
        public int dimensionStrictness = 1;
        public int appliedRelevanceLevel = -1;
    }

    /**
     * Android-free candidate, mapped from MediaItem by the caller. Order in the
     * incoming list is preserved in {@link #nativeRank} for stable tie-breaking.
     */
    public static class Candidate {
        public String id;
        public String author;                 // channel id, fallback to channel name
        public String title;
        public String description;
        public long publishedAt = -1;         // epoch ms, -1 = unknown
        public String productionDate;         // localized relative-time text, may be null
        public int publishedAgeDays = -1;     // resolved age in days, -1 = unknown
        public long durationSec;
        public long subscriberCount = -1;     // channel subscriber count, -1 = unknown (hidden/not enriched)
        public boolean isShorts;              // native Shorts marker
        public boolean has4K;                 // quality signal (badge/text), used only for soft preference
        public boolean hasHdr;
        public int nativeRank;                // 0-based position in the merged native pool
        public double keywordScore;           // computed by refine()
        // Multi-dimensional signals harvested from the parallel native queries.
        // -1 = that dimension had no query / unknown absolute value.
        public long viewCount = -1;           // parsed from "1.2M views" / "3.4万次观看"
        public long likeCount = -1;           // -1 = unknown (search results expose no likes)
        public int relevanceRank = -1;        // position in the relevance-sorted query
        public int viewRank = -1;             // position in the view-count-sorted query
        public int ratingRank = -1;           // position in the rating-sorted query
        public int freshnessRank = -1;        // position in the upload-date-sorted query
        public boolean blocked;               // watched / blocked channel / topic / negative feedback
        public String blockReason;            // for explainability

        public Candidate(String id, String title) {
            this.id = id;
            this.title = title;
        }
    }

    /** Result of a calibration pass, including which fallback strategy was used. */
    public static class Result {
        public final List<Candidate> items;
        public final boolean bannedQuery;
        public final Strength appliedStrength;
        public final boolean fellBack;

        Result(List<Candidate> items, boolean bannedQuery, Strength appliedStrength, boolean fellBack) {
            this.items = items;
            this.bannedQuery = bannedQuery;
            this.appliedStrength = appliedStrength;
            this.fellBack = fellBack;
        }
    }

    // Latin/number words and CJK/kana/hangul runs.
    private static final Pattern WORD = Pattern.compile("[a-z0-9]+|[\\u4e00-\\u9fff\\u3040-\\u30ff\\uac00-\\ud7af]+");
    private static final Pattern NUM_UNIT =
            Pattern.compile("(\\d+)\\s*([a-zA-Z]+|[\\u4e00-\\u9fff\\u3040-\\u30ff]+)");
    private static final Set<String> LATIN_STOPWORDS = new HashSet<>(Arrays.asList(
            "the", "a", "an", "of", "and", "or", "to", "in", "on", "for", "with", "at", "by", "is", "are",
            "video", "videos", "official", "full", "part"));

    private SearchResultRefiner() {
    }

    // ------------------------------------------------------------------
    // Public entry point
    // ------------------------------------------------------------------

    /**
     * Calibrate the merged native candidate pool. Never returns null.
     */
    public static Result refine(List<Candidate> input, String query, long now, Config cfg) {
        if (cfg == null) {
            cfg = new Config();
        }
        if (isBannedQuery(query, cfg.bannedWords)) {
            return new Result(Collections.<Candidate>emptyList(), true, cfg.strength, false);
        }
        if (input == null || input.isEmpty()) {
            return new Result(Collections.<Candidate>emptyList(), false, cfg.strength, false);
        }

        // v34.21: auto-strict relevance gate. Relevance is a hard admission gate that
        // always starts at REL_STRICT; only when fewer than autoRelevanceMinHits (5)
        // candidates survive do we step down to medium/loose. The 5 other panel
        // dimensions are enforced by cfg.dimensionStrictness (strict/normal/loose),
        // decoupled from the relevance ladder.
        if (cfg.autoRelevance) {
            return refineAutoRelevance(input, query, now, cfg);
        }

        // Step 0: dedupe by video id, remove hard user blocks (watched / blocked /
        // negative feedback), and enforce the exact user-choice contract. Everything
        // below operates ONLY on candidates that provably match what the user selected;
        // no later tier or fallback may reintroduce a rejected item.
        List<Candidate> pool = dedupeAndEnforceHardConstraints(input, query, now, cfg);
        if (pool.isEmpty()) {
            // Precision first: do NOT pad with results that violate the user's choice.
            // Avoiding blank is the job of upstream multi-condition query combination.
            return new Result(pool, false, cfg.strength, false);
        }

        Strength[] ladder = ladderFrom(cfg.strength);
        for (int i = 0; i < ladder.length; i++) {
            Strength s = ladder[i];
            List<Candidate> out = applyTier(pool, query, now, cfg, s);
            if (!out.isEmpty()) {
                return new Result(out, false, s, i > 0 || s != cfg.strength);
            }
        }

        // Last resort WITHIN the hard-constraint pool: never blank by ranking,
        // but never relax the user's explicit choice to pad the list.
        List<Candidate> fallback = new ArrayList<>(pool);
        if (cfg.sortMode != null) {
            SearchSortEngine.Config sc = sortEngineConfig(cfg);
            SearchSortEngine.rank(fallback, now, sc);
        } else {
            sortByPublishedDesc(fallback);
        }
        return new Result(fallback, false, Strength.RANK_ONLY, true);
    }

    private static Strength[] ladderFrom(Strength start) {
        if (start == Strength.STRICT) {
            return new Strength[]{Strength.STRICT, Strength.STANDARD, Strength.RANK_ONLY};
        }
        if (start == Strength.STANDARD) {
            return new Strength[]{Strength.STANDARD, Strength.RANK_ONLY};
        }
        return new Strength[]{Strength.RANK_ONLY};
    }

    // ------------------------------------------------------------------
    // v34.21: auto-strict relevance ladder + 5-dimension strictness
    // ------------------------------------------------------------------

    /**
     * Relevance is an automatic hard gate that always starts at {@code REL_STRICT}
     * (bar 0.75). Only when fewer than {@code autoRelevanceMinHits} (default 5)
     * candidates survive does it relax to medium (0.45) then loose (0.25). The
     * user's "strict / normal / loose" choice controls the OTHER 5 panel
     * dimensions via {@link Config#dimensionStrictness}, not the relevance bar.
     */
    private static Result refineAutoRelevance(List<Candidate> input, String query,
                                              long now, Config cfg) {
        List<Candidate> base = dedupeAndBlocks(input, now);
        if (base.isEmpty()) {
            return new Result(base, false, cfg.strength, false);
        }

        // Freshtube v34.22: decide the relevance level PURELY from keyword-relevance
        // hits, decoupled from the 5 panel dimensions (especially subscriber count).
        // Whether relevance must relax is a property of "how hard is this query",
        // not of "which subscriber / time / duration bucket the user picked".
        // Previously matchesDimensionChoice() was applied inside the level loop, so
        // a stricter subscriber gate (>10万) could drop strict hits below 5, relax
        // to loose, and pull in weakly relevant high-subscriber videos — breaking the
        // invariant that >10万 results are a subset of >1万 results.
        int[] levels = {SearchFilterState.REL_STRICT,
                SearchFilterState.REL_MEDIUM, SearchFilterState.REL_LOOSE};
        int appliedLevel = levels[0];
        for (int level : levels) {
            double bar = SearchFilterState.minKeywordHardForRelevance(level);
            int relevantHits = 0;
            for (Candidate c : base) {
                c.keywordScore = relevanceScore(c.title, c.description, query, level);
                if (c.keywordScore >= bar) {
                    relevantHits++;
                }
            }
            appliedLevel = level;
            if (relevantHits >= cfg.autoRelevanceMinHits) {
                break; // enough strict hits: stop relaxing
            }
        }
        cfg.appliedRelevanceLevel = appliedLevel;

        // Apply the full 5-dimension hard gate (including subscriber count) ONCE,
        // at the single chosen relevance level. Stricter subscriber buckets now
        // only remove items from the same pool -> strict subset invariant holds.
        double finalBar = SearchFilterState.minKeywordHardForRelevance(appliedLevel);
        List<Candidate> pool = new ArrayList<>();
        for (Candidate c : base) {
            c.keywordScore = relevanceScore(c.title, c.description, query, appliedLevel);
            if (c.keywordScore < finalBar) {
                continue;
            }
            if (!matchesDimensionChoice(c, cfg)) {
                continue;
            }
            pool.add(c);
        }
        if (pool.isEmpty()) {
            return new Result(Collections.<Candidate>emptyList(), false, cfg.strength, false);
        }

        // Rank the surviving pool with the existing tier/ladder, using the chosen
        // relevance level's bar so applyTier never re-applies a stale stricter bar.
        Config rankCfg = copyForRank(cfg, appliedLevel);
        Strength[] ladder = ladderFrom(rankCfg.strength);
        for (int i = 0; i < ladder.length; i++) {
            Strength s = ladder[i];
            List<Candidate> out = applyTier(pool, query, now, rankCfg, s);
            if (!out.isEmpty()) {
                return new Result(out, false, s, i > 0 || s != rankCfg.strength);
            }
        }
        // Last resort within the already hard-gated pool: rank without dropping.
        List<Candidate> fallback = new ArrayList<>(pool);
        if (rankCfg.sortMode != null) {
            SearchSortEngine.rank(fallback, now, sortEngineConfig(rankCfg));
        } else {
            sortByPublishedDesc(fallback);
        }
        return new Result(fallback, false, Strength.RANK_ONLY, true);
    }

    private static Config copyForRank(Config cfg, int appliedLevel) {
        Config c = new Config();
        // Copy every tunable so ranking behaviour matches the legacy path.
        c.strength = cfg.strength;
        c.maxAgeDays = cfg.maxAgeDays;
        c.minKeywordScoreStrict = cfg.minKeywordScoreStrict;
        c.minKeywordScoreStandard = cfg.minKeywordScoreStandard;
        c.maxPerAuthor = cfg.maxPerAuthor;
        c.unknownTimeDemote = cfg.unknownTimeDemote;
        c.unknownTimeFactor = cfg.unknownTimeFactor;
        c.descOnlyCap = cfg.descOnlyCap;
        c.bannedWords = cfg.bannedWords;
        c.useSharedRankingKernel = cfg.useSharedRankingKernel;
        c.intent = cfg.intent;
        c.freshnessHalfLifeDays = cfg.freshnessHalfLifeDays;
        c.minKeywordScoreOverride = cfg.minKeywordScoreOverride;
        c.diversifyTitles = cfg.diversifyTitles;
        c.groupSimilarTitles = cfg.groupSimilarTitles;
        c.minKeywordHard = SearchFilterState.minKeywordHardForRelevance(appliedLevel);
        c.minDurationSec = cfg.minDurationSec;
        c.maxDurationSec = cfg.maxDurationSec;
        c.unknownTimeDroppedWhenWindowSet = cfg.unknownTimeDroppedWhenWindowSet;
        c.minSubscriberCount = cfg.minSubscriberCount;
        c.videoForm = cfg.videoForm;
        c.maxShortVideoSec = cfg.maxShortVideoSec;
        c.qualityPreference = cfg.qualityPreference;
        c.rankProfile = cfg.rankProfile;
        c.relevanceLevel = appliedLevel;
        c.sortMode = cfg.sortMode;
        c.sortTimeWindow = cfg.sortTimeWindow;
        c.tagStuffingGuard = cfg.tagStuffingGuard;
        c.autoRelevance = false;
        c.dimensionStrictness = cfg.dimensionStrictness;
        c.appliedRelevanceLevel = appliedLevel;
        return c;
    }

    /** Dedupe + hard user blocks only; relevance and 5-dim gates are applied later. */
    private static List<Candidate> dedupeAndBlocks(List<Candidate> input, long now) {
        List<Candidate> out = new ArrayList<>(input.size());
        Set<String> seen = new HashSet<>();
        for (Candidate c : input) {
            if (c == null || c.blocked) {
                continue;
            }
            if (c.id != null && !c.id.isEmpty() && !seen.add(c.id)) {
                continue;
            }
            c.publishedAgeDays = resolveAgeDays(c, now);
            out.add(c);
        }
        return out;
    }

    /**
     * Enforce the OTHER 5 panel dimensions at the user's chosen strictness:
     * strict(0) = hard gate, unknown fails; normal(1) = hard gate, unknown kept;
     * loose(2) = soft preference, never delete (handled after ranking).
     */
    private static boolean matchesDimensionChoice(Candidate c, Config cfg) {
        int strictness = cfg.dimensionStrictness;
        if (strictness >= 2) {
            return true; // loose: 5 dims are a soft ranking preference, never delete
        }
        boolean strict = strictness <= 0;

        // Time window
        if (cfg.maxAgeDays >= 0) {
            if (c.publishedAgeDays < 0) {
                if (strict || cfg.unknownTimeDroppedWhenWindowSet) {
                    return false;
                }
            } else if (c.publishedAgeDays > cfg.maxAgeDays) {
                return false;
            }
        }
        // Duration window
        if (c.durationSec > 0) {
            if (cfg.minDurationSec >= 0 && c.durationSec < cfg.minDurationSec) {
                return false;
            }
            if (cfg.maxDurationSec >= 0 && c.durationSec > cfg.maxDurationSec) {
                return false;
            }
        } else if (strict && (cfg.minDurationSec >= 0 || cfg.maxDurationSec >= 0)) {
            return false; // strict: unknown duration cannot prove it is inside the window
        }
        // Long / short video form
        if (cfg.videoForm == 1) {
            if (c.isShorts || (c.durationSec > 0 && c.durationSec < cfg.maxShortVideoSec)) {
                return false;
            }
            if (strict && c.durationSec <= 0) {
                return false; // strict: must be provably long
            }
        } else if (cfg.videoForm == 2) {
            if (c.durationSec >= cfg.maxShortVideoSec && !c.isShorts) {
                return false;
            }
            if (strict && c.durationSec <= 0 && !c.isShorts) {
                return false; // strict: must be provably short
            }
        }
        // Subscriber gate: label ">1万 / >10万" => strictly greater than threshold.
        if (cfg.minSubscriberCount > 0) {
            if (strict) {
                if (c.subscriberCount <= cfg.minSubscriberCount) {
                    return false; // unknown (-1) and boundary fail in strict mode
                }
            } else {
                if (c.subscriberCount >= 0 && c.subscriberCount <= cfg.minSubscriberCount) {
                    return false;
                }
            }
        }
        return true;
    }

    // ------------------------------------------------------------------
    // Step 0: dedupe, hard user blocks, and exact user-choice contract
    // ------------------------------------------------------------------

    private static List<Candidate> dedupeAndEnforceHardConstraints(List<Candidate> input,
                                                                  String query, long now, Config cfg) {
        List<Candidate> out = new ArrayList<>(input.size());
        Set<String> seen = new HashSet<>();
        for (Candidate c : input) {
            if (c == null || c.blocked) {
                continue;
            }
            if (c.id != null && !c.id.isEmpty() && !seen.add(c.id)) {
                continue;
            }
            // Resolve time and keyword once; absolute timestamp wins over relative text.
            c.publishedAgeDays = resolveAgeDays(c, now);
            c.keywordScore = cfg.relevanceLevel >= 0
                    ? relevanceScore(c.title, c.description, query, cfg.relevanceLevel)
                    : keywordScore(c.title, c.description, query);
            if (!matchesUserChoice(c, cfg)) {
                continue;
            }
            out.add(c);
        }
        return out;
    }

    /**
     * Deterministic check of what the user explicitly selected. Never relaxed by
     * strength tiers or fallback. Returns false when a result cannot be proven to
     * match the user's choice (e.g. unknown time under an explicit time window).
     */
    private static boolean matchesUserChoice(Candidate c, Config cfg) {
        // Keyword precision: title must truly hit (desc-only matches cap at descOnlyCap).
        if (c.keywordScore < cfg.minKeywordHard) {
            return false;
        }
        // Explicit time window: strictly inside, and unknown time cannot be proven inside.
        if (cfg.maxAgeDays >= 0) {
            if (c.publishedAgeDays < 0) {
                if (cfg.unknownTimeDroppedWhenWindowSet) {
                    return false;
                }
            } else if (c.publishedAgeDays > cfg.maxAgeDays) {
                return false;
            }
        }
        // Explicit duration window: unknown duration (0) is kept conservatively.
        if (c.durationSec > 0) {
            if (cfg.minDurationSec >= 0 && c.durationSec < cfg.minDurationSec) {
                return false;
            }
            if (cfg.maxDurationSec >= 0 && c.durationSec > cfg.maxDurationSec) {
                return false;
            }
        }
        // v34.15: long / short video form from the flat Type dimension, boundary
        // aligned with the "under 4 min" duration bucket:
        // short = native isShorts flag OR duration < 240s; long = duration >= 240s and not a Short.
        if (cfg.videoForm == 1) {
            if (c.isShorts || (c.durationSec > 0 && c.durationSec < cfg.maxShortVideoSec)) {
                return false;
            }
        } else if (cfg.videoForm == 2) {
            // v34.19: unknown isShorts + unknown duration must NOT be hard-deleted.
            // Only drop when we can prove the video is long (>=4 min and not a Short).
            if (c.durationSec >= cfg.maxShortVideoSec && !c.isShorts) {
                return false;
            }
        }
        // v34.19: hard creator subscriber gate. Only drop channels whose subscriber
        // count is KNOWN and below the threshold. Unknown/hidden (-1) is kept and
        // demoted by the ranking engine, consistent with the time-window policy
        // ("cannot prove it fails" must never become "prove it fails"). Previously
        // -1 < 10000 silently wiped every candidate when enrichment failed/timed out.
        if (cfg.minSubscriberCount > 0) {
            // v34.21: label ">1万 / >10万" => strictly greater than threshold.
            if (c.subscriberCount >= 0 && c.subscriberCount <= cfg.minSubscriberCount) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------
    // Step 1: time resolution (deterministic)
    // ------------------------------------------------------------------

    /** Absolute publishedAt first, else parse localized relative-time text. */
    public static int resolveAgeDays(Candidate c, long now) {
        if (c == null) {
            return -1;
        }
        if (c.publishedAt > 0) {
            long age = now - c.publishedAt;
            return age >= 0 ? (int) (age / DAY_MS) : 0;
        }
        return parseRelativeAgeDays(c.productionDate);
    }

    /**
     * Parse localized relative-time text into whole days. Mirrors
     * RecommendTimingData.parseRelativeAgeDays, kept here so this engine stays
     * Android-free and JVM-testable. Returns -1 when unknown.
     */
    public static int parseRelativeAgeDays(String text) {
        if (text == null || text.trim().isEmpty()) {
            return -1;
        }
        String lower = text.toLowerCase(Locale.ROOT).trim();
        if (lower.contains("just now") || lower.contains("today") || lower.contains("今天")
                || lower.contains("今日") || lower.contains("刚刚")) {
            return 0;
        }
        if (lower.contains("yesterday") || lower.contains("昨天")) {
            return 1;
        }
        Matcher m = NUM_UNIT.matcher(lower);
        while (m.find()) {
            int num;
            try {
                num = Integer.parseInt(m.group(1));
            } catch (NumberFormatException e) {
                continue;
            }
            int days = unitToDays(m.group(2), num);
            if (days >= 0) {
                return days;
            }
        }
        return -1;
    }

    private static int unitToDays(String unit, int num) {
        if (unit.contains("second") || unit.contains("秒")
                || unit.contains("minute") || unit.contains("分钟") || unit.contains("分")
                || unit.contains("hour") || unit.contains("小时") || unit.contains("時間")
                || unit.contains("时间")) {
            return 0;
        }
        if (unit.contains("day") || unit.contains("天") || unit.contains("日")) {
            return num;
        }
        if (unit.contains("week") || unit.contains("周") || unit.contains("星期")
                || unit.contains("週")) {
            return num * 7;
        }
        if (unit.contains("month") || unit.contains("个月") || unit.contains("月")
                || unit.contains("か月") || unit.contains("ヶ月")) {
            return num * 30;
        }
        if (unit.contains("year") || unit.contains("年")) {
            return num * 365;
        }
        return -1;
    }

    // ------------------------------------------------------------------
    // Step 2: keyword relevance (CJK bigram + Latin token coverage)
    // ------------------------------------------------------------------

    /** Tokenize mixed Latin/CJK text into Latin words + CJK bigrams (unigram for 1-char runs). */
    public static Set<String> tokenize(String text) {
        Set<String> tokens = new LinkedHashSet<>();
        if (text == null || text.trim().isEmpty()) {
            return tokens;
        }
        Matcher m = WORD.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) {
            String part = m.group();
            boolean cjk = isCjk(part.charAt(0));
            if (!cjk) {
                if (!LATIN_STOPWORDS.contains(part)) {
                    tokens.add(part);
                }
            } else if (part.length() == 1) {
                tokens.add(part);
            } else {
                for (int i = 0; i + 1 < part.length(); i++) {
                    tokens.add(part.substring(i, i + 2));
                }
            }
        }
        return tokens;
    }

    private static boolean isCjk(char c) {
        return c >= 0x4e00 && c <= 0x9fff || c >= 0x3040 && c <= 0x30ff
                || c >= 0xac00 && c <= 0xd7af;
    }

    /**
     * Score how well title/description match the query. Range [0, 1].
     * Exact normalized substring in title -> 1.0. Otherwise weighted token
     * coverage (title 0.8, description 0.2), capped when only description hits.
     */
    public static double keywordScore(String title, String description, String query) {
        String q = normalize(query);
        if (q.isEmpty()) {
            return 1.0;
        }
        String t = normalize(title);
        String d = normalize(description);
        if (t.contains(q)) {
            return 1.0;
        }
        Set<String> qTokens = tokenize(q);
        if (qTokens.isEmpty()) {
            return 0.0;
        }
        Set<String> tTokens = t.isEmpty() ? Collections.<String>emptySet() : tokenize(t);
        Set<String> dTokens = d.isEmpty() ? Collections.<String>emptySet() : tokenize(d);

        double titleCov = coverage(qTokens, tTokens);
        double descCov = coverage(qTokens, dTokens);
        double score = 0.8 * titleCov + 0.2 * descCov;
        if (titleCov <= 0.0 && score > 0.35) {
            score = 0.35; // description-only match must never outrank a real title hit
        }
        return score;
    }

    /**
     * v34.17 relevance gate (strict / medium / loose), separate from sorting.
     *
     * <p>Strips a trailing dense #tag block so videos that only stuff keywords in
     * tags cannot pass. Strict requires high title coverage; medium covers title or
     * description head (200 chars); loose additionally allows bilingual/synonym
     * expansion. The caller compares the returned score against the level's hard
     * bar ({@code minKeywordHard}: 0.75 / 0.45 / 0.25).</p>
     */
    public static double relevanceScore(String title, String description, String query, int level) {
        String q = normalize(query);
        if (q.isEmpty()) {
            return 1.0;
        }
        String cleanTitle = stripTrailingTags(title);
        String cleanDesc = stripTrailingTags(description);
        if (cleanDesc.length() > 200) {
            cleanDesc = cleanDesc.substring(0, 200);
        }
        String t = normalize(cleanTitle);
        String d = normalize(cleanDesc);
        if (t.contains(q)) {
            return 1.0;
        }
        Set<String> qTokens = tokenize(q);
        // Bilingual/synonym expansion only for the loose gate: expanding the query
        // token set enlarges the denominator of coverage(), so applying it to the
        // medium/strict gates would dilute genuine title hits and cause false drops.
        if (level >= 2) {
            qTokens = expandBilingual(qTokens);
        }
        if (qTokens.isEmpty()) {
            return 0.0;
        }
        Set<String> tTokens = tokenize(t);
        Set<String> dTokens = tokenize(d);
        double titleCov = coverage(qTokens, tTokens);
        double descCov = coverage(qTokens, dTokens);
        // v34.19: relevance is a binary admission gate (never a sort key), so we
        // take the best of title / description coverage instead of a weighted sum
        // with a 0.35 cap. Previously 0.8*titleCov+0.2*descCov with a 0.35 cap made
        // a strong description-only match score <=0.2 < 0.45, so "medium" silently
        // required a title hit. Three tiers:
        //   strict (0): title coverage only, bar 0.75
        //   medium (1): max(titleCov, 0.6*descCov), bar 0.45
        //   loose  (2): max(titleCov, 0.8*descCov) + bilingual expansion, bar 0.25
        double score;
        if (level <= 0) {
            score = titleCov;
        } else if (level == 1) {
            score = Math.max(titleCov, 0.6 * descCov);
        } else {
            score = Math.max(titleCov, 0.8 * descCov);
        }
        return score;
    }

    /** Remove a trailing block of dense hashtags (e.g. "#a #b #c #d ..."). */
    public static String stripTrailingTags(String text) {
        if (text == null || text.trim().isEmpty()) {
            return text == null ? "" : text;
        }
        String s = text.trim();
        String[] parts = s.split("\\s+");
        int end = parts.length;
        int tagRun = 0;
        while (end > 0 && isTagToken(parts[end - 1])) {
            end--;
            tagRun++;
        }
        // Only strip when it looks like a dense tag block (>=3 tags, or >=2 tags
        // occupying a clear trailing section), so a single inline "#AI" is kept.
        if (tagRun < 3 && tagRun < parts.length / 2) {
            return s;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < end; i++) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    private static boolean isTagToken(String token) {
        return token.length() > 1 && token.charAt(0) == '#';
    }

    /** Small, general bilingual/synonym expansion used only by the loose relevance gate. */
    private static Set<String> expandBilingual(Set<String> tokens) {
        Set<String> out = new LinkedHashSet<>(tokens);
        for (String token : tokens) {
            String[] group = BILINGUAL_GROUPS.get(token);
            if (group != null) {
                Collections.addAll(out, group);
            }
        }
        return out;
    }

    private static final Map<String, String[]> BILINGUAL_GROUPS = buildBilingualGroups();

    private static Map<String, String[]> buildBilingualGroups() {
        Map<String, String[]> map = new HashMap<>();
        String[][] groups = new String[][]{
                {"euv", "极紫外", "extreme", "ultraviolet", "光刻机", "lithography"},
                {"光刻", "光刻机", "lithography", "litho", "euv"},
                {"中国", "china", "chinese", "国产"},
                {"芯片", "chip", "semiconductor", "半导体", "晶圆"},
                {"华为", "huawei"},
                {"人工智能", "ai", "artificial", "intelligence"},
                {"测评", "评测", "review", "test", "开箱"},
                {"教程", "教学", "tutorial", "howto"},
        };
        for (String[] g : groups) {
            for (String word : g) {
                map.put(word, g);
            }
        }
        return map;
    }

    private static double coverage(Set<String> queryTokens, Set<String> targetTokens) {
        if (queryTokens.isEmpty() || targetTokens.isEmpty()) {
            return 0.0;
        }
        int hit = 0;
        for (String token : queryTokens) {
            if (targetTokens.contains(token)) {
                hit++;
            }
        }
        return (double) hit / queryTokens.size();
    }

    private static String normalize(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = Character.toLowerCase(s.charAt(i));
            if (Character.isLetterOrDigit(c) || isCjk(c)) {
                sb.append(c);
            } else if (sb.length() > 0 && sb.charAt(sb.length() - 1) != ' ') {
                sb.append(' ');
            }
        }
        return sb.toString().trim().replaceAll("\\s+", " ");
    }

    /** True when the user's query contains a configured banned term. */
    public static boolean isBannedQuery(String query, Set<String> bannedWords) {
        if (bannedWords == null || bannedWords.isEmpty() || query == null) {
            return false;
        }
        String q = normalize(query).replace(" ", "");
        if (q.isEmpty()) {
            return false;
        }
        for (String word : bannedWords) {
            if (word == null) {
                continue;
            }
            String w = normalize(word).replace(" ", "");
            if (!w.isEmpty() && q.contains(w)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Step 3: tier filtering + shared ranking kernel
    // ------------------------------------------------------------------

    private static List<Candidate> applyTier(List<Candidate> pool, String query, long now,
                                             Config cfg, Strength strength) {
        // The exact user-choice contract (time window, duration window, keyword hit,
        // hard blocks) is already enforced in step 0 and is NEVER relaxed here. Tiers
        // only tune the SOFT keyword bar on top of minKeywordHard and the ranking
        // emphasis, so "never blank" can never smuggle back a non-matching result.
        double minKw;
        if (cfg.sortMode != null) {
            // v34.17: the explicit relevance level IS the keyword bar; never
            // silently tighten it with the legacy strength/intent tiers.
            minKw = cfg.minKeywordHard;
        } else {
            minKw = Math.max(cfg.minKeywordHard,
                    strength == Strength.STRICT ? cfg.minKeywordScoreStrict
                    : strength == Strength.STANDARD
                        ? (cfg.minKeywordScoreOverride >= 0 ? cfg.minKeywordScoreOverride
                           : cfg.minKeywordScoreStandard)
                        : 0.0);
        }
        List<Candidate> kept = new ArrayList<>();

        for (Candidate c : pool) {
            if (c.keywordScore < minKw) {
                continue;
            }
            kept.add(c);
        }

        if (kept.isEmpty()) {
            return kept;
        }

        if (cfg.sortMode != null) {
            // v34.17: 5 explicit objective sort modes. Relevance is a gate, never a sort key.
            SearchSortEngine.rank(kept, now, sortEngineConfig(cfg));
        } else if (cfg.rankProfile != null) {
            // Composable gate + priority ranking across relevance/views/rating/date.
            Collections.sort(kept, cfg.rankProfile.comparator(now));
        } else if (cfg.useSharedRankingKernel) {
            rankWithSharedKernel(kept, now, cfg, unknownTimeFactor(cfg, strength));
        } else {
            rankSimple(kept, now, cfg, unknownTimeFactor(cfg, strength));
        }
        // v34.15: 4K/HDR as a soft quality preference - buoy matching items a
        // bounded number of slots without deleting or reordering everything.
        if (cfg.sortMode == null) {
            applyQualityPreference(kept, cfg);
        }
        // v34.21: loose strictness demotes the 5 panel dimensions to a soft
        // preference - buoy items matching more of the user's chosen dimensions a
        // bounded number of slots, without deleting or overriding the objective sort.
        if (cfg.dimensionStrictness >= 2) {
            applyDimensionSoftPreference(kept, cfg);
        }
        return applyAuthorCap(kept, cfg.maxPerAuthor);
    }

    /** Bounded float-up (<=4 slots) by how many of the user's 5 dimensions match. */
    private static void applyDimensionSoftPreference(List<Candidate> kept, Config cfg) {
        if (kept.size() < 2) {
            return;
        }
        final int maxSlots = 4;
        for (int i = 1; i < kept.size(); i++) {
            Candidate c = kept.get(i);
            int cScore = dimensionMatchCount(c, cfg);
            if (cScore <= 0) {
                continue;
            }
            int target = i;
            int moved = 0;
            while (target > 0 && moved < maxSlots
                    && dimensionMatchCount(kept.get(target - 1), cfg) < cScore) {
                kept.set(target, kept.get(target - 1));
                target--;
                moved++;
            }
            kept.set(target, c);
        }
    }

    /** Count how many of the explicitly chosen 5 dimensions a candidate satisfies. */
    private static int dimensionMatchCount(Candidate c, Config cfg) {
        int score = 0;
        if (cfg.maxAgeDays >= 0 && c.publishedAgeDays >= 0 && c.publishedAgeDays <= cfg.maxAgeDays) {
            score++;
        }
        if ((cfg.minDurationSec >= 0 || cfg.maxDurationSec >= 0) && c.durationSec > 0
                && (cfg.minDurationSec < 0 || c.durationSec >= cfg.minDurationSec)
                && (cfg.maxDurationSec < 0 || c.durationSec <= cfg.maxDurationSec)) {
            score++;
        }
        if (cfg.videoForm == 1 && !c.isShorts && c.durationSec >= cfg.maxShortVideoSec) {
            score++;
        } else if (cfg.videoForm == 2 && (c.isShorts || (c.durationSec > 0 && c.durationSec < cfg.maxShortVideoSec))) {
            score++;
        }
        if (cfg.minSubscriberCount > 0 && c.subscriberCount > cfg.minSubscriberCount) {
            score++;
        }
        return score;
    }

    private static SearchSortEngine.Config sortEngineConfig(Config cfg) {
        SearchSortEngine.Config sc = new SearchSortEngine.Config();
        sc.sortMode = cfg.sortMode;
        sc.timeWindow = cfg.sortTimeWindow;
        sc.qualityPreference = cfg.qualityPreference;
        return sc;
    }

    /**
     * Gentle, deterministic soft boost: each candidate carrying the preferred
     * quality signal floats up by at most {@code maxSlots} positions past
     * non-matching candidates, preserving their relative order otherwise.
     * Never removes a candidate (contrast with the Step 0 hard gates).
     */
    private static void applyQualityPreference(List<Candidate> kept, Config cfg) {
        int pref = cfg.qualityPreference;
        if (pref <= 0 || kept.size() < 2) {
            return;
        }
        final int maxSlots = 4;
        for (int i = 1; i < kept.size(); i++) {
            Candidate c = kept.get(i);
            if (!hasPreferredQuality(c, pref)) {
                continue;
            }
            int target = i;
            int moved = 0;
            while (target > 0 && moved < maxSlots && !hasPreferredQuality(kept.get(target - 1), pref)) {
                kept.set(target, kept.get(target - 1));
                target--;
                moved++;
            }
            kept.set(target, c);
        }
    }

    private static boolean hasPreferredQuality(Candidate c, int pref) {
        if (c == null) {
            return false;
        }
        if (pref == 2) { // FEAT_4K
            return c.has4K;
        }
        if (pref == 3) { // FEAT_HDR
            return c.hasHdr;
        }
        return false;
    }

    /** Detect 4K/HDR signals from title, description and badge text; bit 1 = 4K, bit 2 = HDR. */
    public static int detectQualitySignals(String title, String description, String badge) {
        String t = title == null ? "" : title.toLowerCase(Locale.ROOT);
        String d = description == null ? "" : description.toLowerCase(Locale.ROOT);
        String b = badge == null ? "" : badge.toLowerCase(Locale.ROOT);
        int mask = 0;
        if (b.contains("4k") || t.contains("4k") || d.contains("4k")
                || t.contains("2160p") || d.contains("2160p")) {
            mask |= 1;
        }
        if (b.contains("hdr") || t.contains("hdr") || d.contains("hdr")) {
            mask |= 2;
        }
        return mask;
    }

    private static double unknownTimeFactor(Config cfg, Strength strength) {
        if (!cfg.unknownTimeDemote || strength == Strength.RANK_ONLY) {
            return 1.0;
        }
        return cfg.unknownTimeFactor;
    }

    /**
     * Convert candidates into RankedVideo and run the exact same scoring engine
     * used by the home feed. Keyword relevance enters via {@code boostFactor};
     * freshness tiers, intent boost, exposure dedupe and hard-filter all come
     * from {@link FeedRankingEngine} for free.
     */
    private static void rankWithSharedKernel(List<Candidate> kept, long now, Config cfg, double unknownFactor) {
        FeedRankingEngine.Config engCfg = new FeedRankingEngine.Config();
        engCfg.maxAuthorPerPage = Math.max(1, cfg.maxPerAuthor);
        // Search is user-initiated; don't let home-feed's expired-hide delete search hits.
        engCfg.hideExpired = false;

        Map<String, Set<String>> titleTokens = buildTitleTokens(kept, cfg);
        Map<String, Candidate> byId = new HashMap<>();
        List<RankedVideo> videos = new ArrayList<>(kept.size());
        for (Candidate c : kept) {
            RankedVideo v = new RankedVideo(c.id);
            v.author = c.author != null ? c.author : "";
            v.title = c.title;
            v.publishedAt = c.publishedAt > 0 ? c.publishedAt
                    : (c.publishedAgeDays >= 0 ? now - (long) (c.publishedAgeDays + 0.5) * DAY_MS : -1);
            v.source = RankedVideo.SOURCE_SEARCH;
            v.isEvergreen = FeedRankingEngine.isEvergreen(c.title, c.description, null);
            v.ingestedAt = now;
            // Keyword relevance is the dominant multiplier; 0.15 floor keeps low-score
            // items ordered behind good ones without zeroing them out. Intent templates
            // add only gentle multiplicative nudges — never extra requests.
            v.boostFactor = (0.15 + 1.85 * c.keywordScore)
                    * (c.publishedAgeDays < 0 ? unknownFactor : 1.0)
                    * intentFreshnessFactor(c, cfg)
                    * titleSimilarityFactor(c, titleTokens, cfg);
            byId.put(v.id, c);
            videos.add(v);
        }

        List<RankedVideo> ranked = FeedRankingEngine.rank(videos, now, engCfg);
        // Safety: rank() may drop hard-filtered items; if that empties the list,
        // keep the original chronological order instead of returning blank.
        if (ranked.size() != kept.size()) {
            sortByPublishedDesc(kept);
            return;
        }
        List<Candidate> ordered = new ArrayList<>(kept.size());
        for (RankedVideo v : ranked) {
            Candidate c = byId.get(v.id);
            if (c != null) {
                ordered.add(c);
            }
        }
        if (ordered.size() == kept.size()) {
            kept.clear();
            kept.addAll(ordered);
        }
    }

    /** Standalone ranking used only when the shared kernel is disabled (A/B comparison). */
    private static void rankSimple(List<Candidate> kept, long now, Config cfg, double unknownFactor) {
        final Map<String, Set<String>> titleTokens = buildTitleTokens(kept, cfg);
        Collections.sort(kept, new Comparator<Candidate>() {
            @Override
            public int compare(Candidate a, Candidate b) {
                double sa = simpleScore(a, now, cfg, unknownFactor, titleTokens);
                double sb = simpleScore(b, now, cfg, unknownFactor, titleTokens);
                int byScore = Double.compare(sb, sa);
                if (byScore != 0) {
                    return byScore;
                }
                int byPub = Long.compare(publishedSortKey(b, now), publishedSortKey(a, now));
                if (byPub != 0) {
                    return byPub;
                }
                return Integer.compare(a.nativeRank, b.nativeRank);
            }
        });
    }

    private static double simpleScore(Candidate c, long now, Config cfg, double unknownFactor,
                                      Map<String, Set<String>> titleTokens) {
        double halfLife = cfg.freshnessHalfLifeDays > 0 ? cfg.freshnessHalfLifeDays : 14.0;
        double freshness = c.publishedAgeDays < 0 ? unknownFactor
                : Math.pow(2.0, -(double) c.publishedAgeDays / halfLife);
        double order = 1.0 / (1.0 + c.nativeRank * 0.02); // mild native signal
        return c.keywordScore * freshness * order
                * titleSimilarityFactor(c, titleTokens, cfg);
    }

    // ------------------------------------------------------------------
    // Intent template signals (pure local nudges, O(n) / bounded O(n^2))
    // ------------------------------------------------------------------

    /**
     * Relative freshness nudge for the "latest & reliable" intent. Expressed
     * against the engine's default 14-day curve and clamped to [0.4, 2.0] so a
     * template can never swamp the keyword-relevance signal.
     */
    private static double intentFreshnessFactor(Candidate c, Config cfg) {
        if (cfg.freshnessHalfLifeDays <= 0 || cfg.freshnessHalfLifeDays == 14.0
                || c.publishedAgeDays < 0) {
            return 1.0;
        }
        double exponent = -(double) c.publishedAgeDays
                * (1.0 / cfg.freshnessHalfLifeDays - 1.0 / 14.0);
        return Math.max(0.4, Math.min(2.0, Math.pow(2.0, exponent)));
    }

    /**
     * Tokenize titles once per pass. Near-duplicate detection is bounded to
     * <= 200 candidates so worst-case cost stays in the low milliseconds on a
     * TV box; larger pools simply fall back to the linear default ranking.
     */
    private static Map<String, Set<String>> buildTitleTokens(List<Candidate> kept, Config cfg) {
        if ((!cfg.diversifyTitles && !cfg.groupSimilarTitles) || kept.size() > 200) {
            return Collections.emptyMap();
        }
        Map<String, Set<String>> map = new HashMap<>(kept.size() * 2);
        for (Candidate c : kept) {
            map.put(titleKey(c), tokenize(c.title));
        }
        return map;
    }

    private static String titleKey(Candidate c) {
        return c.id != null ? c.id : "#native" + c.nativeRank;
    }

    /**
     * For DIVERSE_VIEWS, demote near-duplicate titles so different angles surface;
     * for ALL_VERSIONS, pull them together so all versions of a work cluster.
     */
    private static double titleSimilarityFactor(Candidate c, Map<String, Set<String>> titleTokens, Config cfg) {
        if (titleTokens.isEmpty() || (!cfg.diversifyTitles && !cfg.groupSimilarTitles)) {
            return 1.0;
        }
        Set<String> mine = titleTokens.get(titleKey(c));
        if (mine == null || mine.isEmpty()) {
            return 1.0;
        }
        double best = 0.0;
        for (Map.Entry<String, Set<String>> e : titleTokens.entrySet()) {
            if (sameKey(e.getKey(), titleKey(c))) {
                continue;
            }
            Set<String> other = e.getValue();
            if (other == null || other.isEmpty()) {
                continue;
            }
            double sim = jaccard(mine, other);
            if (sim > best) {
                best = sim;
            }
        }
        if (best < 0.45) {
            return 1.0;
        }
        return cfg.diversifyTitles ? (1.0 - 0.45 * best) : (1.0 + 0.35 * best);
    }

    private static boolean sameKey(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static double jaccard(Set<String> a, Set<String> b) {
        int inter = 0;
        for (String t : a) {
            if (b.contains(t)) {
                inter++;
            }
        }
        int union = a.size() + b.size() - inter;
        return union == 0 ? 0.0 : (double) inter / union;
    }

    private static long publishedSortKey(Candidate c, long now) {
        if (c.publishedAt > 0) {
            return c.publishedAt;
        }
        if (c.publishedAgeDays >= 0) {
            return now - (long) c.publishedAgeDays * DAY_MS;
        }
        return 0L;
    }

    private static void sortByPublishedDesc(List<Candidate> list) {
        Collections.sort(list, new Comparator<Candidate>() {
            @Override
            public int compare(Candidate a, Candidate b) {
                int byAge = Integer.compare(
                        a.publishedAgeDays < 0 ? Integer.MAX_VALUE : a.publishedAgeDays,
                        b.publishedAgeDays < 0 ? Integer.MAX_VALUE : b.publishedAgeDays);
                return byAge != 0 ? byAge : Integer.compare(a.nativeRank, b.nativeRank);
            }
        });
    }

    /**
     * Cap per author by moving excess items to the tail (still visible on scroll),
     * identical in spirit to FeedRankingEngine.capPerAuthor.
     */
    private static List<Candidate> applyAuthorCap(List<Candidate> sorted, int max) {
        if (max <= 0 || sorted.size() <= 1) {
            return sorted;
        }
        List<Candidate> head = new ArrayList<>();
        List<Candidate> tail = new ArrayList<>();
        Map<String, Integer> counts = new HashMap<>();
        for (Candidate c : sorted) {
            String author = c.author != null ? c.author : "";
            int count = counts.containsKey(author) ? counts.get(author) : 0;
            if (count < max) {
                head.add(c);
                counts.put(author, count + 1);
            } else {
                tail.add(c);
            }
        }
        head.addAll(tail);
        sorted.clear();
        sorted.addAll(head);
        return sorted;
    }
}
