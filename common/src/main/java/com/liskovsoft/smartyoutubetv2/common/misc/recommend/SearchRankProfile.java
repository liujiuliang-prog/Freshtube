package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * FreshTube search ranking profile: replaces YouTube's mutually exclusive
 * single sort (relevance OR views OR rating OR date) with a composable
 * <b>per-dimension gate + priority order</b> ranking.
 *
 * <p>Key design points:
 * <ul>
 *   <li><b>Zero extra requests.</b> Signals come from the multi-condition query
 *       matrix that already fires up to 4 native searches (one per sort dimension).
 *       A video's rank inside each dimension's native response is a reliable
 *       server-computed signal for that dimension — especially {@code RATING},
 *       for which search results expose no like/dislike counts.</li>
 *   <li><b>Gates are tier dividers, not deletions.</b> Step 0 of
 *       {@link SearchResultRefiner} still enforces the exact user-choice contract
 *       (keyword hit, time window, duration window, hard blocks). A gate only
 *       decides whether a candidate lands in a higher priority bucket; it never
 *       smuggles back a result the user explicitly rejected.</li>
 *   <li><b>Deterministic, Android-free, JVM-testable.</b></li>
 * </ul>
 */
public final class SearchRankProfile {
    public enum Dimension {
        RELEVANCE, RATING, VIEWS, FRESHNESS
    }

    /** One dimension's place in the priority order and its gate threshold. */
    public static class Spec {
        public final int priority;      // 1 = highest, 0 = disabled
        public final double gate;       // [0,1]; 0 = no gate (single tier)

        public Spec(int priority, double gate) {
            this.priority = priority;
            this.gate = Math.max(0.0, Math.min(1.0, gate));
        }
    }

    /** TV-friendly presets; CUSTOM is assembled from user choices. */
    public enum Preset {
        BALANCED(0),
        QUALITY_FIRST(1),
        POPULAR(2),
        FRESH_FIRST(3),
        CUSTOM(4);

        public final int code;
        Preset(int code) {
            this.code = code;
        }

        public static Preset fromCode(int code) {
            for (Preset p : values()) {
                if (p.code == code) {
                    return p;
                }
            }
            return BALANCED;
        }
    }

    /** Immutable dimension specs plus a deterministic comparator factory. */
    public static class Config {
        public final Map<Dimension, Spec> specs;
        public final Preset preset;

        public Config(Preset preset, Map<Dimension, Spec> specs) {
            this.preset = preset;
            this.specs = Collections.unmodifiableMap(new EnumMap<>(specs));
        }

        /** Preset config with default gates and priority orders. */
        public static Config fromPreset(Preset preset) {
            Preset p = preset == null ? Preset.BALANCED : preset;
            Map<Dimension, Spec> s = new EnumMap<>(Dimension.class);
            switch (p) {
                case QUALITY_FIRST:
                    // Relevance stays the anchor; rating decides the top tier, views break ties.
                    s.put(Dimension.RELEVANCE, new Spec(1, 0.45));
                    s.put(Dimension.RATING, new Spec(2, 0.30));
                    s.put(Dimension.VIEWS, new Spec(3, 0.0));
                    s.put(Dimension.FRESHNESS, new Spec(4, 0.0));
                    break;
                case POPULAR:
                    s.put(Dimension.RELEVANCE, new Spec(1, 0.45));
                    s.put(Dimension.VIEWS, new Spec(2, 0.35));
                    s.put(Dimension.RATING, new Spec(3, 0.0));
                    s.put(Dimension.FRESHNESS, new Spec(4, 0.0));
                    break;
                case FRESH_FIRST:
                    s.put(Dimension.FRESHNESS, new Spec(1, 0.30));
                    s.put(Dimension.RELEVANCE, new Spec(2, 0.45));
                    s.put(Dimension.RATING, new Spec(3, 0.0));
                    s.put(Dimension.VIEWS, new Spec(4, 0.0));
                    break;
                case BALANCED:
                default:
                    s.put(Dimension.RELEVANCE, new Spec(1, 0.0));
                    s.put(Dimension.VIEWS, new Spec(2, 0.0));
                    s.put(Dimension.RATING, new Spec(3, 0.0));
                    s.put(Dimension.FRESHNESS, new Spec(4, 0.0));
                    break;
            }
            return new Config(p, s);
        }

        /**
         * Build a custom config. {@code order} lists dimensions from highest to
         * lowest priority; {@code gates} is per-dimension gate in the same order
         * (0 = no gate). Missing dimensions are appended with priority 0 (unused).
         */
        public static Config custom(Dimension[] order, double[] gates) {
            Map<Dimension, Spec> s = new EnumMap<>(Dimension.class);
            for (Dimension d : Dimension.values()) {
                s.put(d, new Spec(0, 0.0));
            }
            if (order != null) {
                for (int i = 0; i < order.length; i++) {
                    Dimension d = order[i];
                    if (d == null) {
                        continue;
                    }
                    double g = gates != null && i < gates.length ? gates[i] : 0.0;
                    s.put(d, new Spec(i + 1, g));
                }
            }
            return new Config(Preset.CUSTOM, s);
        }

        /** Dimensions ordered by priority (1..4); disabled dimensions omitted. */
        public List<Dimension> orderedDimensions() {
            List<Dimension> list = new ArrayList<>();
            for (int prio = 1; prio <= Dimension.values().length; prio++) {
                for (Dimension d : Dimension.values()) {
                    Spec sp = specs.get(d);
                    if (sp != null && sp.priority == prio) {
                        list.add(d);
                    }
                }
            }
            return list;
        }

        /**
         * Two-level ranking:
         * <ol>
         *   <li><b>Gate tiers in strict priority order</b> (lexicographic): a
         *       candidate that clears P1's gate always outranks one that does not,
         *       regardless of how strong its lower-priority dimensions are.
         *       Base 8 exceeds the maximum possible sum of lower tiers, so the
         *       encoding is an exact lexicographic comparison.</li>
         *   <li><b>Priority-weighted continuous score</b> inside the same tier
         *       combination (weights decay 1, 0.4, 0.16, 0.064), so all enabled
         *       dimensions contribute according to priority even when no gates
         *       are set. Native rank is the final stable tie-break.</li>
         * </ol>
         */
        public Comparator<SearchResultRefiner.Candidate> comparator(final long now) {
            final List<Dimension> order = orderedDimensions();
            return new Comparator<SearchResultRefiner.Candidate>() {
                @Override
                public int compare(SearchResultRefiner.Candidate a, SearchResultRefiner.Candidate b) {
                    long tierA = 0;
                    long tierB = 0;
                    long factor = 1;
                    for (int i = order.size() - 1; i >= 0; i--) {
                        Dimension d = order.get(i);
                        double gate = specs.get(d).gate;
                        tierA += gateTier(dimensionScore(a, d, now), gate) * factor;
                        tierB += gateTier(dimensionScore(b, d, now), gate) * factor;
                        factor *= 8;
                    }
                    if (tierA != tierB) {
                        return Long.compare(tierB, tierA);
                    }
                    double scoreA = 0.0;
                    double scoreB = 0.0;
                    double weight = 1.0;
                    for (Dimension d : order) {
                        scoreA += weight * dimensionScore(a, d, now);
                        scoreB += weight * dimensionScore(b, d, now);
                        weight *= 0.4;
                    }
                    int byScore = Double.compare(scoreB, scoreA);
                    if (byScore != 0) {
                        return byScore;
                    }
                    return Integer.compare(a.nativeRank, b.nativeRank);
                }
            };
        }
    }

    // Matches "1.2M views", "3.4K views", "1,234 views", "3.4万次观看",
    // "1.2亿次观看", "12万回視聴", "조회수 12만회" etc.
    private static final Pattern VIEW_COUNT =
            Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*([kKmMbB万亿億千만억]?)");
    private static final Pattern VIEW_HINT =
            Pattern.compile("views?|观看|觀看|視聴|视听|조회수|次播放|次观看", Pattern.CASE_INSENSITIVE);

    /**
     * Parse an absolute view count from MediaItem's second-title metadata; -1 if
     * unknown. Pure Java so view gates/ranking are JVM-testable.
     */
    public static long parseViewCount(CharSequence secondTitle) {
        if (secondTitle == null) {
            return -1;
        }
        String text = secondTitle.toString();
        if (text.isEmpty() || !VIEW_HINT.matcher(text).find()) {
            return -1;
        }
        Matcher m = VIEW_COUNT.matcher(text);
        while (m.find()) {
            String raw = m.group(1).replace(",", "");
            double num;
            try {
                num = Double.parseDouble(raw);
            } catch (NumberFormatException e) {
                continue;
            }
            String unit = m.group(2);
            if ("k".equalsIgnoreCase(unit)) {
                num *= 1_000;
            } else if ("m".equalsIgnoreCase(unit)) {
                num *= 1_000_000;
            } else if ("b".equalsIgnoreCase(unit)) {
                num *= 1_000_000_000;
            } else if ("万".equals(unit) || "만".equals(unit)) {
                num *= 10_000;
            } else if ("亿".equals(unit) || "億".equals(unit) || "억".equals(unit)) {
                num *= 100_000_000;
            } else if ("千".equals(unit)) {
                num *= 1_000;
            }
            return num > 0 ? (long) num : -1;
        }
        return -1;
    }

    private SearchRankProfile() {
    }

    /** 2 = clearly above gate, 1 = at/above gate (or ungated), 0 = below gate. */
    public static int gateTier(double score, double gate) {
        if (gate <= 0.0) {
            return 1;
        }
        if (score >= gate + 0.20) {
            return 2;
        }
        return score >= gate ? 1 : 0;
    }

    /** Normalize a native position into [0,1]; -1 (unknown) yields 0.5 neutral. */
    public static double rankNorm(int rank) {
        if (rank < 0) {
            return 0.5;
        }
        return 1.0 / (1.0 + 0.12 * rank);
    }

    /** Normalize an absolute view count via log10; 100M views ~= 1.0. */
    public static double viewNorm(long views) {
        if (views <= 0) {
            return -1.0; // unknown
        }
        double v = Math.log10(1.0 + views) / 8.0;
        return Math.max(0.0, Math.min(1.0, v));
    }

    /** Score a candidate on one dimension in [0,1]. */
    public static double dimensionScore(SearchResultRefiner.Candidate c, Dimension d, long now) {
        if (c == null) {
            return 0.0;
        }
        switch (d) {
            case RELEVANCE: {
                double kw = c.keywordScore >= 0 ? c.keywordScore : rankNorm(c.relevanceRank);
                double pos = rankNorm(c.relevanceRank);
                return 0.75 * kw + 0.25 * pos;
            }
            case VIEWS: {
                double vn = viewNorm(c.viewCount);
                if (vn >= 0) {
                    return vn;
                }
                return rankNorm(c.viewRank);
            }
            case RATING:
                return rankNorm(c.ratingRank);
            case FRESHNESS: {
                double age = c.publishedAgeDays < 0 ? 0.3
                        : Math.pow(2.0, -(double) c.publishedAgeDays / 30.0);
                double pos = rankNorm(c.freshnessRank);
                return 0.7 * age + 0.3 * pos;
            }
            default:
                return 0.0;
        }
    }

    /** Human-readable one-line explanation, useful in logs and TV settings. */
    public static String describe(Config cfg) {
        if (cfg == null) {
            return "BALANCED";
        }
        StringBuilder sb = new StringBuilder();
        for (Dimension d : cfg.orderedDimensions()) {
            Spec sp = cfg.specs.get(d);
            if (sb.length() > 0) {
                sb.append(" > ");
            }
            sb.append(d.name().toLowerCase(Locale.ROOT));
            if (sp.gate > 0) {
                sb.append(String.format(Locale.ROOT, "(>=%.2f)", sp.gate));
            }
        }
        return sb.toString();
    }
}
