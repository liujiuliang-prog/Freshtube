package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs.ProfileChangeListener;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Local cache of subscribed channel ids, used to exclude subscribed channels from
 * the regular home recommendation rows (they are shown in the Subscriptions section instead).
 * Persistence mirrors {@link BlockedChannelData}: AppPrefs + profile isolation.
 */
public class SubscribedChannelCache implements ProfileChangeListener {
    private static final String SUBSCRIBED_CHANNEL_CACHE = "subscribed_channel_cache";
    @SuppressLint("StaticFieldLeak")
    private static SubscribedChannelCache sInstance;
    private final AppPrefs mPrefs;
    private final TreeSet<String> mChannelIds = new TreeSet<>();
    private final Runnable mPersistStateInt = this::persistStateInt;

    private SubscribedChannelCache(Context context) {
        mPrefs = AppPrefs.instance(context);
        mPrefs.addListener(this);
        restoreState();
    }

    public static SubscribedChannelCache instance(Context context) {
        if (sInstance == null) {
            sInstance = new SubscribedChannelCache(context.getApplicationContext());
        }
        return sInstance;
    }

    public void add(String channelId) {
        if (Helpers.allNulls(channelId)) {
            return;
        }
        mChannelIds.add(channelId);
        persistState();
    }

    public void remove(String channelId) {
        if (Helpers.allNulls(channelId) || mChannelIds.isEmpty()) {
            return;
        }
        mChannelIds.remove(channelId);
        persistState();
    }

    public void addAll(Set<String> channelIds) {
        if (channelIds == null || channelIds.isEmpty()) {
            return;
        }
        mChannelIds.addAll(channelIds);
        persistState();
    }

    public boolean contains(String channelId) {
        return !Helpers.allNulls(channelId) && mChannelIds.contains(channelId);
    }

    public List<String> getAll() {
        return new ArrayList<>(mChannelIds);
    }

    public int size() {
        return mChannelIds.size();
    }

    public boolean isEmpty() {
        return mChannelIds.isEmpty();
    }

    public void clear() {
        mChannelIds.clear();
        persistState();
    }

    private synchronized void restoreState() {
        String data = mPrefs.getProfileData(SUBSCRIBED_CHANNEL_CACHE);
        String[] split = Helpers.splitData(data);
        mChannelIds.clear();
        mChannelIds.addAll(Helpers.parseList(split, 0, Helpers::parseStr));
    }

    public void persistNow() {
        Utils.post(mPersistStateInt);
    }

    private void persistState() {
        Utils.postDelayed(mPersistStateInt, 10_000);
    }

    private void persistStateInt() {
        mPrefs.setProfileData(SUBSCRIBED_CHANNEL_CACHE, Helpers.mergeData(mChannelIds, null));
    }

    @Override
    public void onProfileChanged() {
        restoreState();
    }
}
