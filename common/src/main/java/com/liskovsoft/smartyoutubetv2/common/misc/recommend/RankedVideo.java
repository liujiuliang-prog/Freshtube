package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import java.util.ArrayList;
import java.util.List;

/**
 * Neutral video entry consumed by {@link FeedRankingEngine}.
 *
 * Deliberately Android-free (plain Java) so the whole ranking pipeline can be
 * unit-tested on the JVM. The caller converts a MediaItem into this shape and
 * maps the ranked result back by {@link #id}.
 *
 * Field set matches the FreshQueue filter-engine spec:
 *   public fields  -> id, source, author, title, publishedAt, tags, duration,
 *                     isEvergreen, exposureCount, lastSeenAt, dismissed
 *   internal state -> openCount, lastOpenedAt, cooldownUntil, ingestedAt
 */
public class RankedVideo {
    public static final String SOURCE_SUBSCRIPTION = "subscription";
    public static final String SOURCE_SEARCH = "search";
    public static final String SOURCE_TOPIC = "topic";
    public static final String SOURCE_RECOMMENDED = "recommended";
    public static final String SOURCE_HISTORY = "history";

    // ---- Public entry fields (spec) ----
    public String id;
    public String source;
    public String author;
    public String title;
    public long publishedAt;       // epoch ms; -1 = unknown
    public List<Tag> tags = new ArrayList<>();
    public long duration;          // seconds
    public boolean isEvergreen;
    public int exposureCount;
    public long lastSeenAt;        // epoch ms; -1 = never
    public boolean dismissed;

    // ---- Internal engagement state (persisted per video) ----
    public int openCount;
    public long lastOpenedAt;      // epoch ms; -1 = never
    public long cooldownUntil;     // epoch ms; 0 = not cooling
    public long ingestedAt;        // epoch ms; for 30-day TTL

    // ---- Engine output (transient) ----
    public double score;
    public List<String> reasons = new ArrayList<>();

    // ---- Transient ranking input (not persisted) ----
    // Set by HomeFeedFilter when a BOOST subtype preference matches. Default 1.0
    // means no change. Kept as a plain factor so the scoring pipeline stays pure.
    public double boostFactor = 1.0;

    /** A tag with intent metadata. */
    public static class Tag {
        public static final String KIND_PERMANENT = "permanent";
        public static final String KIND_TEMP = "temp";

        public String value;
        public String kind = KIND_PERMANENT;
        public long createdAt;     // epoch ms
        public int openCount;

        public Tag() {
        }

        public Tag(String value, String kind, long createdAt, int openCount) {
            this.value = value;
            this.kind = kind;
            this.createdAt = createdAt;
            this.openCount = openCount;
        }
    }

    public RankedVideo() {
    }

    public RankedVideo(String id) {
        this.id = id;
    }

    /** True when at least one temp intent tag is still inside the boost window. */
    public boolean hasActiveTempIntent(long now, long boostMs) {
        for (Tag tag : tags) {
            if (tag != null && Tag.KIND_TEMP.equals(tag.kind)
                    && now - tag.createdAt >= 0 && now - tag.createdAt < boostMs) {
                return true;
            }
        }
        return false;
    }

    /** Add a reason string (deduplicated) for explainability. */
    public void reason(String r) {
        if (r != null && !reasons.contains(r)) {
            reasons.add(r);
        }
    }
}
