package com.liskovsoft.smartyoutubetv2.tv.ui.search.filter;

import android.content.Context;
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.FocusHighlight;
import androidx.leanback.widget.ListRow;
import androidx.leanback.widget.ListRowPresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.SearchFilterState;
import com.liskovsoft.smartyoutubetv2.common.prefs.SearchData;
import com.liskovsoft.smartyoutubetv2.tv.R;

/**
 * Freshtube v34.18: two-row visual search filter panel directly under the search bar.
 *
 * <p>Row 0 (always visible): all 7 dimension capsules on ONE horizontal line,
 * each showing its current value ("频道订阅数:不限", "时间:今年", ...), plus a
 * trailing "↺ 重置" capsule. Tapping a dimension capsule opens Row 1.</p>
 *
 * <p>Row 1 (on demand): the flat option chips of the active dimension; choosing
 * one immediately re-runs the search and closes the dropdown. D-pad only:
 * down from search bar -> row 0 (left/right across dimensions), OK -> row 1
 * (left/right across options), OK -> apply & close, Back -> close.</p>
 */
public class SearchFilterPanel {
    private final Context mContext;
    private final ListRowPresenter mRowPresenter;
    private final FilterOptionPresenter mChipPresenter;
    private ArrayObjectAdapter mDimensionAdapter;
    private ArrayObjectAdapter mOptionsAdapter;
    private int mOptionsDimension = -1;

    public SearchFilterPanel(Context context) {
        mContext = context;
        mRowPresenter = new ListRowPresenter(FocusHighlight.ZOOM_FACTOR_NONE);
        mRowPresenter.setSelectEffectEnabled(false);
        float density = context.getResources().getDisplayMetrics().density;
        // v34.19: tight row height to match compact chips (was 60dp); eliminates the
        // large gap between the dimension row and the on-demand option row.
        mRowPresenter.setRowHeight((int) (48 * density));
        mChipPresenter = new FilterOptionPresenter();
    }

    public ListRowPresenter getRowPresenter() {
        return mRowPresenter;
    }

    public FilterOptionPresenter getChipPresenter() {
        return mChipPresenter;
    }

    /** The 7 dimension definitions in stable display order. */
    private static final int[] DIM_KEYS = {
            SearchFilterState.DIM_SUBSCRIBERS,
            SearchFilterState.DIM_DATE,
            SearchFilterState.DIM_DURATION,
            SearchFilterState.DIM_TYPE,
            SearchFilterState.DIM_FEATURE,
            SearchFilterState.DIM_RELEVANCE,
            SearchFilterState.DIM_SORT
    };
    private static final int[] DIM_NAME_RES = {
            R.string.filter_dim_subscribers,
            R.string.filter_dim_date,
            R.string.filter_dim_duration,
            R.string.filter_dim_type,
            R.string.filter_dim_feature,
            R.string.filter_dim_relevance,
            R.string.filter_dim_sort
    };

    /** Row 0: 7 dimension capsules on one line + reset capsule. */
    public ListRow buildDimensionRow() {
        mDimensionAdapter = new ArrayObjectAdapter(mChipPresenter);
        for (int i = 0; i < DIM_KEYS.length; i++) {
            mDimensionAdapter.add(FilterOption.dimension(DIM_KEYS[i], dimensionCaption(i), false));
        }
        mDimensionAdapter.add(FilterOption.reset(getString(R.string.filter_summary_reset)));
        return new ListRow(mDimensionAdapter);
    }

    /** Row 1: option chips for one dimension, current value highlighted. */
    public ListRow buildOptionsRow(int dimension) {
        int[] codes = optionCodes(dimension);
        int[] labelRes = optionLabels(dimension);
        int selected = currentCode(dimension);
        mOptionsAdapter = new ArrayObjectAdapter(mChipPresenter);
        mOptionsDimension = dimension;
        for (int i = 0; i < codes.length; i++) {
            mOptionsAdapter.add(new FilterOption(dimension, codes[i], getString(labelRes[i]), codes[i] == selected));
        }
        return new ListRow(mOptionsAdapter);
    }

    /** Index of the currently selected option within the given dimension (for focus landing). */
    public int optionIndex(int dimension, int code) {
        int[] codes = optionCodes(dimension);
        for (int i = 0; i < codes.length; i++) {
            if (codes[i] == code) {
                return i;
            }
        }
        return 0;
    }

    /** Position of a dimension capsule in row 0 (for focus return after closing dropdown). */
    public int dimensionIndex(int dimension) {
        for (int i = 0; i < DIM_KEYS.length; i++) {
            if (DIM_KEYS[i] == dimension) {
                return i;
            }
        }
        return 0;
    }

    /** Refresh row-0 caption of one dimension in place (preserves focus). */
    public void updateDimensionCapsule(int dimension) {
        if (mDimensionAdapter == null) {
            return;
        }
        int idx = dimensionIndex(dimension);
        boolean expanded = mOptionsDimension == dimension;
        mDimensionAdapter.replace(idx, FilterOption.dimension(dimension, dimensionCaption(idx), expanded));
    }

    /** Highlight (or clear) the currently expanded dimension capsule in place. */
    public void updateExpandedDimension(int dimension) {
        if (mDimensionAdapter == null) {
            return;
        }
        for (int i = 0; i < DIM_KEYS.length; i++) {
            boolean expanded = DIM_KEYS[i] == dimension;
            Object old = mDimensionAdapter.get(i);
            if (old instanceof FilterOption) {
                FilterOption opt = (FilterOption) old;
                if (opt.selected != expanded) {
                    mDimensionAdapter.replace(i, FilterOption.dimension(DIM_KEYS[i], dimensionCaption(i), expanded));
                }
            }
        }
        if (dimension < 0) {
            mOptionsDimension = -1;
        }
    }

    /** Reset every dimension to its default and refresh the visible rows. */
    public void resetAll() {
        SearchData data = SearchData.instance(mContext);
        data.setFilterSubscriberTier(SearchFilterState.SUB_ANY);
        data.setFilterDate(SearchFilterState.DATE_ANY);
        data.setFilterDuration(SearchFilterState.DUR_ANY);
        data.setFilterType(SearchFilterState.TYPE_ANY);
        data.setFilterFeature(SearchFilterState.FEAT_ANY);
        data.setFilterRelevance(SearchFilterState.REL_MEDIUM);
        data.setFilterSort(SearchFilterState.SORT_COMPOSITE);
        for (int i = 0; i < DIM_KEYS.length; i++) {
            updateDimensionCapsule(DIM_KEYS[i]);
        }
        if (mOptionsAdapter != null && mOptionsDimension >= 0) {
            int selected = currentCode(mOptionsDimension);
            for (int i = 0; i < mOptionsAdapter.size(); i++) {
                Object o = mOptionsAdapter.get(i);
                if (o instanceof FilterOption) {
                    FilterOption opt = (FilterOption) o;
                    boolean sel = opt.code == selected;
                    if (opt.selected != sel) {
                        mOptionsAdapter.replace(i,
                                new FilterOption(opt.dimension, opt.code, opt.label, sel));
                    }
                }
            }
        }
    }

    /** "频道订阅数:不限" — dimension name plus its current value. */
    private String dimensionCaption(int index) {
        return getString(DIM_NAME_RES[index]) + ":" + currentValueLabel(DIM_KEYS[index]);
    }

    private int[] optionCodes(int dimension) {
        switch (dimension) {
            case SearchFilterState.DIM_SUBSCRIBERS:
                return new int[]{SearchFilterState.SUB_ANY, SearchFilterState.SUB_10K, SearchFilterState.SUB_100K};
            case SearchFilterState.DIM_DATE:
                return new int[]{SearchFilterState.DATE_ANY, SearchFilterState.DATE_HOUR, SearchFilterState.DATE_TODAY,
                        SearchFilterState.DATE_WEEK, SearchFilterState.DATE_MONTH, SearchFilterState.DATE_YEAR};
            case SearchFilterState.DIM_DURATION:
                return new int[]{SearchFilterState.DUR_ANY, SearchFilterState.DUR_UNDER_4, SearchFilterState.DUR_4_20,
                        SearchFilterState.DUR_OVER_20};
            case SearchFilterState.DIM_TYPE:
                return new int[]{SearchFilterState.TYPE_ANY, SearchFilterState.TYPE_LONG_VIDEO,
                        SearchFilterState.TYPE_SHORT_VIDEO, SearchFilterState.TYPE_CHANNEL,
                        SearchFilterState.TYPE_PLAYLIST, SearchFilterState.TYPE_MOVIE};
            case SearchFilterState.DIM_FEATURE:
                return new int[]{SearchFilterState.FEAT_ANY, SearchFilterState.FEAT_LIVE,
                        SearchFilterState.FEAT_4K, SearchFilterState.FEAT_HDR};
            case SearchFilterState.DIM_RELEVANCE:
                return new int[]{SearchFilterState.REL_STRICT, SearchFilterState.REL_MEDIUM, SearchFilterState.REL_LOOSE};
            case SearchFilterState.DIM_SORT:
                return new int[]{SearchFilterState.SORT_COMPOSITE, SearchFilterState.SORT_DATE,
                        SearchFilterState.SORT_VIEWS, SearchFilterState.SORT_RATING,
                        SearchFilterState.SORT_SUBSCRIBERS};
            default:
                return new int[0];
        }
    }

    private int[] optionLabels(int dimension) {
        switch (dimension) {
            case SearchFilterState.DIM_SUBSCRIBERS:
                return new int[]{R.string.filter_sub_any, R.string.filter_sub_10k, R.string.filter_sub_100k};
            case SearchFilterState.DIM_DATE:
                return new int[]{R.string.filter_date_any, R.string.filter_date_hour, R.string.filter_date_today,
                        R.string.filter_date_week, R.string.filter_date_month, R.string.filter_date_year};
            case SearchFilterState.DIM_DURATION:
                return new int[]{R.string.filter_dur_any, R.string.filter_dur_under_4, R.string.filter_dur_4_20,
                        R.string.filter_dur_over_20};
            case SearchFilterState.DIM_TYPE:
                return new int[]{R.string.filter_type_any, R.string.filter_type_long_video,
                        R.string.filter_type_short_video, R.string.filter_type_channel,
                        R.string.filter_type_playlist, R.string.filter_type_movie};
            case SearchFilterState.DIM_FEATURE:
                return new int[]{R.string.filter_feat_any, R.string.filter_feat_live,
                        R.string.filter_feat_4k, R.string.filter_feat_hdr};
            case SearchFilterState.DIM_RELEVANCE:
                return new int[]{R.string.filter_rel_strict, R.string.filter_rel_medium, R.string.filter_rel_loose};
            case SearchFilterState.DIM_SORT:
                return new int[]{R.string.filter_sort_composite, R.string.filter_sort_date,
                        R.string.filter_sort_views, R.string.filter_sort_rating,
                        R.string.filter_sort_subscribers};
            default:
                return new int[0];
        }
    }

    private int currentCode(int dimension) {
        SearchData data = SearchData.instance(mContext);
        switch (dimension) {
            case SearchFilterState.DIM_SUBSCRIBERS:
                return data.getFilterSubscriberTier();
            case SearchFilterState.DIM_DATE:
                return data.getFilterDate();
            case SearchFilterState.DIM_DURATION:
                return data.getFilterDuration();
            case SearchFilterState.DIM_TYPE:
                return data.getFilterType();
            case SearchFilterState.DIM_FEATURE:
                return data.getFilterFeature();
            case SearchFilterState.DIM_RELEVANCE:
                return data.getFilterRelevance();
            case SearchFilterState.DIM_SORT:
                return data.getFilterSort();
            default:
                return -1;
        }
    }

    private String currentValueLabel(int dimension) {
        int code = currentCode(dimension);
        int[] codes = optionCodes(dimension);
        int[] labelRes = optionLabels(dimension);
        for (int i = 0; i < codes.length; i++) {
            if (codes[i] == code) {
                return getString(labelRes[i]);
            }
        }
        return getString(labelRes[0]);
    }

    private String getString(int resId) {
        return mContext.getString(resId);
    }
}
