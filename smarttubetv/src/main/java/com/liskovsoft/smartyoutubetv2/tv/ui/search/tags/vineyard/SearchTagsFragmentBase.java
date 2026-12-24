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
    // v34.15: collapsed summary bar vs expanded 6-row panel.
    private boolean mFilterExpanded = true;
    private boolean mFoldPending;
    private boolean mFoldInProgress;
    private final Handler mFoldHandler = new Handler(Looper.getMainLooper());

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
        // Freshtube v34.13: 6 flat filter rows use a dedicated list-row presenter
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
        // v34.15: keep search bar visible while using the filter area (6 rows expanded,
        // 1 row collapsed); once focus enters results, the bar hides as in Leanback.
        return filterRowCount();
    }

    /** Number of leading rows occupied by the filter area in the current fold state. */
    private int filterRowCount() {
        return mFilterExpanded ? SearchFilterState.DIM_COUNT : 1;
    }

    /** Freshtube v34.13/34.15: 6 flat filter rows (or 1 collapsed summary row) under the search bar. */
    private void attachFilterPanelRows() {
        if (mResultsAdapter == null) {
            return;
        }
        List<ListRow> rows = mFilterPanel.buildRows();
        for (int i = 0; i < rows.size(); i++) {
            if (i < mResultsAdapter.size()) {
                mResultsAdapter.replace(i, rows.get(i));
            } else {
                mResultsAdapter.add(rows.get(i));
            }
        }
        mFilterExpanded = true;
    }

    /**
     * v34.15 fold state machine (C primary + A fallback):
     * - Focus leaves the filter area into results/history -> collapse to 1 summary row.
     * - The collapsed summary row stays focusable so the user can see current filters
     *   and tap "↺ 重置全部"; tapping the summary capsule expands back to 6 rows.
     *   (Auto-expanding on focus arrival would make the summary/reset chips untappable.)
     * All adapter mutations are posted one frame later to avoid RecyclerView-in-layout
     * exceptions, and folded behind {@link #mFoldInProgress} so
     * {@code focusOnResults()} cannot yank focus back to results.
     */
    private void syncFoldState(int position) {
        if (mResultsAdapter == null || mFoldPending || mFoldInProgress || position < 0) {
            return;
        }
        if (mFilterExpanded && position >= filterRowCount()) {
            scheduleSetExpanded(false);
        }
    }

    private void scheduleSetExpanded(final boolean expand) {
        if (expand == mFilterExpanded) {
            return;
        }
        mFoldPending = true;
        mFoldHandler.post(() -> {
            mFoldPending = false;
            mFoldInProgress = true;
            try {
                setFilterExpanded(expand);
            } finally {
                // Let the queued mResultsChangedCallback observe mFoldInProgress first.
                mFoldHandler.post(() -> mFoldInProgress = false);
            }
        });
    }

    private void setFilterExpanded(boolean expand) {
        if (mResultsAdapter == null || expand == mFilterExpanded) {
            return;
        }
        if (expand) {
            // 1 summary row -> 6 dimension rows; focus stays on index 0.
            List<ListRow> rows = mFilterPanel.buildRows();
            mResultsAdapter.replace(0, rows.get(0));
            for (int i = 1; i < rows.size(); i++) {
                mResultsAdapter.add(i, rows.get(i));
            }
            mFilterExpanded = true;
        } else {
            // 6 dimension rows -> 1 summary row; keep focus on the same result row.
            int selected = getRowsSupportFragment() != null
                    ? getRowsSupportFragment().getSelectedPosition() : SearchFilterState.DIM_COUNT;
            int shift = SearchFilterState.DIM_COUNT - 1;
            for (int i = SearchFilterState.DIM_COUNT - 1; i >= 1; i--) {
                mResultsAdapter.removeItems(i, 1);
            }
            mFilterPanel.updateSummaryCapsule();
            mResultsAdapter.replace(0, mFilterPanel.buildSummaryRow());
            mFilterExpanded = false;
            int newPos = Math.max(0, selected - shift);
            if (getRowsSupportFragment() != null) {
                getRowsSupportFragment().setSelectedPosition(newPos);
            }
        }
    }

    /** v34.15 A fallback: tapping the summary capsule expands the panel. */
    protected void expandFilterPanel() {
        scheduleSetExpanded(true);
    }

    /** v34.15: inline "reset all" button -> clear all 6 dimensions and refresh visible rows. */
    protected void resetFilterPanel() {
        if (mFilterPanel == null) {
            return;
        }
        mFilterPanel.resetAll();
        if (mResultsAdapter == null || mResultsAdapter.size() == 0) {
            return;
        }
        if (mFilterExpanded) {
            List<ListRow> rows = mFilterPanel.buildRows();
            for (int i = 0; i < rows.size() && i < mResultsAdapter.size(); i++) {
                mResultsAdapter.replace(i, rows.get(i));
            }
        } else {
            mResultsAdapter.replace(0, mFilterPanel.buildSummaryRow());
        }
    }

    protected boolean isFoldInProgress() {
        return mFoldInProgress;
    }

    /** Update one dimension's selected chip in place, preserving focus. */
    protected void updateFilterSelection(int dimension, int selectedCode) {
        if (mFilterPanel != null) {
            mFilterPanel.updateSelection(dimension, selectedCode);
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
            syncFoldState(position);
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

    private void searchTaggedPosts(String query) {
        mSearchTagsAdapter.setTag(query);
        // Freshtube v34.14: never clear the 6 filter rows here. v34.13 called
        // mResultsAdapter.clear(), which wiped the panel on every keystroke and
        // left only the history row under the search bar.
        clearNonFilterRows();
        mSearchTagsAdapter.clear();
        performTagSearch(mSearchTagsAdapter);
    }

    /** Remove every row except the always-visible 6 filter panel rows. */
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
            adapter.addAllItems(results);
            attachAdapter(tagsRowIndex(), adapter);
            // Same suggestions in the keyboard
            //displayCompletions(toCompletions(results));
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