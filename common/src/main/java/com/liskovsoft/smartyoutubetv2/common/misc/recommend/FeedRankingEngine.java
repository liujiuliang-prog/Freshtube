package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * FreshQueue local ranking engine. Pure Java, Android-free, deterministic given
 * a {@code now} timestamp — so the entire pipeline is JVM-unit-testable.
 *
 * Pipeline (spec §3):
 *   1. hard filter  : dismissed / cooling / expired-and-hide
 *   2. soft score   : W_source * F_fresh * F_intent * F_dedupe
 *   3. sort         : score desc, publishedAt desc, id asc (stable)
 *   4. author cap   : from the 3rd item of an author, move to tail (<=2 per page)
 *
 * Rule families (spec §4):
 *   - de-dup / anti-flood : 48h unclicked exposure -> weight halved; >=3 unclicked
 *                           exposures -> 14-day cooldown; <=2 per author per page
 *   - freshness tiers     : evergreen vs time_sensitive; time_sensitive past
 *                           threshold (3/7/30d) demoted or hidden; evergreen decays slowly
 *   - one-shot intent     : search keywords are temp tags, +30% for 48h; promoted to
 *                           permanent if opened >=2 times or followed within 3 days,
 *                           otherwise cleared
 */
public class FeedRankingEngine {

    public static final long DAY_MS = 24L * 60L * 60L * 1000L;

    /** All tunables with spec defaults. Mirrored/persisted by RecommendEngineConfig. */
    public static class Config {
        public long windowMs = 48L * 60L * 60L * 1000L;   // 48h unclicked exposure window
        public double penaltyFactor = 0.5;                 // weight halved
        public int cooldownThreshold = 3;                  // >=3 unclicked exposures
        public long cooldownMs = 14L * DAY_MS;             // 14-day cooldown
        public int maxAuthorPerPage = 2;

        public int thresholdDays = 7;                      // 3 / 7 / 30 configurable
        public boolean hideExpired = false;                // false = demote, true = hide
        public double evergreenHalfLifeDays = 180.0;

        public long boostMs = 48L * 60L * 60L * 1000L;     // 48h intent boost
        public double boost = 0.3;                         // +30%
        public long observeMs = 3L * DAY_MS;               // 3-day promotion window
        public int promoteOpenCount = 2;

        public double weightSubscription = 1.0;
        public double weightTopic = 0.9;
        public double weightSearch = 0.85;
        public double weightRecommended = 0.8;
        public double weightHistory = 0.6;
    }

    private static final Pattern YEAR = Pattern.compile("(19|20)\\d{2}");

    // Time-sensitive keywords (spec §4.2). Latin + CJK, case-insensitive.
    private static final String[] TIME_SENSITIVE_KEYWORDS = {
            "news", "breaking", "just in", "update", "patch", "launch", "event",
            "review", "unboxing", "match", "highlights", "live", "today", "latest",
            "新闻", "快讯", "突发", "发布", "发布会", "更新", "补丁", "测评", "评测",
            "开箱", "赛事", "比赛", "集锦", "直播", "最新", "今天", "今日"
    };

    // Channel topics that imply time-sensitivity regardless of title.
    private static final String[] TIME_SENSITIVE_TOPICS = {
            "news", "sports", "tech", "科技", "新闻", "体育", "赛事"
    };

    private FeedRankingEngine() {
    }

    // ------------------------------------------------------------------
    // 1. Classification (evergreen vs time_sensitive)
    // ------------------------------------------------------------------

    /**
     * Classify a video from title + description + channel topics.
     * Conservative on bare years: a year alone does NOT make a video time-sensitive
     * (avoids killing "2024 classic movie"); it must co-occur with another signal.
     */
    public static boolean isEvergreen(String title, String description, List<String> channelTopics) {
        String text = ((title != null ? title : "") + " " + (description != null ? description : ""))
                .toLowerCase(Locale.ROOT);

        boolean keywordHit = false;
        for (String kw : TIME_SENSITIVE_KEYWORDS) {
            if (text.contains(kw.toLowerCase(Locale.ROOT))) {
                keywordHit = true;
                break;
            }
        }

        boolean topicHit = false;
        if (channelTopics != null) {
            for (String topic : channelTopics) {
                if (topic == null) {
                    continue;
                }
                String t = topic.toLowerCase(Locale.ROOT);
                for (String needle : TIME_SENSITIVE_TOPICS) {
                    if (t.contains(needle)) {
                        topicHit = true;
                        break;
                    }
                }
                if (topicHit) {
                    break;
                }
            }
        }

        boolean yearHit = YEAR.matcher(text).find();

        // A bare year is not decisive; it only reinforces an existing signal.
        return !(keywordHit || topicHit || (yearHit && keywordHit));
    }

    // ------------------------------------------------------------------
    // 2. Engagement bookkeeping (exposure / open / cooldown)
    // ------------------------------------------------------------------

    /** Record that a video was rendered to the user. Call from UI, not from rank(). */
    public static void recordExposure(RankedVideo v, long now) {
        if (v == null) {
            return;
        }
        v.exposureCount++;
        v.lastSeenAt = now;
        applyCooldown(v, now);
    }

    /** Record that the user opened (clicked) a video. */
    public static void recordOpen(RankedVideo v, long longNow) {
        recordOpen(v, longNow, null);
    }

    /** Record open and, if the video carries a temp tag, bump its tag openCount. */
    public static void recordOpen(RankedVideo v, long now, String intentValue) {
        if (v == null) {
            return;
        }
        v.openCount++;
        v.lastOpenedAt = now;
        if (intentValue != null) {
            for (RankedVideo.Tag tag : v.tags) {
                if (tag != null && RankedVideo.Tag.KIND_TEMP.equals(tag.kind)
                        && intentValue.equals(tag.value)) {
                    tag.openCount++;
                }
            }
        }
    }

    /** Mark a video dismissed (removed from home only). */
    public static void recordDismiss(RankedVideo v) {
        if (v != null) {
            v.dismissed = true;
        }
    }

    /**
     * Enter cooldown when cumulative unclicked exposures reach the threshold.
     * Cooldown is measured from the latest exposure.
     */
    public static void applyCooldown(RankedVideo v, long now, Config cfg) {
        if (v == null) {
            return;
        }
        if (v.cooldownUntil > 0 && now >= v.cooldownUntil) {
            // Cooldown expired -> reset and start a fresh observation cycle.
            v.cooldownUntil = 0;
            v.exposureCount = 0;
        }
        if (v.openCount == 0 && v.exposureCount >= cfg.cooldownThreshold && v.lastSeenAt > 0) {
            v.cooldownUntil = v.lastSeenAt + cfg.cooldownMs;
        }
    }

    private static void applyCooldown(RankedVideo v, long now) {
        applyCooldown(v, now, new Config());
    }

    // ------------------------------------------------------------------
    // 3. Intent lifecycle (promote / clear temp tags)
    // ------------------------------------------------------------------

    /**
     * Run over all temp tags: within observe window keep; on expiry either promote
     * to permanent (openCount>=threshold or followed) or drop. Returns nothing;
     * mutates the tag list. Call periodically (maintenance) and/or before ranking.
     */
    public static void processIntentLifecycle(List<RankedVideo> videos, long now, Config cfg,
                                              boolean followed) {
        if (videos == null) {
            return;
        }
        for (RankedVideo v : videos) {
            if (v == null) {
                continue;
            }
            List<RankedVideo.Tag> kept = new ArrayList<>();
            for (RankedVideo.Tag tag : v.tags) {
                if (tag == null) {
                    continue;
                }
                if (!RankedVideo.Tag.KIND_TEMP.equals(tag.kind)) {
                    kept.add(tag);
                    continue;
                }
                long age = now - tag.createdAt;
                // Promotion is an immediate strong signal: a follow or enough opens
                // promotes the tag regardless of where we are in the observation window.
                boolean promoted = followed || tag.openCount >= cfg.promoteOpenCount;
                if (promoted) {
                    tag.kind = RankedVideo.Tag.KIND_PERMANENT;
                    kept.add(tag);
                    continue;
                }
                if (age < 0 || age < cfg.observeMs) {
                    // still inside the observation window -> keep watching
                    kept.add(tag);
                }
                // else: window expired and not promoted -> drop (cleared, no pollution)
            }
            v.tags = kept;
        }
    }

    // ------------------------------------------------------------------
    // 4. Scoring
    // ------------------------------------------------------------------

    /** Age in whole days; -1 when publication date is unknown. */
    public static int ageDays(RankedVideo v, long now) {
        if (v == null || v.publishedAt <= 0) {
            return -1;
        }
        long age = now - v.publishedAt;
        return age < 0 ? -1 : (int) (age / DAY_MS);
    }

    /** Freshness factor. Unknown date -> 1.0 (conservative, never drop on unknown). */
    public static double freshnessFactor(RankedVideo v, long now, Config cfg) {
        int age = ageDays(v, now);
        if (age < 0) {
            return 1.0;
        }
        if (v.isEvergreen) {
            return Math.pow(2.0, -((double) age / cfg.evergreenHalfLifeDays));
        }
        // time_sensitive
        if (age > cfg.thresholdDays) {
            return cfg.hideExpired ? 0.0 : 0.05; // demote to bottom
        }
        double halfLife = Math.max(1.0, cfg.thresholdDays / 2.0);
        return Math.pow(2.0, -((double) age / halfLife));
    }

    public static double intentFactor(RankedVideo v, long now, Config cfg) {
        return v != null && v.hasActiveTempIntent(now, cfg.boostMs) ? 1.0 + cfg.boost : 1.0;
    }

    /** De-dup factor: 48h unclicked exposure halves the weight. */
    public static double dedupeFactor(RankedVideo v, long now, Config cfg) {
        if (v == null || v.lastSeenAt <= 0) {
            return 1.0;
        }
        boolean recent = now - v.lastSeenAt >= 0 && now - v.lastSeenAt < cfg.windowMs;
        boolean unclicked = v.openCount == 0 && v.exposureCount > 0;
        return recent && unclicked ? cfg.penaltyFactor : 1.0;
    }

    public static double sourceWeight(RankedVideo v, Config cfg) {
        if (v == null || v.source == null) {
            return cfg.weightRecommended;
        }
        switch (v.source) {
            case RankedVideo.SOURCE_SUBSCRIPTION:
                return cfg.weightSubscription;
            case RankedVideo.SOURCE_TOPIC:
                return cfg.weightTopic;
            case RankedVideo.SOURCE_SEARCH:
                return cfg.weightSearch;
            case RankedVideo.SOURCE_HISTORY:
                return cfg.weightHistory;
            default:
                return cfg.weightRecommended;
        }
    }

    /** Compute score for one video and attach human-readable reasons. */
    public static void score(RankedVideo v, long now, Config cfg) {
        if (v == null) {
            return;
        }
        v.reasons = new ArrayList<>();
        double w = sourceWeight(v, cfg);
        double f = freshnessFactor(v, now, cfg);
        double i = intentFactor(v, now, cfg);
        double d = dedupeFactor(v, now, cfg);
        double b = v.boostFactor > 0 ? v.boostFactor : 1.0; // subtype BOOST soft factor
        v.score = w * f * i * d * b;

        if (!v.isEvergreen && ageDays(v, now) > cfg.thresholdDays) {
            v.reason("freshness:expired-" + (cfg.hideExpired ? "hidden" : "demoted"));
        }
        if (i > 1.0) {
            v.reason("intent:boost");
        }
        if (b > 1.0) {
            v.reason("subtype:boost");
        }
        if (d < 1.0) {
            v.reason("dedupe:0.5x");
        }
    }

    // ------------------------------------------------------------------
    // 5. Pipeline
    // ------------------------------------------------------------------

    /**
     * Rank a page of videos in place. Returns a new list in display order.
     * Hard-filtered entries are omitted entirely (they don't consume slots).
     */
    public static List<RankedVideo> rank(List<RankedVideo> input, long now, Config cfg) {
        List<RankedVideo> kept = new ArrayList<>();
        if (input == null) {
            return kept;
        }
        for (RankedVideo v : input) {
            if (v == null || isHardFiltered(v, now, cfg)) {
                continue;
            }
            score(v, now, cfg);
            if (v.score > 0.0) {
                kept.add(v);
            }
        }

        Collections.sort(kept, new Comparator<RankedVideo>() {
            @Override
            public int compare(RankedVideo a, RankedVideo b) {
                int byScore = Double.compare(b.score, a.score);
                if (byScore != 0) {
                    return byScore;
                }
                int byPub = Long.compare(b.publishedAt, a.publishedAt);
                if (byPub != 0) {
                    return byPub;
                }
                String ai = a.id != null ? a.id : "";
                String bi = b.id != null ? b.id : "";
                return ai.compareTo(bi);
            }
        });

        return capPerAuthor(kept, cfg.maxAuthorPerPage);
    }

    /** Hard filter: dismissed / cooling / expired-and-hide. */
    public static boolean isHardFiltered(RankedVideo v, long now, Config cfg) {
        if (v.dismissed) {
            return true;
        }
        if (v.cooldownUntil > 0 && now < v.cooldownUntil) {
            return true;
        }
        int age = ageDays(v, now);
        return !v.isEvergreen && age > cfg.thresholdDays && cfg.hideExpired;
    }

    /**
     * Keep at most {@code max} videos per author: from the (max+1)-th onwards,
     * move to the tail preserving relative order (so they stay visible on scroll).
     */
    public static List<RankedVideo> capPerAuthor(List<RankedVideo> sorted, int max) {
        List<RankedVideo> head = new ArrayList<>();
        List<RankedVideo> tail = new ArrayList<>();
        Map<String, Integer> counts = new HashMap<>();
        for (RankedVideo v : sorted) {
            String author = v.author != null ? v.author : "";
            int c = counts.containsKey(author) ? counts.get(author) : 0;
            if (c < max) {
                head.add(v);
                counts.put(author, c + 1);
            } else {
                tail.add(v);
            }
        }
        head.addAll(tail);
        return head;
    }
}
