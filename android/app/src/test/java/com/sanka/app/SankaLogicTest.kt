package com.sanka.app

import com.sanka.app.data.local.AvatarImageCache
import com.sanka.app.data.model.*
import com.sanka.app.data.repo.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import com.sanka.app.service.LocationForegroundService
import com.sanka.app.ui.components.CodeHyphenTransformation
import com.sanka.app.ui.components.appVersionBadge
import com.sanka.app.ui.components.appVersionLabel
import com.sanka.app.ui.components.extractGroupJoinCode
import com.sanka.app.ui.components.extractInviteToken
import com.sanka.app.ui.components.SankaLoadingStage
import com.sanka.app.ui.components.SharingEffectiveState
import com.sanka.app.ui.components.SharingStatusHelper
import com.sanka.app.ui.components.formatAutoHyphenCode
import com.sanka.app.ui.components.formatCompactRelativeTime
import com.sanka.app.ui.components.formatDistance
import com.sanka.app.ui.components.formatDuration
import com.sanka.app.ui.components.formatUpdatedRelativeTime
import com.sanka.app.ui.components.groupJoinDeepLink
import com.sanka.app.ui.components.isFreeIcon
import com.sanka.app.ui.components.memberNoCheckInReason
import com.sanka.app.ui.components.resolveLoadingStage
import com.sanka.app.ui.components.sanitizeCodeInput
import com.sanka.app.ui.components.shortenDeviceModel
import com.sanka.app.ui.components.unknownActivityReason
import com.sanka.app.ui.maphub.bubbleContaining
import com.sanka.app.ui.maphub.geodesicCirclePolygon
import com.sanka.app.ui.maphub.shortPlaceName
import com.sanka.app.service.CellularGeneration
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import com.sanka.app.ui.SankaUiState
import com.sanka.app.ui.SankaTab
import com.sanka.app.ui.InboxSegment
import com.sanka.app.ui.needsLocationRefresh
import com.sanka.app.ui.inbox.computeChatActionPanelOffset
import com.sanka.app.ui.theme.SankaColors
import com.sanka.app.ui.theme.TextSizePreference
import com.sanka.app.ui.theme.ThemeMode
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class SankaLogicTest {

    @Test
    fun activitySpeedClassificationMatchesModes() {
        assertEquals("stationary", LocationForegroundService.classifyActivityFromSpeed(0.1))
        assertEquals("walking", LocationForegroundService.classifyActivityFromSpeed(1.4))
        assertEquals("running", LocationForegroundService.classifyActivityFromSpeed(3.2))
        assertEquals("driving", LocationForegroundService.classifyActivityFromSpeed(6.5))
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
    fun compactStatusBadgeHelpersKeepLabelsReadableWithoutBareAbbreviations() {
        val now = Instant.parse("2026-12-26T09:17:00Z")
        assertEquals("SM-S928B", shortenDeviceModel("Samsung SM-S928B"))
        assertEquals("Pixel 9 Pro", shortenDeviceModel("Google Pixel 9 Pro"))
        assertEquals("Just now", formatCompactRelativeTime(now.minusSeconds(10).toString(), now))
        assertEquals("5 min ago", formatCompactRelativeTime(now.minusSeconds(310).toString(), now))
        assertEquals("Updated 5 min ago", formatUpdatedRelativeTime(now.minusSeconds(310).toString(), now))
        assertEquals("Updated just now", formatUpdatedRelativeTime(now.minusSeconds(10).toString(), now))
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

    @Test
    fun codeFieldKeepsCursorAfterTypedCharacterWhenHyphenAppears() {
        val transform = CodeHyphenTransformation(allowLinks = false)

        // Typing "GRP" then "1" must leave the cursor after the 1 (it used to land at GRP-|1).
        val typed = sanitizeCodeInput(TextFieldValue("grp1", TextRange(4)), allowLinks = false)
        assertEquals("GRP1", typed.text)
        assertEquals(4, typed.selection.end)
        val shown = transform.filter(AnnotatedString(typed.text))
        assertEquals("GRP-1", shown.text.text)
        assertEquals(5, shown.offsetMapping.originalToTransformed(typed.selection.end))

        // Continued typing appends in order instead of scrambling the code.
        var v = typed
        "2345678".forEach { ch ->
            v = sanitizeCodeInput(TextFieldValue(v.text + ch, TextRange(v.text.length + 1)), allowLinks = false)
        }
        assertEquals("GRP12345678", v.text)
        assertEquals("GRP-1234-5678", transform.filter(AnnotatedString(v.text)).text.text)

        // Offset mapping round-trips for every cursor position and length.
        for (len in 0..11) {
            val mapping = transform.filter(AnnotatedString("A".repeat(len))).offsetMapping
            for (o in 0..len) {
                assertEquals(o, mapping.transformedToOriginal(mapping.originalToTransformed(o)))
            }
        }

        // Pasted hyphenated codes are normalized; invite links stay verbatim when allowed.
        assertEquals("GRPABCD1234", sanitizeCodeInput(TextFieldValue("grp-abcd-1234", TextRange(13)), allowLinks = false).text)
        val link = "https://sanka.doomtrain.org/invite/Tok_123-abc"
        assertEquals(link, sanitizeCodeInput(TextFieldValue(link, TextRange(link.length)), allowLinks = true).text)

        // Pasting the whole share message keeps the code, not the first 11 letters of the sentence.
        val shared = "Join my private Sanka group 'Family' using code: GRP-ABCD-2345"
        assertEquals("GRPABCD2345", sanitizeCodeInput(TextFieldValue(shared, TextRange(shared.length)), allowLinks = false).text)
    }

    @Test
    fun groupJoinCodesAreExtractedFromScansLinksAndShareText() {
        assertEquals("GRP-ABCD-2345", extractGroupJoinCode(groupJoinDeepLink("GRP-ABCD-2345")))
        assertEquals("GRP-ABCD-2345", extractGroupJoinCode("Join my private Sanka group 'Family' using code: GRP-ABCD-2345"))
        assertEquals("GRP-ABCD-2345", extractGroupJoinCode("abcd2345"))
        assertNull(extractGroupJoinCode("https://example.com/some/other/qr"))
        assertEquals("tok123", extractInviteToken("Create your account:\nhttps://sanka.doomtrain.org/invite/tok123\n\nOr enter code: SNK-AAAA-BBBB"))
    }

    @Test
    fun unauthorizedResponsesExplainSessionExpiryButKeepLoginErrors() {
        fun http401(withAuthHeader: Boolean, serverMessage: String): retrofit2.HttpException {
            val request = okhttp3.Request.Builder()
                .url("https://sanka.example.com/api/v1/groups")
                .apply { if (withAuthHeader) header("Authorization", "Bearer expired") }
                .build()
            val raw = okhttp3.Response.Builder()
                .request(request)
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(401)
                .message("Unauthorized")
                .build()
            val body = """{"error":"$serverMessage"}""".toResponseBody("application/json".toMediaType())
            return retrofit2.HttpException(retrofit2.Response.error<Any>(body, raw))
        }
        // A signed-in call that still fails after refresh means the session is gone, not that a code expired.
        assertEquals("Your session expired. Please sign in again.", http401(true, "invalid or expired token").apiMessage())
        // Sign-in failures keep the server's explanation.
        assertEquals("Invalid username or password", http401(false, "invalid username or password").apiMessage())
    }

    private fun msg(id: String, at: String, sender: String = "a") =
        ChatMessageDto(id = id, threadId = "t", senderId = sender, body = id, createdAt = at)

    @Test
    fun versionsAreOptionalAndHiddenWhenSharingIsPaused() {
        val member = Json.decodeFromString<GroupMemberDto>(
            """{"user_id":"a","username":"alex","display_name":"Alex","app_version":" v1.2.3 ","sharing_enabled":false}"""
        )
        assertNull(appVersionLabel(member.appVersion, member.sharingEnabled))
        assertEquals("Sanka v1.2.3", appVersionLabel(member.appVersion, true))
        assertNull(appVersionLabel("", true))
        assertNull(appVersionLabel(null, true))
    }

    @Test
    fun appVersionBadgeAndResolvedAppVersionWorkEvenWhenSharingIsPaused() {
        assertEquals("v0.1.33", appVersionBadge("0.1.33"))
        assertEquals("v1.2.3", appVersionBadge(" v1.2.3 "))
        assertEquals("v2.0.0", appVersionBadge("V2.0.0"))
        assertNull(appVersionBadge(""))
        assertNull(appVersionBadge("   "))
        assertNull(appVersionBadge(null))

        val paused = Json.decodeFromString<GroupMemberLiveDto>(
            """{"user_id":"a","username":"alex","display_name":"Alex","sharing_visible":false,"app_version":"0.1.34"}"""
        )
        assertEquals("0.1.34", paused.resolvedAppVersion)

        val fallbackToDevice = Json.decodeFromString<GroupMemberLiveDto>(
            """{"user_id":"b","username":"bea","display_name":"Bea","sharing_visible":true,"device":{"app_version":"0.1.32"}}"""
        )
        assertEquals("0.1.32", fallbackToDevice.resolvedAppVersion)

        val topLevelWins = Json.decodeFromString<GroupMemberLiveDto>(
            """{"user_id":"c","username":"cam","display_name":"Cam","sharing_visible":true,"app_version":"0.1.35","device":{"app_version":"0.1.31"}}"""
        )
        assertEquals("0.1.35", topLevelWins.resolvedAppVersion)

        val none = Json.decodeFromString<GroupMemberLiveDto>(
            """{"user_id":"d","username":"dan","display_name":"Dan","sharing_visible":false,"app_version":"  "}"""
        )
        assertNull(none.resolvedAppVersion)
    }

    @Test
    fun chatMessageSenderAvatarDecodesAndFallsBackFromEventSender() {
        val decoded = Json.decodeFromString<ChatMessageDto>(
            """{"id":"m1","thread_id":"t","sender_id":"u1","body":"hello",
                "sender_name":"Alex","sender_avatar_color":"#0D9488",
                "sender_avatar_url":"/api/v1/users/u1/avatar?v=5"}"""
        )
        assertEquals("#0D9488", decoded.senderAvatarColor)
        assertEquals("/api/v1/users/u1/avatar?v=5", decoded.senderAvatarUrl)

        // When WS event message lacks sender avatar fields, withMessage fills them from event.sender.
        val fallbackEvent = Json.decodeFromString<ChatMessageEvent>(
            """{"thread_id":"t","group_id":"g","group_name":"Family",
                "sender":{"user_id":"u1","display_name":"Alex","avatar_color":"#10B981","avatar_url":"/api/v1/users/u1/avatar?v=9"},
                "message":{"id":"m2","thread_id":"t","body":"Hey","sender_id":"u1"}}"""
        )
        val afterFallback = InboxState().withMessage(fallbackEvent, mine = false, viewing = false)
        val savedFallback = afterFallback.conversation("t").messages.single()
        assertEquals("#10B981", savedFallback.senderAvatarColor)
        assertEquals("/api/v1/users/u1/avatar?v=9", savedFallback.senderAvatarUrl)
        assertEquals("Alex", savedFallback.senderName)

        // Existing message avatar fields take precedence over event.sender.
        val explicitEvent = fallbackEvent.copy(
            message = decoded.copy(id = "m3")
        )
        val afterExplicit = InboxState().withMessage(explicitEvent, mine = false, viewing = false)
        val savedExplicit = afterExplicit.conversation("t").messages.single()
        assertEquals("#0D9488", savedExplicit.senderAvatarColor)
        assertEquals("/api/v1/users/u1/avatar?v=5", savedExplicit.senderAvatarUrl)

        // Mismatched event.sender (e.g. own message paired with peer) never overwrites avatar fields.
        val mismatchEvent = fallbackEvent.copy(
            message = ChatMessageDto(id = "m4", threadId = "t", senderId = "me", body = "Yo")
        )
        val afterMismatch = InboxState().withMessage(mismatchEvent, mine = true, viewing = true)
        val savedMismatch = afterMismatch.conversation("t").messages.single()
        assertNull(savedMismatch.senderAvatarColor)
        assertNull(savedMismatch.senderAvatarUrl)
    }

    @Test
    fun chatTargetsAreUnambiguousAndOpenTheInboxFromTheMap() {
        val json = Json { explicitNulls = false; encodeDefaults = true }
        assertEquals("""{"user_id":"p"}""", json.encodeToString(OpenChatRequest(userId = "p")))
        assertEquals("""{"group_id":"g"}""", json.encodeToString(OpenChatRequest(groupId = "g")))
        val old = json.decodeFromString<ChatThreadDto>("""{"id":"t","peer":{"user_id":"p"}}""")
        assertTrue(!old.isGroup && !old.muted)
        val showing = SankaUiState(
            activeTab = SankaTab.MAP, inboxSegment = InboxSegment.ALERTS, showAdminConsole = true, openingChatUserId = "p"
        ).showingChat(old.id)
        assertEquals(SankaTab.INBOX, showing.activeTab)
        assertEquals(InboxSegment.CHATS, showing.inboxSegment)
        assertEquals("t", showing.activeChatThreadId)
        assertTrue(!showing.showAdminConsole)
        assertNull(showing.openingChatUserId)
    }

    @Test
    fun liveGroupMessagesPreserveTheGroupPeerAndDeliverSilentlyWhileMuted() {
        val event = Json.decodeFromString<ChatMessageEvent>(
            """{"thread_id":"t","group_id":"g","group_name":"Family","muted":true,
                "sender":{"user_id":"a","display_name":"Alex"},
                "message":{"id":"m","thread_id":"t","body":"Hi","sender_id":"a"}}"""
        )
        val inbox = InboxState().withMessage(event, mine = false, viewing = false)
        val thread = inbox.threads.single()
        assertEquals("Family", thread.peer.displayName)
        assertEquals("g", thread.peer.userId)
        assertEquals("Alex: Hi", thread.preview("me"))
        assertEquals("Hi", inbox.conversation("t").messages.single().body)
        assertEquals(1, inbox.unreadChats)
        assertTrue(!thread.shouldAlert(null))
        val legacy = event.copy(message = event.message.copy(id = "next"), muted = null, groupId = null, groupName = null)
        val next = inbox.withMessage(legacy, mine = false, viewing = false)
        assertTrue(next.threads.single().muted && next.threads.single().isGroup)
        assertEquals(2, next.unreadChats)
        val unmuted = next.withMute(ChatMutedEvent("t", false)).threads.single()
        assertTrue(unmuted.shouldAlert(null))
        assertTrue(!unmuted.shouldAlert("t"))
        val dm = InboxState().withMessage(legacy, mine = false, viewing = false).withMute(ChatMutedEvent("t", true))
        assertTrue(!dm.threads.single().shouldAlert(null))
        assertEquals("Hi", dm.threads.single().preview("me"))
        assertEquals(1, dm.unreadChats)
    }

    @Test
    fun reactionsReplaceTheSnapshotAndTappingTheSameEmojiRemovesIt() {
        val message = msg("m", "2026-12-14T10:00:00Z")
        val thread = ChatThreadDto("t", ChatPeerDto("a"), lastMessage = message)
        val initial = InboxState(threads = listOf(thread), conversations = mapOf("t" to ChatConversationState(messages = listOf(message))))
        val event = Json.decodeFromString<ChatReactionEvent>(
            """{"thread_id":"t","message_id":"m","reactions":[{"user_id":"a","emoji":"👍"},{"user_id":"me","emoji":"👍"}]}"""
        )
        val reacted = initial.withReaction(event).withReaction(event)
        val shown = reacted.conversation("t").messages.single()
        assertEquals(2, shown.reactions?.size)
        assertEquals(shown, reacted.thread("t")?.lastMessage)
        assertEquals("", shown.toggleReaction("me", "👍"))
        assertEquals("❤️", shown.toggleReaction("me", "❤️"))
        assertEquals("👍", shown.toggleReaction("other", "👍"))
        val removed = reacted.withReaction(event.copy(reactions = emptyList()))
        assertTrue(removed.conversation("t").messages.single().reactions.orEmpty().isEmpty())
    }

    @Test
    fun clearingGroupHistoryKeepsTheGroupButMembershipLossDropsIt() {
        val message = msg("m", "2026-12-14T10:00:00Z")
        val group = ChatThreadDto("t", ChatPeerDto("g"), groupId = "g", lastMessage = message, unreadCount = 2, muted = true)
        val dm = ChatThreadDto("dm", ChatPeerDto("a"))
        val initial = InboxState(
            threads = listOf(group, dm),
            conversations = mapOf("t" to ChatConversationState(messages = listOf(message))),
            typingUntil = mapOf("t" to 10L)
        )
        val cleared = initial.withoutHistory("t", keepGroup = true)
        assertTrue(cleared.thread("t")?.muted == true)
        assertNull(cleared.thread("t")?.lastMessage)
        assertEquals(0, cleared.unreadChats)
        assertTrue(cleared.conversations.isEmpty())
        assertEquals(listOf(dm), cleared.withThreads(emptyList()).threads)
        val removed = initial.withThreads(emptyList())
        assertEquals(listOf(dm), removed.threads)
        assertTrue(removed.conversations.isEmpty() && removed.typingUntil.isEmpty())
        assertNull(removed.withoutHistory("dm", keepGroup = true).thread("dm"))
    }

    @Test
    fun chatMessagesMergeChronologicallyDespiteTrimmedFractions() {
        // Lexically "…05.1Z" sorts after "…05.12Z"; the merge must compare real instants.
        val existing = listOf(msg("m2", "2026-12-14T10:00:05.12Z"))
        val merged = mergeChatMessages(existing, listOf(msg("m1", "2026-12-14T10:00:05.1Z"), msg("m2", "2026-12-14T10:00:05.12Z")))
        assertEquals(listOf("m1", "m2"), merged.map { it.id })
        assertEquals(Instant.parse("2026-12-14T02:00:00Z"), parseServerInstant("2026-12-14T10:00:00+08:00"))
    }

    @Test
    fun chatReceiptsClustersAndDaySeparators() {
        val zone = ZoneId.of("UTC")
        val a = msg("a", "2026-12-14T10:00:00Z")
        val b = msg("b", "2026-12-14T10:03:00Z")
        val c = msg("c", "2026-12-14T10:30:00Z")
        val tomorrow = msg("d", "2026-12-15T08:00:00Z")
        assertTrue(isSameChatCluster(a, b))
        assertTrue(!isSameChatCluster(b, c))
        assertTrue(!isSameChatCluster(a, msg("x", "2026-12-14T10:01:00Z", sender = "b")))
        assertTrue(needsDaySeparator(null, a, zone))
        assertTrue(!needsDaySeparator(a, c, zone))
        assertTrue(needsDaySeparator(c, tomorrow, zone))
        assertTrue(isSeenByPeer(b, "2026-12-14T10:03:00.000001Z"))
        assertTrue(!isSeenByPeer(c, "2026-12-14T10:03:00Z"))
        assertTrue(!isSeenByPeer(c, null))
        val now = Instant.parse("2026-12-15T12:00:00Z")
        assertEquals("Today", chatDayLabel(Instant.parse("2026-12-15T01:00:00Z"), now, zone))
        assertEquals("Yesterday", chatDayLabel(Instant.parse("2026-12-14T23:00:00Z"), now, zone))
    }

    @Test
    fun memberPlacePrefersSmallestContainingBubble() {
        fun bubble(id: String, lat: Double, lng: Double, r: Double, active: Boolean = true) =
            BubbleDto(id = id, ownerUserId = "o", scope = "personal", name = id, centerLat = lat, centerLng = lng, radiusM = r, isActive = active)
        val home = bubble("Home", 14.6000, 120.9800, 120.0)
        val barangay = bubble("Barangay", 14.6000, 120.9800, 900.0)
        val paused = bubble("Paused", 14.6000, 120.9800, 50.0, active = false)
        assertEquals("Home", bubbleContaining(14.6005, 120.9800, listOf(barangay, home, paused))?.name)
        assertEquals("Barangay", bubbleContaining(14.6040, 120.9800, listOf(barangay, home))?.name)
        assertNull(bubbleContaining(14.7000, 120.9800, listOf(barangay, home)))
        assertEquals("Poblacion", shortPlaceName(" Poblacion ", "Makati", "Metro Manila", "NCR"))
        assertEquals("Makati", shortPlaceName(null, "Makati", null, "NCR"))
        assertNull(shortPlaceName("", null, " ", null))
    }

    @Test
    fun cellularGenerationLabels() {
        assertEquals("cellular_5g", CellularGeneration.classify(TelephonyManager.NETWORK_TYPE_LTE, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA))
        assertEquals("cellular_5g", CellularGeneration.classify(TelephonyManager.NETWORK_TYPE_NR))
        assertEquals("cellular_lte", CellularGeneration.classify(TelephonyManager.NETWORK_TYPE_LTE))
        assertEquals("cellular_3g", CellularGeneration.classify(TelephonyManager.NETWORK_TYPE_HSPAP))
        assertEquals("cellular_2g", CellularGeneration.classify(TelephonyManager.NETWORK_TYPE_EDGE))
        assertEquals("cellular", CellularGeneration.classify(TelephonyManager.NETWORK_TYPE_UNKNOWN))
    }

    @Test
    fun freshUiStateDefaultsToLightTheme() {
        val state = SankaUiState()
        assertEquals(ThemeMode.LIGHT, state.themeMode)
        assertEquals(TextSizePreference.SYSTEM, state.textSizePreference)
        assertEquals(1.30f, TextSizePreference.SYSTEM.resolveFontScale(1.30f), 1e-4f)
        assertEquals(1.00f, TextSizePreference.DEFAULT.resolveFontScale(1.30f), 1e-4f)
        assertEquals(1.18f, TextSizePreference.LARGE.resolveFontScale(1.00f), 1e-4f)
        assertEquals(1.38f, TextSizePreference.EXTRA_LARGE.resolveFontScale(1.00f), 1e-4f)
        assertEquals(false, state.showSetupWizard)
        assertEquals(0, state.setupWizardInitialStep)
    }

    @Test
    fun needsLocationRefreshRespectsThresholdsVisibilityPermissionAndSelf() {
        val now = Instant.parse("2026-12-21T01:30:00Z")
        val nowMs = now.toEpochMilli()

        fun member(
            id: String = "peer",
            sharing: Boolean = true,
            perm: String? = "always",
            ageSec: Long? = 180L
        ) = GroupMemberLiveDto(
            userId = id,
            username = id,
            displayName = id,
            sharingVisible = sharing,
            location = ageSec?.let {
                LiveLocationDto(
                    latitude = 14.6,
                    longitude = 120.98,
                    recordedAt = now.minusSeconds(it).toString()
                )
            },
            device = perm?.let { DeviceStatus(locationPermission = it) }
        )

        // Map trigger: stale >= 120s refreshes, < 120s does not.
        assertTrue(needsLocationRefresh(member(ageSec = 125L), "me", "map", nowMs = nowMs))
        assertFalse(needsLocationRefresh(member(ageSec = 90L), "me", "map", nowMs = nowMs))

        // Member & manual triggers: stale >= 30s refreshes, < 30s does not.
        assertTrue(needsLocationRefresh(member(ageSec = 35L), "me", "member", targetMemberId = "peer", nowMs = nowMs))
        assertFalse(needsLocationRefresh(member(ageSec = 20L), "me", "member", targetMemberId = "peer", nowMs = nowMs))
        assertTrue(needsLocationRefresh(member(ageSec = 35L), "me", "manual", nowMs = nowMs))
        assertFalse(needsLocationRefresh(member(ageSec = 15L), "me", "manual", nowMs = nowMs))

        // Missing location triggers refresh when eligible.
        assertTrue(needsLocationRefresh(member(ageSec = null), "me", "map", nowMs = nowMs))

        // Ignores self, paused sharing, non-always permission, missing device, and non-matching targetMemberId.
        assertFalse(needsLocationRefresh(member(id = "me", ageSec = 300L), "me", "map", nowMs = nowMs))
        assertFalse(needsLocationRefresh(member(sharing = false, ageSec = 300L), "me", "manual", nowMs = nowMs))
        assertFalse(needsLocationRefresh(member(perm = "when_in_use", ageSec = 300L), "me", "manual", nowMs = nowMs))
        assertFalse(needsLocationRefresh(member(perm = null, ageSec = 300L), "me", "manual", nowMs = nowMs))
        assertFalse(needsLocationRefresh(member(id = "other", ageSec = 300L), "me", "member", targetMemberId = "peer", nowMs = nowMs))

        // JSON model serialization/deserialization for refresh support.
        val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
        val live = json.decodeFromString<GroupLiveResponse>("""{"group_id":"g1","members":[],"supports_location_refresh":true}""")
        assertTrue(live.supportsLocationRefresh)
        val liveLegacy = json.decodeFromString<GroupLiveResponse>("""{"group_id":"g1","members":[]}""")
        assertFalse(liveLegacy.supportsLocationRefresh)
        assertEquals("""{"trigger":"map"}""", json.encodeToString(LocationRefreshRequest("map")))
        assertEquals("""{"trigger":"member","member_id":"u1"}""", json.encodeToString(LocationRefreshRequest("member", "u1")))
    }

    @Test
    fun anchoredChatActionOverlayStaysPinnedAroundBubbleAndAboveKeyboard() {
        val container = IntSize(400, 800)
        val panel = IntSize(260, 190)
        val margin = 12
        val gap = 12

        // Middle outgoing bubble: panel sits directly below, aligned to bubble right edge.
        val midMine = computeChatActionPanelOffset(
            anchor = Rect(200f, 250f, 380f, 310f),
            containerSize = container,
            panelSize = panel,
            alignEnd = true,
            marginPx = margin,
            gapPx = gap
        )
        assertEquals(IntOffset(120, 322), midMine)

        // Incoming bubble above an open keyboard (bottomInsetPx = 300): flips above bubble so it stays above the IME.
        val aboveKeyboard = computeChatActionPanelOffset(
            anchor = Rect(40f, 380f, 220f, 440f),
            containerSize = container,
            panelSize = panel,
            alignEnd = false,
            marginPx = margin,
            gapPx = gap,
            bottomInsetPx = 300
        )
        assertEquals(IntOffset(40, 178), aboveKeyboard)

        // Incoming bubble near left & top edge: placed below and clamped inside horizontal margin.
        val topLeft = computeChatActionPanelOffset(
            anchor = Rect(4f, 40f, 180f, 90f),
            containerSize = container,
            panelSize = panel,
            alignEnd = false,
            marginPx = margin,
            gapPx = gap,
            topInsetPx = 24
        )
        assertEquals(IntOffset(12, 102), topLeft)
    }

    @Test
    fun chatMessageDecodesReplyAndLocation() {
        val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
        val raw = """
            {
              "id": "m2",
              "thread_id": "t1",
              "sender_id": "u1",
              "body": "Meet here!",
              "reply_to_id": "m1",
              "reply_to": {
                "id": "m1",
                "sender_id": "u2",
                "sender_name": "Ana",
                "body": "",
                "has_location": true
              },
              "location": {
                "latitude": 14.5547,
                "longitude": 121.0244,
                "label": "Ayala Triangle"
              }
            }
        """.trimIndent()
        val msg = json.decodeFromString<ChatMessageDto>(raw)
        assertEquals("m1", msg.replyToId)
        assertEquals("Ana", msg.replyTo?.senderName)
        assertTrue(msg.replyTo?.hasLocation == true)
        assertEquals(14.5547, msg.location?.latitude ?: 0.0, 1e-6)
        assertEquals(121.0244, msg.location?.longitude ?: 0.0, 1e-6)
        assertEquals("Ayala Triangle", msg.location?.label)
    }

    @Test
    fun chatThreadPreviewFormatsLocationOnlyMessagesForDmAndGroup() {
        val peer = ChatPeerDto(userId = "u2", username = "ana", displayName = "Ana")
        val unnamedLoc = ChatLocationDto(latitude = 14.6, longitude = 120.98)
        val labeledLoc = ChatLocationDto(latitude = 14.55, longitude = 121.02, label = "BGC High Street")

        val dmIncomingUnnamed = ChatThreadDto(
            id = "dm1",
            peer = peer,
            lastMessage = ChatMessageDto(id = "m1", threadId = "dm1", senderId = "u2", body = "", location = unnamedLoc)
        )
        assertEquals("📍 Shared location", dmIncomingUnnamed.preview("me"))

        val dmMineLabeled = ChatThreadDto(
            id = "dm1",
            peer = peer,
            lastMessage = ChatMessageDto(id = "m2", threadId = "dm1", senderId = "me", body = "", location = labeledLoc)
        )
        assertEquals("You: 📍 BGC High Street", dmMineLabeled.preview("me"))

        val groupIncomingLabeled = ChatThreadDto(
            id = "g1",
            peer = ChatPeerDto(userId = "grp", displayName = "Family"),
            groupId = "grp",
            lastMessage = ChatMessageDto(id = "m3", threadId = "g1", senderId = "u2", senderName = "Ana", body = "", location = labeledLoc)
        )
        assertEquals("Ana: 📍 BGC High Street", groupIncomingLabeled.preview("me"))

        val groupIncomingUnnamed = ChatThreadDto(
            id = "g1",
            peer = ChatPeerDto(userId = "grp", displayName = "Family"),
            groupId = "grp",
            lastMessage = ChatMessageDto(id = "m4", threadId = "g1", senderId = "u2", senderName = "Ana", body = "", location = unnamedLoc)
        )
        assertEquals("Ana: 📍 Shared location", groupIncomingUnnamed.preview("me"))
    }

    @Test
    fun sendChatMessageRequestSerializesReplyAndLocation() {
        val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
        val req = SendChatMessageRequest(
            body = "",
            clientId = "cid-1",
            replyToId = "m1",
            location = ChatLocationDto(latitude = 14.5547, longitude = 121.0244, label = "Makati")
        )
        val encoded = json.encodeToString(req)
        val decoded = json.decodeFromString<SendChatMessageRequest>(encoded)
        assertEquals("", decoded.body)
        assertEquals("cid-1", decoded.clientId)
        assertEquals("m1", decoded.replyToId)
        assertEquals(ChatLocationDto(14.5547, 121.0244, "Makati"), decoded.location)
        assertTrue(encoded.contains("\"reply_to_id\":\"m1\""))
        assertTrue(encoded.contains("\"location\":{"))
    }

    @Test
    fun journeyReplayStartsWithOverviewIntroAndPreservesUserPinchZoom() {
        val seg = ActivitySegmentDto(
            activityType = "walking",
            startedAt = "2026-12-21T08:00:00Z",
            endedAt = "2026-12-21T08:10:00Z",
            durationSec = 600,
            distanceM = 750.0,
            avgSpeedMps = 1.25,
            maxSpeedMps = 1.6,
            isStop = false,
            centerLat = 14.5547,
            centerLng = 121.0244,
            points = listOf(
                PathCoordinateDto(14.5540, 121.0240, 1.2, "2026-12-21T08:00:00Z"),
                PathCoordinateDto(14.5555, 121.0250, 1.3, "2026-12-21T08:05:00Z"),
                PathCoordinateDto(14.5570, 121.0260, 1.2, "2026-12-21T08:10:00Z")
            )
        )
        val track = com.sanka.app.ui.history.ReplayTrack.fromSegments(listOf(seg))!!
        val controller = com.sanka.app.ui.history.JourneyReplayController()
        controller.load(track)
        assertFalse(controller.active)
        assertEquals(com.sanka.app.ui.history.ReplayIntroStage.NONE, controller.introStage)

        // 200 m radius (400 m diameter) fills the visible map width in dp.
        val z200 = com.sanka.app.ui.history.zoomForRadiusWidth(14.5547, radiusMeters = 200.0, mapWidthDp = 390.0)
        val metersAcross = (40_075_016.686 * kotlin.math.cos(Math.toRadians(14.5547)) / (512.0 * Math.pow(2.0, z200))) * 390.0
        assertEquals(400.0, metersAcross, 0.2)
        val wideOverview = com.sanka.app.ui.history.overviewCamera(
            points = listOf(14.540 to 121.010, 14.585 to 121.055),
            availWidthDp = 310.0,
            availHeightDp = 420.0,
            maxZoom = z200 - 0.7
        )
        assertTrue(wideOverview.zoom < z200 - 1.5)

        // Fresh start enters full-route overview before zooming in to follow.
        controller.togglePlay()
        assertTrue(controller.playing)
        assertTrue(controller.active)
        assertTrue(controller.follow)
        assertEquals(com.sanka.app.ui.history.ReplayIntroStage.OVERVIEW, controller.introStage)

        val playNano = controller.followActivatedNano
        assertTrue(playNano > 0L)

        // Manual zoom or scroll gesture cancels auto-follow and exits intro; Auto-Follow button re-activates it with a newer activation timestamp.
        controller.cancelFollowFromUserGesture()
        assertFalse(controller.follow)
        assertEquals(com.sanka.app.ui.history.ReplayIntroStage.NONE, controller.introStage)
        assertTrue(controller.playing)

        val prevRecenter = controller.recenterSeq
        controller.enableFollow()
        assertTrue(controller.follow)
        assertTrue(controller.followActivatedNano >= playNano)
        assertEquals(prevRecenter + 1, controller.recenterSeq)

        // Seeking mid-journey keeps playback state and stays out of intro.
        controller.seekTo(0.45f)
        assertTrue(controller.playing)
        assertEquals(com.sanka.app.ui.history.ReplayIntroStage.NONE, controller.introStage)

        // Stopping resets progress, intro stage, and follow.
        controller.stop()
        assertFalse(controller.playing)
        assertFalse(controller.active)
        assertTrue(controller.follow)
    }

    @Test
    fun locationPreviewCacheKeyMatchesBetweenComposerAndBubble() {
        val composerKey = com.sanka.app.ui.history.locationPreviewCacheKey(14.554701, 121.024402, 68, 68, dark = false)
        val bubbleKey = com.sanka.app.ui.history.locationPreviewCacheKey(14.554704, 121.024404, 68, 68, dark = false)
        val darkKey = com.sanka.app.ui.history.locationPreviewCacheKey(14.554701, 121.024402, 68, 68, dark = true)
        assertEquals("pin|14.55470,121.02440|68x68|l", composerKey)
        assertEquals(composerKey, bubbleKey)
        assertTrue(composerKey != darkKey)
    }

    @Test
    fun stagedLoaderStagesAndUnknownActivityReasonsAreClear() {
        assertEquals(SankaLoadingStage.SPINNER, resolveLoadingStage(0))
        assertEquals(SankaLoadingStage.SPINNER, resolveLoadingStage(7))
        assertEquals(SankaLoadingStage.STILL_TRYING, resolveLoadingStage(8))
        assertEquals(SankaLoadingStage.STILL_TRYING, resolveLoadingStage(14))
        assertEquals(SankaLoadingStage.TIMED_OUT, resolveLoadingStage(15))

        val noCheckIn = memberNoCheckInReason("Ana Cruz", null)
        assertEquals("Ana's phone hasn't checked in yet.", noCheckIn)
        val timedCheckIn = memberNoCheckInReason("Ana Cruz", "2026-12-26T09:12:00Z")
        assertTrue(timedCheckIn.startsWith("Ana's phone hasn't checked in since "))

        val now = Instant.parse("2026-12-26T09:20:00Z")
        val freshWalk = LiveLocationDto(14.6, 121.0, activityType = "walking", recordedAt = "2026-12-26T09:19:30Z")
        val staleWalk = LiveLocationDto(14.6, 121.0, activityType = "walking", recordedAt = "2026-12-26T09:15:00Z")
        val unknownAct = LiveLocationDto(14.6, 121.0, activityType = "unknown", recordedAt = "2026-12-26T09:19:45Z")
        assertEquals("walking", freshWalk.displayActivity(now.toEpochMilli()))
        assertEquals("unknown", staleWalk.displayActivity(now.toEpochMilli()))
        assertEquals("unknown", unknownAct.displayActivity(now.toEpochMilli()))
        assertTrue(unknownActivityReason("Ana Cruz", staleWalk, now).contains("5 min ago"))
        assertTrue(unknownActivityReason("Ana Cruz", unknownAct, now).contains("Physical Activity"))
    }

    @Test
    fun sharingStatusHierarchyAndLivePauseCountdownFormatting() {
        val now = Instant.parse("2026-12-26T10:00:00Z")
        val futurePause = "2026-12-26T11:30:45Z" // 1h 30m 45s left
        val expiredPause = "2026-12-26T09:55:00Z"
        val groups = listOf(
            GroupDto(id = "g1", name = "Family", mySharingEnabled = true),
            GroupDto(id = "g2", name = "Friends", mySharingEnabled = false)
        )
        val allOffGroups = listOf(GroupDto(id = "g1", name = "Family", mySharingEnabled = false))

        // 1. Indefinite global pause overrides timed pause, GPS, and group switches.
        val pausedIndef = UserDto(id = "u1", username = "ana", displayName = "Ana", globalSharingEnabled = false, sharingPausedUntil = futurePause)
        val sIndef = SharingStatusHelper.resolve(pausedIndef, trackingEnabled = true, groups = groups, now = now)
        assertEquals(SharingEffectiveState.PausedIndefinitely, sIndef)
        assertTrue(sIndef.isGloballyPaused)
        assertEquals("Paused", SharingStatusHelper.mapPillTitle(sIndef))

        // 2. Active timed pause overrides GPS and group switches and computes exact remaining seconds.
        val pausedTemp = UserDto(id = "u1", username = "ana", displayName = "Ana", globalSharingEnabled = true, sharingPausedUntil = futurePause)
        val sTemp = SharingStatusHelper.resolve(pausedTemp, trackingEnabled = false, groups = groups, now = now)
        assertTrue(sTemp is SharingEffectiveState.PausedTemporarily)
        assertEquals(5445, (sTemp as SharingEffectiveState.PausedTemporarily).remainingSeconds)
        assertEquals("Paused · 1h 30m", SharingStatusHelper.mapPillTitle(sTemp))

        // 3. Expired pause falls through to GPS off.
        val activeUser = UserDto(id = "u1", username = "ana", displayName = "Ana", globalSharingEnabled = true, sharingPausedUntil = expiredPause)
        val sGpsOff = SharingStatusHelper.resolve(activeUser, trackingEnabled = false, groups = groups, now = now)
        assertEquals(SharingEffectiveState.GpsOff(enabledGroups = 1, totalGroups = 2), sGpsOff)
        assertEquals("GPS off", SharingStatusHelper.mapPillTitle(sGpsOff))

        // 4. GPS on but every group switch off -> NoGroupsEnabled.
        val sNoGroups = SharingStatusHelper.resolve(activeUser, trackingEnabled = true, groups = allOffGroups, now = now)
        assertEquals(SharingEffectiveState.NoGroupsEnabled(totalGroups = 1), sNoGroups)
        assertEquals("Not shared", SharingStatusHelper.mapPillTitle(sNoGroups))

        // 5. Everything enabled -> SharingLive with exact enabled count.
        val sLive = SharingStatusHelper.resolve(activeUser, trackingEnabled = true, groups = groups, now = now)
        assertEquals(SharingEffectiveState.SharingLive(enabledGroups = 1, totalGroups = 2), sLive)
        assertEquals("Sharing", SharingStatusHelper.mapPillTitle(sLive))

        // Countdown formatting covers hours, minutes+seconds, and sub-minute values.
        assertEquals("4h", SharingStatusHelper.detailedCountdown(14400))
        assertEquals("3h 59m", SharingStatusHelper.detailedCountdown(14340))
        assertEquals("58m 05s", SharingStatusHelper.detailedCountdown(3485))
        assertEquals("42s", SharingStatusHelper.detailedCountdown(42))
        assertEquals("58m", SharingStatusHelper.compactCountdown(3485))
        assertEquals("<1m", SharingStatusHelper.compactCountdown(42))

        // 4-tab navigation excludes standalone Bubbles & Admin tabs.
        assertEquals(listOf(SankaTab.MAP, SankaTab.GROUPS, SankaTab.INBOX, SankaTab.SETTINGS), SankaTab.consumerTabs)

        // All journeys start collapsed by default; only explicit toggle or selection expands them.
        assertFalse(com.sanka.app.ui.history.isJourneyCardExpanded("j-latest", null, emptySet()))
        assertTrue(com.sanka.app.ui.history.isJourneyCardExpanded("j-latest", null, setOf("j-latest")))
        assertTrue(com.sanka.app.ui.history.isJourneyCardExpanded("j-latest", "j-latest", emptySet()))

        // Liquid Glass defaults to enabled; turning it off switches to pure Material 3 state cleanly.
        assertTrue(com.sanka.app.ui.SankaUiState().liquidGlassEnabled)
        assertFalse(com.sanka.app.ui.SankaUiState(liquidGlassEnabled = false).liquidGlassEnabled)

        // Liquid Glass styles stay sheer (<= 26% light, <= 10% subtle white frost in dark mode).
        val lightControls = com.sanka.app.ui.components.glassStyle(darkTheme = false)
        val darkControls = com.sanka.app.ui.components.glassStyle(darkTheme = true)
        val lightBar = com.sanka.app.ui.components.liquidGlassBarStyle(darkTheme = false)
        val darkBar = com.sanka.app.ui.components.liquidGlassBarStyle(darkTheme = true)
        assertTrue(lightControls.tints.last().color.alpha <= 0.25f)
        assertTrue(darkControls.tints.last().color.alpha in 0.05f..0.10f)
        assertTrue(darkControls.tints.last().color.red > 0.9f && darkControls.tints.last().color.blue > 0.9f)
        assertTrue(lightBar.tints.last().color.alpha <= 0.28f)
        assertTrue(darkBar.tints.last().color.alpha in 0.06f..0.12f)
        assertTrue(darkBar.tints.last().color.red > 0.9f && darkBar.tints.last().color.blue > 0.9f)

        // Specific "no location" reasons distinguish permission, GPS off, paused, while-using, offline, and never-opened.
        fun mkMember(visible: Boolean, dev: DeviceStatus? = null) = GroupMemberLiveDto(
            userId = "u2", username = "ana", displayName = "Ana Cruz", avatarColor = "#448AFF",
            role = "member", sharingVisible = visible, location = null, device = dev
        )
        fun mkDev(perm: String, net: String) = DeviceStatus(
            userId = "u2", deviceId = "d1", deviceModel = "Pixel", osName = "Android", osVersion = "15",
            appVersion = "0.1.69", batteryLevel = 80, isCharging = false, lowPowerMode = false,
            networkType = net, locationPermission = perm
        )
        assertEquals("Sharing paused", com.sanka.app.ui.maphub.noLocationReason(mkMember(false)))
        assertEquals("This phone's GPS is off", com.sanka.app.ui.maphub.noLocationReason(mkMember(true), isSelf = true, selfTrackingEnabled = false))
        assertEquals("Location permission is off", com.sanka.app.ui.maphub.noLocationReason(mkMember(true), isSelf = true, selfPermissionDenied = true))
        assertEquals("Your sharing is paused", com.sanka.app.ui.maphub.noLocationReason(mkMember(true), isSelf = true, selfGloballyPaused = true))
        assertEquals("Waiting for GPS fix…", com.sanka.app.ui.maphub.noLocationReason(mkMember(true), isSelf = true))
        assertEquals("Ana hasn't opened Sanka yet", com.sanka.app.ui.maphub.noLocationReason(mkMember(true)))
        assertEquals("Location access off on Ana's phone", com.sanka.app.ui.maphub.noLocationReason(mkMember(true, mkDev("denied", "wifi"))))
        assertEquals("Ana only shares while app is open", com.sanka.app.ui.maphub.noLocationReason(mkMember(true, mkDev("when_in_use", "wifi"))))
        assertEquals("Ana's phone is offline", com.sanka.app.ui.maphub.noLocationReason(mkMember(true, mkDev("always", "offline"))))
        assertEquals("Waiting for GPS from Ana's phone", com.sanka.app.ui.maphub.noLocationReason(mkMember(true, mkDev("always", "wifi"))))
    }

    @Test
    fun appIconPresetsDefaultToCoralAndRoundTripCleanly() {
        val defaultState = com.sanka.app.ui.SankaUiState()
        assertEquals(com.sanka.app.ui.theme.SankaAppIconPreset.CORAL, defaultState.appIconPreset)
        assertEquals(com.sanka.app.ui.theme.SankaAppIconPreset.CORAL, com.sanka.app.ui.theme.SankaAppIconPreset.fromId(null))
        assertEquals(com.sanka.app.ui.theme.SankaAppIconPreset.CORAL, com.sanka.app.ui.theme.SankaAppIconPreset.fromId("unknown"))

        val ids = com.sanka.app.ui.theme.SankaAppIconPreset.entries.map { it.id }.toSet()
        val aliases = com.sanka.app.ui.theme.SankaAppIconPreset.entries.flatMap { preset ->
            com.sanka.app.ui.theme.SankaAppIconAppearance.entries.map { mode -> preset.aliasNameFor(mode) }
        }.toSet()
        assertEquals(8, ids.size)
        assertEquals(24, aliases.size)
        assertEquals(com.sanka.app.ui.theme.SankaAppIconAppearance.AUTO, defaultState.appIconAppearance)
        assertTrue(com.sanka.app.ui.theme.SankaAppIconAppearance.DARK.resolvedDark(systemDark = false))
        assertFalse(com.sanka.app.ui.theme.SankaAppIconAppearance.LIGHT.resolvedDark(systemDark = true))
        assertTrue(com.sanka.app.ui.theme.SankaAppIconAppearance.AUTO.resolvedDark(systemDark = true))
        com.sanka.app.ui.theme.SankaAppIconPreset.entries.forEach { preset ->
            assertEquals(preset, com.sanka.app.ui.theme.SankaAppIconPreset.fromId(preset.id))
            assertTrue(preset.aliasSimpleName.startsWith("Launcher"))
        }
    }

    @Test
    fun subscriptionTiersAndSelfHostedFlagEnforceFreePlusProRules() {
        assertFalse(com.sanka.app.ui.components.SankaFeatureFlags.allowSelfHostedServer)
        assertTrue(com.sanka.app.ui.theme.SankaAppIconPreset.CORAL.isFreeIcon)

        val me = UserDto(id = "u1", username = "me", displayName = "Me")
        val oneGroup = listOf(GroupDto(id = "g1", name = "Family"))
        val oneBubble = listOf(BubbleDto(id = "b1", ownerUserId = "u1", name = "Home", scope = "personal", centerLat = 14.5, centerLng = 121.0, radiusM = 150.0))
        val fiveBubbles = (1..5).map { i -> BubbleDto(id = "b$i", ownerUserId = "u1", name = "P$i", scope = "personal", centerLat = 14.5, centerLng = 121.0, radiusM = 150.0) }

        val freeEnt = EntitlementsDto(
            billingEnabled = true, tier = "free", tierDisplayName = "Free", isPro = false, isPlus = false, isFamilyPro = false,
            historyDays = 2, friendHistoryDays = 1, maxGroups = 1, maxBubbles = 1, circleMaxMembers = 10,
            canReplayOwn = true, canReplayFriends = false, replayDays = 2,
            canBatteryAlerts = false, canDrivingReports = false, canPrioritySos = false, canCustomIcons = false
        )
        val freeState = com.sanka.app.ui.SankaUiState(
            billingEnabled = true, currentUser = me, entitlements = freeEnt, groups = oneGroup, bubbles = oneBubble
        )
        assertFalse(freeState.canCreateMoreGroups)
        assertFalse(freeState.canCreateMoreBubbles)
        assertEquals(com.sanka.app.ui.components.SankaPaidTier.PLUS, freeState.requiredTierForMoreBubbles)
        assertTrue(freeState.canReplayJourney(isSelf = true, startedAtIso = Instant.now().minusSeconds(3600).toString()))
        assertFalse(freeState.canReplayJourney(isSelf = false, startedAtIso = Instant.now().minusSeconds(3600).toString()))
        assertTrue(freeState.canUseCustomIcon(com.sanka.app.ui.theme.SankaAppIconPreset.CORAL))
        assertTrue(freeState.canUseCustomIcon(com.sanka.app.ui.theme.SankaAppIconPreset.GREEN))
        assertFalse(freeState.canUseCustomIcon(com.sanka.app.ui.theme.SankaAppIconPreset.BLUE))
        assertFalse(freeState.canUseBatteryAlerts)
        assertFalse(freeState.canUseDrivingReports)

        val plusEnt = EntitlementsDto(
            billingEnabled = true, tier = "pro_individual", tierDisplayName = "Sanka Plus", isPro = true, isPlus = true, isFamilyPro = false,
            historyDays = 30, friendHistoryDays = 30, maxGroups = 0, maxBubbles = 5, circleMaxMembers = 10,
            canReplayOwn = true, canReplayFriends = true, replayDays = 30,
            canBatteryAlerts = true, canDrivingReports = false, canPrioritySos = true, canCustomIcons = true
        )
        val plusState = com.sanka.app.ui.SankaUiState(
            billingEnabled = true, currentUser = me, entitlements = plusEnt, groups = oneGroup, bubbles = fiveBubbles
        )
        assertTrue(plusState.canCreateMoreGroups)
        assertFalse(plusState.canCreateMoreBubbles)
        assertEquals(com.sanka.app.ui.components.SankaPaidTier.PRO, plusState.requiredTierForMoreBubbles)
        assertTrue(plusState.canReplayJourney(isSelf = false, startedAtIso = Instant.now().minusSeconds(86_400 * 10L).toString()))
        assertTrue(plusState.canUseBatteryAlerts)
        assertFalse(plusState.canUseDrivingReports)
        assertTrue(plusState.canUseCustomIcon(com.sanka.app.ui.theme.SankaAppIconPreset.PURPLE))

        val proEnt = EntitlementsDto(
            billingEnabled = true, tier = "pro_circle", tierDisplayName = "Sanka Pro", isPro = true, isPlus = true, isFamilyPro = true,
            historyDays = 90, friendHistoryDays = 90, maxGroups = 0, maxBubbles = 0, circleMaxMembers = 10,
            canReplayOwn = true, canReplayFriends = true, replayDays = 30,
            canBatteryAlerts = true, canDrivingReports = true, canPrioritySos = true, canCustomIcons = true
        )
        val proState = com.sanka.app.ui.SankaUiState(
            billingEnabled = true, currentUser = me, entitlements = proEnt, groups = oneGroup, bubbles = fiveBubbles
        )
        assertTrue(proState.canCreateMoreGroups)
        assertTrue(proState.canCreateMoreBubbles)
        assertTrue(proState.canUseDrivingReports)
        assertFalse(proState.canReplayJourney(isSelf = true, startedAtIso = Instant.now().minusSeconds(86_400 * 45L).toString()))
    }
}