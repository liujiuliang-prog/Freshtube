package com.liskovsoft.smartyoutubetv2.common.misc.subtitle;

import com.liskovsoft.sharedutils.okhttp.OkHttpManager;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Freshtube v34.24: thin OkHttp transport for BYOK subtitle translation.
 *
 * <p>Synchronous by design — MUST be invoked on a background thread by
 * {@code SubtitleManager}. Returns {@code null} on any failure (network,
 * non-2xx, malformed response, incomplete alignment) so the caller keeps the
 * original subtitle text. Never throws to the caller's UI thread.</p>
 */
public final class SubtitleTranslationClient {
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final int TIMEOUT_SEC = 8;
    private static final int MAX_LINES_PER_REQUEST = 20;
    private static final int MAX_CHARS_PER_REQUEST = 1600;

    private SubtitleTranslationClient() {
    }

    /**
     * Translate one batch of refined lines into {@code cfg.targetLang}.
     * Returns a list aligned 1:1 with {@code lines}, or {@code null} on failure.
     */
    public static List<String> translate(SubtitleTranslator.Config cfg, List<String> lines) {
        if (cfg == null || !cfg.isUsable() || lines == null || lines.isEmpty()) {
            return null;
        }
        List<List<String>> chunks = SubtitleTranslator.chunk(lines, MAX_LINES_PER_REQUEST, MAX_CHARS_PER_REQUEST);
        List<String> out = new java.util.ArrayList<>(lines.size());
        for (List<String> chunk : chunks) {
            List<String> part = translateChunk(cfg, chunk);
            if (part == null) {
                return null; // whole batch fails together -> no partial/broken subtitles
            }
            out.addAll(part);
        }
        return out.size() == lines.size() ? out : null;
    }

    private static List<String> translateChunk(SubtitleTranslator.Config cfg, List<String> lines) {
        String requestJson = SubtitleTranslator.buildRequestJson(cfg, lines);
        if (requestJson == null) {
            return null;
        }
        RequestBody rb = RequestBody.create(JSON, requestJson);
        Request request = new Request.Builder()
                .url(cfg.chatCompletionsUrl())
                .header("Authorization", "Bearer " + cfg.apiKey)
                .post(rb)
                .build();
        OkHttpClient base = OkHttpManager.instance().getClient();
        OkHttpClient client = base.newBuilder()
                .connectTimeout(TIMEOUT_SEC, TimeUnit.SECONDS)
                .readTimeout(TIMEOUT_SEC, TimeUnit.SECONDS)
                .writeTimeout(TIMEOUT_SEC, TimeUnit.SECONDS)
                .build();
        try (Response response = client.newCall(request).execute()) {
            ResponseBody body = response.body();
            if (body == null || !response.isSuccessful()) {
                return null;
            }
            return SubtitleTranslator.parseResponseJson(body.string(), lines.size());
        } catch (IOException e) {
            return null;
        } catch (RuntimeException e) {
            return null;
        }
    }
}
