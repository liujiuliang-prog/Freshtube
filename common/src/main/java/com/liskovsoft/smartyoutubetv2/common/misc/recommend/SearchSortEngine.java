package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Freshtube v34.17: objective, deterministic search ranking engine.
 *
 * <p>Strictly layered contract (see the search algorithm spec):
 * <ol>
 *   <li>Filter gate ({@link SearchResultRefiner} Step 0) decides "enters the pool".</li>
 *   <li>Relevance gate (strict / medium / loose) decides "on topic" — NEVER a sort weight.</li>
 *   <li>This engine only decides "how to line them up", using 5 explicit objective modes:
 *       composite (default) / date / views / rating / subscribers.</li>
 * </ol>
 *
 * <p>"Date" mode compares calendar DAY only ({@code publishedAt / DAY_MS}), never
 * seconds; a tie on the same day is broken by subscriber count (big channels first),
 * then views, then videoId. This matches the fact that search results carry only
 * day-resolution or relative publication times.</p>
 *
 * <p>Android-free by design so every formula is JVM-unit-testable.</p>
 */
public final class SearchSortEngine {
    public enum SortMode {
        COMPOSITE,   // weighted average score (default)
        DATE,        // published DAY desc, same day -> subscribers desc
        VIEWS,       // viewCount desc
        RATING,      // Wilson lower bound (like/view quality), small-sample guarded
        SUBSCRIBERS  // channel subscriberCount desc
    }

    public enum TimeWindow {
        ANY, HOUR, TODAY, WEEK, MONTH, YEAR
    }

    /** Composite weights (sum = 1). */
    public static final double W_TIME = 0.35;
    public static final double W_QUALITY = 0.30;
    public static final double W_SUBS = 0.20;
    public static final double W_VIEWS = 0.15;

    public static final double SUBS_REF = 1_000_000.0;
    public static final double VIEWS_REF = 1_000_000.0;
    public static final double UNKNOWN_SUBS_SCORE = 0.25;
    public static final double UNKNOWN_QUALITY_SCORE = 0.40;
    public static final double UNKNOWN_TIME_SCORE = 0.20;
    public static final int MIN_VIEWS_FOR_RATING = 1000;
    public static final double WILSON_Z = 1.645;
    public static final double PREF_BONUS = 0.03;
    public static final long DAY_MS = 86_400_000L;

    /** Tunables supplied by the caller (all pure data). */
    public static class Config {
        public SortMode sortMode = SortMode.COMPOSITE;
        public TimeWindow timeWindow = TimeWindow.ANY;
        public int qualityPreference = 0; // 2 = 4K, 3 = HDR (soft +PREF_BONUS)
        public boolean strictHardwareFilter = false;
    }

    private SearchSortEngine() {
    }

    public static double clamp(double x, double lo, double hi) {
        return Math.max(lo, Math.min(hi, x));
    }

    /** Fixed-anchor log saturation into [0,1]. */
    public static double logNorm(double x, double ref) {
        return clamp(Math.log10(Math.max(0.0, x) + 1.0) / Math.log10(ref + 1.0), 0.0, 1.0);
    }

    /** Wilson score lower bound: guards against "3 likes, 100% positive" small samples. */
    public static double wilsonLowerBound(double likes, double views, double z) {
        if (views <= 0) {
            return 0.0;
        }
        double p = clamp(likes, 0.0, views) / views;
        double z2 = z * z;
        double denom = 1.0 + z2 / views;
        double center = p + z2 / (2.0 * views);
        double margin = z * Math.sqrt((p * (1.0 - p) + z2 / (4.0 * views)) / views);
        return clamp((center - margin) / denom, 0.0, 1.0);
    }

    /** Half-life (days) adapts to the active upload-date window. */
    public static double halfLifeForWindow(TimeWindow w) {
        if (w == null) {
            return 14.0;
        }
        switch (w) {
            case HOUR:
                return 0.15;
            case TODAY:
                return 0.5;
            case WEEK:
                return 3.0;
            case MONTH:
                return 10.0;
            case YEAR:
                return 45.0;
            case ANY:
            default:
                return 14.0;
        }
    }

    /** Time score T in [0,1]. Unknown publication time gets a neutral-low score. */
    public static double timeScore(int ageDays, TimeWindow window) {
        if (ageDays < 0) {
            return UNKNOWN_TIME_SCORE;
        }
        double tau = halfLifeForWindow(window);
        return Math.exp(-Math.max(0.0, ageDays) / tau);
    }

    /** Channel subscriber score S in [0,1]. */
    public static double subscriberScore(long subscribers) {
        return subscribers < 0 ? UNKNOWN_SUBS_SCORE : logNorm(subscribers, SUBS_REF);
    }

    /** View count score V in [0,1]. */
    public static double viewScore(long views) {
        return views <= 0 ? 0.0 : logNorm(views, VIEWS_REF);
    }

    /** Smoothed reputation score Q in [0,1]; unknown likes -> 0.40; low views -> halved. */
    public static double qualityScore(long likes, long views) {
        double rawQ = (likes < 0 || views <= 0)
                ? UNKNOWN_QUALITY_SCORE
                : wilsonLowerBound(likes, views, WILSON_Z);
        return views < MIN_VIEWS_FOR_RATING ? rawQ * 0.5 : rawQ;
    }

    /** Composite weighted score with freshness guard against old evergreen-blockbusters. */
    public static double compositeScore(SearchResultRefiner.Candidate c, long now, Config cfg) {
        double tau = halfLifeForWindow(cfg.timeWindow);
        double ageDays = effectiveAgeDays(c, now);
        double t = ageDays < 0 ? UNKNOWN_TIME_SCORE : Math.exp(-Math.max(0.0, ageDays) / tau);
        double s = subscriberScore(c.subscriberCount);
        double v = viewScore(c.viewCount);
        double q = qualityScore(c.likeCount, c.viewCount);
        double prefBonus = (!cfg.strictHardwareFilter && cfg.qualityPreference > 0
                && hasPreferredQuality(c, cfg.qualityPreference)) ? PREF_BONUS : 0.0;
        double freshnessGuard = 0.6 + 0.4 * clamp(t / 0.2, 0.0, 1.0);
        return (W_TIME * t + W_QUALITY * q + W_SUBS * s + W_VIEWS * v + prefBonus) * freshnessGuard;
    }

    private static boolean hasPreferredQuality(SearchResultRefiner.Candidate c, int pref) {
        if (c == null) {
            return false;
        }
        if (pref == 2) {
            return c.has4K;
        }
        if (pref == 3) {
            return c.hasHdr;
        }
        return false;
    }

    /** Calendar DAY index (UTC), so two videos on the same date tie regardless of time-of-day. */
    public static long publishedDay(SearchResultRefiner.Candidate c, long now) {
        if (c == null) {
            return Long.MIN_VALUE;
        }
        if (c.publishedAt > 0) {
            return floorDiv(c.publishedAt, DAY_MS);
        }
        int age = effectiveAgeDays(c, now);
        return age < 0 ? Long.MIN_VALUE : floorDiv(now, DAY_MS) - age;
    }

    private static long floorDiv(long x, long y) {
        return x >= 0 ? x / y : -((-x + y - 1) / y);
    }

    private static int effectiveAgeDays(SearchResultRefiner.Candidate c, long now) {
        if (c == null) {
            return -1;
        }
        if (c.publishedAgeDays >= 0) {
            return c.publishedAgeDays;
        }
        if (c.publishedAt > 0) {
            long age = now - c.publishedAt;
            return age >= 0 ? (int) (age / DAY_MS) : 0;
        }
        return -1;
    }

    /** Primary score for a candidate under a given sort mode (higher = earlier). */
    public static double rankScore(SearchResultRefiner.Candidate c, long now, Config cfg) {
        switch (cfg.sortMode) {
            case DATE:
                return publishedDay(c, now);
            case SUBSCRIBERS:
                return c.subscriberCount < 0 ? -1.0 : (double) c.subscriberCount;
            case VIEWS:
                return c.viewCount <= 0 ? 0.0 : (double) c.viewCount;
            case RATING:
                return qualityScore(c.likeCount, c.viewCount);
            case COMPOSITE:
            default:
                return compositeScore(c, now, cfg);
        }
    }

    /** Sort in place, deterministically. Never removes a candidate. */
    public static void rank(List<SearchResultRefiner.Candidate> items, long now, Config cfg) {
        if (items == null || items.size() < 2 || cfg == null) {
            return;
        }
        Collections.sort(items, comparator(now, cfg));
    }

    public static Comparator<SearchResultRefiner.Candidate> comparator(final long now, final Config cfg) {
        return new Comparator<SearchResultRefiner.Candidate>() {
            @Override
            public int compare(SearchResultRefiner.Candidate a, SearchResultRefiner.Candidate b) {
                double sa = rankScore(a, now, cfg);
                double sb = rankScore(b, now, cfg);
                if (sa != sb) {
                    return Double.compare(sb, sa);
                }
                // Date mode: same calendar day -> subscribers desc (big channels first), then views.
                if (cfg.sortMode == SortMode.DATE) {
                    long subsA = a.subscriberCount < 0 ? -1 : a.subscriberCount;
                    long subsB = b.subscriberCount < 0 ? -1 : b.subscriberCount;
                    if (subsA != subsB) {
                        return Long.compare(subsB, subsA);
                    }
                    long viewsA = Math.max(0, a.viewCount);
                    long viewsB = Math.max(0, b.viewCount);
                    if (viewsA != viewsB) {
                        return Long.compare(viewsB, viewsA);
                    }
                } else {
                    // Newer first as a general tiebreaker (except DATE, already day-based).
                    int ageA = effectiveAgeDays(a, now);
                    int ageB = effectiveAgeDays(b, now);
                    int ageKeyA = ageA < 0 ? Integer.MAX_VALUE : ageA;
                    int ageKeyB = ageB < 0 ? Integer.MAX_VALUE : ageB;
                    if (ageKeyA != ageKeyB) {
                        return Integer.compare(ageKeyA, ageKeyB);
                    }
                }
                if (a.keywordScore != b.keywordScore) {
                    return Double.compare(b.keywordScore, a.keywordScore);
                }
                String idA = a.id == null ? "" : a.id;
                String idB = b.id == null ? "" : b.id;
                return idA.compareTo(idB);
            }
        };
    }
}
