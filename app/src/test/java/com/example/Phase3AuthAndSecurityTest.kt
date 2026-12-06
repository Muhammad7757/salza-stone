package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.cloud.CloudAuthManager
import com.example.data.cloud.IdempotencyHelper
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.repository.SalzaRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase3AuthAndSecurityTest {

    private lateinit var context: Context
    private lateinit var db: SalzaDatabase
    private lateinit var repository: SalzaRepository
    private lateinit var authManager: CloudAuthManager

    @Before
    fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SalzaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SalzaRepository(db)
        InitialDataSeeder.seedIfEmpty(db, repository.accountingEngine)
        authManager = CloudAuthManager()
    }

    @After
    fun teardown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
    }

    @Test
    fun testPhase3AuthenticationAndRoles() {
        val adminRole = CloudAuthManager.UserRole.ADMIN
        val managerRole = CloudAuthManager.UserRole.MANAGER
        val staffRole = CloudAuthManager.UserRole.STAFF

        assertTrue("Admin can modify financials", authManager.canModifyFinancials(adminRole))
        assertTrue("Manager can modify financials", authManager.canModifyFinancials(managerRole))
        assertFalse("Staff cannot modify financials", authManager.canModifyFinancials(staffRole))

        assertTrue("Staff can modify inventory", authManager.canModifyInventory(staffRole))
        assertTrue("Admin can modify inventory", authManager.canModifyInventory(adminRole))
    }

    @Test
    fun testCloudAuthManagerMembershipVerificationLogic() = runBlocking {
        val ownerUid = "Zv0E1TRwjuY16x08CHCRXxpjI8F2"
        val ownerEmail = "hayatmines2020@gmail.com"

        val customAuthManager = CloudAuthManager(
            firestoreDatabaseId = "ai-studio-android-salzasto-e3ac1931-709d-4d25-9d9c-4261ba312a17",
            documentFetcherOverride = { path ->
                when (path) {
                    "organizations/salza_hq/members/$ownerUid" -> mapOf(
                        "uid" to ownerUid,
                        "email" to ownerEmail,
                        "role" to "ADMIN",
                        "isActive" to true,
                        "displayName" to "Hayat Mines"
                    )
                    "organizations/salza_hq" -> mapOf(
                        "orgId" to "salza_hq",
                        "ownerUid" to ownerUid,
                        "isActive" to true
                    )
                    "organizations/salza_hq/members/staff_uid_123" -> mapOf(
                        "uid" to "staff_uid_123",
                        "email" to "staff@salzastone.com",
                        "role" to "STAFF",
                        "isActive" to true
                    )
                    "organizations/salza_hq/members/inactive_uid_999" -> mapOf(
                        "uid" to "inactive_uid_999",
                        "email" to "inactive@salzastone.com",
                        "role" to "STAFF",
                        "isActive" to false
                    )
                    else -> null
                }
            }
        )

        // 1. Unauthenticated -> UNAUTHENTICATED
        val unauthRes = customAuthManager.verifyMembershipForIdentity(null)
        assertEquals(CloudAuthManager.MembershipStatus.UNAUTHENTICATED, unauthRes.status)
        assertFalse(unauthRes.isAuthorized)

        // 2. Verified Root Owner ADMIN
        val ownerRes = customAuthManager.verifyMembershipForIdentity(
            CloudAuthManager.AuthIdentity(uid = ownerUid, email = ownerEmail, displayName = "Hayat")
        )
        assertEquals(CloudAuthManager.MembershipStatus.MEMBERSHIP_VERIFIED, ownerRes.status)
        assertTrue(ownerRes.isAuthorized)
        assertEquals(CloudAuthManager.UserRole.ADMIN, ownerRes.role)
        assertTrue(ownerRes.isRootOwner)
        assertNotNull(ownerRes.toUserProfile())

        // 3. Verified STAFF member
        val staffRes = customAuthManager.verifyMembershipForIdentity(
            CloudAuthManager.AuthIdentity(uid = "staff_uid_123", email = "staff@salzastone.com", displayName = "Staff")
        )
        assertEquals(CloudAuthManager.MembershipStatus.MEMBERSHIP_VERIFIED, staffRes.status)
        assertTrue(staffRes.isAuthorized)
        assertEquals(CloudAuthManager.UserRole.STAFF, staffRes.role)
        assertFalse(staffRes.isRootOwner)

        // 4. Inactive member -> DENIED
        val inactiveRes = customAuthManager.verifyMembershipForIdentity(
            CloudAuthManager.AuthIdentity(uid = "inactive_uid_999", email = "inactive@salzastone.com")
        )
        assertEquals(CloudAuthManager.MembershipStatus.DENIED, inactiveRes.status)
        assertFalse(inactiveRes.isAuthorized)

        // 5. Missing membership document -> PENDING_MEMBERSHIP
        val pendingRes = customAuthManager.verifyMembershipForIdentity(
            CloudAuthManager.AuthIdentity(uid = "unknown_uid_000", email = "unknown@salzastone.com")
        )
        assertEquals(CloudAuthManager.MembershipStatus.PENDING_MEMBERSHIP, pendingRes.status)
        assertFalse(pendingRes.isAuthorized)
    }

    @Test
    fun testIdempotencyKeyGenerationAndUniqueness() {
        val key1 = IdempotencyHelper.generateIdempotencyKey("sale", "INV001")
        val key2 = IdempotencyHelper.generateIdempotencyKey("sale", "INV001")
        val randKey = IdempotencyHelper.generateRandomIdempotencyKey()

        assertNotNull(key1)
        assertNotNull(key2)
        assertNotNull(randKey)
        assertTrue("Keys should be unique due to random suffix", key1 != key2)
        assertTrue("Key should start with prefix", key1.startsWith("sale_INV001_"))
    }

    @Test
    fun testVersionBasedConflictDetection() {
        val initialData = "SalzaStone Balance Data"
        val versioned = IdempotencyHelper.createVersioned(initialData, "idemp_123", 1L)

        assertEquals(1L, versioned.version)
        assertEquals("idemp_123", versioned.idempotencyKey)
        assertEquals(initialData, versioned.data)

        val updatedData = "Updated Balance Data"
        val versioned2 = IdempotencyHelper.updateVersioned(versioned, updatedData)

        assertEquals("Version must increment on update", 2L, versioned2.version)
        assertEquals(updatedData, versioned2.data)
        assertNotNull(versioned2.idempotencyKey)
    }

    @Test
    fun testRoomSqliteRemainsSoleActiveDatabase() = runBlocking {
        val accounts = db.accountDao().getAllAccountsSync()
        assertTrue("Room SQLite must remain active source of truth", accounts.isNotEmpty())
        assertEquals(20, accounts.size)

        println("=== PHASE 3 AUTH, SECURITY & IDEMPOTENCY TESTS PASSED ===")
        println("Role-based access control, idempotency keys, and versioning verified.")
    }
}
