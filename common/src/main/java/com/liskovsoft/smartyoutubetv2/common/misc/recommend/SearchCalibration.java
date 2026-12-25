package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import android.content.Context;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.mediaserviceinterfaces.data.SearchOptions;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.service.VideoStateService;
import com.liskovsoft.smartyoutubetv2.common.prefs.BlockedChannelData;
import com.liskovsoft.smartyoutubetv2.common.prefs.BlockedTopicData;
import com.liskovsoft.smartyoutubetv2.common.prefs.BlockedVideoData;
import com.liskovsoft.smartyoutubetv2.common.prefs.RecommendStateData;
import com.liskovsoft.smartyoutubetv2.common.prefs.SearchData;
import com.liskovsoft.smartyoutubetv2.common.prefs.SubtypePreferenceData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Android-side adapter between the app's {@link MediaItem}/{@link MediaGroup}
 * world and the Android-free {@link SearchResultRefiner} calibration engine.
 *
 * <p>Also builds the multi-condition query matrix: the caller fires one native
 * search request per option set, takes the union, and hands it to
 * {@link #calibrate(Context, String, List, int)}. The native group carrying the
 * user's own filter selection is preserved as the pagination anchor so that
 * scrolling/continuation keeps working unchanged.</p>
 */
public final class SearchCalibration {
    private SearchCalibration() {
    }

    /** Persisted calibration settings live in SearchData (indices 12–14). */
    public static boolean isEnabled(Context context) {
        return context != null && SearchData.instance(context).isCalibrationEnabled();
    }

    /** True when the user opted into multi-condition parallel search. */
    public static boolean isMultiConditionEnabled(Context context) {
        return context != null && SearchData.instance(context).isMultiConditionEnabled();
    }

    public static SearchResultRefiner.Strength getStrength(Context context) {
        int code = context != null ? SearchData.instance(context).getCalibrationStrength() : 1;
        switch (code) {
            case 0:
                return SearchResultRefiner.Strength.RANK_ONLY;
            case 2:
                return SearchResultRefiner.Strength.STRICT;
            case 1:
            default:
                return SearchResultRefiner.Strength.STANDARD;
        }
    }

    /** Persisted search intent template (defaults to BALANCED). */
    public static SearchIntents.Intent getIntent(Context context) {
        return context != null
                ? SearchIntents.fromCode(SearchData.instance(context).getSearchIntent())
                : SearchIntents.Intent.BALANCED;
    }

    /** Persisted composable gate + priority ranking profile. */
    public static SearchRankProfile.Config getRankProfile(Context context) {
        int code = context != null ? SearchData.instance(context).getSearchRankProfile() : 0;
        return SearchRankProfile.Config.fromPreset(SearchRankProfile.Preset.fromCode(code));
    }

    public static int strengthToCode(SearchResultRefiner.Strength strength) {
        if (strength == SearchResultRefiner.Strength.RANK_ONLY) {
            return 0;
        }
        if (strength == SearchResultRefiner.Strength.STRICT) {
            return 2;
        }
        return 1;
    }

    /**
     * Build a small set of complementary native search option masks. Only masks
     * that {@code SearchFilterHelper.toParams()} actually maps to a non-null
     * {@code sp} are used; the user's own selection is always the first entry.
     *
     * <p>Why: different conditions return partially non-overlapping result sets.
     * Their union enlarges the candidate pool so the scoring engine can rebuild a
     * genuinely better sequence instead of merely deleting from one bad list.</p>
     */
    public static int[] buildConditionMatrix(int userOptions) {
        return buildConditionMatrix(userOptions, SearchIntents.Intent.BALANCED);
    }

    /**
     * Build the complementary query matrix for a given intent. Every intent caps
     * at 4 concurrent requests — no template adds network cost. Only the choice
     * of complementary conditions changes; DIVERSE_VIEWS and BALANCED share the
     * same broad pool and differ purely in local ranking.
     */
    public static int[] buildConditionMatrix(int userOptions, SearchIntents.Intent intent) {
        // Hard user choice = everything except sort. Every complementary query keeps
        // these bits intact, so multi-condition search can never widen a constraint the
        // user explicitly set. Sort is the only dimension varied freely; date/duration
        // are only added as complementary views when the user did NOT lock them.
        final int hard = userOptions & ~sortMask();
        boolean userSetDate = (hard & dateMask()) != 0;
        boolean userSetSort = (userOptions & sortMask()) != 0;
        boolean userSetDuration = (hard & durationMask()) != 0;

        List<Integer> opts = new ArrayList<>();
        opts.add(userOptions); // primary: exact user choice, including sort

        if (intent == SearchIntents.Intent.LATEST_RELIABLE) {
            // Complementary freshness views, all strictly within hard constraints.
            if (!userSetSort) {
                opts.add(hard | SearchOptions.SORT_BY_UPLOAD_DATE);
            }
            if (!userSetDate) {
                opts.add(hard | SearchOptions.UPLOAD_DATE_THIS_WEEK);
                opts.add(hard | SearchOptions.UPLOAD_DATE_THIS_MONTH);
            }
            if (!userSetSort) {
                opts.add(hard | SearchOptions.SORT_BY_VIEW_COUNT);
            }
        } else if (intent == SearchIntents.Intent.ALL_VERSIONS) {
            // Versions of a work surface at different popularity/duration, not just relevance.
            if (!userSetSort) {
                opts.add(hard | SearchOptions.SORT_BY_VIEW_COUNT);
                opts.add(hard | SearchOptions.SORT_BY_RATING);
            }
            if (!userSetDuration) {
                opts.add(hard | SearchOptions.DURATION_OVER_20);
            }
        } else {
            // BALANCED and DIVERSE_VIEWS: broad complementary pool within hard constraints.
            if (!userSetSort) {
                opts.add(hard | SearchOptions.SORT_BY_UPLOAD_DATE);
            }
            if (!userSetDate) {
                opts.add(hard | SearchOptions.UPLOAD_DATE_THIS_MONTH);
            }
            if (!userSetSort) {
                opts.add(hard | SearchOptions.SORT_BY_VIEW_COUNT);
            }
            if (!userSetDuration && opts.size() < 4) {
                opts.add(hard | SearchOptions.DURATION_OVER_20);
            }
        }

        return finalizeMatrix(opts, userOptions, null);
    }

    /**
     * Build the query matrix with awareness of the composable ranking profile.
     * Every sort dimension the profile ranks on gets a native query so that its
     * signal is real (not a neutral placeholder), while the total stays capped
     * at 4 concurrent requests. The user's own selection is always entry 0.
     */
    public static int[] buildConditionMatrix(int userOptions, SearchIntents.Intent intent,
                                             SearchRankProfile.Config profile) {
        // Reuse the intent template's complementary conditions as filler.
        int[] base = buildConditionMatrix(userOptions, intent);
        List<Integer> opts = new ArrayList<>();
        for (int o : base) {
            opts.add(o);
        }
        return finalizeMatrix(opts, userOptions, profile);
    }

    /**
     * Order = [user primary, profile-required sort views, intent filler], deduped
     * and capped at 4. Required dimension queries come BEFORE filler so they can
     * never be truncated by the 4-request cap; filler only occupies spare slots.
     * Profile sort bits are added even when the user picked a primary sort,
     * because the primary sort is only the anchor — the composable re-rank needs
     * all dimension signals to unlock the mutually exclusive sorts.
     */
    private static int[] finalizeMatrix(List<Integer> filler, int userOptions,
                                        SearchRankProfile.Config profile) {
        final int hard = userOptions & ~sortMask();
        List<Integer> opts = new ArrayList<>();
        opts.add(userOptions);
        // v34.19: single-dimension coverage fallback. The static sParams table only
        // encodes a handful of multi-condition combinations; for most multi-condition
        // selections toParams(userOptions) is null, so the primary query returns an
        // unfiltered relevance pool and the local AND gate can wipe every candidate.
        // Emit one single-dimension query per locked hard dimension (all of which DO
        // have native sp codes) so the candidate pool covers each constraint. Local
        // Step 0 still ANDs every constraint exactly, so coverage never loosens the
        // final result.
        int[] singleDims = new int[]{
                hard & dateMask(), hard & durationMask(),
                hard & typeMask(), hard & featureMask()};
        for (int single : singleDims) {
            if (single != 0 && !opts.contains(single)) {
                opts.add(single);
            }
        }
        if (profile != null) {
            for (SearchRankProfile.Dimension d : profile.orderedDimensions()) {
                int sortBit = sortBitFor(d);
                if (sortBit == 0) {
                    continue; // RELEVANCE is covered by the primary query + local keywordScore
                }
                int opt = hard | sortBit;
                if (!opts.contains(opt)) {
                    opts.add(opt);
                }
            }
        }
        for (int o : filler) {
            if (!opts.contains(o)) {
                opts.add(o);
            }
        }

        List<Integer> unique = new ArrayList<>();
        for (int o : opts) {
            if (!unique.contains(o)) {
                unique.add(o);
            }
            if (unique.size() >= 4) {
                break;
            }
        }
        int[] result = new int[unique.size()];
        for (int i = 0; i < unique.size(); i++) {
            result[i] = unique.get(i);
        }
        return result;
    }

    private static int sortBitFor(SearchRankProfile.Dimension d) {
        switch (d) {
            case RATING:
                return SearchOptions.SORT_BY_RATING;
            case VIEWS:
                return SearchOptions.SORT_BY_VIEW_COUNT;
            case FRESHNESS:
                return SearchOptions.SORT_BY_UPLOAD_DATE;
            case RELEVANCE:
            default:
                return 0;
        }
    }

    /** Which ranking dimension a native sort option mask represents. */
    private static SearchRankProfile.Dimension dimensionFor(int options) {
        if ((options & SearchOptions.SORT_BY_UPLOAD_DATE) != 0) {
            return SearchRankProfile.Dimension.FRESHNESS;
        }
        if ((options & SearchOptions.SORT_BY_VIEW_COUNT) != 0) {
            return SearchRankProfile.Dimension.VIEWS;
        }
        if ((options & SearchOptions.SORT_BY_RATING) != 0) {
            return SearchRankProfile.Dimension.RATING;
        }
        return SearchRankProfile.Dimension.RELEVANCE;
    }

    /** A native response tagged with the option mask that produced it. */
    public static class TaggedGroup {
        public final int options;
        public final List<MediaGroup> groups;

        public TaggedGroup(int options, List<MediaGroup> groups) {
            this.options = options;
            this.groups = groups;
        }
    }

    private static int dateMask() {
        return SearchOptions.UPLOAD_DATE_LAST_HOUR | SearchOptions.UPLOAD_DATE_TODAY
                | SearchOptions.UPLOAD_DATE_THIS_WEEK | SearchOptions.UPLOAD_DATE_THIS_MONTH
                | SearchOptions.UPLOAD_DATE_THIS_YEAR;
    }

    private static int durationMask() {
        return SearchOptions.DURATION_UNDER_4 | SearchOptions.DURATION_BETWEEN_4_20
                | SearchOptions.DURATION_OVER_20;
    }

    private static int typeMask() {
        return SearchOptions.TYPE_VIDEO | SearchOptions.TYPE_CHANNEL
                | SearchOptions.TYPE_PLAYLIST | SearchOptions.TYPE_MOVIE;
    }

    private static int featureMask() {
        return SearchOptions.FEATURE_LIVE | SearchOptions.FEATURE_4K | SearchOptions.FEATURE_HDR;
    }

    private static int sortMask() {
        return SearchOptions.SORT_BY_UPLOAD_DATE | SearchOptions.SORT_BY_VIEW_COUNT
                | SearchOptions.SORT_BY_RATING;
    }

    /** Translate the user's duration filter into a deterministic client-side second window. */
    public static int[] durationWindowSec(int options) {
        if ((options & SearchOptions.DURATION_UNDER_4) != 0) {
            // v34.19: "< 4 min" (<=239s), strictly complementary to the long-video
            // gate (>=240s). Previously <=240 overlapped long-video at exactly 240s.
            return new int[]{-1, 4 * 60 - 1};
        }
        if ((options & SearchOptions.DURATION_BETWEEN_4_20) != 0) {
            return new int[]{4 * 60, 20 * 60};
        }
        if ((options & SearchOptions.DURATION_OVER_20) != 0) {
            return new int[]{20 * 60, -1};
        }
        return new int[]{-1, -1};
    }

    /**
     * Translate the user's upload-date filter into a deterministic client-side day
     * window. v34.19: the server-side {@code sp} upload-date filter is authoritative;
     * the client only drops a result when its age is *clearly* beyond the window,
     * with a few days of grace to absorb natural-month/year vs rolling-day and
     * timezone boundary differences. "Last hour" / "today" are trusted to the
     * server entirely (returning -1 avoids the old maxAgeDays=0 cross-midnight
     * / timezone deletion of videos the server legitimately returned as today).
     */
    public static int timeWindowDays(int options) {
        if ((options & SearchOptions.UPLOAD_DATE_LAST_HOUR) != 0) {
            return -1; // hour precision unavailable client-side; trust server sp
        }
        if ((options & SearchOptions.UPLOAD_DATE_TODAY) != 0) {
            return -1; // natural-day boundary handled by server sp
        }
        if ((options & SearchOptions.UPLOAD_DATE_THIS_WEEK) != 0) {
            return 9;  // 7 + 2 grace days
        }
        if ((options & SearchOptions.UPLOAD_DATE_THIS_MONTH) != 0) {
            return 33; // 30 + 3 grace days (natural month can be 31 days)
        }
        if ((options & SearchOptions.UPLOAD_DATE_THIS_YEAR) != 0) {
            return 368; // 365 + 3 grace days (leap years / timezone)
        }
        return -1; // no explicit window
    }

    /** Calibration outcome: reordered items plus the anchor group for pagination. */
    public static class CalibratedResult {
        public final List<MediaItem> items;
        public final MediaGroup anchor;
        public final boolean bannedQuery;
        public final SearchResultRefiner.Strength appliedStrength;
        public final boolean fellBack;
        public final int rawCount;

        CalibratedResult(List<MediaItem> items, MediaGroup anchor, boolean bannedQuery,
                         SearchResultRefiner.Strength appliedStrength, boolean fellBack, int rawCount) {
            this.items = items;
            this.anchor = anchor;
            this.bannedQuery = bannedQuery;
            this.appliedStrength = appliedStrength;
            this.fellBack = fellBack;
            this.rawCount = rawCount;
        }
    }

    /**
     * Flatten all native groups into candidates, inject user preference blocks,
     * run the calibration engine, and map surviving candidates back to MediaItem.
     */
    public static CalibratedResult calibrate(Context context, String query,
                                             List<MediaGroup> groups, int userOptions) {
        return calibrate(context, query, groups, userOptions, getIntent(context));
    }

    public static CalibratedResult calibrate(Context context, String query,
                                             List<MediaGroup> groups, int userOptions,
                                             SearchIntents.Intent intent) {
        List<TaggedGroup> tagged = new ArrayList<>();
        tagged.add(new TaggedGroup(userOptions, groups));
        return calibrateTagged(context, query, tagged, userOptions, intent, getRankProfile(context));
    }

    /**
     * Calibrate tagged parallel responses (one entry per native query condition).
     * The option mask on each {@link TaggedGroup} tells us WHICH sort dimension
     * produced it, so we can record every candidate's native rank per dimension
     * and feed the composable gate + priority ranking without extra requests.
     */
    public static CalibratedResult calibrateTagged(Context context, String query,
                                                   List<TaggedGroup> tagged, int userOptions,
                                                   SearchIntents.Intent intent,
                                                   SearchRankProfile.Config profile) {
        if (tagged == null || tagged.isEmpty()) {
            return new CalibratedResult(Collections.<MediaItem>emptyList(), null, false,
                    getStrength(context), false, 0);
        }

        // Anchor = first non-empty group (the primary user-condition response).
        MediaGroup anchor = null;
        for (TaggedGroup t : tagged) {
            if (t == null || t.groups == null) {
                continue;
            }
            for (MediaGroup g : t.groups) {
                if (g != null && g.getMediaItems() != null && !g.getMediaItems().isEmpty()) {
                    anchor = g;
                    break;
                }
            }
            if (anchor != null) {
                break;
            }
        }
        if (anchor == null) {
            return new CalibratedResult(Collections.<MediaItem>emptyList(), null, false,
                    getStrength(context), false, 0);
        }

        // v34.13/34.17: enrich distinct channel subscriber counts once (bounded
        // concurrency + cache) when the creator gate OR an objective sort mode needs
        // them. Zero extra requests when neither is active.
        SearchData panelData = SearchData.instance(context);
        boolean subscriberGateActive = SearchFilterState.minSubscriberCount(
                panelData.getFilterSubscriberTier()) > 0;
        SearchSortEngine.SortMode activeSort = SearchFilterState.sortModeFor(panelData.getFilterSort());
        boolean sortNeedsSubscribers = activeSort == SearchSortEngine.SortMode.SUBSCRIBERS
                || activeSort == SearchSortEngine.SortMode.COMPOSITE
                || activeSort == SearchSortEngine.SortMode.DATE;
        if (subscriberGateActive || sortNeedsSubscribers) {
            List<MediaItem> allItems = new ArrayList<>();
            for (TaggedGroup t : tagged) {
                if (t == null || t.groups == null) {
                    continue;
                }
                for (MediaGroup group : t.groups) {
                    if (group != null && group.getMediaItems() != null) {
                        allItems.addAll(group.getMediaItems());
                    }
                }
            }
            ChannelSubscriberResolver.enrich(allItems);
        }

        Map<String, MediaItem> byId = new HashMap<>();
        Set<String> watchedIds = isEnabled(context) ? collectWatchedIds(context) : Collections.<String>emptySet();
        BlockedChannelData blockedChannels = isEnabled(context) ? BlockedChannelData.instance(context) : null;
        BlockedTopicData blockedTopics = isEnabled(context) ? BlockedTopicData.instance(context) : null;
        BlockedVideoData blockedVideos = isEnabled(context) ? BlockedVideoData.instance(context) : null;
        SubtypePreferenceData subtypePrefs = isEnabled(context) ? SubtypePreferenceData.instance(context) : null;

        // Aggregate unique candidates and record each dimension's native rank.
        Map<String, SearchResultRefiner.Candidate> candidateById = new HashMap<>();
        List<SearchResultRefiner.Candidate> candidates = new ArrayList<>();
        Set<String> seenInDimension = new HashSet<>();
        int rank = 0;
        for (TaggedGroup t : tagged) {
            if (t == null || t.groups == null) {
                continue;
            }
            SearchRankProfile.Dimension dim = dimensionFor(t.options);
            int dimRank = 0;
            seenInDimension.clear();
            for (MediaGroup group : t.groups) {
                if (group == null || group.getMediaItems() == null) {
                    continue;
                }
                for (MediaItem item : group.getMediaItems()) {
                    if (item == null) {
                        continue;
                    }
                    String id = item.getVideoId();
                    String key = !Helpers.allNulls(id) ? id : "#native" + rank;
                    SearchResultRefiner.Candidate c = candidateById.get(key);
                    if (c == null) {
                        c = new SearchResultRefiner.Candidate(id, item.getTitle());
                        c.description = extractDescription(item);
                        c.author = !Helpers.allNulls(item.getChannelId()) ? item.getChannelId() : item.getAuthor();
                        c.publishedAt = item.getPublishedDate();
                        c.productionDate = item.getProductionDate();
                        c.durationSec = item.getDurationMs() > 0 ? item.getDurationMs() / 1000L : 0L;
                        c.isShorts = item.isShorts();
                        // v34.15: soft 4K/HDR signals from title/subtitle/badge (no hard delete).
                        int quality = SearchResultRefiner.detectQualitySignals(
                                item.getTitle(), extractDescription(item), item.getBadgeText());
                        c.has4K = (quality & 1) != 0;
                        c.hasHdr = (quality & 2) != 0;
                        c.subscriberCount = (subscriberGateActive || sortNeedsSubscribers)
                                ? ChannelSubscriberResolver.get(item.getChannelId())
                                : -1L;
                        c.nativeRank = rank;
                        c.viewCount = SearchRankProfile.parseViewCount(item.getSecondTitle());
                        c.blocked = isBlocked(c, item, id, watchedIds, blockedChannels,
                                blockedTopics, blockedVideos, subtypePrefs);
                        candidateById.put(key, c);
                        candidates.add(c);
                        if (!Helpers.allNulls(id)) {
                            byId.put(id, item);
                        }
                    }
                    // Record the first (best) position seen in this dimension's query.
                    if (seenInDimension.add(key)) {
                        assignDimensionRank(c, dim, dimRank);
                    }
                    dimRank++;
                    rank++;
                }
            }
        }

        if (!isEnabled(context)) {
            // Calibration switched off: keep native order, still deduped by id.
            List<MediaItem> raw = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (SearchResultRefiner.Candidate c : candidates) {
                if (c.id != null && !c.id.isEmpty() && !seen.add(c.id)) {
                    continue;
                }
                MediaItem item = byId.get(c.id);
                if (item != null) {
                    raw.add(item);
                }
            }
            return new CalibratedResult(raw, anchor, false, getStrength(context), false, raw.size());
        }

        SearchResultRefiner.Config cfg = buildConfig(context, userOptions, intent, profile);
        SearchResultRefiner.Result r = SearchResultRefiner.refine(candidates, query,
                System.currentTimeMillis(), cfg);

        List<MediaItem> out = new ArrayList<>(r.items.size());
        for (SearchResultRefiner.Candidate c : r.items) {
            MediaItem item = byId.get(c.id);
            if (item != null) {
                out.add(item);
            }
        }
        return new CalibratedResult(out, anchor, r.bannedQuery, r.appliedStrength,
                r.fellBack, candidates.size());
    }

    private static void assignDimensionRank(SearchResultRefiner.Candidate c,
                                            SearchRankProfile.Dimension dim, int rank) {
        switch (dim) {
            case RATING:
                if (c.ratingRank < 0) {
                    c.ratingRank = rank;
                }
                break;
            case VIEWS:
                if (c.viewRank < 0) {
                    c.viewRank = rank;
                }
                break;
            case FRESHNESS:
                if (c.freshnessRank < 0) {
                    c.freshnessRank = rank;
                }
                break;
            case RELEVANCE:
            default:
                if (c.relevanceRank < 0) {
                    c.relevanceRank = rank;
                }
                break;
        }
    }

    private static SearchResultRefiner.Config buildConfig(Context context, int userOptions,
                                                         SearchIntents.Intent intent) {
        return buildConfig(context, userOptions, intent, getRankProfile(context));
    }

    private static SearchResultRefiner.Config buildConfig(Context context, int userOptions,
                                                         SearchIntents.Intent intent,
                                                         SearchRankProfile.Config profile) {
        SearchResultRefiner.Config cfg = new SearchResultRefiner.Config();
        cfg.strength = getStrength(context);
        cfg.maxAgeDays = timeWindowDays(userOptions);
        int[] duration = durationWindowSec(userOptions);
        cfg.minDurationSec = duration[0];
        cfg.maxDurationSec = duration[1];
        // v34.13/34.17 flat 7-dimension panel hard gates (local, never relaxed)
        SearchData panel = SearchData.instance(context);
        cfg.minSubscriberCount = SearchFilterState.minSubscriberCount(panel.getFilterSubscriberTier());
        cfg.videoForm = SearchFilterState.videoForm(panel.getFilterType());
        cfg.qualityPreference = SearchFilterState.qualityPreference(panel.getFilterFeature());
        // v34.21: relevance is an automatic strict-first gate (<5 hits relaxes);
        // the 6th panel dimension now sets strictness of the OTHER 5 dimensions.
        cfg.autoRelevance = true;
        cfg.autoRelevanceMinHits = 5;
        cfg.dimensionStrictness = panel.getFilterRelevance();
        cfg.relevanceLevel = SearchFilterState.REL_STRICT;
        cfg.minKeywordHard = SearchFilterState.minKeywordHardForRelevance(SearchFilterState.REL_STRICT);
        cfg.sortMode = SearchFilterState.sortModeFor(panel.getFilterSort());
        cfg.sortTimeWindow = SearchFilterState.sortTimeWindowFor(panel.getFilterDate());
        cfg.maxPerAuthor = 3;
        // Banned-word list is intentionally configurable and empty by default;
        // who defines/maintains it is a compliance decision, never hardcoded here.
        cfg.bannedWords = Collections.emptySet();
        try {
            RecommendStateData state = RecommendStateData.instance(context);
            if (state != null && state.getConfig() != null) {
                cfg.maxPerAuthor = Math.max(2, state.getConfig().maxAuthorPerPage + 1);
            }
        } catch (Exception ignored) {
            // Preferences may be unavailable on low-memory device; use defaults.
        }
        // Apply the intent template preset last so it takes precedence over defaults.
        SearchIntents.Spec spec = SearchIntents.spec(intent);
        cfg.intent = intent;
        if (spec.maxPerAuthor != SearchIntents.KEEP_USER) {
            cfg.maxPerAuthor = spec.maxPerAuthor;
        }
        if (spec.minKeywordScore >= 0) {
            cfg.minKeywordScoreOverride = spec.minKeywordScore;
        }
        if (spec.freshnessHalfLifeDays > 0) {
            cfg.freshnessHalfLifeDays = spec.freshnessHalfLifeDays;
        }
        cfg.diversifyTitles = spec.diversifyTitles;
        cfg.groupSimilarTitles = spec.groupSimilarTitles;
        // Composable gate + priority ranking unlocks the mutually exclusive sorts.
        cfg.rankProfile = profile;
        return cfg;
    }

    private static String extractDescription(MediaItem item) {
        // MediaItem has no dedicated description field in search results;
        // getSecondTitle() carries channel/subtitle metadata when available.
        CharSequence second = item.getSecondTitle();
        return second != null ? second.toString() : "";
    }

    private static boolean isBlocked(SearchResultRefiner.Candidate c, MediaItem item, String id,
                                     Set<String> watchedIds,
                                     BlockedChannelData blockedChannels,
                                     BlockedTopicData blockedTopics,
                                     BlockedVideoData blockedVideos,
                                     SubtypePreferenceData subtypePrefs) {
        if (!Helpers.allNulls(id)) {
            if (watchedIds.contains(id) || (blockedVideos != null && blockedVideos.contains(id))) {
                c.blockReason = "watched-or-hidden";
                return true;
            }
        }
        if (blockedChannels != null && blockedChannels.containsChannel(item.getChannelId(), item.getAuthor())) {
            c.blockReason = "blocked-channel";
            return true;
        }
        if (blockedTopics != null && (blockedTopics.contains(c.title) || blockedTopics.contains(item.getAuthor()))) {
            c.blockReason = "blocked-topic";
            return true;
        }
        if (subtypePrefs != null && subtypePrefs.isBlocked(c.title, item.getAuthor())) {
            c.blockReason = "blocked-subtype";
            return true;
        }
        return false;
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
}
