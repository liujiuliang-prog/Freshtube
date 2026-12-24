package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import com.liskovsoft.mediaserviceinterfaces.data.SearchOptions;

import java.util.ArrayList;
import java.util.List;

/**
 * Freshtube: human-readable transparency for the local search calibration.
 *
 * <p>Android-free by design so the formatting and hard-constraint detection can be
 * unit tested on the JVM. It never changes what results are produced; it only
 * describes what the calibration kernel already did (how many parallel queries,
 * raw candidates -> exact matches, active hard constraints, strength, elapsed ms).
 *
 * <p>Labels are supplied by the caller so the same logic serves every locale.
 */
public final class CalibrationSummary {
    /** Explicit hard constraints the user selected in the search settings. */
    public enum Constraint {
        SUBSCRIBERS,
        TIME_WINDOW,
        DURATION,
        LONG_VIDEO,
        SHORT_VIDEO,
        FEATURE_4K,
        LIVE,
        HDR
    }

    private CalibrationSummary() {
    }

    /** Order is stable and reflects the strictness of the constraint. */
    public static List<Constraint> activeConstraints(int userOptions) {
        List<Constraint> out = new ArrayList<>();
        int date = userOptions & (SearchOptions.UPLOAD_DATE_LAST_HOUR
                | SearchOptions.UPLOAD_DATE_TODAY
                | SearchOptions.UPLOAD_DATE_THIS_WEEK
                | SearchOptions.UPLOAD_DATE_THIS_MONTH
                | SearchOptions.UPLOAD_DATE_THIS_YEAR);
        int duration = userOptions & (SearchOptions.DURATION_UNDER_4
                | SearchOptions.DURATION_BETWEEN_4_20
                | SearchOptions.DURATION_OVER_20);
        if (date != 0) {
            out.add(Constraint.TIME_WINDOW);
        }
        if (duration != 0) {
            out.add(Constraint.DURATION);
        }
        if ((userOptions & SearchOptions.FEATURE_4K) != 0) {
            out.add(Constraint.FEATURE_4K);
        }
        if ((userOptions & SearchOptions.FEATURE_LIVE) != 0) {
            out.add(Constraint.LIVE);
        }
        if ((userOptions & SearchOptions.FEATURE_HDR) != 0) {
            out.add(Constraint.HDR);
        }
        return out;
    }

    /**
     * v34.13: derive active constraints from the flat 6-dimension panel state.
     * Order: creator gate, time, duration, form, features.
     */
    public static List<Constraint> activeConstraintsFromPanel(int subscriberTier, int date,
                                                              int duration, int type, int feature) {
        List<Constraint> out = new ArrayList<>();
        if (subscriberTier != SearchFilterState.SUB_ANY) {
            out.add(Constraint.SUBSCRIBERS);
        }
        if (date != SearchFilterState.DATE_ANY) {
            out.add(Constraint.TIME_WINDOW);
        }
        if (duration != SearchFilterState.DUR_ANY) {
            out.add(Constraint.DURATION);
        }
        if (type == SearchFilterState.TYPE_LONG_VIDEO) {
            out.add(Constraint.LONG_VIDEO);
        } else if (type == SearchFilterState.TYPE_SHORT_VIDEO) {
            out.add(Constraint.SHORT_VIDEO);
        }
        if (feature == SearchFilterState.FEAT_4K) {
            out.add(Constraint.FEATURE_4K);
        } else if (feature == SearchFilterState.FEAT_LIVE) {
            out.add(Constraint.LIVE);
        } else if (feature == SearchFilterState.FEAT_HDR) {
            out.add(Constraint.HDR);
        }
        return out;
    }

    /** How many raw candidates were removed by the exact hard contract. */
    public static int droppedCount(int rawCount, int resultCount) {
        return Math.max(0, rawCount - resultCount);
    }

    /**
     * One-line summary shown after a successful calibrated search, e.g.
     * "4 queries · 162ms · 35 -> 18 · Standard · Balanced · this week, 4K".
     */
    public static String oneLine(String conditionsLabel, int rawCount, int resultCount,
                                 String strengthLabel, String profileLabel,
                                 long elapsedMs, List<String> constraintLabels,
                                 String joiner) {
        List<String> parts = new ArrayList<>();
        parts.add(conditionsLabel + joiner + elapsedMs + "ms");
        parts.add(rawCount + " -> " + resultCount);
        parts.add(strengthLabel);
        parts.add(profileLabel);
        if (constraintLabels != null && !constraintLabels.isEmpty()) {
            parts.add(join(constraintLabels, ", "));
        }
        return join(parts, joiner);
    }

    /**
     * Honest empty-state explanation: no candidate provably matched the explicit
     * constraints, and no tier or fallback was allowed to reintroduce relaxed items.
     */
    public static String emptyLine(String noExactMatchLabel, int rawCount,
                                   List<String> constraintLabels, String joiner) {
        List<String> parts = new ArrayList<>();
        parts.add(noExactMatchLabel);
        parts.add(rawCount + " -> 0");
        if (constraintLabels != null && !constraintLabels.isEmpty()) {
            parts.add(join(constraintLabels, ", "));
        }
        return join(parts, joiner);
    }

    /**
     * Human-friendly one-line summary: no engine internals (no query count, no ms,
     * no strength / rank profile jargon). Only the result count and the active
     * constraints the user actually chose, e.g. "18 results · this week, 4K".
     * {@code foundFormat} must contain one {@code %d} placeholder.
     */
    public static String briefLine(int resultCount, String foundFormat,
                                   List<String> constraintLabels, String joiner) {
        List<String> parts = new ArrayList<>();
        parts.add(String.format(foundFormat, resultCount));
        if (constraintLabels != null && !constraintLabels.isEmpty()) {
            parts.add(join(constraintLabels, ", "));
        }
        return join(parts, joiner);
    }

    /**
     * Human-friendly empty-state: says plainly that the user's filters excluded
     * everything, without exposing raw -> 0 counts or engine internals.
     */
    public static String briefEmptyLine(String noExactMatchLabel,
                                        List<String> constraintLabels, String joiner) {
        List<String> parts = new ArrayList<>();
        parts.add(noExactMatchLabel);
        if (constraintLabels != null && !constraintLabels.isEmpty()) {
            parts.add(join(constraintLabels, ", "));
        }
        return join(parts, joiner);
    }

    private static String join(List<String> parts, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                sb.append(sep);
            }
            sb.append(parts.get(i));
        }
        return sb.toString();
    }
}
