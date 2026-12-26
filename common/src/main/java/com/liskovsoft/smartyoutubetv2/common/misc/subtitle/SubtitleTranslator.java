package com.liskovsoft.smartyoutubetv2.common.misc.subtitle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Freshtube v34.24: BYOK (bring-your-own-key) subtitle translation core.
 *
 * <p>Pure JVM (no Android / OkHttp / org.json imports) so protocol handling,
 * alignment, caching and fallback are all unit-testable. The actual HTTP POST
 * is performed by the caller on a background thread; this class only builds
 * the OpenAI-compatible Chat Completions request and parses its response.</p>
 *
 * <p>Design invariants:
 * <ul>
 *   <li><b>1:1 alignment</b>: numbered-line protocol ("1|text"), parsed back
 *       into exactly the same number of lines in the same order. Any mismatch
 *       returns {@code null} so the caller falls back to the original text —
 *       never fabricates or drops a cue.</li>
 *   <li><b>Zero first-frame impact</b>: synchronous work here is pure string
 *       manipulation; network I/O is off-thread in {@code SubtitleManager}.</li>
 *   <li><b>Session cache</b>: bounded LRU of refined-source -> translated text
 *       to avoid re-translating repeated/rolling captions.</li>
 * </ul>
 */
public final class SubtitleTranslator {
    /** Default OpenAI-compatible endpoint; user may point to any compatible gateway. */
    public static final String DEFAULT_ENDPOINT = "https://api.openai.com/v1";
    public static final String DEFAULT_MODEL = "gpt-4o-mini";
    public static final String DEFAULT_TARGET_LANG = "简体中文";

    private static final int MAX_CACHE_ENTRIES = 2000;

    /** User-provided BYOK configuration. */
    public static final class Config {
        public final String endpoint;
        public final String apiKey;
        public final String model;
        public final String targetLang;

        public Config(String endpoint, String apiKey, String model, String targetLang) {
            this.endpoint = endpoint == null ? "" : endpoint.trim();
            this.apiKey = apiKey == null ? "" : apiKey.trim();
            this.model = (model == null || model.trim().isEmpty()) ? DEFAULT_MODEL : model.trim();
            this.targetLang = (targetLang == null || targetLang.trim().isEmpty())
                    ? DEFAULT_TARGET_LANG : targetLang.trim();
        }

        public boolean isUsable() {
            return !endpoint.isEmpty() && !apiKey.isEmpty();
        }

        /** Resolve the Chat Completions URL without double-appending the path. */
        public String chatCompletionsUrl() {
            String base = endpoint.replaceAll("/+$", "");
            if (base.endsWith("/chat/completions")) {
                return base;
            }
            return base + "/chat/completions";
        }
    }

    /** Bounded session-scoped LRU cache: refined source line -> translated line. */
    public static final class Cache {
        private final LinkedHashMap<String, String> mMap =
                new LinkedHashMap<>(256, 0.75f, true);

        public synchronized String get(String key) {
            return mMap.get(key);
        }

        public synchronized void put(String key, String value) {
            if (key == null || value == null) {
                return;
            }
            mMap.put(key, value);
            while (mMap.size() > MAX_CACHE_ENTRIES) {
                String eldest = mMap.keySet().iterator().next();
                mMap.remove(eldest);
            }
        }

        public synchronized void clear() {
            mMap.clear();
        }

        public synchronized int size() {
            return mMap.size();
        }
    }

    private SubtitleTranslator() {
    }

    /** Split lines into chunks bounded by both line count and character budget. */
    public static List<List<String>> chunk(List<String> lines, int maxLines, int maxChars) {
        List<List<String>> chunks = new ArrayList<>();
        if (lines == null || lines.isEmpty()) {
            return chunks;
        }
        List<String> current = new ArrayList<>();
        int chars = 0;
        for (String line : lines) {
            int cost = line == null ? 0 : line.length();
            if (!current.isEmpty() && (current.size() >= maxLines || chars + cost > maxChars)) {
                chunks.add(current);
                current = new ArrayList<>();
                chars = 0;
            }
            current.add(line);
            chars += cost;
        }
        if (!current.isEmpty()) {
            chunks.add(current);
        }
        return chunks;
    }

    /** Build an OpenAI-compatible Chat Completions JSON request body. */
    public static String buildRequestJson(Config cfg, List<String> lines) {
        if (cfg == null || lines == null || lines.isEmpty()) {
            return null;
        }
        String system = "You are a subtitle translator. Translate each numbered line into "
                + cfg.targetLang + ". Keep the exact same numbers and line count. "
                + "Output ONLY numbered lines in the form 'N|translation', no explanations, "
                + "no extra lines, preserve line breaks within a line as spaces.";
        StringBuilder user = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                user.append('\n');
            }
            String line = lines.get(i) == null ? "" : lines.get(i).replace('\n', ' ');
            user.append(i + 1).append('|').append(line);
        }
        StringBuilder json = new StringBuilder(512);
        json.append("{\"model\":").append(quote(cfg.model));
        json.append(",\"temperature\":0");
        json.append(",\"messages\":[");
        json.append("{\"role\":\"system\",\"content\":").append(quote(system)).append('}');
        json.append(",{\"role\":\"user\",\"content\":").append(quote(user.toString())).append('}');
        json.append("]}");
        return json.toString();
    }

    /**
     * Parse an OpenAI-compatible response into translations aligned 1:1 with
     * {@code expectedCount} lines. Returns {@code null} on any parse error or
     * missing/out-of-range number, so the caller falls back to original text.
     */
    public static List<String> parseResponseJson(String responseJson, int expectedCount) {
        if (responseJson == null || expectedCount <= 0) {
            return null;
        }
        int choicesIdx = responseJson.indexOf("\"choices\"");
        if (choicesIdx < 0) {
            return null;
        }
        String content = extractStringField(responseJson, "\"content\"", choicesIdx);
        if (content == null) {
            return null;
        }
        return parseNumberedLines(content, expectedCount);
    }

    /** Parse "N|translation" lines into an exact-size ordered list, or null. */
    public static List<String> parseNumberedLines(String content, int expectedCount) {
        if (content == null || expectedCount <= 0) {
            return null;
        }
        String[] rawLines = content.split("\\r?\\n");
        List<String> result = new ArrayList<>(Collections.<String>nCopies(expectedCount, null));
        int matched = 0;
        for (String raw : rawLines) {
            String line = raw.trim();
            int bar = line.indexOf('|');
            if (bar <= 0) {
                continue;
            }
            String numPart = line.substring(0, bar).trim();
            int idx;
            try {
                idx = Integer.parseInt(numPart);
            } catch (NumberFormatException e) {
                continue;
            }
            if (idx < 1 || idx > expectedCount) {
                continue;
            }
            String translated = line.substring(bar + 1).trim();
            if (translated.isEmpty()) {
                return null; // blank translation -> never blank the subtitle
            }
            result.set(idx - 1, translated);
            matched++;
        }
        // Every slot must be filled exactly once; duplicates or gaps -> fallback.
        if (matched != expectedCount) {
            return null;
        }
        for (String s : result) {
            if (s == null) {
                return null;
            }
        }
        return result;
    }

    /** Extract the string value of a JSON key (handling escapes), starting at fromIndex. */
    private static String extractStringField(String json, String key, int fromIndex) {
        int keyIdx = json.indexOf(key, fromIndex);
        if (keyIdx < 0) {
            return null;
        }
        int colon = json.indexOf(':', keyIdx + key.length());
        if (colon < 0) {
            return null;
        }
        int open = colon + 1;
        while (open < json.length() && Character.isWhitespace(json.charAt(open))) {
            open++;
        }
        if (open >= json.length() || json.charAt(open) != '"') {
            return null;
        }
        StringBuilder out = new StringBuilder();
        for (int i = open + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '"') {
                return out.toString();
            }
            if (c == '\\' && i + 1 < json.length()) {
                char next = json.charAt(++i);
                switch (next) {
                    case 'n': out.append('\n'); break;
                    case 'r': out.append('\r'); break;
                    case 't': out.append('\t'); break;
                    case '"': out.append('"'); break;
                    case '\\': out.append('\\'); break;
                    case '/': out.append('/'); break;
                    case 'u':
                        if (i + 4 < json.length()) {
                            try {
                                out.append((char) Integer.parseInt(json.substring(i + 1, i + 5), 16));
                                i += 4;
                            } catch (NumberFormatException e) {
                                out.append('u');
                            }
                        }
                        break;
                    default: out.append(next); break;
                }
            } else {
                out.append(c);
            }
        }
        return null; // unterminated string
    }

    /** Minimal JSON string quoting. */
    private static String quote(String s) {
        StringBuilder out = new StringBuilder(s.length() + 2);
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
            }
        }
        out.append('"');
        return out.toString();
    }
}
