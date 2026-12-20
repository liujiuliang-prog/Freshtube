package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.LangResolver;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs.ProfileChangeListener;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Layer 2 — "video language": the languages the user can understand in speech.
 * Drives the Home recommendation title/audio pre-filter.
 *
 * <p>Default follows the UI language dynamically (layer 1): while the user has
 * never configured this set, {@link #getAll()} returns the current UI language code
 * on every call, so changing the UI language immediately updates it. Once the user
 * adds/removes a language, the set is fixed to their explicit choice and no longer
 * follows the UI language (or a Korean system locale).</p>
 *
 * <p>Languages are lowercase ISO 639-1 codes. Persisted via {@link AppPrefs}
 * (global, not profile-scoped).</p>
 */
public class PreferredLanguagesData implements ProfileChangeListener {
    private static final String PREFERRED_LANGUAGES_DATA = "preferred_languages_data";
    private static final String PREFERRED_LANGUAGES_CONFIGURED = "preferred_languages_configured";
    @SuppressLint("StaticFieldLeak")
    private static PreferredLanguagesData sInstance;
    private final AppPrefs mPrefs;
    private final Context mContext;
    private final TreeSet<String> mLangs = new TreeSet<>();
    private final Runnable mPersistStateInt = this::persistStateInt;
    private final List<PreferredLanguagesListener> mListeners = new ArrayList<>();

    public interface PreferredLanguagesListener {
        void onChanged();
    }

    private PreferredLanguagesData(Context context) {
        mContext = context;
        mPrefs = AppPrefs.instance(context);
        mPrefs.addListener(this);
        restoreState();
    }

    public static PreferredLanguagesData instance(Context context) {
        if (sInstance == null) {
            sInstance = new PreferredLanguagesData(context.getApplicationContext());
        }
        return sInstance;
    }

    private boolean isConfigured() {
        return mPrefs.getBoolean(PREFERRED_LANGUAGES_CONFIGURED, false);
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

    /** Effective set: explicit choice when configured, else dynamic UI-language default. */
    private List<String> effective() {
        if (isConfigured()) {
            return new ArrayList<>(mLangs);
        }
        return new ArrayList<>(LangResolver.videoDefault(LangResolver.uiLanguageCode(mContext)));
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

    /** True when the user has explicitly configured this layer (vs. following default). */
    public boolean isUserConfigured() {
        return isConfigured();
    }

    /** Reset to "follow UI language" default (clears the configured flag + stored set). */
    public void resetToDefault() {
        mLangs.clear();
        mPrefs.putBoolean(PREFERRED_LANGUAGES_CONFIGURED, false);
        persistState();
        notifyListeners();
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
