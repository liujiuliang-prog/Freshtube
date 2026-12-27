package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Freshtube v34.25: local search history fallback.
 *
 * <p>YouTube's empty-query suggest endpoint ({@code getSearchTags("")}) supplies
 * history/suggestions but depends on sign-in state and region and may return an
 * empty list. This class keeps a small, device-local list of recent search queries
 * so the search page always has a history row even when the server returns nothing.
 * Server suggestions are still shown and merged with local history (local first,
 * de-duplicated, bounded).</p>
 *
 * <p>Pure JVM (no Android imports) so encode/decode/add/merge are unit-testable.
 * Encoding escapes the delimiter so arbitrary query text (including '|') is safe.</p>
 */
public final class LocalSearchHistory {
    public static final int MAX_ENTRIES = 15;
    private static final String DELIM = "|";
    private static final String ESCAPE = "%7C";

    private LocalSearchHistory() {
    }

    /** Record a query: most-recent first, de-duplicated, bounded to {@link #MAX_ENTRIES}. */
    public static List<String> add(List<String> history, String query) {
        List<String> result = new ArrayList<>();
        if (history != null) {
            result.addAll(history);
        }
        if (query == null || query.trim().isEmpty()) {
            return result;
        }
        String q = query.trim();
        result.remove(q);
        result.add(0, q);
        return trim(result);
    }

    /** Merge local history ahead of server suggestions, preserving order and removing duplicates. */
    public static List<String> merge(List<String> local, List<String> remote) {
        Set<String> seen = new LinkedHashSet<>();
        if (local != null) {
            for (String s : local) {
                if (s != null && !s.trim().isEmpty()) {
                    seen.add(s.trim());
                }
            }
        }
        if (remote != null) {
            for (String s : remote) {
                if (s != null && !s.trim().isEmpty()) {
                    seen.add(s.trim());
                }
            }
        }
        return trim(new ArrayList<>(seen));
    }

    private static List<String> trim(List<String> list) {
        if (list.size() > MAX_ENTRIES) {
            return new ArrayList<>(list.subList(0, MAX_ENTRIES));
        }
        return list;
    }

    /** Serialize to a delimiter-safe string for persistence. */
    public static String encode(List<String> history) {
        if (history == null || history.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String s : history) {
            if (s == null || s.trim().isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(DELIM);
            }
            sb.append(s.trim().replace(DELIM, ESCAPE));
        }
        return sb.toString();
    }

    /** Deserialize a persisted string; tolerates null/empty/malformed input. */
    public static List<String> decode(String raw) {
        List<String> result = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            return result;
        }
        for (String part : raw.split("\\" + DELIM, -1)) {
            String s = part.replace(ESCAPE, DELIM).trim();
            if (!s.isEmpty()) {
                result.add(s);
            }
        }
        return trim(result);
    }
}
