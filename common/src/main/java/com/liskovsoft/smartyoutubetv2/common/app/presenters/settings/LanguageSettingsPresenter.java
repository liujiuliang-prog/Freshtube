package com.liskovsoft.smartyoutubetv2.common.app.presenters.settings;

import android.content.Context;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.sharedutils.locale.LocaleUpdater;
import com.liskovsoft.sharedutils.locale.LocaleUtility;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.base.BasePresenter;
import com.liskovsoft.smartyoutubetv2.common.prefs.PreferredLanguagesData;
import com.liskovsoft.smartyoutubetv2.common.prefs.SubtitleLanguagesData;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;

public class LanguageSettingsPresenter extends BasePresenter<Void> {
    // Curated list of common languages; codes are normalized to ISO 639-1 by the data classes.
    private static final String[][] SUPPORTED_LANGS = {
            {"中文 (Chinese)", "zh"},
            {"English", "en"},
            {"日本語 (Japanese)", "ja"},
            {"한국어 (Korean)", "ko"},
            {"Español (Spanish)", "es"},
            {"Français (French)", "fr"},
            {"Deutsch (German)", "de"},
            {"Русский (Russian)", "ru"},
            {"Português (Portuguese)", "pt"},
            {"Italiano (Italian)", "it"},
            {"العربية (Arabic)", "ar"},
            {"हिन्दी (Hindi)", "hi"}
    };

    private final LocaleUpdater mLangUpdater;
    private boolean mRestartApp;
    private final Runnable mOnFinish = () -> {
        if (mRestartApp) {
            mRestartApp = false;
            MessageHelpers.showLongMessage(getContext(), R.string.msg_restart_app);
        }
    };

    public LanguageSettingsPresenter(Context context) {
        super(context);
        mLangUpdater = new LocaleUpdater(context);
    }

    public static LanguageSettingsPresenter instance(Context context) {
        return new LanguageSettingsPresenter(context);
    }

    public void show() {
        AppDialogPresenter settingsPresenter = AppDialogPresenter.instance(getContext());

        appendLanguageCategory(settingsPresenter);
        appendCountryCategory(settingsPresenter);
        appendPreferredLanguagesCategory(settingsPresenter);
        appendSubtitleLanguagesCategory(settingsPresenter);

        settingsPresenter.showDialog(getContext().getString(R.string.settings_language_country), mOnFinish);
    }

    private void appendLanguageCategory(AppDialogPresenter settingsPresenter) {
        Map<String, String> languages = getSupportedLanguages();
        String language = mLangUpdater.getPreferredLanguage();
        String languageTitle = "";

        List<OptionItem> options = new ArrayList<>();

        for (Entry<String, String> entry : languages.entrySet()) {
            if (entry.getValue().equals(language)) {
                languageTitle = String.format(" (%s)", entry.getKey());
            }

            options.add(UiOptionItem.from(
                    entry.getKey(),
                    option -> {
                        mLangUpdater.setPreferredLanguage(entry.getValue());
                        mRestartApp = true;
                        //settingsPresenter.closeDialog(); // sometimes cause crashes
                    },
                    entry.getValue().equals(language)));
        }

        settingsPresenter.appendRadioCategory(
                getContext().getString(R.string.dialog_select_language) + languageTitle, options);
    }

    private void appendCountryCategory(AppDialogPresenter settingsPresenter) {
        Map<String, String> countries = getSupportedCountries();
        String country = mLangUpdater.getPreferredCountry();
        String countryTitle = "";

        List<OptionItem> options = new ArrayList<>();

        for (Entry<String, String> entry : countries.entrySet()) {
            if (entry.getValue().equals(country)) {
                countryTitle = String.format(" (%s)", entry.getKey());
            }

            options.add(UiOptionItem.from(
                    entry.getKey(),
                    option -> {
                        mLangUpdater.setPreferredCountry(entry.getValue());
                        mRestartApp = true;
                        //settingsPresenter.closeDialog(); // sometimes cause crashes
                    },
                    entry.getValue().equals(country)));
        }

        settingsPresenter.appendRadioCategory(
                getContext().getString(R.string.dialog_select_country) + countryTitle, options);
    }

    /**
     * Layer 2 — video languages (multi-select). Drives the Home title/audio gate.
     * While unconfigured, follows the UI language dynamically; once edited, fixed.
     */
    private void appendPreferredLanguagesCategory(AppDialogPresenter settingsPresenter) {
        final PreferredLanguagesData data = PreferredLanguagesData.instance(getContext());

        List<OptionItem> options = new ArrayList<>();
        for (final String[] lang : SUPPORTED_LANGS) {
            options.add(UiOptionItem.from(lang[0], option -> {
                if (option.isSelected()) {
                    data.add(lang[1]);
                } else {
                    data.remove(lang[1]);
                }
            }, data.contains(lang[1])));
        }
        settingsPresenter.appendCheckedCategory(
                getContext().getString(R.string.preferred_languages_desc), options);
        settingsPresenter.appendSingleButton(UiOptionItem.from(
                getContext().getString(R.string.lang_follow_default_video),
                option -> {
                    data.resetToDefault();
                    MessageHelpers.showLongMessage(getContext(), R.string.lang_reset_done);
                }));
    }

    /**
     * Layer 3 — subtitle languages (multi-select). Drives the Home subtitle-track gate.
     * While unconfigured, follows UI ∪ video languages dynamically; once edited, fixed.
     * Used only by recommendation filtering, not by the player's subtitle selection.
     */
    private void appendSubtitleLanguagesCategory(AppDialogPresenter settingsPresenter) {
        final SubtitleLanguagesData data = SubtitleLanguagesData.instance(getContext());

        List<OptionItem> options = new ArrayList<>();
        for (final String[] lang : SUPPORTED_LANGS) {
            options.add(UiOptionItem.from(lang[0], option -> {
                if (option.isSelected()) {
                    data.add(lang[1]);
                } else {
                    data.remove(lang[1]);
                }
            }, data.contains(lang[1])));
        }
        settingsPresenter.appendCheckedCategory(
                getContext().getString(R.string.subtitle_languages_desc), options);
        settingsPresenter.appendSingleButton(UiOptionItem.from(
                getContext().getString(R.string.lang_follow_default_subtitle),
                option -> {
                    data.resetToDefault();
                    MessageHelpers.showLongMessage(getContext(), R.string.lang_reset_done);
                }));
    }

    /**
     * Gets map of Human readable locale names and their respective lang codes
     * @return locale name/code map
     */
    private Map<String, String> getSupportedLanguages() {
        LinkedHashMap<String, String> map = new LinkedHashMap<>();
        String language = LocaleUtility.getCurrentLocale(getContext()).getDisplayLanguage();
        map.put(getContext().getResources().getString(R.string.default_lang) + " - " + language, "");
        return Helpers.getMap(Helpers.sortNatural(getContext().getResources().getStringArray(R.array.supported_languages)), "|", map);
    }

    private Map<String, String> getSupportedCountries() {
        LinkedHashMap<String, String> map = new LinkedHashMap<>();
        String country = LocaleUtility.getCurrentLocale(getContext()).getDisplayCountry();
        map.put(getContext().getResources().getString(R.string.default_lang) + " - " + country, "");
        return Helpers.getMap(Helpers.sortNatural(getContext().getResources().getStringArray(R.array.supported_countries)), "|", map);
    }
}
