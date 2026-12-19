package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import android.content.Context;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.R;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Local channel-to-topic lookup table for SmartTube-JL P1 semantic de-duplication.
 *
 * Reads a pre-generated, versioned tag file from res/raw/channel_topics.txt that is
 * produced OFFLINE by tools/topic_tagger/tag_channels.py (Gemini). No network, no AI,
 * no key at runtime — the TV client only does a local map lookup.
 *
 * File format (one channel per line, '#' lines ignored):
 *   # schema_version=1
 *   channelId<TAB>topic1,topic2,topic3
 */
public class ChannelTopicTable {
    private static final String TAG = "ChannelTopicTable";
    private static ChannelTopicTable sInstance;

    private final Map<String, List<String>> mTopicsByChannel = new HashMap<>();

    private ChannelTopicTable(Context context) {
        load(context);
    }

    public static synchronized ChannelTopicTable instance(Context context) {
        if (sInstance == null) {
            sInstance = new ChannelTopicTable(context != null ? context.getApplicationContext() : null);
        }
        return sInstance;
    }

    private void load(Context context) {
        if (context == null) {
            return;
        }
        InputStream in = null;
        try {
            in = context.getResources().openRawResource(R.raw.channel_topics);
            String content = Helpers.toString(in);
            if (Helpers.allNulls(content)) {
                return;
            }
            String[] lines = content.split("\\r?\\n");
            for (String line : lines) {
                if (line == null || line.trim().isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split("\t");
                if (parts.length < 2) {
                    continue;
                }
                String channelId = parts[0].trim();
                String[] rawTopics = parts[1].split(",");
                List<String> topics = new ArrayList<>();
                for (String topic : rawTopics) {
                    if (!Helpers.allNulls(topic)) {
                        topics.add(topic.trim());
                    }
                }
                if (!topics.isEmpty()) {
                    mTopicsByChannel.put(channelId, Collections.unmodifiableList(topics));
                }
            }
        } catch (Exception e) {
            // Missing or malformed tag file must never break the home feed.
            android.util.Log.e(TAG, "load error: " + e.getMessage());
        } finally {
            closeQuietly(in);
        }
    }

    private static void closeQuietly(InputStream in) {
        if (in == null) {
            return;
        }
        try {
            in.close();
        } catch (Exception ignored) {
        }
    }

    /** All topic tags for a channel, or an empty list if unknown. */
    public List<String> getTopics(String channelId) {
        if (Helpers.allNulls(channelId)) {
            return Collections.emptyList();
        }
        List<String> topics = mTopicsByChannel.get(channelId);
        return topics != null ? topics : Collections.emptyList();
    }

    /** The primary (first) topic tag, used for frequency capping. Null if unknown. */
    public String getPrimaryTopic(String channelId) {
        List<String> topics = getTopics(channelId);
        return topics.isEmpty() ? null : topics.get(0);
    }

    public boolean isEmpty() {
        return mTopicsByChannel.isEmpty();
    }
}
