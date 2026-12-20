package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import java.util.Locale;

/**
 * A fine-grained preference rule: a "big category" (scope) combined with a
 * sub-type (subtype), plus an action mode.
 *
 * <p>Example: scope="足球" (football), subtype="集锦" (highlights),
 * mode=BLOCK means "hide football videos whose title matches highlights" —
 * while league / World Cup videos of the same scope are kept. This fixes the
 * over-block / over-recommend problem of a single coarse keyword.</p>
 *
 * <p>Android-free and deterministic so it can be JVM-unit-tested. Matching is
 * an AND: both the scope and the subtype keyword must appear in the text
 * (case-insensitive, locale-independent lowercase).</p>
 */
public class SubtypeRule {
    public static final int MODE_BLOCK = 0;
    public static final int MODE_BOOST = 1;

    public String scope;
    public String subtype;
    public int mode;

    public SubtypeRule() {
    }

    public SubtypeRule(String scope, String subtype, int mode) {
        this.scope = scope;
        this.subtype = subtype;
        this.mode = mode;
    }

    /** True when both scope and subtype appear in the text (AND match). */
    public boolean matches(String text) {
        return matches(text, scope, subtype);
    }

    /** Pure AND matcher. Null/empty inputs never match. */
    public static boolean matches(String text, String scope, String subtype) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        if (isBlank(scope) || isBlank(subtype)) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains(scope.trim().toLowerCase(Locale.ROOT))
                && lower.contains(subtype.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * Match against the combined title + author text. The scope keyword may come
     * from the channel name while the subtype keyword comes from the title (or
     * vice versa), so we join them and require both words to appear in the union.
     */
    public boolean matches(String title, String author) {
        String a = title == null ? "" : title;
        String b = author == null ? "" : author;
        return matches(a + " " + b);
    }

    public boolean isBlock() {
        return mode == MODE_BLOCK;
    }

    public boolean isBoost() {
        return mode == MODE_BOOST;
    }

    /** Identity used for toggle/dedupe: scope + subtype + mode. */
    public String key() {
        return key(scope, subtype, mode);
    }

    public static String key(String scope, String subtype, int mode) {
        return (scope == null ? "" : scope.trim().toLowerCase(Locale.ROOT)) + "|"
                + (subtype == null ? "" : subtype.trim().toLowerCase(Locale.ROOT)) + "|"
                + mode;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SubtypeRule)) {
            return false;
        }
        SubtypeRule other = (SubtypeRule) o;
        return key().equals(other.key());
    }

    @Override
    public int hashCode() {
        return key().hashCode();
    }
}
