package com.animeow.app.data.reader

import android.app.Application
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class MojimoonClientTest {
    @Test
    fun searchUsesPublishedCatalogAndFindsAliasAuthorAndNumber() = runBlocking {
        val items = JSONArray()
        repeat(22) { index ->
            items.put(JSONObject().put("n", (1050 + index).toString()).put("t", "测试轻小说 $index")
                .put("a", "旧译名 $index").put("au", "测试作者"))
        }
        items.put(JSONObject().put("t", "没有编号的旧条目"))
        var loads = 0
        val client = MojimoonClient {
            loads++
            """<html><script type="application/json" id='data'>{"items":$items}</script></html>"""
        }

        val (first, more) = client.search("测试作者", 0)
        assertEquals(20, first.size)
        assertTrue(more)
        val (rest, finalMore) = client.search("测试作者", 1)
        assertEquals(listOf("1070", "1071"), rest.map { it.id })
        assertFalse(finalMore)
        assertEquals("mojimoon:1054", client.search("旧译名 1054", 0).first.single().storageId)
        assertTrue(client.detail("1054").files.isEmpty())
        assertEquals(1, loads)
    }

    @Test
    fun releaseMetadataResolvesOnlyPublishedVolumesFromTheExpectedRepository() {
        val raw = JSONObject("""{"n":"1054","t":"测试小说","au":"测试作者","B":[
            {"v":[["第一卷",538],["后日谈",71]]},
            {"d":"orig","t":"book-1054-orig","i":[5],"v":[["第五卷",909]]},
            {"r":"unrelated/repo","v":[["忽略",1]]},
            {"t":"../../bad","v":[["忽略",1]]}
        ]}""")
        val detail = parseMojimoonDetail(raw)
        assertEquals(listOf("第一卷", "后日谈", "第五卷"), detail.files.map { it.title })
        assertEquals(
            listOf(
                "https://github.com/mojimoon/wenku8-epub/releases/download/book-1054/1054-v01.epub",
                "https://github.com/mojimoon/wenku8-epub/releases/download/book-1054/1054-v02.epub",
                "https://github.com/mojimoon/wenku8-epub/releases/download/book-1054-orig/1054-orig-v05.epub",
            ),
            detail.files.map { it.downloadUrl },
        )
        assertTrue(runCatching { parseMojimoonCatalog("<html>目录不可用</html>") }.exceptionOrNull() is IOException)
    }
}
