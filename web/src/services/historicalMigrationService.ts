import {
  collection,
  getDocs,
  serverTimestamp,
  Timestamp,
  writeBatch,
  doc,
  type Firestore,
} from "firebase/firestore";
import {
  FIREBASE_PROJECT_ID,
  NAMED_FIRESTORE_DATABASE_ID,
  firebaseProjectMetadata,
  firebaseRuntime,
} from "../config/firebase.ts";
import {
  TARGET_ORG_ID,
  verifyFirestoreMembership,
  type FirestoreDocReader,
} from "../context/membershipVerifier.ts";
import {
  createFirestoreCollectionReader,
  type CollectionReader,
  type RawFirestoreDoc,
} from "./firestoreReadRepository.ts";
import { isEmulatorEnvironment } from "./firestoreSyncService.ts";
import type {
  AuthenticatedIdentity,
  ErpAccount,
  ErpJournalLine,
  OrganizationAuthorization,
} from "../types/erp";

export const EXPECTED_OWNER_EMAIL = "hayatmines2020@gmail.com" as const;
export const EXPECTED_OWNER_UID = "Zv0E1TRwjuY16x08CHCRXxpjI8F2" as const;
export const EXPECTED_ORG_ID = TARGET_ORG_ID;
export const EXPECTED_PROJECT_ID = FIREBASE_PROJECT_ID;
export const EXPECTED_DATABASE_ID = NAMED_FIRESTORE_DATABASE_ID;
export const MAX_OPS_PER_BATCH = 200;

export const EXPECTED_SOURCE_COUNTS = {
  accounts: 37,
  transactions: 61,
  journal_entries: 60,
  journal_lines: 140,
  raw_blocks: 13,
  finished_slabs: 118,
  cutting_records: 3,
  stone_colors: 3,
  slab_widths: 0,
  audit_logs: 98,
} as const;

export const EXPECTED_TOTAL_SOURCE_RECORDS = 533;
export const EXPECTED_FINANCIAL_COMPANION_DOCS = 134;
export const EXPECTED_TOTAL_FIRESTORE_DOCS = 667;
export const EXPECTED_GENUINE_BACKUP_SHA256 =
  "3bbc6e5fb544f10acb827e760dcf3235e4a1eb286a4e66263363ed2926e47aa1" as const;

export const MIGRATION_COLLECTION_SPECS = [
  { collection: "accounts", sqliteTable: "accounts", tier: 1, expectedCount: 37, isFinancialCompanion: false },
  { collection: "stone_colors", sqliteTable: "stone_colors", tier: 1, expectedCount: 3, isFinancialCompanion: false },
  { collection: "slab_widths", sqliteTable: "slab_widths", tier: 1, expectedCount: 0, isFinancialCompanion: false },
  { collection: "raw_blocks", sqliteTable: "raw_blocks", tier: 2, expectedCount: 13, isFinancialCompanion: false },
  { collection: "raw_block_financials", sqliteTable: "raw_blocks (financials)", tier: 2, expectedCount: 13, isFinancialCompanion: true },
  { collection: "finished_slabs", sqliteTable: "finished_slabs", tier: 2, expectedCount: 118, isFinancialCompanion: false },
  { collection: "finished_slab_financials", sqliteTable: "finished_slabs (financials)", tier: 2, expectedCount: 118, isFinancialCompanion: true },
  { collection: "cutting_records", sqliteTable: "cutting_records", tier: 2, expectedCount: 3, isFinancialCompanion: false },
  { collection: "cutting_record_financials", sqliteTable: "cutting_records (financials)", tier: 2, expectedCount: 3, isFinancialCompanion: true },
  { collection: "transactions", sqliteTable: "transactions", tier: 3, expectedCount: 61, isFinancialCompanion: false },
  { collection: "journal_entries", sqliteTable: "journal_entries", tier: 3, expectedCount: 60, isFinancialCompanion: false },
  { collection: "journal_lines", sqliteTable: "journal_lines", tier: 3, expectedCount: 140, isFinancialCompanion: false },
  { collection: "audit_logs", sqliteTable: "audit_logs", tier: 4, expectedCount: 98, isFinancialCompanion: false },
] as const;

export type MigrationCollectionName = (typeof MIGRATION_COLLECTION_SPECS)[number]["collection"];

export interface OwnerVerificationResult {
  readonly eligible: boolean;
  readonly reason: string;
  readonly email: string | null;
  readonly uid: string | null;
  readonly projectId: string;
  readonly databaseId: string;
  readonly orgId: string;
  readonly authorization: OrganizationAuthorization;
}

export interface BackupCountRow {
  readonly table: string;
  readonly expected: number;
  readonly actual: number;
  readonly matches: boolean;
}

export interface ProjectedMigrationDoc {
  readonly collection: MigrationCollectionName;
  readonly documentId: string;
  readonly fullPath: string;
  readonly syncOrderTier: 1 | 2 | 3 | 4;
  readonly idempotencyKey: string;
  readonly payload: Record<string, unknown>;
}

export interface MigrationBatch {
  readonly batchId: string;
  readonly sequenceNumber: number;
  readonly syncOrderTier: 1 | 2 | 3 | 4;
  readonly collection: MigrationCollectionName;
  readonly operations: readonly ProjectedMigrationDoc[];
}

export interface BackupValidationResult {
  readonly isValid: boolean;
  readonly fileName: string;
  readonly fileSizeBytes: number;
  readonly sha256: string;
  readonly createdDate: string;
  readonly backupTimestamp: number;
  readonly sourceCounts: Record<string, number>;
  readonly countRows: readonly BackupCountRow[];
  readonly totalSourceRecords: number;
  readonly totalCompanionFinancialDocs: number;
  readonly totalProjectedDocs: number;
  readonly projectedCountsByCollection: Record<string, number>;
  readonly journalTotalDebits: number;
  readonly journalTotalCredits: number;
  readonly trialBalanceTotalDebits: number;
  readonly trialBalanceTotalCredits: number;
  readonly trialBalanceDelta: number;
  readonly errors: readonly string[];
  readonly warnings: readonly string[];
  readonly documents: readonly ProjectedMigrationDoc[];
  readonly batches: readonly MigrationBatch[];
}

export interface MigrationConflictItem {
  readonly fullPath: string;
  readonly collection: string;
  readonly documentId: string;
  readonly differingFields: readonly {
    readonly field: string;
    readonly localValue: unknown;
    readonly remoteValue: unknown;
  }[];
}

export interface CollectionPreCheckRow {
  readonly collection: MigrationCollectionName;
  readonly path: string;
  readonly expectedCount: number;
  readonly projectedCount: number;
  readonly remoteExistingCount: number;
  readonly identicalSkippedCount: number;
  readonly pendingCreateCount: number;
  readonly conflictCount: number;
  readonly unexpectedExtraRemoteCount: number;
}

export interface RemotePreCheckResult {
  readonly checkedAt: number;
  readonly canExecute: boolean;
  readonly totalProjected: number;
  readonly totalRemoteExisting: number;
  readonly totalIdenticalSkipped: number;
  readonly totalPendingCreate: number;
  readonly totalConflicts: number;
  readonly conflicts: readonly MigrationConflictItem[];
  readonly pendingDocs: readonly ProjectedMigrationDoc[];
  readonly identicalPaths: readonly string[];
  readonly rows: readonly CollectionPreCheckRow[];
}

export interface MigrationCheckpointState {
  readonly orgId: string;
  readonly backupSha256: string;
  readonly completedBatchIds: readonly string[];
  readonly appliedDocumentPaths: readonly string[];
  readonly updatedAtMs: number;
}

export interface BatchWriteExecutor {
  writeBatchDocuments: (docs: readonly ProjectedMigrationDoc[]) => Promise<void>;
}

export interface PostMigrationCollectionVerification {
  readonly collection: MigrationCollectionName;
  readonly path: string;
  readonly expectedCount: number;
  readonly actualReadBackCount: number;
  readonly matches: boolean;
}

export interface PostMigrationVerificationResult {
  readonly verifiedAt: number;
  readonly allCountsMatch: boolean;
  readonly totalExpected: number;
  readonly totalReadBack: number;
  readonly trialBalanceTotalDebits: number;
  readonly trialBalanceTotalCredits: number;
  readonly trialBalanceDelta: number;
  readonly isAccountingBalanced: boolean;
  readonly rows: readonly PostMigrationCollectionVerification[];
  readonly errors: readonly string[];
}

export interface HistoricalMigrationExecutionResult {
  readonly status: "SUCCESS" | "PARTIAL" | "FAILED" | "BLOCKED";
  readonly createdCount: number;
  readonly identicalSkippedCount: number;
  readonly failedCount: number;
  readonly conflictCount: number;
  readonly executedBatches: number;
  readonly totalBatches: number;
  readonly logs: readonly string[];
  readonly errorMessage: string | null;
  readonly readBackVerification: PostMigrationVerificationResult | null;
}

export async function sha256Hex(input: string): Promise<string> {
  const bytes = new TextEncoder().encode(input);
  const digest = await globalThis.crypto.subtle.digest("SHA-256", bytes);
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

export function sanitizeFirestoreDocId(raw: string): string {
  const cleaned = raw
    .trim()
    .replace(/\//g, "_")
    .replace(/\.\./g, "_")
    .replace(/\s+/g, "_");
  if (cleaned.length === 0) return "empty_doc_id";
  if (cleaned.startsWith("__") && cleaned.endsWith("__")) return `doc_${cleaned}`;
  return cleaned;
}

function normalizeKey(raw: unknown): string {
  return typeof raw === "string" ? raw.trim().toUpperCase() : "";
}

function normalizeColorKey(raw: unknown): string {
  return typeof raw === "string"
    ? raw.trim().replace(/\s+/g, " ").toLowerCase()
    : "";
}

export const ALLOWED_RAW_BLOCK_CUTTING_STATUSES: ReadonlySet<string> = new Set([
  "RAW",
  "PROCESSING",
  "IN_CUTTING",
  "SLICED",
  "SOLD_RAW",
  "REVERSED",
]);

export const ALLOWED_PURCHASE_STATUSES: ReadonlySet<string> = new Set([
  "FINALIZED",
  "PENDING_RATE",
  "FINALIZED_LATER",
  "REVISED",
  "REVERSED",
]);

export const ALLOWED_FINISHED_SLAB_STATUSES: ReadonlySet<string> = new Set([
  "IN_STOCK",
  "PARTIALLY_SOLD",
  "SOLD_OUT",
  "REVERSED",
]);

export const ALLOWED_CUTTING_RECORD_STATUSES: ReadonlySet<string> = new Set([
  "DISPATCHED",
  "PROCESSING",
  "PARTIAL",
  "COMPLETED",
  "REVERSED",
]);

export const RAW_BLOCK_FORBIDDEN_FINANCIAL_KEYS: readonly string[] = [
  "supplierName",
  "ratePerTon",
  "purchaseCost",
  "freightCost",
  "totalLandedCost",
  "cuttingCost",
  "additionalCuttingCharges",
  "totalProductionCost",
  "costPerSqft",
  "saleAmount",
  "buyerName",
  "provisionalRate",
];

export const FINISHED_SLAB_FORBIDDEN_FINANCIAL_KEYS: readonly string[] = [
  "costPerSqft",
  "sellingRatePerSqft",
  "totalValuation",
];

function asStr(v: unknown, fallback = ""): string {
  return typeof v === "string" ? v : fallback;
}

function asOptStr(v: unknown): string | null {
  return typeof v === "string" && v.trim().length > 0 ? v : null;
}

function asNum(v: unknown, fallback = 0): number {
  if (typeof v === "number" && Number.isFinite(v)) return v;
  if (typeof v === "string" && v.trim().length > 0) {
    const parsed = Number(v);
    if (Number.isFinite(parsed)) return parsed;
  }
  return fallback;
}

function asOptNum(v: unknown): number | null {
  if (v === null || v === undefined) return null;
  if (typeof v === "number" && Number.isFinite(v)) return v;
  if (typeof v === "string" && v.trim().length > 0) {
    const parsed = Number(v);
    if (Number.isFinite(parsed)) return parsed;
  }
  return null;
}

function asBool(v: unknown, fallback = false): boolean {
  return typeof v === "boolean" ? v : fallback;
}

function normalizeToken(raw: string): string {
  return raw.trim().replace(/[\s-]+/g, "_").toUpperCase();
}

function normalizeRawBlockCuttingStatus(raw: unknown): {
  readonly value: string | null;
  readonly rawLabel: string;
  readonly normalizedFromLegacy: boolean;
} {
  if (raw === null || raw === undefined) {
    return { value: "RAW", rawLabel: "<missing>", normalizedFromLegacy: false };
  }
  if (typeof raw !== "string") {
    return { value: null, rawLabel: String(raw), normalizedFromLegacy: false };
  }
  const token = normalizeToken(raw);
  if (ALLOWED_RAW_BLOCK_CUTTING_STATUSES.has(token)) {
    return { value: token, rawLabel: raw, normalizedFromLegacy: token !== raw };
  }
  return { value: null, rawLabel: raw, normalizedFromLegacy: false };
}

function normalizePurchaseStatus(
  raw: unknown,
  options: { readonly allowBlankOmit?: boolean; readonly rejectMissing?: boolean } = {}
): {
  readonly value: string | null;
  readonly omitField: boolean;
  readonly rawLabel: string;
  readonly normalizedFromLegacy: boolean;
} {
  if (raw === null || raw === undefined) {
    if (options.rejectMissing) {
      return { value: null, omitField: false, rawLabel: "<missing>", normalizedFromLegacy: false };
    }
    if (options.allowBlankOmit) {
      return { value: null, omitField: true, rawLabel: "<missing>", normalizedFromLegacy: false };
    }
    return { value: "FINALIZED", omitField: false, rawLabel: "<missing>", normalizedFromLegacy: false };
  }
  if (typeof raw !== "string") {
    return { value: null, omitField: false, rawLabel: String(raw), normalizedFromLegacy: false };
  }
  if (raw.trim().length === 0) {
    if (options.allowBlankOmit) {
      return { value: null, omitField: true, rawLabel: raw, normalizedFromLegacy: false };
    }
    return { value: null, omitField: false, rawLabel: raw, normalizedFromLegacy: false };
  }
  const token = normalizeToken(raw);
  const mapped =
    token === "RATE_PENDING" || token === "PENDING" ? "PENDING_RATE" : token;
  if (ALLOWED_PURCHASE_STATUSES.has(mapped)) {
    return { value: mapped, omitField: false, rawLabel: raw, normalizedFromLegacy: mapped !== raw };
  }
  return { value: null, omitField: false, rawLabel: raw, normalizedFromLegacy: false };
}

function normalizeSlabStatus(raw: unknown): {
  readonly value: string | null;
  readonly rawLabel: string;
  readonly normalizedFromLegacy: boolean;
} {
  if (raw === null || raw === undefined) {
    return { value: "IN_STOCK", rawLabel: "<missing>", normalizedFromLegacy: false };
  }
  if (typeof raw !== "string") {
    return { value: null, rawLabel: String(raw), normalizedFromLegacy: false };
  }
  const token = normalizeToken(raw);
  if (ALLOWED_FINISHED_SLAB_STATUSES.has(token)) {
    return { value: token, rawLabel: raw, normalizedFromLegacy: token !== raw };
  }
  return { value: null, rawLabel: raw, normalizedFromLegacy: false };
}

function normalizeCuttingRecordStatus(raw: unknown): {
  readonly value: string | null;
  readonly rawLabel: string;
  readonly normalizedFromLegacy: boolean;
} {
  if (raw === null || raw === undefined) {
    return { value: "COMPLETED", rawLabel: "<missing>", normalizedFromLegacy: false };
  }
  if (typeof raw !== "string") {
    return { value: null, rawLabel: String(raw), normalizedFromLegacy: false };
  }
  const token = normalizeToken(raw);
  if (ALLOWED_CUTTING_RECORD_STATUSES.has(token)) {
    return { value: token, rawLabel: raw, normalizedFromLegacy: token !== raw };
  }
  return { value: null, rawLabel: raw, normalizedFromLegacy: false };
}

function isFiniteNum(v: unknown): v is number {
  return typeof v === "number" && Number.isFinite(v);
}

/**
 * Validates a projected migration document against every `allow create` rule
 * in `firestore.rules` (Phase 3C-8) before any Firestore writeBatch executes.
 */
export function validateProjectedDocAgainstFirestoreRules(
  projected: ProjectedMigrationDoc,
  actor: { readonly uid: string; readonly email: string }
): readonly string[] {
  const errs: string[] = [];
  const d = projected.payload;
  const tag = `[${projected.collection}/${projected.documentId}]`;
  const isRootOwnerActor =
    actor.uid === EXPECTED_OWNER_UID &&
    actor.email.trim().toLowerCase() === EXPECTED_OWNER_EMAIL;

  if (typeof d["idempotencyKey"] !== "string" || d["idempotencyKey"].length === 0) {
    errs.push(`${tag} Missing or empty 'idempotencyKey' string.`);
  }
  if (typeof d["version"] !== "number" || !Number.isInteger(d["version"]) || d["version"] < 1) {
    errs.push(`${tag} Field 'version' must be integer >= 1 (got ${String(d["version"])}).`);
  }

  switch (projected.collection) {
    case "accounts": {
      for (const req of ["id", "code", "name", "category", "subCategory", "isSystem", "isActive"]) {
        if (!(req in d) || d[req] === undefined || d[req] === null) {
          errs.push(`${tag} Missing required field '${req}'.`);
        }
      }
      if (d["id"] !== projected.documentId) {
        errs.push(`${tag} Field 'id' (${String(d["id"])}) must match document ID '${projected.documentId}'.`);
      }
      break;
    }

    case "stone_colors": {
      if (typeof d["name"] !== "string" || d["name"].trim().length === 0) {
        errs.push(`${tag} Field 'name' must be non-empty string.`);
      }
      if (typeof d["isActive"] !== "boolean") {
        errs.push(`${tag} Field 'isActive' must be boolean.`);
      }
      break;
    }

    case "slab_widths": {
      if (!isFiniteNum(d["widthInches"]) || d["widthInches"] <= 0) {
        errs.push(`${tag} Field 'widthInches' must be positive finite number.`);
      }
      break;
    }

    case "raw_blocks": {
      for (const forbidden of RAW_BLOCK_FORBIDDEN_FINANCIAL_KEYS) {
        if (forbidden in d) {
          errs.push(`${tag} Forbidden financial field '${forbidden}' present on operational raw_blocks doc.`);
        }
      }
      const cuttingStatus = d["cuttingStatus"];
      if (typeof cuttingStatus !== "string" || !ALLOWED_RAW_BLOCK_CUTTING_STATUSES.has(cuttingStatus)) {
        errs.push(`${tag} Invalid cuttingStatus '${String(cuttingStatus)}'.`);
      }
      const purchaseStatus = d["purchaseStatus"];
      if (typeof purchaseStatus !== "string" || !ALLOWED_PURCHASE_STATUSES.has(purchaseStatus)) {
        errs.push(`${tag} Invalid purchaseStatus '${String(purchaseStatus)}'.`);
      }
      const weightTons = d["weightTons"];
      if (!isFiniteNum(weightTons)) {
        errs.push(`${tag} weightTons must be a finite number (got ${String(weightTons)}).`);
      } else if (weightTons <= 0 && cuttingStatus !== "REVERSED") {
        errs.push(`${tag} weightTons (${weightTons}) must be > 0 unless cuttingStatus == 'REVERSED'.`);
      }
      const usesHistoricalRawBlockException =
        cuttingStatus === "REVERSED" ||
        purchaseStatus === "REVISED" ||
        purchaseStatus === "REVERSED" ||
        (isFiniteNum(weightTons) && weightTons <= 0);
      if (usesHistoricalRawBlockException && !isRootOwnerActor) {
        errs.push(`${tag} Historical raw_blocks exception (${String(cuttingStatus)}/${String(purchaseStatus)}) is restricted to verified Root Owner.`);
      }
      break;
    }

    case "raw_block_financials": {
      if (typeof d["blockNumber"] !== "string" || d["blockNumber"].trim().length === 0) {
        errs.push(`${tag} Missing required 'blockNumber'.`);
      }
      break;
    }

    case "finished_slabs": {
      for (const forbidden of FINISHED_SLAB_FORBIDDEN_FINANCIAL_KEYS) {
        if (forbidden in d) {
          errs.push(`${tag} Forbidden financial field '${forbidden}' present on operational finished_slabs doc.`);
        }
      }
      const totalSqft = d["totalSqft"];
      const soldSqft = d["soldSqft"];
      const availSqft = d["availableSqft"];
      const qty = d["quantityPieces"];
      const status = d["status"];
      if (!isFiniteNum(totalSqft) || !isFiniteNum(soldSqft) || !isFiniteNum(availSqft)) {
        errs.push(`${tag} totalSqft/soldSqft/availableSqft must be finite numbers.`);
      } else {
        if (soldSqft < 0) errs.push(`${tag} soldSqft (${soldSqft}) must be >= 0.`);
        if (availSqft < 0) errs.push(`${tag} availableSqft (${availSqft}) must be >= 0.`);
        if (soldSqft > totalSqft + 0.01) errs.push(`${tag} soldSqft (${soldSqft}) exceeds totalSqft (${totalSqft}).`);
        const diff = availSqft + soldSqft - totalSqft;
        if (diff < -0.01 || diff > 0.01) {
          errs.push(`${tag} availableSqft + soldSqft - totalSqft (${diff}) out of [-0.01, 0.01].`);
        }
        if (typeof status !== "string" || !ALLOWED_FINISHED_SLAB_STATUSES.has(status)) {
          errs.push(`${tag} Invalid slab status '${String(status)}'.`);
        } else if (totalSqft <= 0 && status !== "REVERSED") {
          errs.push(`${tag} totalSqft (${totalSqft}) must be > 0 unless status == 'REVERSED'.`);
        }
        const usesHistoricalSlabException = status !== "IN_STOCK" || soldSqft !== 0 || totalSqft <= 0;
        if (usesHistoricalSlabException && !isRootOwnerActor) {
          errs.push(`${tag} Historical finished_slabs status/sold exception is restricted to verified Root Owner.`);
        }
      }
      if (typeof qty !== "number" || !Number.isInteger(qty) || qty < 0 || Object.is(qty, -0)) {
        errs.push(`${tag} quantityPieces must be a non-negative integer (got ${String(qty)}).`);
      }
      break;
    }

    case "finished_slab_financials": {
      if (typeof d["slabId"] !== "string" || d["slabId"].trim().length === 0) {
        errs.push(`${tag} Missing required 'slabId'.`);
      }
      for (const f of ["costPerSqft", "sellingRatePerSqft", "totalValuation"] as const) {
        if (!isFiniteNum(d[f])) {
          errs.push(`${tag} Field '${f}' must be finite number.`);
        }
      }
      break;
    }

    case "cutting_records": {
      const status = d["status"];
      if (typeof status !== "string" || !ALLOWED_CUTTING_RECORD_STATUSES.has(status)) {
        errs.push(`${tag} Invalid cutting_records status '${String(status)}'.`);
      } else if (status === "REVERSED" && !isRootOwnerActor) {
        errs.push(`${tag} Creating REVERSED cutting_records directly is restricted to verified Root Owner.`);
      }
      for (const f of ["producedSqft", "wasteTons", "wastageSqft"] as const) {
        if (!isFiniteNum(d[f]) || d[f] < 0) {
          errs.push(`${tag} Field '${f}' must be >= 0 (got ${String(d[f])}).`);
        }
      }
      break;
    }

    case "cutting_record_financials": {
      const reqFields = [
        "id",
        "recordId",
        "blockNumber",
        "cutterCharges",
        "cuttingRatePerTon",
        "bladeCharges",
        "laborCharges",
        "loadingUnloadingCharges",
        "transportCharges",
        "totalCuttingCost",
        "paidAmount",
        "version",
        "idempotencyKey",
      ] as const;
      for (const req of reqFields) {
        if (!(req in d) || d[req] === undefined || d[req] === null) {
          errs.push(`${tag} Missing required field '${req}'.`);
        }
      }
      if (d["id"] !== projected.documentId || d["recordId"] !== projected.documentId) {
        errs.push(`${tag} id/recordId must equal document ID '${projected.documentId}'.`);
      }
      for (const numField of [
        "cutterCharges",
        "cuttingRatePerTon",
        "bladeCharges",
        "laborCharges",
        "loadingUnloadingCharges",
        "transportCharges",
        "totalCuttingCost",
        "paidAmount",
      ] as const) {
        if (!isFiniteNum(d[numField]) || d[numField] < 0) {
          errs.push(`${tag} Charge field '${numField}' must be >= 0 (got ${String(d[numField])}).`);
        }
      }
      break;
    }

    case "transactions": {
      for (const req of ["id", "date", "type", "amount", "isReversed"]) {
        if (!(req in d) || d[req] === undefined || d[req] === null) {
          errs.push(`${tag} Missing required field '${req}'.`);
        }
      }
      if (d["id"] !== projected.documentId) {
        errs.push(`${tag} Field 'id' (${String(d["id"])}) must match document ID '${projected.documentId}'.`);
      }
      if (typeof d["isReversed"] !== "boolean") {
        errs.push(`${tag} Field 'isReversed' must be a boolean.`);
      } else if (d["isReversed"] === true && !isRootOwnerActor) {
        errs.push(`${tag} Creating pre-reversed transactions directly is restricted to verified Root Owner.`);
      }
      if (typeof d["type"] !== "string" || d["type"].trim().length === 0) {
        errs.push(`${tag} Transaction 'type' must be non-empty.`);
      }
      const hasPs = "purchaseStatus" in d;
      if (hasPs) {
        if (typeof d["purchaseStatus"] !== "string" || !ALLOWED_PURCHASE_STATUSES.has(d["purchaseStatus"])) {
          errs.push(`${tag} Invalid purchaseStatus '${String(d["purchaseStatus"])}'.`);
        }
      } else if (d["type"] === "PURCHASE") {
        errs.push(`${tag} PURCHASE transaction requires valid purchaseStatus.`);
      }
      break;
    }

    case "journal_entries": {
      for (const req of ["id", "transactionId", "date", "reference"]) {
        if (!(req in d) || d[req] === undefined || d[req] === null) {
          errs.push(`${tag} Missing required field '${req}'.`);
        }
      }
      break;
    }

    case "journal_lines": {
      for (const req of ["id", "journalEntryId", "accountId", "debit", "credit"]) {
        if (!(req in d) || d[req] === undefined || d[req] === null) {
          errs.push(`${tag} Missing required field '${req}'.`);
        }
      }
      if (!isFiniteNum(d["debit"]) || d["debit"] < 0) {
        errs.push(`${tag} Field 'debit' must be >= 0 (got ${String(d["debit"])}).`);
      }
      if (!isFiniteNum(d["credit"]) || d["credit"] < 0) {
        errs.push(`${tag} Field 'credit' must be >= 0 (got ${String(d["credit"])}).`);
      }
      break;
    }

    case "audit_logs": {
      if (!isRootOwnerActor) {
        errs.push(`${tag} Migrating historical audit_logs is restricted to verified Root Owner.`);
      }
      for (const req of [
        "idempotencyKey",
        "action",
        "details",
        "timestamp",
        "historicalTimestampMs",
        "isMigratedHistoricalLog",
        "migrationActorUid",
        "migrationActorEmail",
      ]) {
        if (!(req in d) || d[req] === undefined || d[req] === null) {
          errs.push(`${tag} Missing required field '${req}'.`);
        }
      }
      if (d["isMigratedHistoricalLog"] !== true) {
        errs.push(`${tag} isMigratedHistoricalLog must be true.`);
      }
      if (d["migrationActorUid"] !== actor.uid) {
        errs.push(`${tag} migrationActorUid does not match authenticated actor UID.`);
      }
      if (d["migrationActorEmail"] !== actor.email) {
        errs.push(`${tag} migrationActorEmail does not match authenticated actor email.`);
      }
      for (const forbiddenAuthor of ["historicalAuthor", "authorUid", "authorEmail"]) {
        if (forbiddenAuthor in d && d[forbiddenAuthor] !== null) {
          errs.push(`${tag} Field '${forbiddenAuthor}' must be absent/null on migrated audit logs.`);
        }
      }
      if (
        typeof d["historicalTimestampMs"] !== "number" ||
        !Number.isInteger(d["historicalTimestampMs"]) ||
        d["historicalTimestampMs"] <= 0
      ) {
        errs.push(`${tag} historicalTimestampMs must be positive integer.`);
      }
      break;
    }

    default:
      break;
  }

  return errs;
}

export async function verifyOwnerMigrationEligibility(options: {
  readonly identity: AuthenticatedIdentity | null;
  readonly firestore: Firestore | null;
  readonly projectId?: string;
  readonly boundDatabaseId?: string;
  readonly liveSyncEnabled?: boolean;
  readonly emulatorMode?: boolean;
  readonly docReader?: FirestoreDocReader;
}): Promise<OwnerVerificationResult> {
  const projectId = options.projectId ?? firebaseProjectMetadata.projectId;
  const databaseId = options.boundDatabaseId ?? firebaseRuntime.boundDatabaseId;
  const liveSyncEnabled = options.liveSyncEnabled ?? firebaseProjectMetadata.liveSyncEnabled;
  const emulatorMode = options.emulatorMode ?? isEmulatorEnvironment();

  const fail = (
    reason: string,
    authorization: OrganizationAuthorization = {
      status: "denied",
      orgId: null,
      role: null,
      isRootOwner: false,
      reason,
    }
  ): OwnerVerificationResult => ({
    eligible: false,
    reason,
    email: options.identity?.email ?? null,
    uid: options.identity?.uid ?? null,
    projectId,
    databaseId,
    orgId: EXPECTED_ORG_ID,
    authorization,
  });

  if (projectId !== EXPECTED_PROJECT_ID) {
    return fail(`Project ID mismatch: expected '${EXPECTED_PROJECT_ID}', got '${projectId}'.`);
  }
  if (databaseId !== EXPECTED_DATABASE_ID) {
    return fail(`Named Firestore database mismatch: expected '${EXPECTED_DATABASE_ID}', got '${databaseId}'.`);
  }
  if (emulatorMode) {
    return fail("Emulator mode is enabled (VITE_USE_EMULATOR=true). Live historical migration must run against live Firestore.");
  }
  if (liveSyncEnabled) {
    return fail("Safety invariant violation: liveSyncEnabled must remain false during one-time historical migration.");
  }
  if (!options.identity) {
    return fail("No authenticated Google session found. Sign in as hayatmines2020@gmail.com first.");
  }

  const normalizedEmail = (options.identity.email ?? "").trim().toLowerCase();
  if (normalizedEmail !== EXPECTED_OWNER_EMAIL) {
    return fail(
      `Owner email mismatch: signed in as '${options.identity.email ?? "none"}', required '${EXPECTED_OWNER_EMAIL}'.`
    );
  }
  if (options.identity.uid !== EXPECTED_OWNER_UID) {
    return fail(
      `Owner UID mismatch: signed in UID '${options.identity.uid}', required '${EXPECTED_OWNER_UID}'.`
    );
  }

  const authz = await verifyFirestoreMembership(
    { uid: options.identity.uid, email: options.identity.email },
    options.firestore,
    options.docReader
  );

  if (authz.status !== "membership_verified" || authz.role !== "ADMIN" || !authz.isRootOwner || authz.orgId !== EXPECTED_ORG_ID) {
    return fail(authz.reason, authz);
  }

  return {
    eligible: true,
    reason: `Verified live Root Owner ADMIN session (${options.identity.email} / ${options.identity.uid}) on ${EXPECTED_ORG_ID}.`,
    email: options.identity.email,
    uid: options.identity.uid,
    projectId,
    databaseId,
    orgId: EXPECTED_ORG_ID,
    authorization: authz,
  };
}

function buildTrialBalanceTotals(
  accounts: readonly Record<string, unknown>[],
  journalLines: readonly Record<string, unknown>[]
): { tbDebits: number; tbCredits: number; tbDelta: number } {
  const accMap = new Map<string, Record<string, unknown>>();
  for (const a of accounts) {
    accMap.set(asStr(a["id"]), a);
  }

  const debitMap = new Map<string, number>();
  const creditMap = new Map<string, number>();
  for (const jl of journalLines) {
    const accId = asStr(jl["accountId"]);
    debitMap.set(accId, (debitMap.get(accId) ?? 0) + asNum(jl["debit"], 0));
    creditMap.set(accId, (creditMap.get(accId) ?? 0) + asNum(jl["credit"], 0));
  }

  const allAccIds = new Set<string>([
    ...debitMap.keys(),
    ...creditMap.keys(),
    ...accMap.keys(),
  ]);

  let openingDebits = 0;
  let openingCredits = 0;
  let tbDebits = 0;
  let tbCredits = 0;

  for (const accId of allAccIds) {
    const acc = accMap.get(accId);
    let deb = debitMap.get(accId) ?? 0;
    let cred = creditMap.get(accId) ?? 0;
    const opening = acc ? asNum(acc["openingBalance"], 0) : 0;
    if (Math.abs(opening) > 0.001 && acc) {
      const cat = asStr(acc["category"]);
      const isDebitNormal = cat === "ASSET" || cat === "EXPENSE" || cat === "COGS";
      if (isDebitNormal) {
        if (opening >= 0) {
          deb += opening;
          openingDebits += opening;
        } else {
          cred += -opening;
          openingCredits += -opening;
        }
      } else {
        if (opening >= 0) {
          cred += opening;
          openingCredits += opening;
        } else {
          deb += -opening;
          openingDebits += -opening;
        }
      }
    }
    if (deb > 0.001 || cred > 0.001) {
      tbDebits += deb;
      tbCredits += cred;
    }
  }

  const openingDiff = openingDebits - openingCredits;
  if (Math.abs(openingDiff) > 0.01) {
    if (openingDiff < 0) tbDebits += -openingDiff;
    else tbCredits += openingDiff;
  }

  return {
    tbDebits,
    tbCredits,
    tbDelta: Math.abs(tbDebits - tbCredits),
  };
}

async function computeIdempotencyKey(
  orgId: string,
  collectionName: string,
  docId: string,
  payloadWithoutMeta: Record<string, unknown>
): Promise<string> {
  const keys = Object.keys(payloadWithoutMeta).sort();
  const parts = [orgId, collectionName, docId];
  for (const k of keys) {
    const v = payloadWithoutMeta[k];
    let serialized = "";
    if (v instanceof Timestamp) {
      serialized = `ts:${v.seconds}:${v.nanoseconds}`;
    } else if (v !== null && v !== undefined) {
      serialized = String(v);
    }
    parts.push(`${k}=${serialized}`);
  }
  const hash = await sha256Hex(parts.join("|"));
  return `mig_${collectionName}_${hash.slice(0, 16)}`;
}

export async function parseAndValidateHistoricalBackup(options: {
  readonly jsonText: string;
  readonly fileName: string;
  readonly fileSizeBytes: number;
  readonly actorUid: string;
  readonly actorEmail: string;
}): Promise<BackupValidationResult> {
  const { jsonText, fileName, fileSizeBytes, actorUid, actorEmail } = options;
  const sha256 = await sha256Hex(jsonText);
  const errors: string[] = [];
  const warnings: string[] = [];

  let root: Record<string, unknown>;
  try {
    const parsed = JSON.parse(jsonText) as unknown;
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
      throw new Error("Backup root JSON must be an object.");
    }
    root = parsed as Record<string, unknown>;
  } catch (e) {
    const msg = e instanceof Error ? e.message : String(e);
    return {
      isValid: false,
      fileName,
      fileSizeBytes,
      sha256,
      createdDate: "",
      backupTimestamp: 0,
      sourceCounts: {},
      countRows: Object.entries(EXPECTED_SOURCE_COUNTS).map(([table, expected]) => ({
        table,
        expected,
        actual: 0,
        matches: false,
      })),
      totalSourceRecords: 0,
      totalCompanionFinancialDocs: 0,
      totalProjectedDocs: 0,
      projectedCountsByCollection: {},
      journalTotalDebits: 0,
      journalTotalCredits: 0,
      trialBalanceTotalDebits: 0,
      trialBalanceTotalCredits: 0,
      trialBalanceDelta: 0,
      errors: [`Invalid JSON backup file: ${msg}`],
      warnings: [],
      documents: [],
      batches: [],
    };
  }

  const getArr = (key: string): Record<string, unknown>[] => {
    const val = root[key];
    return Array.isArray(val) ? (val as Record<string, unknown>[]) : [];
  };

  const accounts = getArr("accounts");
  const transactions = getArr("transactions");
  const journalEntries = getArr("journal_entries");
  const journalLines = getArr("journal_lines");
  const rawBlocks = getArr("raw_blocks");
  const finishedSlabs = getArr("finished_slabs");
  const cuttingRecords = getArr("cutting_records");
  const stoneColors = getArr("stone_colors");
  const slabWidths = getArr("slab_widths");
  const auditLogs = getArr("audit_logs");

  const sourceCounts: Record<string, number> = {
    accounts: accounts.length,
    transactions: transactions.length,
    journal_entries: journalEntries.length,
    journal_lines: journalLines.length,
    raw_blocks: rawBlocks.length,
    finished_slabs: finishedSlabs.length,
    cutting_records: cuttingRecords.length,
    stone_colors: stoneColors.length,
    slab_widths: slabWidths.length,
    audit_logs: auditLogs.length,
  };

  const countRows: BackupCountRow[] = Object.entries(EXPECTED_SOURCE_COUNTS).map(
    ([table, expected]) => {
      const actual = sourceCounts[table] ?? 0;
      const matches = actual === expected;
      if (!matches) {
        errors.push(
          `Source table '${table}' count mismatch: expected ${expected}, found ${actual}. Rejecting stale or incomplete backup.`
        );
      }
      return { table, expected, actual, matches };
    }
  );

  const totalSourceRecords = Object.values(sourceCounts).reduce((a, b) => a + b, 0);
  if (totalSourceRecords !== EXPECTED_TOTAL_SOURCE_RECORDS) {
    errors.push(
      `Total source records mismatch: expected ${EXPECTED_TOTAL_SOURCE_RECORDS}, found ${totalSourceRecords}.`
    );
  }

  // Validate duplicates & IDs
  const accountIds = new Set<string>();
  const accountNames = new Set<string>();
  for (const acc of accounts) {
    const id = asStr(acc["id"]);
    const name = asStr(acc["name"]).trim().toLowerCase();
    if (!id) errors.push("Account record has blank ID.");
    else if (accountIds.has(id)) errors.push(`Duplicate account ID '${id}'.`);
    else accountIds.add(id);

    if (!name) errors.push(`Account '${id}' has blank name.`);
    else if (accountNames.has(name)) errors.push(`Duplicate account name '${asStr(acc["name"])}'.`);
    else accountNames.add(name);
  }

  const txnIds = new Set<string>();
  for (const t of transactions) {
    const id = asStr(t["id"]);
    if (!id) errors.push("Transaction has blank ID.");
    else if (txnIds.has(id)) errors.push(`Duplicate transaction ID '${id}'.`);
    else txnIds.add(id);
    if (asNum(t["amount"], 0) < 0) {
      errors.push(`Negative transaction amount on '${id}'.`);
    }
  }

  const jeIds = new Set<string>();
  for (const je of journalEntries) {
    const id = asStr(je["id"]);
    if (!id) errors.push("Journal entry has blank ID.");
    else if (jeIds.has(id)) errors.push(`Duplicate journal entry ID '${id}'.`);
    else jeIds.add(id);
  }

  const blockKeys = new Set<string>();
  for (const rb of rawBlocks) {
    const bn = asStr(rb["blockNumber"]);
    const key = normalizeKey(bn);
    if (!key) errors.push("Raw block has blank blockNumber.");
    else if (blockKeys.has(key)) errors.push(`Duplicate raw block '${bn}'.`);
    else blockKeys.add(key);

    const cutNorm = normalizeRawBlockCuttingStatus(rb["cuttingStatus"]);
    if (!cutNorm.value) {
      errors.push(
        `Raw block '${bn}' has invalid cuttingStatus '${cutNorm.rawLabel}'. Allowed: ${Array.from(ALLOWED_RAW_BLOCK_CUTTING_STATUSES).join(", ")}.`
      );
    }
    const purNorm = normalizePurchaseStatus(rb["purchaseStatus"], {
      allowBlankOmit: false,
      rejectMissing: true,
    });
    if (!purNorm.value) {
      errors.push(
        `Raw block '${bn}' has invalid purchaseStatus '${purNorm.rawLabel}'. Allowed: ${Array.from(ALLOWED_PURCHASE_STATUSES).join(", ")}.`
      );
    }
    if (asNum(rb["weightTons"], 0) <= 0 && cutNorm.value !== "REVERSED") {
      errors.push(`Raw block '${bn}' has non-positive weightTons.`);
    }
  }

  const slabKeys = new Set<string>();
  for (const fs of finishedSlabs) {
    const sid = asStr(fs["slabId"]);
    const key = normalizeKey(sid);
    if (!key) errors.push("Finished slab has blank slabId.");
    else if (slabKeys.has(key)) errors.push(`Duplicate finished slab '${sid}'.`);
    else slabKeys.add(key);

    const avail = asNum(fs["availableSqft"], 0);
    const sold = asNum(fs["soldSqft"], 0);
    const total = asNum(fs["totalSqft"], 0);
    const slabStatusNorm = normalizeSlabStatus(fs["status"]);
    if (!slabStatusNorm.value) {
      errors.push(
        `Finished slab '${sid}' has invalid status '${slabStatusNorm.rawLabel}'. Allowed: ${Array.from(ALLOWED_FINISHED_SLAB_STATUSES).join(", ")}.`
      );
    }
    if (avail < 0 || sold < 0 || total < 0) {
      errors.push(`Negative slab sqft on '${sid}'.`);
    }
    if (total <= 0 && slabStatusNorm.value !== "REVERSED") {
      errors.push(`Finished slab '${sid}' has non-positive totalSqft (${total}) for status '${slabStatusNorm.value ?? slabStatusNorm.rawLabel}'.`);
    }
    if (Math.abs(avail + sold - total) > 0.01) {
      errors.push(`Slab '${sid}' available (${avail}) + sold (${sold}) != total (${total}).`);
    }
    const rawQtyPieces = Math.trunc(asNum(fs["quantityPieces"], 1));
    const qtyPieces = rawQtyPieces === 0 ? 0 : rawQtyPieces;
    if (qtyPieces < 0) {
      errors.push(`Finished slab '${sid}' has negative quantityPieces (${qtyPieces}).`);
    }
    if (!blockKeys.has(normalizeKey(fs["blockNumber"])) && slabStatusNorm.value !== "REVERSED") {
      errors.push(`Slab '${sid}' references missing blockNumber '${asStr(fs["blockNumber"])}'.`);
    }
  }

  const crIds = new Set<string>();
  for (const cr of cuttingRecords) {
    const id = asStr(cr["id"]);
    if (!id) errors.push("Cutting record has blank ID.");
    else if (crIds.has(id)) errors.push(`Duplicate cutting record ID '${id}'.`);
    else crIds.add(id);

    const crStatusNorm = normalizeCuttingRecordStatus(cr["status"]);
    if (!crStatusNorm.value) {
      errors.push(
        `Cutting record '${id}' has invalid status '${crStatusNorm.rawLabel}'. Allowed: ${Array.from(ALLOWED_CUTTING_RECORD_STATUSES).join(", ")}.`
      );
    }
    if (!blockKeys.has(normalizeKey(cr["blockNumber"])) && crStatusNorm.value !== "REVERSED") {
      errors.push(`Cutting record '${id}' references missing blockNumber '${asStr(cr["blockNumber"])}'.`);
    }
  }

  // Validate journal lines & per-entry balance
  let journalTotalDebits = 0;
  let journalTotalCredits = 0;
  const linesByEntry = new Map<string, Record<string, unknown>[]>();
  journalLines.forEach((jl, idx) => {
    const jeId = asStr(jl["journalEntryId"]);
    const accId = asStr(jl["accountId"]);
    const deb = asNum(jl["debit"], 0);
    const cred = asNum(jl["credit"], 0);
    journalTotalDebits += deb;
    journalTotalCredits += cred;

    if (!jeIds.has(jeId)) {
      errors.push(`Journal line row_${idx} references missing journalEntryId '${jeId}'.`);
    }
    if (!accountIds.has(accId)) {
      errors.push(`Journal line row_${idx} references missing accountId '${accId}'.`);
    }
    const arr = linesByEntry.get(jeId) ?? [];
    arr.push(jl);
    linesByEntry.set(jeId, arr);
  });

  for (const je of journalEntries) {
    const id = asStr(je["id"]);
    const entryLines = linesByEntry.get(id) ?? [];
    if (entryLines.length === 0) {
      errors.push(`Journal entry '${id}' has zero journal lines.`);
    } else {
      const deb = entryLines.reduce((s, l) => s + asNum(l["debit"], 0), 0);
      const cred = entryLines.reduce((s, l) => s + asNum(l["credit"], 0), 0);
      if (Math.abs(deb - cred) >= 0.01) {
        errors.push(`Journal entry '${id}' is unbalanced: debits=${deb}, credits=${cred}.`);
      }
    }
  }

  if (Math.abs(journalTotalDebits - journalTotalCredits) >= 0.01) {
    errors.push(`Global journal lines imbalance: debits=${journalTotalDebits} vs credits=${journalTotalCredits}.`);
  }

  const { tbDebits, tbCredits, tbDelta } = buildTrialBalanceTotals(accounts, journalLines);
  if (tbDelta >= 0.01) {
    errors.push(`Trial Balance imbalance: debits=${tbDebits} vs credits=${tbCredits} (delta=${tbDelta}).`);
  }

  // Build projected Firestore documents identically to CloudMigrationDryRunEngine.kt
  const docs: ProjectedMigrationDoc[] = [];
  const usedPaths = new Set<string>();

  const addDoc = async (
    col: MigrationCollectionName,
    rawDocId: string,
    tier: 1 | 2 | 3 | 4,
    payloadWithoutNulls: Record<string, unknown>
  ): Promise<void> => {
    const docId = sanitizeFirestoreDocId(rawDocId);
    const fullPath = `organizations/${EXPECTED_ORG_ID}/${col}/${docId}`;
    if (usedPaths.has(fullPath)) {
      errors.push(`Firestore document path collision at '${fullPath}'.`);
    }
    usedPaths.add(fullPath);

    const cleanedPayload: Record<string, unknown> = {};
    for (const [k, v] of Object.entries(payloadWithoutNulls)) {
      if (v !== null && v !== undefined) {
        cleanedPayload[k] = v;
      }
    }
    const idempotencyKey = await computeIdempotencyKey(EXPECTED_ORG_ID, col, docId, cleanedPayload);
    const finalPayload: Record<string, unknown> = {
      ...cleanedPayload,
      version: 1,
      idempotencyKey,
    };

    docs.push({
      collection: col,
      documentId: docId,
      fullPath,
      syncOrderTier: tier,
      idempotencyKey,
      payload: finalPayload,
    });
  };

  // Tier 1: Accounts
  for (const a of accounts) {
    const safeId = sanitizeFirestoreDocId(asStr(a["id"]));
    await addDoc("accounts", safeId, 1, {
      id: safeId,
      code: asStr(a["code"]),
      name: asStr(a["name"]),
      category: asStr(a["category"]),
      subCategory: asStr(a["subCategory"]),
      partyType: asOptStr(a["partyType"]),
      isSystem: asBool(a["isSystem"], false),
      isActive: asBool(a["isActive"], true),
      openingBalance: asNum(a["openingBalance"], 0),
    });
  }

  // Tier 1: Canonical Stone Colors
  const groupedColors = new Map<string, Record<string, unknown>[]>();
  for (const sc of stoneColors) {
    const key = normalizeColorKey(sc["name"]);
    if (key) {
      const list = groupedColors.get(key) ?? [];
      list.push(sc);
      groupedColors.set(key, list);
    }
  }
  const canonicalColors: { name: string; description: string; isActive: boolean; hexCode: string }[] = [];
  const canonicalColorByKey = new Map<string, string>();
  for (const [key, variants] of groupedColors.entries()) {
    const sorted = [...variants].sort((a, b) => {
      const aName = asStr(a["name"]).trim();
      const bName = asStr(b["name"]).trim();
      const aUpper = [...aName].filter((c) => c >= "A" && c <= "Z").length;
      const bUpper = [...bName].filter((c) => c >= "A" && c <= "Z").length;
      if (bUpper !== aUpper) return bUpper - aUpper;
      const aAct = asBool(a["isActive"], true) ? 1 : 0;
      const bAct = asBool(b["isActive"], true) ? 1 : 0;
      if (bAct !== aAct) return bAct - aAct;
      return bName.length - aName.length;
    });
    const pref = sorted[0]!;
    const mergedName = asStr(pref["name"]).trim().replace(/\s+/g, " ");
    canonicalColors.push({
      name: mergedName,
      description: asStr(pref["description"], ""),
      isActive: variants.some((v) => asBool(v["isActive"], true)),
      hexCode: asStr(pref["hexCode"], "#D4AF37"),
    });
    canonicalColorByKey.set(key, mergedName);
    if (variants.length > 1) {
      warnings.push(`Collapsed duplicate case-insensitive stone_colors variants into '${mergedName}'.`);
    }
  }
  const referencedColors: string[] = [];
  for (const rb of rawBlocks) {
    const cutNorm = normalizeRawBlockCuttingStatus(rb["cuttingStatus"]);
    if ((cutNorm.value ?? asStr(rb["cuttingStatus"], "RAW")) !== "REVERSED") {
      referencedColors.push(asStr(rb["stoneColor"]));
    }
  }
  for (const fs of finishedSlabs) {
    const slabNorm = normalizeSlabStatus(fs["status"]);
    if ((slabNorm.value ?? asStr(fs["status"], "IN_STOCK")) !== "REVERSED") {
      referencedColors.push(asStr(fs["stoneColor"]));
    }
  }
  for (const rawC of referencedColors) {
    const cleaned = rawC.trim().replace(/\s+/g, " ");
    const key = cleaned.toLowerCase();
    if (cleaned && !canonicalColorByKey.has(key)) {
      canonicalColors.push({
        name: cleaned,
        description: "Reconciled from inventory reference",
        isActive: true,
        hexCode: "#D4AF37",
      });
      canonicalColorByKey.set(key, cleaned);
      warnings.push(`Reconciled missing stone_colors entry '${cleaned}' referenced by active inventory.`);
    }
  }
  for (const sc of canonicalColors) {
    await addDoc("stone_colors", `color_${sc.name}`, 1, {
      name: sc.name,
      description: sc.description,
      isActive: sc.isActive,
      hexCode: sc.hexCode,
    });
  }

  // Tier 1: Slab Widths
  for (const sw of slabWidths) {
    const w = asNum(sw["widthInches"], 0);
    const widthKey = w.toFixed(2).replace(".", "_");
    await addDoc("slab_widths", `width_${widthKey}`, 1, {
      widthInches: w,
      isCustom: asBool(sw["isCustom"], false),
      isActive: asBool(sw["isActive"], true),
    });
  }

  // Tier 2: Raw Blocks & Companion Financials
  for (const b of rawBlocks) {
    const bn = asStr(b["blockNumber"]);
    const resolvedColor =
      canonicalColorByKey.get(normalizeColorKey(b["stoneColor"])) ?? asStr(b["stoneColor"]).trim();
    const cutNorm = normalizeRawBlockCuttingStatus(b["cuttingStatus"]);
    const purNorm = normalizePurchaseStatus(b["purchaseStatus"], {
      allowBlankOmit: false,
      rejectMissing: true,
    });
    if (cutNorm.normalizedFromLegacy && cutNorm.value) {
      warnings.push(`Normalized raw_blocks '${bn}' cuttingStatus '${cutNorm.rawLabel}' -> '${cutNorm.value}'.`);
    }
    if (purNorm.normalizedFromLegacy && purNorm.value) {
      warnings.push(`Normalized raw_blocks '${bn}' purchaseStatus '${purNorm.rawLabel}' -> '${purNorm.value}'.`);
    }

    await addDoc("raw_blocks", bn, 2, {
      blockNumber: bn,
      purchaseDate: Math.trunc(asNum(b["purchaseDate"], 0)),
      purchaseDateString: asStr(b["purchaseDateString"]),
      stoneColor: resolvedColor,
      vehicleNumber: asStr(b["vehicleNumber"]),
      weightTons: asNum(b["weightTons"], 0),
      cuttingStatus: cutNorm.value ?? asStr(b["cuttingStatus"], "RAW"),
      notes: asStr(b["notes"], ""),
      cuttingCompany: asOptStr(b["cuttingCompany"]),
      saleDateString: asOptStr(b["saleDateString"]),
      producedSqft: asNum(b["producedSqft"], 0),
      purchaseStatus: purNorm.value ?? asStr(b["purchaseStatus"], "FINALIZED"),
      auditHistoryJson: asStr(b["auditHistoryJson"], "[]"),
    });

    await addDoc("raw_block_financials", bn, 2, {
      blockNumber: bn,
      supplierName: asStr(b["supplierName"]),
      ratePerTon: asNum(b["ratePerTon"], 0),
      purchaseCost: asNum(b["purchaseCost"], 0),
      freightCost: asNum(b["freightCost"], 0),
      totalLandedCost: asNum(b["totalLandedCost"], 0),
      cuttingCost: asNum(b["cuttingCost"], 0),
      additionalCuttingCharges: asNum(b["additionalCuttingCharges"], 0),
      totalProductionCost: asNum(b["totalProductionCost"], 0),
      costPerSqft: asNum(b["costPerSqft"], 0),
      saleAmount: asOptNum(b["saleAmount"]),
      buyerName: asOptStr(b["buyerName"]),
      provisionalRate: asNum(b["provisionalRate"], 0),
    });
  }

  // Tier 2: Finished Slabs & Companion Financials
  for (const s of finishedSlabs) {
    const sid = asStr(s["slabId"]);
    const resolvedColor =
      canonicalColorByKey.get(normalizeColorKey(s["stoneColor"])) ?? asStr(s["stoneColor"]).trim();
    const avail = asNum(s["availableSqft"], 0);
    const costPerSqft = asNum(s["costPerSqft"], 0);
    const slabNorm = normalizeSlabStatus(s["status"]);
    if (slabNorm.normalizedFromLegacy && slabNorm.value) {
      warnings.push(`Normalized finished_slabs '${sid}' status '${slabNorm.rawLabel}' -> '${slabNorm.value}'.`);
    }

    await addDoc("finished_slabs", sid, 2, {
      slabId: sid,
      blockNumber: asStr(s["blockNumber"]),
      stoneColor: resolvedColor,
      dateProduced: Math.trunc(asNum(s["dateProduced"], 0)),
      totalSqft: asNum(s["totalSqft"], 0),
      soldSqft: asNum(s["soldSqft"], 0),
      availableSqft: avail,
      status: slabNorm.value ?? asStr(s["status"], "IN_STOCK"),
      lengthInches: asNum(s["lengthInches"], 0),
      widthInches: asNum(s["widthInches"], 0),
      quantityPieces: (() => {
        const q = Math.trunc(asNum(s["quantityPieces"], 1));
        return q === 0 ? 0 : q;
      })(),
      notes: asStr(s["notes"], ""),
    });

    await addDoc("finished_slab_financials", sid, 2, {
      slabId: sid,
      blockNumber: asStr(s["blockNumber"]),
      costPerSqft,
      sellingRatePerSqft: asNum(s["sellingRatePerSqft"], 0),
      totalValuation: avail * costPerSqft,
    });
  }

  // Tier 2: Cutting Records & Companion Financials
  for (const cr of cuttingRecords) {
    const safeCrId = sanitizeFirestoreDocId(asStr(cr["id"]));
    const crNorm = normalizeCuttingRecordStatus(cr["status"]);
    if (crNorm.normalizedFromLegacy && crNorm.value) {
      warnings.push(`Normalized cutting_records '${safeCrId}' status '${crNorm.rawLabel}' -> '${crNorm.value}'.`);
    }

    await addDoc("cutting_records", safeCrId, 2, {
      id: safeCrId,
      recordId: safeCrId,
      blockNumber: asStr(cr["blockNumber"]),
      cuttingDate: Math.trunc(asNum(cr["cuttingDate"], 0)),
      cuttingDateString: asStr(cr["cuttingDateString"]),
      cutterName: asStr(cr["cutterName"]),
      producedSqft: asNum(cr["producedSqft"], 0),
      wasteTons: asNum(cr["wasteTons"], 0),
      status: crNorm.value ?? asStr(cr["status"], "COMPLETED"),
      notes: asStr(cr["notes"], ""),
      dispatchWeightTons: asNum(cr["dispatchWeightTons"], 0),
      completionDateString: asOptStr(cr["completionDateString"]),
      wastageSqft: asNum(cr["wastageSqft"], 0),
    });

    await addDoc("cutting_record_financials", safeCrId, 2, {
      id: safeCrId,
      recordId: safeCrId,
      blockNumber: asStr(cr["blockNumber"]),
      cutterCharges: asNum(cr["cutterCharges"], 0),
      cuttingRatePerTon: asNum(cr["cuttingRatePerTon"], 10000),
      bladeCharges: asNum(cr["bladeCharges"], 0),
      laborCharges: asNum(cr["laborCharges"], 0),
      loadingUnloadingCharges: asNum(cr["loadingUnloadingCharges"], 0),
      transportCharges: asNum(cr["transportCharges"], 0),
      totalCuttingCost: asNum(cr["totalCuttingCost"], 0),
      paidAmount: asNum(cr["paidAmount"], 0),
    });
  }

  // Tier 3: Transactions
  for (const t of transactions) {
    const safeTxnId = sanitizeFirestoreDocId(asStr(t["id"]));
    const txnType = asStr(t["type"]).trim();
    const rawColor = asOptStr(t["stoneColor"]);
    const resolvedTxnColor = rawColor
      ? (canonicalColorByKey.get(normalizeColorKey(rawColor)) ?? rawColor.trim())
      : null;
    const txnPurNorm = normalizePurchaseStatus(t["purchaseStatus"], {
      allowBlankOmit: txnType !== "PURCHASE",
      rejectMissing: txnType === "PURCHASE",
    });
    if (txnPurNorm.normalizedFromLegacy && txnPurNorm.value) {
      warnings.push(`Normalized transactions '${safeTxnId}' purchaseStatus '${txnPurNorm.rawLabel}' -> '${txnPurNorm.value}'.`);
    }

    await addDoc("transactions", safeTxnId, 3, {
      id: safeTxnId,
      date: Math.trunc(asNum(t["date"], 0)),
      dateString: asStr(t["dateString"]),
      type: txnType,
      partyName: asOptStr(t["partyName"]),
      description: asStr(t["description"]),
      amount: asNum(t["amount"], 0),
      paymentMethod: asStr(t["paymentMethod"], "Cash"),
      cashAccountId: asOptStr(t["cashAccountId"]),
      targetCashAccountId: asOptStr(t["targetCashAccountId"]),
      stoneColor: resolvedTxnColor,
      blockNumber: asOptStr(t["blockNumber"]),
      slabId: asOptStr(t["slabId"]),
      vehicleNumber: asOptStr(t["vehicleNumber"]),
      weightTons: asOptNum(t["weightTons"]),
      ratePerTon: asOptNum(t["ratePerTon"]),
      squareFeet: asOptNum(t["squareFeet"]),
      ratePerSqft: asOptNum(t["ratePerSqft"]),
      freightAmount: asOptNum(t["freightAmount"]),
      paidAmount: asOptNum(t["paidAmount"]),
      notes: asOptStr(t["notes"]),
      createdAt: Math.trunc(asNum(t["createdAt"], Date.now())),
      isReversed: asBool(t["isReversed"], false),
      reversalOfTxnId: asOptStr(t["reversalOfTxnId"]),
      invoiceNumber: asOptStr(t["invoiceNumber"]),
      saleCategory: asOptStr(t["saleCategory"]),
      parentInvoiceId: asOptStr(t["parentInvoiceId"]),
      paymentStatus: asOptStr(t["paymentStatus"]),
      purchaseStatus: txnPurNorm.omitField
        ? null
        : (txnPurNorm.value ?? (t["purchaseStatus"] === null || t["purchaseStatus"] === undefined ? "<missing>" : String(t["purchaseStatus"]))),
    });
  }

  // Tier 3: Journal Entries
  for (const je of journalEntries) {
    const safeJeId = sanitizeFirestoreDocId(asStr(je["id"]));
    await addDoc("journal_entries", safeJeId, 3, {
      id: safeJeId,
      transactionId: asStr(je["transactionId"]),
      date: Math.trunc(asNum(je["date"], 0)),
      reference: asStr(je["reference"]),
      description: asStr(je["description"]),
    });
  }

  // Tier 3: Journal Lines (canonically sorted)
  const sortedJournalLines = [...journalLines].sort((a, b) => {
    const cmpJe = asStr(a["journalEntryId"]).localeCompare(asStr(b["journalEntryId"]));
    if (cmpJe !== 0) return cmpJe;
    const cmpAcc = asStr(a["accountId"]).localeCompare(asStr(b["accountId"]));
    if (cmpAcc !== 0) return cmpAcc;
    const cmpDeb = asNum(a["debit"], 0) - asNum(b["debit"], 0);
    if (cmpDeb !== 0) return cmpDeb;
    const cmpCred = asNum(a["credit"], 0) - asNum(b["credit"], 0);
    if (cmpCred !== 0) return cmpCred;
    const cmpDesc = asStr(a["description"]).localeCompare(asStr(b["description"]));
    if (cmpDesc !== 0) return cmpDesc;
    return asNum(a["id"], 0) - asNum(b["id"], 0);
  });

  const perEntryLineIdx = new Map<string, number>();
  for (const jl of sortedJournalLines) {
    const jeId = asStr(jl["journalEntryId"]);
    const idx = perEntryLineIdx.get(jeId) ?? 0;
    perEntryLineIdx.set(jeId, idx + 1);
    const safeJeId = sanitizeFirestoreDocId(jeId);
    const accId = asStr(jl["accountId"]).trim();
    const debit = asNum(jl["debit"], 0);
    const credit = asNum(jl["credit"], 0);
    const description = asStr(jl["description"]).trim();
    const sig = `${safeJeId}|${idx}|${accId}|${debit.toFixed(2)}|${credit.toFixed(2)}|${description}`;
    const lineHash = (await sha256Hex(sig)).slice(0, 12);
    const lineDocId = `jl_${safeJeId}_${idx}_${lineHash}`;

    await addDoc("journal_lines", lineDocId, 3, {
      id: lineDocId,
      journalEntryId: jeId,
      accountId: asStr(jl["accountId"]),
      accountName: asStr(jl["accountName"]),
      debit,
      credit,
      description: asStr(jl["description"]),
      lineIndex: idx,
    });
  }

  // Tier 4: Audit Logs (sorted deterministically; strictly compliant with firestore.rules historical rule)
  const auditSigCounts = new Map<string, number>();
  const sortedAuditLogs = [...auditLogs].sort((a, b) => {
    const cmpTs = asNum(a["timestamp"], 0) - asNum(b["timestamp"], 0);
    if (cmpTs !== 0) return cmpTs;
    const cmpAct = asStr(a["action"]).localeCompare(asStr(b["action"]));
    if (cmpAct !== 0) return cmpAct;
    return asStr(a["details"]).localeCompare(asStr(b["details"]));
  });

  for (const log of sortedAuditLogs) {
    const rawTs = Math.trunc(asNum(log["timestamp"], 0));
    const action = asStr(log["action"]);
    const details = asStr(log["details"]);
    const contentSig = `${rawTs}|${action}|${details}`;
    const contentHash = (await sha256Hex(contentSig)).slice(0, 12);
    const occurrence = auditSigCounts.get(contentSig) ?? 0;
    auditSigCounts.set(contentSig, occurrence + 1);

    const logDocId =
      occurrence === 0
        ? `log_${rawTs}_${contentHash}`
        : `log_${rawTs}_${contentHash}_${occurrence}`;

    if (rawTs <= 0) {
      errors.push(`Audit log '${logDocId}' has non-positive historical timestamp (${rawTs}).`);
    }
    const safeTsMs = Math.max(1, rawTs);
    await addDoc("audit_logs", logDocId, 4, {
      id: logDocId,
      timestamp: Timestamp.fromMillis(safeTsMs),
      historicalTimestampMs: safeTsMs,
      action,
      details,
      isMigratedHistoricalLog: true,
      migrationActorUid: actorUid,
      migrationActorEmail: actorEmail,
    });
  }

  const projectedCountsByCollection: Record<string, number> = {};
  for (const spec of MIGRATION_COLLECTION_SPECS) {
    projectedCountsByCollection[spec.collection] = 0;
  }
  for (const d of docs) {
    projectedCountsByCollection[d.collection] =
      (projectedCountsByCollection[d.collection] ?? 0) + 1;
  }

  const totalCompanionFinancialDocs =
    (projectedCountsByCollection["raw_block_financials"] ?? 0) +
    (projectedCountsByCollection["finished_slab_financials"] ?? 0) +
    (projectedCountsByCollection["cutting_record_financials"] ?? 0);

  if (totalCompanionFinancialDocs !== EXPECTED_FINANCIAL_COMPANION_DOCS) {
    errors.push(
      `Companion financial documents mismatch: expected ${EXPECTED_FINANCIAL_COMPANION_DOCS}, projected ${totalCompanionFinancialDocs}.`
    );
  }
  if (docs.length !== EXPECTED_TOTAL_FIRESTORE_DOCS) {
    errors.push(
      `Projected Firestore documents mismatch: expected ${EXPECTED_TOTAL_FIRESTORE_DOCS}, projected ${docs.length}.`
    );
  }

  // Pre-flight check every projected document against all firestore.rules allow-create constraints
  for (const projectedDoc of docs) {
    const ruleErrors = validateProjectedDocAgainstFirestoreRules(projectedDoc, {
      uid: actorUid,
      email: actorEmail,
    });
    for (const re of ruleErrors) {
      errors.push(re);
    }
  }

  // Group into ordered batches (Tier 1 -> Tier 4, max 200 ops/batch)
  const batches: MigrationBatch[] = [];
  let seq = 1;
  for (const spec of MIGRATION_COLLECTION_SPECS) {
    const colDocs = docs.filter((d) => d.collection === spec.collection);
    for (let i = 0; i < colDocs.length; i += MAX_OPS_PER_BATCH) {
      const chunk = colDocs.slice(i, i + MAX_OPS_PER_BATCH);
      const batchIdx = Math.floor(i / MAX_OPS_PER_BATCH) + 1;
      batches.push({
        batchId: `tier${spec.tier}_${spec.collection}_batch_${batchIdx}`,
        sequenceNumber: seq++,
        syncOrderTier: spec.tier,
        collection: spec.collection,
        operations: chunk,
      });
    }
  }

  return {
    isValid: errors.length === 0,
    fileName,
    fileSizeBytes,
    sha256,
    createdDate: asStr(root["createdDate"], ""),
    backupTimestamp: asNum(root["timestamp"], 0),
    sourceCounts,
    countRows,
    totalSourceRecords,
    totalCompanionFinancialDocs,
    totalProjectedDocs: docs.length,
    projectedCountsByCollection,
    journalTotalDebits,
    journalTotalCredits,
    trialBalanceTotalDebits: tbDebits,
    trialBalanceTotalCredits: tbCredits,
    trialBalanceDelta: tbDelta,
    errors,
    warnings,
    documents: docs,
    batches,
  };
}

function normalizeComparableValue(value: unknown): unknown {
  if (value === null || value === undefined) return null;
  if (value instanceof Timestamp) {
    return `ts:${value.toMillis()}`;
  }
  if (
    typeof value === "object" &&
    "toMillis" in value &&
    typeof (value as { toMillis?: unknown }).toMillis === "function"
  ) {
    return `ts:${(value as { toMillis: () => number }).toMillis()}`;
  }
  if (
    typeof value === "object" &&
    "seconds" in value &&
    "nanoseconds" in value &&
    typeof (value as { seconds?: unknown }).seconds === "number" &&
    typeof (value as { nanoseconds?: unknown }).nanoseconds === "number"
  ) {
    const tsObj = value as { seconds: number; nanoseconds: number };
    return `ts:${tsObj.seconds * 1000 + Math.floor(tsObj.nanoseconds / 1e6)}`;
  }
  return value;
}

export function diffProjectedAndRemoteDoc(
  localPayload: Record<string, unknown>,
  remoteData: Record<string, unknown>
): readonly {
  readonly field: string;
  readonly localValue: unknown;
  readonly remoteValue: unknown;
}[] {
  const ignoredKeys = new Set(["updatedAt"]);
  const keys = new Set([
    ...Object.keys(localPayload).filter((k) => !ignoredKeys.has(k)),
    ...Object.keys(remoteData).filter((k) => !ignoredKeys.has(k)),
  ]);
  const diffs: { field: string; localValue: unknown; remoteValue: unknown }[] = [];

  for (const field of Array.from(keys).sort()) {
    const lv = normalizeComparableValue(localPayload[field]);
    const rv = normalizeComparableValue(remoteData[field]);
    if (lv === null && rv === null) continue;
    if (typeof lv === "number" && typeof rv === "number") {
      if (Math.abs(lv - rv) > 1e-6) {
        diffs.push({ field, localValue: lv, remoteValue: rv });
      }
      continue;
    }
    if (lv !== rv) {
      diffs.push({ field, localValue: lv, remoteValue: rv });
    }
  }
  return diffs;
}

export async function runRemoteConflictPreCheck(options: {
  readonly validation: BackupValidationResult;
  readonly firestore: Firestore | null;
  readonly boundDatabaseId?: string;
  readonly collectionReader?: CollectionReader;
}): Promise<RemotePreCheckResult> {
  const boundDatabaseId = options.boundDatabaseId ?? firebaseRuntime.boundDatabaseId;
  const reader =
    options.collectionReader ??
    (options.firestore ? createFirestoreCollectionReader(options.firestore, boundDatabaseId) : null);

  if (!reader) {
    throw new Error("Firestore reader is unavailable. Verify Firebase Web configuration.");
  }

  const remoteByCollection = new Map<string, Map<string, RawFirestoreDoc>>();
  await Promise.all(
    MIGRATION_COLLECTION_SPECS.map(async (spec) => {
      const docs = await reader(EXPECTED_ORG_ID, spec.collection);
      remoteByCollection.set(
        spec.collection,
        new Map(docs.map((d) => [d.id, d]))
      );
    })
  );

  const pendingDocs: ProjectedMigrationDoc[] = [];
  const identicalPaths: string[] = [];
  const conflicts: MigrationConflictItem[] = [];
  const rows: CollectionPreCheckRow[] = [];

  for (const spec of MIGRATION_COLLECTION_SPECS) {
    const colDocs = options.validation.documents.filter((d) => d.collection === spec.collection);
    const remoteMap = remoteByCollection.get(spec.collection) ?? new Map<string, RawFirestoreDoc>();
    const projectedIds = new Set(colDocs.map((d) => d.documentId));

    let identicalCount = 0;
    let pendingCount = 0;
    let conflictCount = 0;

    for (const op of colDocs) {
      const existing = remoteMap.get(op.documentId);
      if (!existing) {
        pendingDocs.push(op);
        pendingCount++;
      } else {
        const diffs = diffProjectedAndRemoteDoc(op.payload, existing.data);
        if (diffs.length === 0) {
          identicalPaths.push(op.fullPath);
          identicalCount++;
        } else {
          conflicts.push({
            fullPath: op.fullPath,
            collection: op.collection,
            documentId: op.documentId,
            differingFields: diffs,
          });
          conflictCount++;
        }
      }
    }

    let extraRemote = 0;
    for (const remoteId of remoteMap.keys()) {
      if (!projectedIds.has(remoteId)) extraRemote++;
    }

    rows.push({
      collection: spec.collection,
      path: `organizations/${EXPECTED_ORG_ID}/${spec.collection}`,
      expectedCount: spec.expectedCount,
      projectedCount: colDocs.length,
      remoteExistingCount: remoteMap.size,
      identicalSkippedCount: identicalCount,
      pendingCreateCount: pendingCount,
      conflictCount,
      unexpectedExtraRemoteCount: extraRemote,
    });
  }

  return {
    checkedAt: Date.now(),
    canExecute: options.validation.isValid && conflicts.length === 0,
    totalProjected: options.validation.totalProjectedDocs,
    totalRemoteExisting: rows.reduce((s, r) => s + r.remoteExistingCount, 0),
    totalIdenticalSkipped: identicalPaths.length,
    totalPendingCreate: pendingDocs.length,
    totalConflicts: conflicts.length,
    conflicts,
    pendingDocs,
    identicalPaths,
    rows,
  };
}

export function checkpointStorageKey(backupSha256: string): string {
  return `salza_historical_migration_v1_${EXPECTED_ORG_ID}_${backupSha256.slice(0, 16)}`;
}

export function loadLocalMigrationCheckpoint(backupSha256: string): MigrationCheckpointState {
  const empty: MigrationCheckpointState = {
    orgId: EXPECTED_ORG_ID,
    backupSha256,
    completedBatchIds: [],
    appliedDocumentPaths: [],
    updatedAtMs: 0,
  };
  try {
    if (typeof globalThis.localStorage === "undefined") return empty;
    const raw = globalThis.localStorage.getItem(checkpointStorageKey(backupSha256));
    if (!raw) return empty;
    const parsed = JSON.parse(raw) as Partial<MigrationCheckpointState>;
    if (parsed.backupSha256 !== backupSha256 || parsed.orgId !== EXPECTED_ORG_ID) return empty;
    return {
      orgId: EXPECTED_ORG_ID,
      backupSha256,
      completedBatchIds: Array.isArray(parsed.completedBatchIds) ? parsed.completedBatchIds : [],
      appliedDocumentPaths: Array.isArray(parsed.appliedDocumentPaths) ? parsed.appliedDocumentPaths : [],
      updatedAtMs: typeof parsed.updatedAtMs === "number" ? parsed.updatedAtMs : 0,
    };
  } catch {
    return empty;
  }
}

export function saveLocalMigrationCheckpoint(state: MigrationCheckpointState): void {
  try {
    if (typeof globalThis.localStorage === "undefined") return;
    globalThis.localStorage.setItem(checkpointStorageKey(state.backupSha256), JSON.stringify(state));
  } catch {
    // Ignore storage quota errors; remote pre-check still guarantees zero duplicates.
  }
}

export function createFirestoreBatchExecutor(firestore: Firestore): BatchWriteExecutor {
  return {
    writeBatchDocuments: async (docsToCreate: readonly ProjectedMigrationDoc[]) => {
      if (docsToCreate.length === 0) return;
      if (docsToCreate.length > MAX_OPS_PER_BATCH) {
        throw new Error(`Batch exceeds safe cap of ${MAX_OPS_PER_BATCH} operations.`);
      }
      const batch = writeBatch(firestore);
      for (const item of docsToCreate) {
        const ref = doc(firestore, "organizations", EXPECTED_ORG_ID, item.collection, item.documentId);
        batch.set(ref, {
          ...item.payload,
          updatedAt: serverTimestamp(),
        });
      }
      await batch.commit();
    },
  };
}

export async function verifyLivePostMigration(options: {
  readonly firestore: Firestore | null;
  readonly boundDatabaseId?: string;
  readonly collectionReader?: CollectionReader;
}): Promise<PostMigrationVerificationResult> {
  const boundDatabaseId = options.boundDatabaseId ?? firebaseRuntime.boundDatabaseId;
  const reader =
    options.collectionReader ??
    (options.firestore ? createFirestoreCollectionReader(options.firestore, boundDatabaseId) : null);

  if (!reader) {
    throw new Error("Firestore reader is unavailable for post-migration read-back.");
  }

  const readDocsByCol = new Map<MigrationCollectionName, readonly RawFirestoreDoc[]>();
  await Promise.all(
    MIGRATION_COLLECTION_SPECS.map(async (spec) => {
      const docs = await reader(EXPECTED_ORG_ID, spec.collection);
      readDocsByCol.set(spec.collection, docs);
    })
  );

  const errors: string[] = [];
  const rows: PostMigrationCollectionVerification[] = MIGRATION_COLLECTION_SPECS.map((spec) => {
    const actual = readDocsByCol.get(spec.collection)?.length ?? 0;
    const matches = actual === spec.expectedCount;
    if (!matches) {
      errors.push(
        `Read-back count mismatch for '${spec.collection}': expected ${spec.expectedCount}, found ${actual}.`
      );
    }
    return {
      collection: spec.collection,
      path: `organizations/${EXPECTED_ORG_ID}/${spec.collection}`,
      expectedCount: spec.expectedCount,
      actualReadBackCount: actual,
      matches,
    };
  });

  const accDocs = (readDocsByCol.get("accounts") ?? []).map((d) => d.data as unknown as ErpAccount);
  const jlDocs = (readDocsByCol.get("journal_lines") ?? []).map((d) => d.data as unknown as ErpJournalLine);
  const { tbDebits, tbCredits, tbDelta } = buildTrialBalanceTotals(
    accDocs as unknown as Record<string, unknown>[],
    jlDocs as unknown as Record<string, unknown>[]
  );
  const isAccountingBalanced = tbDelta < 0.01 && tbDebits > 0;
  if (!isAccountingBalanced) {
    errors.push(
      `Read-back Trial Balance mismatch: Debits=${tbDebits.toFixed(2)}, Credits=${tbCredits.toFixed(2)}, Delta=${tbDelta.toFixed(2)}.`
    );
  }

  return {
    verifiedAt: Date.now(),
    allCountsMatch: rows.every((r) => r.matches),
    totalExpected: EXPECTED_TOTAL_FIRESTORE_DOCS,
    totalReadBack: rows.reduce((s, r) => s + r.actualReadBackCount, 0),
    trialBalanceTotalDebits: tbDebits,
    trialBalanceTotalCredits: tbCredits,
    trialBalanceDelta: tbDelta,
    isAccountingBalanced,
    rows,
    errors,
  };
}

export async function executeApprovedHistoricalMigration(options: {
  readonly ownerVerification: OwnerVerificationResult;
  readonly validation: BackupValidationResult;
  readonly firestore: Firestore | null;
  readonly boundDatabaseId?: string;
  readonly collectionReader?: CollectionReader;
  readonly batchExecutor?: BatchWriteExecutor;
  readonly onProgress?: (info: {
    readonly completedBatches: number;
    readonly totalBatches: number;
    readonly createdSoFar: number;
    readonly skippedSoFar: number;
    readonly currentBatchId: string;
  }) => void;
}): Promise<HistoricalMigrationExecutionResult> {
  const logs: string[] = [];
  const { ownerVerification, validation, firestore } = options;
  const boundDatabaseId = options.boundDatabaseId ?? firebaseRuntime.boundDatabaseId;

  if (!ownerVerification.eligible) {
    return {
      status: "BLOCKED",
      createdCount: 0,
      identicalSkippedCount: 0,
      failedCount: 0,
      conflictCount: 0,
      executedBatches: 0,
      totalBatches: validation.batches.length,
      logs: [`BLOCKED: ${ownerVerification.reason}`],
      errorMessage: ownerVerification.reason,
      readBackVerification: null,
    };
  }

  if (!validation.isValid) {
    return {
      status: "BLOCKED",
      createdCount: 0,
      identicalSkippedCount: 0,
      failedCount: 0,
      conflictCount: 0,
      executedBatches: 0,
      totalBatches: validation.batches.length,
      logs: [`BLOCKED: Backup validation failed (${validation.errors[0] ?? "unknown error"}).`],
      errorMessage: validation.errors[0] ?? "Backup validation failed.",
      readBackVerification: null,
    };
  }

  if (
    validation.totalProjectedDocs !== EXPECTED_TOTAL_FIRESTORE_DOCS ||
    validation.trialBalanceDelta >= 0.01 ||
    validation.batches.some((b) => b.operations.length > MAX_OPS_PER_BATCH)
  ) {
    const msg =
      validation.trialBalanceDelta >= 0.01
        ? `Trial Balance imbalance detected (delta=${validation.trialBalanceDelta.toFixed(2)}).`
        : `Invalid migration manifest (docs=${validation.totalProjectedDocs}, expected=${EXPECTED_TOTAL_FIRESTORE_DOCS}).`;
    return {
      status: "BLOCKED",
      createdCount: 0,
      identicalSkippedCount: 0,
      failedCount: 0,
      conflictCount: 0,
      executedBatches: 0,
      totalBatches: validation.batches.length,
      logs: [`BLOCKED: ${msg}`],
      errorMessage: msg,
      readBackVerification: null,
    };
  }

  const executor =
    options.batchExecutor ?? (firestore ? createFirestoreBatchExecutor(firestore) : null);
  if (!executor) {
    return {
      status: "FAILED",
      createdCount: 0,
      identicalSkippedCount: 0,
      failedCount: validation.totalProjectedDocs,
      conflictCount: 0,
      executedBatches: 0,
      totalBatches: validation.batches.length,
      logs: ["ERROR: Firestore batch executor is unavailable."],
      errorMessage: "Firestore batch executor is unavailable.",
      readBackVerification: null,
    };
  }

  // Always run fresh read-only remote conflict check right before writing
  const preCheck = await runRemoteConflictPreCheck({
    validation,
    firestore,
    boundDatabaseId,
    ...(options.collectionReader ? { collectionReader: options.collectionReader } : {}),
  });

  if (preCheck.totalConflicts > 0) {
    const first = preCheck.conflicts[0]!;
    const msg = `CONFLICT DETECTED (${preCheck.totalConflicts} doc(s)). First conflict at '${first.fullPath}' (${first.differingFields.map((f) => f.field).join(", ")}). Stopped without overwriting.`;
    return {
      status: "BLOCKED",
      createdCount: 0,
      identicalSkippedCount: preCheck.totalIdenticalSkipped,
      failedCount: 0,
      conflictCount: preCheck.totalConflicts,
      executedBatches: 0,
      totalBatches: validation.batches.length,
      logs: [msg],
      errorMessage: msg,
      readBackVerification: null,
    };
  }

  const pendingPathSet = new Set(preCheck.pendingDocs.map((d) => d.fullPath));
  const checkpoint = loadLocalMigrationCheckpoint(validation.sha256);
  const completedBatchIds = new Set(checkpoint.completedBatchIds);
  const appliedPaths = new Set(checkpoint.appliedDocumentPaths);

  let createdCount = 0;
  let identicalSkippedCount = 0;
  let executedBatches = 0;

  logs.push(
    `Starting authenticated one-time historical migration to ${EXPECTED_PROJECT_ID}/${boundDatabaseId}/organizations/${EXPECTED_ORG_ID} (Pending=${preCheck.totalPendingCreate}, IdenticalSkipped=${preCheck.totalIdenticalSkipped}).`
  );

  for (let i = 0; i < validation.batches.length; i++) {
    const batch = validation.batches[i]!;
    const batchPendingOps = batch.operations.filter((op) => pendingPathSet.has(op.fullPath));
    const batchSkipped = batch.operations.length - batchPendingOps.length;
    identicalSkippedCount += batchSkipped;

    if (batchPendingOps.length === 0) {
      completedBatchIds.add(batch.batchId);
      saveLocalMigrationCheckpoint({
        orgId: EXPECTED_ORG_ID,
        backupSha256: validation.sha256,
        completedBatchIds: Array.from(completedBatchIds),
        appliedDocumentPaths: Array.from(appliedPaths),
        updatedAtMs: Date.now(),
      });
      executedBatches++;
      options.onProgress?.({
        completedBatches: executedBatches,
        totalBatches: validation.batches.length,
        createdSoFar: createdCount,
        skippedSoFar: identicalSkippedCount,
        currentBatchId: batch.batchId,
      });
      logs.push(`SKIPPED batch ${batch.batchId}: all ${batch.operations.length} docs already match live Firestore.`);
      continue;
    }

    try {
      await executor.writeBatchDocuments(batchPendingOps);
      for (const op of batchPendingOps) {
        appliedPaths.add(op.fullPath);
        pendingPathSet.delete(op.fullPath);
        createdCount++;
      }
      completedBatchIds.add(batch.batchId);
      saveLocalMigrationCheckpoint({
        orgId: EXPECTED_ORG_ID,
        backupSha256: validation.sha256,
        completedBatchIds: Array.from(completedBatchIds),
        appliedDocumentPaths: Array.from(appliedPaths),
        updatedAtMs: Date.now(),
      });
      executedBatches++;
      options.onProgress?.({
        completedBatches: executedBatches,
        totalBatches: validation.batches.length,
        createdSoFar: createdCount,
        skippedSoFar: identicalSkippedCount,
        currentBatchId: batch.batchId,
      });
      logs.push(`COMMITTED batch ${batch.batchId}: ${batchPendingOps.length} docs written (${batchSkipped} skipped).`);
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      logs.push(`FAILED batch ${batch.batchId}: ${msg}`);

      const lowerMsg = msg.toLowerCase();
      let diagnosticHint = "";
      if (lowerMsg.includes("permission") || lowerMsg.includes("missing or insufficient")) {
        const docRuleIssues: string[] = [];
        for (const op of batchPendingOps) {
          const issues = validateProjectedDocAgainstFirestoreRules(op, {
            uid: ownerVerification.uid ?? EXPECTED_OWNER_UID,
            email: ownerVerification.email ?? EXPECTED_OWNER_EMAIL,
          });
          docRuleIssues.push(...issues);
        }
        if (docRuleIssues.length > 0) {
          diagnosticHint = ` Schema violations in '${batch.batchId}': ${docRuleIssues.slice(0, 5).join(" | ")}`;
          logs.push(diagnosticHint.trim());
        } else {
          const phase3c8RawBlocks = batchPendingOps
            .filter((op) => {
              if (op.collection !== "raw_blocks") return false;
              const cs = op.payload["cuttingStatus"];
              const ps = op.payload["purchaseStatus"];
              return cs === "PROCESSING" || cs === "REVERSED" || ps === "REVISED" || ps === "REVERSED";
            })
            .map((op) => `${op.documentId}(cuttingStatus=${String(op.payload["cuttingStatus"])},purchaseStatus=${String(op.payload["purchaseStatus"])})`);
          const blockDetail =
            phase3c8RawBlocks.length > 0
              ? ` Phase 3C-8 records in batch: ${phase3c8RawBlocks.join(", ")}.`
              : "";
          diagnosticHint =
            ` All ${batchPendingOps.length} docs in '${batch.batchId}' conform to local firestore.rules.proposed.${blockDetail}` +
            ` Ensure firestore.rules.proposed is published to live named database '${boundDatabaseId}'.`;
          logs.push(diagnosticHint.trim());
        }
      }

      const remainingFailed = validation.batches
        .slice(i)
        .reduce((sum, b) => sum + b.operations.filter((op) => pendingPathSet.has(op.fullPath)).length, 0);

      return {
        status: createdCount > 0 ? "PARTIAL" : "FAILED",
        createdCount,
        identicalSkippedCount,
        failedCount: remainingFailed,
        conflictCount: 0,
        executedBatches,
        totalBatches: validation.batches.length,
        logs,
        errorMessage: `Batch '${batch.batchId}' failed: ${msg}.${diagnosticHint} Resume safely by clicking Execute One-Time Migration again.`,
        readBackVerification: null,
      };
    }
  }

  // Independent read-back verification from live Firestore
  const readBackVerification = await verifyLivePostMigration({
    firestore,
    boundDatabaseId,
    ...(options.collectionReader ? { collectionReader: options.collectionReader } : {}),
  });

  const isCompleteSuccess = readBackVerification.allCountsMatch && readBackVerification.isAccountingBalanced;
  if (!isCompleteSuccess) {
    logs.push(...readBackVerification.errors);
  } else {
    logs.push(
      `VERIFIED live read-back: ${readBackVerification.totalReadBack}/${readBackVerification.totalExpected} documents across 13 collections; Trial Balance Debits=Credits=Rs. ${readBackVerification.trialBalanceTotalDebits.toFixed(2)}.`
    );
  }

  return {
    status: isCompleteSuccess ? "SUCCESS" : "PARTIAL",
    createdCount,
    identicalSkippedCount,
    failedCount: 0,
    conflictCount: 0,
    executedBatches,
    totalBatches: validation.batches.length,
    logs,
    errorMessage: isCompleteSuccess ? null : (readBackVerification.errors[0] ?? "Read-back verification mismatch."),
    readBackVerification,
  };
}

// Re-export unused Firestore collection helper type cleanly for tests if needed
export { collection, getDocs };
