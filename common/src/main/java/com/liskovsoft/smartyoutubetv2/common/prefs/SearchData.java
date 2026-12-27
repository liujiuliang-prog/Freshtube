package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.LocalSearchHistory;

import java.util.List;

public class SearchData {
    public static final int SPEECH_RECOGNIZER_SYSTEM = 0;
    public static final int SPEECH_RECOGNIZER_INTENT = 1;
    public static final int SPEECH_RECOGNIZER_GOTEV = 2;
    private static final String SEARCH_DATA = "search_data";
    private static final String LOCAL_SEARCH_HISTORY_KEY = "local_search_history";
    @SuppressLint("StaticFieldLeak")
    private static SearchData sInstance;
    private final AppPrefs mAppPrefs;
    private boolean mIsInstantVoiceSearchEnabled;
    private int mSearchOptions;
    private boolean mIsFocusOnResultsEnabled;
    private boolean mIsKeyboardAutoShowEnabled;
    private boolean mIsTempBackgroundModeEnabled;
    private int mSpeechRecognizerType;
    private Class<?> mTempBackgroundModeClass;
    private boolean mIsTrendingSearchesEnabled;
    private boolean mIsSearchHistoryDisabled;
    private boolean mIsPopularSearchesDisabled;
    private boolean mIsKeyboardFixEnabled;
    private boolean mIsTypingCorrectionDisabled;
    // FreshTube search calibration (indices 12-16)
    private boolean mIsCalibrationEnabled;
    private int mCalibrationStrength; // 0=RANK_ONLY, 1=STANDARD, 2=STRICT
    private boolean mIsMultiConditionEnabled;
    private int mSearchIntent; // 0=BALANCED, 1=LATEST_RELIABLE, 2=DIVERSE_VIEWS, 3=ALL_VERSIONS
    private int mSearchRankProfile; // 0=BALANCED, 1=QUALITY_FIRST, 2=POPULAR, 3=FRESH_FIRST, 4=CUSTOM
    // Freshtube v34.13/34.17 visual filter panel (indices 17-23), flat 7 dimensions
    private int mFilterSubscriberTier; // 0=any, 1=10K+, 2=100K+
    private int mFilterDate;           // SearchFilterState.DATE_*
    private int mFilterDuration;       // SearchFilterState.DUR_*
    private int mFilterType;           // SearchFilterState.TYPE_*
    private int mFilterFeature;        // SearchFilterState.FEAT_*
    private int mFilterSort;           // SearchFilterState.SORT_* (5 objective modes)
    private int mFilterRelevance;      // SearchFilterState.REL_* (default = medium)

    private SearchData(Context context) {
        mAppPrefs = AppPrefs.instance(context);
        restoreData();
    }

    public static SearchData instance(Context context) {
        if (sInstance == null) {
            sInstance = new SearchData(context.getApplicationContext());
        }

        return sInstance;
    }

    public boolean isInstantVoiceSearchEnabled() {
        return mIsInstantVoiceSearchEnabled;
    }

    public void setInstantVoiceSearchEnabled(boolean enabled) {
        mIsInstantVoiceSearchEnabled = enabled;
        persistData();
    }

    public boolean isFocusOnResultsEnabled() {
        return mIsFocusOnResultsEnabled;
    }

    public void setFocusOnResultsEnabled(boolean enabled) {
        mIsFocusOnResultsEnabled = enabled;
        persistData();
    }

    public int getSearchOptions() {
        return mSearchOptions;
    }

    public void setSearchOptions(int searchOptions) {
        mSearchOptions = searchOptions;
        persistData();
    }

    public boolean isKeyboardAutoShowEnabled() {
        return mIsKeyboardAutoShowEnabled;
    }

    public void setKeyboardAutoShowEnabled(boolean enabled) {
        mIsKeyboardAutoShowEnabled = enabled;
        persistData();
    }

    public boolean isKeyboardFixEnabled() {
        return mIsKeyboardFixEnabled;
    }

    public void setKeyboardFixEnabled(boolean enabled) {
        mIsKeyboardFixEnabled = enabled;
        persistData();
    }

    public boolean isTypingCorrectionDisabled() {
        return mIsTypingCorrectionDisabled;
    }

    public void setTypingCorrectionDisabled(boolean disabled) {
        mIsTypingCorrectionDisabled = disabled;
        persistData();
    }

    public void setTrendingSearchesEnabled(boolean enabled) {
        mIsTrendingSearchesEnabled = enabled;
        persistData();
    }

    public boolean isTrendingSearchesEnabled() {
        return mIsTrendingSearchesEnabled;
    }

    public boolean isTempBackgroundModeEnabled() {
        return mIsTempBackgroundModeEnabled;
    }

    public void setTempBackgroundModeEnabled(boolean enabled) {
        mIsTempBackgroundModeEnabled = enabled;
        persistData();
    }

    public Class<?> getTempBackgroundModeClass() {
        return mTempBackgroundModeClass;
    }

    public void setTempBackgroundModeClass(Class<?> clazz) {
        mTempBackgroundModeClass = clazz;
    }

    public int getSpeechRecognizerType() {
        return mSpeechRecognizerType;
    }

    public void setSpeechRecognizerType(int type) {
        mSpeechRecognizerType = type;
        persistData();
    }

    public boolean isSearchHistoryDisabled() {
        return mIsSearchHistoryDisabled;
    }

    public void setSearchHistoryDisabled(boolean disabled) {
        mIsSearchHistoryDisabled = disabled;
        persistData();
    }

    public boolean isPopularSearchesDisabled() {
        return mIsPopularSearchesDisabled;
    }

    public void setPopularSearchesDisabled(boolean disabled) {
        mIsPopularSearchesDisabled = disabled;
        persistData();
    }

    public boolean isCalibrationEnabled() {
        return mIsCalibrationEnabled;
    }

    public void setCalibrationEnabled(boolean enabled) {
        mIsCalibrationEnabled = enabled;
        persistData();
    }

    public int getCalibrationStrength() {
        return mCalibrationStrength;
    }

    public void setCalibrationStrength(int strength) {
        mCalibrationStrength = strength;
        persistData();
    }

    public boolean isMultiConditionEnabled() {
        return mIsMultiConditionEnabled;
    }

    public void setMultiConditionEnabled(boolean enabled) {
        mIsMultiConditionEnabled = enabled;
        persistData();
    }

    public int getSearchIntent() {
        return mSearchIntent;
    }

    public void setSearchIntent(int intent) {
        mSearchIntent = intent;
        persistData();
    }

    public int getSearchRankProfile() {
        return mSearchRankProfile;
    }

    public void setSearchRankProfile(int profile) {
        mSearchRankProfile = profile;
        persistData();
    }

    public int getFilterSubscriberTier() {
        return mFilterSubscriberTier;
    }

    public void setFilterSubscriberTier(int value) {
        mFilterSubscriberTier = value;
        persistData();
    }

    public int getFilterDate() {
        return mFilterDate;
    }

    public void setFilterDate(int value) {
        mFilterDate = value;
        persistData();
    }

    public int getFilterDuration() {
        return mFilterDuration;
    }

    public void setFilterDuration(int value) {
        mFilterDuration = value;
        persistData();
    }

    public int getFilterType() {
        return mFilterType;
    }

    public void setFilterType(int value) {
        mFilterType = value;
        persistData();
    }

    public int getFilterFeature() {
        return mFilterFeature;
    }

    public void setFilterFeature(int value) {
        mFilterFeature = value;
        persistData();
    }

    public int getFilterSort() {
        return mFilterSort;
    }

    public void setFilterSort(int value) {
        mFilterSort = value;
        persistData();
    }

    public int getFilterRelevance() {
        return mFilterRelevance;
    }

    public void setFilterRelevance(int value) {
        mFilterRelevance = value;
        persistData();
    }

    private void restoreData() {
        String data = mAppPrefs.getData(SEARCH_DATA);

        String[] split = Helpers.splitData(data);

        // WARN: Don't enable Instant Voice Search
        // Serious bug on Nvidia Shield. Can't type anything with soft keyboard.
        // Other devices probably affected too.
        mIsInstantVoiceSearchEnabled = Helpers.parseBoolean(split, 0, false);
        mSearchOptions = Helpers.parseInt(split, 1, 0);
        mIsFocusOnResultsEnabled = Helpers.parseBoolean(split, 2, true);
        mIsKeyboardAutoShowEnabled = Helpers.parseBoolean(split, 3, false);
        mIsTempBackgroundModeEnabled = Helpers.parseBoolean(split, 4, false);
        //mIsAltSpeechRecognizerEnabled
        mSpeechRecognizerType = Helpers.parseInt(split, 6, SPEECH_RECOGNIZER_SYSTEM);
        mIsTrendingSearchesEnabled = Helpers.parseBoolean(split, 7, true);
        mIsSearchHistoryDisabled = Helpers.parseBoolean(split, 8, false);
        mIsPopularSearchesDisabled = Helpers.parseBoolean(split, 9, false);
        mIsKeyboardFixEnabled = Helpers.parseBoolean(split, 10, false);
        mIsTypingCorrectionDisabled = Helpers.parseBoolean(split, 11, false);
        // FreshTube search calibration: on by default, STANDARD strength, multi-condition on
        mIsCalibrationEnabled = Helpers.parseBoolean(split, 12, true);
        mCalibrationStrength = Helpers.parseInt(split, 13, 1);
        mIsMultiConditionEnabled = Helpers.parseBoolean(split, 14, true);
        mSearchIntent = Helpers.parseInt(split, 15, 0);
        mSearchRankProfile = Helpers.parseInt(split, 16, 0);
        // v34.13/34.17 flat 7-dimension panel: default "any", composite sort, medium relevance
        mFilterSubscriberTier = Helpers.parseInt(split, 17, 0);
        mFilterDate = Helpers.parseInt(split, 18, 0);
        mFilterDuration = Helpers.parseInt(split, 19, 0);
        mFilterType = Helpers.parseInt(split, 20, 0);
        mFilterFeature = Helpers.parseInt(split, 21, 0);
        mFilterSort = Helpers.parseInt(split, 22, 0);
        mFilterRelevance = Helpers.parseInt(split, 23, 1);
    }

    /** Freshtube v34.25: device-local recent search queries for history fallback. */
    public List<String> getLocalSearchHistory() {
        return LocalSearchHistory.decode(mAppPrefs.getData(LOCAL_SEARCH_HISTORY_KEY));
    }

    public void addLocalSearchQuery(String query) {
        if (query == null || query.trim().isEmpty()) {
            return;
        }
        mAppPrefs.setData(LOCAL_SEARCH_HISTORY_KEY,
                LocalSearchHistory.encode(LocalSearchHistory.add(getLocalSearchHistory(), query)));
    }

    public void clearLocalSearchHistory() {
        mAppPrefs.setData(LOCAL_SEARCH_HISTORY_KEY, "");
    }

    private void persistData() {
        mAppPrefs.setData(SEARCH_DATA,
                Helpers.mergeData(mIsInstantVoiceSearchEnabled, mSearchOptions, mIsFocusOnResultsEnabled,
                        mIsKeyboardAutoShowEnabled, mIsTempBackgroundModeEnabled, null, mSpeechRecognizerType,
                        mIsTrendingSearchesEnabled, mIsSearchHistoryDisabled, mIsPopularSearchesDisabled,
                        mIsKeyboardFixEnabled, mIsTypingCorrectionDisabled,
                        mIsCalibrationEnabled, mCalibrationStrength, mIsMultiConditionEnabled,
                        mSearchIntent, mSearchRankProfile,
                        mFilterSubscriberTier, mFilterDate, mFilterDuration,
                        mFilterType, mFilterFeature, mFilterSort, mFilterRelevance));
    }
}
