package com.ogrin.app.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object AuthRoute

@Serializable
data object ChatsRoute

@Serializable
data class ChatDetailRoute(val conversationId: String)

@Serializable
data class GrinsRoute(val openComposer: Boolean = false)

@Serializable
data object SettingsHomeRoute

@Serializable
data class SettingsDetailRoute(val sectionId: String)
