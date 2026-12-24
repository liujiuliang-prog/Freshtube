package com.liskovsoft.smartyoutubetv2.tv.ui.search.filter;

/**
 * One chip in the flat 6-dimension visual search filter panel.
 * A label item ({@link #isLabel}) is the non-focusable dimension name shown
 * at the start of each row; all other items are selectable option values.
 */
public class FilterOption {
    public final int dimension; // SearchFilterState.DIM_*
    public final int code;      // SearchFilterState.*_*
    public final String label;
    public final boolean selected;
    public final boolean isLabel;

    public FilterOption(String label) {
        this.dimension = -1;
        this.code = -1;
        this.label = label;
        this.selected = false;
        this.isLabel = true;
    }

    public FilterOption(int dimension, int code, String label, boolean selected) {
        this.dimension = dimension;
        this.code = code;
        this.label = label;
        this.selected = selected;
        this.isLabel = false;
    }
}
