package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs.ProfileChangeListener;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Stores video IDs the user marked as "not interested in this batch". Unlike
 * channel/topic filters, these hide only the exact videos — the row/category stays.
 * Applied on the Home feed by HomeFeedFilter (Rule 1b).
 *
 * <p>Persistence mirrors {@link BlockedTopicData} (AppPrefs + profile isolation).</p>
 */
public class BlockedVideoData implements ProfileChangeListener {
    private static final String BLOCKED_VIDEO_DATA = "blocked_video_data";
    @SuppressLint("StaticFieldLeak")
    private static BlockedVideoData sInstance;
    private final AppPrefs mPrefs;
    private final Set<String> mIds = new HashSet<>();
    private final Runnable mPersistStateInt = this::persistStateInt;
    private final List<BlockedVideoListener> mListeners = new ArrayList<>();

    public interface BlockedVideoListener {
        void onChanged();
    }

    private BlockedVideoData(Context context) {
        mPrefs = AppPrefs.instance(context);
        mPrefs.addListener(this);
        restoreState();
    }

    public static BlockedVideoData instance(Context context) {
        if (sInstance == null) {
            sInstance = new BlockedVideoData(context.getApplicationContext());
        }
        return sInstance;
    }

    public void add(String videoId) {
        if (Helpers.allNulls(videoId)) {
            return;
        }
        mIds.add(videoId.trim());
        persistState();
        notifyListeners();
    }

    public void addAll(Collection<String> videoIds) {
        if (videoIds == null) {
            return;
        }
        for (String id : videoIds) {
            if (!Helpers.allNulls(id)) {
                mIds.add(id.trim());
            }
        }
        persistState();
        notifyListeners();
    }

    public void remove(String videoId) {
        if (Helpers.allNulls(videoId) || mIds.isEmpty()) {
            return;
        }
        mIds.remove(videoId.trim());
        persistState();
        notifyListeners();
    }

    public boolean contains(String videoId) {
        return !Helpers.allNulls(videoId) && mIds.contains(videoId.trim());
    }

    public List<String> getAll() {
        return new ArrayList<>(mIds);
    }

    public int getCount() {
        return mIds.size();
    }

    public boolean isEmpty() {
        return mIds.isEmpty();
    }

    public void clear() {
        mIds.clear();
        persistState();
        notifyListeners();
    }

    private synchronized void restoreState() {
        String data = mPrefs.getProfileData(BLOCKED_VIDEO_DATA);
        String[] split = Helpers.splitData(data);
        mIds.clear();
        mIds.addAll(Helpers.parseList(split, 0, Helpers::parseStr));
    }

    private void persistState() {
        Utils.postDelayed(mPersistStateInt, 10_000);
    }

    private void persistStateInt() {
        mPrefs.setProfileData(BLOCKED_VIDEO_DATA, Helpers.mergeData(mIds, null));
    }

    public void persistNow() {
        Utils.post(mPersistStateInt);
    }

    public void addListener(BlockedVideoListener listener) {
        if (!mListeners.contains(listener)) {
            mListeners.add(listener);
        }
    }

    public void removeListener(BlockedVideoListener listener) {
        mListeners.remove(listener);
    }

    private void notifyListeners() {
        for (BlockedVideoListener listener : mListeners) {
            listener.onChanged();
        }
    }

    @Override
    public void onProfileChanged() {
        restoreState();
    }
}
