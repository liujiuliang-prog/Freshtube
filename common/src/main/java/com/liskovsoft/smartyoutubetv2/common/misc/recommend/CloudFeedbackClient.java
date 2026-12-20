package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import android.os.Looper;

import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.CloudUserIdentity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Freshtube cloud feedback HTTP client.
 *
 * <p>Talks to the Cloudflare Worker described in freshtube-worker/README.md.
 * All calls are synchronous and MUST be invoked off the main thread (the caller
 * uses a background executor). Any failure is surfaced as {@code null} so the
 * caller transparently falls back to the on-device parser/resolver.</p>
 */
public final class CloudFeedbackClient {
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final int TIMEOUT_SEC = 8;

    private final CloudUserIdentity mIdentity;

    public CloudFeedbackClient(CloudUserIdentity identity) {
        mIdentity = identity;
    }

    /** Result of a /feedback call, or null on any failure. */
    public static final class FeedbackResult {
        public final String source;
        public final List<CloudConflictResolver.Rule> rules;
        public final List<CloudConflictResolver.Conflict> conflicts;
        public final List<String> pendingReasons;
        public final long updatedAt;

        FeedbackResult(String source, List<CloudConflictResolver.Rule> rules,
                       List<CloudConflictResolver.Conflict> conflicts,
                       List<String> pendingReasons, long updatedAt) {
            this.source = source;
            this.rules = rules;
            this.conflicts = conflicts;
            this.pendingReasons = pendingReasons;
            this.updatedAt = updatedAt;
        }
    }

    /** Send free text for parsing + conflict resolution. Never call on main thread. */
    public FeedbackResult feedback(String text, List<CloudConflictResolver.Intent> localIntents, String locale) {
        if (mIdentity == null || !mIdentity.isConfigured() || text == null) {
            return null;
        }
        checkNotMainThread();
        try {
            JSONObject body = new JSONObject();
            body.put("userKey", mIdentity.getUserKey());
            body.put("text", text);
            body.put("locale", locale == null ? "en" : locale);
            body.put("candidates", buildCandidates(localIntents));
            body.put("intents", intentsToJson(localIntents));
            body.put("existing", new JSONArray()); // authoritative rules come from server

            String url = trimTrailingSlash(mIdentity.getCloudUrl()) + "/feedback";
            JSONObject resp = postJson(url, body);
            if (resp == null || !resp.optBoolean("ok", false)) {
                return null;
            }
            return parseFeedbackResult(resp);
        } catch (Exception e) {
            return null;
        }
    }

    /** Pull the user's rules from KV. Never call on main thread. */
    public List<CloudConflictResolver.Rule> fetchRules() {
        if (mIdentity == null || !mIdentity.isConfigured()) {
            return null;
        }
        checkNotMainThread();
        try {
            String url = trimTrailingSlash(mIdentity.getCloudUrl())
                    + "/rules?userKey=" + mIdentity.getUserKey();
            JSONObject resp = getJson(url);
            if (resp == null || !resp.optBoolean("ok", false)) {
                return null;
            }
            return parseRules(resp.optJSONArray("rules"));
        } catch (Exception e) {
            return null;
        }
    }

    /** Sync locally-resolved rules up to KV (used by offline fallback). */
    public boolean syncRules(List<CloudConflictResolver.Rule> rules) {
        if (mIdentity == null || !mIdentity.isConfigured() || rules == null) {
            return false;
        }
        checkNotMainThread();
        try {
            JSONObject body = new JSONObject();
            body.put("userKey", mIdentity.getUserKey());
            body.put("rules", rulesToJson(rules));
            String url = trimTrailingSlash(mIdentity.getCloudUrl()) + "/rules";
            JSONObject resp = postJson(url, body);
            return resp != null && resp.optBoolean("ok", false);
        } catch (Exception e) {
            return false;
        }
    }

    // ----------------------- payload builders -----------------------

    /**
     * Build the multiple-choice candidate list: every scope x subtype pair from
     * the built-in vocabulary, so the small model only picks indices and cannot
     * hallucinate keywords. Local intents are also included first as hints.
     */
    private static JSONArray buildCandidates(List<CloudConflictResolver.Intent> localIntents) {
        JSONArray arr = new JSONArray();
        if (localIntents != null) {
            for (CloudConflictResolver.Intent i : localIntents) {
                if (i == null || i.scope == null || i.subtype == null) continue;
                arr.put(candidate(i.scope, i.subtype, i.mode));
            }
        }
        for (SubtypeLabels.Label s : SubtypeLabels.SCOPES) {
            for (SubtypeLabels.Label t : SubtypeLabels.SUBTYPES) {
                arr.put(candidate(s.id, t.id, 0)); // mode 0 = undecided, LLM picks
            }
        }
        return arr;
    }

    private static JSONObject candidate(String scope, String subtype, int mode) {
        JSONObject o = new JSONObject();
        try {
            o.put("scope", scope);
            o.put("subtype", subtype);
            o.put("mode", mode);
        } catch (Exception ignored) {
        }
        return o;
    }

    private static JSONArray intentsToJson(List<CloudConflictResolver.Intent> intents) {
        JSONArray arr = new JSONArray();
        if (intents == null) return arr;
        for (CloudConflictResolver.Intent i : intents) {
            if (i == null) continue;
            JSONObject o = new JSONObject();
            try {
                o.put("scope", i.scope);
                o.put("subtype", i.subtype);
                o.put("mode", i.mode);
                o.put("confidence", i.confidence);
                o.put("phrase", i.phrase);
                o.put("oppositeModes", i.oppositeModes);
            } catch (Exception ignored) {
            }
            arr.put(o);
        }
        return arr;
    }

    private static JSONArray rulesToJson(List<CloudConflictResolver.Rule> rules) {
        JSONArray arr = new JSONArray();
        for (CloudConflictResolver.Rule r : rules) {
            JSONObject o = new JSONObject();
            try {
                o.put("scope", r.scope);
                o.put("subtype", r.subtype);
                o.put("mode", r.mode);
                o.put("ts", r.ts);
            } catch (Exception ignored) {
            }
            arr.put(o);
        }
        return arr;
    }

    // ----------------------- response parsing -----------------------

    private static FeedbackResult parseFeedbackResult(JSONObject resp) {
        List<CloudConflictResolver.Rule> rules = parseRules(resp.optJSONArray("rules"));
        List<CloudConflictResolver.Conflict> conflicts = new ArrayList<>();
        JSONArray confArr = resp.optJSONArray("conflicts");
        if (confArr != null) {
            for (int i = 0; i < confArr.length(); i++) {
                JSONObject c = confArr.optJSONObject(i);
                if (c == null) continue;
                conflicts.add(new CloudConflictResolver.Conflict(
                        c.optString("type", ""), c.optString("desc", ""), c.optString("resolution", "")));
            }
        }
        List<String> pending = new ArrayList<>();
        JSONArray pendArr = resp.optJSONArray("pending");
        if (pendArr != null) {
            for (int i = 0; i < pendArr.length(); i++) {
                JSONObject p = pendArr.optJSONObject(i);
                if (p == null) continue;
                pending.add(p.optString("reason", "pending") + ": " + p.optString("scope", ""));
            }
        }
        return new FeedbackResult(resp.optString("source", "client"), rules, conflicts,
                pending, resp.optLong("updatedAt", 0));
    }

    private static List<CloudConflictResolver.Rule> parseRules(JSONArray arr) {
        List<CloudConflictResolver.Rule> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String scope = o.optString("scope", null);
            String subtype = o.optString("subtype", null);
            int mode = o.optInt("mode", CloudConflictResolver.MODE_BLOCK);
            long ts = o.optLong("ts", 0);
            if (scope == null || subtype == null || scope.isEmpty() || subtype.isEmpty()) continue;
            out.add(new CloudConflictResolver.Rule(scope, subtype, mode, ts));
        }
        return out;
    }

    // ----------------------- HTTP -----------------------

    private JSONObject postJson(String url, JSONObject body) throws IOException {
        RequestBody rb = RequestBody.create(JSON, body.toString());
        Request request = new Request.Builder()
                .url(url)
                .post(rb)
                .header("X-Freshtube-Key", mIdentity.getApiKey() == null ? "" : mIdentity.getApiKey())
                .build();
        return execute(request);
    }

    private JSONObject getJson(String url) throws IOException {
        Request request = new Request.Builder()
                .url(url)
                .get()
                .header("X-Freshtube-Key", mIdentity.getApiKey() == null ? "" : mIdentity.getApiKey())
                .build();
        return execute(request);
    }

    private JSONObject execute(Request request) throws IOException {
        OkHttpClient base = OkHttpManager.instance().getClient();
        OkHttpClient client = base.newBuilder()
                .connectTimeout(TIMEOUT_SEC, TimeUnit.SECONDS)
                .readTimeout(TIMEOUT_SEC, TimeUnit.SECONDS)
                .writeTimeout(TIMEOUT_SEC, TimeUnit.SECONDS)
                .build();
        try (Response response = client.newCall(request).execute()) {
            ResponseBody rb = response.body();
            if (rb == null || !response.isSuccessful()) {
                return null;
            }
            try {
                return new JSONObject(rb.string());
            } catch (Exception e) {
                return null; // non-JSON response -> treat as failure, caller falls back
            }
        }
    }

    private static void checkNotMainThread() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            throw new IllegalStateException("CloudFeedbackClient must not run on the main thread");
        }
    }

    private static String trimTrailingSlash(String url) {
        return url != null && url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
