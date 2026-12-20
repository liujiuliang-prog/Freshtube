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
 * Stores HOME row/category titles the user asked not to be recommended anymore
 * ("dislike this category"). A row is dropped entirely when its title matches
 * one of these entries — this is a row-level filter, distinct from the per-video
 * keyword filter in {@link BlockedTopicData}.
 *
 * Only applied on the Home feed by HomeFeedFilter; Subscriptions/Search are not
 * affected. Persistence mirrors {@link BlockedChannelData} / {@link BlockedTopicData}
 * (AppPrefs + per-profile isolation).
 */
public class BlockedGroupData implements ProfileChangeListener {
    private static final String BLOCKED_GROUP_DATA = "blocked_group_data";
    @SuppressLint("StaticFieldLeak")
    private static BlockedGroupData sInstance;
    private final AppPrefs mPrefs;
    private final TreeSet<String> mGroups = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final Runnable mPersistStateInt = this::persistStateInt;
    private final List<BlockedGroupListener> mListeners = new ArrayList<>();

    public interface BlockedGroupListener {
        void onChanged();
    }

    private BlockedGroupData(Context context) {
        mPrefs = AppPrefs.instance(context);
        mPrefs.addListener(this);
        restoreState();
    }

    public static BlockedGroupData instance(Context context) {
        if (sInstance == null) {
            sInstance = new BlockedGroupData(context.getApplicationContext());
        }
        return sInstance;
    }

    public void addGroup(String group) {
        if (Helpers.allNulls(group) || group.trim().isEmpty()) {
            return;
        }
        mGroups.add(group.trim());
        persistState();
        notifyListeners();
    }

    public void removeGroup(String group) {
        if (Helpers.allNulls(group) || mGroups.isEmpty()) {
            return;
        }
        mGroups.remove(group.trim());
        persistState();
        notifyListeners();
    }

    /**
     * Whether the given row title is an exact (case-insensitive, trimmed) match
     * of a blocked category. Exact match avoids accidentally hiding unrelated
     * rows whose title merely contains the blocked words.
     */
    public boolean contains(String groupTitle) {
        if (mGroups.isEmpty()) {
            return false;
        }
        for (String group : mGroups) {
            if (matchesGroupTitle(group, groupTitle)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Pure helper: exact, case-insensitive, trimmed match between a stored blocked
     * category and a row title. Kept static/package-visible for JVM unit tests.
     */
    static boolean matchesGroupTitle(String blockedGroup, String rowTitle) {
        if (Helpers.allNulls(blockedGroup) || Helpers.allNulls(rowTitle)) {
            return false;
        }
        String group = blockedGroup.trim();
        String title = rowTitle.trim();
        return !group.isEmpty() && group.equalsIgnoreCase(title);
    }

    public List<String> getGroups() {
        return new ArrayList<>(mGroups);
    }

    public int getCount() {
        return mGroups.size();
    }

    public boolean isEmpty() {
        return mGroups.isEmpty();
    }

    public void clear() {
        mGroups.clear();
        persistState();
        notifyListeners();
    }

    private synchronized void restoreState() {
        String data = mPrefs.getProfileData(BLOCKED_GROUP_DATA);
        String[] split = Helpers.splitData(data);
        mGroups.clear();
        mGroups.addAll(Helpers.parseList(split, 0, Helpers::parseStr));
    }

    public void persistNow() {
        Utils.post(mPersistStateInt);
    }

    private void persistState() {
        Utils.postDelayed(mPersistStateInt, 10_000);
    }

    private void persistStateInt() {
        mPrefs.setProfileData(BLOCKED_GROUP_DATA, Helpers.mergeData(mGroups, null));
    }

    public void addListener(BlockedGroupListener listener) {
        if (!mListeners.contains(listener)) {
            mListeners.add(listener);
        }
    }

    public void removeListener(BlockedGroupListener listener) {
        mListeners.remove(listener);
    }

    private void notifyListeners() {
        for (BlockedGroupListener listener : mListeners) {
            listener.onChanged();
        }
    }

    @Override
    public void onProfileChanged() {
        restoreState();
    }
}
