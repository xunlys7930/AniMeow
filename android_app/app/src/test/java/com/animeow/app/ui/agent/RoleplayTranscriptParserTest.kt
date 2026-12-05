package com.animeow.app.ui.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class RoleplayTranscriptParserTest {
    @Test
    fun separatesMixedTracksAndLeavesQuotedFirstPersonAlone() {
        assertEquals(
            listOf(
                RoleplayBlock(RoleplayTrack.NARRATION, "轻轻把杯子推过来"),
                RoleplayBlock(RoleplayTrack.DIALOGUE, "我去拿茶"),
                RoleplayBlock(RoleplayTrack.THOUGHT, "今天还能再待一会"),
            ),
            parseRoleplayBlocks("（我轻轻把杯子推过来）「我去拿茶」『今天还能再待一会』"),
        )
    }

    @Test
    fun streamingClosingDelimiterKeepsTheSameBlock() {
        assertEquals(parseRoleplayBlocks("（低头）「还有一句"), parseRoleplayBlocks("（低头）「还有一句」"))
        assertEquals(parseRoleplayBlocks("（叹了口气"), parseRoleplayBlocks("（叹了口气）"))
        assertEquals(parseRoleplayBlocks("『不必解释"), parseRoleplayBlocks("『不必解释』"))
    }

    @Test
    fun supportsLegacyMarkupAndNestedAside() {
        val blocks = parseRoleplayBlocks("*看向窗外*“今晚好冷”（握住茶杯（还有些暖））【内心：留下来吧】")
        assertEquals(listOf(RoleplayTrack.NARRATION, RoleplayTrack.DIALOGUE, RoleplayTrack.NARRATION, RoleplayTrack.THOUGHT), blocks.map { it.track })
        assertEquals("握住茶杯（还有些暖）", blocks[2].text)
        assertEquals("留下来吧", blocks[3].text)
    }

    @Test
    fun preservesMarkdownAndAvoidsBroadNarrationRewriting() {
        val markdown = "`lookup(x)` [资料](https://example.com/work) **加粗**"
        val blocks = parseRoleplayBlocks("$markdown（我的书在桌上）（听见「我回来了」）（我叹了气）")
        assertEquals(markdown, blocks[0].text)
        assertEquals("我的书在桌上", blocks[1].text)
        assertEquals("听见「我回来了」", blocks[2].text)
        assertEquals("叹了气", blocks[3].text)
    }
}
