package com.agon.app.data.cloud

import com.agon.app.data.InviteStatus
import com.agon.app.data.InviteType
import com.agon.app.data.Invitation
import com.agon.app.data.Organization
import com.agon.app.data.Role
import com.agon.app.data.Well

data class ServerInvitePreview(
    val inviteId: String,
    val codeHash: String,
    val workspaceId: String,
    val workspaceName: String,
    val orgId: String,
    val orgName: String,
    val wellId: String?,
    val wellName: String,
    val type: InviteType,
    val role: Role,
    val targetName: String,
    val status: InviteStatus,
    val expiresAt: Long,
    val failedAttempts: Int,
    val createdBy: String,
    val createdByName: String,
    val createdByUid: String,
    val allowedWellIds: List<String>,
    val allowedPermissions: List<String>,
    val phoneHashes: List<String>,
    val workspaceOwnerUid: String = ""
)

data class RemoteAcceptedInviteResult(
    val invite: Invitation,
    val orgSeed: Organization?,
    val wellSeed: Well?,
    val acceptedByUid: String,
    val phoneNormalized: String
)
