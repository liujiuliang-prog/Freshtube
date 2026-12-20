package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import android.content.Context;

import com.liskovsoft.mediaserviceinterfaces.MediaItemService;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.mediaserviceinterfaces.data.MediaSubtitle;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.prefs.RecommendTimingData;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Hybrid language gate for the Home feed.
 *
 * <p>The feed API has no audio/subtitle language field, so this checker works in two
 * stages:</p>
 * <ol>
 *   <li><b>Quick, offline</b>: {@link #quickDecision} uses the title script and the
 *       channel's offline topic tags. Music is always allowed. A title whose script
 *       clearly differs from every preferred language is blocked. Latin / unknown
 *       titles can't be resolved offline and return {@link #UNKNOWN}.</li>
 *   <li><b>Precise, online</b>: {@link #prefetch} fetches the video's subtitle tracks
 *       once (getFormatInfo) and decides whether any track's language is in the
 *       preferred set, or is auto-translatable (covers auto-translated subtitles).
 *       Results are cached with a TTL so a video costs at most one request.</li>
 * </ol>
 *
 * <p>{@link HomeFeedFilter} applies the cached result immediately at render time and
 * triggers a one-shot background prefetch for unknown videos; the prefetched result
 * takes effect on the next Home load, avoiding render-time network stalls.</p>
 */
public class LanguageTrackChecker {
    public static final int ALLOW = 1;
    public static final int BLOCK = 2;
    public static final int UNKNOWN = 0;

    private static final long CACHE_TTL_MS = 7L * 24 * 60 * 60 * 1000; // 7 days
    private static final int CACHE_MAX = 500;

    private static LanguageTrackChecker sInstance;

    /** videoId -> cached decision (true = language supported, false = not supported). */
    private final LinkedHashMap<String, CacheEntry> mCache = new LinkedHashMap<>(16, 0.75f, true);
    /** videoIds currently being fetched, to avoid duplicate requests. */
    private final Map<String, Boolean> mInFlight = new java.util.concurrent.ConcurrentHashMap<>();

    private LanguageTrackChecker() {
    }

    public static synchronized LanguageTrackChecker instance() {
        if (sInstance == null) {
            sInstance = new LanguageTrackChecker();
        }
        return sInstance;
    }

    /**
     * Stage 1 (offline). Returns ALLOW / BLOCK / UNKNOWN.
     *
     * @param title          video title
     * @param isMusic        whether the channel is tagged as music (music is exempt)
     * @param preferredLangs preferred language codes (ISO 639-1), may be empty (= filter off)
     */
    public static int quickDecision(String title, boolean isMusic, Collection<String> preferredLangs) {
        if (preferredLangs == null || preferredLangs.isEmpty()) {
            return ALLOW; // no languages configured -> don't filter
        }
        if (isMusic) {
            return ALLOW; // music never filtered by language
        }
        String detected = RecommendTimingData.detectLanguageFromTitle(title);
        if (detected == null) {
            return UNKNOWN; // no signal -> needs precise check
        }
        if ("latin".equals(detected)) {
            return UNKNOWN; // can't tell en/de/fr apart by script -> needs precise check
        }
        // Han-only titles may be Japanese; keep for ja users (mirror isLanguageAllowed).
        for (String lang : preferredLangs) {
            String code = RecommendTimingData.normalizeLang(lang);
            if (code == null) {
                continue;
            }
            if (detected.equals(code) || ("zh".equals(detected) && "ja".equals(code))) {
                return ALLOW;
            }
        }
        return BLOCK;
    }

    /**
     * Pure helper: does any subtitle track support one of the preferred languages?
     * A track matches when its language code is in the set OR it is translatable
     * (covers YouTube auto-translated captions). Static for JVM unit tests.
     */
    public static boolean subtitlesSupport(List<MediaSubtitle> subtitles, Collection<String> preferredLangs) {
        if (subtitles == null || subtitles.isEmpty() || preferredLangs == null || preferredLangs.isEmpty()) {
            return false;
        }
        for (MediaSubtitle sub : subtitles) {
            if (sub == null) {
                continue;
            }
            if (sub.isTranslatable()) {
                return true; // can be auto-translated into the user's language
            }
            String code = RecommendTimingData.normalizeLang(sub.getLanguageCode());
            if (code == null) {
                continue;
            }
            for (String lang : preferredLangs) {
                if (code.equals(RecommendTimingData.normalizeLang(lang))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Cached decision: Boolean.TRUE supported, FALSE not supported, null unknown. */
    public Boolean getCached(String videoId) {
        return getCached(videoId, null);
    }

    /**
     * Cached decision scoped to a language set. The subtitle language set is part of
     * the key so that changing the user's subtitle languages never reuses a stale
     * decision computed for a different set.
     */
    public synchronized Boolean getCached(String videoId, Collection<String> langs) {
        if (Helpers.allNulls(videoId)) {
            return null;
        }
        String key = cacheKey(videoId, langs);
        CacheEntry entry = mCache.get(key);
        if (entry == null) {
            return null;
        }
        if (System.currentTimeMillis() - entry.createdAt > CACHE_TTL_MS) {
            mCache.remove(key);
            return null;
        }
        return entry.supported;
    }

    public void putCached(String videoId, boolean supported) {
        putCached(videoId, null, supported);
    }

    public synchronized void putCached(String videoId, Collection<String> langs, boolean supported) {
        if (Helpers.allNulls(videoId)) {
            return;
        }
        String key = cacheKey(videoId, langs);
        mCache.put(key, new CacheEntry(supported, System.currentTimeMillis()));
        while (mCache.size() > CACHE_MAX) {
            String oldest = mCache.keySet().iterator().next();
            mCache.remove(oldest);
        }
    }

    /** Pure: composite cache key = videoId + subtitle-language fingerprint. */
    static String cacheKey(String videoId, Collection<String> langs) {
        String fp = LangResolver.fingerprint(langs);
        return fp.isEmpty() ? videoId : videoId + "|" + fp;
    }

    /**
     * Stage 2 (online, one-shot). Fetches subtitle tracks and caches the decision.
     * The result is also delivered via {@code onResult}. Never throws to the caller.
     */
    public void prefetch(String videoId, Collection<String> preferredLangs, PrefetchCallback onResult) {
        if (Helpers.allNulls(videoId) || preferredLangs == null || preferredLangs.isEmpty()) {
            return;
        }
        final String key = cacheKey(videoId, preferredLangs);
        if (getCached(videoId, preferredLangs) != null) {
            return; // already known for this language set
        }
        if (mInFlight.putIfAbsent(key, Boolean.TRUE) != null) {
            return; // already fetching for this language set
        }
        try {
            MediaItemService service = YouTubeServiceManager.instance().getMediaItemService();
            service.getFormatInfoObserve(videoId).subscribe(
                    info -> {
                        boolean supported = info != null
                                && subtitlesSupport(info.getSubtitles(), preferredLangs);
                        putCached(videoId, preferredLangs, supported);
                        mInFlight.remove(key);
                        if (onResult != null) {
                            onResult.onResult(videoId, supported);
                        }
                    },
                    error -> {
                        mInFlight.remove(key);
                        // On error, leave unknown -> conservative: video stays (no drop).
                    }
            );
        } catch (Exception e) {
            mInFlight.remove(key);
        }
    }

    public interface PrefetchCallback {
        void onResult(String videoId, boolean languageSupported);
    }

    private static class CacheEntry {
        final boolean supported;
        final long createdAt;

        CacheEntry(boolean supported, long createdAt) {
            this.supported = supported;
            this.createdAt = createdAt;
        }
    }
}
