package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import com.liskovsoft.mediaserviceinterfaces.MediaItemService;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Freshtube v34.13: resolves channel subscriber counts for the local hard gate.
 *
 * <p>YouTube search results do not carry subscriber counts, so when the user
 * picks a creator tier (10K+ / 100K+), we fetch one representative video's
 * metadata per distinct channel via {@link MediaItemService#getMetadata(String)}
 * (which exposes {@link MediaItemMetadata#getSubscriberCount()}) and cache the
 * parsed number by channelId for the lifetime of the process.</p>
 *
 * <p>Bounded concurrency (4) + short timeout keeps the extra cost small and
 * bounded. Only invoked when a subscriber tier is actually selected; when the
 * tier is "any", zero extra requests are made.</p>
 */
public final class ChannelSubscriberResolver {
    private static final String TAG = ChannelSubscriberResolver.class.getSimpleName();
    private static final int MAX_CHANNELS = 40;
    private static final int CONCURRENCY = 4;
    private static final long TOTAL_TIMEOUT_MS = 4_000L;

    /** channelId -> parsed subscriber count; -1 means hidden/unavailable. */
    private static final Map<String, Long> sCache = new HashMap<>();

    private ChannelSubscriberResolver() {
    }

    /** Resolve subscriber counts for the distinct channels of the given candidates. */
    public static void enrich(List<MediaItem> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        // channelKey -> representative videoId
        Map<String, String> pending = new HashMap<>();
        // channelId -> result slot (to write back into Candidate objects)
        for (MediaItem item : items) {
            if (item == null) {
                continue;
            }
            String channelId = channelKey(item);
            if (channelId != null && !Helpers.allNulls(item.getVideoId())
                    && !sCache.containsKey(channelId) && !pending.containsKey(channelId)) {
                pending.put(channelId, item.getVideoId());
            }
        }
        if (pending.isEmpty()) {
            return;
        }

        List<Map.Entry<String, String>> tasks = new ArrayList<>(pending.entrySet());
        if (tasks.size() > MAX_CHANNELS) {
            tasks = tasks.subList(0, MAX_CHANNELS);
        }

        ExecutorService pool = Executors.newFixedThreadPool(Math.min(CONCURRENCY, tasks.size()));
        try {
            List<Future<Long>> futures = new ArrayList<>();
            for (Map.Entry<String, String> entry : tasks) {
                final String videoId = entry.getValue();
                futures.add(pool.submit(new Callable<Long>() {
                    @Override
                    public Long call() {
                        try {
                            MediaItemService service = MediaServiceManager.instance().getMediaItemService();
                            if (service == null) {
                                return -1L;
                            }
                            MediaItemMetadata meta = service.getMetadata(videoId);
                            return meta != null
                                    ? SearchFilterState.parseSubscriberCount(meta.getSubscriberCount())
                                    : -1L;
                        } catch (Exception e) {
                            Log.w(TAG, "subscriber resolve failed for %s: %s", videoId, e.getMessage());
                            return -1L;
                        }
                    }
                }));
            }
            // One shared deadline for the whole enrichment pass. Using TOTAL_TIMEOUT_MS
            // per future can stack up to 40s (40 channels / 4 workers) and stall search.
            long deadline = System.currentTimeMillis() + TOTAL_TIMEOUT_MS;
            for (int i = 0; i < tasks.size(); i++) {
                String channelId = tasks.get(i).getKey();
                long remaining = deadline - System.currentTimeMillis();
                try {
                    long subs = remaining > 0
                            ? futures.get(i).get(remaining, TimeUnit.MILLISECONDS)
                            : -1L;
                    sCache.put(channelId, subs);
                } catch (Exception e) {
                    sCache.put(channelId, -1L);
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** Cached subscriber count for a channel, or -1 if unknown/not yet resolved. */
    public static long get(String channelId) {
        Long value = channelId != null ? sCache.get(channelId) : null;
        return value != null ? value : -1L;
    }

    /** Clear in-memory cache (e.g. on account switch). */
    public static void clear() {
        sCache.clear();
    }

    /** Stable key for a channel: channelId first, else author name. */
    private static String channelKey(MediaItem item) {
        if (!Helpers.allNulls(item.getChannelId())) {
            return item.getChannelId();
        }
        return Helpers.allNulls(item.getAuthor()) ? null : item.getAuthor();
    }

    /** Distinct channel keys present in the pool (for tests/diagnostics). */
    public static Set<String> distinctChannels(List<MediaItem> items) {
        Set<String> out = new HashSet<>();
        if (items != null) {
            for (MediaItem item : items) {
                if (item != null) {
                    String key = channelKey(item);
                    if (key != null) {
                        out.add(key);
                    }
                }
            }
        }
        return out;
    }
}
