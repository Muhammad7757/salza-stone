package com.example.data.cloud

import android.content.Context
import com.example.R
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Salza Stone ERP – Cloud Authentication & Organization Membership Manager (Phase 3C-10)
 *
 * Security invariants:
 * 1. Never hardcodes `orgId = "salza_hq"` or `role = UserRole.ADMIN` for authenticated users.
 * 2. Binds exclusively to the configured named Firestore database (`R.string.firestore_database_id`,
 *    defaulting to `ai-studio-android-salzasto-e3ac1931-709d-4d25-9d9c-4261ba312a17`) — never `(default)`.
 * 3. Verifies organization membership directly from:
 *    - `organizations/salza_hq/members/{uid}` (`uid`, `email`, `isActive == true`, `role`)
 *    - `organizations/salza_hq` (`ownerUid == uid` for root-owner verification when `role == ADMIN`)
 * 4. Fails closed on missing documents, UID/email mismatches, inactive flags, or network/permission errors.
 */
class CloudAuthManager(
    private val authOverride: FirebaseAuth? = null,
    private val firestoreOverride: FirebaseFirestore? = null,
    private val firestoreDatabaseId: String = DEFAULT_FIRESTORE_DATABASE_ID,
    private val documentFetcherOverride: (suspend (documentPath: String) -> Map<String, Any?>?)? = null,
    private val currentIdentityOverride: (() -> AuthIdentity?)? = null
) {

    companion object {
        const val TARGET_ORG_ID = "salza_hq"
        const val DEFAULT_FIRESTORE_DATABASE_ID =
            "ai-studio-android-salzasto-e3ac1931-709d-4d25-9d9c-4261ba312a17"

        fun fromContext(
            context: Context,
            authOverride: FirebaseAuth? = null,
            firestoreOverride: FirebaseFirestore? = null
        ): CloudAuthManager {
            val dbId = runCatching {
                context.getString(R.string.firestore_database_id).trim()
            }.getOrNull().takeUnless { it.isNullOrBlank() } ?: DEFAULT_FIRESTORE_DATABASE_ID
            return CloudAuthManager(
                authOverride = authOverride,
                firestoreOverride = firestoreOverride,
                firestoreDatabaseId = dbId
            )
        }
    }

    private val auth: FirebaseAuth?
        get() = authOverride ?: runCatching { FirebaseAuth.getInstance() }.getOrNull()

    private val firestore: FirebaseFirestore?
        get() {
            if (firestoreOverride != null) return firestoreOverride
            val cleanDbId = firestoreDatabaseId.trim()
            if (cleanDbId.isEmpty() || cleanDbId == "(default)") return null
            return runCatching { FirebaseFirestore.getInstance(cleanDbId) }.getOrNull()
        }

    enum class UserRole {
        ADMIN, MANAGER, STAFF;

        companion object {
            fun fromRaw(raw: Any?): UserRole? {
                val normalized = (raw as? String)?.trim()?.uppercase(Locale.US) ?: return null
                return entries.firstOrNull { it.name == normalized }
            }
        }
    }

    enum class MembershipStatus {
        UNAUTHENTICATED,
        PENDING_MEMBERSHIP,
        DENIED,
        MEMBERSHIP_VERIFIED
    }

    data class AuthIdentity(
        val uid: String,
        val email: String?,
        val displayName: String? = null
    )

    data class CloudMembershipResult(
        val status: MembershipStatus,
        val uid: String?,
        val email: String?,
        val orgId: String?,
        val role: UserRole?,
        val isRootOwner: Boolean = false,
        val isActive: Boolean = false,
        val displayName: String? = null,
        val reason: String,
        val firestoreDatabaseId: String = DEFAULT_FIRESTORE_DATABASE_ID
    ) {
        val isExpectedDatabase: Boolean
            get() = firestoreDatabaseId.trim() == DEFAULT_FIRESTORE_DATABASE_ID

        val isAuthorized: Boolean
            get() = status == MembershipStatus.MEMBERSHIP_VERIFIED &&
                orgId == TARGET_ORG_ID &&
                role != null &&
                isActive &&
                isExpectedDatabase

        val isAdminAuthorized: Boolean
            get() = isAuthorized && role == UserRole.ADMIN

        fun toUserProfile(): UserProfile? {
            val validUid = uid ?: return null
            val validOrgId = orgId ?: return null
            val validRole = role ?: return null
            if (!isAuthorized) return null
            return UserProfile(
                uid = validUid,
                email = email,
                displayName = displayName ?: "Salza User",
                orgId = validOrgId,
                role = validRole,
                isRootOwner = isRootOwner
            )
        }
    }

    data class UserProfile(
        val uid: String,
        val email: String?,
        val displayName: String?,
        val orgId: String,
        val role: UserRole,
        val isRootOwner: Boolean = false
    )

    fun getConfiguredDatabaseId(): String = firestoreDatabaseId

    fun isUsingExpectedNamedDatabase(): Boolean = firestoreDatabaseId.trim() == DEFAULT_FIRESTORE_DATABASE_ID

    fun getCurrentUser(): FirebaseUser? {
        return auth?.currentUser
    }

    fun getCurrentIdentity(): AuthIdentity? {
        currentIdentityOverride?.let { return it() }
        val user = auth?.currentUser ?: return null
        return AuthIdentity(
            uid = user.uid,
            email = user.email,
            displayName = user.displayName
        )
    }

    fun isUserAuthenticated(): Boolean {
        return getCurrentIdentity()?.uid?.isNotBlank() == true
    }

    /**
     * Resolves an already-verified membership result into a UserProfile, or null if not verified.
     * Never invents a default `salza_hq` or `ADMIN` fallback.
     */
    fun getUserProfile(verifiedMembership: CloudMembershipResult?): UserProfile? {
        return verifiedMembership?.toUserProfile()
    }

    /**
     * Verifies membership against `organizations/salza_hq/members/{uid}` and
     * `organizations/salza_hq` in the configured named Firestore database.
     */
    suspend fun verifyCurrentUserMembership(): CloudMembershipResult {
        val identity = getCurrentIdentity()
            ?: return CloudMembershipResult(
                status = MembershipStatus.UNAUTHENTICATED,
                uid = null,
                email = null,
                orgId = null,
                role = null,
                reason = "No authenticated Firebase user.",
                firestoreDatabaseId = firestoreDatabaseId
            )
        return verifyMembershipForIdentity(identity)
    }

    suspend fun verifyMembershipForIdentity(identity: AuthIdentity?): CloudMembershipResult {
        if (identity == null || identity.uid.isBlank()) {
            return CloudMembershipResult(
                status = MembershipStatus.UNAUTHENTICATED,
                uid = null,
                email = null,
                orgId = null,
                role = null,
                reason = "Authentication required before verifying organization membership.",
                firestoreDatabaseId = firestoreDatabaseId
            )
        }

        val uid = identity.uid.trim()
        val authEmail = identity.email?.trim()?.lowercase(Locale.US).orEmpty()
        if (authEmail.isEmpty()) {
            return CloudMembershipResult(
                status = MembershipStatus.DENIED,
                uid = uid,
                email = identity.email,
                orgId = null,
                role = null,
                reason = "Authenticated user does not expose a verified email address.",
                firestoreDatabaseId = firestoreDatabaseId
            )
        }

        val cleanDbId = firestoreDatabaseId.trim()
        if (cleanDbId.isBlank() || cleanDbId == "(default)" || cleanDbId != DEFAULT_FIRESTORE_DATABASE_ID) {
            return CloudMembershipResult(
                status = MembershipStatus.DENIED,
                uid = uid,
                email = identity.email,
                orgId = null,
                role = null,
                reason = "Firestore database mismatch: expected '$DEFAULT_FIRESTORE_DATABASE_ID' (got '$cleanDbId').",
                firestoreDatabaseId = firestoreDatabaseId
            )
        }

        val memberPath = "${FirestoreCollections.ORGANIZATIONS}/$TARGET_ORG_ID/members/$uid"
        val memberData = try {
            readDocumentData(memberPath)
        } catch (t: Throwable) {
            return CloudMembershipResult(
                status = MembershipStatus.DENIED,
                uid = uid,
                email = identity.email,
                orgId = null,
                role = null,
                reason = "Failed to read membership document ($memberPath): ${t.message ?: t::class.java.simpleName}",
                firestoreDatabaseId = cleanDbId
            )
        } ?: return CloudMembershipResult(
            status = MembershipStatus.PENDING_MEMBERSHIP,
            uid = uid,
            email = identity.email,
            orgId = null,
            role = null,
            reason = "No membership document found at $memberPath.",
            firestoreDatabaseId = cleanDbId
        )

        val docUid = (memberData["uid"] as? String)?.trim().orEmpty()
        if (docUid != uid) {
            return CloudMembershipResult(
                status = MembershipStatus.DENIED,
                uid = uid,
                email = identity.email,
                orgId = null,
                role = null,
                reason = "Membership document UID mismatch.",
                firestoreDatabaseId = cleanDbId
            )
        }

        val docEmail = (memberData["email"] as? String)?.trim()?.lowercase(Locale.US).orEmpty()
        if (docEmail.isEmpty() || docEmail != authEmail) {
            return CloudMembershipResult(
                status = MembershipStatus.DENIED,
                uid = uid,
                email = identity.email,
                orgId = null,
                role = null,
                reason = "Membership email does not match authenticated account email.",
                firestoreDatabaseId = cleanDbId
            )
        }

        val isActive = memberData["isActive"] as? Boolean ?: false
        if (!isActive) {
            return CloudMembershipResult(
                status = MembershipStatus.DENIED,
                uid = uid,
                email = identity.email,
                orgId = null,
                role = null,
                reason = "Membership account is inactive (`isActive != true`).",
                firestoreDatabaseId = cleanDbId
            )
        }

        val role = UserRole.fromRaw(memberData["role"])
            ?: return CloudMembershipResult(
                status = MembershipStatus.DENIED,
                uid = uid,
                email = identity.email,
                orgId = null,
                role = null,
                reason = "Unrecognized or missing membership role.",
                firestoreDatabaseId = cleanDbId
            )

        val resolvedDisplayName = (memberData["displayName"] as? String)?.takeIf { it.isNotBlank() }
            ?: identity.displayName
            ?: "Salza User"

        val orgPath = "${FirestoreCollections.ORGANIZATIONS}/$TARGET_ORG_ID"
        val orgData = try {
            readDocumentData(orgPath)
        } catch (t: Throwable) {
            return CloudMembershipResult(
                status = MembershipStatus.DENIED,
                uid = uid,
                email = identity.email,
                orgId = null,
                role = null,
                reason = "Failed to verify organization record ($orgPath): ${t.message ?: t::class.java.simpleName}",
                firestoreDatabaseId = cleanDbId
            )
        } ?: return CloudMembershipResult(
            status = MembershipStatus.DENIED,
            uid = uid,
            email = identity.email,
            orgId = null,
            role = null,
            reason = "Organization document $orgPath does not exist.",
            firestoreDatabaseId = cleanDbId
        )

        val orgDocId = (orgData["orgId"] as? String)?.trim().orEmpty()
        if (orgDocId.isNotEmpty() && orgDocId != TARGET_ORG_ID) {
            return CloudMembershipResult(
                status = MembershipStatus.DENIED,
                uid = uid,
                email = identity.email,
                orgId = null,
                role = null,
                reason = "Organization orgId mismatch ('$orgDocId' != '$TARGET_ORG_ID').",
                firestoreDatabaseId = cleanDbId
            )
        }

        val orgActive = orgData["isActive"] as? Boolean ?: true
        if (!orgActive) {
            return CloudMembershipResult(
                status = MembershipStatus.DENIED,
                uid = uid,
                email = identity.email,
                orgId = null,
                role = null,
                reason = "Organization $TARGET_ORG_ID is deactivated.",
                firestoreDatabaseId = cleanDbId
            )
        }

        val ownerUid = (orgData["ownerUid"] as? String)?.trim().orEmpty()
        val isRootOwner = role == UserRole.ADMIN && ownerUid.isNotEmpty() && ownerUid == uid

        return CloudMembershipResult(
            status = MembershipStatus.MEMBERSHIP_VERIFIED,
            uid = uid,
            email = identity.email,
            orgId = TARGET_ORG_ID,
            role = role,
            isRootOwner = isRootOwner,
            isActive = true,
            displayName = resolvedDisplayName,
            reason = if (isRootOwner) {
                "Verified ADMIN Root Owner of $TARGET_ORG_ID."
            } else {
                "Verified ${role.name} member of $TARGET_ORG_ID."
            },
            firestoreDatabaseId = cleanDbId
        )
    }

    private suspend fun readDocumentData(documentPath: String): Map<String, Any?>? {
        documentFetcherOverride?.let { fetcher ->
            return fetcher(documentPath)
        }
        val db = firestore
            ?: throw IllegalStateException("Named Firestore database '$firestoreDatabaseId' is unavailable.")
        val snapshot = withTimeout(15_000L) {
            suspendCancellableCoroutine { cont ->
                db.document(documentPath).get()
                    .addOnSuccessListener { doc ->
                        if (cont.isActive) cont.resume(doc)
                    }
                    .addOnFailureListener { exc ->
                        if (cont.isActive) cont.resumeWithException(exc)
                    }
            }
        }
        return if (snapshot.exists()) snapshot.data else null
    }

    fun isVerifiedAdmin(membership: CloudMembershipResult?): Boolean {
        return membership?.isAdminAuthorized == true
    }

    fun canModifyFinancials(role: UserRole): Boolean {
        return role == UserRole.ADMIN || role == UserRole.MANAGER
    }

    fun canModifyFinancials(membership: CloudMembershipResult?): Boolean {
        val role = membership?.takeIf { it.isAuthorized }?.role ?: return false
        return canModifyFinancials(role)
    }

    fun canModifyInventory(role: UserRole): Boolean {
        return role == UserRole.ADMIN || role == UserRole.MANAGER || role == UserRole.STAFF
    }

    fun canModifyInventory(membership: CloudMembershipResult?): Boolean {
        val role = membership?.takeIf { it.isAuthorized }?.role ?: return false
        return canModifyInventory(role)
    }
}
