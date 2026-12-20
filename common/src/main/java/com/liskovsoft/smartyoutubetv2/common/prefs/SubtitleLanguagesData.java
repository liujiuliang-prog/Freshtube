package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.LangResolver;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs.ProfileChangeListener;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Layer 3 — "subtitle language": languages whose subtitles the user can read.
 * Used ONLY by the Home recommendation subtitle-track gate (not by the player's
 * subtitle auto-selection).
 *
 * <p>Default follows the upper layers dynamically: while never configured, the
 * effective set is UI language ∪ video language (layer 1 ∪ layer 2), recomputed on
 * every call. Once the user edits it, the set is fixed to their explicit choice.</p>
 *
 * <p>Languages are lowercase ISO 639-1 codes, persisted via {@link AppPrefs}.</p>
 */
public class SubtitleLanguagesData implements ProfileChangeListener {
    private static final String SUBTITLE_LANGUAGES_DATA = "subtitle_languages_data";
    private static final String SUBTITLE_LANGUAGES_CONFIGURED = "subtitle_languages_configured";
    @SuppressLint("StaticFieldLeak")
    private static SubtitleLanguagesData sInstance;
    private final AppPrefs mPrefs;
    private final Context mContext;
    private final TreeSet<String> mLangs = new TreeSet<>();
    private final Runnable mPersistStateInt = this::persistStateInt;
    private final List<SubtitleLanguagesListener> mListeners = new ArrayList<>();

    public interface SubtitleLanguagesListener {
        void onChanged();
    }

    private SubtitleLanguagesData(Context context) {
        mContext = context;
        mPrefs = AppPrefs.instance(context);
        mPrefs.addListener(this);
        restoreState();
    }

    public static SubtitleLanguagesData instance(Context context) {
        if (sInstance == null) {
            sInstance = new SubtitleLanguagesData(context.getApplicationContext());
        }
        return sInstance;
    }

    private boolean isConfigured() {
        return mPrefs.getBoolean(SUBTITLE_LANGUAGES_CONFIGURED, false);
    }

    /**
     * Pure helper (JVM-testable): effective subtitle set when following default.
     */
    public static Set<String> computeDefault(String uiCode, Collection<String> videoLangs) {
        return LangResolver.subtitleDefault(uiCode, videoLangs);
    }

    public void add(String lang) {
        String code = RecommendTimingData.normalizeLang(lang);
        if (code == null) {
            return;
        }
        mLangs.add(code);
        markConfigured();
        persistState();
        notifyListeners();
    }

    public void remove(String lang) {
        String code = RecommendTimingData.normalizeLang(lang);
        if (code == null) {
            return;
        }
        mLangs.remove(code);
        markConfigured();
        persistState();
        notifyListeners();
    }

    private void markConfigured() {
        mPrefs.putBoolean(SUBTITLE_LANGUAGES_CONFIGURED, true);
    }

    /** Effective set: explicit choice when configured, else dynamic UI∪video default. */
    private List<String> effective() {
        if (isConfigured()) {
            return new ArrayList<>(mLangs);
        }
        String uiCode = LangResolver.uiLanguageCode(mContext);
        List<String> videoLangs = PreferredLanguagesData.instance(mContext).getAll();
        return new ArrayList<>(computeDefault(uiCode, videoLangs));
    }

    public boolean contains(String lang) {
        String code = RecommendTimingData.normalizeLang(lang);
        return code != null && effective().contains(code);
    }

    public List<String> getAll() {
        return effective();
    }

    public boolean isEmpty() {
        return effective().isEmpty();
    }

    public int getCount() {
        return effective().size();
    }

    public boolean isUserConfigured() {
        return isConfigured();
    }

    public void resetToDefault() {
        mLangs.clear();
        mPrefs.putBoolean(SUBTITLE_LANGUAGES_CONFIGURED, false);
        persistState();
        notifyListeners();
    }

    private synchronized void restoreState() {
        String data = mPrefs.getProfileData(SUBTITLE_LANGUAGES_DATA);
        String[] split = Helpers.splitData(data);
        mLangs.clear();
        for (String raw : Helpers.parseList(split, 0, Helpers::parseStr)) {
            String code = RecommendTimingData.normalizeLang(raw);
            if (code != null) {
                mLangs.add(code);
            }
        }
    }

    private void persistState() {
        Utils.postDelayed(mPersistStateInt, 10_000);
    }

    private void persistStateInt() {
        mPrefs.setProfileData(SUBTITLE_LANGUAGES_DATA, Helpers.mergeData(mLangs, null));
    }

    public void persistNow() {
        Utils.post(mPersistStateInt);
    }

    public void addListener(SubtitleLanguagesListener listener) {
        if (!mListeners.contains(listener)) {
            mListeners.add(listener);
        }
    }

    public void removeListener(SubtitleLanguagesListener listener) {
        mListeners.remove(listener);
    }

    private void notifyListeners() {
        for (SubtitleLanguagesListener listener : mListeners) {
            listener.onChanged();
        }
    }

    @Override
    public void onProfileChanged() {
        restoreState();
    }
}
