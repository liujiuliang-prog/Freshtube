package com.liskovsoft.smartyoutubetv2.tv.ui.search.filter;

/**
 * One chip in the flat 6-dimension visual search filter panel.
 * A label item ({@link #isLabel}) is the non-focusable dimension name shown
 * at the start of each row; all other items are selectable option values.
 *
 * <p>v34.15 adds two summary-bar chip kinds: {@link #isSummary} (the collapsed
 * "筛选: ..." capsule that expands the panel) and {@link #isReset} (the
 * "↺ 重置全部" light button).</p>
 */
public class FilterOption {
    public final int dimension; // SearchFilterState.DIM_*
    public final int code;      // SearchFilterState.*_*
    public final String label;
    public final boolean selected;
    public final boolean isLabel;
    public final boolean isSummary;
    public final boolean isReset;

    public FilterOption(String label) {
        this.dimension = -1;
        this.code = -1;
        this.label = label;
        this.selected = false;
        this.isLabel = true;
        this.isSummary = false;
        this.isReset = false;
    }

    public FilterOption(int dimension, int code, String label, boolean selected) {
        this(dimension, code, label, selected, false, false);
    }

    private FilterOption(int dimension, int code, String label, boolean selected,
                         boolean isSummary, boolean isReset) {
        this.dimension = dimension;
        this.code = code;
        this.label = label;
        this.selected = selected;
        this.isLabel = false;
        this.isSummary = isSummary;
        this.isReset = isReset;
    }

    /** v34.15: the collapsed summary capsule ("筛选: 10万+ · 今天 ..."). */
    public static FilterOption summary(String label) {
        return new FilterOption(-1, -1, label, true, true, false);
    }

    /** v34.15: the inline "reset all" light button. */
    public static FilterOption reset(String label) {
        return new FilterOption(-1, -1, label, false, false, true);
    }
}
