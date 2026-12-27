package com.liskovsoft.smartyoutubetv2.common.exoplayer.other;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build.VERSION;
import android.util.TypedValue;
import android.view.View;
import android.view.accessibility.CaptioningManager;
import android.view.accessibility.CaptioningManager.CaptionStyle;

import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;
import com.google.android.exoplayer2.text.CaptionStyleCompat;
import com.google.android.exoplayer2.text.Cue;
import com.google.android.exoplayer2.text.TextOutput;
import com.google.android.exoplayer2.ui.SubtitleView;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.misc.subtitle.SubtitleRefiner;
import com.liskovsoft.smartyoutubetv2.common.misc.subtitle.SubtitleTranslationClient;
import com.liskovsoft.smartyoutubetv2.common.misc.subtitle.SubtitleTranslator;
import com.liskovsoft.smartyoutubetv2.common.misc.subtitle.SubtitleTuneSpec;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs;
import com.liskovsoft.smartyoutubetv2.common.prefs.common.DataChangeBase.OnDataChange;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

public class SubtitleManager implements TextOutput, OnDataChange {
    private static final String TAG = SubtitleManager.class.getSimpleName();
    private final SubtitleView mSubtitleView;
    private final Context mContext;
    private final List<SubtitleStyle> mSubtitleStyles = new ArrayList<>();
    private final AppPrefs mPrefs;
    private final PlayerData mPlayerData;
    private CharSequence subsBuffer;
    /** Freshtube v34.20: local L0/L1 subtitle refiner, reset per playback session. */
    private final SubtitleRefiner mRefiner = new SubtitleRefiner();

    /** Freshtube v34.24: BYOK translation state (all touched on main thread except executor). */
    private final SubtitleTranslator.Cache mTranslationCache = new SubtitleTranslator.Cache();
    private final ExecutorService mTranslateExecutor = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "FreshtubeSubtitleTranslate");
            t.setDaemon(true);
            return t;
        }
    });
    private int mSessionId = 0;
    private int mTranslationFailures = 0;
    private long mTranslationCooldownUntil = 0;
    private long mLastTranslationRequestMs = 0;
    private String mCurrentBatchKey = "";

    public static class SubtitleStyle {
        public final int nameResId;
        public final int subsColorResId;
        public final int backgroundColorResId;
        public final int captionStyle;

        public SubtitleStyle(int nameResId) {
            this(nameResId, -1, -1, -1);
        }

        public SubtitleStyle(int nameResId, int subsColorResId, int backgroundColorResId, int captionStyle) {
            this.nameResId = nameResId;
            this.subsColorResId = subsColorResId;
            this.backgroundColorResId = backgroundColorResId;
            this.captionStyle = captionStyle;
        }

        public boolean isSystem() {
            return subsColorResId == -1 && backgroundColorResId == -1 && captionStyle == -1;
        }
    }

    public SubtitleManager(SubtitleView subtitleView) {
        mContext = subtitleView.getContext();
        mSubtitleView = subtitleView;
        mPrefs = AppPrefs.instance(mContext);
        mPlayerData = PlayerData.instance(mContext);
        mPlayerData.setOnChange(this);
        configureSubtitleView();
    }

    @Override
    public void onDataChange() {
        configureSubtitleView();
    }

    /** Start a new playback session: reset term memory, translation cache and stale-batch guard. */
    public void beginSession(String videoTitle) {
        mRefiner.beginSession(videoTitle);
        mSessionId++;
        mTranslationCache.clear();
        mTranslationFailures = 0;
        mTranslationCooldownUntil = 0;
        mCurrentBatchKey = "";
    }

    @Override
    public void onCues(List<Cue> cues) {
        if (mSubtitleView != null) {
            List<Cue> aligned = forceCenterAlignment(cues);
            List<Cue> refined = refineCues(aligned);
            mSubtitleView.setCues(refined);
            maybeTranslate(refined);
        }
    }

    /**
     * Freshtube v34.24: BYOK translation, fully asynchronous.
     *
     * <p>The synchronous path above always shows refined source text first —
     * zero first-frame impact, 1:1 cue count/order/timing. When translation is
     * enabled and configured, a single background thread translates the batch;
     * on completion we post back to the main thread and only apply if the
     * session and batch are unchanged (Seek / track switch safe). Any failure
     * or empty translation keeps the original text (never blanks). Consecutive
     * failures trigger a cooldown so a bad key/network doesn't spin requests.</p>
     */
    private void maybeTranslate(List<Cue> refined) {
        if (refined == null || refined.isEmpty()) {
            return;
        }
        SubtitleTranslator.Config cfg = buildTranslationConfig();
        if (cfg == null || !cfg.isUsable()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now < mTranslationCooldownUntil) {
            return;
        }
        // Min interval between requests to avoid hammering user's key on rapid cue updates.
        if (now - mLastTranslationRequestMs < 250) {
            return;
        }

        List<String> sources = new ArrayList<>(refined.size());
        StringBuilder key = new StringBuilder();
        for (Cue cue : refined) {
            String text = cue.text == null ? "" : cue.text.toString();
            sources.add(text);
            key.append(text).append('\n');
        }
        String batchKey = key.toString();
        if (batchKey.equals(mCurrentBatchKey)) {
            return; // same batch already requested
        }

        // Fast path: every line already cached -> apply synchronously, no network.
        List<String> cached = lookupCache(sources);
        if (cached != null) {
            mCurrentBatchKey = batchKey;
            applyTranslatedCues(refined, cached);
            return;
        }

        mCurrentBatchKey = batchKey;
        mLastTranslationRequestMs = now;
        final int session = mSessionId;
        final String expectedBatch = batchKey;
        final List<Cue> snapshot = new ArrayList<>(refined);

        mTranslateExecutor.execute(() -> {
            List<String> translated = SubtitleTranslationClient.translate(cfg, sources);
            if (mSubtitleView == null) {
                return;
            }
            mSubtitleView.post(() -> {
                if (session != mSessionId || !expectedBatch.equals(mCurrentBatchKey)) {
                    return; // stale: Seek / new video / new cues arrived
                }
                if (translated == null || translated.size() != snapshot.size()) {
                    onTranslationFailed();
                    return;
                }
                mTranslationFailures = 0;
                for (int i = 0; i < sources.size(); i++) {
                    mTranslationCache.put(sources.get(i), translated.get(i));
                }
                applyTranslatedCues(snapshot, translated);
            });
        });
    }

    private void onTranslationFailed() {
        mTranslationFailures++;
        if (mTranslationFailures >= 3) {
            mTranslationCooldownUntil = System.currentTimeMillis() + 30_000L;
            mTranslationFailures = 0;
        }
    }

    /** Return cached translations for all lines, or null if any line is missing. */
    private List<String> lookupCache(List<String> sources) {
        List<String> result = new ArrayList<>(sources.size());
        for (String s : sources) {
            String cached = mTranslationCache.get(s);
            if (cached == null) {
                return null;
            }
            result.add(cached);
        }
        return result;
    }

    /** Rebuild cues 1:1 with translated text (same count/order, no timing change in ExoPlayer 2.10.6). */
    private void applyTranslatedCues(List<Cue> original, List<String> translated) {
        if (mSubtitleView == null || translated.size() != original.size()) {
            return;
        }
        List<Cue> result = new ArrayList<>(original.size());
        for (int i = 0; i < original.size(); i++) {
            String t = translated.get(i);
            result.add(new Cue(t == null || t.isEmpty() ? original.get(i).text : t));
        }
        mSubtitleView.setCues(result);
    }

    private SubtitleTranslator.Config buildTranslationConfig() {
        if (!mPlayerData.isSubtitleTranslationEnabled()) {
            return null;
        }
        return new SubtitleTranslator.Config(
                mPlayerData.getSubtitleTranslationEndpoint(),
                mPlayerData.getSubtitleTranslationApiKey(),
                mPlayerData.getSubtitleTranslationModel(),
                mPlayerData.getSubtitleTranslationTargetLang());
    }

    /**
     * Freshtube v34.20: apply local L0/L1 refinement to each cue's text in place
     * (1:1 cue mapping — never changes cue count, order or timing). Purely
     * synchronous, so no first-frame blocking and no stale-batch risk on Seek.
     * When refinement is off, this is a no-op.
     */
    private List<Cue> refineCues(List<Cue> cues) {
        int mode = mPlayerData.getSubtitleRefineMode();
        if (mode == PlayerData.SUBTITLE_REFINE_OFF || cues == null || cues.isEmpty()) {
            return cues;
        }
        boolean strict = mode == PlayerData.SUBTITLE_REFINE_STRICT;
        List<Cue> result = new ArrayList<>(cues.size());
        for (Cue cue : cues) {
            CharSequence text = cue.text;
            if (text != null) {
                CharSequence refined = mRefiner.refine(text.toString(), strict);
                result.add(new Cue(refined)); // sub centered by default, same as forceCenterAlignment
            } else {
                result.add(cue);
            }
        }
        return result;
    }

    public void show(boolean show) {
        if (mSubtitleView != null) {
            mSubtitleView.setVisibility(show ? View.VISIBLE : View.GONE);
        }
    }

    private List<SubtitleStyle> getSubtitleStyles() {
        return mSubtitleStyles;
    }

    private SubtitleStyle getSubtitleStyle() {
        return mPlayerData.getSubtitleStyle();
    }

    private void setSubtitleStyle(SubtitleStyle subtitleStyle) {
        mPlayerData.setSubtitleStyle(subtitleStyle);
        configureSubtitleView();
    }

    private List<Cue> forceCenterAlignment(List<Cue> cues) {
        List<Cue> result = new ArrayList<>();

        for (Cue cue : cues) {
            // Autogenerated subs repeated lines fix
            final String textStr = cue.text.toString();
            if (Helpers.endsWithAny(textStr, "\n", " ")) { // vtt subs format
                subsBuffer = textStr;
            } else if (textStr.contains("\n")) { // ttml subs format
                //CharSequence text = subsBuffer != null ? textStr.replace(subsBuffer, "").replace("\n", "") : textStr;

                CharSequence text;

                if (subsBuffer != null && textStr.contains(subsBuffer)) {
                    text = textStr.replace(subsBuffer, "").replace("\n", "");
                } else {
                    text = textStr;
                }

                result.add(new Cue(text)); // sub centered by default

                String[] split = textStr.split("\n");
                subsBuffer = split.length == 2 ? split[1] : textStr;
            } else {
                CharSequence text = subsBuffer != null ? textStr.replace(subsBuffer, "") : textStr;
                result.add(new Cue(text)); // sub centered by default
                subsBuffer = text;
            }
        }

        return result;
    }

    private void configureSubtitleView() {
        if (mSubtitleView != null) {
            // disable default style
            mSubtitleView.setApplyEmbeddedStyles(false);

            int tuneColor = mPlayerData.getSubtitleTuneColor();
            if (SubtitleTuneSpec.isCustom(tuneColor)) {
                applyTuneStyle(tuneColor);
            } else {
                SubtitleStyle subtitleStyle = getSubtitleStyle();
                if (subtitleStyle.isSystem()) {
                    if (VERSION.SDK_INT >= 19) {
                        applySystemStyle();
                    }
                } else {
                    applyStyle(subtitleStyle);
                }
            }

            mSubtitleView.setBottomPaddingFraction(mPlayerData.getSubtitlePosition());
        }
    }

    /** Freshtube v34.27: paired text/background/outline with adjustable background opacity. */
    private void applyTuneStyle(int colorMode) {
        int textColor = SubtitleTuneSpec.textColor(colorMode);
        int outlineColor = SubtitleTuneSpec.edgeColor(colorMode);
        int backgroundColor = SubtitleTuneSpec.backgroundColor(colorMode, mPlayerData.getSubtitleTuneBgOpacity());

        CaptionStyleCompat style = new CaptionStyleCompat(textColor,
                backgroundColor, Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                outlineColor, Typeface.DEFAULT_BOLD);
        mSubtitleView.setStyle(style);

        mSubtitleView.setFixedTextSize(TypedValue.COMPLEX_UNIT_PX, getTextSizePx());
    }

    private void applyStyle(SubtitleStyle subtitleStyle) {
        int textColor = ContextCompat.getColor(mContext, subtitleStyle.subsColorResId);
        int outlineColor = ContextCompat.getColor(mContext, R.color.black);
        int backgroundColor = ContextCompat.getColor(mContext, subtitleStyle.backgroundColorResId);

        CaptionStyleCompat style =
                new CaptionStyleCompat(textColor,
                        backgroundColor, Color.TRANSPARENT,
                        subtitleStyle.captionStyle,
                        outlineColor, Typeface.DEFAULT_BOLD);
        mSubtitleView.setStyle(style);

        float textSize = getTextSizePx();
        mSubtitleView.setFixedTextSize(TypedValue.COMPLEX_UNIT_PX, textSize);
    }

    @RequiresApi(19)
    private void applySystemStyle() {
        CaptioningManager captioningManager =
                (CaptioningManager) mContext.getSystemService(Context.CAPTIONING_SERVICE);

        if (captioningManager != null) {
            CaptionStyle userStyle = captioningManager.getUserStyle();

            CaptionStyleCompat style =
                    new CaptionStyleCompat(userStyle.foregroundColor,
                            userStyle.backgroundColor, VERSION.SDK_INT >= 21 ? userStyle.windowColor : Color.TRANSPARENT,
                            userStyle.edgeType,
                            userStyle.edgeColor, userStyle.getTypeface());
            mSubtitleView.setStyle(style);

            float textSizePx = getTextSizePx();
            mSubtitleView.setFixedTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx * captioningManager.getFontScale());
        }
    }

    private float getTextSizePx() {
        float textSizePx = mSubtitleView.getContext().getResources().getDimension(R.dimen.subtitle_text_size);
        return textSizePx * mPlayerData.getSubtitleScale();
    }
}
