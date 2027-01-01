package com.gpo.pilipala.feature.player.cdn

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class CdnRouterTest {
    private val upos = "upos-sz-mirrorcoso1.bilivideo.com"
    private val video = "https://$upos/file-100023.m4s?os=coso1bv&token=video"
    private val xy = "https://xy1x2x3x4xy.mcdn.bilivideo.cn:4483/file-30280.m4s?os=mcdn&token=xy"
    private val edge = "https://a.edge.mountaintoys.cn:4483/file-30280.m4s?os=mcdn&token=a%2Bb"
    private val audio = listOf(xy, edge)

    @After
    fun reset() {
        CdnRouter.endSession()
        CdnHealth.clear()
        CdnSettings.mode.flow.value = CdnSettings.mode.default
        CdnSettings.fixedHost.flow.value = CdnSettings.fixedHost.default
        CdnSettings.avoidPcdn.flow.value = CdnSettings.avoidPcdn.default
    }

    @Test
    fun pcdnOnlyAudioUsesEdgeOnTheIssuedVideoMirror() {
        CdnRouter.beginSession(listOf(video), audio, 0) { 0 }
        val ordered = CdnRouter.orderUrls(audio)
        assertEquals(listOf(edge, xy), ordered)
        assertEquals("https://$upos/file-30280.m4s?os=mcdn&token=a%2Bb", CdnRouter.route(ordered.first()))
        assertEquals(video, CdnRouter.route(video))
    }

    @Test
    fun issuedCdnStillLeadsAndBackupsKeepTheirRelativeOrder() {
        val second = edge.replace("a.edge", "b.edge")
        val direct = "https://$upos/file-30280.m4s?os=coso1bv&token=direct"
        val urls = listOf(xy, edge, direct, second)
        CdnRouter.beginSession(listOf(video), urls, 0) { 0 }
        assertEquals(listOf(direct, edge, second, xy), CdnRouter.orderUrls(urls))
        assertEquals(direct, CdnRouter.route(direct))
        assertEquals(listOf(xy), CdnRouter.orderUrls(listOf(xy)))
    }

    @Test
    fun pcdnOnlyVideoCanBorrowAudioHostAndFallBackWhenItFails() {
        val picture = edge.replace("30280", "100023")
        val sound = video.replace("100023", "30280")
        CdnRouter.beginSession(listOf(picture), listOf(sound), 0) { 0 }
        assertEquals("https://$upos/file-100023.m4s?os=mcdn&token=a%2Bb", CdnRouter.route(picture))
        CdnHealth.markDown(upos)
        assertEquals(CdnHosts.DEFAULT_TARGET, CdnHosts.hostOf(CdnRouter.route(picture)))
        CdnHealth.markDown(CdnHosts.DEFAULT_TARGET)
        assertEquals("upos-sz-mirroraliov.bilivideo.com", CdnHosts.hostOf(CdnRouter.route(picture)))
    }

    @Test
    fun bothTracksPcdnOnlyStillUseTheDefaultMirror() {
        val picture = edge.replace("30280", "100023")
        CdnRouter.beginSession(listOf(picture), audio, 0) { 0 }
        assertEquals(CdnHosts.DEFAULT_TARGET, CdnHosts.hostOf(CdnRouter.route(picture)))
        assertEquals(CdnHosts.DEFAULT_TARGET, CdnHosts.hostOf(CdnRouter.route(edge)))
    }

    @Test
    fun usesOnlyHealthyUposHostsFromTheCurrentSession() {
        val invalid = listOf(
            "https://upos-hz-mirrorakam.akamaized.net/video",
            "https://upos-fake.bilivideo.com.example.org/video",
            "https://upos-sz-mirrorhwov.bilivideo.com/video",
            "https://upos-test.bilivideo.com/video?os=mcdn",
        )
        CdnRouter.beginSession(invalid + video, audio, 0) { 0 }
        assertEquals(upos, CdnHosts.hostOf(CdnRouter.route(edge)))
        assertEquals(CdnHosts.DEFAULT_TARGET, CdnHosts.hostOf(CdnRouter.route("$edge&other=1")))
        CdnHealth.markDown(upos)
        assertEquals(CdnHosts.DEFAULT_TARGET, CdnHosts.hostOf(CdnRouter.route(edge)))
        CdnRouter.endSession()
        CdnHealth.clear()
        assertEquals(CdnHosts.DEFAULT_TARGET, CdnHosts.hostOf(CdnRouter.route(edge)))
    }

    @Test
    fun explicitLinesAndOptOutAreRespected() {
        CdnRouter.beginSession(listOf(video), audio, 0) { 0 }
        CdnSettings.mode.flow.value = "fixed"
        CdnSettings.fixedHost.flow.value = "upos-sz-mirrorcos.bilivideo.com"
        assertEquals(CdnSettings.fixedHost.value, CdnHosts.hostOf(CdnRouter.route(edge)))
        CdnSettings.mode.flow.value = "native"
        assertEquals(CdnHosts.DEFAULT_TARGET, CdnHosts.hostOf(CdnRouter.route(edge)))
        CdnSettings.mode.flow.value = "auto"
        CdnSettings.avoidPcdn.flow.value = false
        assertEquals(audio, CdnRouter.orderUrls(audio))
        assertEquals(xy, CdnRouter.route(xy))
    }
}
