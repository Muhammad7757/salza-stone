import {
  collection,
  doc,
  getDoc,
  getDocFromServer,
  onSnapshot,
  runTransaction,
  serverTimestamp,
  type DocumentData,
  type DocumentReference,
  type Firestore,
  type Transaction,
  type Unsubscribe,
} from "firebase/firestore";
import type {
  AuthenticatedIdentity,
  ErpAccount,
  ErpAuditLog,
  ErpCuttingRecord,
  ErpFinishedSlab,
  ErpJournalEntry,
  ErpJournalLine,
  ErpRawBlock,
  ErpSlabWidth,
  ErpStoneColor,
  ErpTransaction,
  OrganizationAuthorization,
  VerifiedUserRole,
  WebSyncOutcome,
} from "../types/erp";
import { firebaseProjectMetadata } from "../config/firebase.ts";
import {
  canViewFinancialData,
  isAuthorizationVerified,
  mapAccount,
  mapAuditLog,
  mapCuttingRecord,
  mapFinishedSlab,
  mapJournalEntry,
  mapJournalLine,
  mapRawBlock,
  mapSlabWidth,
  mapStoneColor,
  mapTransaction,
} from "./firestoreReadRepository.ts";
import type { TransactionFieldUpdate } from "./erpTransactionEngine.ts";

/**
 * Salza Stone Web ERP — Two-Way Firestore Sync Service
 *
 * Enforces:
 * 1. Exact Firestore rules whitelists and optimistic version increments (`version == resource.data.version + 1`).
 * 2. Atomic Firestore `runTransaction` read-check-write guarantees + remote server read-back verification.
 * 3. Append-only journal_entries, journal_lines, and audit_logs (`authorUid`, `authorEmail`, `serverTimestamp()`).
 * 4. Operational vs financial split (`raw_blocks` vs `raw_block_financials`, `finished_slabs` vs `finished_slab_financials`, `cutting_records` vs `cutting_record_financials`).
 * 5. Strict STAFF financial isolation (never subscribe to any financial collections when role is STAFF).
 * 6. Production safety guard (`liveSyncEnabled === false` blocks non-emulator writes).
 */

export const TRANSACTION_UPDATE_WHITELIST: ReadonlySet<string> = new Set([
  "paidAmount",
  "paymentStatus",
  "notes",
  "isReversed",
  "reversalOfTxnId",
  "version",
  "idempotencyKey",
  "updatedAt",
]);

const RAW_BLOCK_FINANCIAL_KEYS: ReadonlySet<string> = new Set([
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
]);

const FINISHED_SLAB_FINANCIAL_KEYS: ReadonlySet<string> = new Set([
  "costPerSqft",
  "sellingRatePerSqft",
  "totalValuation",
]);

export const STAFF_ALLOWED_AUDIT_ACTIONS: ReadonlySet<string> = new Set([
  "BLOCK_DISPATCHED",
  "CUTTING_COMPLETED",
  "SLAB_INVENTORY_ADJUSTED",
  "YARD_NOTE_ADDED",
  "INVENTORY_CHECK",
]);

export interface WebSyncMutationResult {
  readonly outcome: WebSyncOutcome;
  readonly verifiedReadBack: boolean;
  readonly version?: number | undefined;
  readonly reason?: string | undefined;
}

export function isEmulatorEnvironment(): boolean {
  if (typeof import.meta !== "undefined") {
    const env = (import.meta as unknown as { env?: Record<string, string | undefined> }).env;
    if (env?.["VITE_USE_EMULATOR"] === "true") {
      return true;
    }
  }
  return false;
}

export function shouldSubscribeToFinancialTransactions(
  authorization: OrganizationAuthorization
): boolean {
  return (
    isAuthorizationVerified(authorization) &&
    Boolean(authorization.orgId) &&
    canViewFinancialData(authorization.role)
  );
}

function canExecuteFirestoreWrite(
  firestore: Firestore | null,
  authorization: OrganizationAuthorization,
  requireFinancialAccess = true
): firestore is Firestore {
  if (!firestore) {
    throw new Error("Firestore instance is not available.");
  }
  if (!isAuthorizationVerified(authorization) || !authorization.orgId) {
    throw new Error("Unauthorized: Active organization membership required.");
  }
  if (requireFinancialAccess && !canViewFinancialData(authorization.role)) {
    throw new Error(
      `Forbidden: Financial write requires ADMIN or MANAGER role (got ${authorization.role}).`
    );
  }
  if (!firebaseProjectMetadata.liveSyncEnabled && !isEmulatorEnvironment()) {
    console.warn("WRITE_GUARD: Production write blocked because liveSyncEnabled is false.");
    return false;
  }
  return true;
}

function nextVersionAndKey(
  remoteVersion: unknown,
  prefix: string,
  docId: string
): {
  version: number;
  idempotencyKey: string;
} {
  const baseVersion =
    typeof remoteVersion === "number" && Number.isFinite(remoteVersion) && remoteVersion >= 1
      ? Math.floor(remoteVersion)
      : 1;
  const nextVersion = baseVersion + 1;
  return {
    version: nextVersion,
    idempotencyKey: `${prefix}_${docId}_v${nextVersion}_${Date.now()}`,
  };
}

export function buildTransactionCreatePayload(txn: ErpTransaction): Record<string, unknown> {
  return {
    id: txn.id,
    date: txn.date,
    dateString: txn.dateString,
    type: txn.type,
    partyName: txn.partyName ?? null,
    description: txn.description,
    amount: txn.amount,
    paymentMethod: txn.paymentMethod,
    cashAccountId: txn.cashAccountId ?? null,
    targetCashAccountId: txn.targetCashAccountId ?? null,
    stoneColor: txn.stoneColor ?? null,
    blockNumber: txn.blockNumber ?? null,
    slabId: txn.slabId ?? null,
    vehicleNumber: txn.vehicleNumber ?? null,
    weightTons: txn.weightTons ?? null,
    ratePerTon: txn.ratePerTon ?? null,
    squareFeet: txn.squareFeet ?? null,
    ratePerSqft: txn.ratePerSqft ?? null,
    freightAmount: txn.freightAmount ?? null,
    paidAmount: txn.paidAmount ?? null,
    notes: txn.notes ?? null,
    createdAt: txn.createdAt,
    isReversed: txn.isReversed,
    reversalOfTxnId: txn.reversalOfTxnId ?? null,
    invoiceNumber: txn.invoiceNumber ?? null,
    saleCategory: txn.saleCategory ?? null,
    parentInvoiceId: txn.parentInvoiceId ?? null,
    paymentStatus: txn.paymentStatus ?? null,
    purchaseStatus: txn.purchaseStatus,
    version: Math.max(1, Math.floor(txn.version || 1)),
    idempotencyKey: txn.idempotencyKey || `web_txn_${txn.id}`,
    updatedAt: serverTimestamp(),
  };
}

export function buildTransactionUpdatePayload(params: {
  readonly txnId: string;
  readonly remoteVersion: number;
  readonly remoteIsReversed: boolean;
  readonly updates: TransactionFieldUpdate & {
    readonly isReversed?: boolean | undefined;
    readonly reversalOfTxnId?: string | null | undefined;
    readonly idempotencyKey?: string | undefined;
  };
  readonly includeServerTimestamp?: boolean | undefined;
}): Record<string, unknown> {
  const { txnId, remoteVersion, remoteIsReversed, updates, includeServerTimestamp = true } = params;

  if (remoteIsReversed && updates.isReversed === false) {
    throw new Error("SECURITY_BLOCK: Reversed transactions cannot be un-reversed.");
  }

  const nextVersion = Math.max(1, Math.floor(remoteVersion)) + 1;
  const candidate: Record<string, unknown> = {
    version: nextVersion,
    idempotencyKey: updates.idempotencyKey || `web_upd_${txnId}_v${nextVersion}_${Date.now()}`,
  };

  if (includeServerTimestamp) {
    candidate["updatedAt"] = serverTimestamp();
  }
  if (updates.paidAmount !== undefined) {
    candidate["paidAmount"] = updates.paidAmount;
  }
  if (updates.paymentStatus !== undefined) {
    candidate["paymentStatus"] = updates.paymentStatus;
  }
  if (updates.notes !== undefined) {
    candidate["notes"] = updates.notes;
  }
  if (updates.isReversed !== undefined) {
    candidate["isReversed"] = updates.isReversed;
  }
  if (updates.reversalOfTxnId !== undefined) {
    candidate["reversalOfTxnId"] = updates.reversalOfTxnId;
  }

  for (const key of Object.keys(candidate)) {
    if (!TRANSACTION_UPDATE_WHITELIST.has(key)) {
      delete candidate[key];
    }
  }
  return candidate;
}

export function buildRawBlockOperationalPayload(block: ErpRawBlock): Record<string, unknown> {
  const raw: Record<string, unknown> = {
    blockNumber: block.blockNumber,
    purchaseDate: block.purchaseDate,
    purchaseDateString: block.purchaseDateString,
    stoneColor: block.stoneColor,
    vehicleNumber: block.vehicleNumber,
    weightTons: block.weightTons,
    cuttingStatus: block.cuttingStatus,
    notes: block.notes,
    cuttingCompany: block.cuttingCompany ?? null,
    saleDateString: block.saleDateString ?? null,
    producedSqft: block.producedSqft,
    purchaseStatus: block.purchaseStatus,
    auditHistoryJson: block.auditHistoryJson,
    version: 1,
    idempotencyKey: `web_blk_${block.blockNumber}_v1`,
    updatedAt: serverTimestamp(),
  };
  for (const forbidden of RAW_BLOCK_FINANCIAL_KEYS) {
    delete raw[forbidden];
  }
  return raw;
}

export function buildRawBlockFinancialPayload(block: ErpRawBlock): Record<string, unknown> {
  return {
    blockNumber: block.blockNumber,
    supplierName: block.supplierName ?? "",
    ratePerTon: block.ratePerTon ?? 0,
    purchaseCost: block.purchaseCost ?? 0,
    freightCost: block.freightCost ?? 0,
    totalLandedCost: block.totalLandedCost ?? 0,
    cuttingCost: block.cuttingCost ?? 0,
    additionalCuttingCharges: block.additionalCuttingCharges ?? 0,
    totalProductionCost: block.totalProductionCost ?? 0,
    costPerSqft: block.costPerSqft ?? 0,
    saleAmount: block.saleAmount ?? null,
    buyerName: block.buyerName ?? null,
    provisionalRate: block.provisionalRate ?? 0,
    version: 1,
    idempotencyKey: `web_blk_fin_${block.blockNumber}_v1`,
    updatedAt: serverTimestamp(),
  };
}

export function buildFinishedSlabOperationalPayload(slab: ErpFinishedSlab): Record<string, unknown> {
  const raw: Record<string, unknown> = {
    slabId: slab.slabId,
    blockNumber: slab.blockNumber,
    stoneColor: slab.stoneColor,
    dateProduced: slab.dateProduced,
    totalSqft: slab.totalSqft,
    soldSqft: slab.soldSqft,
    availableSqft: slab.availableSqft,
    status: slab.status,
    lengthInches: slab.lengthInches,
    widthInches: slab.widthInches,
    quantityPieces: Math.max(0, Math.floor(slab.quantityPieces)),
    notes: slab.notes,
    version: 1,
    idempotencyKey: `web_slab_${slab.slabId}_v1`,
    updatedAt: serverTimestamp(),
  };
  for (const forbidden of FINISHED_SLAB_FINANCIAL_KEYS) {
    delete raw[forbidden];
  }
  return raw;
}

export function buildFinishedSlabFinancialPayload(slab: ErpFinishedSlab): Record<string, unknown> {
  return {
    slabId: slab.slabId,
    blockNumber: slab.blockNumber,
    costPerSqft: slab.costPerSqft ?? 0,
    sellingRatePerSqft: slab.sellingRatePerSqft ?? 0,
    totalValuation: slab.totalValuation ?? 0,
    version: 1,
    idempotencyKey: `web_slab_fin_${slab.slabId}_v1`,
    updatedAt: serverTimestamp(),
  };
}

export function buildCuttingRecordUpdatePayload(params: {
  readonly record: ErpCuttingRecord;
  readonly role: VerifiedUserRole | null;
  readonly remoteVersion: number;
}): Record<string, unknown> {
  const { record, role, remoteVersion } = params;
  const { version, idempotencyKey } = nextVersionAndKey(remoteVersion, "web_cut", record.id);

  const payload: Record<string, unknown> = {
    producedSqft: Math.max(0, record.producedSqft),
    wasteTons: Math.max(0, record.wasteTons),
    wastageSqft: Math.max(0, record.wastageSqft),
    completionDateString: record.completionDateString ?? null,
    status: record.status,
    notes: record.notes,
    version,
    idempotencyKey,
    updatedAt: serverTimestamp(),
  };

  if (canViewFinancialData(role)) {
    payload["totalCuttingCost"] = Math.max(0, record.totalCuttingCost ?? 0);
  }
  return payload;
}

export function buildCuttingRecordFinancialUpdatePayload(params: {
  readonly record: ErpCuttingRecord;
  readonly remoteVersion: number;
}): Record<string, unknown> {
  const { record, remoteVersion } = params;
  const { version, idempotencyKey } = nextVersionAndKey(remoteVersion, "web_cut_fin", record.id);
  return {
    totalCuttingCost: Math.max(0, record.totalCuttingCost ?? 0),
    version,
    idempotencyKey,
    updatedAt: serverTimestamp(),
  };
}

/**
 * Builds an audit_logs document strictly conforming to firestore.rules:
 * - authorUid == request.auth.uid
 * - authorEmail == request.auth.token.email
 * - timestamp is Firestore timestamp <= request.time (serverTimestamp())
 * - keys hasAll(['idempotencyKey', 'action', 'details', 'timestamp', 'authorUid', 'authorEmail'])
 */
export function buildAuditLogPayload(params: {
  readonly auditLog: ErpAuditLog;
  readonly authorUid: string;
  readonly authorEmail: string;
  readonly role?: VerifiedUserRole | null | undefined;
  readonly includeServerTimestamp?: boolean | undefined;
}): Record<string, unknown> {
  const { auditLog, authorUid, authorEmail, role, includeServerTimestamp = true } = params;
  const trimmedUid = authorUid.trim();
  const trimmedEmail = authorEmail.trim();
  if (!trimmedUid || !trimmedEmail) {
    throw new Error("SECURITY_BLOCK: audit_logs requires authenticated authorUid and authorEmail.");
  }
  if (role === "STAFF" && !STAFF_ALLOWED_AUDIT_ACTIONS.has(auditLog.action)) {
    throw new Error(
      `SECURITY_BLOCK: STAFF role cannot write audit action '${auditLog.action}'.`
    );
  }

  return {
    id: auditLog.id,
    action: auditLog.action,
    details: auditLog.details,
    authorUid: trimmedUid,
    authorEmail: trimmedEmail,
    timestamp: includeServerTimestamp ? serverTimestamp() : new Date(auditLog.timestamp || Date.now()),
    version: 1,
    idempotencyKey: `web_aud_${auditLog.id}`,
    ...(includeServerTimestamp ? { updatedAt: serverTimestamp() } : {}),
  };
}

export async function verifyRemoteDocWritten(
  docRef: DocumentReference<DocumentData>,
  expectedMinVersion = 1
): Promise<boolean> {
  let snap;
  try {
    snap = await getDocFromServer(docRef);
  } catch (serverErr) {
    // Only fall back to cache read if getDocFromServer isn't supported in a test harness;
    // real offline/unavailable errors must propagate as unverified so pending queue retains the item.
    const msg = serverErr instanceof Error ? serverErr.message.toLowerCase() : String(serverErr).toLowerCase();
    if (msg.includes("unavailable") || msg.includes("offline") || msg.includes("network")) {
      throw serverErr;
    }
    snap = await getDoc(docRef);
  }

  if (!snap.exists()) {
    return false;
  }
  const data = snap.data() as Record<string, unknown>;
  const remoteVersion = typeof data["version"] === "number" ? data["version"] : 1;
  return remoteVersion >= expectedMinVersion;
}

export function buildAccountCreatePayload(
  account: ErpAccount,
  includeServerTimestamp = true
): Record<string, unknown> {
  const version = Math.max(1, Math.floor(account.version || 1));
  return {
    id: account.id,
    code: account.code,
    name: account.name,
    category: account.category,
    subCategory: account.subCategory,
    partyType: account.partyType ?? null,
    isSystem: Boolean(account.isSystem),
    isActive: account.isActive !== false,
    openingBalance: Number.isFinite(account.openingBalance) ? account.openingBalance : 0,
    version,
    idempotencyKey: account.idempotencyKey || `web_acc_${account.id}_v${version}`,
    ...(includeServerTimestamp ? { updatedAt: serverTimestamp() } : {}),
  };
}

function buildJournalEntryPayload(je: ErpJournalEntry): Record<string, unknown> {
  return {
    id: je.id,
    transactionId: je.transactionId,
    date: je.date,
    reference: je.reference,
    description: je.description,
    version: 1,
    idempotencyKey: je.idempotencyKey || `web_je_${je.id}`,
    updatedAt: serverTimestamp(),
  };
}

function buildJournalLinePayload(line: ErpJournalLine): Record<string, unknown> {
  return {
    id: line.id,
    journalEntryId: line.journalEntryId,
    accountId: line.accountId,
    accountName: line.accountName,
    debit: Math.max(0, line.debit),
    credit: Math.max(0, line.credit),
    description: line.description,
    lineIndex: line.lineIndex,
    version: 1,
    idempotencyKey: `web_jl_${line.id}`,
    updatedAt: serverTimestamp(),
  };
}

export async function writeTransactionToFirestore(params: {
  readonly firestore: Firestore | null;
  readonly authorization: OrganizationAuthorization;
  readonly txn: ErpTransaction;
}): Promise<WebSyncMutationResult> {
  const { firestore, authorization, txn } = params;
  if (!canExecuteFirestoreWrite(firestore, authorization, true)) {
    return {
      outcome: "guarded",
      verifiedReadBack: false,
      reason: "Production write guard active (liveSyncEnabled=false).",
    };
  }
  const orgId = authorization.orgId!;
  const txnRef = doc(firestore, "organizations", orgId, "transactions", txn.id);

  const txResult = await runTransaction(firestore, async (tx: Transaction) => {
    const existing = await tx.get(txnRef);
    if (!existing.exists()) {
      const payload = buildTransactionCreatePayload(txn);
      tx.set(txnRef, payload);
      return {
        outcome: "synced" as WebSyncOutcome,
        version: Number(payload["version"] ?? 1),
      };
    }

    const remoteData = existing.data() as Record<string, unknown>;
    const remoteIdemp =
      typeof remoteData["idempotencyKey"] === "string" ? remoteData["idempotencyKey"] : "";
    const remoteVersion = typeof remoteData["version"] === "number" ? remoteData["version"] : 1;
    const remoteReversed = Boolean(remoteData["isReversed"]);

    if (remoteIdemp && remoteIdemp === txn.idempotencyKey) {
      return { outcome: "skipped_duplicate" as WebSyncOutcome, version: remoteVersion };
    }

    if (txn.version > 0 && txn.version < remoteVersion) {
      return {
        outcome: "conflict" as WebSyncOutcome,
        version: remoteVersion,
        reason: `Remote version ${remoteVersion} is ahead of local version ${txn.version}.`,
      };
    }

    const updatePayload = buildTransactionUpdatePayload({
      txnId: txn.id,
      remoteVersion,
      remoteIsReversed: remoteReversed,
      updates: {
        paidAmount: txn.paidAmount ?? null,
        paymentStatus: txn.paymentStatus ?? null,
        notes: txn.notes ?? null,
        isReversed: txn.isReversed,
        reversalOfTxnId: txn.reversalOfTxnId ?? null,
        idempotencyKey: txn.idempotencyKey,
      },
    });
    tx.update(txnRef, updatePayload);
    return {
      outcome: "synced" as WebSyncOutcome,
      version: Number(updatePayload["version"] ?? remoteVersion + 1),
    };
  });

  if (txResult.outcome === "conflict") {
    return {
      outcome: "conflict",
      verifiedReadBack: false,
      version: txResult.version,
      reason: txResult.reason,
    };
  }

  const verifiedReadBack = await verifyRemoteDocWritten(txnRef, txResult.version);
  return {
    outcome: txResult.outcome,
    verifiedReadBack,
    version: txResult.version,
  };
}

export async function updateTransactionInFirestore(params: {
  readonly firestore: Firestore | null;
  readonly authorization: OrganizationAuthorization;
  readonly txnId: string;
  readonly updates: TransactionFieldUpdate;
  readonly expectedVersion?: number | undefined;
}): Promise<WebSyncMutationResult> {
  const { firestore, authorization, txnId, updates, expectedVersion } = params;
  if (!canExecuteFirestoreWrite(firestore, authorization, true)) {
    return {
      outcome: "guarded",
      verifiedReadBack: false,
      reason: "Production write guard active (liveSyncEnabled=false).",
    };
  }
  const orgId = authorization.orgId!;
  const txnRef = doc(firestore, "organizations", orgId, "transactions", txnId);

  const txResult = await runTransaction(firestore, async (tx: Transaction) => {
    const existing = await tx.get(txnRef);
    if (!existing.exists()) {
      throw new Error(`Cannot update missing remote transaction ${txnId}`);
    }

    const remoteData = existing.data() as Record<string, unknown>;
    const remoteVersion = typeof remoteData["version"] === "number" ? remoteData["version"] : 1;
    const remoteReversed = Boolean(remoteData["isReversed"]);

    if (expectedVersion !== undefined && remoteVersion > expectedVersion) {
      return {
        outcome: "conflict" as WebSyncOutcome,
        version: remoteVersion,
        reason: `Version conflict on transaction ${txnId}: expected v${expectedVersion}, remote is v${remoteVersion}.`,
      };
    }

    const payload = buildTransactionUpdatePayload({
      txnId,
      remoteVersion,
      remoteIsReversed: remoteReversed,
      updates,
    });
    tx.update(txnRef, payload);
    return {
      outcome: "synced" as WebSyncOutcome,
      version: Number(payload["version"] ?? remoteVersion + 1),
    };
  });

  if (txResult.outcome === "conflict") {
    return {
      outcome: "conflict",
      verifiedReadBack: false,
      version: txResult.version,
      reason: txResult.reason,
    };
  }

  const verifiedReadBack = await verifyRemoteDocWritten(txnRef, txResult.version);
  return {
    outcome: txResult.outcome,
    verifiedReadBack,
    version: txResult.version,
  };
}

export async function syncTransactionBundleToFirestore(params: {
  readonly firestore: Firestore | null;
  readonly authorization: OrganizationAuthorization;
  readonly txn: ErpTransaction;
  readonly journalEntry?: ErpJournalEntry | null | undefined;
  readonly journalLines?: readonly ErpJournalLine[] | undefined;
  readonly rawBlock?: ErpRawBlock | null | undefined;
  readonly updatedSlab?: ErpFinishedSlab | null | undefined;
  readonly updatedSlabs?: readonly ErpFinishedSlab[] | undefined;
  readonly createdAccounts?: readonly ErpAccount[] | undefined;
}): Promise<WebSyncMutationResult> {
  const {
    firestore,
    authorization,
    txn,
    journalEntry,
    journalLines = [],
    rawBlock,
    updatedSlab,
    updatedSlabs = [],
    createdAccounts = [],
  } = params;
  if (!canExecuteFirestoreWrite(firestore, authorization, true)) {
    return {
      outcome: "guarded",
      verifiedReadBack: false,
      reason: "Production write guard active (liveSyncEnabled=false).",
    };
  }
  const orgId = authorization.orgId!;

  const targetSlabs: readonly ErpFinishedSlab[] =
    updatedSlabs.length > 0 ? updatedSlabs : updatedSlab ? [updatedSlab] : [];

  const txnRef = doc(firestore, "organizations", orgId, "transactions", txn.id);
  const jeRef = journalEntry
    ? doc(firestore, "organizations", orgId, "journal_entries", journalEntry.id)
    : null;
  const lineRefs = journalLines.map((line) => ({
    line,
    ref: doc(firestore, "organizations", orgId, "journal_lines", line.id),
  }));
  const accountRefs = createdAccounts.map((acc) => ({
    acc,
    ref: doc(firestore, "organizations", orgId, "accounts", acc.id),
  }));
  const shouldSyncBlock =
    Boolean(rawBlock) &&
    (txn.type === "PURCHASE" || (txn.type === "SALE" && txn.saleCategory === "RAW_BLOCK_SALE"));
  const blkOpRef =
    rawBlock && shouldSyncBlock
      ? doc(firestore, "organizations", orgId, "raw_blocks", rawBlock.blockNumber)
      : null;
  const blkFinRef =
    rawBlock && shouldSyncBlock
      ? doc(firestore, "organizations", orgId, "raw_block_financials", rawBlock.blockNumber)
      : null;
  const slabRefs =
    txn.type === "SALE" && txn.saleCategory !== "RAW_BLOCK_SALE"
      ? targetSlabs.map((slab) => ({
          slab,
          ref: doc(firestore, "organizations", orgId, "finished_slabs", slab.slabId),
        }))
      : [];

  const txResult = await runTransaction(firestore, async (tx: Transaction) => {
    // Firestore requires all reads to precede all writes inside runTransaction
    const [txnSnap, jeSnap, blkOpSnap, blkFinSnap] = await Promise.all([
      tx.get(txnRef),
      jeRef ? tx.get(jeRef) : Promise.resolve(null),
      blkOpRef ? tx.get(blkOpRef) : Promise.resolve(null),
      blkFinRef ? tx.get(blkFinRef) : Promise.resolve(null),
    ]);
    const [lineSnaps, accountSnaps, slabSnaps] = await Promise.all([
      Promise.all(lineRefs.map((entry) => tx.get(entry.ref))),
      Promise.all(accountRefs.map((entry) => tx.get(entry.ref))),
      Promise.all(slabRefs.map((entry) => tx.get(entry.ref))),
    ]);

    let outcome: WebSyncOutcome = "synced";
    let writtenTxnVersion = Math.max(1, Math.floor(txn.version || 1));

    if (!txnSnap.exists()) {
      const payload = buildTransactionCreatePayload(txn);
      tx.set(txnRef, payload);
      writtenTxnVersion = Number(payload["version"] ?? 1);
    } else {
      const remoteData = txnSnap.data() as Record<string, unknown>;
      const remoteIdemp =
        typeof remoteData["idempotencyKey"] === "string" ? remoteData["idempotencyKey"] : "";
      const remoteVersion = typeof remoteData["version"] === "number" ? remoteData["version"] : 1;
      if (remoteIdemp === txn.idempotencyKey) {
        outcome = "skipped_duplicate";
        writtenTxnVersion = remoteVersion;
      } else if (txn.version > 0 && txn.version < remoteVersion) {
        return {
          outcome: "conflict" as WebSyncOutcome,
          version: remoteVersion,
          reason: `Conflict on transaction ${txn.id}: remote v${remoteVersion} > local v${txn.version}.`,
        };
      } else {
        const updatePayload = buildTransactionUpdatePayload({
          txnId: txn.id,
          remoteVersion,
          remoteIsReversed: Boolean(remoteData["isReversed"]),
          updates: {
            paidAmount: txn.paidAmount ?? null,
            paymentStatus: txn.paymentStatus ?? null,
            notes: txn.notes ?? null,
            isReversed: txn.isReversed,
            reversalOfTxnId: txn.reversalOfTxnId ?? null,
            idempotencyKey: txn.idempotencyKey,
          },
        });
        tx.update(txnRef, updatePayload);
        writtenTxnVersion = Number(updatePayload["version"] ?? remoteVersion + 1);
      }
    }

    if (jeRef && journalEntry && jeSnap && !jeSnap.exists()) {
      tx.set(jeRef, buildJournalEntryPayload(journalEntry));
    }

    lineRefs.forEach((entry, idx) => {
      const snap = lineSnaps[idx];
      if (snap && !snap.exists()) {
        tx.set(entry.ref, buildJournalLinePayload(entry.line));
      }
    });

    accountRefs.forEach((entry, idx) => {
      const snap = accountSnaps[idx];
      if (snap && !snap.exists()) {
        tx.set(entry.ref, buildAccountCreatePayload(entry.acc));
      }
    });

    if (rawBlock && blkOpRef && blkOpSnap) {
      if (txn.type === "PURCHASE") {
        if (!blkOpSnap.exists()) {
          tx.set(blkOpRef, buildRawBlockOperationalPayload(rawBlock));
        } else {
          const remoteBlk = blkOpSnap.data() as Record<string, unknown>;
          const { version, idempotencyKey } = nextVersionAndKey(
            remoteBlk["version"],
            "web_blk_finrate",
            rawBlock.blockNumber
          );
          tx.update(blkOpRef, {
            weightTons: rawBlock.weightTons,
            purchaseStatus: rawBlock.purchaseStatus,
            version,
            idempotencyKey,
            updatedAt: serverTimestamp(),
          });
        }
      } else if (txn.type === "SALE" && txn.saleCategory === "RAW_BLOCK_SALE" && blkOpSnap.exists()) {
        const remoteBlk = blkOpSnap.data() as Record<string, unknown>;
        const { version, idempotencyKey } = nextVersionAndKey(
          remoteBlk["version"],
          "web_blk_sold",
          rawBlock.blockNumber
        );
        tx.update(blkOpRef, {
          cuttingStatus: "SOLD_RAW",
          version,
          idempotencyKey,
          updatedAt: serverTimestamp(),
        });
      }
    }
    if (rawBlock && blkFinRef && blkFinSnap) {
      if (txn.type === "PURCHASE") {
        if (!blkFinSnap.exists()) {
          tx.set(blkFinRef, buildRawBlockFinancialPayload(rawBlock));
        } else {
          const remoteBlkFin = blkFinSnap.data() as Record<string, unknown>;
          const { version, idempotencyKey } = nextVersionAndKey(
            remoteBlkFin["version"],
            "web_blk_fin_rate",
            rawBlock.blockNumber
          );
          tx.update(blkFinRef, {
            supplierName: rawBlock.supplierName ?? "",
            ratePerTon: rawBlock.ratePerTon ?? 0,
            purchaseCost: rawBlock.purchaseCost ?? 0,
            freightCost: rawBlock.freightCost ?? 0,
            totalLandedCost: rawBlock.totalLandedCost ?? 0,
            version,
            idempotencyKey,
            updatedAt: serverTimestamp(),
          });
        }
      } else if (txn.type === "SALE" && txn.saleCategory === "RAW_BLOCK_SALE" && blkFinSnap.exists()) {
        const remoteBlkFin = blkFinSnap.data() as Record<string, unknown>;
        const { version, idempotencyKey } = nextVersionAndKey(
          remoteBlkFin["version"],
          "web_blk_fin_sold",
          rawBlock.blockNumber
        );
        tx.update(blkFinRef, {
          saleAmount: rawBlock.saleAmount ?? txn.amount,
          buyerName: rawBlock.buyerName ?? txn.partyName ?? "",
          version,
          idempotencyKey,
          updatedAt: serverTimestamp(),
        });
      }
    }

    slabRefs.forEach((entry, idx) => {
      const snap = slabSnaps[idx];
      if (snap && snap.exists()) {
        const remoteSlab = snap.data() as Record<string, unknown>;
        const { version, idempotencyKey } = nextVersionAndKey(
          remoteSlab["version"],
          "web_slab_sale",
          entry.slab.slabId
        );
        tx.update(entry.ref, {
          soldSqft: entry.slab.soldSqft,
          availableSqft: entry.slab.availableSqft,
          quantityPieces: Math.max(0, Math.floor(entry.slab.quantityPieces)),
          status: entry.slab.status,
          version,
          idempotencyKey,
          updatedAt: serverTimestamp(),
        });
      }
    });

    return { outcome, version: writtenTxnVersion };
  });

  if (txResult.outcome === "conflict") {
    return {
      outcome: "conflict",
      verifiedReadBack: false,
      version: txResult.version,
      reason: txResult.reason,
    };
  }

  const verifiedReadBack = await verifyRemoteDocWritten(txnRef, txResult.version);
  return {
    outcome: txResult.outcome,
    verifiedReadBack,
    version: txResult.version,
  };
}

export async function syncReversalToFirestore(params: {
  readonly firestore: Firestore | null;
  readonly authorization: OrganizationAuthorization;
  readonly originalTxn: ErpTransaction;
  readonly reversalTxn: ErpTransaction;
  readonly reversalJournalEntry?: ErpJournalEntry | null | undefined;
  readonly reversalJournalLines?: readonly ErpJournalLine[] | undefined;
  readonly updatedRawBlock?: ErpRawBlock | null | undefined;
  readonly updatedSlab?: ErpFinishedSlab | null | undefined;
  readonly updatedSlabs?: readonly ErpFinishedSlab[] | undefined;
}): Promise<WebSyncMutationResult> {
  const {
    firestore,
    authorization,
    originalTxn,
    reversalTxn,
    reversalJournalEntry,
    reversalJournalLines = [],
    updatedRawBlock,
    updatedSlab,
    updatedSlabs = [],
  } = params;
  if (!canExecuteFirestoreWrite(firestore, authorization, true)) {
    return {
      outcome: "guarded",
      verifiedReadBack: false,
      reason: "Production write guard active (liveSyncEnabled=false).",
    };
  }
  const orgId = authorization.orgId!;
  const targetSlabs: readonly ErpFinishedSlab[] =
    updatedSlabs.length > 0 ? updatedSlabs : updatedSlab ? [updatedSlab] : [];

  const origRef = doc(firestore, "organizations", orgId, "transactions", originalTxn.id);
  const revRef = doc(firestore, "organizations", orgId, "transactions", reversalTxn.id);
  const revJeRef = reversalJournalEntry
    ? doc(firestore, "organizations", orgId, "journal_entries", reversalJournalEntry.id)
    : null;
  const revLineRefs = reversalJournalLines.map((line) => ({
    line,
    ref: doc(firestore, "organizations", orgId, "journal_lines", line.id),
  }));
  const blockRef = updatedRawBlock
    ? doc(firestore, "organizations", orgId, "raw_blocks", updatedRawBlock.blockNumber)
    : null;
  const slabRefs = targetSlabs.map((slab) => ({
    slab,
    ref: doc(firestore, "organizations", orgId, "finished_slabs", slab.slabId),
  }));

  const txResult = await runTransaction(firestore, async (tx: Transaction) => {
    const [origSnap, revSnap, revJeSnap, blockSnap] = await Promise.all([
      tx.get(origRef),
      tx.get(revRef),
      revJeRef ? tx.get(revJeRef) : Promise.resolve(null),
      blockRef ? tx.get(blockRef) : Promise.resolve(null),
    ]);
    const [revLineSnaps, slabSnaps] = await Promise.all([
      Promise.all(revLineRefs.map((entry) => tx.get(entry.ref))),
      Promise.all(slabRefs.map((entry) => tx.get(entry.ref))),
    ]);

    let revWrittenVersion = 1;
    let alreadyReversed = false;

    if (origSnap.exists()) {
      const origRemote = origSnap.data() as Record<string, unknown>;
      if (origRemote["isReversed"] === true && revSnap.exists()) {
        alreadyReversed = true;
      } else if (!origRemote["isReversed"]) {
        const remoteVersion = typeof origRemote["version"] === "number" ? origRemote["version"] : 1;
        const updatePayload = buildTransactionUpdatePayload({
          txnId: originalTxn.id,
          remoteVersion,
          remoteIsReversed: false,
          updates: {
            isReversed: true,
            paymentStatus: "REVERSED",
          },
        });
        tx.update(origRef, updatePayload);
      }
    }

    if (!revSnap.exists()) {
      const revPayload = buildTransactionCreatePayload(reversalTxn);
      tx.set(revRef, revPayload);
      revWrittenVersion = Number(revPayload["version"] ?? 1);
    }

    if (revJeRef && reversalJournalEntry && revJeSnap && !revJeSnap.exists()) {
      tx.set(revJeRef, buildJournalEntryPayload(reversalJournalEntry));
    }

    revLineRefs.forEach((entry, idx) => {
      const snap = revLineSnaps[idx];
      if (snap && !snap.exists()) {
        tx.set(entry.ref, buildJournalLinePayload(entry.line));
      }
    });

    if (updatedRawBlock && blockRef && blockSnap && blockSnap.exists()) {
      const remoteBlock = blockSnap.data() as Record<string, unknown>;
      if (remoteBlock["cuttingStatus"] !== updatedRawBlock.cuttingStatus) {
        const { version, idempotencyKey } = nextVersionAndKey(
          remoteBlock["version"],
          "web_blk_rev",
          updatedRawBlock.blockNumber
        );
        tx.update(blockRef, {
          cuttingStatus: updatedRawBlock.cuttingStatus,
          purchaseStatus: updatedRawBlock.purchaseStatus,
          version,
          idempotencyKey,
          updatedAt: serverTimestamp(),
        });
      }
    }

    slabRefs.forEach((entry, idx) => {
      const snap = slabSnaps[idx];
      if (snap && snap.exists()) {
        const remoteSlab = snap.data() as Record<string, unknown>;
        const { version, idempotencyKey } = nextVersionAndKey(
          remoteSlab["version"],
          "web_slab_rev",
          entry.slab.slabId
        );
        tx.update(entry.ref, {
          soldSqft: entry.slab.soldSqft,
          availableSqft: entry.slab.availableSqft,
          quantityPieces: Math.max(0, Math.floor(entry.slab.quantityPieces)),
          status: entry.slab.status,
          version,
          idempotencyKey,
          updatedAt: serverTimestamp(),
        });
      }
    });

    return {
      outcome: (alreadyReversed ? "skipped_duplicate" : "synced") as WebSyncOutcome,
      version: revWrittenVersion,
    };
  });

  const verifiedReadBack = await verifyRemoteDocWritten(revRef, txResult.version);
  return {
    outcome: txResult.outcome,
    verifiedReadBack,
    version: txResult.version,
  };
}

export async function syncCuttingCompletionToFirestore(params: {
  readonly firestore: Firestore | null;
  readonly authorization: OrganizationAuthorization;
  readonly updatedRecord: ErpCuttingRecord;
  readonly createdSlab?: ErpFinishedSlab | null | undefined;
  readonly updatedRawBlock?: ErpRawBlock | null | undefined;
}): Promise<WebSyncMutationResult> {
  const { firestore, authorization, updatedRecord, createdSlab, updatedRawBlock } = params;
  // Cutting completion is allowed operationally for STAFF too (financial companion only for ADMIN/MANAGER)
  if (!canExecuteFirestoreWrite(firestore, authorization, false)) {
    return {
      outcome: "guarded",
      verifiedReadBack: false,
      reason: "Production write guard active (liveSyncEnabled=false).",
    };
  }
  const orgId = authorization.orgId!;
  const includeFinancials = canViewFinancialData(authorization.role);

  const recRef = doc(firestore, "organizations", orgId, "cutting_records", updatedRecord.id);
  const finRef = includeFinancials
    ? doc(firestore, "organizations", orgId, "cutting_record_financials", updatedRecord.id)
    : null;
  const blkRef = updatedRawBlock
    ? doc(firestore, "organizations", orgId, "raw_blocks", updatedRawBlock.blockNumber)
    : null;
  const slabRef = createdSlab
    ? doc(firestore, "organizations", orgId, "finished_slabs", createdSlab.slabId)
    : null;
  const slabFinRef =
    createdSlab && includeFinancials
      ? doc(firestore, "organizations", orgId, "finished_slab_financials", createdSlab.slabId)
      : null;

  const txResult = await runTransaction(firestore, async (tx: Transaction) => {
    const [recSnap, finSnap, blkSnap, slabSnap, slabFinSnap] = await Promise.all([
      tx.get(recRef),
      finRef ? tx.get(finRef) : Promise.resolve(null),
      blkRef ? tx.get(blkRef) : Promise.resolve(null),
      slabRef ? tx.get(slabRef) : Promise.resolve(null),
      slabFinRef ? tx.get(slabFinRef) : Promise.resolve(null),
    ]);

    let recVersion = 1;
    let outcome: WebSyncOutcome = "synced";

    if (recSnap.exists()) {
      const recRemote = recSnap.data() as Record<string, unknown>;
      const remoteStatus = typeof recRemote["status"] === "string" ? recRemote["status"] : "";
      const remoteVersion = typeof recRemote["version"] === "number" ? recRemote["version"] : 1;
      if (remoteStatus === "COMPLETED" && updatedRecord.status === "COMPLETED") {
        outcome = "skipped_duplicate";
        recVersion = remoteVersion;
      } else {
        const recPayload = buildCuttingRecordUpdatePayload({
          record: updatedRecord,
          role: authorization.role,
          remoteVersion,
        });
        tx.update(recRef, recPayload);
        recVersion = Number(recPayload["version"] ?? remoteVersion + 1);
      }
    }

    if (finRef && finSnap && finSnap.exists()) {
      const finRemote = finSnap.data() as Record<string, unknown>;
      const finVersion = typeof finRemote["version"] === "number" ? finRemote["version"] : 1;
      tx.update(
        finRef,
        buildCuttingRecordFinancialUpdatePayload({
          record: updatedRecord,
          remoteVersion: finVersion,
        })
      );
    }

    if (updatedRawBlock && blkRef && blkSnap && blkSnap.exists()) {
      const blkRemote = blkSnap.data() as Record<string, unknown>;
      const { version, idempotencyKey } = nextVersionAndKey(
        blkRemote["version"],
        "web_blk_cut",
        updatedRawBlock.blockNumber
      );
      tx.update(blkRef, {
        cuttingStatus: updatedRawBlock.cuttingStatus,
        producedSqft: updatedRawBlock.producedSqft,
        version,
        idempotencyKey,
        updatedAt: serverTimestamp(),
      });
    }

    if (createdSlab && slabRef && slabSnap && !slabSnap.exists()) {
      tx.set(slabRef, buildFinishedSlabOperationalPayload(createdSlab));
    }

    if (createdSlab && slabFinRef && slabFinSnap && !slabFinSnap.exists()) {
      tx.set(slabFinRef, buildFinishedSlabFinancialPayload(createdSlab));
    }

    return { outcome, version: recVersion };
  });

  const verifiedReadBack = await verifyRemoteDocWritten(recRef, txResult.version);
  return {
    outcome: txResult.outcome,
    verifiedReadBack,
    version: txResult.version,
  };
}

export async function syncRawBlockWeightFreightEditToFirestore(params: {
  readonly firestore: Firestore | null;
  readonly authorization: OrganizationAuthorization;
  readonly identity?: AuthenticatedIdentity | null | undefined;
  readonly updatedBlock: ErpRawBlock;
  readonly editTxn: ErpTransaction;
  readonly editJournalEntry?: ErpJournalEntry | null | undefined;
  readonly editJournalLines?: readonly ErpJournalLine[] | undefined;
  readonly updatedCuttingRecords?: readonly ErpCuttingRecord[] | undefined;
  readonly updatedSlabs?: readonly ErpFinishedSlab[] | undefined;
  readonly createdAccounts?: readonly ErpAccount[] | undefined;
  readonly auditLog?: ErpAuditLog | null | undefined;
}): Promise<WebSyncMutationResult> {
  const {
    firestore,
    authorization,
    identity,
    updatedBlock,
    editTxn,
    editJournalEntry,
    editJournalLines = [],
    updatedCuttingRecords = [],
    updatedSlabs = [],
    createdAccounts = [],
    auditLog,
  } = params;
  if (!canExecuteFirestoreWrite(firestore, authorization, true)) {
    return {
      outcome: "guarded",
      verifiedReadBack: false,
      reason: "Production write guard active (liveSyncEnabled=false).",
    };
  }
  const orgId = authorization.orgId!;

  const blkRef = doc(firestore, "organizations", orgId, "raw_blocks", updatedBlock.blockNumber);
  const finRef = doc(
    firestore,
    "organizations",
    orgId,
    "raw_block_financials",
    updatedBlock.blockNumber
  );
  const editTxnRef = doc(firestore, "organizations", orgId, "transactions", editTxn.id);
  const jeRef = editJournalEntry
    ? doc(firestore, "organizations", orgId, "journal_entries", editJournalEntry.id)
    : null;
  const lineRefs = editJournalLines.map((line) => ({
    line,
    ref: doc(firestore, "organizations", orgId, "journal_lines", line.id),
  }));
  const accountRefs = createdAccounts.map((acc) => ({
    acc,
    ref: doc(firestore, "organizations", orgId, "accounts", acc.id),
  }));
  const crRefs = updatedCuttingRecords.map((cr) => ({
    cr,
    opRef: doc(firestore, "organizations", orgId, "cutting_records", cr.id),
    finRef: doc(firestore, "organizations", orgId, "cutting_record_financials", cr.id),
  }));
  const slabFinRefs = updatedSlabs.map((slab) => ({
    slab,
    ref: doc(firestore, "organizations", orgId, "finished_slab_financials", slab.slabId),
  }));

  const canWriteAuditLog = Boolean(
    auditLog && identity?.uid?.trim() && identity.email?.trim()
  );
  if (auditLog && !canWriteAuditLog) {
    console.warn(
      "AUDIT_LOG_SKIP: Authenticated UID and email are required to satisfy Firestore audit_logs security rules."
    );
  }
  const auditRef =
    canWriteAuditLog && auditLog
      ? doc(firestore, "organizations", orgId, "audit_logs", auditLog.id)
      : null;

  const txResult = await runTransaction(firestore, async (tx: Transaction) => {
    const [blkSnap, finSnap, editTxnSnap, jeSnap, auditSnap] = await Promise.all([
      tx.get(blkRef),
      tx.get(finRef),
      tx.get(editTxnRef),
      jeRef ? tx.get(jeRef) : Promise.resolve(null),
      auditRef ? tx.get(auditRef) : Promise.resolve(null),
    ]);
    const [lineSnaps, accountSnaps] = await Promise.all([
      Promise.all(lineRefs.map((e) => tx.get(e.ref))),
      Promise.all(accountRefs.map((e) => tx.get(e.ref))),
    ]);
    const crSnaps = await Promise.all(
      crRefs.map(async (e) => ({
        cr: e.cr,
        opRef: e.opRef,
        finRef: e.finRef,
        opSnap: await tx.get(e.opRef),
        finSnap: await tx.get(e.finRef),
      }))
    );
    const slabFinSnaps = await Promise.all(slabFinRefs.map((e) => tx.get(e.ref)));

    let blkVersion = 1;

    if (blkSnap.exists()) {
      const remoteBlk = blkSnap.data() as Record<string, unknown>;
      const { version, idempotencyKey } = nextVersionAndKey(
        remoteBlk["version"],
        "web_blk_wtfrt",
        updatedBlock.blockNumber
      );
      tx.update(blkRef, {
        weightTons: updatedBlock.weightTons,
        purchaseStatus: updatedBlock.purchaseStatus,
        auditHistoryJson: updatedBlock.auditHistoryJson,
        version,
        idempotencyKey,
        updatedAt: serverTimestamp(),
      });
      blkVersion = version;
    }

    if (finSnap.exists()) {
      const remoteFin = finSnap.data() as Record<string, unknown>;
      const { version, idempotencyKey } = nextVersionAndKey(
        remoteFin["version"],
        "web_blk_fin_wtfrt",
        updatedBlock.blockNumber
      );
      tx.update(finRef, {
        purchaseCost: updatedBlock.purchaseCost ?? 0,
        freightCost: updatedBlock.freightCost ?? 0,
        totalLandedCost: updatedBlock.totalLandedCost ?? 0,
        cuttingCost: updatedBlock.cuttingCost ?? 0,
        totalProductionCost: updatedBlock.totalProductionCost ?? 0,
        costPerSqft: updatedBlock.costPerSqft ?? 0,
        version,
        idempotencyKey,
        updatedAt: serverTimestamp(),
      });
    }

    if (!editTxnSnap.exists()) {
      tx.set(editTxnRef, buildTransactionCreatePayload(editTxn));
    }

    if (jeRef && editJournalEntry && jeSnap && !jeSnap.exists()) {
      tx.set(jeRef, buildJournalEntryPayload(editJournalEntry));
    }

    lineRefs.forEach((entry, idx) => {
      const snap = lineSnaps[idx];
      if (snap && !snap.exists()) {
        tx.set(entry.ref, buildJournalLinePayload(entry.line));
      }
    });

    accountRefs.forEach((entry, idx) => {
      const snap = accountSnaps[idx];
      if (snap && !snap.exists()) {
        tx.set(entry.ref, buildAccountCreatePayload(entry.acc));
      }
    });

    for (const item of crSnaps) {
      if (item.opSnap.exists()) {
        const remoteCr = item.opSnap.data() as Record<string, unknown>;
        const { version, idempotencyKey } = nextVersionAndKey(
          remoteCr["version"],
          "web_cut_wt",
          item.cr.id
        );
        tx.update(item.opRef, {
          dispatchWeightTons: item.cr.dispatchWeightTons,
          cutterCharges: Math.max(0, item.cr.cutterCharges ?? 0),
          totalCuttingCost: Math.max(0, item.cr.totalCuttingCost ?? 0),
          paidAmount: Math.max(0, item.cr.paidAmount ?? 0),
          version,
          idempotencyKey,
          updatedAt: serverTimestamp(),
        });
      }
      if (item.finSnap.exists()) {
        const remoteCrFin = item.finSnap.data() as Record<string, unknown>;
        const { version, idempotencyKey } = nextVersionAndKey(
          remoteCrFin["version"],
          "web_cut_fin_wt",
          item.cr.id
        );
        tx.update(item.finRef, {
          cutterCharges: Math.max(0, item.cr.cutterCharges ?? 0),
          totalCuttingCost: Math.max(0, item.cr.totalCuttingCost ?? 0),
          paidAmount: Math.max(0, item.cr.paidAmount ?? 0),
          version,
          idempotencyKey,
          updatedAt: serverTimestamp(),
        });
      }
    }

    slabFinRefs.forEach((entry, idx) => {
      const snap = slabFinSnaps[idx];
      if (snap && snap.exists()) {
        const remoteSlabFin = snap.data() as Record<string, unknown>;
        const { version, idempotencyKey } = nextVersionAndKey(
          remoteSlabFin["version"],
          "web_slab_fin_wt",
          entry.slab.slabId
        );
        tx.update(entry.ref, {
          costPerSqft: entry.slab.costPerSqft ?? 0,
          totalValuation: entry.slab.totalValuation ?? 0,
          version,
          idempotencyKey,
          updatedAt: serverTimestamp(),
        });
      }
    });

    if (canWriteAuditLog && auditLog && auditRef && auditSnap && !auditSnap.exists()) {
      tx.set(
        auditRef,
        buildAuditLogPayload({
          auditLog,
          authorUid: identity!.uid,
          authorEmail: identity!.email!,
          role: authorization.role,
          includeServerTimestamp: true,
        })
      );
    }

    return { outcome: "synced" as WebSyncOutcome, version: blkVersion };
  });

  const [blkVerified, txnVerified] = await Promise.all([
    verifyRemoteDocWritten(blkRef, txResult.version),
    verifyRemoteDocWritten(editTxnRef, 1),
  ]);

  return {
    outcome: txResult.outcome,
    verifiedReadBack: blkVerified && txnVerified,
    version: txResult.version,
  };
}

function buildCuttingRecordCreatePayload(
  record: ErpCuttingRecord,
  includeFinancials: boolean
): Record<string, unknown> {
  return {
    id: record.id,
    recordId: record.id,
    blockNumber: record.blockNumber,
    cuttingDate: record.cuttingDate,
    cuttingDateString: record.cuttingDateString,
    cutterName: record.cutterName,
    producedSqft: Math.max(0, record.producedSqft),
    wasteTons: Math.max(0, record.wasteTons),
    status: record.status,
    notes: record.notes,
    dispatchWeightTons: Math.max(0.01, record.dispatchWeightTons),
    completionDateString: record.completionDateString ?? null,
    wastageSqft: Math.max(0, record.wastageSqft),
    cutterCharges: includeFinancials ? Math.max(0, record.cutterCharges ?? 0) : 0,
    cuttingRatePerTon: includeFinancials ? Math.max(0, record.cuttingRatePerTon ?? 0) : 0,
    bladeCharges: includeFinancials ? Math.max(0, record.bladeCharges ?? 0) : 0,
    laborCharges: includeFinancials ? Math.max(0, record.laborCharges ?? 0) : 0,
    loadingUnloadingCharges: includeFinancials
      ? Math.max(0, record.loadingUnloadingCharges ?? 0)
      : 0,
    transportCharges: includeFinancials ? Math.max(0, record.transportCharges ?? 0) : 0,
    totalCuttingCost: includeFinancials ? Math.max(0, record.totalCuttingCost ?? 0) : 0,
    paidAmount: includeFinancials ? Math.max(0, record.paidAmount ?? 0) : 0,
    version: 1,
    idempotencyKey: `web_cut_create_${record.id}_v1`,
    updatedAt: serverTimestamp(),
  };
}

function buildCuttingRecordFinancialCreatePayload(record: ErpCuttingRecord): Record<string, unknown> {
  return {
    id: record.id,
    recordId: record.id,
    blockNumber: record.blockNumber,
    cutterCharges: Math.max(0, record.cutterCharges ?? 0),
    cuttingRatePerTon: Math.max(0, record.cuttingRatePerTon ?? 0),
    bladeCharges: Math.max(0, record.bladeCharges ?? 0),
    laborCharges: Math.max(0, record.laborCharges ?? 0),
    loadingUnloadingCharges: Math.max(0, record.loadingUnloadingCharges ?? 0),
    transportCharges: Math.max(0, record.transportCharges ?? 0),
    totalCuttingCost: Math.max(0, record.totalCuttingCost ?? 0),
    paidAmount: Math.max(0, record.paidAmount ?? 0),
    version: 1,
    idempotencyKey: `web_cut_fin_create_${record.id}_v1`,
    updatedAt: serverTimestamp(),
  };
}

export async function syncDispatchCuttingToFirestore(params: {
  readonly firestore: Firestore | null;
  readonly authorization: OrganizationAuthorization;
  readonly identity?: AuthenticatedIdentity | null | undefined;
  readonly cuttingRecord: ErpCuttingRecord;
  readonly updatedRawBlock: ErpRawBlock;
  readonly txn: ErpTransaction;
  readonly journalEntry: ErpJournalEntry | null;
  readonly journalLines: readonly ErpJournalLine[];
  readonly createdAccounts?: readonly ErpAccount[] | undefined;
  readonly auditLog?: ErpAuditLog | null | undefined;
}): Promise<WebSyncMutationResult> {
  const {
    firestore,
    authorization,
    identity,
    cuttingRecord,
    updatedRawBlock,
    txn,
    journalEntry,
    journalLines = [],
    createdAccounts = [],
    auditLog,
  } = params;
  if (!canExecuteFirestoreWrite(firestore, authorization, true)) {
    return {
      outcome: "guarded",
      verifiedReadBack: false,
      reason: "Production write guard active (liveSyncEnabled=false).",
    };
  }
  const orgId = authorization.orgId!;

  const recRef = doc(firestore, "organizations", orgId, "cutting_records", cuttingRecord.id);
  const recFinRef = doc(
    firestore,
    "organizations",
    orgId,
    "cutting_record_financials",
    cuttingRecord.id
  );
  const blkRef = doc(firestore, "organizations", orgId, "raw_blocks", updatedRawBlock.blockNumber);
  const blkFinRef = doc(
    firestore,
    "organizations",
    orgId,
    "raw_block_financials",
    updatedRawBlock.blockNumber
  );
  const txnRef = doc(firestore, "organizations", orgId, "transactions", txn.id);
  const jeRef =
    journalEntry && journalLines.length > 0
      ? doc(firestore, "organizations", orgId, "journal_entries", journalEntry.id)
      : null;
  const lineRefs = journalLines.map((line) => ({
    line,
    ref: doc(firestore, "organizations", orgId, "journal_lines", line.id),
  }));
  const accountRefs = createdAccounts.map((acc) => ({
    acc,
    ref: doc(firestore, "organizations", orgId, "accounts", acc.id),
  }));
  const canWriteAuditLog = Boolean(auditLog && identity?.uid?.trim() && identity.email?.trim());
  const auditRef =
    canWriteAuditLog && auditLog
      ? doc(firestore, "organizations", orgId, "audit_logs", auditLog.id)
      : null;

  const txResult = await runTransaction(firestore, async (tx: Transaction) => {
    const [recSnap, recFinSnap, blkSnap, blkFinSnap, txnSnap, jeSnap, auditSnap] = await Promise.all([
      tx.get(recRef),
      tx.get(recFinRef),
      tx.get(blkRef),
      tx.get(blkFinRef),
      tx.get(txnRef),
      jeRef ? tx.get(jeRef) : Promise.resolve(null),
      auditRef ? tx.get(auditRef) : Promise.resolve(null),
    ]);
    const [lineSnaps, accountSnaps] = await Promise.all([
      Promise.all(lineRefs.map((e) => tx.get(e.ref))),
      Promise.all(accountRefs.map((e) => tx.get(e.ref))),
    ]);

    if (!recSnap.exists()) {
      tx.set(recRef, buildCuttingRecordCreatePayload(cuttingRecord, true));
    }
    if (!recFinSnap.exists()) {
      tx.set(recFinRef, buildCuttingRecordFinancialCreatePayload(cuttingRecord));
    }
    if (blkSnap.exists()) {
      const remoteBlk = blkSnap.data() as Record<string, unknown>;
      const { version, idempotencyKey } = nextVersionAndKey(
        remoteBlk["version"],
        "web_blk_disp",
        updatedRawBlock.blockNumber
      );
      tx.update(blkRef, {
        cuttingStatus: updatedRawBlock.cuttingStatus,
        cuttingCompany: updatedRawBlock.cuttingCompany ?? cuttingRecord.cutterName,
        version,
        idempotencyKey,
        updatedAt: serverTimestamp(),
      });
    }
    if (blkFinSnap.exists()) {
      const remoteBlkFin = blkFinSnap.data() as Record<string, unknown>;
      const { version, idempotencyKey } = nextVersionAndKey(
        remoteBlkFin["version"],
        "web_blk_fin_disp",
        updatedRawBlock.blockNumber
      );
      tx.update(blkFinRef, {
        cuttingCost: updatedRawBlock.cuttingCost ?? 0,
        additionalCuttingCharges: updatedRawBlock.additionalCuttingCharges ?? 0,
        version,
        idempotencyKey,
        updatedAt: serverTimestamp(),
      });
    }
    if (!txnSnap.exists()) {
      tx.set(txnRef, buildTransactionCreatePayload(txn));
    }
    if (jeRef && journalEntry && jeSnap && !jeSnap.exists()) {
      tx.set(jeRef, buildJournalEntryPayload(journalEntry));
    }
    lineRefs.forEach((entry, idx) => {
      const snap = lineSnaps[idx];
      if (snap && !snap.exists()) {
        tx.set(entry.ref, buildJournalLinePayload(entry.line));
      }
    });
    accountRefs.forEach((entry, idx) => {
      const snap = accountSnaps[idx];
      if (snap && !snap.exists()) {
        tx.set(entry.ref, buildAccountCreatePayload(entry.acc));
      }
    });
    if (canWriteAuditLog && auditLog && auditRef && auditSnap && !auditSnap.exists()) {
      tx.set(
        auditRef,
        buildAuditLogPayload({
          auditLog,
          authorUid: identity!.uid,
          authorEmail: identity!.email!,
          role: authorization.role,
          includeServerTimestamp: true,
        })
      );
    }

    return { outcome: "synced" as WebSyncOutcome, version: 1 };
  });

  const verifiedReadBack = await verifyRemoteDocWritten(recRef, txResult.version);
  return {
    outcome: txResult.outcome,
    verifiedReadBack,
    version: txResult.version,
  };
}

export async function syncMultiCuttingCompletionToFirestore(params: {
  readonly firestore: Firestore | null;
  readonly authorization: OrganizationAuthorization;
  readonly identity?: AuthenticatedIdentity | null | undefined;
  readonly updatedRecord: ErpCuttingRecord;
  readonly isNewRecord?: boolean | undefined;
  readonly updatedRawBlock: ErpRawBlock;
  readonly createdSlabs: readonly ErpFinishedSlab[];
  readonly updatedExistingSlabs?: readonly ErpFinishedSlab[] | undefined;
  readonly journalEntry?: ErpJournalEntry | null | undefined;
  readonly journalLines?: readonly ErpJournalLine[] | undefined;
  readonly auditLog?: ErpAuditLog | null | undefined;
}): Promise<WebSyncMutationResult> {
  const {
    firestore,
    authorization,
    identity,
    updatedRecord,
    updatedRawBlock,
    createdSlabs,
    updatedExistingSlabs = [],
    journalEntry,
    journalLines = [],
    auditLog,
  } = params;
  if (!canExecuteFirestoreWrite(firestore, authorization, false)) {
    return {
      outcome: "guarded",
      verifiedReadBack: false,
      reason: "Production write guard active (liveSyncEnabled=false).",
    };
  }
  const orgId = authorization.orgId!;
  const includeFinancials = canViewFinancialData(authorization.role);

  const recRef = doc(firestore, "organizations", orgId, "cutting_records", updatedRecord.id);
  const recFinRef = includeFinancials
    ? doc(firestore, "organizations", orgId, "cutting_record_financials", updatedRecord.id)
    : null;
  const blkRef = doc(firestore, "organizations", orgId, "raw_blocks", updatedRawBlock.blockNumber);
  const blkFinRef = includeFinancials
    ? doc(firestore, "organizations", orgId, "raw_block_financials", updatedRawBlock.blockNumber)
    : null;

  const createdSlabRefs = createdSlabs.map((slab) => ({
    slab,
    opRef: doc(firestore, "organizations", orgId, "finished_slabs", slab.slabId),
    finRef: includeFinancials
      ? doc(firestore, "organizations", orgId, "finished_slab_financials", slab.slabId)
      : null,
  }));
  const existingSlabFinRefs = includeFinancials
    ? updatedExistingSlabs.map((slab) => ({
        slab,
        ref: doc(firestore, "organizations", orgId, "finished_slab_financials", slab.slabId),
      }))
    : [];

  const jeRef =
    includeFinancials && journalEntry && journalLines.length > 0
      ? doc(firestore, "organizations", orgId, "journal_entries", journalEntry.id)
      : null;
  const lineRefs = includeFinancials
    ? journalLines.map((line) => ({
        line,
        ref: doc(firestore, "organizations", orgId, "journal_lines", line.id),
      }))
    : [];
  const canWriteAuditLog = Boolean(auditLog && identity?.uid?.trim() && identity.email?.trim());
  const auditRef =
    canWriteAuditLog && auditLog
      ? doc(firestore, "organizations", orgId, "audit_logs", auditLog.id)
      : null;

  const txResult = await runTransaction(firestore, async (tx: Transaction) => {
    const [recSnap, recFinSnap, blkSnap, blkFinSnap, jeSnap, auditSnap] = await Promise.all([
      tx.get(recRef),
      recFinRef ? tx.get(recFinRef) : Promise.resolve(null),
      tx.get(blkRef),
      blkFinRef ? tx.get(blkFinRef) : Promise.resolve(null),
      jeRef ? tx.get(jeRef) : Promise.resolve(null),
      auditRef ? tx.get(auditRef) : Promise.resolve(null),
    ]);
    const [createdSlabSnaps, existingSlabFinSnaps, lineSnaps] = await Promise.all([
      Promise.all(
        createdSlabRefs.map(async (entry) => ({
          ...entry,
          opSnap: await tx.get(entry.opRef),
          finSnap: entry.finRef ? await tx.get(entry.finRef) : null,
        }))
      ),
      Promise.all(existingSlabFinRefs.map((entry) => tx.get(entry.ref))),
      Promise.all(lineRefs.map((entry) => tx.get(entry.ref))),
    ]);

    let recVersion = 1;
    if (!recSnap.exists()) {
      tx.set(recRef, buildCuttingRecordCreatePayload(updatedRecord, includeFinancials));
    } else {
      const recRemote = recSnap.data() as Record<string, unknown>;
      const remoteVersion = typeof recRemote["version"] === "number" ? recRemote["version"] : 1;
      const recPayload = buildCuttingRecordUpdatePayload({
        record: updatedRecord,
        role: authorization.role,
        remoteVersion,
      });
      tx.update(recRef, recPayload);
      recVersion = Number(recPayload["version"] ?? remoteVersion + 1);
    }

    if (recFinRef && recFinSnap) {
      if (!recFinSnap.exists()) {
        tx.set(recFinRef, buildCuttingRecordFinancialCreatePayload(updatedRecord));
      } else {
        const finRemote = recFinSnap.data() as Record<string, unknown>;
        const finVersion = typeof finRemote["version"] === "number" ? finRemote["version"] : 1;
        tx.update(
          recFinRef,
          buildCuttingRecordFinancialUpdatePayload({
            record: updatedRecord,
            remoteVersion: finVersion,
          })
        );
      }
    }

    if (blkSnap.exists()) {
      const blkRemote = blkSnap.data() as Record<string, unknown>;
      const { version, idempotencyKey } = nextVersionAndKey(
        blkRemote["version"],
        "web_blk_multi",
        updatedRawBlock.blockNumber
      );
      tx.update(blkRef, {
        cuttingStatus: updatedRawBlock.cuttingStatus,
        producedSqft: updatedRawBlock.producedSqft,
        version,
        idempotencyKey,
        updatedAt: serverTimestamp(),
      });
    }

    if (blkFinRef && blkFinSnap && blkFinSnap.exists()) {
      const blkFinRemote = blkFinSnap.data() as Record<string, unknown>;
      const { version, idempotencyKey } = nextVersionAndKey(
        blkFinRemote["version"],
        "web_blk_fin_multi",
        updatedRawBlock.blockNumber
      );
      tx.update(blkFinRef, {
        totalProductionCost: updatedRawBlock.totalProductionCost ?? 0,
        costPerSqft: updatedRawBlock.costPerSqft ?? 0,
        version,
        idempotencyKey,
        updatedAt: serverTimestamp(),
      });
    }

    for (const item of createdSlabSnaps) {
      if (!item.opSnap.exists()) {
        tx.set(item.opRef, buildFinishedSlabOperationalPayload(item.slab));
      }
      if (item.finRef && item.finSnap && !item.finSnap.exists()) {
        tx.set(item.finRef, buildFinishedSlabFinancialPayload(item.slab));
      }
    }

    existingSlabFinRefs.forEach((entry, idx) => {
      const snap = existingSlabFinSnaps[idx];
      if (snap && snap.exists()) {
        const remoteSlabFin = snap.data() as Record<string, unknown>;
        const { version, idempotencyKey } = nextVersionAndKey(
          remoteSlabFin["version"],
          "web_slab_rebal",
          entry.slab.slabId
        );
        tx.update(entry.ref, {
          costPerSqft: entry.slab.costPerSqft ?? 0,
          totalValuation: entry.slab.totalValuation ?? 0,
          version,
          idempotencyKey,
          updatedAt: serverTimestamp(),
        });
      }
    });

    if (jeRef && journalEntry && jeSnap && !jeSnap.exists()) {
      tx.set(jeRef, buildJournalEntryPayload(journalEntry));
    }
    lineRefs.forEach((entry, idx) => {
      const snap = lineSnaps[idx];
      if (snap && !snap.exists()) {
        tx.set(entry.ref, buildJournalLinePayload(entry.line));
      }
    });

    if (canWriteAuditLog && auditLog && auditRef && auditSnap && !auditSnap.exists()) {
      tx.set(
        auditRef,
        buildAuditLogPayload({
          auditLog,
          authorUid: identity!.uid,
          authorEmail: identity!.email!,
          role: authorization.role,
          includeServerTimestamp: true,
        })
      );
    }

    return { outcome: "synced" as WebSyncOutcome, version: recVersion };
  });

  const verifiedReadBack = await verifyRemoteDocWritten(recRef, txResult.version);
  return {
    outcome: txResult.outcome,
    verifiedReadBack,
    version: txResult.version,
  };
}

export async function syncSlabAdjustmentToFirestore(params: {
  readonly firestore: Firestore | null;
  readonly authorization: OrganizationAuthorization;
  readonly identity?: AuthenticatedIdentity | null | undefined;
  readonly updatedSlab: ErpFinishedSlab;
  readonly txn: ErpTransaction | null;
  readonly journalEntry: ErpJournalEntry | null;
  readonly journalLines: readonly ErpJournalLine[];
  readonly createdAccounts?: readonly ErpAccount[] | undefined;
  readonly auditLog?: ErpAuditLog | null | undefined;
}): Promise<WebSyncMutationResult> {
  const {
    firestore,
    authorization,
    identity,
    updatedSlab,
    txn,
    journalEntry,
    journalLines = [],
    createdAccounts = [],
    auditLog,
  } = params;
  const includeFinancials = canViewFinancialData(authorization.role);
  if (!canExecuteFirestoreWrite(firestore, authorization, false)) {
    return {
      outcome: "guarded",
      verifiedReadBack: false,
      reason: "Production write guard active (liveSyncEnabled=false).",
    };
  }
  const orgId = authorization.orgId!;

  const slabRef = doc(firestore, "organizations", orgId, "finished_slabs", updatedSlab.slabId);
  const slabFinRef = includeFinancials
    ? doc(firestore, "organizations", orgId, "finished_slab_financials", updatedSlab.slabId)
    : null;
  const txnRef =
    includeFinancials && txn ? doc(firestore, "organizations", orgId, "transactions", txn.id) : null;
  const jeRef =
    includeFinancials && journalEntry
      ? doc(firestore, "organizations", orgId, "journal_entries", journalEntry.id)
      : null;
  const lineRefs = includeFinancials
    ? journalLines.map((line) => ({
        line,
        ref: doc(firestore, "organizations", orgId, "journal_lines", line.id),
      }))
    : [];
  const accountRefs = includeFinancials
    ? createdAccounts.map((acc) => ({
        acc,
        ref: doc(firestore, "organizations", orgId, "accounts", acc.id),
      }))
    : [];
  const canWriteAuditLog = Boolean(auditLog && identity?.uid?.trim() && identity.email?.trim());
  const auditRef =
    canWriteAuditLog && auditLog
      ? doc(firestore, "organizations", orgId, "audit_logs", auditLog.id)
      : null;

  const txResult = await runTransaction(firestore, async (tx: Transaction) => {
    const [slabSnap, slabFinSnap, txnSnap, jeSnap, auditSnap] = await Promise.all([
      tx.get(slabRef),
      slabFinRef ? tx.get(slabFinRef) : Promise.resolve(null),
      txnRef ? tx.get(txnRef) : Promise.resolve(null),
      jeRef ? tx.get(jeRef) : Promise.resolve(null),
      auditRef ? tx.get(auditRef) : Promise.resolve(null),
    ]);
    const [lineSnaps, accountSnaps] = await Promise.all([
      Promise.all(lineRefs.map((e) => tx.get(e.ref))),
      Promise.all(accountRefs.map((e) => tx.get(e.ref))),
    ]);

    let slabVersion = 1;
    if (slabSnap.exists()) {
      const remoteSlab = slabSnap.data() as Record<string, unknown>;
      const remoteTotal = typeof remoteSlab["totalSqft"] === "number" ? remoteSlab["totalSqft"] : updatedSlab.totalSqft;
      const { version, idempotencyKey } = nextVersionAndKey(
        remoteSlab["version"],
        "web_slab_adj",
        updatedSlab.slabId
      );
      const fitsRuleEquation =
        Math.abs(updatedSlab.availableSqft + updatedSlab.soldSqft - remoteTotal) <= 0.01;
      const updatePayload: Record<string, unknown> = {
        quantityPieces: Math.max(0, Math.floor(updatedSlab.quantityPieces)),
        notes: updatedSlab.notes,
        version,
        idempotencyKey,
        updatedAt: serverTimestamp(),
      };
      if (fitsRuleEquation && includeFinancials) {
        updatePayload["availableSqft"] = updatedSlab.availableSqft;
        updatePayload["soldSqft"] = updatedSlab.soldSqft;
        updatePayload["status"] = updatedSlab.status;
      }
      tx.update(slabRef, updatePayload);
      slabVersion = version;
    }

    if (slabFinRef && slabFinSnap && slabFinSnap.exists()) {
      const remoteFin = slabFinSnap.data() as Record<string, unknown>;
      const { version, idempotencyKey } = nextVersionAndKey(
        remoteFin["version"],
        "web_slab_fin_adj",
        updatedSlab.slabId
      );
      tx.update(slabFinRef, {
        totalValuation: updatedSlab.totalValuation ?? 0,
        version,
        idempotencyKey,
        updatedAt: serverTimestamp(),
      });
    }

    if (txnRef && txn && txnSnap && !txnSnap.exists()) {
      tx.set(txnRef, buildTransactionCreatePayload(txn));
    }
    if (jeRef && journalEntry && jeSnap && !jeSnap.exists()) {
      tx.set(jeRef, buildJournalEntryPayload(journalEntry));
    }
    lineRefs.forEach((entry, idx) => {
      const snap = lineSnaps[idx];
      if (snap && !snap.exists()) {
        tx.set(entry.ref, buildJournalLinePayload(entry.line));
      }
    });
    accountRefs.forEach((entry, idx) => {
      const snap = accountSnaps[idx];
      if (snap && !snap.exists()) {
        tx.set(entry.ref, buildAccountCreatePayload(entry.acc));
      }
    });
    if (canWriteAuditLog && auditLog && auditRef && auditSnap && !auditSnap.exists()) {
      tx.set(
        auditRef,
        buildAuditLogPayload({
          auditLog,
          authorUid: identity!.uid,
          authorEmail: identity!.email!,
          role: authorization.role,
          includeServerTimestamp: true,
        })
      );
    }

    return { outcome: "synced" as WebSyncOutcome, version: slabVersion };
  });

  const verifiedReadBack = await verifyRemoteDocWritten(slabRef, txResult.version);
  return {
    outcome: txResult.outcome,
    verifiedReadBack,
    version: txResult.version,
  };
}

export async function syncStoneColorToFirestore(params: {
  readonly firestore: Firestore | null;
  readonly authorization: OrganizationAuthorization;
  readonly stoneColor: ErpStoneColor;
}): Promise<WebSyncMutationResult> {
  const { firestore, authorization, stoneColor } = params;
  if (!canExecuteFirestoreWrite(firestore, authorization, true)) {
    return {
      outcome: "guarded",
      verifiedReadBack: false,
      reason: "Production write guard active (liveSyncEnabled=false).",
    };
  }
  const orgId = authorization.orgId!;
  const ref = doc(firestore, "organizations", orgId, "stone_colors", stoneColor.id);
  const txResult = await runTransaction(firestore, async (tx: Transaction) => {
    const snap = await tx.get(ref);
    const remoteVersion = snap.exists()
      ? (typeof snap.data()["version"] === "number" ? (snap.data()["version"] as number) : 1)
      : 0;
    const version = snap.exists() ? Math.max(1, Math.floor(remoteVersion)) + 1 : 1;
    const payload = {
      id: stoneColor.id,
      name: stoneColor.name,
      description: stoneColor.description,
      isActive: stoneColor.isActive,
      hexCode: stoneColor.hexCode,
      version,
      idempotencyKey: `web_color_${stoneColor.id}_v${version}_${Date.now()}`,
      updatedAt: serverTimestamp(),
    };
    if (snap.exists()) {
      tx.update(ref, payload);
    } else {
      tx.set(ref, payload);
    }
    return { outcome: "synced" as WebSyncOutcome, version };
  });
  const verifiedReadBack = await verifyRemoteDocWritten(ref, txResult.version);
  return { outcome: txResult.outcome, verifiedReadBack, version: txResult.version };
}

export async function syncSlabWidthToFirestore(params: {
  readonly firestore: Firestore | null;
  readonly authorization: OrganizationAuthorization;
  readonly slabWidth: ErpSlabWidth;
}): Promise<WebSyncMutationResult> {
  const { firestore, authorization, slabWidth } = params;
  if (!canExecuteFirestoreWrite(firestore, authorization, true)) {
    return {
      outcome: "guarded",
      verifiedReadBack: false,
      reason: "Production write guard active (liveSyncEnabled=false).",
    };
  }
  const orgId = authorization.orgId!;
  const ref = doc(firestore, "organizations", orgId, "slab_widths", slabWidth.id);
  const txResult = await runTransaction(firestore, async (tx: Transaction) => {
    const snap = await tx.get(ref);
    const remoteVersion = snap.exists()
      ? (typeof snap.data()["version"] === "number" ? (snap.data()["version"] as number) : 1)
      : 0;
    const version = snap.exists() ? Math.max(1, Math.floor(remoteVersion)) + 1 : 1;
    const payload = {
      id: slabWidth.id,
      widthInches: slabWidth.widthInches,
      isCustom: slabWidth.isCustom,
      isActive: slabWidth.isActive,
      version,
      idempotencyKey: `web_width_${slabWidth.id}_v${version}_${Date.now()}`,
      updatedAt: serverTimestamp(),
    };
    if (snap.exists()) {
      tx.update(ref, payload);
    } else {
      tx.set(ref, payload);
    }
    return { outcome: "synced" as WebSyncOutcome, version };
  });
  const verifiedReadBack = await verifyRemoteDocWritten(ref, txResult.version);
  return { outcome: txResult.outcome, verifiedReadBack, version: txResult.version };
}

function toEpochMs(value: unknown, fallback: number): number {
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (
    value &&
    typeof value === "object" &&
    "toMillis" in value &&
    typeof (value as { toMillis?: unknown }).toMillis === "function"
  ) {
    return (value as { toMillis: () => number }).toMillis();
  }
  return fallback;
}

export function subscribeToTransactions(
  firestore: Firestore | null,
  orgId: string,
  onRemoteTxns: (txns: ErpTransaction[]) => void,
  onError?: ((error: Error) => void) | undefined,
  role?: VerifiedUserRole | null | undefined
): Unsubscribe {
  if (!firestore || !orgId || role === "STAFF") {
    return () => {};
  }

  const colRef = collection(firestore, "organizations", orgId, "transactions");
  return onSnapshot(
    colRef,
    (snapshot) => {
      if (snapshot.metadata?.hasPendingWrites) {
        return;
      }
      const items: ErpTransaction[] = [];
      snapshot.forEach((d) => {
        const data = d.data() as Record<string, unknown>;
        const dateMs = toEpochMs(data["date"], 0);
        const createdAtMs = toEpochMs(data["createdAt"], dateMs || Date.now());
        items.push(
          mapTransaction(d.id, {
            ...data,
            date: dateMs,
            createdAt: createdAtMs,
          })
        );
      });
      onRemoteTxns(items);
    },
    (err) => {
      if (onError) onError(err);
    }
  );
}

export interface MultiCollectionInboundCallbacks {
  readonly onAccounts?: ((accounts: ErpAccount[]) => void) | undefined;
  readonly onTransactions?: ((txns: ErpTransaction[]) => void) | undefined;
  readonly onJournalEntries?: ((entries: ErpJournalEntry[]) => void) | undefined;
  readonly onJournalLines?: ((lines: ErpJournalLine[]) => void) | undefined;
  readonly onRawBlocks?: ((blocks: ErpRawBlock[]) => void) | undefined;
  readonly onFinishedSlabs?: ((slabs: ErpFinishedSlab[]) => void) | undefined;
  readonly onCuttingRecords?: ((records: ErpCuttingRecord[]) => void) | undefined;
  readonly onStoneColors?: ((colors: ErpStoneColor[]) => void) | undefined;
  readonly onSlabWidths?: ((widths: ErpSlabWidth[]) => void) | undefined;
  readonly onAuditLogs?: ((logs: ErpAuditLog[]) => void) | undefined;
  readonly onSyncActivity?:
    | ((info: {
        readonly collectionName: string;
        readonly hasPendingWrites: boolean;
        readonly docCount: number;
      }) => void)
    | undefined;
  readonly onError?: ((collectionName: string, error: Error) => void) | undefined;
}

export type CollectionSnapshotAdapter = (
  firestore: Firestore,
  orgId: string,
  collectionName: string,
  onDocs: (
    docs: ReadonlyArray<{ readonly id: string; readonly data: Record<string, unknown> }>,
    hasPendingWrites: boolean
  ) => void,
  onError: (err: Error) => void
) => Unsubscribe;

const defaultCollectionSnapshotAdapter: CollectionSnapshotAdapter = (
  firestore,
  orgId,
  collectionName,
  onDocs,
  onError
) => {
  const colRef = collection(firestore, "organizations", orgId, collectionName);
  return onSnapshot(
    colRef,
    (snapshot) => {
      const docs = snapshot.docs.map((d) => ({
        id: d.id,
        data: d.data() as Record<string, unknown>,
      }));
      onDocs(docs, Boolean(snapshot.metadata?.hasPendingWrites));
    },
    onError
  );
};

/**
 * Multi-collection live Firestore inbound sync.
 * - Subscribes to operational collections for all verified members (ADMIN, MANAGER, STAFF).
 * - Subscribes to financial collections strictly for ADMIN / MANAGER only (STAFF never attaches any financial listeners).
 * - Automatically joins split operational + companion financial collections in real time.
 * - Ignores uncommitted local echo snapshots (`hasPendingWrites === true`).
 */
export function subscribeToAllAuthorizedCollections(params: {
  readonly firestore: Firestore | null;
  readonly authorization: OrganizationAuthorization;
  readonly callbacks: MultiCollectionInboundCallbacks;
  readonly snapshotAdapter?: CollectionSnapshotAdapter | undefined;
}): Unsubscribe {
  const {
    firestore,
    authorization,
    callbacks,
    snapshotAdapter = defaultCollectionSnapshotAdapter,
  } = params;

  if (!firestore || !isAuthorizationVerified(authorization) || !authorization.orgId) {
    return () => {};
  }

  const orgId = authorization.orgId;
  const includeFinancials = canViewFinancialData(authorization.role);
  const unsubs: Unsubscribe[] = [];

  const rawOpDocs = new Map<string, Record<string, unknown>>();
  const rawFinDocs = new Map<string, Record<string, unknown>>();
  const slabOpDocs = new Map<string, Record<string, unknown>>();
  const slabFinDocs = new Map<string, Record<string, unknown>>();
  const cuttingOpDocs = new Map<string, Record<string, unknown>>();
  const cuttingFinDocs = new Map<string, Record<string, unknown>>();

  const emitRawBlocks = () => {
    const merged: ErpRawBlock[] = [];
    rawOpDocs.forEach((opData, id) => {
      merged.push(mapRawBlock(id, opData, rawFinDocs.get(id), includeFinancials));
    });
    merged.sort((a, b) => b.purchaseDate - a.purchaseDate);
    callbacks.onRawBlocks?.(merged);
  };

  const emitFinishedSlabs = () => {
    const merged: ErpFinishedSlab[] = [];
    slabOpDocs.forEach((opData, id) => {
      merged.push(mapFinishedSlab(id, opData, slabFinDocs.get(id), includeFinancials));
    });
    merged.sort((a, b) => b.dateProduced - a.dateProduced);
    callbacks.onFinishedSlabs?.(merged);
  };

  const emitCuttingRecords = () => {
    const merged: ErpCuttingRecord[] = [];
    cuttingOpDocs.forEach((opData, id) => {
      merged.push(mapCuttingRecord(id, opData, cuttingFinDocs.get(id), includeFinancials));
    });
    merged.sort((a, b) => b.cuttingDate - a.cuttingDate);
    callbacks.onCuttingRecords?.(merged);
  };

  const subscribeCollection = (
    collectionName: string,
    handler: (
      docs: ReadonlyArray<{ readonly id: string; readonly data: Record<string, unknown> }>
    ) => void
  ) => {
    const unsub = snapshotAdapter(
      firestore,
      orgId,
      collectionName,
      (docs, hasPendingWrites) => {
        if (hasPendingWrites) {
          callbacks.onSyncActivity?.({
            collectionName,
            hasPendingWrites: true,
            docCount: docs.length,
          });
          return;
        }
        handler(docs);
        callbacks.onSyncActivity?.({
          collectionName,
          hasPendingWrites: false,
          docCount: docs.length,
        });
      },
      (err) => {
        callbacks.onError?.(collectionName, err);
      }
    );
    unsubs.push(unsub);
  };

  // --- Operational collections (ADMIN, MANAGER, STAFF) ---
  subscribeCollection("raw_blocks", (docs) => {
    rawOpDocs.clear();
    docs.forEach((d) => rawOpDocs.set(d.id, d.data));
    emitRawBlocks();
  });

  subscribeCollection("finished_slabs", (docs) => {
    slabOpDocs.clear();
    docs.forEach((d) => slabOpDocs.set(d.id, d.data));
    emitFinishedSlabs();
  });

  subscribeCollection("cutting_records", (docs) => {
    cuttingOpDocs.clear();
    docs.forEach((d) => cuttingOpDocs.set(d.id, d.data));
    emitCuttingRecords();
  });

  subscribeCollection("stone_colors", (docs) => {
    const colors = docs
      .map((d) => mapStoneColor(d.id, d.data))
      .sort((a, b) => a.name.localeCompare(b.name));
    callbacks.onStoneColors?.(colors);
  });

  subscribeCollection("slab_widths", (docs) => {
    const widths = docs
      .map((d) => mapSlabWidth(d.id, d.data))
      .sort((a, b) => a.widthInches - b.widthInches);
    callbacks.onSlabWidths?.(widths);
  });

  // --- Financial & audit collections (STRICTLY ADMIN & MANAGER ONLY) ---
  if (includeFinancials) {
    subscribeCollection("accounts", (docs) => {
      const accounts = docs
        .map((d) => mapAccount(d.id, d.data))
        .sort((a, b) => a.code.localeCompare(b.code));
      callbacks.onAccounts?.(accounts);
    });

    subscribeCollection("transactions", (docs) => {
      const txns = docs
        .map((d) => mapTransaction(d.id, d.data))
        .sort((a, b) => b.date - a.date || b.createdAt - a.createdAt);
      callbacks.onTransactions?.(txns);
    });

    subscribeCollection("journal_entries", (docs) => {
      const entries = docs
        .map((d) => mapJournalEntry(d.id, d.data))
        .sort((a, b) => b.date - a.date);
      callbacks.onJournalEntries?.(entries);
    });

    subscribeCollection("journal_lines", (docs) => {
      const lines = docs.map((d) => mapJournalLine(d.id, d.data));
      callbacks.onJournalLines?.(lines);
    });

    subscribeCollection("raw_block_financials", (docs) => {
      rawFinDocs.clear();
      docs.forEach((d) => rawFinDocs.set(d.id, d.data));
      emitRawBlocks();
    });

    subscribeCollection("finished_slab_financials", (docs) => {
      slabFinDocs.clear();
      docs.forEach((d) => slabFinDocs.set(d.id, d.data));
      emitFinishedSlabs();
    });

    subscribeCollection("cutting_record_financials", (docs) => {
      cuttingFinDocs.clear();
      docs.forEach((d) => cuttingFinDocs.set(d.id, d.data));
      emitCuttingRecords();
    });

    subscribeCollection("audit_logs", (docs) => {
      const logs = docs
        .map((d) => mapAuditLog(d.id, d.data))
        .sort((a, b) => b.timestamp - a.timestamp);
      callbacks.onAuditLogs?.(logs);
    });
  }

  return () => {
    for (const unsub of unsubs) {
      unsub();
    }
  };
}
