package com.liskovsoft.smartyoutubetv2.tv.ui.search.filter;

/**
 * One chip of the Freshtube v34.18 two-row visual search filter panel.
 *
 * <p>Row 0 (always visible): one {@link #isDimension} capsule per dimension,
 * showing "维度名:当前值" (e.g. "频道订阅数:不限", "时间:今年"). Tapping a
 * dimension capsule opens Row 1 with that dimension's option chips.</p>
 *
 * <p>Row 1 (on demand): flat option chips for the active dimension; the chip
 * matching the current selection is {@link #selected}. Choosing an option
 * immediately re-runs the search and closes the dropdown.</p>
 *
 * <p>A trailing {@link #isReset} capsule resets all dimensions to default.</p>
 */
public class FilterOption {
    public final int dimension; // SearchFilterState.DIM_* (or -1 for reset)
    public final int code;      // SearchFilterState.*_* (or -1 for dimension/reset capsules)
    public final String label;
    public final boolean selected;    // option: current value; dimension: currently expanded
    public final boolean isDimension; // row-0 capsule that opens a dropdown
    public final boolean isReset;     // trailing "↺ 重置" capsule

    public FilterOption(int dimension, int code, String label, boolean selected) {
        this(dimension, code, label, selected, false, false);
    }

    private FilterOption(int dimension, int code, String label, boolean selected,
                         boolean isDimension, boolean isReset) {
        this.dimension = dimension;
        this.code = code;
        this.label = label;
        this.selected = selected;
        this.isDimension = isDimension;
        this.isReset = isReset;
    }

    /** v34.18: row-0 dimension capsule ("维度名:当前值"), tap opens its option row. */
    public static FilterOption dimension(int dimension, String label, boolean expanded) {
        return new FilterOption(dimension, -1, label, expanded, true, false);
    }

    /** v34.18: inline "↺ 重置" capsule. */
    public static FilterOption reset(String label) {
        return new FilterOption(-1, -1, label, false, false, true);
    }
}
