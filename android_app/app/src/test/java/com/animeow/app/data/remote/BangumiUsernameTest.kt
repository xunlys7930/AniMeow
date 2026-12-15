package com.animeow.app.data.remote

import org.junit.Assert.assertEquals
import org.junit.Test

class BangumiUsernameTest {
    @Test fun stripsTheMentionPrefixThatBangumiWouldTreatAsPartOfTheName() {
        // 示例：@123456789 被编码成 %40123456789，Bangumi 侧必然 404。
        assertEquals("123456789", normalizeBangumiUsername("@123456789"))
        assertEquals("123456789", normalizeBangumiUsername("  @123456789  "))
    }

    @Test fun acceptsAProfileLinkAndKeepsOnlyTheName() {
        assertEquals("123456789", normalizeBangumiUsername("https://bgm.tv/user/123456789"))
        assertEquals("sample_user", normalizeBangumiUsername("http://bangumi.tv/user/sample_user"))
        assertEquals("sample_user", normalizeBangumiUsername("bgm.tv/user/sample_user"))
        assertEquals("123456789", normalizeBangumiUsername("https://bgm.tv/user/123456789/collections"))
        assertEquals("sample_user", normalizeBangumiUsername("https://www.bgm.tv/user/sample_user?tab=anime"))
    }

    @Test fun keepsPlainNamesAndUidsUntouched() {
        assertEquals("123456789", normalizeBangumiUsername("123456789"))
        assertEquals("sample_user", normalizeBangumiUsername("sample_user"))
        assertEquals("some-user_01", normalizeBangumiUsername("some-user_01"))
    }

    @Test fun dropsTrailingPathCopiedAlongWithTheName() {
        assertEquals("123456789", normalizeBangumiUsername("123456789/collections"))
        assertEquals("123456789", normalizeBangumiUsername("123456789?subject_type=2"))
    }

    @Test fun reportsEmptyInputAsEmptySoCallersCanAskAgain() {
        assertEquals("", normalizeBangumiUsername(""))
        assertEquals("", normalizeBangumiUsername("   "))
        assertEquals("", normalizeBangumiUsername("@"))
    }
}
