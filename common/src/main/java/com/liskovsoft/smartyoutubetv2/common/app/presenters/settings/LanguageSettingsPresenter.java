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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;

public class LanguageSettingsPresenter extends BasePresenter<Void> {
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
     * Multi-select list of languages the user can understand. This set drives the
     * Home recommendation language pre-filter directly (PreferredLanguagesData),
     * independent of the single-select UI/display language above. Keeping them
     * separate means the display language never silently decides what is recommended
     * (e.g. a Korean IP no longer overrides the user's chosen understanding set).
     */
    private void appendPreferredLanguagesCategory(AppDialogPresenter settingsPresenter) {
        final PreferredLanguagesData data = PreferredLanguagesData.instance(getContext());

        // Curated list of common languages; codes are normalized to ISO 639-1 by the data class.
        String[][] langs = {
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

        List<OptionItem> options = new ArrayList<>();
        for (final String[] lang : langs) {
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
