package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.TextUtils;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs.ProfileChangeListener;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.SubtypeRule;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Persists fine-grained "big category × sub-type" recommendation preferences.
 *
 * <p>A rule such as (scope="足球", subtype="集锦", mode=BLOCK) hides only football
 * highlight videos, while league / World Cup videos of the same scope stay. A
 * BOOST rule gives matching videos a soft ranking boost (never hides). This is
 * the precise alternative to the coarse single-keyword {@link BlockedTopicData}.</p>
 *
 * <p>Persistence mirrors {@link BlockedTopicData} (AppPrefs + per-profile
 * isolation) but stores a JSON array of rules. All match/query logic is exposed
 * as static helpers over a plain {@code List<SubtypeRule>} so it is JVM-testable
 * without Android.</p>
 */
public class SubtypePreferenceData implements ProfileChangeListener {
    private static final String SUBTYPE_PREFS = "subtype_prefs";
    @SuppressLint("StaticFieldLeak")
    private static SubtypePreferenceData sInstance;
    private final AppPrefs mPrefs;
    private final List<SubtypeRule> mRules = new ArrayList<>();
    private final Runnable mPersistStateInt = this::persistStateInt;
    private final List<Listener> mListeners = new ArrayList<>();

    public interface Listener {
        void onChanged();
    }

    private SubtypePreferenceData(Context context) {
        mPrefs = AppPrefs.instance(context);
        mPrefs.addListener(this);
        restoreState();
    }

    public static SubtypePreferenceData instance(Context context) {
        if (sInstance == null) {
            sInstance = new SubtypePreferenceData(context.getApplicationContext());
        }
        return sInstance;
    }

    // ----------------------- mutation -----------------------

    public void add(String scope, String subtype, int mode) {
        if (TextUtils.isEmpty(scope) || TextUtils.isEmpty(subtype)) {
            return;
        }
        SubtypeRule rule = new SubtypeRule(scope.trim(), subtype.trim(), mode);
        mRules.remove(rule); // dedupe by key
        mRules.add(rule);
        persistState();
        notifyListeners();
    }

    public void remove(String scope, String subtype, int mode) {
        mRules.remove(new SubtypeRule(scope, subtype, mode));
        persistState();
        notifyListeners();
    }

    /** Toggle a rule by key. Returns true if it now exists. */
    public boolean toggle(String scope, String subtype, int mode) {
        SubtypeRule rule = new SubtypeRule(scope, subtype, mode);
        boolean nowExists;
        if (mRules.remove(rule)) {
            nowExists = false;
        } else {
            mRules.add(rule);
            nowExists = true;
        }
        persistState();
        notifyListeners();
        return nowExists;
    }

    public boolean contains(String scope, String subtype, int mode) {
        return mRules.contains(new SubtypeRule(scope, subtype, mode));
    }

    public void clear() {
        mRules.clear();
        persistState();
        notifyListeners();
    }

    public List<SubtypeRule> getRules() {
        return new ArrayList<>(mRules);
    }

    public boolean isEmpty() {
        return mRules.isEmpty();
    }

    // ----------------------- query (instance) -----------------------

    public boolean isBlocked(String title, String author) {
        return isBlocked(mRules, title, author);
    }

    public boolean isBoosted(String title, String author) {
        return isBoosted(mRules, title, author);
    }

    // ----------------------- query (static, JVM-testable) -----------------------

    /**
     * True when any BLOCK rule matches both title and author (AND within a rule).
     * Empty rule list / blank text never matches.
     */
    public static boolean isBlocked(List<SubtypeRule> rules, String title, String author) {
        return matchesAny(rules, title, author, SubtypeRule.MODE_BLOCK);
    }

    /** True when any BOOST rule matches both title and author. */
    public static boolean isBoosted(List<SubtypeRule> rules, String title, String author) {
        return matchesAny(rules, title, author, SubtypeRule.MODE_BOOST);
    }

    private static boolean matchesAny(List<SubtypeRule> rules, String title, String author, int mode) {
        if (rules == null || rules.isEmpty()) {
            return false;
        }
        for (SubtypeRule rule : rules) {
            if (rule == null || rule.mode != mode) {
                continue;
            }
            if (rule.matches(title, author)) {
                return true;
            }
        }
        return false;
    }

    /** Group rules by scope for display in settings, preserving insertion order. */
    public static Map<String, List<SubtypeRule>> groupByScope(List<SubtypeRule> rules) {
        Map<String, List<SubtypeRule>> grouped = new LinkedHashMap<>();
        if (rules == null) {
            return grouped;
        }
        for (SubtypeRule rule : rules) {
            if (rule == null || TextUtils.isEmpty(rule.scope)) {
                continue;
            }
            List<SubtypeRule> list = grouped.get(rule.scope);
            if (list == null) {
                list = new ArrayList<>();
                grouped.put(rule.scope, list);
            }
            list.add(rule);
        }
        return grouped;
    }

    // ----------------------- persistence -----------------------

    private synchronized void restoreState() {
        mRules.clear();
        String data = mPrefs.getProfileData(SUBTYPE_PREFS);
        if (Helpers.allNulls(data)) {
            return;
        }
        try {
            JSONArray arr = new JSONArray(data);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String scope = o.optString("scope", null);
                String subtype = o.optString("subtype", null);
                int mode = o.optInt("mode", SubtypeRule.MODE_BLOCK);
                if (!TextUtils.isEmpty(scope) && !TextUtils.isEmpty(subtype)) {
                    mRules.add(new SubtypeRule(scope, subtype, mode));
                }
            }
        } catch (JSONException e) {
            // Corrupt data: start empty rather than crash the feed.
            mRules.clear();
        }
    }

    private void persistState() {
        Utils.postDelayed(mPersistStateInt, 10_000);
    }

    private void persistStateInt() {
        mPrefs.setProfileData(SUBTYPE_PREFS, toJson(mRules));
    }

    public void persistNow() {
        Utils.post(mPersistStateInt);
    }

    /** Serialize rules to JSON. Static + Android-JSON-free string building for testability. */
    static String toJson(List<SubtypeRule> rules) {
        JSONArray arr = new JSONArray();
        for (SubtypeRule rule : rules) {
            JSONObject o = new JSONObject();
            try {
                o.put("scope", rule.scope);
                o.put("subtype", rule.subtype);
                o.put("mode", rule.mode);
                arr.put(o);
            } catch (JSONException ignored) {
            }
        }
        return arr.toString();
    }

    public void addListener(Listener listener) {
        if (!mListeners.contains(listener)) {
            mListeners.add(listener);
        }
    }

    public void removeListener(Listener listener) {
        mListeners.remove(listener);
    }

    private void notifyListeners() {
        for (Listener listener : mListeners) {
            listener.onChanged();
        }
    }

    @Override
    public void onProfileChanged() {
        restoreState();
    }
}
