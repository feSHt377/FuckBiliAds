package com.fuck.bili.ads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BiliUpdateSniperTest {

    @Test
    public void usesVersionNameForExportedApk() {
        assertEquals("bilibili-9.24.0.apk",
                BiliUpdateSniper.apkDisplayName("9.24.0", "9240300.apk"));
    }

    @Test
    public void fallsBackToOriginalFileNameWhenVersionMissing() {
        assertEquals("bilibili-9240300.apk",
                BiliUpdateSniper.apkDisplayName(null, "9240300.apk"));
        assertEquals("bilibili-9240300.apk",
                BiliUpdateSniper.apkDisplayName("", "9240300.apk"));
    }

    @Test
    public void stripsApkAndSanitizesUnsafeCharacters() {
        assertEquals("bilibili-9.25.0_beta.apk",
                BiliUpdateSniper.apkDisplayName("9.25.0 beta.apk", "ignored.apk"));
    }

    @Test
    public void handlesEmptyNames() {
        assertEquals("bilibili-update.apk",
                BiliUpdateSniper.apkDisplayName(null, null));
    }

    @Test
    public void patchModeNoticeShowsOnlyOnceEver() {
        assertTrue(BiliUpdateSniper.shouldShowPatchNotice(0L));
        assertFalse(BiliUpdateSniper.shouldShowPatchNotice(1L));
        // A version code recorded by an older module version counts as shown.
        assertFalse(BiliUpdateSniper.shouldShowPatchNotice(10405L));
        assertFalse(BiliUpdateSniper.shouldShowPatchNotice(10501L));
        assertFalse(BiliUpdateSniper.shouldShowPatchNotice(10600L));
    }

    @Test
    public void lspatchFrameworkNameIsDistinguishedFromLsposed() {
        assertTrue(BiliUpdateSniper.frameworkIsLspatch("LSPatch"));
        assertTrue(BiliUpdateSniper.frameworkIsLspatch("lspatch 1.2"));
        assertFalse(BiliUpdateSniper.frameworkIsLspatch("LSPosed"));
        assertFalse(BiliUpdateSniper.frameworkIsLspatch(null));
    }
}
