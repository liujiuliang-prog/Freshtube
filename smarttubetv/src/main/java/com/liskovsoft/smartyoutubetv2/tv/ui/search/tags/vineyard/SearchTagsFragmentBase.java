package com.liskovsoft.smartyoutubetv2.tv.ui.search.tags.vineyard;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;
import androidx.leanback.app.RowsSupportFragment;
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.HeaderItem;
import androidx.leanback.widget.ListRow;
import androidx.leanback.widget.ListRowPresenter;
import androidx.leanback.widget.ObjectAdapter;
import androidx.leanback.widget.Presenter;
import androidx.leanback.widget.PresenterSelector;
import androidx.leanback.widget.RowPresenter.ViewHolder;
import androidx.leanback.widget.SpeechRecognitionCallback;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.sharedutils.helpers.PermissionHelpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.models.search.SearchTagsProvider;
import com.liskovsoft.smartyoutubetv2.common.app.models.search.vineyard.Tag;
import com.liskovsoft.smartyoutubetv2.common.app.views.SearchView;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.SearchFilterState;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.common.prefs.SearchData;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.adapter.vineyard.PaginationAdapter;
import com.liskovsoft.smartyoutubetv2.tv.adapter.vineyard.TagAdapter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.CustomListRowPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.base.OnItemLongPressedListener;
import com.liskovsoft.smartyoutubetv2.tv.presenter.vineyard.TagPresenter;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.misc.ProgressBarManager;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.search.SearchSupportFragment;
import com.liskovsoft.smartyoutubetv2.tv.ui.search.filter.FilterOption;
import com.liskovsoft.smartyoutubetv2.tv.ui.search.filter.SearchFilterPanel;

import net.gotev.speech.GoogleVoiceTypingDisabledException;
import net.gotev.speech.Speech;
import net.gotev.speech.SpeechDelegate;
import net.gotev.speech.SpeechRecognitionNotAvailable;
import net.gotev.speech.SpeechUtil;

import java.util.ArrayList;
import java.util.List;

public abstract class SearchTagsFragmentBase extends SearchSupportFragment
        implements SearchSupportFragment.SearchResultProvider, SearchView {
    private static final String TAG = SearchTagsFragmentBase.class.getSimpleName();
    private static final int REQUEST_SPEECH = 0x00000010;

    private TagAdapter mSearchTagsAdapter;
    //private ObjectAdapter mItemResultsAdapter;
    private ArrayObjectAdapter mResultsAdapter; // contains filter panel rows, tags adapter and results adapter
    private ListRowPresenter mResultsPresenter;
    private TagPresenter mTagsPresenter;
    private SearchFilterPanel mFilterPanel;
    // v34.18: row 0 = 7 dimension capsules (always visible); row 1 = options of the
    // active dimension (-1 = dropdown closed). No expand/collapse of a 7-row panel anymore.
    private int mActiveDimension = -1;
    private boolean mDropdownTransition;
    private final Handler mDropdownHandler = new Handler(Looper.getMainLooper());

    private boolean mIsStopping;
    private SearchTagsProvider mSearchTagsProvider;
    private ProgressBarManager mProgressBarManager;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        mProgressBarManager = new ProgressBarManager();
        mResultsPresenter = new CustomListRowPresenter();
        mResultsPresenter.enableChildRoundedCorners(getMainUIData().isUiTweakEnabled(MainUIData.UI_TWEAK_ROUNDED_CORNERS));
        mFilterPanel = new SearchFilterPanel(getContext());
        // Freshtube v34.18: the 1-2 filter rows use a dedicated list-row presenter
        // (no row zoom so only chips zoom), while tags/result rows keep the original presenter.
        mResultsAdapter = new ArrayObjectAdapter(new PresenterSelector() {
            @Override
            public Presenter getPresenter(Object item) {
                if (item instanceof ListRow && ((ListRow) item).getAdapter() instanceof ArrayObjectAdapter) {
                    ObjectAdapter a = ((ListRow) item).getAdapter();
                    if (a.size() > 0 && a.get(0) instanceof FilterOption) {
                        return mFilterPanel.getRowPresenter();
                    }
                }
                return mResultsPresenter;
            }
        });
        mTagsPresenter = new TagPresenter();
        mSearchTagsAdapter = new TagAdapter(getContext(), mTagsPresenter, "");
        setSearchResultProvider(this);
        setupListenersAndPermissions();
        attachFilterPanelRows();
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View root = super.onCreateView(inflater, container, savedInstanceState);

        mProgressBarManager.setRootView((ViewGroup) root);

        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        mIsStopping = false;
    }

    @Override
    public void onStop() {
        super.onStop();
        mIsStopping = true;
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        switch (requestCode) {
            case REQUEST_SPEECH:
                switch (resultCode) {
                    case Activity.RESULT_OK:
                        setSearchQuery(data, true);
                        break;
                    case Activity.RESULT_CANCELED:
                        Log.i(TAG, "Recognizer canceled");
                        break;
                }
                break;
        }
    }

    @Override
    public ObjectAdapter getResultsAdapter() {
        return mResultsAdapter;
    }

    @Override
    public void showProgressBar(boolean show) {
        if (show) {
            mProgressBarManager.show();
        } else {
            mProgressBarManager.hide();
        }
    }

    /** Freshtube: one-line calibration transparency, non-intrusive (no focus change). */
    @Override
    public void showCalibrationSummary(String summary) {
        if (summary == null || summary.isEmpty() || getContext() == null) {
            return;
        }
        Toast.makeText(getContext(), summary, Toast.LENGTH_LONG).show();
    }

    protected abstract void onItemViewSelected(Object item);

    protected abstract void onItemViewClicked(Object item);

    @Override
    protected int getPinnedTopRowCount() {
        // v34.18: keep the search bar + 1-2 filter rows visible while using the filter area.
        return filterRowCount();
    }

    /** Number of leading rows occupied by the filter area (1 = dimension row, +1 when dropdown open). */
    private int filterRowCount() {
        return mActiveDimension >= 0 ? 2 : 1;
    }

    /** Freshtube v34.18: one always-visible row of 7 dimension capsules under the search bar. */
    private void attachFilterPanelRows() {
        if (mResultsAdapter == null) {
            return;
        }
        ListRow dimensionRow = mFilterPanel.buildDimensionRow();
        if (mResultsAdapter.size() > 0) {
            mResultsAdapter.replace(0, dimensionRow);
        } else {
            mResultsAdapter.add(dimensionRow);
        }
        mActiveDimension = -1;
    }

    /**
     * v34.18 two-row dropdown state machine:
     * - Row 0 holds all 7 dimension capsules ("频道订阅数:不限", "时间:今年", ...).
     * - Tapping a dimension capsule opens Row 1 with that dimension's option chips,
     *   and moves D-pad focus to the current option.
     * - Choosing an option updates the caption in place, re-runs the search, and
     *   closes Row 1, returning focus to row 0.
     * - Moving focus past the filter area closes Row 1 and shifts selection up by 1.
     * All adapter mutations are posted one frame later to avoid RecyclerView-in-layout
     * exceptions, guarded by {@link #mDropdownTransition} so callbacks cannot yank focus.
     */
    private void syncDropdownState(int position) {
        if (mResultsAdapter == null || mDropdownTransition || mActiveDimension < 0 || position < 0) {
            return;
        }
        if (position >= filterRowCount()) {
            final int focusedPos = position;
            mDropdownTransition = true;
            mDropdownHandler.post(() -> {
                try {
                    if (mActiveDimension >= 0 && mResultsAdapter.size() > 1) {
                        mResultsAdapter.removeItems(1, 1);
                        mFilterPanel.updateExpandedDimension(-1);
                        mActiveDimension = -1;
                        if (getRowsSupportFragment() != null) {
                            getRowsSupportFragment().setSelectedPosition(Math.max(0, focusedPos - 1));
                        }
                    }
                } finally {
                    mDropdownHandler.post(() -> mDropdownTransition = false);
                }
            });
        }
    }

    /** Tap a dimension capsule: open its option row (or close if already open). */
    protected void toggleFilterDropdown(int dimension) {
        if (mResultsAdapter == null || mDropdownTransition) {
            return;
        }
        if (mActiveDimension == dimension) {
            closeFilterDropdown(dimension);
            return;
        }
        final ListRow optionsRow = mFilterPanel.buildOptionsRow(dimension);
        final int optionIndex = mFilterPanel.optionIndex(dimension, currentCodeOf(dimension));
        mDropdownTransition = true;
        mDropdownHandler.post(() -> {
            try {
                if (mResultsAdapter.size() > 1) {
                    mResultsAdapter.replace(1, optionsRow);
                } else {
                    mResultsAdapter.add(1, optionsRow);
                }
                mActiveDimension = dimension;
                mFilterPanel.updateExpandedDimension(dimension);
                if (getRowsSupportFragment() != null) {
                    getRowsSupportFragment().setSelectedPosition(1);
                }
                // Wait one frame for the row ViewHolder to be laid out before landing
                // on the current option; otherwise focus defaults to the first chip.
                mDropdownHandler.post(() -> {
                    if (getRowsSupportFragment() == null) {
                        return;
                    }
                    androidx.leanback.widget.RowPresenter.ViewHolder vh =
                            getRowsSupportFragment().getRowViewHolder(1);
                    if (vh instanceof androidx.leanback.widget.ListRowPresenter.ViewHolder) {
                        androidx.leanback.widget.HorizontalGridView grid =
                                ((androidx.leanback.widget.ListRowPresenter.ViewHolder) vh).getGridView();
                        if (grid != null) {
                            grid.setSelectedPosition(optionIndex);
                        }
                    }
                });
            } finally {
                mDropdownHandler.post(() -> mDropdownTransition = false);
            }
        });
    }

    /** Close the dropdown and return focus to the dimension capsule that opened it. */
    protected void closeFilterDropdown(int dimension) {
        if (mResultsAdapter == null || mActiveDimension < 0 || mDropdownTransition) {
            return;
        }
        final int captionIndex = mFilterPanel.dimensionIndex(dimension);
        mDropdownTransition = true;
        mDropdownHandler.post(() -> {
            try {
                if (mResultsAdapter.size() > 1) {
                    mResultsAdapter.removeItems(1, 1);
                }
                mFilterPanel.updateExpandedDimension(-1);
                mActiveDimension = -1;
                if (getRowsSupportFragment() != null) {
                    getRowsSupportFragment().setSelectedPosition(0);
                }
                mDropdownHandler.post(() -> {
                    if (getRowsSupportFragment() == null) {
                        return;
                    }
                    androidx.leanback.widget.RowPresenter.ViewHolder vh =
                            getRowsSupportFragment().getRowViewHolder(0);
                    if (vh instanceof androidx.leanback.widget.ListRowPresenter.ViewHolder) {
                        androidx.leanback.widget.HorizontalGridView grid =
                                ((androidx.leanback.widget.ListRowPresenter.ViewHolder) vh).getGridView();
                        if (grid != null) {
                            grid.setSelectedPosition(captionIndex);
                        }
                    }
                });
            } finally {
                mDropdownHandler.post(() -> mDropdownTransition = false);
            }
        });
    }

    private int currentCodeOf(int dimension) {
        SearchData data = getSearchData();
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

    /** v34.18: "reset all" -> clear all 7 dimensions and refresh visible rows. */
    protected void resetFilterPanel() {
        if (mFilterPanel == null) {
            return;
        }
        mFilterPanel.resetAll();
    }

    protected boolean isDropdownTransition() {
        return mDropdownTransition;
    }

    /** Update one dimension's row-0 caption in place, preserving focus. */
    protected void updateFilterSelection(int dimension, int selectedCode) {
        if (mFilterPanel != null) {
            mFilterPanel.updateDimensionCapsule(dimension);
        }
    }

    /** Index right after the 6 filter rows, where search history belongs. */
    private int tagsRowIndex() {
        int count = 0;
        if (mResultsAdapter != null) {
            for (int i = 0; i < mResultsAdapter.size(); i++) {
                Object row = mResultsAdapter.get(i);
                if (row instanceof ListRow && ((ListRow) row).getAdapter() instanceof ArrayObjectAdapter) {
                    ObjectAdapter a = ((ListRow) row).getAdapter();
                    if (a.size() > 0 && a.get(0) instanceof FilterOption) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    protected void setSearchTagsProvider(SearchTagsProvider provider) {
        mSearchTagsProvider = provider;
    }

    protected void setSearchTagsLongPressListener(OnItemLongPressedListener listener) {
        mTagsPresenter.setOnItemViewLongPressedListener(listener);
    }

    public boolean isStopping() {
        return mIsStopping;
    }

    public boolean hasResults() {
        return mResultsAdapter.size() > 0;
    }

    @SuppressWarnings("deprecation")
    private void setupListenersAndPermissions() {
        setOnItemViewClickedListener((itemViewHolder, item, rowViewHolder, row) -> onItemViewClicked(item));
        setOnItemViewSelectedListener((itemViewHolder, item, rowViewHolder, row) -> {
            int position = getRowsSupportFragment() != null
                    ? getRowsSupportFragment().getSelectedPosition() : -1;
            syncDropdownState(position);
            onItemViewSelected(item);
        });

        // All needed permissions acquired inside SearchBar component.
        // See: androidx.leanback.widget.SearchBar.startRecognition()
        //if (SpeechRecognizer.isRecognitionAvailable(getContext())) {
        //    PermissionHelpers.verifyMicPermissions(getContext());
        //}

        // NOTE: External recognizer makes voice search behave unexpectedly (broken by Google app updates).
        // You should avoid using it till there be a solution.

        switch (getSearchData().getSpeechRecognizerType()) {
            case SearchData.SPEECH_RECOGNIZER_SYSTEM:
                // Don't uncomment. Sometimes system recognizer works on lower api
                // Do nothing unless we have old api.
                // Internal recognizer needs API >= 23. See: androidx.leanback.widget.SearchBar.startRecognition()
                //if (Build.VERSION.SDK_INT < 23) {
                //    setSpeechRecognitionCallback(mDefaultCallback);
                //}
                break;
            case SearchData.SPEECH_RECOGNIZER_INTENT:
                setSpeechRecognitionCallback(mDefaultCallback);
                break;
            case SearchData.SPEECH_RECOGNIZER_GOTEV:
                Speech.init(getContext());
                setSpeechRecognitionCallback(mGotevCallback);
                break;
        }
    }

    protected void stopSpeechService() {
        // Note: Other services don't need to be stopped

        if (getSearchData().getSpeechRecognizerType() != SearchData.SPEECH_RECOGNIZER_GOTEV) {
            return;
        }

        try {
            Speech.getInstance().stopListening();
        } catch (IllegalArgumentException | NoSuchMethodError e) { // Speech service not registered/Android 4 (no such method)
            e.printStackTrace();
        }
    }

    protected void loadSearchTags(String searchQuery) {
        searchTaggedPosts(searchQuery);
    }

    /**
     * v34.19: defer tag (suggestion/history) refresh one frame. onQueryTextChange
     * fires per keystroke while the soft keyboard triggers relayout; mutating
     * mResultsAdapter synchronously here threw "Cannot call this method while
     * RecyclerView is computing a layout or scrolling" -> crash back to home.
     */
    private void searchTaggedPosts(String query) {
        mDropdownHandler.removeCallbacks(mSearchTagsRunnable);
        mSearchTagsRunnable = () -> {
            if (mIsStopping || !isAdded() || mResultsAdapter == null) {
                return;
            }
            try {
                mSearchTagsAdapter.setTag(query);
                // Freshtube v34.14/34.18: never clear the filter rows here. v34.13
                // called mResultsAdapter.clear(), which wiped the panel on every
                // keystroke and left only the history row under the search bar.
                clearNonFilterRows();
                mSearchTagsAdapter.clear();
                performTagSearch(mSearchTagsAdapter);
            } catch (IllegalStateException e) {
                Log.w(TAG, "searchTaggedPosts skipped during layout: %s", e.getMessage());
            }
        };
        mDropdownHandler.post(mSearchTagsRunnable);
    }

    private Runnable mSearchTagsRunnable;

    /** Remove every row except the always-visible filter panel rows. */
    private void clearNonFilterRows() {
        if (mResultsAdapter == null) {
            return;
        }
        for (int i = mResultsAdapter.size() - 1; i >= 0; i--) {
            if (!isFilterPanelRow(mResultsAdapter.get(i))) {
                mResultsAdapter.removeItems(i, 1);
            }
        }
    }

    private boolean isFilterPanelRow(Object row) {
        if (!(row instanceof ListRow) || !(((ListRow) row).getAdapter() instanceof ArrayObjectAdapter)) {
            return false;
        }
        ObjectAdapter a = ((ListRow) row).getAdapter();
        return a.size() > 0 && a.get(0) instanceof FilterOption;
    }

    private void performTagSearch(TagAdapter adapter) {
        if (mSearchTagsProvider == null) {
            return;
        }

        String query = adapter.getAdapterOptions().get(PaginationAdapter.KEY_TAG);
        mSearchTagsProvider.search(query, results -> {
            // v34.19: post to main thread; the provider callback may arrive while
            // RecyclerView is laying out, and direct add caused crash-to-home.
            mDropdownHandler.post(() -> {
                if (mIsStopping || !isAdded() || mResultsAdapter == null) {
                    return;
                }
                try {
                    adapter.addAllItems(results);
                    // History / suggestions row sits directly below the filter rows.
                    attachAdapter(tagsRowIndex(), adapter);
                    // Same suggestions in the keyboard
                    //displayCompletions(toCompletions(results));
                } catch (IllegalStateException e) {
                    Log.w(TAG, "performTagSearch skipped during layout: %s", e.getMessage());
                }
            });
        });
    }

    private List<String> toCompletions(List<Tag> results) {
        List<String> result = null;

        if (results != null) {
            result = new ArrayList<>();

            for (Tag tag : results) {
                result.add(tag.tag);
            }
        }

        return result;
    }

    /**
     * Disable scrolling on partially updated rows. This prevent controls from misbehaving.
     */
    protected void freeze(boolean freeze) {
        // Disable scrolling on partially updated rows. This prevent controls from misbehaving.
        RowsSupportFragment rowsSupportFragment = getRowsSupportFragment();
        if (mResultsPresenter != null && rowsSupportFragment != null) {
            ViewHolder vh = rowsSupportFragment.getRowViewHolder(rowsSupportFragment.getSelectedPosition());
            if (vh != null) {
                mResultsPresenter.freeze(vh, freeze);
            }
        }
    }

    protected void attachAdapter(int index, ObjectAdapter adapter) {
        if (mResultsAdapter != null) {
            if (!containsAdapter(adapter)) {
                index = Math.min(index, mResultsAdapter.size());
                mResultsAdapter.add(index, new ListRow(adapter));
            }
        }
    }

    protected void attachAdapter(int index, HeaderItem header, ObjectAdapter adapter) {
        if (mResultsAdapter != null) {
            if (!containsAdapter(adapter)) {
                index = Math.min(index, mResultsAdapter.size());
                mResultsAdapter.add(index, new ListRow(header, adapter));
            }
        }
    }

    protected void detachAdapter(int index) {
        if (mResultsAdapter != null && index < mResultsAdapter.size()) {
            mResultsAdapter.removeItems(index, 1);
        }
    }

    protected void clearTags() {
        detachAdapter(mSearchTagsAdapter);
    }

    protected void removeTag(Tag tag) {
        if (containsAdapter(mSearchTagsAdapter)) {
            mSearchTagsAdapter.remove(tag);
            if (mSearchTagsAdapter.size() == 0) {
                detachAdapter(mSearchTagsAdapter);
            }
        }
    }

    /** Detach the row hosting a given adapter, regardless of its index. */
    private void detachAdapter(ObjectAdapter adapter) {
        if (mResultsAdapter == null || adapter == null) {
            return;
        }
        for (int i = 0; i < mResultsAdapter.size(); i++) {
            Object row = mResultsAdapter.get(i);
            if (row instanceof ListRow && ((ListRow) row).getAdapter() == adapter) {
                mResultsAdapter.removeItems(i, 1);
                return;
            }
        }
    }

    protected boolean containsAdapter(ObjectAdapter adapter) {
        if (mResultsAdapter != null) {
            for (int i = 0; i < mResultsAdapter.size(); i++) {
                ListRow row = (ListRow) mResultsAdapter.get(i);
                if (row.getAdapter() == adapter) {
                    return true;
                }
            }
        }

        return false;
    }

    private MainUIData getMainUIData() {
        return MainUIData.instance(getContext());
    }

    private SearchData getSearchData() {
        return SearchData.instance(getContext());
    }

    @SuppressWarnings("deprecation")
    private final SpeechRecognitionCallback mDefaultCallback = () -> {
        if (isAdded()) {
            if (PermissionHelpers.hasMicPermissions(getContext())) {
                MessageHelpers.showMessage(getContext(), R.string.disable_mic_permission);
            }

            try {
                startActivityForResult(getRecognizerIntent(), REQUEST_SPEECH);
            } catch (ActivityNotFoundException e) {
                Log.e(TAG, "Cannot find activity for speech recognizer", e);
            } catch (NullPointerException e) {
                Log.e(TAG, "Speech recognizer can't obtain applicationInfo", e);
            }
        } else {
            Log.e(TAG, "Can't perform search. Fragment is detached.");
        }
    };

    @SuppressWarnings("deprecation")
    private final SpeechRecognitionCallback mGotevCallback = () -> {
        if (isAdded()) {
            try {
                // you must have android.permission.RECORD_AUDIO granted at this point
                PermissionHelpers.verifyMicPermissions(getContext());
                Speech.getInstance().startListening(new SpeechDelegate() {
                    @Override
                    public void onStartOfSpeech() {
                        Log.i(TAG, "speech recognition is now active");
                        showListening();
                    }

                    @Override
                    public void onSpeechRmsChanged(float value) {
                        Log.d(TAG, "rms is now: " + value);
                    }

                    @Override
                    public void onSpeechPartialResults(List<String> results) {
                        StringBuilder str = new StringBuilder();
                        for (String res : results) {
                            str.append(res).append(" ");
                        }

                        String result = str.toString().trim();
                        Log.i(TAG, "partial result: " + result);
                        setSearchQuery(result, true);

                        showNotListening();
                    }

                    @Override
                    public void onSpeechResult(String result) {
                        Log.i(TAG, "result: " + result);
                        setSearchQuery(result, true);

                        showNotListening();
                    }
                });
            } catch (SpeechRecognitionNotAvailable | GoogleVoiceTypingDisabledException exc) {
                Log.e(TAG, "Speech recognition is not available on this device!");
                // You can prompt the user if he wants to install Google App to have
                // speech recognition, and then you can simply call:
                try {
                    SpeechUtil.redirectUserToGoogleAppOnPlayStore(getContext());
                } catch (ActivityNotFoundException | NullPointerException e) {
                    // NullPointerException: android.os.Parcel.readException (Parcel.java:1478)
                    e.printStackTrace();
                }
            }
        } else {
            Log.e(TAG, "Can't perform search. Fragment is detached.");
        }
    };
}