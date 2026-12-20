package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.locale.LocaleUtility;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs.ProfileChangeListener;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * The set of languages the user can understand. Used by the Home recommendation
 * language pre-filter: a non-music video is kept only when its audio OR one of its
 * subtitle tracks (including auto-translated tracks) supports one of these languages.
 *
 * <p>Languages are lowercase ISO 639-1 codes (e.g. "zh", "en", "ja"). Persisted via
 * {@link AppPrefs} (global, not profile-scoped). When never configured, it is seeded
 * with the current system language so the filter does nothing surprising on a fresh
 * install (system-language videos are understood by definition).</p>
 */
public class PreferredLanguagesData implements ProfileChangeListener {
    private static final String PREFERRED_LANGUAGES_DATA = "preferred_languages_data";
    // Distinguishes "never configured" (seed system language) from "user cleared it on purpose"
    // (keep empty, i.e. language filter off). Without this, clearing all languages would be
    // undone on next launch and a Korean system locale would silently re-enable Korean filtering.
    private static final String PREFERRED_LANGUAGES_CONFIGURED = "preferred_languages_configured";
    @SuppressLint("StaticFieldLeak")
    private static PreferredLanguagesData sInstance;
    private final AppPrefs mPrefs;
    private final TreeSet<String> mLangs = new TreeSet<>();
    private final Runnable mPersistStateInt = this::persistStateInt;
    private final List<PreferredLanguagesListener> mListeners = new ArrayList<>();

    public interface PreferredLanguagesListener {
        void onChanged();
    }

    private PreferredLanguagesData(Context context) {
        mPrefs = AppPrefs.instance(context);
        mPrefs.addListener(this);
        restoreState();
        boolean configured = mPrefs.getBoolean(PREFERRED_LANGUAGES_CONFIGURED, false);
        if (!configured && mLangs.isEmpty()) {
            // Never configured: seed the system language once as a sensible default.
            seedWithSystemLanguage(context);
        }
    }

    public static PreferredLanguagesData instance(Context context) {
        if (sInstance == null) {
            sInstance = new PreferredLanguagesData(context.getApplicationContext());
        }
        return sInstance;
    }

    private void seedWithSystemLanguage(Context context) {
        try {
            String sys = RecommendTimingData.normalizeLang(LocaleUtility.getCurrentLanguage(context));
            if (sys != null) {
                mLangs.add(sys);
                persistState();
            }
        } catch (Exception e) {
            // LocaleUtility may be unavailable in some contexts. Keep the set empty (filter off).
        }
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

    /** Called whenever the user edits the set (including clearing it to zero). */
    private void markConfigured() {
        mPrefs.putBoolean(PREFERRED_LANGUAGES_CONFIGURED, true);
    }

    public boolean contains(String lang) {
        String code = RecommendTimingData.normalizeLang(lang);
        return code != null && mLangs.contains(code);
    }

    public List<String> getAll() {
        return new ArrayList<>(mLangs);
    }

    public boolean isEmpty() {
        return mLangs.isEmpty();
    }

    public int getCount() {
        return mLangs.size();
    }

    private synchronized void restoreState() {
        String data = mPrefs.getProfileData(PREFERRED_LANGUAGES_DATA);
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
        mPrefs.setProfileData(PREFERRED_LANGUAGES_DATA, Helpers.mergeData(mLangs, null));
    }

    public void persistNow() {
        Utils.post(mPersistStateInt);
    }

    public void addListener(PreferredLanguagesListener listener) {
        if (!mListeners.contains(listener)) {
            mListeners.add(listener);
        }
    }

    public void removeListener(PreferredLanguagesListener listener) {
        mListeners.remove(listener);
    }

    private void notifyListeners() {
        for (PreferredLanguagesListener listener : mListeners) {
            listener.onChanged();
        }
    }

    @Override
    public void onProfileChanged() {
        restoreState();
    }
}
