import test from "node:test";
import assert from "node:assert/strict";
import {
  TARGET_ORG_ID,
  parseVerifiedRole,
  evaluateMembershipRecords,
  verifyFirestoreMembership,
} from "../src/context/membershipVerifier.ts";

// Helper to create mock snapshot
function createMockSnap(data) {
  if (data === null || data === undefined) {
    return {
      exists: () => false,
      data: () => undefined,
    };
  }
  return {
    exists: () => true,
    data: () => ({ ...data }),
  };
}

test("SALZA STONE Web ERP — Phase 3C-5 Membership Authentication Suite", async (t) => {
  const OWNER_UID = "Zv0E1TRwjuY16x08CHCRXxpjI8F2";
  const OWNER_EMAIL = "hayatmines2020@gmail.com";

  await t.test("TEST 1: Valid owner membership (ADMIN + Root Owner)", async () => {
    const user = { uid: OWNER_UID, email: OWNER_EMAIL };

    const mockDocs = {
      [`organizations/${TARGET_ORG_ID}/members/${OWNER_UID}`]: createMockSnap({
        uid: OWNER_UID,
        email: OWNER_EMAIL,
        role: "ADMIN",
        isActive: true,
      }),
      [`organizations/${TARGET_ORG_ID}`]: createMockSnap({
        id: TARGET_ORG_ID,
        name: "SALZA STONE HQ",
        ownerUid: OWNER_UID,
        isActive: true,
      }),
    };

    const docReader = async (path) => mockDocs[path] || createMockSnap(null);

    const result = await verifyFirestoreMembership(user, null, docReader);

    assert.equal(result.status, "membership_verified");
    assert.equal(result.orgId, "salza_hq");
    assert.equal(result.role, "ADMIN");
    assert.equal(result.isRootOwner, true);
    assert.match(result.reason, /Active ADMIN and verified Root Owner of salza_hq/);
  });

  await t.test("TEST 1b: Email casing variations succeed (case-insensitive)", async () => {
    const user = { uid: OWNER_UID, email: "HayatMines2020@Gmail.COM" };

    const mockDocs = {
      [`organizations/${TARGET_ORG_ID}/members/${OWNER_UID}`]: createMockSnap({
        uid: OWNER_UID,
        email: "hayatmines2020@gmail.com",
        role: "ADMIN",
        isActive: true,
      }),
      [`organizations/${TARGET_ORG_ID}`]: createMockSnap({
        id: TARGET_ORG_ID,
        name: "SALZA STONE HQ",
        ownerUid: OWNER_UID,
        isActive: true,
      }),
    };

    const docReader = async (path) => mockDocs[path] || createMockSnap(null);

    const result = await verifyFirestoreMembership(user, null, docReader);

    assert.equal(result.status, "membership_verified");
    assert.equal(result.isRootOwner, true);
  });

  await t.test("TEST 2: Missing membership document returns pending_membership", async () => {
    const user = { uid: "stranger_uid_123", email: "stranger@gmail.com" };

    const docReader = async (_path) => createMockSnap(null);

    const result = await verifyFirestoreMembership(user, null, docReader);

    assert.equal(result.status, "pending_membership");
    assert.equal(result.orgId, null);
    assert.equal(result.role, null);
    assert.equal(result.isRootOwner, false);
    assert.match(result.reason, /No membership record found at organizations\/salza_hq\/members\/stranger_uid_123/);
  });

  await t.test("TEST 3: Inactive membership returns denied", async () => {
    const user = { uid: "deactivated_uid_456", email: "inactive@salzastone.com" };

    const mockDocs = {
      [`organizations/${TARGET_ORG_ID}/members/deactivated_uid_456`]: createMockSnap({
        uid: "deactivated_uid_456",
        email: "inactive@salzastone.com",
        role: "STAFF",
        isActive: false,
      }),
    };

    const docReader = async (path) => mockDocs[path] || createMockSnap(null);

    const result = await verifyFirestoreMembership(user, null, docReader);

    assert.equal(result.status, "denied");
    assert.equal(result.orgId, null);
    assert.equal(result.role, null);
    assert.equal(result.isRootOwner, false);
    assert.match(result.reason, /inactive \(isActive: false\)/);
  });

  await t.test("TEST 4: UID mismatch between auth and member doc returns denied", async () => {
    const user = { uid: "actual_auth_uid_789", email: "legit@salzastone.com" };

    const mockDocs = {
      [`organizations/${TARGET_ORG_ID}/members/actual_auth_uid_789`]: createMockSnap({
        uid: "spoofed_uid_999",
        email: "legit@salzastone.com",
        role: "MANAGER",
        isActive: true,
      }),
    };

    const docReader = async (path) => mockDocs[path] || createMockSnap(null);

    const result = await verifyFirestoreMembership(user, null, docReader);

    assert.equal(result.status, "denied");
    assert.equal(result.orgId, null);
    assert.equal(result.role, null);
    assert.equal(result.isRootOwner, false);
    assert.match(result.reason, /Membership UID mismatch/);
  });

  await t.test("TEST 5: Unrecognized membership role returns denied", async () => {
    const user = { uid: "user_with_bad_role", email: "badrole@salzastone.com" };

    const mockDocs = {
      [`organizations/${TARGET_ORG_ID}/members/user_with_bad_role`]: createMockSnap({
        uid: "user_with_bad_role",
        email: "badrole@salzastone.com",
        role: "SUPERUSER",
        isActive: true,
      }),
    };

    const docReader = async (path) => mockDocs[path] || createMockSnap(null);

    const result = await verifyFirestoreMembership(user, null, docReader);

    assert.equal(result.status, "denied");
    assert.equal(result.orgId, null);
    assert.equal(result.role, null);
    assert.equal(result.isRootOwner, false);
    assert.match(result.reason, /Unrecognized membership role 'SUPERUSER'/);
  });

  await t.test("TEST 6: Organization ownerUid mismatch for ADMIN returns denied", async () => {
    const user = { uid: "rogue_admin_uid", email: "rogue@salzastone.com" };

    const mockDocs = {
      [`organizations/${TARGET_ORG_ID}/members/rogue_admin_uid`]: createMockSnap({
        uid: "rogue_admin_uid",
        email: "rogue@salzastone.com",
        role: "ADMIN",
        isActive: true,
      }),
      [`organizations/${TARGET_ORG_ID}`]: createMockSnap({
        id: TARGET_ORG_ID,
        name: "SALZA STONE HQ",
        ownerUid: "actual_different_owner_uid",
        isActive: true,
      }),
    };

    const docReader = async (path) => mockDocs[path] || createMockSnap(null);

    const result = await verifyFirestoreMembership(user, null, docReader);

    assert.equal(result.status, "denied");
    assert.equal(result.orgId, null);
    assert.equal(result.role, null);
    assert.equal(result.isRootOwner, false);
    assert.match(result.reason, /Organization owner mismatch/);
  });

  await t.test("TEST 7: Firestore error or Permission Denied handled safely without leaking access", async () => {
    const user = { uid: OWNER_UID, email: OWNER_EMAIL };

    const docReader = async (_path) => {
      throw new Error("Missing or insufficient permissions.");
    };

    const result = await verifyFirestoreMembership(user, null, docReader);

    assert.equal(result.status, "denied");
    assert.equal(result.orgId, null);
    assert.equal(result.role, null);
    assert.equal(result.isRootOwner, false);
    assert.match(result.reason, /Firestore membership verification failed: Missing or insufficient permissions/);
  });

  await t.test("TEST 8: Valid STAFF membership grants verified access without root owner", async () => {
    const user = { uid: "staff_uid_001", email: "staff@salzastone.com" };

    const mockDocs = {
      [`organizations/${TARGET_ORG_ID}/members/staff_uid_001`]: createMockSnap({
        uid: "staff_uid_001",
        email: "staff@salzastone.com",
        role: "STAFF",
        isActive: true,
      }),
    };

    const docReader = async (path) => mockDocs[path] || createMockSnap(null);

    const result = await verifyFirestoreMembership(user, null, docReader);

    assert.equal(result.status, "membership_verified");
    assert.equal(result.orgId, "salza_hq");
    assert.equal(result.role, "STAFF");
    assert.equal(result.isRootOwner, false);
    assert.match(result.reason, /Active STAFF membership verified for salza_hq/);
  });

  await t.test("TEST 9: Null Firestore instance without docReader returns denied", async () => {
    const user = { uid: OWNER_UID, email: OWNER_EMAIL };

    const result = await verifyFirestoreMembership(user, null);

    assert.equal(result.status, "denied");
    assert.match(result.reason, /Firestore runtime is not configured or unavailable/);
  });
});
