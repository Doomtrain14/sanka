package com.sanka.app

import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.service.LocationForegroundService
import com.sanka.app.ui.components.extractInviteToken
import com.sanka.app.ui.components.formatAutoHyphenCode
import com.sanka.app.ui.components.formatCompactRelativeTime
import com.sanka.app.ui.components.formatDistance
import com.sanka.app.ui.components.formatDuration
import com.sanka.app.ui.components.shortenDeviceModel
import com.sanka.app.ui.maphub.geodesicCirclePolygon
import com.sanka.app.ui.theme.SankaColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SankaLogicTest {

    @Test
    fun activitySpeedClassificationMatchesModes() {
        assertEquals("stationary", LocationForegroundService.classifyActivityFromSpeed(0.1))
        assertEquals("walking", LocationForegroundService.classifyActivityFromSpeed(1.4))
        assertEquals("running", LocationForegroundService.classifyActivityFromSpeed(3.2))
        assertEquals("cycling", LocationForegroundService.classifyActivityFromSpeed(6.5))
        assertEquals("driving", LocationForegroundService.classifyActivityFromSpeed(15.0))
    }

    @Test
    fun geodesicBubblePolygonHasClosedRing() {
        val poly = geodesicCirclePolygon(14.5995, 120.9842, 250.0, vertices = 32)
        val ring = poly.coordinates().first()
        assertEquals(33, ring.size)
        assertEquals(ring.first().latitude(), ring.last().latitude(), 1e-6)
        assertEquals(ring.first().longitude(), ring.last().longitude(), 1e-6)
    }

    @Test
    fun formattingHelpersProduceCleanReadableStrings() {
        assertEquals("350 m", formatDistance(350.0))
        assertTrue(formatDistance(1450.0).contains("1.5 km") || formatDistance(1450.0).contains("1.4 km"))
        assertEquals("15 min", formatDuration(900))
        assertEquals("1h 30m", formatDuration(5400))
    }

    @Test
    fun semanticActivityHexMatchesDesignSystem() {
        assertEquals("#10B981", SankaColors.activityHex("walking"))
        assertEquals("#6366F1", SankaColors.activityHex("driving"))
        assertEquals("#7F848E", SankaColors.activityHex("stationary"))
    }

    @Test
    fun avatarUrlResolutionHandlesRelativeAndAbsoluteUrls() {
        assertEquals(
            "https://sanka.example.com/api/v1/users/123/avatar?v=99",
            AvatarImageCache.resolveFullUrl("https://sanka.example.com/", "/api/v1/users/123/avatar?v=99")
        )
        assertEquals(
            "https://cdn.example.com/p.jpg",
            AvatarImageCache.resolveFullUrl("https://sanka.example.com", "https://cdn.example.com/p.jpg")
        )
        assertNull(AvatarImageCache.resolveFullUrl("https://sanka.example.com", null))
        assertNull(AvatarImageCache.resolveFullUrl("https://sanka.example.com", ""))
    }

    @Test
    fun compactStatusBadgeHelpersKeepLabelsShort() {
        assertEquals("SM-S928B", shortenDeviceModel("Samsung SM-S928B"))
        assertEquals("Pixel 9 Pro", shortenDeviceModel("Google Pixel 9 Pro"))
        assertEquals("Now", formatCompactRelativeTime(Instant.now().minusSeconds(10).toString()))
        assertEquals("5m", formatCompactRelativeTime(Instant.now().minusSeconds(310).toString()))
    }

    @Test
    fun autoHyphenAndInviteLinkExtractionWorkCleanly() {
        assertEquals("SNK-ABCD-1234", formatAutoHyphenCode("snkabcd1234"))
        assertEquals("GRP-9876-WXYZ", formatAutoHyphenCode("grp9876wxyz", allowLinks = false))
        assertEquals(
            "https://sanka.doomtrain.org/invite/tok123",
            formatAutoHyphenCode("https://sanka.doomtrain.org/invite/tok123", allowLinks = true)
        )
        assertEquals("tok123", extractInviteToken("https://sanka.doomtrain.org/invite/tok123?foo=1"))
        assertEquals("tok123", extractInviteToken("sanka://invite/tok123?server=https://sanka.doomtrain.org"))
    }
}
