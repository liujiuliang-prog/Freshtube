package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;
import java.util.UUID;

/**
 * Freshtube cloud feedback identity.
 *
 * <p>By default a random anonymous UUID is generated on first use and stored
 * locally. No Google account, email or watch history is ever uploaded. Users
 * who want cross-device sync can optionally set a 6-character sync code, which
 * becomes the KV key instead of the UUID.</p>
 *
 * <p>The KV key is sanitized to [A-Za-z0-9_-] on both client and Worker so the
 * two sides always derive the same key.</p>
 */
public final class CloudUserIdentity {
    private static final String PREFS = "freshtube_cloud_identity";
    private static final String KEY_UUID = "uuid";
    private static final String KEY_SYNC_CODE = "sync_code";
    private static final String KEY_CLOUD_URL = "cloud_url";
    private static final String KEY_API_KEY = "api_key";

    private final SharedPreferences mPrefs;

    private CloudUserIdentity(Context context) {
        mPrefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static CloudUserIdentity instance(Context context) {
        return new CloudUserIdentity(context);
    }

    /** The key used as the KV key. Sync code takes priority when set. */
    public String getUserKey() {
        String sync = getSyncCode();
        if (sync != null && !sync.trim().isEmpty()) {
            return sanitize(sync);
        }
        return sanitize(getOrCreateUuid());
    }

    public String getOrCreateUuid() {
        String uuid = mPrefs.getString(KEY_UUID, null);
        if (uuid == null || uuid.trim().isEmpty()) {
            uuid = UUID.randomUUID().toString();
            mPrefs.edit().putString(KEY_UUID, uuid).apply();
        }
        return uuid;
    }

    public String getSyncCode() {
        return mPrefs.getString(KEY_SYNC_CODE, null);
    }

    /** Normalizes to upper-case 6 chars; empty string clears it. */
    public void setSyncCode(String code) {
        String normalized = code == null ? "" : code.trim().toUpperCase(Locale.ROOT)
                .replaceAll("[^A-Z0-9]", "");
        if (normalized.length() > 6) {
            normalized = normalized.substring(0, 6);
        }
        mPrefs.edit().putString(KEY_SYNC_CODE, normalized.isEmpty() ? null : normalized).apply();
    }

    public String getCloudUrl() {
        return mPrefs.getString(KEY_CLOUD_URL, "");
    }

    public void setCloudUrl(String url) {
        mPrefs.edit().putString(KEY_CLOUD_URL, url == null ? "" : url.trim()).apply();
    }

    public String getApiKey() {
        return mPrefs.getString(KEY_API_KEY, "");
    }

    public void setApiKey(String key) {
        mPrefs.edit().putString(KEY_API_KEY, key == null ? "" : key.trim()).apply();
    }

    public boolean isConfigured() {
        String url = getCloudUrl();
        return url != null && (url.startsWith("https://") || url.startsWith("http://"));
    }

    /** Must match Worker kvKey(): strip to [A-Za-z0-9_-], max 64 chars. */
    public static String sanitize(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("[^A-Za-z0-9_-]", "");
        return cleaned.substring(0, Math.min(64, cleaned.length()));
    }
}
