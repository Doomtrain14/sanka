package com.sanka.app

import com.sanka.app.service.TrackingPolicy
import com.sanka.app.service.TrackingPolicy.Fix
import com.sanka.app.service.TrackingPolicy.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingPolicyTest {

    // ~1.1 m per 0.00001 degree of latitude
    private fun fix(t: Long, latOffsetM: Double = 0.0, acc: Double = 8.0, speed: Double? = null) = Fix(
        lat = 14.6 + latOffsetM / 111_320.0,
        lng = 121.0,
        accuracyM = acc,
        speedMps = speed ?: 0.0,
        hasSpeed = speed != null,
        timeMs = t
    )

    @Test
    fun uploadsWhileWalkingAndSettlesIntoStillAfterThreeMinutes() {
        val p = TrackingPolicy(highPrecision = false)
        var uploads = 0
        // Walk 1.4 m/s for a minute, one fix every 4 s.
        for (i in 0..15) {
            val d = p.onFix(fix(i * 4_000L, latOffsetM = i * 5.6, speed = 1.4), motion = "walking")
            if (d.upload != null) uploads++
            assertEquals("walking", d.activity)
        }
        assertTrue("every ~10 m of walking should be sent, got $uploads", uploads in 7..16)
        assertEquals(Mode.MOVING, p.mode)

        // Stand still: nothing new to send until the mode switches.
        var switched: Mode? = null
        var t = 64_000L
        while (t < 64_000L + 200_000L) {
            val d = p.onFix(fix(t, latOffsetM = 84.0, speed = 0.0), motion = null)
            d.modeChange?.let { switched = it }
            t += 4_000L
        }
        assertEquals(Mode.STILL, switched)
        assertEquals(Mode.STILL, p.mode)
    }

    @Test
    fun stillPhoneKeepsCheckingInEvenWithPoorIndoorFixes() {
        val p = TrackingPolicy(highPrecision = false)
        p.onFix(fix(0, speed = 0.0), motion = "stationary")
        p.onFix(fix(100_000, speed = 0.0), motion = "stationary")
        assertEquals(Mode.STILL, p.mode)

        // A rough cell fix 300 m off, 5+ minutes later: re-send the known position as a heartbeat.
        val d = p.onFix(fix(420_000, latOffsetM = 300.0, acc = 600.0), motion = "stationary")
        val beat = d.upload
        assertNotNull("still phones must keep 'last updated' fresh", beat)
        assertEquals(14.6, beat!!.lat, 1e-6)
        assertEquals(420_000L, beat.timeMs)
        assertEquals("stationary", d.activity)
        assertEquals(Mode.STILL, p.mode)

        // Within the heartbeat interval nothing is sent.
        assertNull(p.onFix(fix(440_000, acc = 30.0), motion = "stationary").upload)
    }

    @Test
    fun activityRecognitionWakesTrackingAndStaysDrivingAtRedLights() {
        val p = TrackingPolicy(highPrecision = false)
        p.onFix(fix(0, speed = 0.0), motion = "stationary")
        p.onFix(fix(100_000, speed = 0.0), motion = "stationary")
        assertEquals(Mode.STILL, p.mode)

        assertTrue(p.onMotionStarted(110_000))
        assertEquals(Mode.MOVING, p.mode)
        assertFalse(p.onMotionStarted(111_000))

        // Waiting at a light for 4 minutes in a car is still driving, and tracking stays on GPS.
        var t = 120_000L
        while (t < 120_000L + 240_000L) {
            val d = p.onFix(fix(t, latOffsetM = 40.0, speed = 0.0), motion = "driving")
            assertEquals("driving", d.activity)
            t += 4_000L
        }
        assertEquals(Mode.MOVING, p.mode)
    }

    @Test
    fun leavingWithoutActivityRecognitionIsDetectedByDistance() {
        val p = TrackingPolicy(highPrecision = false)
        p.onFix(fix(0, speed = 0.0), motion = null)
        p.onFix(fix(200_000, speed = 0.0), motion = null)
        assertEquals(Mode.STILL, p.mode)
        val d = p.onFix(fix(260_000, latOffsetM = 120.0, acc = 15.0), motion = null)
        assertEquals(Mode.MOVING, d.modeChange)
        assertNotNull(d.upload)
    }

    @Test
    fun keepAliveOnlyWhileStillAndDue() {
        val p = TrackingPolicy(highPrecision = true)
        assertNull(p.keepAlive(1_000))
        p.onFix(fix(0, speed = 0.0), motion = "stationary")
        p.onFix(fix(95_000, speed = 0.0), motion = "stationary")
        assertEquals(Mode.STILL, p.mode)
        assertNull("not due yet", p.keepAlive(120_000))
        val beat = p.keepAlive(230_000)
        assertNotNull(beat)
        assertEquals(230_000L, beat!!.timeMs)
    }

    @Test
    fun classificationBlendsMotionAndSpeed() {
        assertEquals("driving", TrackingPolicy.classify("driving", 0.0))
        assertEquals("driving", TrackingPolicy.classify("walking", 15.0))
        assertEquals("walking", TrackingPolicy.classify("walking", 1.2))
        assertEquals("driving", TrackingPolicy.classify("stationary", 6.0))
        assertEquals("driving", TrackingPolicy.classify("cycling", 4.0))
        assertEquals("stationary", TrackingPolicy.classify(null, 0.1))
        assertEquals("driving", TrackingPolicy.classify(null, 12.0))
    }
}

class TimelineLabelTest {
    private val home = com.sanka.app.data.model.BubbleDto(
        id = "b1", ownerUserId = "u", scope = "personal", name = "Home", icon = "home",
        centerLat = 14.6, centerLng = 121.0, radiusM = 120.0
    )

    @Test
    fun bubblesWinOverGeocodedPlaces() {
        val place = com.sanka.app.data.model.PlaceDto(name = "Jollibee", area = "Loyola Heights", city = "Quezon City")
        val atHome = com.sanka.app.ui.history.placeLabel(place, 14.6003, 121.0, listOf(home))
        assertEquals("Home", atHome?.title)
        assertNotNull(atHome?.bubble)

        val away = com.sanka.app.ui.history.placeLabel(place, 14.65, 121.0, listOf(home))
        assertEquals("Jollibee", away?.title)
        assertEquals("Loyola Heights, Quezon City", away?.subtitle)
    }

    @Test
    fun placeLabelFallsBackToAreaThenDeviceName() {
        val areaOnly = com.sanka.app.data.model.PlaceDto(area = "Diliman", city = "Quezon City")
        assertEquals("Diliman", com.sanka.app.ui.history.placeLabel(areaOnly, 14.7, 121.0, emptyList())?.title)
        assertEquals("Makati", com.sanka.app.ui.history.placeLabel(null, 14.7, 121.0, emptyList(), fallbackName = "Makati")?.title)
        assertNull(com.sanka.app.ui.history.placeLabel(null, 14.7, 121.0, emptyList()))
    }

    @Test
    fun journeyTitlesReadFromAToB() {
        val a = com.sanka.app.ui.history.PlaceLabel("Home")
        val b = com.sanka.app.ui.history.PlaceLabel("SM North EDSA")
        assertEquals("Home → SM North EDSA", com.sanka.app.ui.history.journeyTitle(a, b, ongoing = false))
        assertEquals("Home → now near SM North EDSA", com.sanka.app.ui.history.journeyTitle(a, b, ongoing = true))
        assertEquals("Journey", com.sanka.app.ui.history.journeyTitle(null, null, ongoing = false))
    }

    @Test
    fun cameraZoomsOutForLongerJourneys() {
        val short = com.sanka.app.ui.cameraToFit(listOf(14.60 to 121.0, 14.605 to 121.0))
        val long = com.sanka.app.ui.cameraToFit(listOf(14.60 to 121.0, 14.70 to 121.0))
        assertEquals(14.6025, short.latitude, 1e-6)
        assertTrue(short.zoom > long.zoom)
        assertTrue(long.zoom in 10.0..16.5)
        assertEquals(16.0, com.sanka.app.ui.cameraToFit(listOf(14.6 to 121.0)).zoom, 1e-9)
    }
}

class TogetherAndReplayTest {
    private fun pin(id: String, x: Float, y: Float) = com.sanka.app.ui.maphub.ScreenPin(id, x, y)
    private val halfWidth: (Int, Boolean) -> Float = { count, _ -> if (count > 1) 44f else 29f }

    @Test
    fun pinsMergeOnlyWhenTheyWouldTouchOnScreen() {
        val groups = com.sanka.app.ui.maphub.clusterOnScreen(
            listOf(pin("ana", 100f, 100f), pin("me", 130f, 110f), pin("ben", 400f, 100f), pin("cara", 100f, 300f)),
            halfWidth, touchHeightPx = 96f
        )
        assertEquals(listOf(listOf("ana", "me"), listOf("ben"), listOf("cara")), groups)
        // Zoomed out, everyone is close on screen and shares one pin.
        val zoomedOut = com.sanka.app.ui.maphub.clusterOnScreen(
            listOf(pin("ana", 100f, 100f), pin("me", 108f, 103f), pin("ben", 140f, 100f), pin("cara", 100f, 150f)),
            halfWidth, touchHeightPx = 96f
        )
        assertEquals(1, zoomedOut.size)
    }

    @Test
    fun mergedPinsNeedExtraRoomBeforeTheySplit() {
        val apart = listOf(pin("ana", 100f, 100f), pin("ben", 162f, 100f))
        assertEquals(2, com.sanka.app.ui.maphub.clusterOnScreen(apart, halfWidth, 96f).size)
        val wereTogether = mapOf("ana" to "ana|ben", "ben" to "ana|ben")
        assertEquals(1, com.sanka.app.ui.maphub.clusterOnScreen(apart, halfWidth, 96f, wereTogether).size)
    }

    @Test
    fun speedShowsOnlyForFreshMovement() {
        val now = java.time.Instant.parse("2026-12-16T01:05:00Z").toEpochMilli()
        fun loc(act: String, mps: Double, at: String = "2026-12-16T01:04:30Z") =
            com.sanka.app.data.model.LiveLocationDto(14.6, 121.0, speedMps = mps, activityType = act, recordedAt = at)
        assertEquals(43, com.sanka.app.ui.maphub.movingSpeedKmh(loc("driving", 12.0), now))
        assertEquals(43, com.sanka.app.ui.maphub.movingSpeedKmh(loc("cycling", 12.0), now))
        assertEquals(null, com.sanka.app.ui.maphub.movingSpeedKmh(loc("stationary", 12.0), now))
        assertEquals(null, com.sanka.app.ui.maphub.movingSpeedKmh(loc("walking", 0.2), now))
        assertEquals(null, com.sanka.app.ui.maphub.movingSpeedKmh(loc("walking", 1.4, at = "2026-12-16T00:30:00Z"), now))
    }

    @Test
    fun replaySmoothsCornersAndSqueezesLongStops() {
        fun pt(lat: Double, lng: Double, sec: Long, act: String = "driving", seg: Int = 0) =
            com.sanka.app.ui.history.ReplayPoint(lat, lng, sec * 1000, act, 10.0, seg = seg)
        // Drive north for 2 minutes, wait 30 minutes, then drive east for 2 minutes.
        val raw = listOf(pt(14.60, 121.00, 0), pt(14.61, 121.00, 120), pt(14.61, 121.00, 1920, "walking", 1), pt(14.61, 121.01, 2040, "walking", 1))
        val smooth = com.sanka.app.ui.history.ReplayTrack.smooth(com.sanka.app.ui.history.ReplayTrack.withVirtualTime(raw))
        assertTrue("corner cutting adds points", smooth.size > raw.size)
        val track = com.sanka.app.ui.history.ReplayTrack(smooth)
        assertTrue("the 30 minute wait must be squeezed", track.virtualDuration < 600)
        assertEquals(10.0, track.lapseSeconds, 1e-9)
        val start = track.frameAt(0f)!!
        val end = track.frameAt(1f)!!
        assertEquals(14.60, start.lat, 1e-9)
        assertEquals(121.01, end.lng, 1e-9)
        assertEquals(0, track.segmentAt(0.05f))
        assertEquals(1, track.segmentAt(0.97f))
        // The covered path is colored per activity, and the runs join without a gap.
        val late = track.frameAt(0.97f)!!
        assertEquals(listOf("driving", "walking"), late.trail.map { it.activity })
        assertEquals(late.trail[0].points.last(), late.trail[1].points.first())
        assertTrue(track.frameAt(0.5f, withTrail = false)!!.trail.isEmpty())
    }
}

class ComfortTest {
    @Test
    fun narrowPhoneIsScaledTowardIphoneProportions() {
        // POCO F3: 1080 px across at 440 dpi (density 2.75) ≈ 393 dp; the panel is ~6.9 cm wide.
        val scale = com.sanka.app.ui.theme.comfortableDensityScale(1080, 2.75f, 395f, 395f, 440)
        assertTrue("scale was $scale", scale in 0.89f..0.94f)
    }

    @Test
    fun tabletsAndBucketReportedDpiStaySafe() {
        assertEquals(1f, com.sanka.app.ui.theme.comfortableDensityScale(1600, 2f, 280f, 280f, 320), 0.0001f)
        // xdpi equal to the bucket means the panel size is unknown: fall back to a 412 dp target.
        val fallback = com.sanka.app.ui.theme.comfortableDensityScale(1080, 2.75f, 440f, 440f, 440)
        assertEquals(392.7f / 412f, fallback, 0.01f)
    }

    @Test
    fun mergeSpringOvershootsThenSettles() {
        val samples = (1..120).map { com.sanka.app.ui.maphub.pinSpring(it / 100.0) }
        assertTrue(samples.max() > 1.1)
        assertEquals(1.0, com.sanka.app.ui.maphub.pinSpring(1.2), 0.03)
        assertEquals(0.0, com.sanka.app.ui.maphub.pinWobble(3.0, 10.0), 0.01)
    }
}