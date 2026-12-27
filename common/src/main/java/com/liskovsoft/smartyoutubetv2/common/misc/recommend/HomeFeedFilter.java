package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import android.content.Context;

import com.liskovsoft.mediaserviceinterfaces.ChannelGroupService;
import com.liskovsoft.mediaserviceinterfaces.ServiceManager;
import com.liskovsoft.mediaserviceinterfaces.data.ItemGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.service.VideoStateService;
import com.liskovsoft.smartyoutubetv2.common.prefs.BlockedChannelData;
import com.liskovsoft.smartyoutubetv2.common.prefs.BlockedGroupData;
import com.liskovsoft.smartyoutubetv2.common.prefs.BlockedTopicData;
import com.liskovsoft.smartyoutubetv2.common.prefs.BlockedVideoData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PreferredLanguagesData;
import com.liskovsoft.smartyoutubetv2.common.prefs.RecommendStateData;
import com.liskovsoft.smartyoutubetv2.common.prefs.SubtitleLanguagesData;
import com.liskovsoft.smartyoutubetv2.common.prefs.RecommendTimingData;
import com.liskovsoft.smartyoutubetv2.common.prefs.SubtypePreferenceData;
import com.liskovsoft.smartyoutubetv2.common.prefs.SubscribedChannelCache;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * SmartTube-JL local recommendation rules layer.
 *
 * Runs on the whole home feed (all rows) right before rendering, on top of YouTube's
 * native recommendations. No AI, no changes to YouTube's algorithm — purely local
 * filtering / de-duplication / frequency capping.
 *
 * Row-level rule (runs first):
 *  0. Drop an entire row when the user disliked its category (BlockedGroupData),
 *     matched by exact row title. Applies to Home only.
 *
 * P0 rules (in order):
 *  1. Drop already-watched videos
 *  1b. Drop videos explicitly hidden by "not interested in this batch" (BlockedVideoData)
 *  2. Drop videos from blocked channels
 *  3. Drop videos matching blocked topic keywords
 *  3c. Drop videos matching a fine-grained BLOCK rule (big category × sub-type),
 *      e.g. football + highlights — without dropping league / World Cup videos
 *  4. Drop videos from subscribed channels (regular + grouped subscriptions)
 *  5. Global video-id de-duplication across all rows
 *  6. Cap each channel to at most MAX_CHANNEL_PER_HOME videos across the whole home feed,
 *     keyed by channelId AND by channel display name (author) so a channel with a
 *     missing channelId or several channel ids sharing one author can't flood the feed
 *
 * P1 rule (added on top, purely local):
 *  7. Cross-channel semantic de-dup: cap each offline-tagged topic to at most
 *     MAX_TOPIC_PER_HOME videos across the whole home feed. Videos from different
 *     channels that share the same topic tag (e.g. multiple uploads of the same
 *     artist) are therefore limited together. Uses ChannelTopicTable (pre-generated,
 *     no AI / no network / no key at runtime).
 *
 * P2 rules (timing, purely local, configurable via RecommendTimingData):
 *  8. Freshness: drop videos published longer than the appreciation period
 *     (default 30 days) ago. Unknown publication date is kept (no false drops).
 *  9. Sleep content at night only: drop sleep/ASMR/white-noise style videos
 *     outside the night window (default 21:00–07:00). Both run BEFORE the
 *     de-dup / frequency-cap counters so filtered videos don't consume slots.
 * 10. Preferred language (3-layer model): title script is checked against layer 2
 *     (video language); when the title can't be resolved, subtitle tracks are checked
 *     against layer 3 (subtitle language). Music is exempt. Defaults dynamically follow
 *     the UI language (layer 1) and video language respectively. The feed API has no
 *     language field, so this is conservative: unknown/ambiguous titles are kept and
 *     Latin scripts are never filtered. Also runs before de-dup / frequency caps.
 *
 * Rows emptied by filtering are removed. Missing content is never back-filled.
 *
 * FreshQueue ranking engine (spec v0.1): after the hard filters above, every row
 * is re-scored and re-ordered by {@link FeedRankingEngine} using local persisted
 * state ({@link RecommendStateData}). This adds de-dup/anti-flood, evergreen vs
 * time-sensitive freshness tiers, and one-shot search-intent weighting — all
 * computed locally with zero server cost. Hard-filtered entries are removed first
 * so they don't consume ranking slots. Videos matching a BOOST subtype rule get a
 * mild soft ranking lift (never hidden).
 */
public class HomeFeedFilter {
    private static final int MAX_CHANNEL_PER_HOME = 2;
    private static final int MAX_TOPIC_PER_HOME = 3;

    /** Freshtube v34.25: session-wide video-id dedupe shared by initial load and continuations. */
    private static final HomeFeedDedupeSession sDedupeSession = new HomeFeedDedupeSession();

    /** Reset the session-wide de-dup set (account switch / pull-to-refresh / Home re-entry). */
    public static void resetHomeSession() {
        sDedupeSession.reset(System.currentTimeMillis());
    }

    /**
     * Freshtube v34.25: apply session-wide video-id de-duplication to a single
     * continuation row loaded by {@code BrowsePresenter.continueGroup()} (which
     * otherwise bypasses {@link #filter()} entirely). Also drops watched / blocked
     * videos so continuations stay consistent with the first page.
     */
    public static void filterContinuation(Context context, MediaGroup mediaGroup) {
        if (context == null || mediaGroup == null) {
            return;
        }
        List<MediaItem> items = mediaGroup.getMediaItems();
        if (items == null || items.isEmpty()) {
            return;
        }
        final Set<String> watchedIds = collectWatchedIds(context);
        final BlockedChannelData blockedChannels = BlockedChannelData.instance(context);
        final BlockedTopicData blockedTopics = BlockedTopicData.instance(context);
        final BlockedVideoData blockedVideos = BlockedVideoData.instance(context);
        final long now = System.currentTimeMillis();
        Helpers.removeIf(items, item -> {
            if (item == null) {
                return true;
            }
            String videoId = item.getVideoId();
            if (!Helpers.allNulls(videoId) && watchedIds.contains(videoId)) {
                return true;
            }
            if (blockedVideos != null && blockedVideos.contains(videoId)) {
                return true;
            }
            if (blockedChannels.containsChannel(item.getChannelId(), item.getAuthor())) {
                return true;
            }
            if (blockedTopics.contains(item.getTitle()) || blockedTopics.contains(item.getAuthor())) {
                return true;
            }
            return sDedupeSession.claim(videoId, now);
        });
    }

    /**
     * Apply all P0 rules to the home feed in place.
     */
    public static void filter(Context context, List<MediaGroup> mediaGroups) {
        if (context == null || mediaGroups == null || mediaGroups.isEmpty()) {
            return;
        }

        final long now = System.currentTimeMillis();
        final Set<String> watchedIds = collectWatchedIds(context);
        final BlockedChannelData blockedChannels = BlockedChannelData.instance(context);
        final BlockedTopicData blockedTopics = BlockedTopicData.instance(context);
        final BlockedGroupData blockedGroups = BlockedGroupData.instance(context);
        final BlockedVideoData blockedVideos = BlockedVideoData.instance(context);
        final Set<String> subscribedIds = collectSubscribedIds(context);
        final ChannelTopicTable topicTable = ChannelTopicTable.instance(context);
        final RecommendTimingData timingData = RecommendTimingData.instance(context);
        // Layer 2 (video language) drives the title/audio quick gate; layer 3
        // (subtitle language) drives the subtitle-track precise gate.
        final List<String> videoLangs = PreferredLanguagesData.instance(context).getAll();
        final List<String> subtitleLangs = SubtitleLanguagesData.instance(context).getAll();
        // Fine-grained "big category × sub-type" preferences (BLOCK hides, BOOST soft-promotes).
        final SubtypePreferenceData subtypePrefs = SubtypePreferenceData.instance(context);

        final Map<String, Integer> channelCounts = new HashMap<>();
        final Map<String, Integer> topicCounts = new HashMap<>();

        Helpers.removeIf(mediaGroups, mediaGroup -> {
            // Rule 0 (row-level): drop the whole row if the user disliked this
            // category. Exact title match so unrelated rows are not affected.
            if (mediaGroup != null && blockedGroups.contains(mediaGroup.getTitle())) {
                return true;
            }

            List<MediaItem> items = mediaGroup != null ? mediaGroup.getMediaItems() : null;
            if (items == null || items.isEmpty()) {
                return true; // remove empty rows
            }

            Helpers.removeIf(items, item -> shouldDrop(item, watchedIds, blockedChannels,
                    blockedTopics, blockedVideos, subscribedIds, channelCounts,
                    topicTable, topicCounts, timingData, videoLangs, subtitleLangs, subtypePrefs, now));

            return items.isEmpty(); // remove the row if nothing survived
        });

        // FreshQueue: rank each surviving row with the local scoring engine.
        rankRows(context, mediaGroups, topicTable, subtypePrefs);
    }

    /**
     * Re-order each row's items with the local ranking engine. Adapt MediaItem to
     * the Android-free RankedVideo, hydrate persisted engagement state, run the
     * pipeline, then write the items back in ranked order.
     */
    private static void rankRows(Context context, List<MediaGroup> mediaGroups, ChannelTopicTable topicTable,
                                 SubtypePreferenceData subtypePrefs) {
        if (mediaGroups == null || mediaGroups.isEmpty()) {
            return;
        }
        RecommendStateData stateData = RecommendStateData.instance(context);
        FeedRankingEngine.Config cfg = stateData.getConfig();
        long now = System.currentTimeMillis();

        for (MediaGroup group : mediaGroups) {
            if (group == null) {
                continue;
            }
            List<MediaItem> items = group.getMediaItems();
            if (items == null || items.size() < 2) {
                continue; // nothing to re-order
            }

            Map<String, MediaItem> byId = new HashMap<>();
            List<RankedVideo> videos = new ArrayList<>();
            for (MediaItem item : items) {
                RankedVideo v = toRankedVideo(item, topicTable, now);
                if (v == null) {
                    continue;
                }
                stateData.applyState(v);
                // Soft BOOST: a matching "big category × sub-type" rule gives the
                // video a mild ranking lift (never hides it).
                if (subtypePrefs != null && subtypePrefs.isBoosted(v.title, v.author)) {
                    v.boostFactor = 1.0 + cfg.boost;
                }
                byId.put(v.id, item);
                videos.add(v);
            }

            List<RankedVideo> ranked = FeedRankingEngine.rank(videos, now, cfg);
            if (ranked.size() != items.size()) {
                continue; // safety: never drop content here, only re-order
            }

            List<MediaItem> reordered = new ArrayList<>(items.size());
            for (RankedVideo v : ranked) {
                MediaItem item = byId.get(v.id);
                if (item != null) {
                    reordered.add(item);
                }
            }
            if (reordered.size() == items.size()) {
                // The list returned by getMediaItems() is mutable (shouldDrop already
                // removes from it), so re-order in place instead of using a setter.
                items.clear();
                items.addAll(reordered);
            }
        }
    }

    /** Convert a MediaItem into a RankedVideo. Returns null for items without a video id. */
    private static RankedVideo toRankedVideo(MediaItem item, ChannelTopicTable topicTable, long now) {
        if (item == null) {
            return null;
        }
        String videoId = item.getVideoId();
        if (Helpers.allNulls(videoId)) {
            return null;
        }
        RankedVideo v = new RankedVideo(videoId);
        v.author = item.getChannelId();
        if (Helpers.allNulls(v.author)) {
            v.author = item.getAuthor();
        }
        v.title = item.getTitle();
        v.publishedAt = item.getPublishedDate() > 0 ? item.getPublishedDate() : -1;
        v.duration = item.getDurationMs() > 0 ? item.getDurationMs() / 1000L : 0L;
        v.source = RankedVideo.SOURCE_RECOMMENDED;
        v.ingestedAt = now;

        List<String> topics = topicTable != null ? topicTable.getTopics(item.getChannelId()) : null;
        v.isEvergreen = FeedRankingEngine.isEvergreen(v.title, null, topics);
        return v;
    }

    private static boolean shouldDrop(MediaItem item,
                                      Set<String> watchedIds,
                                      BlockedChannelData blockedChannels,
                                      BlockedTopicData blockedTopics,
                                      BlockedVideoData blockedVideos,
                                      Set<String> subscribedIds,
                                      Map<String, Integer> channelCounts,
                                      ChannelTopicTable topicTable,
                                      Map<String, Integer> topicCounts,
                                      RecommendTimingData timingData,
                                      List<String> videoLangs,
                                      List<String> subtitleLangs,
                                      SubtypePreferenceData subtypePrefs,
                                      long nowMs) {
        if (item == null) {
            return true;
        }

        String videoId = item.getVideoId();
        String channelId = item.getChannelId();
        String title = item.getTitle();
        String author = item.getAuthor();

        // Rule 1: already watched
        if (!Helpers.allNulls(videoId) && watchedIds.contains(videoId)) {
            return true;
        }

        // Rule 1b: video explicitly hidden by "not interested in this batch"
        if (blockedVideos != null && blockedVideos.contains(videoId)) {
            return true;
        }

        // Rule 2: blocked channel
        if (blockedChannels.containsChannel(channelId, author)) {
            return true;
        }

        // Rule 3: blocked topic keyword (match title and author)
        if (blockedTopics.contains(title) || blockedTopics.contains(author)) {
            return true;
        }

        // Rule 3c: fine-grained BLOCK rule — a "big category × sub-type" combo
        // (e.g. football + highlights) hides only the matching slice, so league /
        // World Cup videos of the same category are kept.
        if (subtypePrefs != null && subtypePrefs.isBlocked(title, author)) {
            return true;
        }

        // Rule 4: subscribed channel
        if (!Helpers.allNulls(channelId) && subscribedIds.contains(channelId)) {
            return true;
        }

        // Rule 8 (P2): freshness — drop videos past the appreciation period.
        // Runs before de-dup/caps so expired videos don't consume any slot.
        if (timingData != null && timingData.isFreshnessEnabled() && timingData.isExpired(item)) {
            return true;
        }

        // Rule 9 (P2): sleep content is only recommended during the night window.
        if (timingData != null && timingData.isSleepNightEnabled() && timingData.isSleepOutsideNight(item)) {
            return true;
        }

        // Rule 10 (hybrid): preferred language — drop videos whose audio/subtitles
        // don't support any preferred language (music exempt). Runs before de-dup/caps
        // so filtered videos don't consume any slot.
        if (timingData != null && timingData.isLangFilterEnabled()
                && shouldDropByLanguage(item, topicTable, videoLangs, subtitleLangs)) {
            return true;
        }

        // Rule 5: session-wide global video-id de-duplication (across batches, rows and continuations)
        if (sDedupeSession.claim(videoId, nowMs)) {
            return true;
        }

        // Rule 6: channel frequency cap.
        // Cap by BOTH channelId and the channel display name (author), so a single
        // visible channel can't flood the home feed via (a) a missing channelId,
        // which is common in music/recommendation rows, or (b) several channel ids
        // that share the same author (official/VEVO/regional duplicates). Each
        // video counts once against every known identity; hitting the cap on any
        // one of them drops the item. Rule 7's topic de-dup can't serve as a
        // fallback here because the shipped channel_topics.txt is an empty
        // template (v34.5+), so its table is disabled at runtime.
        if (applyChannelCap(channelCounts, channelId, author)) {
            return true;
        }

        // Rule 7: cross-channel topic frequency cap (P1 semantic de-dup).
        // Videos from different channels sharing a primary topic are capped together.
        // Only count the primary topic to avoid one video consuming several topic slots.
        if (topicTable != null && !topicTable.isEmpty()) {
            String primaryTopic = topicTable.getPrimaryTopic(channelId);
            if (!Helpers.allNulls(primaryTopic)) {
                int topicCount = topicCounts.containsKey(primaryTopic) ? topicCounts.get(primaryTopic) : 0;
                if (topicCount >= MAX_TOPIC_PER_HOME) {
                    return true;
                }
                topicCounts.put(primaryTopic, topicCount + 1);
            }
        }

        return false;
    }

    /**
     * Hybrid language gate (spec v0.3). Returns true when a video should be dropped.
     *
     * <ol>
     *   <li>Quick offline decision (layer 2 / video language): music is exempt; a
     *       title script clearly outside the set is dropped; latin/unknown can't be
     *       resolved offline.</li>
     *   <li>For cached videos (precise stage from a previous load), use the cached
     *       decision: not-supported -> drop, supported -> keep. The cache is keyed by
     *       the layer 3 / subtitle language set.</li>
     *   <li>For unknown videos, trigger a one-shot background prefetch using the
     *       subtitle language set (result applies next Home load) and KEEP the video
     *       this time (conservative, no render stall).</li>
     * </ol>
     */
    private static boolean shouldDropByLanguage(MediaItem item,
                                                ChannelTopicTable topicTable,
                                                List<String> videoLangs,
                                                List<String> subtitleLangs) {
        if (item == null) {
            return false;
        }
        boolean videoGateEmpty = videoLangs == null || videoLangs.isEmpty();
        boolean subtitleGateEmpty = subtitleLangs == null || subtitleLangs.isEmpty();
        if (videoGateEmpty && subtitleGateEmpty) {
            return false; // both layers off -> no language filtering
        }

        boolean isMusic = isMusicChannel(item, topicTable);
        // Stage 1: title/audio script — layer 2 (video language).
        int quick = LanguageTrackChecker.quickDecision(item.getTitle(), isMusic, videoLangs);
        if (quick == LanguageTrackChecker.ALLOW) {
            return false;
        }
        if (quick == LanguageTrackChecker.BLOCK) {
            return true;
        }
        // If only the video layer is configured, don't consult subtitles.
        if (subtitleGateEmpty) {
            return false;
        }

        // UNKNOWN title: precise subtitle-track gate — layer 3 (subtitle language).
        String videoId = item.getVideoId();
        Boolean cached = LanguageTrackChecker.instance().getCached(videoId, subtitleLangs);
        if (cached != null) {
            return !cached; // cached false (subtitle not supported) -> drop
        }

        // Kick off a one-shot background prefetch; keep the video this round.
        LanguageTrackChecker.instance().prefetch(videoId, subtitleLangs, null);
        return false;
    }

    /** A channel is "music" when any of its offline topic tags is a music keyword. */
    private static boolean isMusicChannel(MediaItem item, ChannelTopicTable topicTable) {
        if (topicTable == null || item == null) {
            return false;
        }
        List<String> topics = topicTable.getTopics(item.getChannelId());
        if (topics == null || topics.isEmpty()) {
            return false;
        }
        for (String topic : topics) {
            if (topic != null && (topic.contains("音乐") || topic.contains("歌曲")
                    || topic.toLowerCase().contains("music") || topic.contains("J-Pop")
                    || topic.contains("K-Pop") || topic.contains("MV"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Channel frequency cap core. Package-visible for pure-JVM unit tests.
     *
     * Counts a video against two independent identities — channelId and channel
     * display name (author) — and returns true (drop) as soon as either identity
     * has already reached {@link #MAX_CHANNEL_PER_HOME}. A slot is consumed on
     * both identities only after both checks pass, so a dropped item never burns
     * another identity's quota.
     *
     * @param counts    shared counters across the whole home feed (mutated on keep)
     * @param channelId may be null/blank (common in music recommendation rows)
     * @param author    channel display name, may be null/blank
     * @return true if the item should be dropped by the channel cap
     */
    static boolean applyChannelCap(Map<String, Integer> counts, String channelId, String author) {
        if (counts == null) {
            return false;
        }
        String authorKey = authorKey(author);
        int channelCount = !Helpers.allNulls(channelId)
                ? (counts.containsKey(channelId) ? counts.get(channelId) : 0) : -1;
        int authorCount = authorKey != null
                ? (counts.containsKey(authorKey) ? counts.get(authorKey) : 0) : -1;
        if ((channelCount >= MAX_CHANNEL_PER_HOME) || (authorCount >= MAX_CHANNEL_PER_HOME)) {
            return true;
        }
        if (channelCount >= 0) {
            counts.put(channelId, channelCount + 1);
        }
        if (authorCount >= 0) {
            counts.put(authorKey, authorCount + 1);
        }
        return false;
    }

    /**
     * Build a frequency-cap key from the channel display name. Prefixed so it can
     * never collide with a raw channelId key in the same map. Normalizes case and
     * surrounding whitespace so "Utada Hikaru" / "UTADA HIKARU" count as one channel.
     * Returns null when the author is missing/blank, in which case only the
     * channelId dimension is applied.
     */
    private static String authorKey(String author) {
        if (author == null) {
            return null;
        }
        String normalized = author.trim();
        if (normalized.isEmpty()) {
            return null;
        }
        return "author:" + normalized.toLowerCase();
    }

    private static Set<String> collectWatchedIds(Context context) {
        Set<String> result = new HashSet<>();
        VideoStateService service = VideoStateService.instance(context);
        if (service == null) {
            return result;
        }
        for (VideoStateService.State state : service.getStates()) {
            if (state != null && state.video != null && !Helpers.allNulls(state.video.videoId)) {
                result.add(state.video.videoId);
            }
        }
        return result;
    }

    private static Set<String> collectSubscribedIds(Context context) {
        Set<String> result = new HashSet<>();
        result.addAll(SubscribedChannelCache.instance(context).getAll());

        // Grouped (category) subscriptions
        try {
            ServiceManager serviceManager = YouTubeServiceManager.instance();
            if (serviceManager != null) {
                ChannelGroupService groupService = serviceManager.getChannelGroupService();
                if (groupService != null) {
                    List<ItemGroup> groups = groupService.getChannelGroups();
                    if (groups != null) {
                        for (ItemGroup group : groups) {
                            List<ItemGroup.Item> items = group.getItems();
                            if (items != null) {
                                for (ItemGroup.Item item : items) {
                                    if (item != null && !Helpers.allNulls(item.getChannelId())) {
                                        result.add(item.getChannelId());
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            // Group subscription service may be unavailable (e.g. signed out). Ignore safely.
        }

        return result;
    }
}
