package com.liskovsoft.smartyoutubetv2.common.misc.recommend;

import com.liskovsoft.googlecommon.service.oauth.AccountIdentity;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Regression tests for the account identity rule.
 *
 * Bug: all channels under one Google account share one refreshToken. If two
 * channels both have a null pageId, a naive equals(null,null)==true made them
 * compare equal. That merged distinct channels, broke account switching and
 * made the app boot back into the first (liujiuliang) channel on restart.
 */
public class AccountIdentityTest {
    private static final String SHARED_TOKEN = "refresh_token_shared_by_all_channels";

    @Test
    public void twoDifferentChannelsWithSharedTokenAndNullPageId_areNotSame() {
        // liujiuliang main channel vs. a fresh brand channel, same token, both no pageId
        boolean same = AccountIdentity.isSameAccount(
                SHARED_TOKEN, null, "Liu Jiu Liang", "liujiuliang@gmail.com", null,
                SHARED_TOKEN, null, "Fresh Channel", "fresh@example.com", null);
        assertFalse("Different channels with shared token and null pageId must NOT be equal", same);
    }

    @Test
    public void twoDifferentChannelsWithSharedTokenAndNullPageIdButSameName_areNotSame() {
        // Even if display name collides, different emails must keep them distinct
        boolean same = AccountIdentity.isSameAccount(
                SHARED_TOKEN, null, "My Channel", "a@gmail.com", null,
                SHARED_TOKEN, null, "My Channel", "b@gmail.com", null);
        assertFalse("Same name but different email must NOT be equal", same);
    }

    @Test
    public void sameBrandChannelWithSameTokenAndPageId_isSame() {
        boolean same = AccountIdentity.isSameAccount(
                SHARED_TOKEN, "PAGE_1", "News", "owner@gmail.com", "News",
                SHARED_TOKEN, "PAGE_1", "News", "owner@gmail.com", "News");
        assertTrue("Same token + same pageId must be equal", same);
    }

    @Test
    public void sameMainChannelRestoredFromDisk_withNullPageId_isSame() {
        // Restore path: same name/email/channel, no pageId -> fallback identity still works
        boolean same = AccountIdentity.isSameAccount(
                SHARED_TOKEN, null, "Liu Jiu Liang", "liujiuliang@gmail.com", "Liu Jiu Liang",
                SHARED_TOKEN, null, "Liu Jiu Liang", "liujiuliang@gmail.com", "Liu Jiu Liang");
        assertTrue("Same name/email/channel with null pageId must still be equal", same);
    }

    @Test
    public void differentTokensDifferentPageIds_areNotSame() {
        boolean same = AccountIdentity.isSameAccount(
                "TOKEN_A", "PAGE_A", "A", "a@gmail.com", "A",
                "TOKEN_B", "PAGE_B", "B", "b@gmail.com", "B");
        assertFalse("Different accounts must NOT be equal", same);
    }

    @Test
    public void brandChannelsWithSharedTokenButDifferentPageIds_areNotSame() {
        // Two brand channels of the same Google account: shared token, distinct pageId
        boolean same = AccountIdentity.isSameAccount(
                SHARED_TOKEN, "PAGE_1", "News", "owner@gmail.com", "News",
                SHARED_TOKEN, "PAGE_2", "Sports", "owner@gmail.com", "Sports");
        assertFalse("Shared token but different pageId (distinct channels) must NOT be equal", same);
    }
}
