package com.orchard.backend.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
@SerialName("com.orchard.backend.workspace.ConversationCommandReference")
data class ConversationCommandReference(
    val commandId: Long,
    val commandHash: String,
    val capabilityId: String,
)
