package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Freshtube: on-device parser that turns a short natural-language feedback
 * sentence into structured subtype preference rules.
 *
 * <p>Example: "别推高尔夫集锦，多看足球教学" ->
 * (高尔夫 × 集锦, BLOCK) + (足球 × 教学, BOOST).</p>
 *
 * <p>Strategy is deliberately conservative and deterministic: split into
 * clauses on strong punctuation, decide polarity from cue phrases, then match
 * scope/subtype keywords against the built-in bilingual vocabulary. No network,
 * no Android dependency, so it is JVM-unit-testable.</p>
 */
public final class FeedbackIntentParser {

    /** Guard against a single clause producing a Cartesian-product explosion. */
    private static final int MAX_RULES_PER_CLAUSE = 4;

    /** Negative cues: user wants LESS of this. Checked first (conservative). */
    private static final String[] BLOCK_CUES = {
            "别推", "别给", "别再", "不要", "不推", "不想要", "不喜欢", "屏蔽", "过滤",
            "排除", "少推", "不要再", "停推", "remove", "hide", "block", "don't want",
            "dont want", "not interested", "stop", "less"
    };

    /** Positive cues: user wants MORE of this. */
    private static final String[] BOOST_CUES = {
            "多看", "想看", "多推", "推荐", "优先", "喜欢", "来点", "来一些", "看点",
            "show more", "more", "recommend", "prefer", "like", "want"
    };

    /** Strong clause separators. Weak connectors (和 / 、 / and) stay inside a clause. */
    private static final Pattern CLAUSE_SPLIT = Pattern.compile(
            "[,，。;；!！?？\\n]+|另外|还有|同时|以及");

    private FeedbackIntentParser() {
    }

    /** A parsed rule candidate. Keywords are persisted verbatim so AND matching works. */
    public static final class Intent {
        public final String scope;
        public final String subtype;
        public final String scopeLabelId;
        public final String subtypeLabelId;
        public final int mode;
        public final String phrase;
        /** true only when both scope and subtype were recognized. */
        public final boolean complete;

        Intent(String scope, String subtype, String scopeLabelId, String subtypeLabelId,
               int mode, String phrase, boolean complete) {
            this.scope = scope;
            this.subtype = subtype;
            this.scopeLabelId = scopeLabelId;
            this.subtypeLabelId = subtypeLabelId;
            this.mode = mode;
            this.phrase = phrase;
            this.complete = complete;
        }

        public boolean isBlock() {
            return mode == SubtypeRule.MODE_BLOCK;
        }

        public boolean isBoost() {
            return mode == SubtypeRule.MODE_BOOST;
        }

        public String key() {
            return SubtypeRule.key(scope, subtype, mode);
        }

        @Override
        public String toString() {
            return "Intent{" + phrase + " -> " + scope + " x " + subtype
                    + (isBlock() ? " BLOCK" : " BOOST") + "}";
        }
    }

    /**
     * Parse free-form feedback into a de-duplicated list of intents.
     * Never throws; blank or unrecognized input yields an empty list.
     */
    public static List<Intent> parse(String input) {
        List<Intent> result = new ArrayList<>();
        if (input == null || input.trim().isEmpty()) {
            return result;
        }
        Set<String> seen = new LinkedHashSet<>();
        String[] clauses = CLAUSE_SPLIT.split(input);
        for (String clause : clauses) {
            String c = clause == null ? "" : clause.trim();
            if (c.isEmpty()) {
                continue;
            }
            int mode = polarity(c);
            List<SubtypeLabels.Label> scopes = matchedLabels(c, SubtypeLabels.SCOPES);
            List<SubtypeLabels.Label> subtypes = matchedLabels(c, SubtypeLabels.SUBTYPES);

            if (scopes.isEmpty() && subtypes.isEmpty()) {
                continue;
            }
            if (scopes.isEmpty() || subtypes.isEmpty()) {
                // Partial: expose it so the UI can route it to whole-category blocking.
                addIntent(result, seen, c, mode,
                        scopes.isEmpty() ? null : scopes.get(0),
                        subtypes.isEmpty() ? null : subtypes.get(0));
                continue;
            }
            int count = 0;
            for (SubtypeLabels.Label s : scopes) {
                for (SubtypeLabels.Label t : subtypes) {
                    if (count++ >= MAX_RULES_PER_CLAUSE) {
                        break;
                    }
                    addIntent(result, seen, c, mode, s, t);
                }
            }
        }
        return result;
    }

    private static void addIntent(List<Intent> out, Set<String> seen, String phrase,
                                  int mode, SubtypeLabels.Label s, SubtypeLabels.Label t) {
        String scope = s == null ? "" : keywordFor(s, phrase);
        String subtype = t == null ? "" : keywordFor(t, phrase);
        if (scope.isEmpty() && s != null) {
            scope = s.id;
        }
        if (subtype.isEmpty() && t != null) {
            subtype = t.id;
        }
        if (scope.equals(subtype)) {
            return;
        }
        Intent intent = new Intent(scope, subtype,
                s == null ? null : s.id, t == null ? null : t.id,
                mode, phrase, s != null && t != null);
        if (seen.add(intent.key())) {
            out.add(intent);
        }
    }

    /**
     * Returns {@link SubtypeRule#MODE_BLOCK} or {@link SubtypeRule#MODE_BOOST}.
     * Defaults to BOOST (soft, never hides) when no cue is present.
     */
    static int polarity(String clause) {
        String lower = clause.toLowerCase(Locale.ROOT);
        for (String cue : BLOCK_CUES) {
            if (lower.contains(cue)) {
                return SubtypeRule.MODE_BLOCK;
            }
        }
        for (String cue : BOOST_CUES) {
            if (lower.contains(cue)) {
                return SubtypeRule.MODE_BOOST;
            }
        }
        return SubtypeRule.MODE_BOOST;
    }

    private static List<SubtypeLabels.Label> matchedLabels(String text, SubtypeLabels.Label[] labels) {
        List<SubtypeLabels.Label> out = new ArrayList<>();
        for (SubtypeLabels.Label label : labels) {
            if (label.matches(text)) {
                out.add(label);
            }
        }
        return out;
    }

    private static String keywordFor(SubtypeLabels.Label label, String text) {
        return SubtypeLabels.keywordFor(label, text);
    }
}
