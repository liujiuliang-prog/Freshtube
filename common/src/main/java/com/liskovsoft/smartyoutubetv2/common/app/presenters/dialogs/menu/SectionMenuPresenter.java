package com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu;

import android.content.Context;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.BrowseSection;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.VideoMenuPresenter.MenuAction;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.VideoMenuPresenter.VideoMenuCallback;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.providers.ContextMenuManager;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.providers.ContextMenuProvider;
import com.liskovsoft.smartyoutubetv2.common.app.views.SplashView;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.CloudConflictResolver;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.CloudFeedbackClient;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.FeedbackIntentParser;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.SubtypeRule;
import com.liskovsoft.smartyoutubetv2.common.prefs.CloudUserIdentity;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.common.prefs.SubtypePreferenceData;
import com.liskovsoft.smartyoutubetv2.common.utils.SimpleEditDialog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import io.reactivex.Observable;

public class SectionMenuPresenter extends BaseMenuPresenter {
    private static final String TAG = SectionMenuPresenter.class.getSimpleName();
    private final AppDialogPresenter mDialogPresenter;
    private Video mVideo;
    private BrowseSection mSection;
    private boolean mIsReturnToBackgroundVideoEnabled;
    private boolean mIsMarkAllChannelsWatchedEnabled;
    private boolean mIsRefreshEnabled;
    private boolean mIsMoveSectionEnabled;
    private boolean mIsRenameSectionEnabled;
    private static boolean sCloudRulesFetched;
    private final Map<Long, MenuAction> mMenuMapping = new HashMap<>();

    private SectionMenuPresenter(Context context) {
        super(context);
        mDialogPresenter = AppDialogPresenter.instance(context);

        initMenuMapping();
    }

    public static SectionMenuPresenter instance(Context context) {
        return new SectionMenuPresenter(context);
    }

    @Override
    protected @Nullable Video getVideo() {
        return mVideo;
    }

    @Override
    protected BrowseSection getSection() {
        return mSection;
    }

    @Override
    protected AppDialogPresenter getDialogPresenter() {
        return mDialogPresenter;
    }

    @Override
    protected VideoMenuCallback getCallback() {
        return null;
    }

    public void showMenu(BrowseSection section) {
        if (section == null) {
            return;
        }

        disposeActions();

        mSection = section;
        mVideo = section.getData() instanceof Video ? (Video) section.getData() : null;

        MediaServiceManager.instance().authCheck(this::obtainPlaylistsAndShowDialogSigned, this::prepareAndShowDialogUnsigned);
    }

    private void obtainPlaylistsAndShowDialogSigned() {
        prepareAndShowDialogSigned();
    }

    private void prepareAndShowDialogSigned() {
        if (getContext() == null) {
            return;
        }

        appendReturnToBackgroundVideoButton();
        appendRefreshButton();
        appendFeedbackButton();
        appendUnpinVideoFromSidebarButton();
        appendUnpinSectionFromSidebarButton();
        appendMarkAllChannelsWatchedButton();
        appendAccountSelectionButton();
        appendMoveSectionButton();
        appendRenameSectionButton();
        appendCreatePlaylistButton();
        appendToggleHistoryButton();
        appendClearHistoryButton();
        appendUpdateCheckButton();

        for (Long menuItem : MainUIData.instance(getContext()).getMenuItemsOrdered()) {
            MenuAction menuAction = mMenuMapping.get(menuItem);
            if (menuAction != null) {
                menuAction.run();
            }
        }

        if (!mDialogPresenter.isEmpty()) {
            String title = mSection != null ? mSection.getTitle() : null;
            mDialogPresenter.showDialog(title, this::disposeActions);
        }
    }

    private void prepareAndShowDialogUnsigned() {
        if (getContext() == null) {
            return;
        }

        appendReturnToBackgroundVideoButton();
        appendRefreshButton();
        appendFeedbackButton();
        appendUnpinVideoFromSidebarButton();
        appendUnpinSectionFromSidebarButton();
        appendAccountSelectionButton();
        appendMoveSectionButton();
        appendRenameSectionButton();
        appendClearHistoryButton();

        for (Long menuItem : MainUIData.instance(getContext()).getMenuItemsOrdered()) {
            MenuAction menuAction = mMenuMapping.get(menuItem);
            if (menuAction != null && !menuAction.isAuth()) {
                menuAction.run();
            }
        }

        if (!mDialogPresenter.isEmpty()) {
            String title = mSection != null ? mSection.getTitle() : null;
            mDialogPresenter.showDialog(title, this::disposeActions);
        }
    }

    private void appendRefreshButton() {
        if (!mIsRefreshEnabled) {
            return;
        }

        if (mSection == null || mSection.getId() == MediaGroup.TYPE_SETTINGS) {
            return;
        }

        mDialogPresenter.appendSingleButton(
                UiOptionItem.from(getContext().getString(R.string.refresh_section), optionItem -> {
                    if (BrowsePresenter.instance(getContext()).getView() != null) {
                        BrowsePresenter.instance(getContext()).getView().focusOnContent();
                        BrowsePresenter.instance(getContext()).refresh();
                    }
                    mDialogPresenter.closeDialog();
                }));
    }

    /**
     * Freshtube: natural-language feedback entry on the Home section. The user
     * types a sentence ("别推高尔夫集锦，多看足球教学"); the on-device parser turns
     * it into scope x subtype rules, shows an explicit preview with match boundaries,
     * and writes only the complete rules the user keeps.
     */
    private void appendFeedbackButton() {
        if (mSection == null || mSection.getId() != MediaGroup.TYPE_HOME) {
            return;
        }
        maybeFetchCloudRules();
        mDialogPresenter.appendSingleButton(
                UiOptionItem.from(getContext().getString(R.string.feedback_natural),
                        optionItem -> {
                            mDialogPresenter.closeDialog();
                            showFeedbackInputDialog();
                        }));
        mDialogPresenter.appendSingleButton(
                UiOptionItem.from(getContext().getString(R.string.feedback_cloud_config),
                        optionItem -> {
                            mDialogPresenter.closeDialog();
                            showCloudConfigDialog();
                        }));
    }

    /** Config entry: Worker URL -> sync code -> API key (each optional/serialized). */
    private void showCloudConfigDialog() {
        CloudUserIdentity identity = CloudUserIdentity.instance(getContext());
        SimpleEditDialog.showWithDesc(
                getContext(),
                getContext().getString(R.string.feedback_cloud_config),
                getContext().getString(R.string.feedback_cloud_config_desc),
                getContext().getString(R.string.feedback_cloud_config_hint),
                identity.getCloudUrl(),
                url -> {
                    identity.setCloudUrl(url == null ? "" : url.trim());
                    sCloudRulesFetched = false; // re-fetch with new config
                    showSyncCodeDialog(identity);
                    return true;
                });
    }

    private void showSyncCodeDialog(CloudUserIdentity identity) {
        SimpleEditDialog.showWithDesc(
                getContext(),
                getContext().getString(R.string.feedback_cloud_sync_title),
                getContext().getString(R.string.feedback_cloud_sync_desc),
                getContext().getString(R.string.feedback_cloud_sync_hint),
                identity.getSyncCode() == null ? "" : identity.getSyncCode(),
                code -> {
                    identity.setSyncCode(code == null ? "" : code.trim());
                    showApiKeyDialog(identity);
                    return true;
                });
    }

    private void showApiKeyDialog(CloudUserIdentity identity) {
        SimpleEditDialog.showWithDesc(
                getContext(),
                getContext().getString(R.string.feedback_cloud_apikey_title),
                getContext().getString(R.string.feedback_cloud_apikey_desc),
                getContext().getString(R.string.feedback_cloud_apikey_hint),
                identity.getApiKey() == null ? "" : identity.getApiKey(),
                key -> {
                    identity.setApiKey(key == null ? "" : key.trim());
                    sCloudRulesFetched = false; // re-fetch with new credentials
                    MessageHelpers.showMessage(getContext(), R.string.feedback_cloud_config_saved);
                    return true;
                });
    }

    /** Pull this user's accumulated rules from KV once per process, then merge locally. */
    private void maybeFetchCloudRules() {
        if (sCloudRulesFetched) {
            return;
        }
        CloudUserIdentity identity = CloudUserIdentity.instance(getContext());
        if (!identity.isConfigured()) {
            return;
        }
        sCloudRulesFetched = true;
        Observable.fromCallable(() -> new CloudFeedbackClient(identity).fetchRules())
                .subscribeOn(io.reactivex.schedulers.Schedulers.io())
                .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                .subscribe(rules -> {
                    if (rules == null || rules.isEmpty()) {
                        return;
                    }
                    SubtypePreferenceData data = SubtypePreferenceData.instance(getContext());
                    for (CloudConflictResolver.Rule r : rules) {
                        data.add(r.scope, r.subtype, r.mode);
                    }
                    BrowsePresenter.instance(getContext()).refresh();
                }, error -> sCloudRulesFetched = false);
    }

    /** Step 1: free-text input. */
    private void showFeedbackInputDialog() {
        SimpleEditDialog.showWithDesc(
                getContext(),
                getContext().getString(R.string.feedback_natural),
                getContext().getString(R.string.feedback_natural_desc),
                getContext().getString(R.string.feedback_natural_hint),
                "",
                newValue -> {
                    String text = newValue != null ? newValue.trim() : "";
                    if (text.isEmpty()) {
                        return true;
                    }
                    processFeedbackText(text);
                    return true;
                });
    }

    /**
     * Cloud-first: when the user configured a Worker URL, send the sentence,
     * parse it there with conflict resolution, and fall back to the on-device
     * parser on any failure. Both paths end in an explicit preview.
     */
    private void processFeedbackText(String text) {
        CloudUserIdentity identity = CloudUserIdentity.instance(getContext());
        if (!identity.isConfigured()) {
            processLocalFeedback(text);
            return;
        }
        final List<FeedbackIntentParser.Intent> localIntents = FeedbackIntentParser.parse(text);
        final List<CloudConflictResolver.Intent> cloudIntents = toCloudIntents(localIntents);
        final String locale = currentLocale();
        Observable.fromCallable(() -> new CloudFeedbackClient(identity)
                .feedback(text, cloudIntents, locale))
                .subscribeOn(io.reactivex.schedulers.Schedulers.io())
                .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                .subscribe(result -> {
                    if (result != null && result.rules != null && !result.rules.isEmpty()) {
                        showCloudFeedbackPreview(result);
                    } else {
                        processLocalFeedback(text); // cloud failed / no rules -> offline fallback
                    }
                }, error -> processLocalFeedback(text));
    }

    /** Original on-device path (unchanged behavior). */
    private void processLocalFeedback(String text) {
        List<FeedbackIntentParser.Intent> intents = FeedbackIntentParser.parse(text);
        if (intents.isEmpty()) {
            MessageHelpers.showMessage(getContext(), R.string.feedback_natural_no_match);
            return;
        }
        showFeedbackPreviewDialog(intents);
    }

    private static List<CloudConflictResolver.Intent> toCloudIntents(List<FeedbackIntentParser.Intent> intents) {
        List<CloudConflictResolver.Intent> out = new ArrayList<>();
        for (FeedbackIntentParser.Intent i : intents) {
            out.add(new CloudConflictResolver.Intent(
                    i.scope, i.subtype, i.mode, i.complete ? 0.95 : 0.6, i.phrase, false));
        }
        return out;
    }

    private String currentLocale() {
        String lang = getContext().getResources().getConfiguration().locale.getLanguage();
        return lang == null ? "en" : lang.toLowerCase(Locale.ROOT);
    }

    /**
     * Preview for cloud result. Writes every returned rule immediately ("say it
     * and it works"), lets the user uncheck to remove, and surfaces any conflict
     * notes / pending items verbatim so non-perfect logic stays transparent.
     */
    private void showCloudFeedbackPreview(CloudFeedbackClient.FeedbackResult result) {
        final SubtypePreferenceData data = SubtypePreferenceData.instance(getContext());
        List<OptionItem> options = new ArrayList<>();

        for (CloudConflictResolver.Rule rule : result.rules) {
            final String scope = rule.scope;
            final String subtype = rule.subtype;
            final int mode = rule.mode;
            data.add(scope, subtype, mode);

            String modeName = getContext().getString(mode == CloudConflictResolver.MODE_BLOCK
                    ? R.string.feedback_natural_block : R.string.feedback_natural_boost);
            String title = getContext().getString(R.string.feedback_natural_item, modeName, scope, subtype);
            String baseDesc = getContext().getString(R.string.feedback_natural_item_desc, scope, subtype);
            String sourceTag = getContext().getString(R.string.feedback_cloud_source,
                    "ai".equals(result.source)
                            ? getContext().getString(R.string.feedback_cloud_source_ai)
                            : getContext().getString(R.string.feedback_cloud_source_local));
            String desc = baseDesc + "\n" + sourceTag;

            options.add(UiOptionItem.from(title, desc,
                    option -> {
                        if (option.isSelected()) {
                            data.add(scope, subtype, mode);
                        } else {
                            data.remove(scope, subtype, mode);
                        }
                    },
                    data.contains(scope, subtype, mode)));
        }

        // Surface conflict / pending notes as a compact summary appended to the
        // title. Avoid flooding the checkbox list with non-actionable info rows.
        StringBuilder notes = new StringBuilder();
        if (result.conflicts != null && !result.conflicts.isEmpty()) {
            notes.append(getContext().getString(R.string.feedback_cloud_conflict_count,
                    result.conflicts.size())).append(" ");
            notes.append(result.conflicts.get(0).desc);
            if (result.conflicts.size() > 1) {
                notes.append(" …");
            }
        }
        if (result.pendingReasons != null && !result.pendingReasons.isEmpty()) {
            notes.append(" ").append(getContext().getString(
                    R.string.feedback_cloud_pending_count, result.pendingReasons.size()));
        }
        String title = getContext().getString(R.string.feedback_natural_preview_title)
                + (notes.length() > 0 ? "\n" + notes : "");

        mDialogPresenter.appendCheckedCategory(
                getContext().getString(R.string.feedback_natural_preview), options);
        mDialogPresenter.showDialog(title,
                () -> BrowsePresenter.instance(getContext()).refresh());
    }

    /**
     * Step 2: explicit preview. Each recognized rule is shown as a checked option
     * with its scope, sub-type, mode and the exact AND match boundary. Only complete
     * rules (scope + sub-type) can be applied; partial ones are reported and skipped.
     */
    private void showFeedbackPreviewDialog(List<FeedbackIntentParser.Intent> intents) {
        final SubtypePreferenceData data = SubtypePreferenceData.instance(getContext());
        List<OptionItem> options = new ArrayList<>();
        int applied = 0;

        for (FeedbackIntentParser.Intent intent : intents) {
            if (!intent.complete) {
                continue; // a rule with no sub-type can never match; don't write it
            }
            final String scope = intent.scope;
            final String subtype = intent.subtype;
            final int mode = intent.mode;

            // Apply immediately so "say it and it works" holds even if the user
            // just closes the preview. Unchecking a rule below removes it.
            data.add(scope, subtype, mode);

            String modeName = getContext().getString(intent.isBlock()
                    ? R.string.feedback_natural_block : R.string.feedback_natural_boost);
            String title = getContext().getString(R.string.feedback_natural_item, modeName, scope, subtype);
            // Spell out the exact match boundary: AND over title/channel.
            String desc = getContext().getString(R.string.feedback_natural_item_desc, scope, subtype);

            options.add(UiOptionItem.from(title, desc,
                    option -> {
                        if (option.isSelected()) {
                            data.add(scope, subtype, mode);
                        } else {
                            data.remove(scope, subtype, mode);
                        }
                    },
                    data.contains(scope, subtype, mode))); // reflects applied state
            applied++;
        }

        if (applied == 0) {
            MessageHelpers.showMessage(getContext(), R.string.feedback_natural_no_rule);
            return;
        }

        mDialogPresenter.appendCheckedCategory(
                getContext().getString(R.string.feedback_natural_preview), options);
        mDialogPresenter.showDialog(
                getContext().getString(R.string.feedback_natural_preview_title),
                () -> BrowsePresenter.instance(getContext()).refresh());
    }

    private void appendMoveSectionButton() {
        if (!mIsMoveSectionEnabled) {
            return;
        }

        if (mSection == null) {
            return;
        }

        mDialogPresenter.appendSingleButton(
                UiOptionItem.from(getContext().getString(R.string.move_section_up), optionItem -> {
                    //mDialogPresenter.closeDialog();
                    BrowsePresenter.instance(getContext()).moveSectionUp(mSection);
                }));

        mDialogPresenter.appendSingleButton(
                UiOptionItem.from(getContext().getString(R.string.move_section_down), optionItem -> {
                    //mDialogPresenter.closeDialog();
                    BrowsePresenter.instance(getContext()).moveSectionDown(mSection);
                }));
    }

    private void appendRenameSectionButton() {
        if (!mIsRenameSectionEnabled) {
            return;
        }

        if (mSection == null || mSection.isDefault() || getVideo() == null ||
                (!getVideo().hasPlaylist() && !getVideo().hasReloadPageKey() && !getVideo().hasChannel())) {
            return;
        }

        mDialogPresenter.appendSingleButton(
                UiOptionItem.from(getContext().getString(R.string.rename_section), optionItem -> {
                    mDialogPresenter.closeDialog();
                    SimpleEditDialog.show(
                            getContext(),
                            getContext().getString(R.string.rename_section),
                            mSection.getTitle(),
                            newValue -> {
                                mSection.setTitle(newValue);
                                BrowsePresenter.instance(getContext()).renameSection(mSection);
                                return true;
                            });
                }));
    }

    private void appendReturnToBackgroundVideoButton() {
        if (!mIsReturnToBackgroundVideoEnabled || !PlaybackPresenter.instance(getContext()).isRunningInBackground()) {
            return;
        }

        mDialogPresenter.appendSingleButton(
                UiOptionItem.from(getContext().getString(R.string.return_to_background_video),
                        // Assume that the Playback view already blocked and remembered.
                        optionItem -> getViewManager().startView(SplashView.class)
                )
        );
    }

    private void appendMarkAllChannelsWatchedButton() {
        if (!mIsMarkAllChannelsWatchedEnabled) {
            return;
        }

        if (mSection == null || mSection.getId() != MediaGroup.TYPE_CHANNEL_UPLOADS) {
            return;
        }

        mDialogPresenter.appendSingleButton(
                UiOptionItem.from(getContext().getString(R.string.mark_all_channels_watched), optionItem -> {
                    mDialogPresenter.closeDialog();

                    MediaServiceManager serviceManager = MediaServiceManager.instance();

                    MessageHelpers.showMessage(getContext(), R.string.wait_data_loading);

                    serviceManager.loadSubscribedChannels(group -> {
                        Iterator<MediaItem> iterator = group.getMediaItems().iterator();

                        processNextChannel(serviceManager, iterator);
                    });
                }));
    }

    private void processNextChannel(MediaServiceManager serviceManager, Iterator<MediaItem> iterator) {
        if (iterator.hasNext()) {
            MediaItem next = iterator.next();

            if (!next.hasNewContent()) {
                processNextChannel(serviceManager, iterator);
                return;
            }

            MessageHelpers.showMessage(getContext(), next.getTitle());
            serviceManager.loadChannelUploads(next, (groupTmp) -> processNextChannel(serviceManager, iterator));
        } else {
            MessageHelpers.showMessage(getContext(), R.string.msg_done);
        }
    }

    private void disposeActions() {
        //RxUtils.disposeActions(mPlaylistAction);
    }

    @Override
    protected void updateEnabledMenuItems() {
        super.updateEnabledMenuItems();

        mIsReturnToBackgroundVideoEnabled = true;
        mIsRefreshEnabled = true;
        mIsMarkAllChannelsWatchedEnabled = true;
        mIsMoveSectionEnabled = true;
        mIsRenameSectionEnabled = true;

        MainUIData mainUIData = MainUIData.instance(getContext());

        mIsMoveSectionEnabled = mainUIData.isMenuItemEnabled(MainUIData.MENU_ITEM_MOVE_SECTION_UP);
        mIsMoveSectionEnabled = mainUIData.isMenuItemEnabled(MainUIData.MENU_ITEM_MOVE_SECTION_DOWN);
        mIsRenameSectionEnabled = mainUIData.isMenuItemEnabled(MainUIData.MENU_ITEM_RENAME_SECTION);
    }

    private void initMenuMapping() {
        mMenuMapping.clear();

        for (ContextMenuProvider provider : new ContextMenuManager(getContext()).getProviders()) {
            if (provider.getMenuType() != ContextMenuProvider.MENU_TYPE_SECTION) {
                continue;
            }
            mMenuMapping.put(provider.getId(), new MenuAction(() -> appendContextMenuItem(provider), false));
        }
    }

    private void appendContextMenuItem(ContextMenuProvider provider) {
        MainUIData mainUIData = MainUIData.instance(getContext());
        if (mainUIData.isMenuItemEnabled(provider.getId()) && provider.isEnabled(getVideo())) {
            mDialogPresenter.appendSingleButton(
                    UiOptionItem.from(getContext().getString(provider.getTitleResId()), optionItem -> provider.onClicked(getVideo(), getCallback()))
            );
        }
    }
}
