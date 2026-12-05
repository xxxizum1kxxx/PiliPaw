package com.gpo.pilipala.feature.live

import com.gpo.pilipala.core.net.BiliJson
import com.gpo.pilipala.core.net.asObj
import org.junit.Assert.*
import org.junit.Test

class LiveSuperChatTest {

    @Test
    fun parsesSuperChatItemFromInitAndSocketPayloads() {
        val initJson = """
            {
              "id": 9001,
              "uid": 12345,
              "price": 100,
              "time": 300,
              "start_time": 1700000000,
              "end_time": 1700000300,
              "message": "新曲太好听了！",
              "message_trans": "",
              "user_info": {
                "uname": "星海漫游者",
                "face": "https://i0.hdslb.com/bfs/face/a.jpg",
                "guard_level": 3
              },
              "medal_info": {
                "medal_name": "猫爪",
                "level": 18,
                "guard_level": 3,
                "is_lighted": 1
              }
            }
        """.trimIndent()
        val sc = LiveMessages.superChatItem(BiliJson.parseToJsonElement(initJson).asObj!!, fallbackNowSec = 1700000010)!!
        assertEquals(9001L, sc.id)
        assertEquals(12345L, sc.uid)
        assertEquals(100, sc.price)
        assertEquals("星", sc.initial)
        assertEquals(300, sc.durationSec)
        assertEquals("猫爪", sc.medal?.name)
        assertEquals(18, sc.medal?.level)
        assertEquals(3, sc.medal?.guardLevel)
        assertEquals(200L, sc.remainingSeconds(1700000100))
        assertEquals(200f / 300f, sc.remainingFraction(1700000100), 0.001f)

        val fallbackJson = """
            {
              "id": 9002,
              "uid": 67890,
              "price": "500",
              "message": "加油！",
              "user_info": { "uname": "Alice", "face": "" },
              "medal_info": { "medal_name": "星尘", "medal_level": 22, "guard_level": 2, "is_lighted": 0 }
            }
        """.trimIndent()
        val scFallback = LiveMessages.superChatItem(BiliJson.parseToJsonElement(fallbackJson).asObj!!, fallbackNowSec = 1700000000)!!
        assertEquals(500, scFallback.price)
        assertEquals(1800, scFallback.durationSec)
        assertEquals(1700001800L, scFallback.endTimeSec)
        assertEquals(22, scFallback.medal?.level)
        assertEquals(false, scFallback.medal?.lit)
    }

    @Test
    fun mergesLateJapaneseTranslationAndDropsExpiredImmediately() {
        val pool = mutableListOf<SuperChatItem>()
        val base = LiveMessages.superChatItem(
            BiliJson.parseToJsonElement(
                """
                {
                  "id": 42,
                  "uid": 1001,
                  "price": 50,
                  "time": 120,
                  "start_time": 1000,
                  "end_time": 1120,
                  "message": "こんばんは",
                  "user_info": { "uname": "Kaze", "face": "" }
                }
                """.trimIndent(),
            ).asObj!!,
        )!!
        assertTrue(upsertActiveSuperChat(pool, base, nowSec = 1010))
        assertEquals(1, pool.size)

        val jpnUpdate = LiveMessages.superChatItem(
            BiliJson.parseToJsonElement(
                """
                {
                  "id": 42,
                  "uid": 1001,
                  "price": 50,
                  "time": 120,
                  "start_time": 1000,
                  "end_time": 1120,
                  "message": "こんばんは",
                  "message_jpn": "晚上好",
                  "user_info": { "uname": "Kaze", "face": "" }
                }
                """.trimIndent(),
            ).asObj!!,
        )!!
        assertTrue(upsertActiveSuperChat(pool, jpnUpdate, nowSec = 1015))
        assertEquals(1, pool.size)
        assertEquals("晚上好", pool[0].messageTrans)

        assertFalse(pruneExpiredSuperChats(pool, nowSec = 1119))
        assertEquals(1, pool.size)
        assertTrue(pruneExpiredSuperChats(pool, nowSec = 1120))
        assertTrue(pool.isEmpty())
    }

    @Test
    fun parsesDeleteIdsAndMapsSixPriceTiers() {
        val delJson = """{ "ids": [101, 202, "303", 0] }"""
        assertEquals(listOf(101L, 202L, 303L), LiveMessages.superChatDeleteIds(BiliJson.parseToJsonElement(delJson).asObj!!))

        assertEquals(0, superChatTierIndex(30))
        assertEquals(1, superChatTierIndex(50))
        assertEquals(2, superChatTierIndex(100))
        assertEquals(3, superChatTierIndex(500))
        assertEquals(4, superChatTierIndex(1000))
        assertEquals(5, superChatTierIndex(2000))

        assertEquals(60, defaultSuperChatDurationSec(30))
        assertEquals(120, defaultSuperChatDurationSec(50))
        assertEquals(300, defaultSuperChatDurationSec(100))
        assertEquals(1800, defaultSuperChatDurationSec(500))
        assertEquals(3600, defaultSuperChatDurationSec(1000))
        assertEquals(7200, defaultSuperChatDurationSec(2000))
    }

    @Test
    fun ordersNewestSuperChatFirstRegardlessOfPrice() {
        val pool = mutableListOf<SuperChatItem>()
        val olderExpensive = SuperChatItem(
            id = 1,
            uid = 10,
            name = "A",
            face = "",
            price = 1000,
            message = "older 1000",
            startTimeSec = 1000,
            endTimeSec = 4600,
            durationSec = 3600,
        )
        val newerCheap = SuperChatItem(
            id = 2,
            uid = 11,
            name = "B",
            face = "",
            price = 30,
            message = "newer 30",
            startTimeSec = 1010,
            endTimeSec = 1070,
            durationSec = 60,
        )
        val middleMid = SuperChatItem(
            id = 3,
            uid = 12,
            name = "C",
            face = "",
            price = 500,
            message = "middle 500",
            startTimeSec = 1005,
            endTimeSec = 2805,
            durationSec = 1800,
        )
        assertTrue(upsertActiveSuperChat(pool, olderExpensive, nowSec = 1020))
        assertTrue(upsertActiveSuperChat(pool, newerCheap, nowSec = 1020))
        assertTrue(upsertActiveSuperChat(pool, middleMid, nowSec = 1020))
        assertEquals(listOf(2L, 3L, 1L), pool.map { it.id })

        // Updating an older item with translation does not reorder it ahead of newer items.
        assertTrue(upsertActiveSuperChat(pool, olderExpensive.copy(messageTrans = "译文"), nowSec = 1025))
        assertEquals(listOf(2L, 3L, 1L), pool.map { it.id })
        assertEquals("译文", pool.last().messageTrans)

        // Newer ¥30 SC expires first because price only controls duration.
        assertTrue(pruneExpiredSuperChats(pool, nowSec = 1070))
        assertEquals(listOf(3L, 1L), pool.map { it.id })
    }
}
