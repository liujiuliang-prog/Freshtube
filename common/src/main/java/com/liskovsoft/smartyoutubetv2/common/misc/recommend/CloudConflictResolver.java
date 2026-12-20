package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Freshtube cloud feedback conflict resolver, JVM mirror of the Worker's
 * src/resolve.js. Kept as a pure-Java class (no Android, no JSON lib) so the
 * exact same rules run offline as a fallback when the cloud is unreachable.
 *
 * <p>Rule: mode 1 = BOOST (soft, never hides), 2 = BLOCK (hides).
 * ts = epoch millis of last confirmation, enabling last-write-wins + decay.</p>
 */
public final class CloudConflictResolver {
    public static final int MODE_BOOST = 1;
    public static final int MODE_BLOCK = 2;
    public static final double CONFIDENCE_THRESHOLD = 0.7;
    public static final long STALE_DAYS = 180;

    private CloudConflictResolver() {
    }

    /** Serializable rule with ts. */
    public static final class Rule {
        public final String scope;
        public final String subtype;
        public final int mode;
        public final long ts;

        public Rule(String scope, String subtype, int mode, long ts) {
            this.scope = scope;
            this.subtype = subtype;
            this.mode = mode;
            this.ts = ts;
        }

        String key() {
            return (scope == null ? "" : scope.trim()) + '\u0000' + (subtype == null ? "" : subtype.trim());
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Rule)) return false;
            Rule r = (Rule) o;
            return key().equals(r.key()) && mode == r.mode;
        }

        @Override
        public int hashCode() {
            return key().hashCode() * 31 + mode;
        }
    }

    /** An incoming intent from LLM or local parser. */
    public static final class Intent {
        public final String scope;
        public final String subtype;
        public final int mode;
        public final double confidence;
        public final String phrase;
        public final boolean oppositeModes;

        public Intent(String scope, String subtype, int mode, double confidence,
                      String phrase, boolean oppositeModes) {
            this.scope = scope;
            this.subtype = subtype;
            this.mode = mode;
            this.confidence = confidence;
            this.phrase = phrase;
            this.oppositeModes = oppositeModes;
        }
    }

    public static final class Conflict {
        public final String type;
        public final String desc;
        public final String resolution;

        public Conflict(String type, String desc, String resolution) {
            this.type = type;
            this.desc = desc;
            this.resolution = resolution;
        }
    }

    public static final class Result {
        public final List<Rule> rules;
        public final List<Conflict> conflicts;
        public final List<Intent> pending;

        Result(List<Rule> rules, List<Conflict> conflicts, List<Intent> pending) {
            this.rules = rules;
            this.conflicts = conflicts;
            this.pending = pending;
        }
    }

    private static Rule normalize(String scope, String subtype, int mode, long ts, long now) {
        if (scope == null || subtype == null || scope.trim().isEmpty() || subtype.trim().isEmpty()) {
            return null;
        }
        int m = mode == MODE_BLOCK ? MODE_BLOCK : MODE_BOOST;
        long t = ts > 0 ? ts : now;
        return new Rule(scope.trim(), subtype.trim(), m, t);
    }

    /**
     * Resolve new intents against existing rules. Deterministic, no I/O.
     */
    public static Result resolve(List<Rule> existing, List<Intent> intents, long now) {
        Map<String, Rule> byKey = new LinkedHashMap<>();
        if (existing != null) {
            for (Rule r : existing) {
                if (r != null) byKey.put(r.key(), r);
            }
        }
        List<Conflict> conflicts = new ArrayList<>();
        List<Intent> pending = new ArrayList<>();

        if (intents != null) {
            for (Intent raw : intents) {
                Rule r = normalize(raw.scope, raw.subtype, raw.mode, 0, now);
                if (r == null) continue;
                double conf = raw.confidence;

                if (raw.oppositeModes) {
                    pending.add(raw);
                    conflicts.add(new Conflict("ambiguous",
                            label(raw) + " 同时表达了隐藏和优先",
                            "拆成两条，交由你二选一，不自动生效"));
                    continue;
                }
                if (conf < CONFIDENCE_THRESHOLD) {
                    pending.add(raw);
                    conflicts.add(new Conflict("low_confidence",
                            label(raw) + " 理解把握较低", "暂不生效，等你确认"));
                    continue;
                }

                Rule prev = byKey.get(r.key());
                Rule fresh = new Rule(r.scope, r.subtype, r.mode, now);
                if (prev != null && prev.mode != r.mode) {
                    conflicts.add(new Conflict("reversed",
                            prev.scope + "×" + prev.subtype + " 由「"
                                    + modeName(prev.mode) + "」改为「" + modeName(r.mode) + "」",
                            "按你最后说的一次生效"));
                }
                byKey.put(r.key(), fresh);
            }
        }

        List<Rule> rules = new ArrayList<>(byKey.values());
        // Granularity: broad block subtype "全部" vs specific boost under same scope.
        for (Rule broad : new ArrayList<>(rules)) {
            if (broad.mode != MODE_BLOCK || !"全部".equals(broad.subtype)) continue;
            List<String> boosts = new ArrayList<>();
            for (Rule x : rules) {
                if (x.scope.equals(broad.scope) && !"全部".equals(x.subtype)
                        && x.mode == MODE_BOOST) {
                    boosts.add(x.subtype);
                }
            }
            if (!boosts.isEmpty()) {
                conflicts.add(new Conflict("granularity",
                        "你整体隐藏「" + broad.scope + "」，但又优先了 " + join(boosts),
                        "更具体的优先规则胜出，其余仍隐藏"));
            }
        }
        // Stale: surface, do not delete.
        for (Rule r : rules) {
            if (now - r.ts > STALE_DAYS * 86400000L) {
                conflicts.add(new Conflict("stale",
                        "「" + r.scope + "×" + r.subtype + "」已超过 " + STALE_DAYS + " 天未更新",
                        "建议在设置里复核，长期不命中可清除"));
            }
        }
        return new Result(rules, conflicts, pending);
    }

    /** Merge rule lists from multiple devices; newest ts wins, ties favor BOOST. */
    public static List<Rule> mergeRules(List<List<Rule>> lists, long now) {
        Map<String, Rule> byKey = new LinkedHashMap<>();
        if (lists != null) {
            for (List<Rule> list : lists) {
                if (list == null) continue;
                for (Rule r : list) {
                    if (r == null) continue;
                    Rule prev = byKey.get(r.key());
                    if (prev == null) {
                        byKey.put(r.key(), r);
                    } else if (r.ts > prev.ts) {
                        byKey.put(r.key(), r);
                    } else if (r.ts == prev.ts && r.mode == MODE_BOOST && prev.mode == MODE_BLOCK) {
                        byKey.put(r.key(), r); // tie -> protect visibility
                    }
                }
            }
        }
        return new ArrayList<>(byKey.values());
    }

    private static String modeName(int mode) {
        return mode == MODE_BLOCK ? "隐藏" : "优先";
    }

    private static String label(Intent i) {
        return (i.phrase != null && !i.phrase.trim().isEmpty())
                ? i.phrase : i.scope + "×" + i.subtype;
    }

    private static String join(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append("、");
            sb.append(items.get(i));
        }
        return sb.toString();
    }
}
