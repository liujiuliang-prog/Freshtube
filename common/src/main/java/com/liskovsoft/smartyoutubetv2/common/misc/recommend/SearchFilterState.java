package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import com.liskovsoft.mediaserviceinterfaces.data.SearchOptions;

import java.util.ArrayList;
import java.util.List;

/**
 * Freshtube v34.13 visual search filter panel model.
 *
 * <p>Seven flat, non-nested dimensions shown directly under the search bar:
 * <ol>
 *   <li>Channel subscriber tier (local hard gate: any / 10K+ / 100K+)</li>
 *   <li>Upload date</li>
 *   <li>Duration</li>
 *   <li>Type (video split into long / short; plus channel / playlist / movie)</li>
 *   <li>Feature (live / 4K / HDR)</li>
 *   <li>Relevance gate (strict / medium / loose; never a sort key)</li>
 *   <li>Sort (5 objective modes: composite / date / views / rating / subscribers)</li>
 * </ol>
 *
 * <p>Android-free and deterministic so the native option mapping, the local
 * hard-gate derivation and the active-constraint labels are JVM-unit-testable.
 * The two new local dimensions ({@link #subscriberTier} and long/short video
 * form inside {@link #type}) do NOT consume {@link SearchOptions} bits because
 * YouTube has no native parameter for them; they are enforced locally in
 * {@link SearchResultRefiner} Step 0 as exact hard constraints.</p>
 */
public final class SearchFilterState {
    // ---- Soft option codes (UI / persistence friendly, not bit masks) ----
    public static final int ANY = 0;

    // Creator subscriber tier (local hard gate)
    public static final int SUB_ANY = 0;
    public static final int SUB_10K = 1;
    public static final int SUB_100K = 2;

    // Date (maps to SearchOptions.UPLOAD_DATE_*)
    public static final int DATE_ANY = 0;
    public static final int DATE_HOUR = 1;
    public static final int DATE_TODAY = 2;
    public static final int DATE_WEEK = 3;
    public static final int DATE_MONTH = 4;
    public static final int DATE_YEAR = 5;

    // Duration (maps to SearchOptions.DURATION_*)
    public static final int DUR_ANY = 0;
    public static final int DUR_UNDER_4 = 1;
    public static final int DUR_4_20 = 2;
    public static final int DUR_OVER_20 = 3;

    // Type: video is split into long / short (flat, no nesting)
    public static final int TYPE_ANY = 0;
    public static final int TYPE_LONG_VIDEO = 1;
    public static final int TYPE_SHORT_VIDEO = 2;
    public static final int TYPE_CHANNEL = 3;
    public static final int TYPE_PLAYLIST = 4;
    public static final int TYPE_MOVIE = 5;

    // Feature (flat, single-select to stay simple; YouTube's sp table supports combinations too)
    public static final int FEAT_ANY = 0;
    public static final int FEAT_LIVE = 1;
    public static final int FEAT_4K = 2;
    public static final int FEAT_HDR = 3;

    // v34.21: the 6th panel dimension now controls the strictness of the OTHER 5
    // dimensions (subscribers / date / duration / type / feature):
    //   strict (0) = all 5 hard gates, unknown fails;
    //   normal (1) = hard gates, unknown kept (v34.19 policy, default);
    //   loose  (2) = 5 dims demoted to a soft ranking preference, never delete.
    // Relevance itself is no longer user-selectable: the engine starts at strict
    // and only relaxes when fewer than 5 hits survive (see SearchResultRefiner).
    // Reuse the persisted REL_* codes (0/1/2) for backward-compatible storage.
    public static final int REL_STRICT = 0;
    public static final int REL_MEDIUM = 1;
    public static final int REL_LOOSE = 2;
    public static final int STRICTNESS_STRICT = REL_STRICT;
    public static final int STRICTNESS_NORMAL = REL_MEDIUM;
    public static final int STRICTNESS_LOOSE = REL_LOOSE;

    // Sort (5 objective modes; composite is the weighted default, no "relevance" sort)
    public static final int SORT_COMPOSITE = 0;
    public static final int SORT_DATE = 1;
    public static final int SORT_VIEWS = 2;
    public static final int SORT_RATING = 3;
    public static final int SORT_SUBSCRIBERS = 4;
    /** Backward-compatible alias for the default composite sort. */
    public static final int SORT_RELEVANCE = SORT_COMPOSITE;

    /** Dimension keys, stable order for the panel rows. */
    public static final int DIM_SUBSCRIBERS = 0;
    public static final int DIM_DATE = 1;
    public static final int DIM_DURATION = 2;
    public static final int DIM_TYPE = 3;
    public static final int DIM_FEATURE = 4;
    public static final int DIM_RELEVANCE = 5;
    public static final int DIM_SORT = 6;
    public static final int DIM_COUNT = 7;

    /** Local hard-gate threshold derived from {@link #subscriberTier}; 0 = no gate. */
    public static long minSubscriberCount(int subscriberTier) {
        switch (subscriberTier) {
            case SUB_10K:
                return 10_000L;
            case SUB_100K:
                return 100_000L;
            case SUB_ANY:
            default:
                return 0L;
        }
    }

    /** Local video form derived from {@link #type}; 0 = any, 1 = long, 2 = short. */
    public static int videoForm(int type) {
        if (type == TYPE_LONG_VIDEO) {
            return 1;
        }
        if (type == TYPE_SHORT_VIDEO) {
            return 2;
        }
        return 0;
    }

    /**
     * v34.15: soft quality preference derived from {@link #feature}.
     * 0 = none, 2 = prefer 4K, 3 = prefer HDR. Boosts ranking only, never deletes.
     * LIVE (1) remains a native hard filter and is not a quality preference.
     */
    public static int qualityPreference(int feature) {
        return feature == FEAT_4K || feature == FEAT_HDR ? feature : 0;
    }

    /** v34.17/34.21: automatic relevance ladder bars (strict/medium/loose); never a sort key. */
    public static double minKeywordHardForRelevance(int relevance) {
        switch (relevance) {
            case REL_STRICT:
                return 0.75;
            case REL_MEDIUM:
                return 0.45;
            case REL_LOOSE:
                return 0.25;
            default:
                return 0.45;
        }
    }

    /** v34.17: map the sort code to the objective sort engine mode. */
    public static SearchSortEngine.SortMode sortModeFor(int sort) {
        switch (sort) {
            case SORT_DATE:
                return SearchSortEngine.SortMode.DATE;
            case SORT_VIEWS:
                return SearchSortEngine.SortMode.VIEWS;
            case SORT_RATING:
                return SearchSortEngine.SortMode.RATING;
            case SORT_SUBSCRIBERS:
                return SearchSortEngine.SortMode.SUBSCRIBERS;
            case SORT_COMPOSITE:
            default:
                return SearchSortEngine.SortMode.COMPOSITE;
        }
    }

    /** v34.17: map the date filter to the composite freshness half-life window. */
    public static SearchSortEngine.TimeWindow sortTimeWindowFor(int date) {
        switch (date) {
            case DATE_HOUR:
                return SearchSortEngine.TimeWindow.HOUR;
            case DATE_TODAY:
                return SearchSortEngine.TimeWindow.TODAY;
            case DATE_WEEK:
                return SearchSortEngine.TimeWindow.WEEK;
            case DATE_MONTH:
                return SearchSortEngine.TimeWindow.MONTH;
            case DATE_YEAR:
                return SearchSortEngine.TimeWindow.YEAR;
            case DATE_ANY:
            default:
                return SearchSortEngine.TimeWindow.ANY;
        }
    }

    /** Map the flat panel selections to the native {@link SearchOptions} mask. */
    public static int toNativeOptions(int date, int duration, int type, int feature, int sort) {
        int opts = 0;
        switch (date) {
            case DATE_HOUR:
                opts |= SearchOptions.UPLOAD_DATE_LAST_HOUR;
                break;
            case DATE_TODAY:
                opts |= SearchOptions.UPLOAD_DATE_TODAY;
                break;
            case DATE_WEEK:
                opts |= SearchOptions.UPLOAD_DATE_THIS_WEEK;
                break;
            case DATE_MONTH:
                opts |= SearchOptions.UPLOAD_DATE_THIS_MONTH;
                break;
            case DATE_YEAR:
                opts |= SearchOptions.UPLOAD_DATE_THIS_YEAR;
                break;
            default:
                break;
        }
        switch (duration) {
            case DUR_UNDER_4:
                opts |= SearchOptions.DURATION_UNDER_4;
                break;
            case DUR_4_20:
                opts |= SearchOptions.DURATION_BETWEEN_4_20;
                break;
            case DUR_OVER_20:
                opts |= SearchOptions.DURATION_OVER_20;
                break;
            default:
                break;
        }
        // Long/short video are local hard gates; native TYPE_VIDEO is used as the
        // recall pool for both so Shorts and standard videos both enter the pool.
        switch (type) {
            case TYPE_LONG_VIDEO:
            case TYPE_SHORT_VIDEO:
                opts |= SearchOptions.TYPE_VIDEO;
                break;
            case TYPE_CHANNEL:
                opts |= SearchOptions.TYPE_CHANNEL;
                break;
            case TYPE_PLAYLIST:
                opts |= SearchOptions.TYPE_PLAYLIST;
                break;
            case TYPE_MOVIE:
                opts |= SearchOptions.TYPE_MOVIE;
                break;
            default:
                break;
        }
        // v34.15: 4K/HDR are soft quality preferences (boost, never delete), so
        // they must NOT be sent to YouTube as native sp hard filters - that would
        // silently drop good videos that lack a 4K/HDR metadata tag. Only LIVE is
        // a genuine hard content-type filter.
        if (feature == FEAT_LIVE) {
            opts |= SearchOptions.FEATURE_LIVE;
        }
        // v34.17: composite and subscribers have no native sort bit (local ranking);
        // relevance is a local gate, never a native sort.
        switch (sort) {
            case SORT_DATE:
                opts |= SearchOptions.SORT_BY_UPLOAD_DATE;
                break;
            case SORT_VIEWS:
                opts |= SearchOptions.SORT_BY_VIEW_COUNT;
                break;
            case SORT_RATING:
                opts |= SearchOptions.SORT_BY_RATING;
                break;
            default:
                break;
        }
        return opts;
    }

    /** Ordered list of non-default dimension keys, for the transparency line. */
    public static List<Integer> activeDimensions(int subscriberTier, int date, int duration,
                                                 int type, int feature, int sort) {
        return activeDimensions(subscriberTier, date, duration, type, feature, REL_MEDIUM, sort);
    }

    /** v34.17: includes the explicit relevance gate dimension. */
    public static List<Integer> activeDimensions(int subscriberTier, int date, int duration,
                                                 int type, int feature, int relevance, int sort) {
        List<Integer> out = new ArrayList<>();
        if (subscriberTier != SUB_ANY) {
            out.add(DIM_SUBSCRIBERS);
        }
        if (date != DATE_ANY) {
            out.add(DIM_DATE);
        }
        if (duration != DUR_ANY) {
            out.add(DIM_DURATION);
        }
        if (type != TYPE_ANY) {
            out.add(DIM_TYPE);
        }
        if (feature != FEAT_ANY) {
            out.add(DIM_FEATURE);
        }
        if (relevance != REL_MEDIUM) {
            out.add(DIM_RELEVANCE);
        }
        if (sort != SORT_COMPOSITE) {
            out.add(DIM_SORT);
        }
        return out;
    }

    /** Parse a localized subscriber count string into an absolute number, -1 if unknown. */
    public static long parseSubscriberCount(String text) {
        if (text == null) {
            return -1;
        }
        String s = text.toLowerCase(java.util.Locale.ROOT).trim();
        if (s.isEmpty()) {
            return -1;
        }
        // Hidden subscriber counts ("隐藏订阅人数" / "Subscriber count hidden").
        if (s.contains("hidden") || s.contains("隐藏") || s.contains("不公开")) {
            return -1;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d+(?:[.,]\\d+)?)\\s*([kKmMbB万亿億千만억]|million|thousand|billion)?")
                .matcher(s);
        while (m.find()) {
            String raw = m.group(1).replace(",", "");
            double num;
            try {
                num = Double.parseDouble(raw);
            } catch (NumberFormatException e) {
                continue;
            }
            String unit = m.group(2) == null ? "" : m.group(2).toLowerCase(java.util.Locale.ROOT);
            if ("k".equals(unit) || "千".equals(unit) || "천".equals(unit) || "thousand".equals(unit)) {
                num *= 1_000;
            } else if ("m".equals(unit) || "million".equals(unit)) {
                num *= 1_000_000;
            } else if ("万".equals(unit) || "만".equals(unit)) {
                num *= 10_000;
            } else if ("亿".equals(unit) || "億".equals(unit) || "억".equals(unit)) {
                num *= 100_000_000;
            } else if ("b".equals(unit) || "billion".equals(unit)) {
                num *= 1_000_000_000;
            }
            return num > 0 ? (long) num : -1;
        }
        return -1;
    }

    private SearchFilterState() {
    }
}
