package com.liskovsoft.smartyoutubetv2.common.utils;

import android.content.Context;
import android.content.SharedPreferences;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.prefs.NetworkData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerTweaksData;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Freshtube v34.29: opt-out network self-healing layer.
 *
 * <p>Sits above (and never replaces) the manual network settings. Only adjusts
 * local transport parameters (DNS mode, network engine, TLS compatibility) when
 * there is concrete evidence of a failure, and never overwrites an option the
 * user explicitly set. Every change is single-step, recorded, and undoable.</p>
 *
 * <p>Scope boundary: no VPN / proxy configuration is created, read, or modified.</p>
 */
public final class NetworkAutoAdjuster {
    private static final String PREFS_NAME = "freshtube_network_auto_adjuster";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_LAST_ACTION = "last_action";
    private static final String KEY_UNDO_DNS = "undo_dns";
    private static final String KEY_UNDO_ENGINE = "undo_engine";
    private static final String KEY_UNDO_CONSCRYPT = "undo_conscrypt";
    private static final String KEY_MANUAL_DNS = "manual_dns";
    private static final String KEY_MANUAL_ENGINE = "manual_engine";
    private static final String KEY_MANUAL_CONSCRYPT = "manual_conscrypt";
    private static final String PROBE_URL = "https://www.youtube.com/generate_204";

    private NetworkAutoAdjuster() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    /** Mark an option as explicitly configured by the user so auto-adjust never overrides it. */
    public static void markManualDns(Context ctx) {
        prefs(ctx).edit().putBoolean(KEY_MANUAL_DNS, true).apply();
    }

    public static void markManualEngine(Context ctx) {
        prefs(ctx).edit().putBoolean(KEY_MANUAL_ENGINE, true).apply();
    }

    public static void markManualConscrypt(Context ctx) {
        prefs(ctx).edit().putBoolean(KEY_MANUAL_CONSCRYPT, true).apply();
    }

    public static boolean hasUndo(Context ctx) {
        SharedPreferences p = prefs(ctx);
        return p.contains(KEY_UNDO_DNS) || p.contains(KEY_UNDO_ENGINE) || p.contains(KEY_UNDO_CONSCRYPT);
    }

    /** Short status line shown in the network settings dialog. */
    public static String getStatusText(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String lastAction = p.getString(KEY_LAST_ACTION, null);
        if (lastAction == null) {
            return ctx.getString(R.string.auto_adjust_network_status_ok);
        }
        return ctx.getString(R.string.auto_adjust_network_status_fixed, lastAction);
    }

    /**
     * Called when a load or playback error occurs. Performs at most one minimal
     * adjustment per error, only when the evidence matches.
     *
     * @return true if an adjustment was made.
     */
    public static boolean onError(Context ctx, Throwable error) {
        if (error == null || !isEnabled(ctx)) {
            return false;
        }

        Throwable root = rootCause(error);
        String msg = root == null ? "" : String.valueOf(root.getMessage());
        String cls = root == null ? "" : root.getClass().getSimpleName();
        SharedPreferences p = prefs(ctx);
        PlayerTweaksData tweaks = PlayerTweaksData.instance(ctx);

        // BotGuard JS (poToken) fetch + public DNS timeout/handshake failure:
        // restore system DNS, never auto-enable Google DNS.
        boolean dnsError = tweaks.getPreferredDnsType() == PlayerTweaksData.DNS_TYPE_GOOGLE
                && (isConnectivityFailure(root, msg)
                    || msg.contains("www.google.com/js/th/")
                    || msg.contains("No address associated with hostname"));
        if (dnsError && !p.getBoolean(KEY_MANUAL_DNS, false)) {
            int prevDns = tweaks.getPreferredDnsType();
            int prevEngine = tweaks.getPlayerDataSource();
            p.edit()
                    .putInt(KEY_UNDO_DNS, prevDns)
                    .putInt(KEY_UNDO_ENGINE, prevEngine)
                    .putString(KEY_LAST_ACTION, ctx.getString(R.string.auto_adjust_network_action_dns))
                    .apply();
            tweaks.setPreferredDnsType(PlayerTweaksData.DNS_TYPE_SYSTEM);
            tweaks.setPlayerDataSource(Utils.getFasterDataSource());
            MessageHelpers.showLongMessage(ctx, ctx.getString(R.string.auto_adjust_network_fixed_dns));
            return true;
        }

        if (isTlsFailure(cls, msg)
                && !p.getBoolean(KEY_MANUAL_CONSCRYPT, false)
                && !NetworkData.instance(ctx).isConscryptEnabled()) {
            p.edit()
                    .putBoolean(KEY_UNDO_CONSCRYPT, false)
                    .putString(KEY_LAST_ACTION, ctx.getString(R.string.auto_adjust_network_action_tls))
                    .apply();
            NetworkData.instance(ctx).setConscryptEnabled(true);
            MessageHelpers.showLongMessage(ctx, ctx.getString(R.string.auto_adjust_network_fixed_tls));
            return true;
        }

        if (msg.contains("Exception in CronetUrlRequest")
                && !p.getBoolean(KEY_MANUAL_ENGINE, false)
                && tweaks.getPlayerDataSource() != PlayerTweaksData.PLAYER_DATA_SOURCE_DEFAULT) {
            p.edit()
                    .putInt(KEY_UNDO_ENGINE, tweaks.getPlayerDataSource())
                    .putString(KEY_LAST_ACTION, ctx.getString(R.string.auto_adjust_network_action_engine))
                    .apply();
            tweaks.setPlayerDataSource(PlayerTweaksData.PLAYER_DATA_SOURCE_DEFAULT);
            MessageHelpers.showLongMessage(ctx, ctx.getString(R.string.auto_adjust_network_fixed_engine));
            return true;
        }

        return false;
    }

    /** Active, lightweight connectivity check. Network probe runs off the main thread. */
    public static void checkNow(Context ctx, Runnable onDone) {
        final Context appCtx = ctx.getApplicationContext();
        new Thread(() -> {
            boolean ok = probe();
            Utils.post(() -> {
                if (!ok && isEnabled(appCtx)) {
                    PlayerTweaksData tweaks = PlayerTweaksData.instance(appCtx);
                    SharedPreferences p = prefs(appCtx);
                    if (tweaks.getPreferredDnsType() == PlayerTweaksData.DNS_TYPE_GOOGLE
                            && !p.getBoolean(KEY_MANUAL_DNS, false)) {
                        p.edit()
                                .putInt(KEY_UNDO_DNS, tweaks.getPreferredDnsType())
                                .putInt(KEY_UNDO_ENGINE, tweaks.getPlayerDataSource())
                                .putString(KEY_LAST_ACTION, appCtx.getString(R.string.auto_adjust_network_action_dns))
                                .apply();
                        tweaks.setPreferredDnsType(PlayerTweaksData.DNS_TYPE_SYSTEM);
                        tweaks.setPlayerDataSource(Utils.getFasterDataSource());
                        MessageHelpers.showLongMessage(appCtx, appCtx.getString(R.string.auto_adjust_network_fixed_dns));
                    } else {
                        MessageHelpers.showLongMessage(appCtx, appCtx.getString(R.string.auto_adjust_network_check_failed));
                    }
                } else {
                    MessageHelpers.showLongMessage(appCtx, appCtx.getString(R.string.auto_adjust_network_check_ok));
                }
                if (onDone != null) {
                    onDone.run();
                }
            });
        }, "NetworkAutoAdjuster").start();
    }

    /** Restore the values recorded before the last automatic adjustment. */
    public static boolean undo(Context ctx) {
        SharedPreferences p = prefs(ctx);
        if (!hasUndo(ctx)) {
            return false;
        }
        PlayerTweaksData tweaks = PlayerTweaksData.instance(ctx);
        NetworkData networkData = NetworkData.instance(ctx);
        if (p.contains(KEY_UNDO_DNS)) {
            tweaks.setPreferredDnsType(p.getInt(KEY_UNDO_DNS, PlayerTweaksData.DNS_TYPE_SYSTEM));
        }
        if (p.contains(KEY_UNDO_ENGINE)) {
            tweaks.setPlayerDataSource(p.getInt(KEY_UNDO_ENGINE, Utils.getFasterDataSource()));
        }
        if (p.contains(KEY_UNDO_CONSCRYPT)) {
            networkData.setConscryptEnabled(p.getBoolean(KEY_UNDO_CONSCRYPT, false));
        }
        p.edit()
                .remove(KEY_UNDO_DNS)
                .remove(KEY_UNDO_ENGINE)
                .remove(KEY_UNDO_CONSCRYPT)
                .remove(KEY_LAST_ACTION)
                .apply();
        MessageHelpers.showLongMessage(ctx, ctx.getString(R.string.auto_adjust_network_undone));
        return true;
    }

    private static boolean probe() {
        try {
            Request request = new Request.Builder().url(PROBE_URL).head().build();
            try (Response response = OkHttpManager.instance().getClient().newCall(request).execute()) {
                return response.isSuccessful() || response.code() == 405;
            }
        } catch (Exception e) {
            return false;
        }
    }

    static Throwable rootCause(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    static boolean isConnectivityFailure(Throwable root, String msg) {
        return root instanceof java.io.IOException
                || msg.contains("Interrupted OkHttp request")
                || msg.contains("timeout")
                || msg.contains("failed to connect")
                || msg.contains("Connection reset");
    }

    static boolean isTlsFailure(String cls, String msg) {
        return cls.contains("SSL") || msg.contains("SSLHandshake")
                || msg.contains("Certificate") || msg.contains("Trust anchor");
    }
}
