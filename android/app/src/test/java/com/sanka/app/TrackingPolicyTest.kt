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
    fun stillPhoneOnlyWakesGpsWhenTheRoughFixDisagrees() {
        val p = TrackingPolicy(highPrecision = false)
        p.onFix(fix(0, speed = 0.0), motion = "stationary")
        p.onFix(fix(100_000, speed = 0.0), motion = "stationary")
        assertEquals(Mode.STILL, p.mode)

        // A 300 m cell fix that still covers the known spot: no GPS needed.
        assertFalse(p.needsPreciseFix(fix(400_000, latOffsetM = 120.0, acc = 300.0)))
        // One pointing a kilometre away might mean we left: check with GPS.
        assertTrue(p.needsPreciseFix(fix(410_000, latOffsetM = 1_000.0, acc = 300.0)))
        // Good fixes never need it.
        assertFalse(p.needsPreciseFix(fix(420_000, acc = 20.0)))
    }

    @Test
    fun jumpsAndLateFixesNeverMoveThePin() {
        val p = TrackingPolicy(highPrecision = false)
        assertNotNull(p.onFix(fix(0, speed = 1.4), motion = "walking").position)
        // 3 km in 4 s: a bad fix, not a teleport.
        val jump = p.onFix(fix(4_000, latOffsetM = 3_000.0, acc = 12.0), motion = "walking")
        assertNull(jump.position)
        assertNull(jump.upload)
        assertNotNull(p.onFix(fix(8_000, latOffsetM = 11.0, speed = 1.4), motion = "walking").position)
        // An older cached fix arriving late is history.
        assertNull(p.onFix(fix(6_000, latOffsetM = 5.0), motion = "walking").position)
        // If the following fixes agree with the "jump", the old spot was the wrong one.
        assertNull(p.onFix(fix(12_000, latOffsetM = 3_000.0, acc = 10.0), motion = "walking").position)
        assertNull(p.onFix(fix(16_000, latOffsetM = 3_005.0, acc = 10.0), motion = "walking").position)
        assertNotNull(p.onFix(fix(20_000, latOffsetM = 3_010.0, acc = 10.0), motion = "walking").position)
    }

    @Test
    fun roughFixAmongSharpOnesIsNotDrawnIntoThePath() {
        val p = TrackingPolicy(highPrecision = false)
        p.onFix(fix(0, acc = 6.0, speed = 1.4), motion = "walking")
        val rough = p.onFix(fix(8_000, latOffsetM = 40.0, acc = 70.0), motion = "walking")
        assertNull("a 70 m fix 8 s after a 6 m one is skipped", rough.upload)
        assertNull(rough.position)
        // Without sharp fixes for a while, rough ones are better than nothing.
        assertNotNull(p.onFix(fix(40_000, latOffsetM = 60.0, acc = 70.0), motion = "walking").position)
    }

    @Test
    fun stillSpotAveragesTheJitter() {
        val p = TrackingPolicy(highPrecision = false)
        p.onFix(fix(0, speed = 0.0, acc = 20.0), motion = "stationary")
        p.onFix(fix(100_000, latOffsetM = 18.0, speed = 0.0, acc = 20.0), motion = "stationary")
        assertEquals(Mode.STILL, p.mode)
        // Wi-Fi fixes bouncing 20 m either side of the desk.
        var last: Fix? = null
        listOf(-20.0, 20.0, -16.0, 16.0, -20.0, 20.0).forEachIndexed { i, off ->
            p.onFix(fix(130_000L + i * 30_000L, latOffsetM = off, speed = 0.0, acc = 20.0), motion = "stationary").position?.let { last = it }
        }
        val shown = last!!
        val offM = (shown.lat - 14.6) * 111_320.0
        assertTrue("the pin should settle near the middle, was ${offM.toInt()} m off", kotlin.math.abs(offM) < 8.0)
        assertTrue("averaging should sharpen the accuracy", shown.accuracyM < 10.0)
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

    @Test
    fun slowingDownInCarStaysDrivingWhileRealStepsSwitchToWalkAndRun() {
        val p = TrackingPolicy(highPrecision = false)
        // Cruising at 50 km/h (14 m/s), then slowing down in traffic to 12 km/h (3.3 m/s) and 6 km/h (1.7 m/s)
        // with no footsteps: must stay "driving", never flip to "running" or "walking".
        assertEquals("driving", p.onFix(fix(0, speed = 14.0), motion = "driving").activity)
        assertEquals("driving", p.onFix(fix(10_000, latOffsetM = 50.0, speed = 3.3), motion = null, stepSensorAvailable = true).activity)
        assertEquals("driving", p.onFix(fix(20_000, latOffsetM = 70.0, speed = 1.7), motion = null, stepSensorAvailable = true).activity)
        // Waiting at a red light then accelerating through 3.0 m/s while AR still says "stationary".
        assertEquals("stationary", p.onFix(fix(30_000, latOffsetM = 72.0, speed = 0.0), motion = "stationary", stepSensorAvailable = true).activity)
        assertEquals("driving", p.onFix(fix(40_000, latOffsetM = 95.0, speed = 3.0), motion = "stationary", stepSensorAvailable = true).activity)

        // Park and actually walk into the mall (hardware step detector counts real steps).
        assertEquals(
            "walking",
            p.onFix(fix(55_000, latOffsetM = 115.0, speed = 1.3), motion = "walking", stepsInWindow = 8, stepCadenceSps = 1.6, stepSensorAvailable = true).activity
        )
        // Break into a real jog (high cadence + steps).
        assertEquals(
            "running",
            p.onFix(fix(70_000, latOffsetM = 160.0, speed = 3.1), motion = "running", stepsInWindow = 14, stepCadenceSps = 2.6, stepSensorAvailable = true).activity
        )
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
    fun activitiesInsideAMallReadInItAndLandmarksAreNotSaidTwice() {
        fun label(name: String, near: Boolean = false, inside: Boolean = false) = com.sanka.app.ui.history.placeLabel(
            com.sanka.app.data.model.PlaceDto(name = name, area = "Pasay", distM = if (near) 200 else 0, inside = inside), 14.5, 121.0, emptyList()
        )!!
        val mall = label("SM Aura", inside = true)
        assertEquals("in SM Aura · Pasay", com.sanka.app.ui.history.segmentPlaceText(mall, stopped = false))
        assertEquals("at SM Aura · Pasay", com.sanka.app.ui.history.segmentPlaceText(mall, stopped = true))
        val landmark = label("Jollibee", near = true)
        assertEquals("near Jollibee · Pasay", com.sanka.app.ui.history.segmentPlaceText(landmark, stopped = true))
        assertEquals("near Jollibee · Pasay", com.sanka.app.ui.history.segmentPlaceText(landmark, stopped = false))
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

class JourneyPlacesTest {
    private val h = com.sanka.app.ui.history.ReplayTrack

    @Test
    fun drawnPathsRoundTheirCornersButKeepTheirEnds() {
        val corner = listOf(14.60 to 121.00, 14.61 to 121.00, 14.61 to 121.01)
        val smooth = com.sanka.app.ui.history.smoothLine(corner)
        assertEquals(corner.first(), smooth.first())
        assertEquals(corner.last(), smooth.last())
        assertTrue(smooth.size > corner.size * 2)
        // The sharp corner itself is cut off.
        assertFalse(smooth.contains(14.61 to 121.00))
        val straight = listOf(14.6 to 121.0, 14.7 to 121.0)
        assertEquals(straight, com.sanka.app.ui.history.smoothLine(straight))
    }

    @Test
    fun replayDotSpeedComesFromGpsOrDistanceOverTime() {
        fun pt(lat: Double, sec: Long, act: String, mps: Double) =
            com.sanka.app.ui.history.ReplayPoint(lat, 121.0, sec * 1000, act, mps)
        // No GPS speeds: ~111 m every 10 s is ~11.1 m/s.
        val drive = h.withDisplaySpeed((0..6).map { pt(14.60 + it * 0.001, it * 10L, "driving", 0.0) })
        assertEquals(11.1, drive[3].speedMps, 0.3)
        val reported = h.withDisplaySpeed((0..6).map { pt(14.60 + it * 0.0001, it * 10L, "walking", 1.4) })
        assertEquals(1.4, reported[3].speedMps, 1e-9)
        val stop = h.withDisplaySpeed(listOf(pt(14.6, 0, "stationary", 0.4), pt(14.6, 60, "stationary", 0.3)))
        assertEquals(0.0, stop[0].speedMps, 1e-9)
    }

    @Test
    fun journeysAreSampledEvenlyWithTheirEnds() {
        // ~5.5 km north in 100 points: samples every ~200 m, ends included, capped at 40.
        val path = (0..99).map { com.sanka.app.ui.history.JourneyPlace(14.60 + it * 0.0005, 121.0, it * 1000L, null) }
        val samples = com.sanka.app.ui.history.samplePath(path)
        assertEquals(path.first(), samples.first())
        assertEquals(path.last(), samples.last())
        assertTrue(samples.size in 20..30)
        val long = (0..999).map { com.sanka.app.ui.history.JourneyPlace(14.60 + it * 0.0005, 121.0, it * 1000L, null) }
        assertTrue(com.sanka.app.ui.history.samplePath(long).size <= 40)
    }

    @Test
    fun replayLocationPrefersBubblesThenSaysAtOrNear() {
        val home = com.sanka.app.data.model.BubbleDto(
            id = "b1", ownerUserId = "u", scope = "personal", name = "Home", icon = "home",
            centerLat = 14.6, centerLng = 121.0, radiusM = 120.0
        )
        val at = com.sanka.app.data.model.PlaceDto(name = "Jollibee", street = "Katipunan Avenue", area = "Loyola Heights")
        val near = at.copy(distM = 180)
        val street = com.sanka.app.data.model.PlaceDto(street = "Katipunan Avenue", area = "Loyola Heights")
        fun label(p: com.sanka.app.data.model.PlaceDto?, lat: Double) =
            com.sanka.app.ui.history.replayLocationLabel(p, lat, 121.0, listOf(home))
        assertEquals("At Home", label(at, 14.6002))
        assertEquals("At Jollibee · Katipunan Avenue", label(at, 14.65))
        assertEquals("Near Jollibee · Katipunan Avenue", label(near, 14.65))
        assertEquals("Katipunan Avenue, Loyola Heights", label(street, 14.65))
        assertNull(label(null, 14.65))
        assertEquals("Near Jollibee", com.sanka.app.ui.history.placeLabel(near, 14.65, 121.0, emptyList())?.title)
    }

    @Test
    fun replayPicksTheClosestKnownSampleAroundTheMoment() {
        val a = com.sanka.app.data.model.PlaceDto(name = "A")
        val b = com.sanka.app.data.model.PlaceDto(name = "B")
        val samples = listOf(
            com.sanka.app.ui.history.JourneyPlace(14.600, 121.0, 0, a),
            com.sanka.app.ui.history.JourneyPlace(14.602, 121.0, 60_000, null),
            com.sanka.app.ui.history.JourneyPlace(14.604, 121.0, 120_000, b)
        )
        assertEquals(a, com.sanka.app.ui.history.journeyPlaceAt(samples, 14.6005, 121.0, 10_000))
        assertEquals(b, com.sanka.app.ui.history.journeyPlaceAt(samples, 14.6035, 121.0, 100_000))
        assertNull(com.sanka.app.ui.history.journeyPlaceAt(emptyList(), 14.6, 121.0, 0))
    }
}

class EdgeIndicatorTest {
    private val visible = androidx.compose.ui.geometry.Rect(0f, 100f, 1000f, 1500f)
    private fun at(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(x, y)

    @Test
    fun onlyOffscreenPeopleGetAChipOnTheEdgeTowardsThem() {
        val chips = com.sanka.app.ui.maphub.edgeIndicators(
            listOf("in" to at(400f, 600f), "east" to at(3000f, 800f), "north" to at(500f, -1000f)),
            visible, inset = 30f, mergeDistance = 40f
        )
        assertEquals(setOf("east", "north"), chips.flatMap { it.memberIds }.toSet())
        val east = chips.first { it.key == "east" }
        assertEquals(970f, east.x, 0.01f)
        assertEquals(800f, east.y, 0.01f)
        assertEquals(0f, east.angleDeg, 0.5f)
        val north = chips.first { it.key == "north" }
        assertEquals(130f, north.y, 0.01f)
        assertEquals(-90f, north.angleDeg, 0.5f)
    }

    @Test
    fun peopleInTheSameDirectionShareAChip() {
        val chips = com.sanka.app.ui.maphub.edgeIndicators(
            listOf("ana" to at(3000f, 820f), "ben" to at(3000f, 790f)), visible, inset = 30f, mergeDistance = 40f
        )
        assertEquals(1, chips.size)
        assertEquals(listOf("ana", "ben"), chips[0].memberIds.sorted())
    }

    @Test
    fun chipsSlidePastFloatingButtons() {
        val rail = androidx.compose.ui.geometry.Rect(900f, 700f, 1000f, 900f)
        val chip = com.sanka.app.ui.maphub.edgeIndicators(listOf("east" to at(3000f, 800f)), visible, 30f, 40f, avoid = listOf(rail)).single()
        assertEquals(970f, chip.x, 0.01f)
        assertEquals(930f, chip.y, 0.01f)
    }
}

class JourneyPreviewTest {
    @Test
    fun routeIsFittedInsideTheBoxNorthUpAndCentered() {
        // A 1 km walk due north, then 500 m east.
        val north = listOf(14.60 to 121.00, 14.609 to 121.00)
        val east = listOf(14.609 to 121.00, 14.609 to 121.00465)
        val fitted = com.sanka.app.ui.history.fitPathToBox(listOf(north, east), 100f, 100f, 10f)
        val all = fitted.flatten()
        assertTrue(all.all { it.x in 9.9f..90.1f && it.y in 9.9f..90.1f })
        val start = fitted[0][0]
        val turn = fitted[0][1]
        val end = fitted[1][1]
        assertTrue("north is up", turn.y < start.y)
        assertTrue("east is right", end.x > turn.x)
        // The longer side fills the box; the shorter one is centered.
        assertEquals(80f, start.y - turn.y, 0.5f)
        assertEquals(50f, (start.x + end.x) / 2, 0.5f)
    }

    @Test
    fun tinyRouteStaysSmallAndCentered() {
        val fitted = com.sanka.app.ui.history.fitPathToBox(listOf(listOf(14.6 to 121.0, 14.6 to 121.0)), 60f, 60f, 8f)
        assertEquals(30f, fitted[0][0].x, 0.01f)
        assertEquals(30f, fitted[0][0].y, 0.01f)
    }
}

class MemberPageTest {
    private val zone = java.time.ZoneId.of("Asia/Manila")

    private fun seg(start: String, act: String, dist: Double, stop: Boolean = false) =
        com.sanka.app.data.model.ActivitySegmentDto(activityType = act, startedAt = start, endedAt = start, distanceM = dist, isStop = stop)

    @Test
    fun todayCountsOnlySegmentsThatStartedToday() {
        val segs = listOf(
            seg("2026-12-17T15:30:00Z", "walking", 900.0),     // 11:30 PM yesterday in Manila
            seg("2026-12-17T16:10:00Z", "walking", 400.0),     // 12:10 AM today
            seg("2026-12-18T01:00:00Z", "driving", 6_000.0),
            seg("2026-12-18T02:00:00Z", "running", 1_000.0),
            seg("2026-12-18T03:00:00Z", "stationary", 0.0, stop = true)
        )
        val t = com.sanka.app.ui.history.dayTotals(segs, java.time.LocalDate.of(2026, 12, 18), zone)
        assertEquals(1_400.0, t.onFootM, 0.1)
        assertEquals(6_000.0, t.drivingM, 0.1)
        assertEquals(1, t.stops)
    }

    @Test
    fun sinceLabelNamesTheDayWhenItWasntToday() {
        val today = java.time.LocalDate.of(2026, 12, 18)
        assertEquals("Since 9:30 AM", com.sanka.app.ui.history.sinceLabel("2026-12-18T01:30:00Z", today, zone))
        assertEquals("Since yesterday 2:58 PM", com.sanka.app.ui.history.sinceLabel("2026-12-17T06:58:00Z", today, zone))
        assertEquals("Since Dec 1", com.sanka.app.ui.history.sinceLabel("2026-12-01T06:58:00Z", today, zone))
    }

    @Test
    fun stillSinceOnlyWhenTheHistoryEndsAtAPlaceTheyAreStillAt() {
        fun entry(kind: String, start: String, end: String) =
            com.sanka.app.data.model.TimelineEntryDto(kind = kind, startedAt = start, endedAt = end)
        fun hist(vararg e: com.sanka.app.data.model.TimelineEntryDto) =
            com.sanka.app.data.model.MemberHistoryResponse(userId = "u", timeline = e.toList())
        val now = java.time.Instant.parse("2026-12-18T05:00:00Z").toEpochMilli()
        val atOffice = entry("stay", "2026-12-18T01:30:00Z", "2026-12-18T04:55:00Z")
        assertEquals("2026-12-18T01:30:00Z", com.sanka.app.ui.history.stillSince(hist(atOffice), now))
        // Left a while ago (the stay ended an hour back) or last seen on the road: no "since".
        assertNull(com.sanka.app.ui.history.stillSince(hist(entry("stay", "2026-12-18T01:30:00Z", "2026-12-18T04:00:00Z")), now))
        assertNull(com.sanka.app.ui.history.stillSince(hist(atOffice, entry("journey", "2026-12-18T04:56:00Z", "2026-12-18T04:59:00Z")), now))
    }
}

class TravelAndMapPreviewTest {
    @Test
    fun previewCameraFitsTheRouteInsideThePaddingAndProjectsBackOntoIt() {
        val route = listOf(14.5560 to 121.0230, 14.5500 to 121.0400, 14.5454 to 121.0537)
        val cam = com.sanka.app.ui.history.previewCamera(route, 68f, 68f, padding = 10f)!!
        val pts = com.sanka.app.ui.history.projectToPreview(route, cam, 68f, 68f)
        pts.forEach { p ->
            assertTrue("$p inside", p.x in 9.9f..58.1f && p.y in 9.9f..58.1f)
        }
        // The longer side just fits: the route spans the box less its padding.
        val span = maxOf(pts.maxOf { it.x } - pts.minOf { it.x }, pts.maxOf { it.y } - pts.minOf { it.y })
        assertEquals(48f, span, 0.5f)
        // North is up and east is right.
        assertTrue(pts[0].y < pts[2].y && pts[0].x < pts[2].x)
        // A walk round the block isn't blown up past street level.
        val tiny = com.sanka.app.ui.history.previewCamera(listOf(14.556 to 121.023, 14.5561 to 121.0231), 68f, 68f, 10f)!!
        assertEquals(16.5, tiny.zoom, 1e-9)
    }

    @Test
    fun travelTimesReadNaturallyAndLinksKeepDotsInAnyLanguage() {
        assertEquals("1 min", com.sanka.app.ui.history.TravelTime.label(20.0))
        assertEquals("12 min", com.sanka.app.ui.history.TravelTime.label(725.0))
        assertEquals("1 h 5 min", com.sanka.app.ui.history.TravelTime.label(3_900.0))
        val saved = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals(
                "https://www.google.com/maps/dir/?api=1&destination=14.545400,121.053700&travelmode=driving",
                com.sanka.app.ui.history.TravelTime.googleMapsUrl(14.5454, 121.0537, walking = false)
            )
            assertEquals("https://waze.com/ul?ll=14.545400,121.053700&navigate=yes", com.sanka.app.ui.history.TravelTime.wazeUrl(14.5454, 121.0537))
        } finally {
            java.util.Locale.setDefault(saved)
        }
        val eta = com.sanka.app.ui.history.MemberEta("u", 600.0, walking = false, estimated = true, 0.0, 0.0, 0.0, 0.0, 0L)
        assertEquals("~10 min drive", eta.label)
    }

    @Test
    fun encounterDatesSayTodayYesterdayOrTheDay() {
        val zone = java.time.ZoneId.of("Asia/Manila")
        val today = java.time.LocalDate.of(2026, 12, 18)
        assertEquals("today 3:10 PM", com.sanka.app.ui.history.encounterWhen("2026-12-18T07:10:00Z", today, zone))
        assertEquals("yesterday", com.sanka.app.ui.history.encounterWhen("2026-12-17T07:10:00Z", today, zone))
        assertEquals("Dec 1", com.sanka.app.ui.history.encounterWhen("2026-12-01T07:10:00Z", today, zone))
    }
}