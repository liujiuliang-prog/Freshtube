package com.liskovsoft.smartyoutubetv2.common.app.presenters.settings;

import android.content.Context;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionCategory;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.base.BasePresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.subtitle.SubtitleTranslator;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.common.utils.AppDialogUtil;
import com.liskovsoft.smartyoutubetv2.common.utils.SimpleEditDialog;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;

import java.util.ArrayList;
import java.util.List;

public class SubtitleSettingsPresenter extends BasePresenter<Void> {
    private final PlayerData mPlayerData;

    public SubtitleSettingsPresenter(Context context) {
        super(context);
        mPlayerData = PlayerData.instance(context);
    }

    public static SubtitleSettingsPresenter instance(Context context) {
        return new SubtitleSettingsPresenter(context);
    }

    public void show() {
        AppDialogPresenter settingsPresenter = AppDialogPresenter.instance(getContext());

        settingsPresenter.appendSingleSwitch(AppDialogUtil.createSubtitleChannelOption(getContext()));
        // Can't work properly. There is no robust language detection.
        //appendSubtitleLanguageCategory(settingsPresenter);
        //appendMoreSubtitlesSwitch(settingsPresenter);
        appendSubtitleStyleCategory(settingsPresenter);
        appendSubtitleSizeCategory(settingsPresenter);
        appendSubtitlePositionCategory(settingsPresenter);
        appendSubtitleRefineCategory(settingsPresenter);
        appendSubtitleByokCategory(settingsPresenter);

        settingsPresenter.showDialog(getContext().getString(R.string.subtitle_category_title));
    }

    //private void appendSubtitleLanguageCategory(AppSettingsPresenter settingsPresenter) {
    //    String subtitleLanguageTitle = getContext().getString(R.string.subtitle_language);
    //    String subtitlesDisabled = getContext().getString(R.string.subtitles_disabled);
    //
    //    LangUpdater langUpdater = new LangUpdater(getContext());
    //    Map<String, String> locales = langUpdater.getSupportedLocales();
    //    FormatItem currentFormat = mPlayerData.getFormat(FormatItem.TYPE_SUBTITLE);
    //
    //    List<OptionItem> options = new ArrayList<>();
    //
    //    options.add(UiOptionItem.from(
    //            subtitlesDisabled, option -> mPlayerData.setFormat(FormatItem.fromLanguage(null)),
    //            currentFormat == null || currentFormat.equals(FormatItem.fromLanguage(null))));
    //
    //    for (Entry<String, String> entry : locales.entrySet()) {
    //        if (entry.getValue().isEmpty()) {
    //            // Remove default language entry
    //            continue;
    //        }
    //
    //        options.add(UiOptionItem.from(
    //                entry.getKey(), option -> mPlayerData.setFormat(FormatItem.fromLanguage(entry.getValue())),
    //                FormatItem.fromLanguage(entry.getValue()).equals(currentFormat)));
    //    }
    //
    //    settingsPresenter.appendRadioCategory(subtitleLanguageTitle, options);
    //}

    private void appendSubtitleStyleCategory(AppDialogPresenter settingsPresenter) {
        OptionCategory category = AppDialogUtil.createSubtitleStylesCategory(getContext());
        settingsPresenter.appendRadioCategory(category.title, category.options);
    }

    private void appendSubtitleSizeCategory(AppDialogPresenter settingsPresenter) {
        OptionCategory category = AppDialogUtil.createSubtitleSizeCategory(getContext());
        settingsPresenter.appendRadioCategory(category.title, category.options);
    }

    private void appendSubtitlePositionCategory(AppDialogPresenter settingsPresenter) {
        OptionCategory category = AppDialogUtil.createSubtitlePositionCategory(getContext());
        settingsPresenter.appendRadioCategory(category.title, category.options);
    }

    /** Freshtube v34.20: local subtitle refinement strength (off / standard / strict). */
    private void appendSubtitleRefineCategory(AppDialogPresenter settingsPresenter) {
        int current = mPlayerData.getSubtitleRefineMode();
        List<OptionItem> options = new ArrayList<>();
        int[][] modes = {
                {PlayerData.SUBTITLE_REFINE_OFF, R.string.subtitle_refine_off},
                {PlayerData.SUBTITLE_REFINE_STANDARD, R.string.subtitle_refine_standard},
                {PlayerData.SUBTITLE_REFINE_STRICT, R.string.subtitle_refine_strict}
        };
        for (int[] pair : modes) {
            options.add(UiOptionItem.from(getContext().getString(pair[1]),
                    option -> {
                        mPlayerData.setSubtitleRefineMode(pair[0]);
                        Utils.showPlayerControls(getContext(), false);
                    },
                    current == pair[0]));
        }
        settingsPresenter.appendRadioCategory(getContext().getString(R.string.subtitle_refine_category), options);
    }

    /**
     * Freshtube v34.24: BYOK translation on/off + four editable fields.
     * Toggle is a two-option radio category; each field is a single button
     * whose description shows the current value. Tapping opens SimpleEditDialog
     * (centered, TV remote friendly); API key uses password masking.
     * Only takes effect when enabled AND endpoint + key are filled in.
     */
    private void appendSubtitleByokCategory(AppDialogPresenter settingsPresenter) {
        boolean enabled = mPlayerData.isSubtitleTranslationEnabled();
        List<OptionItem> toggle = new ArrayList<>();
        toggle.add(UiOptionItem.from(getContext().getString(R.string.subtitle_byok_off),
                option -> {
                    mPlayerData.setSubtitleTranslationEnabled(false);
                    Utils.showPlayerControls(getContext(), false);
                }, !enabled));
        toggle.add(UiOptionItem.from(getContext().getString(R.string.subtitle_byok_on),
                option -> {
                    mPlayerData.setSubtitleTranslationEnabled(true);
                    Utils.showPlayerControls(getContext(), false);
                }, enabled));
        settingsPresenter.appendRadioCategory(
                getContext().getString(R.string.subtitle_byok_category), toggle);

        settingsPresenter.appendSingleButton(UiOptionItem.from(
                getContext().getString(R.string.subtitle_byok_endpoint),
                valueDesc(mPlayerData.getSubtitleTranslationEndpoint(), R.string.subtitle_byok_endpoint_desc),
                option -> SimpleEditDialog.showWithDesc(getContext(),
                        getContext().getString(R.string.subtitle_byok_endpoint),
                        getContext().getString(R.string.subtitle_byok_endpoint_desc),
                        SubtitleTranslator.DEFAULT_ENDPOINT,
                        mPlayerData.getSubtitleTranslationEndpoint(),
                        val -> {
                            mPlayerData.setSubtitleTranslationEndpoint(val);
                            return true;
                        })));
        settingsPresenter.appendSingleButton(UiOptionItem.from(
                getContext().getString(R.string.subtitle_byok_apikey),
                mPlayerData.getSubtitleTranslationApiKey().isEmpty()
                        ? getContext().getString(R.string.subtitle_byok_apikey_desc)
                        : "••••••••",
                option -> SimpleEditDialog.showPassword(getContext(),
                        getContext().getString(R.string.subtitle_byok_apikey),
                        mPlayerData.getSubtitleTranslationApiKey(),
                        val -> {
                            mPlayerData.setSubtitleTranslationApiKey(val);
                            return true;
                        })));
        settingsPresenter.appendSingleButton(UiOptionItem.from(
                getContext().getString(R.string.subtitle_byok_model),
                valueDesc(mPlayerData.getSubtitleTranslationModel(), R.string.subtitle_byok_model_desc),
                option -> SimpleEditDialog.showWithDesc(getContext(),
                        getContext().getString(R.string.subtitle_byok_model),
                        getContext().getString(R.string.subtitle_byok_model_desc),
                        SubtitleTranslator.DEFAULT_MODEL,
                        mPlayerData.getSubtitleTranslationModel(),
                        val -> {
                            mPlayerData.setSubtitleTranslationModel(val);
                            return true;
                        })));
        settingsPresenter.appendSingleButton(UiOptionItem.from(
                getContext().getString(R.string.subtitle_byok_lang),
                valueDesc(mPlayerData.getSubtitleTranslationTargetLang(), R.string.subtitle_byok_lang_desc),
                option -> SimpleEditDialog.showWithDesc(getContext(),
                        getContext().getString(R.string.subtitle_byok_lang),
                        getContext().getString(R.string.subtitle_byok_lang_desc),
                        SubtitleTranslator.DEFAULT_TARGET_LANG,
                        mPlayerData.getSubtitleTranslationTargetLang(),
                        val -> {
                            mPlayerData.setSubtitleTranslationTargetLang(val);
                            return true;
                        })));
    }

    private CharSequence valueDesc(String current, int hintResId) {
        return current == null || current.isEmpty()
                ? getContext().getString(hintResId)
                : current;
    }

    private void appendMoreSubtitlesSwitch(AppDialogPresenter settingsPresenter) {
        settingsPresenter.appendSingleSwitch(UiOptionItem.from("Unlock more subtitles",
                option -> MediaServiceData.instance().setMoreSubtitlesUnlocked(option.isSelected()),
                MediaServiceData.instance().isMoreSubtitlesUnlocked()));
    }
}
