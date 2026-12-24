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
 * Freshtube v34.13: the flat, always-visible 6-dimension filter panel placed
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
        mChipPresenter = new FilterOptionPresenter();
    }

    public ListRowPresenter getRowPresenter() {
        return mRowPresenter;
    }

    public FilterOptionPresenter getChipPresenter() {
        return mChipPresenter;
    }

    /** Build all 6 dimension rows reflecting the current persisted selection. */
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
        rows.add(buildRow(SearchFilterState.DIM_SORT,
                getString(R.string.filter_dim_sort),
                new int[]{SearchFilterState.SORT_RELEVANCE, SearchFilterState.SORT_DATE,
                        SearchFilterState.SORT_VIEWS, SearchFilterState.SORT_RATING},
                new int[]{R.string.filter_sort_relevance, R.string.filter_sort_date,
                        R.string.filter_sort_views, R.string.filter_sort_rating},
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
        // the row, keeping the 6 rows compact on a 10-foot screen.
        return new ListRow(adapter);
    }

    /**
     * v34.15: the single collapsed summary row shown under the search bar once
     * focus enters the result list. Contains one summary capsule (tapping it
     * expands the 6 rows) plus a light "reset all" button.
     */
    public ListRow buildSummaryRow() {
        if (mSummaryAdapter == null) {
            mSummaryAdapter = new ArrayObjectAdapter(mChipPresenter);
            mSummaryAdapter.add(FilterOption.summary(""));
            mSummaryAdapter.add(FilterOption.reset(getString(R.string.filter_summary_reset)));
        }
        updateSummaryCapsule();
        return new ListRow(mSummaryAdapter);
    }

    /** Refresh the summary capsule text in place (preserves focus). */
    public void updateSummaryCapsule() {
        if (mSummaryAdapter == null || mSummaryAdapter.size() < 1) {
            return;
        }
        String text = summaryText();
        Object first = mSummaryAdapter.get(0);
        if (first instanceof FilterOption && !((FilterOption) first).label.equals(text)) {
            mSummaryAdapter.replace(0, FilterOption.summary(text));
        }
    }

    /**
     * Human-readable summary of only the non-default selections, e.g.
     * "筛选: 10万+ · 今天 · 4-20分钟 · HDR"; all defaults -> "筛选: 不限".
     */
    public String summaryText() {
        SearchData data = SearchData.instance(mContext);
        List<String> parts = new ArrayList<>();
        switch (data.getFilterSubscriberTier()) {
            case SearchFilterState.SUB_10K:
                parts.add(getString(R.string.filter_sub_10k));
                break;
            case SearchFilterState.SUB_100K:
                parts.add(getString(R.string.filter_sub_100k));
                break;
            default:
                break;
        }
        switch (data.getFilterDate()) {
            case SearchFilterState.DATE_HOUR:
                parts.add(getString(R.string.filter_date_hour));
                break;
            case SearchFilterState.DATE_TODAY:
                parts.add(getString(R.string.filter_date_today));
                break;
            case SearchFilterState.DATE_WEEK:
                parts.add(getString(R.string.filter_date_week));
                break;
            case SearchFilterState.DATE_MONTH:
                parts.add(getString(R.string.filter_date_month));
                break;
            case SearchFilterState.DATE_YEAR:
                parts.add(getString(R.string.filter_date_year));
                break;
            default:
                break;
        }
        switch (data.getFilterDuration()) {
            case SearchFilterState.DUR_UNDER_4:
                parts.add(getString(R.string.filter_dur_under_4));
                break;
            case SearchFilterState.DUR_4_20:
                parts.add(getString(R.string.filter_dur_4_20));
                break;
            case SearchFilterState.DUR_OVER_20:
                parts.add(getString(R.string.filter_dur_over_20));
                break;
            default:
                break;
        }
        switch (data.getFilterType()) {
            case SearchFilterState.TYPE_LONG_VIDEO:
                parts.add(getString(R.string.filter_type_long_video));
                break;
            case SearchFilterState.TYPE_SHORT_VIDEO:
                parts.add(getString(R.string.filter_type_short_video));
                break;
            case SearchFilterState.TYPE_CHANNEL:
                parts.add(getString(R.string.filter_type_channel));
                break;
            case SearchFilterState.TYPE_PLAYLIST:
                parts.add(getString(R.string.filter_type_playlist));
                break;
            case SearchFilterState.TYPE_MOVIE:
                parts.add(getString(R.string.filter_type_movie));
                break;
            default:
                break;
        }
        switch (data.getFilterFeature()) {
            case SearchFilterState.FEAT_LIVE:
                parts.add(getString(R.string.filter_feat_live));
                break;
            case SearchFilterState.FEAT_4K:
                parts.add(getString(R.string.filter_feat_4k));
                break;
            case SearchFilterState.FEAT_HDR:
                parts.add(getString(R.string.filter_feat_hdr));
                break;
            default:
                break;
        }
        if (parts.isEmpty()) {
            return getString(R.string.filter_summary_any);
        }
        StringBuilder sb = new StringBuilder(getString(R.string.filter_summary_prefix));
        for (int i = 0; i < parts.size(); i++) {
            sb.append(i == 0 ? " " : " · ").append(parts.get(i));
        }
        return sb.toString();
    }

    /** v34.15: reset all 6 dimensions back to default ("不限制"). */
    public void resetAll() {
        SearchData data = SearchData.instance(mContext);
        data.setFilterSubscriberTier(SearchFilterState.SUB_ANY);
        data.setFilterDate(SearchFilterState.DATE_ANY);
        data.setFilterDuration(SearchFilterState.DUR_ANY);
        data.setFilterType(SearchFilterState.TYPE_ANY);
        data.setFilterFeature(SearchFilterState.FEAT_ANY);
        data.setFilterSort(SearchFilterState.SORT_RELEVANCE);
        for (int dim = 0; dim < mRowAdapters.length; dim++) {
            updateSelection(dim, 0);
        }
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
