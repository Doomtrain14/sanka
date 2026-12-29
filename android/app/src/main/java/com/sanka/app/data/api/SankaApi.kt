package com.sanka.app.data.api

import com.sanka.app.data.model.*
import okhttp3.RequestBody
import retrofit2.http.*

interface SankaApi {
    @Headers("Cache-Control: no-cache")
    @GET("api/v1/system/status")
    suspend fun getSystemStatus(): SystemStatusResponse

    @POST("api/v1/auth/bootstrap-admin")
    suspend fun bootstrapAdmin(@Body body: BootstrapAdminRequest): TokenPairResponse

    @POST("api/v1/auth/register")
    suspend fun registerOpen(@Body body: RegisterOpenRequest): TokenPairResponse

    @POST("api/v1/auth/oauth")
    suspend fun signInWithOAuth(@Body body: OAuthSignInRequest): TokenPairResponse

    @GET("api/v1/invites/{token}/preview")
    suspend fun previewInvite(@Path("token") token: String): InvitePreviewResponse

    @POST("api/v1/auth/register-invite")
    suspend fun registerWithInvite(@Body body: RegisterInviteRequest): TokenPairResponse

    @POST("api/v1/auth/login")
    suspend fun login(@Body body: LoginRequest): TokenPairResponse

    @POST("api/v1/auth/refresh")
    suspend fun refresh(@Body body: RefreshRequest): TokenPairResponse

    @POST("api/v1/auth/logout")
    suspend fun logout(@Body body: Map<String, String>): StatusResponse

    @GET("api/v1/me")
    suspend fun getMe(): UserDto

    @HTTP(method = "DELETE", path = "api/v1/me", hasBody = true)
    suspend fun deleteAccount(@Body body: DeleteAccountRequest): StatusResponse

    @PATCH("api/v1/me/username")
    suspend fun changeUsername(@Body body: ChangeUsernameRequest): UserDto

    @PUT("api/v1/me/avatar")
    suspend fun uploadAvatar(@Body body: RequestBody): UserDto

    @DELETE("api/v1/me/avatar")
    suspend fun deleteAvatar(): UserDto

    @PATCH("api/v1/me/sharing")
    suspend fun updateGlobalSharing(@Body body: UpdateGlobalSharingRequest): UserDto

    @PUT("api/v1/me/device")
    suspend fun updateDevice(@Body body: DeviceStatus): DeviceStatus

    @PUT("api/v1/me/push-token")
    suspend fun registerPushToken(@Body body: PushTokenRequest): StatusResponse

    @PUT("api/v1/me/location-refresh")
    suspend fun registerLocationRefresh(@Body body: Map<String, String>): Map<String, Boolean>

    @HTTP(method = "DELETE", path = "api/v1/me/location-refresh", hasBody = true)
    suspend fun unregisterLocationRefresh(@Body body: Map<String, String>): Map<String, Boolean>

    @DELETE("api/v1/me/history")
    suspend fun deleteOwnHistory(@Query("before") before: String? = null): DeleteHistoryResponse

    // Admin (zero location visibility)
    @GET("api/v1/admin/overview")
    suspend fun adminOverview(): AdminOverviewResponse

    @GET("api/v1/admin/logs")
    suspend fun adminListLogs(@Query("limit") limit: Int = 60): AdminLogsResponse

    @DELETE("api/v1/admin/logs")
    suspend fun adminClearLogs(): ClearInvitesResponse

    @PATCH("api/v1/admin/settings")
    suspend fun adminUpdateSettings(@Body body: AdminUpdateSettingsRequest): StatusResponse

    @POST("api/v1/admin/invites")
    suspend fun adminCreateInvite(@Body body: CreateAdminInviteRequest): AdminInviteDto

    @GET("api/v1/admin/invites")
    suspend fun adminListInvites(): AdminInvitesListResponse

    @DELETE("api/v1/admin/invites/{id}")
    suspend fun adminDeleteInvite(@Path("id") id: String): StatusResponse

    @POST("api/v1/admin/invites/{id}/revoke")
    suspend fun adminRevokeInvite(@Path("id") id: String): StatusResponse

    /** scope = "inactive" (used, expired or revoked) or "all". */
    @DELETE("api/v1/admin/invites")
    suspend fun adminClearInvites(@Query("scope") scope: String): ClearInvitesResponse

    @GET("api/v1/admin/users")
    suspend fun adminListUsers(): AdminUsersListResponse

    @POST("api/v1/admin/users")
    suspend fun adminCreateUser(@Body body: AdminCreateUserRequest): AdminUserDto

    @PATCH("api/v1/admin/users/{id}")
    suspend fun adminSetUserActive(@Path("id") id: String, @Body body: SetUserActiveRequest): AdminUserDto

    @POST("api/v1/admin/users/{id}/password")
    suspend fun adminResetUserPassword(@Path("id") id: String, @Body body: AdminResetPasswordRequest): StatusResponse

    @POST("api/v1/admin/users/{id}/subscription")
    suspend fun adminSetUserSubscription(@Path("id") id: String, @Body body: AdminSetSubscriptionRequest): StatusResponse

    @DELETE("api/v1/admin/users/{id}")
    suspend fun adminDeleteUser(@Path("id") id: String): StatusResponse

    // Private Groups
    @GET("api/v1/groups")
    suspend fun listGroups(): GroupsListResponse

    @GET("api/v1/groups/{groupId}")
    suspend fun getGroupDetail(@Path("groupId") groupId: String): GroupDetailDto

    @POST("api/v1/groups")
    suspend fun createGroup(@Body body: CreateGroupRequest): GroupDto

    @PATCH("api/v1/groups/{groupId}")
    suspend fun updateGroup(@Path("groupId") groupId: String, @Body body: UpdateGroupRequest): GroupDetailDto

    @DELETE("api/v1/groups/{groupId}")
    suspend fun deleteGroup(@Path("groupId") groupId: String): StatusResponse

    @POST("api/v1/groups/{groupId}/invites")
    suspend fun inviteGroupMember(@Path("groupId") groupId: String, @Body body: InviteGroupMemberRequest): GroupInviteDto

    @GET("api/v1/me/group-invites")
    suspend fun listIncomingGroupInvites(): GroupInvitesListResponse

    @POST("api/v1/group-invites/{inviteId}/respond")
    suspend fun respondGroupInvite(@Path("inviteId") inviteId: String, @Body body: RespondGroupInviteRequest): StatusResponse

    @POST("api/v1/groups/join-code")
    suspend fun joinGroupByCode(@Body body: JoinGroupCodeRequest): GroupDetailDto

    @PATCH("api/v1/groups/{groupId}/my-settings")
    suspend fun updateMyGroupSharing(@Path("groupId") groupId: String, @Body body: UpdateGroupSharingRequest): StatusResponse

    @DELETE("api/v1/groups/{groupId}/members/{userId}")
    suspend fun removeGroupMember(@Path("groupId") groupId: String, @Path("userId") userId: String): StatusResponse

    // Locations & Activity Paths
    @POST("api/v1/locations/batch")
    suspend fun uploadLocationBatch(@Body body: LocationBatchRequest): LocationBatchResponse

    @GET("api/v1/groups/{groupId}/live")
    suspend fun getGroupLive(@Path("groupId") groupId: String): GroupLiveResponse

    @POST("api/v1/groups/{groupId}/refresh")
    suspend fun requestGroupRefresh(
        @Path("groupId") groupId: String,
        @Body body: LocationRefreshRequest
    ): Map<String, String>

    @GET("api/v1/groups/{groupId}/members/{userId}/history")
    suspend fun getMemberHistory(
        @Path("groupId") groupId: String,
        @Path("userId") userId: String,
        @Query("from") from: String,
        @Query("to") to: String
    ): MemberHistoryResponse

    // Bubble Map Spaces
    @GET("api/v1/bubbles")
    suspend fun listBubbles(): BubblesListResponse

    @POST("api/v1/bubbles")
    suspend fun createBubble(@Body body: CreateBubbleRequest): BubbleDto

    @POST("api/v1/places/lookup")
    suspend fun lookupPlaces(@Body body: PlaceLookupRequest): PlaceLookupResponse

    @GET("api/v1/groups/{groupId}/members/{userId}/encounters")
    suspend fun getMemberEncounters(@Path("groupId") groupId: String, @Path("userId") userId: String): EncounterStatsDto

    /** [from] and [to] are "lat,lng". */
    @GET("api/v1/routes/eta")
    suspend fun getRouteEta(@Query("from") from: String, @Query("to") to: String): RouteEtaDto

    @PATCH("api/v1/bubbles/{bubbleId}")
    suspend fun updateBubble(@Path("bubbleId") bubbleId: String, @Body body: UpdateBubbleRequest): BubbleDto

    @DELETE("api/v1/bubbles/{bubbleId}")
    suspend fun deleteBubble(@Path("bubbleId") bubbleId: String): StatusResponse

    @PUT("api/v1/bubbles/{bubbleId}/subscription")
    suspend fun updateBubbleSubscription(@Path("bubbleId") bubbleId: String, @Body body: BubbleSubscriptionRequest): StatusResponse

    @GET("api/v1/bubbles/events")
    suspend fun listBubbleEvents(@Query("limit") limit: Int = 50): BubbleEventsResponse

    // Notification inbox
    @GET("api/v1/notifications")
    suspend fun listNotifications(@Query("limit") limit: Int = 60): NotificationsListResponse

    @POST("api/v1/notifications/read")
    suspend fun markNotificationsRead(@Body body: MarkNotificationsReadRequest): UnreadCountResponse

    @DELETE("api/v1/notifications/{id}")
    suspend fun deleteNotification(@Path("id") id: String): UnreadCountResponse

    /** scope = "all" or "read". */
    @DELETE("api/v1/notifications")
    suspend fun clearNotifications(@Query("scope") scope: String): UnreadCountResponse

    // Direct and group chats
    @GET("api/v1/chats")
    suspend fun listChats(): ChatThreadsResponse

    @GET("api/v1/chats/contacts")
    suspend fun listChatContacts(): ChatContactsResponse

    @POST("api/v1/chats")
    suspend fun openChat(@Body body: OpenChatRequest): ChatThreadDto

    @GET("api/v1/chats/{threadId}")
    suspend fun getChat(@Path("threadId") threadId: String): ChatThreadDto

    @PUT("api/v1/chats/{threadId}/mute")
    suspend fun muteChat(@Path("threadId") threadId: String, @Body body: ChatMuteRequest): ChatMutedEvent

    /** Clears personal history. Group chats remain listed. */
    @DELETE("api/v1/chats/{threadId}")
    suspend fun clearChat(@Path("threadId") threadId: String): StatusResponse

    @GET("api/v1/chats/{threadId}/messages")
    suspend fun listChatMessages(
        @Path("threadId") threadId: String,
        @Query("limit") limit: Int = 80,
        @Query("before") before: String? = null,
        @Query("after") after: String? = null
    ): ChatMessagesResponse

    @POST("api/v1/chats/{threadId}/messages")
    suspend fun sendChatMessage(@Path("threadId") threadId: String, @Body body: SendChatMessageRequest): ChatMessageDto

    @DELETE("api/v1/chats/{threadId}/messages/{messageId}")
    suspend fun deleteChatMessage(@Path("threadId") threadId: String, @Path("messageId") messageId: String): StatusResponse

    @PUT("api/v1/chats/{threadId}/messages/{messageId}/reaction")
    suspend fun reactToChatMessage(
        @Path("threadId") threadId: String,
        @Path("messageId") messageId: String,
        @Body body: ChatReactionRequest
    ): ChatReactionEvent

    @POST("api/v1/chats/{threadId}/read")
    suspend fun markChatRead(@Path("threadId") threadId: String): ChatReadResponse

    @POST("api/v1/chats/{threadId}/typing")
    suspend fun sendChatTyping(@Path("threadId") threadId: String, @Body body: ChatTypingRequest): Map<String, Boolean>

    // Admin self-only fake location override
    @GET("api/v1/admin/my-location")
    suspend fun adminGetMyLocation(): AdminFakeLocationDto

    @PUT("api/v1/admin/my-location")
    suspend fun adminSetMyLocation(@Body body: SetAdminFakeLocationRequest): AdminFakeLocationDto

    @DELETE("api/v1/admin/my-location")
    suspend fun adminDeleteMyLocation(): AdminFakeLocationDto

    // Admin self-only fake journey simulation
    @GET("api/v1/admin/my-journey")
    suspend fun adminGetMyJourney(): AdminFakeJourneyDto

    @POST("api/v1/admin/my-journey/preview")
    suspend fun adminPreviewMyJourney(@Body body: StartAdminFakeJourneyRequest): FakeJourneyPreviewDto

    @POST("api/v1/admin/my-journey")
    suspend fun adminStartMyJourney(@Body body: StartAdminFakeJourneyRequest): AdminFakeJourneyDto

    @DELETE("api/v1/admin/my-journey")
    suspend fun adminStopMyJourney(@Query("resume_real_gps") resumeRealGps: Boolean = false): AdminFakeJourneyDto

    @GET("api/v1/places/search")
    suspend fun searchPlaces(
        @Query("q") query: String,
        @Query("lat") lat: Double? = null,
        @Query("lng") lng: Double? = null,
        @Query("limit") limit: Int = 6
    ): PlaceSearchResponse
}
