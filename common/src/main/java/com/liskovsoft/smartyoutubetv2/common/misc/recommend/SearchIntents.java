package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import com.liskovsoft.mediaserviceinterfaces.data.SearchOptions;

/**
 * FreshTube search intent templates.
 *
 * <p>A user on a remote control should express an <em>intent</em>, not assemble
 * five filter categories by hand. Each template is a thin, declarative preset:
 * it maps to a small set of native {@code SearchOptions} and a few ranking
 * tunables consumed by {@link SearchResultRefiner}. It fires no extra requests —
 * the multi-condition matrix is still capped at 4 groups — so performance is
 * unaffected (in fact improved: fewer manual filter changes and fewer searches).</p>
 *
 * <p>Pure Java (no Android runtime dependency) so templates and their ranking
 * effects are JVM-unit-testable alongside {@link SearchResultRefiner}.</p>
 */
public final class SearchIntents {
    /** Sentinel for "keep whatever the user currently selected". */
    public static final int KEEP_USER = -1;

    public enum Intent {
        BALANCED(0),          // comprehensive calibration, honor user's own filters
        LATEST_RELIABLE(1),   // fresh AND on-topic ("追最新 / 找最新教程")
        DIVERSE_VIEWS(2),     // spread across channels & angles ("看不同视角")
        ALL_VERSIONS(3);      // gather all versions of a work ("找这个作品的所有版本")

        public final int code;

        Intent(int code) {
            this.code = code;
        }
    }

    /** Declarative preset for one intent. All fields are plain values, no side effects. */
    public static class Spec {
        public final Intent intent;
        public final int sortOption;        // KEEP_USER or a SearchOptions.SORT_BY_* mask
        public final int dateOption;        // KEEP_USER or a SearchOptions.UPLOAD_DATE_* mask
        public final int durationOption;    // KEEP_USER or a SearchOptions.DURATION_* mask
        public final int maxPerAuthor;      // KEEP_USER or explicit cap
        public final double minKeywordScore; // KEEP_USER or override for STANDARD tier
        public final double freshnessHalfLifeDays; // >0 overrides the default 14d freshness curve
        public final boolean diversifyTitles;  // demote near-duplicate titles (spread angles)
        public final boolean groupSimilarTitles; // pull near-duplicate titles together (all versions)

        Spec(Intent intent, int sortOption, int dateOption, int durationOption,
             int maxPerAuthor, double minKeywordScore, double freshnessHalfLifeDays,
             boolean diversifyTitles, boolean groupSimilarTitles) {
            this.intent = intent;
            this.sortOption = sortOption;
            this.dateOption = dateOption;
            this.durationOption = durationOption;
            this.maxPerAuthor = maxPerAuthor;
            this.minKeywordScore = minKeywordScore;
            this.freshnessHalfLifeDays = freshnessHalfLifeDays;
            this.diversifyTitles = diversifyTitles;
            this.groupSimilarTitles = groupSimilarTitles;
        }
    }

    private static final Spec[] SPECS = new Spec[]{
            // Comprehensive: do not override user's filters, use default ranking.
            new Spec(Intent.BALANCED,
                    KEEP_USER, KEEP_USER, KEEP_USER,
                    KEEP_USER, KEEP_USER, 0.0, false, false),
            // Latest & reliable: freshness-first pool, higher title-hit bar, tighter channel cap.
            new Spec(Intent.LATEST_RELIABLE,
                    SearchOptions.SORT_BY_UPLOAD_DATE, SearchOptions.UPLOAD_DATE_THIS_MONTH, KEEP_USER,
                    2, 0.28, 7.0, false, false),
            // Diverse views: one hit per channel up front, near-duplicate titles demoted.
            new Spec(Intent.DIVERSE_VIEWS,
                    KEEP_USER, KEEP_USER, KEEP_USER,
                    1, KEEP_USER, 0.0, true, false),
            // All versions: relax channel cap, pull similar titles together so versions cluster.
            new Spec(Intent.ALL_VERSIONS,
                    SearchOptions.SORT_BY_VIEW_COUNT, KEEP_USER, KEEP_USER,
                    6, KEEP_USER, 0.0, false, true),
    };

    private SearchIntents() {
    }

    public static Intent fromCode(int code) {
        for (Intent i : Intent.values()) {
            if (i.code == code) {
                return i;
            }
        }
        return Intent.BALANCED;
    }

    public static Spec spec(Intent intent) {
        return intent == null ? SPECS[0] : SPECS[intent.code];
    }

    /**
     * Fill ONLY the categories the user has not explicitly chosen (0 = any/unset).
     * Explicit user selections always take precedence over intent defaults —
     * switching to "latest & on-topic" must never override a user's "this week".
     * {@link #KEEP_USER} leaves the corresponding category untouched.
     */
    public static int[] applyOptionPreset(Intent intent, int sort, int date, int duration) {
        Spec s = spec(intent);
        return new int[]{
                sort == 0 && s.sortOption != KEEP_USER ? s.sortOption : sort,
                date == 0 && s.dateOption != KEEP_USER ? s.dateOption : date,
                duration == 0 && s.durationOption != KEEP_USER ? s.durationOption : duration
        };
    }
}
