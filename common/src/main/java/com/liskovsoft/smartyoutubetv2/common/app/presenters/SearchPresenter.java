package com.liskovsoft.smartyoutubetv2.common.app.presenters;

import android.annotation.SuppressLint;
import android.content.Context;
import com.liskovsoft.mediaserviceinterfaces.ContentService;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.search.MediaServiceSearchTagProvider;
import com.liskovsoft.smartyoutubetv2.common.app.models.search.vineyard.Tag;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.base.BasePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.VideoActionPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.VideoMenuPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.VideoMenuPresenter.VideoMenuCallback;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.interfaces.VideoGroupPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.SearchView;
import com.liskovsoft.smartyoutubetv2.common.misc.BrowseProcessorManager;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.CalibrationSummary;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.SearchCalibration;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.SearchFilterState;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.SearchIntents;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.SearchRankProfile;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.SearchResultRefiner;
import com.liskovsoft.smartyoutubetv2.common.prefs.AccountsData;
import com.liskovsoft.smartyoutubetv2.common.prefs.RecommendStateData;
import com.liskovsoft.smartyoutubetv2.common.prefs.SearchData;
import com.liskovsoft.smartyoutubetv2.common.utils.AppDialogUtil;
import io.reactivex.Observable;
import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.disposables.Disposable;
import io.reactivex.schedulers.Schedulers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class SearchPresenter extends BasePresenter<SearchView> implements VideoGroupPresenter {
    private static final String TAG = SearchPresenter.class.getSimpleName();
    @SuppressLint("StaticFieldLeak")
    private static SearchPresenter sInstance;
    private final BrowseProcessorManager mBrowseProcessor;
    private Disposable mScrollAction;
    private Disposable mLoadAction;
    private String mSearchText;
    private boolean mIsVoice;
    private boolean mStartPlay;
    private Video mCurrentVideo;

    private SearchPresenter(Context context) {
        super(context);
        mBrowseProcessor = new BrowseProcessorManager(getContext(), this::syncItem);
    }

    public static SearchPresenter instance(Context context) {
        if (sInstance == null) {
            sInstance = new SearchPresenter(context);
        }

        sInstance.setContext(context);

        return sInstance;
    }

    @Override
    public void onViewInitialized() {
        super.onViewInitialized();

        if (!AccountsData.instance(getContext()).isPasswordAccepted()) {
            getView().finishReally();
            return;
        }

        getView().setTagsProvider(new MediaServiceSearchTagProvider(
                getSearchData().isSearchHistoryDisabled(), getSearchData()));

        startSearchInt();
    }

    @Override
    public void onViewDestroyed() {
        super.onViewDestroyed();
        disposeActions();
    }

    @Override
    public void onFinish() {
        super.onFinish();

        mSearchText = null;
        mIsVoice = false;
    }

    @Override
    public void onVideoItemSelected(Video item) {
        mCurrentVideo = item;
    }

    @Override
    public void onVideoItemClicked(Video item) {
        if (getView() == null) {
            return;
        }

        VideoActionPresenter.instance(getContext()).apply(item);
    }

    @Override
    public void onVideoItemLongClicked(Video item) {
        if (getView() == null) {
            return;
        }

        // Freshtube: negative feedback loop for search. Persisted blocks are written by
        // VideoMenuPresenter into the shared Blocked*Data tables (consumed by both
        // SearchCalibration and HomeFeedFilter); here we apply the immediate UI reaction.
        VideoMenuPresenter.instance(getContext()).showMenu(item, (videoItem, action) -> {
            if (getView() == null || videoItem == null) {
                return;
            }
            if (action == VideoMenuCallback.ACTION_REMOVE ||
                action == VideoMenuCallback.ACTION_REMOVE_AUTHOR) {
                VideoGroup removal = VideoGroup.from(Collections.singletonList(videoItem));
                removal.setAction(action == VideoMenuCallback.ACTION_REMOVE_AUTHOR
                        ? VideoGroup.ACTION_REMOVE_AUTHOR
                        : VideoGroup.ACTION_REMOVE);
                Log.d(TAG, "Search feedback: remove %s (author=%s, action=%d)",
                        videoItem.videoId, videoItem.getAuthor(), action);
                getView().updateSearch(removal);
            } else if (action == VideoMenuCallback.ACTION_RECALIBRATE) {
                // Re-run the calibration with the updated local preferences so new
                // BLOCK/BOOST rules reshape the current result list right away.
                Log.d(TAG, "Search feedback: recalibrate '%s'", mSearchText);
                loadSearchResult(mSearchText);
            }
        });
    }

    public void onTagLongClicked(Tag item) {
        if (getView() == null) {
            return;
        }

        AppDialogPresenter settingsPresenter = AppDialogPresenter.instance(getContext());

        appendRemoveSearchTagButton(settingsPresenter, item);
        appendClearSearchHistoryButton(settingsPresenter);

        settingsPresenter.showDialog(getContext().getString(R.string.settings_search));
    }

    private void appendRemoveSearchTagButton(AppDialogPresenter settingsPresenter, Tag item) {
        settingsPresenter.appendSingleButton(UiOptionItem.from(getContext().getString(R.string.remove_from_search_history), option -> {
            MediaServiceManager.instance().removeSearchTag(item.tag);
            getView().removeSearchTag(item);
            settingsPresenter.closeDialog();
        }));
    }

    private void appendClearSearchHistoryButton(AppDialogPresenter settingsPresenter) {
        settingsPresenter.appendSingleButton(UiOptionItem.from(getContext().getString(R.string.clear_search_history), option -> {
            AppDialogUtil.showConfirmationDialog(
                    getContext(),
                    getContext().getString(R.string.clear_search_history),
                    () -> {
                        MediaServiceManager.instance().clearSearchHistory();
                        getSearchData().clearLocalSearchHistory();
                        getView().clearSearchTags();
                        settingsPresenter.closeDialog();
                    });
        }));
    }

    @Override
    public boolean hasPendingActions() {
        return RxHelper.isAnyActionRunning(mLoadAction, mScrollAction);
    }

    public void onSearch(String searchText) {
        // Restore the search in case the view unloaded from the memory
        mSearchText = searchText;

        // Freshtube v34.25: remember recent queries for the local history fallback.
        if (searchText != null && !searchText.trim().isEmpty()) {
            getSearchData().addLocalSearchQuery(searchText);
        }

        // FreshQueue: a search expresses a one-shot intent. Tag it as temp so the
        // ranking engine can give matching home items a 48h boost (auto-cleared later).
        try {
            if (getContext() != null && searchText != null && !searchText.trim().isEmpty()) {
                RecommendStateData.instance(getContext())
                        .addTempIntent(searchText.trim(), System.currentTimeMillis());
            }
        } catch (Exception ignored) {
            // Never let intent tagging break search.
        }

        if (getView() == null) {
            Log.e(TAG, "Search view has been unloaded from the memory. Low RAM?");
            startSearch(searchText);
            return;
        }

        loadSearchResult(searchText);
    }

    /** Derive the native SearchOptions mask from the 6 flat panel dimensions. */
    private int currentSearchOptions() {
        SearchData data = getSearchData();
        return SearchFilterState.toNativeOptions(
                data.getFilterDate(), data.getFilterDuration(), data.getFilterType(),
                data.getFilterFeature(), data.getFilterSort());
    }

    /** Freshtube v34.13: one chip selected on the flat 6-dimension panel. */
    public void onFilterOptionSelected(int dimension, int code) {
        SearchData data = getSearchData();
        switch (dimension) {
            case SearchFilterState.DIM_SUBSCRIBERS:
                data.setFilterSubscriberTier(code);
                break;
            case SearchFilterState.DIM_DATE:
                data.setFilterDate(code);
                break;
            case SearchFilterState.DIM_DURATION:
                data.setFilterDuration(code);
                break;
            case SearchFilterState.DIM_TYPE:
                data.setFilterType(code);
                break;
            case SearchFilterState.DIM_FEATURE:
                data.setFilterFeature(code);
                break;
            case SearchFilterState.DIM_RELEVANCE:
                data.setFilterRelevance(code);
                break;
            case SearchFilterState.DIM_SORT:
                data.setFilterSort(code);
                break;
            default:
                return;
        }
        loadSearchResult();
    }

    /** Freshtube v34.15: inline "reset all" -> re-run search with all defaults. */
    public void onResetAllFilters() {
        loadSearchResult();
    }

    /**
     * FreshTube search calibration: one user input -> multiple native condition
     * queries (union) -> local verify & re-rank -> single display update.
     *
     * <p>YouTube still does the "finding"; FreshTube does the "calibrating":
     * dedupe, strict real-time window, keyword hit check, shared ranking kernel,
     * per-channel cap, and never-blank fallback (only banned terms yield blank).
     * Each condition group degrades independently so a single 429/403 never kills
     * the whole search.</p>
     */
    private void loadSearchResult(String searchText) {
        Log.d(TAG, "Start search for '%s'", searchText);

        disposeActions();
        getView().showProgressBar(true);
        getView().clearSearch();

        ContentService contentService = getContentService();
        int userOptions = currentSearchOptions();
        SearchIntents.Intent intent = SearchCalibration.getIntent(getContext());
        SearchRankProfile.Config profile = SearchCalibration.getRankProfile(getContext());
        boolean multi = SearchCalibration.isMultiConditionEnabled(getContext());
        int[] optionMatrix = multi
                ? SearchCalibration.buildConditionMatrix(userOptions, intent, profile)
                : new int[]{userOptions};

        // Tag every native response with the option mask that produced it, so the
        // calibration engine knows which sort dimension each rank belongs to.
        List<Observable<SearchCalibration.TaggedGroup>> queries = new ArrayList<>();
        for (int options : optionMatrix) {
            final int opts = options;
            queries.add(contentService.getSearchObserve(searchText, opts)
                    .map(groups -> new SearchCalibration.TaggedGroup(opts, groups))
                    .subscribeOn(Schedulers.io())
                    .onErrorResumeNext(Observable.<SearchCalibration.TaggedGroup>empty()));
        }

        final int conditionCount = optionMatrix.length;
        final long startedAt = System.currentTimeMillis();
        // Freshtube v34.19: RxHelper.fromCallable already delivers on the main thread.
        // Calibration (incl. ChannelSubscriberResolver.enrich, which blocks on network
        // metadata fetches) MUST run off the main thread, otherwise typing a keyword
        // freezes the UI / triggers ANR and bounces back to Home. Do the heavy work on
        // IO, then switch back to main only for View / Toast / RecyclerView updates.
        mLoadAction = Observable.merge(queries)
                .toList()
                .observeOn(Schedulers.io())
                .map(tagged -> new CalibrationRun(
                        tagged,
                        SearchCalibration.calibrateTagged(
                                getContext(), searchText, tagged, userOptions, intent, profile),
                        conditionCount, startedAt))
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                        run -> {
                            try {
                                if (getView() == null) {
                                    return;
                                }
                                boolean anyData = false;
                                for (SearchCalibration.TaggedGroup t : run.tagged) {
                                    if (t != null && t.groups != null && !t.groups.isEmpty()) {
                                        anyData = true;
                                        break;
                                    }
                                }
                                if (!anyData) {
                                    return;
                                }

                                SearchCalibration.CalibratedResult calibrated = run.calibrated;

                                Log.d(TAG, "Search '%s': intent=%s rankProfile=%s conditions=%d raw=%d -> %d, strength=%s, fallback=%s, %dms",
                                        searchText, intent, SearchRankProfile.describe(profile),
                                        run.conditionCount, calibrated.rawCount,
                                        calibrated.items.size(), calibrated.appliedStrength,
                                        calibrated.fellBack, System.currentTimeMillis() - run.startedAt);

                                if (calibrated.bannedQuery) {
                                    return;
                                }
                                List<String> constraintLabels = constraintLabels();
                                String joiner = getContext().getString(R.string.search_cal_joiner);
                                if (calibrated.items.isEmpty()) {
                                    // Precision over padding: no candidate provably matched the
                                    // user's explicit filters. Stay honest instead of injecting
                                    // off-window / off-keyword items to avoid a blank list.
                                    Log.w(TAG, "Search '%s': no exact match under user constraints (intent=%s, conditions=%d)",
                                            searchText, intent, run.conditionCount);
                                    getView().showCalibrationSummary(CalibrationSummary.briefEmptyLine(
                                            getContext().getString(R.string.search_cal_no_exact_match),
                                            constraintLabels, joiner));
                                    return;
                                }
                                if (calibrated.anchor == null) {
                                    return;
                                }

                                // Plain-language hint: just the result count and the filters the
                                // user actually chose. Engine internals stay in the log, not on TV.
                                getView().showCalibrationSummary(CalibrationSummary.briefLine(
                                        calibrated.items.size(),
                                        getContext().getString(R.string.search_found_format),
                                        constraintLabels, joiner));

                                VideoGroup group = VideoGroup.from(calibrated.anchor, calibrated.items);
                                startPlayFirstVideo(group);
                                getView().updateSearch(group);
                                mBrowseProcessor.process(group);
                            } finally {
                                if (getView() != null) {
                                    getView().showProgressBar(false);
                                }
                            }
                        },
                        error -> {
                            Log.e(TAG, "loadSearchData error: %s", error.getMessage());
                            if (getView() != null) {
                                getView().showProgressBar(false);
                            }
                        }
                );
    }

    /** Carries tagged native responses + calibrated result across the IO -> main thread hop. */
    private static final class CalibrationRun {
        final List<SearchCalibration.TaggedGroup> tagged;
        final SearchCalibration.CalibratedResult calibrated;
        final int conditionCount;
        final long startedAt;

        CalibrationRun(List<SearchCalibration.TaggedGroup> tagged,
                       SearchCalibration.CalibratedResult calibrated,
                       int conditionCount, long startedAt) {
            this.tagged = tagged;
            this.calibrated = calibrated;
            this.conditionCount = conditionCount;
            this.startedAt = startedAt;
        }
    }

    private void continueGroup(VideoGroup group) {
        if (RxHelper.isAnyActionRunning(mScrollAction)) {
            return;
        }

        if (getView() == null) {
            return;
        }

        Log.d(TAG, "continueGroup: start continue group: " + group.getTitle());

        getView().showProgressBar(true);

        MediaGroup mediaGroup = group.getMediaGroup();

        ContentService contentService = getContentService();

        mScrollAction = contentService.continueGroupObserve(mediaGroup)
                .observeOn(Schedulers.io())
                .map(continueMediaGroup -> {
                    // FreshTube: calibrate continuation pages too, so scrolling
                    // doesn't reintroduce duplicates, blocked or off-window items.
                    Set<String> existing = new HashSet<>();
                    for (Video v : group.getVideos()) {
                        if (v.videoId != null) {
                            existing.add(v.videoId);
                        }
                    }
                    SearchCalibration.CalibratedResult cal = SearchCalibration.calibrate(
                            getContext(), mSearchText,
                            Collections.singletonList(continueMediaGroup), currentSearchOptions(),
                            SearchCalibration.getIntent(getContext()));
                    List<MediaItem> fresh = new ArrayList<>();
                    if (!cal.bannedQuery) {
                        for (MediaItem item : cal.items) {
                            String id = item.getVideoId();
                            if (id != null && !existing.add(id)) {
                                continue;
                            }
                            fresh.add(item);
                        }
                    }
                    return VideoGroup.from(group, VideoGroup.from(continueMediaGroup, fresh));
                })
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                        newGroup -> {
                            if (getView() != null) {
                                getView().updateSearch(newGroup);
                                mBrowseProcessor.process(newGroup);
                            }
                        },
                        error -> {
                            Log.e(TAG, "continueGroup error: %s", error.getMessage());
                            if (getView() != null) {
                                getView().showProgressBar(false);
                            }
                        },
                        () -> {
                            if (getView() != null) {
                                getView().showProgressBar(false);
                            }
                        }
                );
    }

    @Override
    public void onScrollEnd(Video item) {
        if (item == null) {
            Log.e(TAG, "Can't scroll. Video is null.");
            return;
        }

        if (item.getGroup() == null) {
            Log.e(TAG, "Can't scroll. Video group is null.");
            return;
        }

        VideoGroup group = item.getGroup();

        Log.d(TAG, "onScrollEnd: Group title: " + group.getTitle());

        continueGroup(group);
    }

    public void startVoice() {
        startSearch(null, true, false);
    }

    public void startSearch(String searchText) {
        startSearch(searchText, false, false);
    }

    public void startPlay(String searchText) {
        startSearch(searchText, false, true);
    }

    public Video getCurrentVideo() {
        return mCurrentVideo;
    }

    private void startSearch(String searchText, boolean isVoice, boolean startPlay) {
        mSearchText = searchText;
        mIsVoice = isVoice;
        mStartPlay = startPlay;

        getViewManager().startView(SearchView.class);
        startSearchInt();
    }

    private void startSearchInt() {
        if (getView() == null) {
            return;
        }

        if ((mIsVoice || getSearchData().isInstantVoiceSearchEnabled()) && mSearchText == null) {
            getView().startVoiceRecognition();
        } else {
            getView().startSearch(mSearchText);
        }
    }

    public void onSearchSettingsClicked() {
        if (getView() == null) {
            return;
        }

        showSettingsDialog();
    }

    public void disposeActions() {
        RxHelper.disposeActions(mLoadAction, mScrollAction);
        if (getView() != null) {
            getView().showProgressBar(false);
        }
        if (getSearchData().isSearchHistoryDisabled()) {
            MediaServiceManager.instance().clearSearchHistory();
        }
        mBrowseProcessor.dispose();
    }

    /**
     * Freshtube v34.13: the 6 filter dimensions now live in the always-visible
     * panel directly under the search bar, so the gear holds ONLY engine tunables
     * (calibration strength, multi-condition, composable rank profile, intent).
     * Abstract scenario presets are gone from the main UI.
     */
    private void showSettingsDialog() {
        showAdvancedDialog();
    }

    private void showAdvancedDialog() {
        AppDialogPresenter settingsPresenter = AppDialogPresenter.instance(getContext());
        appendCalibrationCategory(settingsPresenter);
        appendMultiConditionCategory(settingsPresenter);
        appendSortByCategory(settingsPresenter);
        appendIntentCategory(settingsPresenter);
        settingsPresenter.showDialog(getContext().getString(R.string.search_advanced_settings));
    }

    /** FreshTube intent templates (advanced only, not in the main filter panel). */
    private void appendIntentCategory(AppDialogPresenter settingsPresenter) {
        SearchData data = SearchData.instance(getContext());
        int selected = SearchCalibration.getIntent(getContext()).code;
        List<OptionItem> options = new ArrayList<>();
        for (SearchIntents.Intent intent : SearchIntents.Intent.values()) {
            options.add(UiOptionItem.from(getContext().getString(intentLabelRes(intent)),
                    optionItem -> {
                        data.setSearchIntent(intent.code);
                        loadSearchResult();
                    },
                    selected == intent.code));
        }
        settingsPresenter.appendRadioCategory(
                getContext().getString(R.string.search_intent), options);
    }

    private static int intentLabelRes(SearchIntents.Intent intent) {
        switch (intent) {
            case LATEST_RELIABLE:
                return R.string.search_intent_latest_reliable;
            case DIVERSE_VIEWS:
                return R.string.search_intent_diverse_views;
            case ALL_VERSIONS:
                return R.string.search_intent_all_versions;
            case BALANCED:
            default:
                return R.string.search_intent_balanced;
        }
    }

    /** FreshTube search calibration strength (also allows A/B against native search). */
    private void appendCalibrationCategory(AppDialogPresenter settingsPresenter) {
        SearchData data = SearchData.instance(getContext());
        int selected = !data.isCalibrationEnabled() ? 0 : data.getCalibrationStrength() + 1;
        List<OptionItem> options = new ArrayList<>();
        for (int[] pair : new int[][] {
                {R.string.search_calibration_off, 0},
                {R.string.search_calibration_rank_only, 1},
                {R.string.search_calibration_standard, 2},
                {R.string.search_calibration_strict, 3}}) {
            options.add(UiOptionItem.from(getContext().getString(pair[0]),
                    optionItem -> {
                        int code = pair[1];
                        data.setCalibrationEnabled(code != 0);
                        if (code != 0) {
                            data.setCalibrationStrength(code - 1);
                        }
                        loadSearchResult();
                    },
                    selected == pair[1]));
        }
        settingsPresenter.appendRadioCategory(getContext().getString(R.string.search_calibration), options);
    }

    /** FreshTube multi-condition parallel search toggle. */
    private void appendMultiConditionCategory(AppDialogPresenter settingsPresenter) {
        SearchData data = SearchData.instance(getContext());
        List<OptionItem> options = new ArrayList<>();
        options.add(UiOptionItem.from(getContext().getString(R.string.search_multi_condition),
                optionItem -> {
                    data.setMultiConditionEnabled(optionItem.isSelected());
                    loadSearchResult();
                },
                data.isMultiConditionEnabled()));
        settingsPresenter.appendCheckedCategory(getContext().getString(R.string.search_calibration), options);
    }

    private void appendSortByCategory(AppDialogPresenter settingsPresenter) {
        int current = SearchData.instance(getContext()).getSearchRankProfile();
        List<OptionItem> options = new ArrayList<>();

        for (int[] pair : new int[][] {
                {R.string.search_rank_balanced, SearchRankProfile.Preset.BALANCED.code},
                {R.string.search_rank_quality, SearchRankProfile.Preset.QUALITY_FIRST.code},
                {R.string.search_rank_popular, SearchRankProfile.Preset.POPULAR.code},
                {R.string.search_rank_fresh, SearchRankProfile.Preset.FRESH_FIRST.code}}) {
            options.add(UiOptionItem.from(getContext().getString(pair[0]),
                    optionItem -> {
                        SearchData.instance(getContext()).setSearchRankProfile(pair[1]);
                        loadSearchResult();
                    },
                    current == pair[1]));
        }

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.search_rank_profile), options);
    }

    public void forceFinish() {
        if (getView() != null) {
            getView().finishReally();
        }
    }

    private void startPlayFirstVideo(VideoGroup group) {
        if (!mStartPlay || group == null || group.isEmpty()) {
            return;
        }

        mStartPlay = false;

        for (Video video : group.getVideos()) {
            if (video.videoId != null) {
                PlaybackPresenter.instance(getContext()).openVideo(video);
                break;
            }
        }
    }

    private void loadSearchResult() {
        if (getView() == null) {
            return;
        }

        String searchText = getView().getSearchText();

        if (searchText != null && !searchText.isEmpty()) {
            loadSearchResult(searchText);
        }
    }

    private List<String> constraintLabels() {
        SearchData data = getSearchData();
        List<String> labels = new ArrayList<>();
        for (CalibrationSummary.Constraint c : CalibrationSummary.activeConstraintsFromPanel(
                data.getFilterSubscriberTier(), data.getFilterDate(), data.getFilterDuration(),
                data.getFilterType(), data.getFilterFeature())) {
            int res;
            switch (c) {
                case SUBSCRIBERS:
                    res = data.getFilterSubscriberTier() == SearchFilterState.SUB_100K
                            ? R.string.filter_sub_100k : R.string.filter_sub_10k;
                    break;
                case TIME_WINDOW:
                    res = R.string.search_cal_constraint_time;
                    break;
                case DURATION:
                    res = R.string.search_cal_constraint_duration;
                    break;
                case LONG_VIDEO:
                    res = R.string.filter_type_long_video;
                    break;
                case SHORT_VIDEO:
                    res = R.string.filter_type_short_video;
                    break;
                case FEATURE_4K:
                    res = R.string.search_cal_constraint_4k;
                    break;
                case LIVE:
                    res = R.string.search_cal_constraint_live;
                    break;
                case HDR:
                default:
                    res = R.string.search_cal_constraint_hdr;
                    break;
            }
            labels.add(getContext().getString(res));
        }
        return labels;
    }

    private String strengthLabel(SearchResultRefiner.Strength strength) {
        if (strength == SearchResultRefiner.Strength.STRICT) {
            return getContext().getString(R.string.search_calibration_strict);
        }
        if (strength == SearchResultRefiner.Strength.RANK_ONLY) {
            return getContext().getString(R.string.search_calibration_rank_only);
        }
        return getContext().getString(R.string.search_calibration_standard);
    }
}
