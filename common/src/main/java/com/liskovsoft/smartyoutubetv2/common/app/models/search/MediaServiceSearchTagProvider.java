package com.liskovsoft.smartyoutubetv2.common.app.models.search;

import android.text.TextUtils;

import com.liskovsoft.mediaserviceinterfaces.ContentService;
import com.liskovsoft.mediaserviceinterfaces.ServiceManager;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.models.search.vineyard.Tag;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.misc.recommend.LocalSearchHistory;
import com.liskovsoft.smartyoutubetv2.common.prefs.SearchData;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.util.List;

import io.reactivex.disposables.Disposable;

public class MediaServiceSearchTagProvider implements SearchTagsProvider {
    private static final String TAG = MediaServiceSearchTagProvider.class.getSimpleName();
    private final ContentService mContentService;
    private final boolean mIgnoreEmptyQuery;
    private final SearchData mSearchData;
    private Disposable mTagsAction;

    public MediaServiceSearchTagProvider(boolean ignoreEmptyQuery) {
        this(ignoreEmptyQuery, null);
    }

    public MediaServiceSearchTagProvider(boolean ignoreEmptyQuery, SearchData searchData) {
        mIgnoreEmptyQuery = ignoreEmptyQuery;
        mSearchData = searchData;
        ServiceManager service = YouTubeServiceManager.instance();
        mContentService = service.getContentService();
    }

    @Override
    public void search(String query, ResultsCallback callback) {
        RxHelper.disposeActions(mTagsAction);

        if (mIgnoreEmptyQuery && TextUtils.isEmpty(query)) {
            callback.onResults(null);
            return;
        }

        // Freshtube v34.25: on empty query, merge device-local history with server
        // suggestions so the history row is never blank when the server returns empty.
        final List<String> localHistory = TextUtils.isEmpty(query) && mSearchData != null
                ? mSearchData.getLocalSearchHistory() : null;

        mTagsAction = mContentService.getSearchTagsObserve(query)
                .subscribe(
                        tags -> callback.onResults(Tag.from(
                                localHistory == null ? tags : LocalSearchHistory.merge(localHistory, tags))),
                        error -> {
                            Log.e(TAG, "Result is empty. Just ignore it. Error msg: %s", error.getMessage());
                            if (localHistory != null && !localHistory.isEmpty()) {
                                callback.onResults(Tag.from(localHistory));
                            }
                        }
                );
    }
}
