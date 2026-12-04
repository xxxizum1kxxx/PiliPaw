package com.gpo.pilipala.feature.live

import com.gpo.pilipala.core.net.BiliJson
import com.gpo.pilipala.core.net.asObj
import com.gpo.pilipala.feature.player.isPlayerGestureEdge
import com.gpo.pilipala.feature.player.isVolumeSide
import com.gpo.pilipala.feature.player.stepDraggedLevel
import org.junit.Assert.*
import org.junit.Test

class LiveMessagesTest {

    @Test
    fun danmuParsesStickerAsJsonObjectAndString() {
        val rawObj = """
            {
              "cmd": "DANMU_MSG",
              "info": [
                [0, 1, 25, 16777215, 1700000000, 0, 0, "", 0, 0, 0, "", 1,
                  {"url": "https://i0.hdslb.com/bfs/live/sticker1.png", "width": 162, "height": 162},
                  "", {"user": {"base": {"name": "Alice"}}}
                ],
                "[妙啊]",
                [1001, "Alice"]
              ]
            }
        """.trimIndent()
        val chatObj = LiveMessages.danmu(BiliJson.parseToJsonElement(rawObj).asObj!!, 1L)!!
        assertEquals(LiveEmote("https://i0.hdslb.com/bfs/live/sticker1.png", 162, 162), chatObj.sticker)
        assertEquals("[妙啊]", chatObj.text)

        val rawStr = """
            {
              "cmd": "DANMU_MSG",
              "info": [
                [0, 5, 25, 16777215, 1700000001, 0, 0, "", 0, 0, 0, "", 1,
                  "{\"url\":\"https://i0.hdslb.com/bfs/live/hotword.png\",\"width\":162,\"height\":65}",
                  "", {"user": {"base": {"name": "Bob"}}}
                ],
                "[热词]",
                [1002, "Bob"]
              ]
            }
        """.trimIndent()
        val chatStr = LiveMessages.danmu(BiliJson.parseToJsonElement(rawStr).asObj!!, 2L)!!
        assertEquals(LiveEmote("https://i0.hdslb.com/bfs/live/hotword.png", 162, 65), chatStr.sticker)
        assertEquals(5, chatStr.mode)
    }

    @Test
    fun danmuParsesInlineEmotsFromExtra() {
        val raw = """
            {
              "cmd": "DANMU_MSG",
              "info": [
                [0, 1, 25, 16777215, 1700000002, 0, 0, "", 0, 0, 0, "", 0, "{}", "",
                  {
                    "user": {"base": {"name": "Carol"}},
                    "extra": "{\"emots\":{\"[doge]\":{\"url\":\"https://i0.hdslb.com/bfs/emote/doge.png\",\"width\":64,\"height\":64}}}"
                  }
                ],
                "哈哈[doge]666",
                [1003, "Carol"]
              ]
            }
        """.trimIndent()
        val chat = LiveMessages.danmu(BiliJson.parseToJsonElement(raw).asObj!!, 3L)!!
        assertNull(chat.sticker)
        assertEquals(
            LiveEmote("https://i0.hdslb.com/bfs/emote/doge.png", 64, 64),
            chat.emots["[doge]"],
        )
    }

    @Test
    fun historyParsesEmoticonAndEmots() {
        val valid = """
            {
              "uid": 10,
              "nickname": "Dave",
              "text": "[大笑]好耶[doge]",
              "emoticon": {"url": "https://i0.hdslb.com/bfs/live/big.png", "width": 120, "height": 120},
              "emots": {"[doge]": {"url": "https://i0.hdslb.com/bfs/emote/doge.png", "width": 48, "height": 48}}
            }
        """.trimIndent()
        val chat = LiveMessages.history(BiliJson.parseToJsonElement(valid).asObj!!, "h1")!!
        assertEquals(LiveEmote("https://i0.hdslb.com/bfs/live/big.png", 120, 120), chat.sticker)
        assertEquals(LiveEmote("https://i0.hdslb.com/bfs/emote/doge.png", 48, 48), chat.emots["[doge]"])

        val emptyUrl = """
            {
              "uid": 11,
              "nickname": "Eve",
              "text": "纯文本",
              "emoticon": {"url": "", "width": 0, "height": 0}
            }
        """.trimIndent()
        val plain = LiveMessages.history(BiliJson.parseToJsonElement(emptyUrl).asObj!!, "h2")!!
        assertNull(plain.sticker)
    }

    @Test
    fun segmentsSplitsMixedLongAndUnknownEmotes() {
        val doge = LiveEmote("https://example.com/doge.png", 64, 64)
        val upower = LiveEmote("https://example.com/upower.png", 120, 120)
        val emots = mapOf("[doge]" to doge)
        val roomEmotes = mapOf("[UPOWER_1234567890_吃瓜]" to upower)

        val segs = LiveMessages.segments(
            text = "前[doge][UPOWER_1234567890_吃瓜][未知表情]后",
            emots = emots,
            room = roomEmotes,
        )
        assertEquals(
            listOf(
                "前" to null,
                "[doge]" to doge,
                "[UPOWER_1234567890_吃瓜]" to upower,
                "[未知表情]后" to null,
            ),
            segs,
        )
    }

    @Test
    fun stickerSizePreservesAspectAndComputesLaneSpan() {
        val lineH = 40f
        // Square 1:1 sticker -> 1.75x lineH tall, spans 2 lanes.
        val (sqW, sqH) = fitStickerSize(ratio = 1f, lineH = lineH, maxLanes = 6)
        assertEquals(70f, sqW, 0.01f)
        assertEquals(70f, sqH, 0.01f)
        assertEquals(2, stickerLaneSpan(sqH, lineH, maxLanes = 6))

        // Wide hotword sticker 162x65 -> constrained by maxW = 2.45 * 40 = 98, height ~ 39.32, spans 1 lane.
        val (wideW, wideH) = fitStickerSize(ratio = 162f / 65f, lineH = lineH, maxLanes = 6)
        assertEquals(98f, wideW, 0.01f)
        assertEquals(98f / (162f / 65f), wideH, 0.05f)
        assertEquals(1, stickerLaneSpan(wideH, lineH, maxLanes = 6))

        // Tiny 1-lane area clamps height to 1 line and span to 1.
        val (clampedW, clampedH) = fitStickerSize(ratio = 1f, lineH = lineH, maxLanes = 1)
        assertEquals(40f, clampedH, 0.01f)
        assertEquals(40f, clampedW, 0.01f)
        assertEquals(1, stickerLaneSpan(clampedH, lineH, maxLanes = 1))
    }

    @Test
    fun gestureEdgeSideAndLevelClamp() {
        // Inline ignores edges.
        assertFalse(isPlayerGestureEdge(5f, 5f, 1000, 600, barEdgePx = 40f, sideEdgePx = 24f, fullscreen = false, turned = false))
        // Unturned fullscreen guards top/bottom bar edges and left/right back edges.
        assertTrue(isPlayerGestureEdge(500f, 20f, 1000, 600, barEdgePx = 40f, sideEdgePx = 24f, fullscreen = true, turned = false))
        assertTrue(isPlayerGestureEdge(500f, 580f, 1000, 600, barEdgePx = 40f, sideEdgePx = 24f, fullscreen = true, turned = false))
        assertTrue(isPlayerGestureEdge(10f, 300f, 1000, 600, barEdgePx = 40f, sideEdgePx = 24f, fullscreen = true, turned = false))
        assertFalse(isPlayerGestureEdge(50f, 300f, 1000, 600, barEdgePx = 40f, sideEdgePx = 24f, fullscreen = true, turned = false))
        // Turned fullscreen guards physical bar edges (local left and right) and physical side edges (local top and bottom).
        assertTrue(isPlayerGestureEdge(20f, 300f, 1000, 600, barEdgePx = 40f, sideEdgePx = 24f, fullscreen = true, turned = true))
        assertTrue(isPlayerGestureEdge(980f, 300f, 1000, 600, barEdgePx = 40f, sideEdgePx = 24f, fullscreen = true, turned = true))
        assertTrue(isPlayerGestureEdge(500f, 10f, 1000, 600, barEdgePx = 40f, sideEdgePx = 24f, fullscreen = true, turned = true))
        assertFalse(isPlayerGestureEdge(500f, 40f, 1000, 600, barEdgePx = 40f, sideEdgePx = 24f, fullscreen = true, turned = true))

        // Left half = brightness, right half = volume.
        assertFalse(isVolumeSide(250f, 1000))
        assertFalse(isVolumeSide(500f, 1000))
        assertTrue(isVolumeSide(501f, 1000))

        // Drag up (negative dy) increases level; drag down decreases and clamps 0..1.
        assertEquals(0.7f, stepDraggedLevel(0.5f, 0f, dragY = -200f, spanPx = 1000f).level, 0.001f)
        assertEquals(0f, stepDraggedLevel(0.1f, 0f, dragY = 500f, spanPx = 1000f).level, 0.001f)
        assertEquals(1f, stepDraggedLevel(0.9f, 0f, dragY = -500f, spanPx = 1000f).level, 0.001f)
    }
}
