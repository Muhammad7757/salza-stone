import { doc, getDoc, type Firestore } from "firebase/firestore";
import type {
  OrganizationAuthorization,
  VerifiedUserRole,
} from "../types/erp";

export const TARGET_ORG_ID = "salza_hq";

export interface FirestoreDocSnapshot {
  exists(): boolean;
  data(): Record<string, unknown> | undefined;
}

export type FirestoreDocReader = (path: string) => Promise<FirestoreDocSnapshot>;

export function parseVerifiedRole(rawRole: unknown): VerifiedUserRole | null {
  if (rawRole === "ADMIN" || rawRole === "MANAGER" || rawRole === "STAFF") {
    return rawRole;
  }
  return null;
}

/**
 * Pure evaluation function for membership and organization records.
 * Verifies all security constraints deterministically without side effects.
 */
export function evaluateMembershipRecords(
  user: { uid: string; email: string | null },
  memberSnap: FirestoreDocSnapshot,
  orgSnap?: FirestoreDocSnapshot
): OrganizationAuthorization {
  // 4. Verify document exists
  if (!memberSnap.exists()) {
    return {
      status: "pending_membership",
      orgId: null,
      role: null,
      isRootOwner: false,
      reason: `No membership record found at organizations/${TARGET_ORG_ID}/members/${user.uid}. Access to ERP data remains blocked.`,
    };
  }

  const memberData = memberSnap.data() ?? {};

  // 4a. Verify uid matches user.uid
  if (memberData["uid"] !== user.uid) {
    return {
      status: "denied",
      orgId: null,
      role: null,
      isRootOwner: false,
      reason: `Membership UID mismatch: document lists '${String(memberData["uid"])}', authenticated user is '${user.uid}'.`,
    };
  }

  // 4b. Verify email matches the authenticated email (case-insensitive)
  const authEmail = (user.email ?? "").trim().toLowerCase();
  const docEmail = typeof memberData["email"] === "string" ? memberData["email"].trim().toLowerCase() : "";
  if (!authEmail || authEmail !== docEmail) {
    return {
      status: "denied",
      orgId: null,
      role: null,
      isRootOwner: false,
      reason: `Membership email mismatch: authenticated as '${user.email ?? "none"}', document lists '${String(memberData["email"])}'.`,
    };
  }

  // 4c. Verify isActive === true
  if (memberData["isActive"] !== true) {
    return {
      status: "denied",
      orgId: null,
      role: null,
      isRootOwner: false,
      reason: `Membership for ${user.email} in ${TARGET_ORG_ID} is inactive (isActive: false).`,
    };
  }

  // 4d. Verify role is a recognized role (ADMIN, MANAGER, STAFF)
  const role = parseVerifiedRole(memberData["role"]);
  if (!role) {
    return {
      status: "denied",
      orgId: null,
      role: null,
      isRootOwner: false,
      reason: `Unrecognized membership role '${String(memberData["role"])}'. Allowed roles: ADMIN, MANAGER, STAFF.`,
    };
  }

  // 5. For ADMIN, also verify organization document exists and ownerUid matches user.uid before granting root-owner status
  let isRootOwner = false;
  if (role === "ADMIN") {
    if (!orgSnap || !orgSnap.exists()) {
      return {
        status: "denied",
        orgId: null,
        role: null,
        isRootOwner: false,
        reason: `Organization document organizations/${TARGET_ORG_ID} not found. Root ownership cannot be verified.`,
      };
    }

    const orgData = orgSnap.data() ?? {};
    if (orgData["ownerUid"] !== user.uid) {
      return {
        status: "denied",
        orgId: null,
        role: null,
        isRootOwner: false,
        reason: `Organization owner mismatch: organizations/${TARGET_ORG_ID} ownerUid is '${String(orgData["ownerUid"])}', expected '${user.uid}'.`,
      };
    }

    isRootOwner = true;
  }

  return {
    status: "membership_verified",
    orgId: TARGET_ORG_ID,
    role,
    isRootOwner,
    reason: isRootOwner
      ? `Active ADMIN and verified Root Owner of ${TARGET_ORG_ID}.`
      : `Active ${role} membership verified for ${TARGET_ORG_ID}.`,
  };
}

/**
 * Reads Firestore documents and verifies membership for the authenticated user.
 * Supports direct Firestore instance or injected docReader for unit tests.
 */
export async function verifyFirestoreMembership(
  user: { uid: string; email: string | null },
  firestore: Firestore | null,
  docReader?: FirestoreDocReader
): Promise<OrganizationAuthorization> {
  if (!firestore && !docReader) {
    return {
      status: "denied",
      orgId: null,
      role: null,
      isRootOwner: false,
      reason: "Firestore runtime is not configured or unavailable.",
    };
  }

  let currentPath = `organizations/${TARGET_ORG_ID}/members/${user.uid}`;
  try {
    // 3. Read organizations/salza_hq/members/{user.uid}
    const memberSnap: FirestoreDocSnapshot = docReader
      ? await docReader(currentPath)
      : await (async () => {
          const memberDocRef = doc(firestore!, "organizations", TARGET_ORG_ID, "members", user.uid);
          const snap = await getDoc(memberDocRef);
          return {
            exists: () => snap.exists(),
            data: () => snap.data() as Record<string, unknown> | undefined,
          };
        })();

    if (!memberSnap.exists()) {
      return evaluateMembershipRecords(user, memberSnap);
    }

    const memberData = memberSnap.data() ?? {};
    const parsedRole = parseVerifiedRole(memberData["role"]);

    // If role is ADMIN, also fetch the organization document to verify root ownership
    let orgSnap: FirestoreDocSnapshot | undefined = undefined;
    if (parsedRole === "ADMIN") {
      currentPath = `organizations/${TARGET_ORG_ID}`;
      orgSnap = docReader
        ? await docReader(currentPath)
        : await (async () => {
            const orgDocRef = doc(firestore!, "organizations", TARGET_ORG_ID);
            const snap = await getDoc(orgDocRef);
            return {
              exists: () => snap.exists(),
              data: () => snap.data() as Record<string, unknown> | undefined,
            };
          })();
    }

    return evaluateMembershipRecords(user, memberSnap, orgSnap);
  } catch (error: unknown) {
    const message = error instanceof Error ? error.message : String(error);
    return {
      status: "denied",
      orgId: null,
      role: null,
      isRootOwner: false,
      reason: `Firestore membership verification failed: ${message} (doc: ${currentPath})`,
    };
  }
}
