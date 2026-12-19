package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs.ProfileChangeListener;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Stores topic keywords the user explicitly asked not to be recommended anymore.
 * Mirrors {@link BlockedChannelData} persistence approach (AppPrefs + profile isolation).
 */
public class BlockedTopicData implements ProfileChangeListener {
    private static final String BLOCKED_TOPIC_DATA = "blocked_topic_data";
    @SuppressLint("StaticFieldLeak")
    private static BlockedTopicData sInstance;
    private final AppPrefs mPrefs;
    private final TreeSet<String> mTopics = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final Runnable mPersistStateInt = this::persistStateInt;
    private final List<BlockedTopicListener> mListeners = new ArrayList<>();

    public interface BlockedTopicListener {
        void onChanged();
    }

    private BlockedTopicData(Context context) {
        mPrefs = AppPrefs.instance(context);
        mPrefs.addListener(this);
        restoreState();
    }

    public static BlockedTopicData instance(Context context) {
        if (sInstance == null) {
            sInstance = new BlockedTopicData(context.getApplicationContext());
        }

        return sInstance;
    }

    public void addTopic(String topic) {
        if (Helpers.allNulls(topic) || topic.trim().isEmpty()) {
            return;
        }
        mTopics.add(topic.trim());
        persistState();
        notifyListeners();
    }

    public void removeTopic(String topic) {
        if (Helpers.allNulls(topic) || mTopics.isEmpty()) {
            return;
        }
        mTopics.remove(topic.trim());
        persistState();
        notifyListeners();
    }

    /**
     * Whether any blocked topic keyword appears in the given text (case-insensitive).
     */
    public boolean contains(String text) {
        if (Helpers.allNulls(text) || mTopics.isEmpty()) {
            return false;
        }
        String lower = text.toLowerCase();
        for (String topic : mTopics) {
            if (!Helpers.allNulls(topic) && !topic.isEmpty() && lower.contains(topic.toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    public List<String> getTopics() {
        return new ArrayList<>(mTopics);
    }

    public int getCount() {
        return mTopics.size();
    }

    public boolean isEmpty() {
        return mTopics.isEmpty();
    }

    public void clear() {
        mTopics.clear();
        persistState();
        notifyListeners();
    }

    private synchronized void restoreState() {
        String data = mPrefs.getProfileData(BLOCKED_TOPIC_DATA);
        String[] split = Helpers.splitData(data);
        mTopics.clear();
        mTopics.addAll(Helpers.parseList(split, 0, Helpers::parseStr));
    }

    public void persistNow() {
        Utils.post(mPersistStateInt);
    }

    private void persistState() {
        Utils.postDelayed(mPersistStateInt, 10_000);
    }

    private void persistStateInt() {
        mPrefs.setProfileData(BLOCKED_TOPIC_DATA, Helpers.mergeData(mTopics, null));
    }

    public void addListener(BlockedTopicListener listener) {
        if (!mListeners.contains(listener)) {
            mListeners.add(listener);
        }
    }

    public void removeListener(BlockedTopicListener listener) {
        mListeners.remove(listener);
    }

    private void notifyListeners() {
        for (BlockedTopicListener listener : mListeners) {
            listener.onChanged();
        }
    }

    @Override
    public void onProfileChanged() {
        restoreState();
    }
}
