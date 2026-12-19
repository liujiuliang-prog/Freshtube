package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import com.liskovsoft.smartyoutubetv2.common.misc.recommend.FeedRankingEngine;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.RankedVideo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Local persistence for the FreshQueue ranking engine. Gson is not exposed to the
 * common module, so Android's built-in org.json is used. All data stays on device
 * (zero server cost) via {@link AppPrefs}.
 *
 * Stores two things:
 *  1. per-video engagement state (exposure / open / cooldown / intent tags)
 *  2. engine config (all tunables, so settings can change them without a rebuild)
 */
public class RecommendStateData {
    private static final String KEY_VIDEO_STATES = "recommend_video_states";
    private static final String KEY_CONFIG = "recommend_engine_config";

    @SuppressLint("StaticFieldLeak")
    private static RecommendStateData sInstance;
    private final AppPrefs mPrefs;

    private RecommendStateData(Context context) {
        mPrefs = AppPrefs.instance(context.getApplicationContext());
    }

    public static synchronized RecommendStateData instance(Context context) {
        if (sInstance == null) {
            sInstance = new RecommendStateData(context);
        }
        return sInstance;
    }

    // ---- Config persistence ----

    public FeedRankingEngine.Config getConfig() {
        FeedRankingEngine.Config cfg = new FeedRankingEngine.Config();
        String json = mPrefs.getString(KEY_CONFIG, null);
        if (json == null || json.isEmpty()) {
            return cfg;
        }
        try {
            JSONObject o = new JSONObject(json);
            cfg.windowMs = o.optLong("windowMs", cfg.windowMs);
            cfg.penaltyFactor = o.optDouble("penaltyFactor", cfg.penaltyFactor);
            cfg.cooldownThreshold = o.optInt("cooldownThreshold", cfg.cooldownThreshold);
            cfg.cooldownMs = o.optLong("cooldownMs", cfg.cooldownMs);
            cfg.maxAuthorPerPage = o.optInt("maxAuthorPerPage", cfg.maxAuthorPerPage);
            cfg.thresholdDays = o.optInt("thresholdDays", cfg.thresholdDays);
            cfg.hideExpired = o.optBoolean("hideExpired", cfg.hideExpired);
            cfg.evergreenHalfLifeDays = o.optDouble("evergreenHalfLifeDays", cfg.evergreenHalfLifeDays);
            cfg.boostMs = o.optLong("boostMs", cfg.boostMs);
            cfg.boost = o.optDouble("boost", cfg.boost);
            cfg.observeMs = o.optLong("observeMs", cfg.observeMs);
            cfg.promoteOpenCount = o.optInt("promoteOpenCount", cfg.promoteOpenCount);
        } catch (JSONException e) {
            // corrupt config -> fall back to defaults
        }
        return cfg;
    }

    public void saveConfig(FeedRankingEngine.Config cfg) {
        try {
            JSONObject o = new JSONObject();
            o.put("windowMs", cfg.windowMs);
            o.put("penaltyFactor", cfg.penaltyFactor);
            o.put("cooldownThreshold", cfg.cooldownThreshold);
            o.put("cooldownMs", cfg.cooldownMs);
            o.put("maxAuthorPerPage", cfg.maxAuthorPerPage);
            o.put("thresholdDays", cfg.thresholdDays);
            o.put("hideExpired", cfg.hideExpired);
            o.put("evergreenHalfLifeDays", cfg.evergreenHalfLifeDays);
            o.put("boostMs", cfg.boostMs);
            o.put("boost", cfg.boost);
            o.put("observeMs", cfg.observeMs);
            o.put("promoteOpenCount", cfg.promoteOpenCount);
            mPrefs.putString(KEY_CONFIG, o.toString());
        } catch (JSONException e) {
            // ignore
        }
    }

    // ---- Per-video engagement state ----

    /** Load persisted engagement state onto a freshly built video. */
    public void applyState(RankedVideo v) {
        if (v == null || v.id == null) {
            return;
        }
        Map<String, RankedVideo> states = loadStates();
        RankedVideo saved = states.get(v.id);
        if (saved == null) {
            return;
        }
        v.exposureCount = saved.exposureCount;
        v.lastSeenAt = saved.lastSeenAt;
        v.openCount = saved.openCount;
        v.lastOpenedAt = saved.lastOpenedAt;
        v.cooldownUntil = saved.cooldownUntil;
        v.ingestedAt = saved.ingestedAt;
        v.tags = saved.tags;
    }

    /** Persist just the engagement fields of a video. */
    public void saveState(RankedVideo v) {
        if (v == null || v.id == null) {
            return;
        }
        Map<String, RankedVideo> states = loadStates();
        states.put(v.id, copyState(v));
        writeStates(states);
    }

    /** Add a temp intent tag for a keyword (search-triggered). */
    public void addTempIntent(String keyword, long now) {
        if (keyword == null || keyword.trim().isEmpty()) {
            return;
        }
        Map<String, RankedVideo> states = loadStates();
        for (RankedVideo v : states.values()) {
            boolean hit = (v.title != null && v.title.toLowerCase().contains(keyword.toLowerCase()))
                    || (v.author != null && v.author.toLowerCase().contains(keyword.toLowerCase()));
            if (hit) {
                boolean exists = false;
                for (RankedVideo.Tag t : v.tags) {
                    if (t != null && RankedVideo.Tag.KIND_TEMP.equals(t.kind) && keyword.equals(t.value)) {
                        exists = true;
                        break;
                    }
                }
                if (!exists) {
                    v.tags.add(new RankedVideo.Tag(keyword, RankedVideo.Tag.KIND_TEMP, now, 0));
                }
            }
        }
        writeStates(states);
    }

    /** Record that a video was opened, by id alone (convenience for playback entry). */
    public void recordOpenById(String videoId, long now) {
        if (videoId == null) {
            return;
        }
        Map<String, RankedVideo> states = loadStates();
        RankedVideo v = states.get(videoId);
        if (v == null) {
            v = new RankedVideo(videoId);
            v.ingestedAt = now;
        }
        v.openCount++;
        v.lastOpenedAt = now;
        // Opening a video that carries a temp intent counts toward that intent's
        // promotion (spec: opened >=2 times within 3 days -> permanent).
        for (RankedVideo.Tag t : v.tags) {
            if (t != null && RankedVideo.Tag.KIND_TEMP.equals(t.kind)) {
                t.openCount++;
            }
        }
        states.put(videoId, v);
        writeStates(states);
    }

    /** Mark an intent as followed -> promotes all temp tags on matching videos. */
    public void recordFollow(String author, long now) {
        Map<String, RankedVideo> states = loadStates();
        for (RankedVideo v : states.values()) {
            if (author != null && author.equals(v.author)) {
                for (RankedVideo.Tag t : v.tags) {
                    if (t != null && RankedVideo.Tag.KIND_TEMP.equals(t.kind)) {
                        t.kind = RankedVideo.Tag.KIND_PERMANENT;
                    }
                }
            }
        }
        writeStates(states);
    }

    /** Run intent lifecycle + 30-day TTL purge over all stored states. */
    public void runMaintenance(long now) {
        FeedRankingEngine.Config cfg = getConfig();
        Map<String, RankedVideo> states = loadStates();
        List<RankedVideo> all = new ArrayList<>(states.values());
        FeedRankingEngine.processIntentLifecycle(all, now, cfg, false);

        Map<String, RankedVideo> kept = new HashMap<>();
        for (RankedVideo v : all) {
            long age = v.ingestedAt > 0 ? now - v.ingestedAt : 0;
            if (age >= 0 && age < 30L * FeedRankingEngine.DAY_MS) {
                kept.put(v.id, v);
            }
        }
        writeStates(kept);
    }

    // ---- JSON helpers ----

    private Map<String, RankedVideo> loadStates() {
        Map<String, RankedVideo> result = new HashMap<>();
        String json = mPrefs.getString(KEY_VIDEO_STATES, null);
        if (json == null || json.isEmpty()) {
            return result;
        }
        try {
            JSONObject root = new JSONObject(json);
            JSONArray arr = root.optJSONArray("videos");
            if (arr == null) {
                return result;
            }
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String id = o.optString("id", null);
                if (id == null) {
                    continue;
                }
                RankedVideo v = new RankedVideo(id);
                v.exposureCount = o.optInt("exposureCount");
                v.lastSeenAt = o.optLong("lastSeenAt", -1);
                v.openCount = o.optInt("openCount");
                v.lastOpenedAt = o.optLong("lastOpenedAt", -1);
                v.cooldownUntil = o.optLong("cooldownUntil");
                v.ingestedAt = o.optLong("ingestedAt");
                JSONArray tags = o.optJSONArray("tags");
                if (tags != null) {
                    for (int j = 0; j < tags.length(); j++) {
                        JSONObject t = tags.getJSONObject(j);
                        v.tags.add(new RankedVideo.Tag(
                                t.optString("value"),
                                t.optString("kind", RankedVideo.Tag.KIND_PERMANENT),
                                t.optLong("createdAt"),
                                t.optInt("openCount")));
                    }
                }
                result.put(id, v);
            }
        } catch (JSONException e) {
            // corrupt state -> start fresh
        }
        return result;
    }

    private void writeStates(Map<String, RankedVideo> states) {
        try {
            JSONArray arr = new JSONArray();
            for (RankedVideo v : states.values()) {
                JSONObject o = new JSONObject();
                o.put("id", v.id);
                o.put("exposureCount", v.exposureCount);
                o.put("lastSeenAt", v.lastSeenAt);
                o.put("openCount", v.openCount);
                o.put("lastOpenedAt", v.lastOpenedAt);
                o.put("cooldownUntil", v.cooldownUntil);
                o.put("ingestedAt", v.ingestedAt);
                JSONArray tags = new JSONArray();
                for (RankedVideo.Tag t : v.tags) {
                    if (t == null) {
                        continue;
                    }
                    JSONObject to = new JSONObject();
                    to.put("value", t.value);
                    to.put("kind", t.kind);
                    to.put("createdAt", t.createdAt);
                    to.put("openCount", t.openCount);
                    tags.put(to);
                }
                o.put("tags", tags);
                arr.put(o);
            }
            JSONObject root = new JSONObject();
            root.put("videos", arr);
            mPrefs.putString(KEY_VIDEO_STATES, root.toString());
        } catch (JSONException e) {
            // ignore
        }
    }

    private static RankedVideo copyState(RankedVideo src) {
        RankedVideo v = new RankedVideo(src.id);
        v.exposureCount = src.exposureCount;
        v.lastSeenAt = src.lastSeenAt;
        v.openCount = src.openCount;
        v.lastOpenedAt = src.lastOpenedAt;
        v.cooldownUntil = src.cooldownUntil;
        v.ingestedAt = src.ingestedAt;
        v.tags = src.tags;
        return v;
    }
}
