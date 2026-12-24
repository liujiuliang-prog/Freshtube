package com.liskovsoft.smartyoutubetv2.tv.ui.search.filter;

import android.content.Context;
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.FocusHighlight;
import androidx.leanback.widget.ListRow;
import androidx.leanback.widget.ListRowPresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.SearchFilterState;
import com.liskovsoft.smartyoutubetv2.common.prefs.SearchData;
import com.liskovsoft.smartyoutubetv2.tv.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Freshtube v34.17: the flat, always-visible 7-dimension filter panel placed
 * directly under the search bar.
 *
 * <p>Each dimension is ONE horizontal row, no nesting: a bold non-focusable
 * dimension label followed by its flat option chips. Selected chip is visibly
 * highlighted. D-pad: down from search bar -> row 0, left/right switch option,
 * OK selects and immediately re-runs the search, down moves to the next
 * dimension, then to search history, then to results.</p>
 *
 * <p>Selection updates are applied in place via {@link ArrayObjectAdapter#replace}
 * so the focused view is never destroyed and focus never jumps.</p>
 */
public class SearchFilterPanel {
    private final Context mContext;
    private final ListRowPresenter mRowPresenter;
    private final FilterOptionPresenter mChipPresenter;
    private final ArrayObjectAdapter[] mRowAdapters = new ArrayObjectAdapter[SearchFilterState.DIM_COUNT];
    private ArrayObjectAdapter mSummaryAdapter;

    public SearchFilterPanel(Context context) {
        mContext = context;
        mRowPresenter = new ListRowPresenter(FocusHighlight.ZOOM_FACTOR_NONE);
        mRowPresenter.setSelectEffectEnabled(false);
        // v34.17: compact row height (chips are 48dp) so 7 rows stay tight on a 10-foot screen.
        // Without this, Leanback's default lb_list_row_height=224dp leaves huge vertical gaps.
        float density = context.getResources().getDisplayMetrics().density;
        mRowPresenter.setRowHeight((int) (60 * density));
        mChipPresenter = new FilterOptionPresenter();
    }

    public ListRowPresenter getRowPresenter() {
        return mRowPresenter;
    }

    public FilterOptionPresenter getChipPresenter() {
        return mChipPresenter;
    }

    /** Build all 7 dimension rows reflecting the current persisted selection. */
    public List<ListRow> buildRows() {
        SearchData data = SearchData.instance(mContext);
        List<ListRow> rows = new ArrayList<>();
        rows.add(buildRow(SearchFilterState.DIM_SUBSCRIBERS,
                getString(R.string.filter_dim_subscribers),
                new int[]{SearchFilterState.SUB_ANY, SearchFilterState.SUB_10K, SearchFilterState.SUB_100K},
                new int[]{R.string.filter_sub_any, R.string.filter_sub_10k, R.string.filter_sub_100k},
                data.getFilterSubscriberTier()));
        rows.add(buildRow(SearchFilterState.DIM_DATE,
                getString(R.string.filter_dim_date),
                new int[]{SearchFilterState.DATE_ANY, SearchFilterState.DATE_HOUR, SearchFilterState.DATE_TODAY,
                        SearchFilterState.DATE_WEEK, SearchFilterState.DATE_MONTH, SearchFilterState.DATE_YEAR},
                new int[]{R.string.filter_date_any, R.string.filter_date_hour, R.string.filter_date_today,
                        R.string.filter_date_week, R.string.filter_date_month, R.string.filter_date_year},
                data.getFilterDate()));
        rows.add(buildRow(SearchFilterState.DIM_DURATION,
                getString(R.string.filter_dim_duration),
                new int[]{SearchFilterState.DUR_ANY, SearchFilterState.DUR_UNDER_4, SearchFilterState.DUR_4_20,
                        SearchFilterState.DUR_OVER_20},
                new int[]{R.string.filter_dur_any, R.string.filter_dur_under_4, R.string.filter_dur_4_20,
                        R.string.filter_dur_over_20},
                data.getFilterDuration()));
        rows.add(buildRow(SearchFilterState.DIM_TYPE,
                getString(R.string.filter_dim_type),
                new int[]{SearchFilterState.TYPE_ANY, SearchFilterState.TYPE_LONG_VIDEO,
                        SearchFilterState.TYPE_SHORT_VIDEO, SearchFilterState.TYPE_CHANNEL,
                        SearchFilterState.TYPE_PLAYLIST, SearchFilterState.TYPE_MOVIE},
                new int[]{R.string.filter_type_any, R.string.filter_type_long_video,
                        R.string.filter_type_short_video, R.string.filter_type_channel,
                        R.string.filter_type_playlist, R.string.filter_type_movie},
                data.getFilterType()));
        rows.add(buildRow(SearchFilterState.DIM_FEATURE,
                getString(R.string.filter_dim_feature),
                new int[]{SearchFilterState.FEAT_ANY, SearchFilterState.FEAT_LIVE,
                        SearchFilterState.FEAT_4K, SearchFilterState.FEAT_HDR},
                new int[]{R.string.filter_feat_any, R.string.filter_feat_live,
                        R.string.filter_feat_4k, R.string.filter_feat_hdr},
                data.getFilterFeature()));
        // v34.17: relevance is its own gate dimension (strict / medium / loose), never a sort key.
        rows.add(buildRow(SearchFilterState.DIM_RELEVANCE,
                getString(R.string.filter_dim_relevance),
                new int[]{SearchFilterState.REL_STRICT, SearchFilterState.REL_MEDIUM, SearchFilterState.REL_LOOSE},
                new int[]{R.string.filter_rel_strict, R.string.filter_rel_medium, R.string.filter_rel_loose},
                data.getFilterRelevance()));
        // v34.17: 5 objective sort modes (no "relevance" sort, composite is default).
        rows.add(buildRow(SearchFilterState.DIM_SORT,
                getString(R.string.filter_dim_sort),
                new int[]{SearchFilterState.SORT_COMPOSITE, SearchFilterState.SORT_DATE,
                        SearchFilterState.SORT_VIEWS, SearchFilterState.SORT_RATING,
                        SearchFilterState.SORT_SUBSCRIBERS},
                new int[]{R.string.filter_sort_composite, R.string.filter_sort_date,
                        R.string.filter_sort_views, R.string.filter_sort_rating,
                        R.string.filter_sort_subscribers},
                data.getFilterSort()));
        return rows;
    }

    private ListRow buildRow(int dimension, String dimensionLabel, int[] codes, int[] labelRes, int selected) {
        ArrayObjectAdapter adapter = new ArrayObjectAdapter(mChipPresenter);
        adapter.add(new FilterOption(dimensionLabel));
        for (int i = 0; i < codes.length; i++) {
            adapter.add(new FilterOption(dimension, codes[i], getString(labelRes[i]), codes[i] == selected));
        }
        if (dimension >= 0 && dimension < mRowAdapters.length) {
            mRowAdapters[dimension] = adapter;
        }
        // No HeaderItem: the dimension label is the first (non-focusable) chip in
        // the row, keeping the 7 rows compact on a 10-foot screen.
        return new ListRow(adapter);
    }

    /**
     * v34.17: collapsed single summary row showing EACH dimension's selected value
     * as its own labeled chip ("订阅:10万+", "时间:今天", ...), all 7 dimensions
     * included (even "不限"). Tapping any chip expands the 7 rows; the trailing
     * light "↺ 重置全部" button resets all dimensions.
     */
    public ListRow buildSummaryRow() {
        if (mSummaryAdapter == null) {
            mSummaryAdapter = new ArrayObjectAdapter(mChipPresenter);
            String[] values = summaryValues();
            for (int dim = 0; dim < SearchFilterState.DIM_COUNT; dim++) {
                mSummaryAdapter.add(FilterOption.summary(values[dim]));
            }
            mSummaryAdapter.add(FilterOption.reset(getString(R.string.filter_summary_reset)));
        }
        updateSummaryCapsule();
        return new ListRow(mSummaryAdapter);
    }

    /** Refresh all 7 summary chips in place (preserves focus). */
    public void updateSummaryCapsule() {
        if (mSummaryAdapter == null || mSummaryAdapter.size() < SearchFilterState.DIM_COUNT) {
            return;
        }
        String[] values = summaryValues();
        for (int dim = 0; dim < SearchFilterState.DIM_COUNT; dim++) {
            Object old = mSummaryAdapter.get(dim);
            if (old instanceof FilterOption && !((FilterOption) old).label.equals(values[dim])) {
                mSummaryAdapter.replace(dim, FilterOption.summary(values[dim]));
            }
        }
    }

    /** One labeled chip per dimension, e.g. "订阅:10万+", "时间:今天", "排序:综合". */
    public String[] summaryValues() {
        SearchData data = SearchData.instance(mContext);
        return new String[]{
                getString(R.string.filter_dim_subscribers) + ":" + labelForSubscriber(data.getFilterSubscriberTier()),
                getString(R.string.filter_dim_date) + ":" + labelForDate(data.getFilterDate()),
                getString(R.string.filter_dim_duration) + ":" + labelForDuration(data.getFilterDuration()),
                getString(R.string.filter_dim_type) + ":" + labelForType(data.getFilterType()),
                getString(R.string.filter_dim_feature) + ":" + labelForFeature(data.getFilterFeature()),
                getString(R.string.filter_dim_relevance) + ":" + labelForRelevance(data.getFilterRelevance()),
                getString(R.string.filter_dim_sort) + ":" + labelForSort(data.getFilterSort())
        };
    }

    private String labelForSubscriber(int code) {
        switch (code) {
            case SearchFilterState.SUB_10K:
                return getString(R.string.filter_sub_10k);
            case SearchFilterState.SUB_100K:
                return getString(R.string.filter_sub_100k);
            default:
                return getString(R.string.filter_sub_any);
        }
    }

    private String labelForDate(int code) {
        switch (code) {
            case SearchFilterState.DATE_HOUR:
                return getString(R.string.filter_date_hour);
            case SearchFilterState.DATE_TODAY:
                return getString(R.string.filter_date_today);
            case SearchFilterState.DATE_WEEK:
                return getString(R.string.filter_date_week);
            case SearchFilterState.DATE_MONTH:
                return getString(R.string.filter_date_month);
            case SearchFilterState.DATE_YEAR:
                return getString(R.string.filter_date_year);
            default:
                return getString(R.string.filter_date_any);
        }
    }

    private String labelForDuration(int code) {
        switch (code) {
            case SearchFilterState.DUR_UNDER_4:
                return getString(R.string.filter_dur_under_4);
            case SearchFilterState.DUR_4_20:
                return getString(R.string.filter_dur_4_20);
            case SearchFilterState.DUR_OVER_20:
                return getString(R.string.filter_dur_over_20);
            default:
                return getString(R.string.filter_dur_any);
        }
    }

    private String labelForType(int code) {
        switch (code) {
            case SearchFilterState.TYPE_LONG_VIDEO:
                return getString(R.string.filter_type_long_video);
            case SearchFilterState.TYPE_SHORT_VIDEO:
                return getString(R.string.filter_type_short_video);
            case SearchFilterState.TYPE_CHANNEL:
                return getString(R.string.filter_type_channel);
            case SearchFilterState.TYPE_PLAYLIST:
                return getString(R.string.filter_type_playlist);
            case SearchFilterState.TYPE_MOVIE:
                return getString(R.string.filter_type_movie);
            default:
                return getString(R.string.filter_type_any);
        }
    }

    private String labelForFeature(int code) {
        switch (code) {
            case SearchFilterState.FEAT_LIVE:
                return getString(R.string.filter_feat_live);
            case SearchFilterState.FEAT_4K:
                return getString(R.string.filter_feat_4k);
            case SearchFilterState.FEAT_HDR:
                return getString(R.string.filter_feat_hdr);
            default:
                return getString(R.string.filter_feat_any);
        }
    }

    private String labelForRelevance(int code) {
        switch (code) {
            case SearchFilterState.REL_STRICT:
                return getString(R.string.filter_rel_strict);
            case SearchFilterState.REL_LOOSE:
                return getString(R.string.filter_rel_loose);
            case SearchFilterState.REL_MEDIUM:
            default:
                return getString(R.string.filter_rel_medium);
        }
    }

    private String labelForSort(int code) {
        switch (code) {
            case SearchFilterState.SORT_DATE:
                return getString(R.string.filter_sort_date);
            case SearchFilterState.SORT_VIEWS:
                return getString(R.string.filter_sort_views);
            case SearchFilterState.SORT_RATING:
                return getString(R.string.filter_sort_rating);
            case SearchFilterState.SORT_SUBSCRIBERS:
                return getString(R.string.filter_sort_subscribers);
            case SearchFilterState.SORT_COMPOSITE:
            default:
                return getString(R.string.filter_sort_composite);
        }
    }

    /** v34.17: reset all 7 dimensions back to default. */
    public void resetAll() {
        SearchData data = SearchData.instance(mContext);
        data.setFilterSubscriberTier(SearchFilterState.SUB_ANY);
        data.setFilterDate(SearchFilterState.DATE_ANY);
        data.setFilterDuration(SearchFilterState.DUR_ANY);
        data.setFilterType(SearchFilterState.TYPE_ANY);
        data.setFilterFeature(SearchFilterState.FEAT_ANY);
        data.setFilterRelevance(SearchFilterState.REL_MEDIUM);
        data.setFilterSort(SearchFilterState.SORT_COMPOSITE);
        for (int dim = 0; dim < mRowAdapters.length; dim++) {
            updateSelection(dim, 0);
        }
        // Relevance default is MEDIUM (1), sort default is COMPOSITE (0).
        updateSelection(SearchFilterState.DIM_RELEVANCE, SearchFilterState.REL_MEDIUM);
        updateSummaryCapsule();
    }

    /** Update one dimension's selected chip in place, preserving focus. */
    public void updateSelection(int dimension, int selectedCode) {
        if (dimension < 0 || dimension >= mRowAdapters.length) {
            return;
        }
        ArrayObjectAdapter adapter = mRowAdapters[dimension];
        if (adapter == null) {
            return;
        }
        for (int i = 1; i < adapter.size(); i++) {
            Object o = adapter.get(i);
            if (o instanceof FilterOption) {
                FilterOption opt = (FilterOption) o;
                boolean selected = opt.code == selectedCode;
                if (opt.selected != selected) {
                    adapter.replace(i, new FilterOption(opt.dimension, opt.code, opt.label, selected));
                }
            }
        }
    }

    private String getString(int resId) {
        return mContext.getString(resId);
    }
}
