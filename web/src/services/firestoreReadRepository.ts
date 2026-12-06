import { collection, getDocs, type Firestore } from "firebase/firestore";
import { NAMED_FIRESTORE_DATABASE_ID } from "../config/firebase.ts";
import { TARGET_ORG_ID } from "../context/membershipVerifier.ts";
import type {
  ErpAccount,
  ErpAuditLog,
  ErpCuttingRecord,
  ErpDataError,
  ErpFinishedSlab,
  ErpJournalEntry,
  ErpJournalLine,
  ErpRawBlock,
  ErpReadSnapshot,
  ErpRouteId,
  ErpSlabWidth,
  ErpStoneColor,
  ErpTransaction,
  OrganizationAuthorization,
  VerifiedUserRole,
} from "../types/erp";

export interface RawFirestoreDoc {
  readonly id: string;
  readonly data: Record<string, unknown>;
}

export type CollectionReader = (
  orgId: string,
  collectionName: string
) => Promise<readonly RawFirestoreDoc[]>;

const FINANCIAL_ROUTES: ReadonlySet<ErpRouteId> = new Set([
  "dashboard",
  "transactions",
  "accounts_ledgers",
  "customers_suppliers",
  "reports",
]);

export function isAuthorizationVerified(authorization: OrganizationAuthorization): boolean {
  return (
    (authorization.status === "membership_verified" ||
      authorization.status === "claims_verified") &&
    authorization.orgId === TARGET_ORG_ID &&
    authorization.role !== null
  );
}

export function canViewFinancialData(role: VerifiedUserRole | null): boolean {
  return role === "ADMIN" || role === "MANAGER";
}

export function canAccessModuleRoute(
  authorization: OrganizationAuthorization,
  route: ErpRouteId
): boolean {
  if (route === "auth" || route === "settings") return true;
  if (!isAuthorizationVerified(authorization)) return false;
  if (FINANCIAL_ROUTES.has(route)) {
    return canViewFinancialData(authorization.role);
  }
  return true;
}

export function isFinancialRoute(route: ErpRouteId): boolean {
  return FINANCIAL_ROUTES.has(route);
}

function asString(value: unknown, fallback = ""): string {
  return typeof value === "string" ? value : fallback;
}

function asNullableString(value: unknown): string | null {
  return typeof value === "string" && value.trim().length > 0 ? value : null;
}

function asNumber(value: unknown, fallback = 0): number {
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (typeof value === "string" && value.trim().length > 0) {
    const parsed = Number(value);
    if (Number.isFinite(parsed)) return parsed;
  }
  return fallback;
}

function asNullableNumber(value: unknown): number | null {
  if (value === null || value === undefined) return null;
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (typeof value === "string" && value.trim().length > 0) {
    const parsed = Number(value);
    if (Number.isFinite(parsed)) return parsed;
  }
  return null;
}

function asBoolean(value: unknown, fallback = false): boolean {
  return typeof value === "boolean" ? value : fallback;
}

function asTimestampMs(value: unknown, fallback = 0): number {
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

export function mapAccount(docId: string, d: Record<string, unknown>): ErpAccount {
  return {
    id: asString(d["id"], docId),
    code: asString(d["code"]),
    name: asString(d["name"], docId),
    category: asString(d["category"], "ASSET"),
    subCategory: asString(d["subCategory"]),
    partyType: asNullableString(d["partyType"]),
    isSystem: asBoolean(d["isSystem"], false),
    isActive: asBoolean(d["isActive"], true),
    openingBalance: asNumber(d["openingBalance"], 0),
    version: asNumber(d["version"], 1),
    idempotencyKey: asString(d["idempotencyKey"]),
  };
}

export function mapTransaction(docId: string, d: Record<string, unknown>): ErpTransaction {
  return {
    id: asString(d["id"], docId),
    date: asTimestampMs(d["date"], 0),
    dateString: asString(d["dateString"]),
    type: asString(d["type"]),
    partyName: asNullableString(d["partyName"]),
    description: asString(d["description"]),
    amount: asNumber(d["amount"], 0),
    paymentMethod: asString(d["paymentMethod"], "Cash"),
    cashAccountId: asNullableString(d["cashAccountId"]),
    targetCashAccountId: asNullableString(d["targetCashAccountId"]),
    stoneColor: asNullableString(d["stoneColor"]),
    blockNumber: asNullableString(d["blockNumber"]),
    slabId: asNullableString(d["slabId"]),
    vehicleNumber: asNullableString(d["vehicleNumber"]),
    weightTons: asNullableNumber(d["weightTons"]),
    ratePerTon: asNullableNumber(d["ratePerTon"]),
    squareFeet: asNullableNumber(d["squareFeet"]),
    ratePerSqft: asNullableNumber(d["ratePerSqft"]),
    freightAmount: asNullableNumber(d["freightAmount"]),
    paidAmount: asNullableNumber(d["paidAmount"]),
    notes: asNullableString(d["notes"]),
    createdAt: asTimestampMs(d["createdAt"], 0),
    isReversed: asBoolean(d["isReversed"], false),
    reversalOfTxnId: asNullableString(d["reversalOfTxnId"]),
    invoiceNumber: asNullableString(d["invoiceNumber"]),
    saleCategory: asNullableString(d["saleCategory"]),
    parentInvoiceId: asNullableString(d["parentInvoiceId"]),
    paymentStatus: asNullableString(d["paymentStatus"]),
    purchaseStatus: asString(d["purchaseStatus"], "FINALIZED"),
    version: asNumber(d["version"], 1),
    idempotencyKey: asString(d["idempotencyKey"]),
  };
}

export function mapJournalEntry(docId: string, d: Record<string, unknown>): ErpJournalEntry {
  return {
    id: asString(d["id"], docId),
    transactionId: asString(d["transactionId"]),
    date: asTimestampMs(d["date"], 0),
    reference: asString(d["reference"]),
    description: asString(d["description"]),
    version: asNumber(d["version"], 1),
    idempotencyKey: asString(d["idempotencyKey"]),
  };
}

export function mapJournalLine(docId: string, d: Record<string, unknown>): ErpJournalLine {
  return {
    id: asString(d["id"], docId),
    journalEntryId: asString(d["journalEntryId"]),
    accountId: asString(d["accountId"]),
    accountName: asString(d["accountName"]),
    debit: asNumber(d["debit"], 0),
    credit: asNumber(d["credit"], 0),
    description: asString(d["description"]),
    lineIndex: asNumber(d["lineIndex"], 0),
  };
}

export function mapRawBlock(
  docId: string,
  d: Record<string, unknown>,
  financialData: Record<string, unknown> | undefined,
  includeFinancials: boolean
): ErpRawBlock {
  const f = includeFinancials ? { ...d, ...(financialData ?? {}) } : undefined;
  return {
    blockNumber: asString(d["blockNumber"], docId),
    purchaseDate: asTimestampMs(d["purchaseDate"], 0),
    purchaseDateString: asString(d["purchaseDateString"]),
    stoneColor: asString(d["stoneColor"], "Stone"),
    vehicleNumber: asString(d["vehicleNumber"]),
    weightTons: asNumber(d["weightTons"], 0),
    cuttingStatus: asString(d["cuttingStatus"], "RAW"),
    notes: asString(d["notes"]),
    cuttingCompany: asNullableString(d["cuttingCompany"]),
    saleDateString: asNullableString(d["saleDateString"]),
    producedSqft: asNumber(d["producedSqft"], 0),
    purchaseStatus: asString(d["purchaseStatus"], "FINALIZED"),
    auditHistoryJson: asString(d["auditHistoryJson"], "[]"),
    // Strict financial masking for STAFF role:
    supplierName: f ? asNullableString(f["supplierName"]) : null,
    ratePerTon: f ? asNullableNumber(f["ratePerTon"]) : null,
    purchaseCost: f ? asNullableNumber(f["purchaseCost"]) : null,
    freightCost: f ? asNullableNumber(f["freightCost"]) : null,
    totalLandedCost: f ? asNullableNumber(f["totalLandedCost"]) : null,
    cuttingCost: f ? asNullableNumber(f["cuttingCost"]) : null,
    additionalCuttingCharges: f ? asNullableNumber(f["additionalCuttingCharges"]) : null,
    totalProductionCost: f ? asNullableNumber(f["totalProductionCost"]) : null,
    saleAmount: f ? asNullableNumber(f["saleAmount"]) : null,
    buyerName: f ? asNullableString(f["buyerName"]) : null,
    costPerSqft: f ? asNullableNumber(f["costPerSqft"]) : null,
    provisionalRate: f ? asNullableNumber(f["provisionalRate"]) : null,
  };
}

export function mapFinishedSlab(
  docId: string,
  d: Record<string, unknown>,
  financialData: Record<string, unknown> | undefined,
  includeFinancials: boolean
): ErpFinishedSlab {
  const f = includeFinancials ? { ...d, ...(financialData ?? {}) } : undefined;
  const availableSqft = asNumber(d["availableSqft"], 0);
  const costPerSqft = f ? asNullableNumber(f["costPerSqft"]) : null;
  const explicitVal = f ? asNullableNumber(f["totalValuation"]) : null;
  const computedVal =
    explicitVal !== null
      ? explicitVal
      : costPerSqft !== null
        ? availableSqft * costPerSqft
        : null;

  return {
    slabId: asString(d["slabId"], docId),
    blockNumber: asString(d["blockNumber"]),
    stoneColor: asString(d["stoneColor"], "Stone"),
    dateProduced: asTimestampMs(d["dateProduced"], 0),
    totalSqft: asNumber(d["totalSqft"], 0),
    soldSqft: asNumber(d["soldSqft"], 0),
    availableSqft,
    status: asString(d["status"], "IN_STOCK"),
    lengthInches: asNumber(d["lengthInches"], 0),
    widthInches: asNumber(d["widthInches"], 0),
    quantityPieces: asNumber(d["quantityPieces"], 1),
    notes: asString(d["notes"]),
    costPerSqft,
    sellingRatePerSqft: f ? asNullableNumber(f["sellingRatePerSqft"]) : null,
    totalValuation: f ? computedVal : null,
  };
}

export function mapCuttingRecord(
  docId: string,
  d: Record<string, unknown>,
  financialData: Record<string, unknown> | undefined,
  includeFinancials: boolean
): ErpCuttingRecord {
  const f = includeFinancials ? { ...d, ...(financialData ?? {}) } : undefined;
  return {
    id: asString(d["id"], docId),
    blockNumber: asString(d["blockNumber"]),
    cuttingDate: asTimestampMs(d["cuttingDate"], 0),
    cuttingDateString: asString(d["cuttingDateString"]),
    cutterName: asString(d["cutterName"]),
    producedSqft: asNumber(d["producedSqft"], 0),
    wasteTons: asNumber(d["wasteTons"], 0),
    status: asString(d["status"], "COMPLETED"),
    notes: asString(d["notes"]),
    dispatchWeightTons: asNumber(d["dispatchWeightTons"], 0),
    completionDateString: asNullableString(d["completionDateString"]),
    wastageSqft: asNumber(d["wastageSqft"], 0),
    cutterCharges: f ? asNullableNumber(f["cutterCharges"]) : null,
    cuttingRatePerTon: f ? asNullableNumber(f["cuttingRatePerTon"]) : null,
    bladeCharges: f ? asNullableNumber(f["bladeCharges"]) : null,
    laborCharges: f ? asNullableNumber(f["laborCharges"]) : null,
    loadingUnloadingCharges: f ? asNullableNumber(f["loadingUnloadingCharges"]) : null,
    transportCharges: f ? asNullableNumber(f["transportCharges"]) : null,
    totalCuttingCost: f ? asNullableNumber(f["totalCuttingCost"]) : null,
    paidAmount: f ? asNullableNumber(f["paidAmount"]) : null,
  };
}

export function mapStoneColor(docId: string, d: Record<string, unknown>): ErpStoneColor {
  return {
    id: docId,
    name: asString(d["name"], docId),
    description: asString(d["description"]),
    isActive: asBoolean(d["isActive"], true),
    hexCode: asString(d["hexCode"], "#D4AF37"),
  };
}

export function mapSlabWidth(docId: string, d: Record<string, unknown>): ErpSlabWidth {
  return {
    id: docId,
    widthInches: asNumber(d["widthInches"], 0),
    isCustom: asBoolean(d["isCustom"], false),
    isActive: asBoolean(d["isActive"], true),
  };
}

export function mapAuditLog(docId: string, d: Record<string, unknown>): ErpAuditLog {
  const rawTs = d["historicalTimestampMs"] ?? d["timestamp"];
  const base: ErpAuditLog = {
    id: asString(d["id"], docId),
    timestamp: asTimestampMs(rawTs, 0),
    action: asString(d["action"]),
    details: asString(d["details"]),
  };
  const authorUid = asNullableString(d["authorUid"]);
  const authorEmail = asNullableString(d["authorEmail"]);
  return {
    ...base,
    ...(authorUid ? { authorUid } : {}),
    ...(authorEmail ? { authorEmail } : {}),
  };
}

export function classifyFirestoreError(err: unknown): ErpDataError {
  const code =
    err && typeof err === "object" && "code" in err && typeof err.code === "string"
      ? err.code
      : "unknown";
  const rawMessage = err instanceof Error ? err.message : String(err);
  const lower = `${code} ${rawMessage}`.toLowerCase();

  const collectionPath =
    err && typeof err === "object" && "collectionPath" in err && typeof err.collectionPath === "string"
      ? err.collectionPath
      : null;

  if (lower.includes("permission-denied") || lower.includes("missing or insufficient permissions")) {
    const targetDetail = collectionPath ? ` Denied collection: ${collectionPath}.` : "";
    return {
      code,
      kind: "permission_denied",
      message:
        `Firestore security rules denied read access.${targetDetail} Verify owner membership in organizations/${TARGET_ORG_ID}/members and ensure firestore.rules.proposed is published to named database ${NAMED_FIRESTORE_DATABASE_ID}.`,
    };
  }
  if (lower.includes("unauthorized_role")) {
    return {
      code,
      kind: "unauthorized_role",
      message: rawMessage,
    };
  }
  if (
    lower.includes("unavailable") ||
    lower.includes("network") ||
    lower.includes("offline") ||
    lower.includes("failed to get document")
  ) {
    return {
      code,
      kind: "network",
      message: `Network or Firestore connectivity error: ${rawMessage}`,
    };
  }
  return {
    code,
    kind: "unknown",
    message: rawMessage || "Unexpected error reading Firestore data.",
  };
}

export function createFirestoreCollectionReader(
  firestore: Firestore,
  boundDatabaseId: string
): CollectionReader {
  if (boundDatabaseId !== NAMED_FIRESTORE_DATABASE_ID) {
    throw new Error(
      `Refusing Firestore read: expected named database '${NAMED_FIRESTORE_DATABASE_ID}', got '${boundDatabaseId}'.`
    );
  }

  return async (orgId: string, collectionName: string): Promise<readonly RawFirestoreDoc[]> => {
    if (orgId !== TARGET_ORG_ID) {
      throw new Error(
        `Cross-organization query blocked: attempted '${orgId}', allowed '${TARGET_ORG_ID}'.`
      );
    }
    const colRef = collection(firestore, "organizations", orgId, collectionName);
    const snap = await getDocs(colRef);
    return snap.docs.map((d) => ({
      id: d.id,
      data: d.data() as Record<string, unknown>,
    }));
  };
}

function wrapCollectionReadError(
  err: unknown,
  orgId: string,
  collectionName: string
): Error & { code?: string; collectionPath: string; cause?: unknown } {
  const pathLabel = `organizations/${orgId}/${collectionName}`;
  const code =
    err && typeof err === "object" && "code" in err && typeof err.code === "string"
      ? err.code
      : undefined;
  const baseMsg = err instanceof Error ? err.message : String(err);
  const wrapped = new Error(
    baseMsg.includes(pathLabel) ? baseMsg : `${baseMsg} (collection: ${pathLabel})`
  ) as Error & { code?: string; collectionPath: string; cause?: unknown };
  if (code) wrapped.code = code;
  wrapped.collectionPath = pathLabel;
  wrapped.cause = err;
  return wrapped;
}

async function readCollectionWithContext(
  reader: CollectionReader,
  orgId: string,
  collectionName: string
): Promise<readonly RawFirestoreDoc[]> {
  try {
    return await reader(orgId, collectionName);
  } catch (err: unknown) {
    throw wrapCollectionReadError(err, orgId, collectionName);
  }
}

/**
 * Safely attempts to read a companion financial collection; if rules haven't seeded it or it is empty,
 * falls back gracefully while still surfacing genuine permission errors cleanly.
 */
async function readOptionalCollection(
  reader: CollectionReader,
  orgId: string,
  collectionName: string
): Promise<readonly RawFirestoreDoc[]> {
  try {
    return await readCollectionWithContext(reader, orgId, collectionName);
  } catch (err) {
    const classified = classifyFirestoreError(err);
    if (classified.kind === "permission_denied") {
      throw err;
    }
    return [];
  }
}

export async function fetchReadOnlyErpSnapshot(options: {
  readonly authorization: OrganizationAuthorization;
  readonly firestore: Firestore | null;
  readonly boundDatabaseId: string;
  readonly collectionReader?: CollectionReader;
}): Promise<ErpReadSnapshot> {
  const { authorization, firestore, boundDatabaseId, collectionReader } = options;

  if (!isAuthorizationVerified(authorization)) {
    const err = new Error(
      `Access denied: organization membership is not verified (status=${authorization.status}).`
    ) as Error & { code: string };
    err.code = "unauthorized_role";
    throw err;
  }

  if (boundDatabaseId !== NAMED_FIRESTORE_DATABASE_ID) {
    throw new Error(
      `Invalid Firestore database target '${boundDatabaseId}'. Must exclusively use '${NAMED_FIRESTORE_DATABASE_ID}'.`
    );
  }

  const reader =
    collectionReader ??
    (firestore ? createFirestoreCollectionReader(firestore, boundDatabaseId) : null);

  if (!reader) {
    throw new Error("Firestore client is not initialized.");
  }

  const orgId = TARGET_ORG_ID;
  const includeFinancials = canViewFinancialData(authorization.role);

  // Operational collections readable by any verified active member (ADMIN, MANAGER, STAFF)
  const [rawBlockDocs, finishedSlabDocs, cuttingDocs, stoneColorDocs, slabWidthDocs] =
    await Promise.all([
      readCollectionWithContext(reader, orgId, "raw_blocks"),
      readCollectionWithContext(reader, orgId, "finished_slabs"),
      readCollectionWithContext(reader, orgId, "cutting_records"),
      readCollectionWithContext(reader, orgId, "stone_colors"),
      readCollectionWithContext(reader, orgId, "slab_widths"),
    ]);

  if (!includeFinancials) {
    // STAFF: zero financial collections queried; all financial properties stripped.
    return {
      orgId,
      databaseId: boundDatabaseId,
      loadedAt: Date.now(),
      includesFinancials: false,
      accounts: [],
      transactions: [],
      journalEntries: [],
      journalLines: [],
      rawBlocks: rawBlockDocs.map((d) => mapRawBlock(d.id, d.data, undefined, false)),
      finishedSlabs: finishedSlabDocs.map((d) =>
        mapFinishedSlab(d.id, d.data, undefined, false)
      ),
      cuttingRecords: cuttingDocs
        .map((d) => mapCuttingRecord(d.id, d.data, undefined, false))
        .sort((a, b) => b.cuttingDate - a.cuttingDate),
      stoneColors: stoneColorDocs.map((d) => mapStoneColor(d.id, d.data)),
      slabWidths: slabWidthDocs
        .map((d) => mapSlabWidth(d.id, d.data))
        .sort((a, b) => a.widthInches - b.widthInches),
      auditLogs: [],
    };
  }

  // ADMIN / MANAGER: read financial + ledger collections + companion financial collections
  const [
    accountDocs,
    transactionDocs,
    journalEntryDocs,
    journalLineDocs,
    rawBlockFinDocs,
    finishedSlabFinDocs,
    cuttingFinDocs,
    auditLogDocs,
  ] = await Promise.all([
    readCollectionWithContext(reader, orgId, "accounts"),
    readCollectionWithContext(reader, orgId, "transactions"),
    readCollectionWithContext(reader, orgId, "journal_entries"),
    readCollectionWithContext(reader, orgId, "journal_lines"),
    readOptionalCollection(reader, orgId, "raw_block_financials"),
    readOptionalCollection(reader, orgId, "finished_slab_financials"),
    readOptionalCollection(reader, orgId, "cutting_record_financials"),
    readOptionalCollection(reader, orgId, "audit_logs"),
  ]);

  const rawFinMap = new Map<string, Record<string, unknown>>(
    rawBlockFinDocs.map((d) => [d.id, d.data])
  );
  const slabFinMap = new Map<string, Record<string, unknown>>(
    finishedSlabFinDocs.map((d) => [d.id, d.data])
  );
  const cuttingFinMap = new Map<string, Record<string, unknown>>(
    cuttingFinDocs.map((d) => [d.id, d.data])
  );

  const accounts = accountDocs
    .map((d) => mapAccount(d.id, d.data))
    .sort((a, b) => a.code.localeCompare(b.code));

  const transactions = transactionDocs
    .map((d) => mapTransaction(d.id, d.data))
    .sort((a, b) => b.date - a.date || b.createdAt - a.createdAt);

  const journalEntries = journalEntryDocs
    .map((d) => mapJournalEntry(d.id, d.data))
    .sort((a, b) => b.date - a.date);

  const journalLines = journalLineDocs.map((d) => mapJournalLine(d.id, d.data));

  const rawBlocks = rawBlockDocs
    .map((d) => mapRawBlock(d.id, d.data, rawFinMap.get(d.id), true))
    .sort((a, b) => b.purchaseDate - a.purchaseDate);

  const finishedSlabs = finishedSlabDocs
    .map((d) => mapFinishedSlab(d.id, d.data, slabFinMap.get(d.id), true))
    .sort((a, b) => b.dateProduced - a.dateProduced);

  const cuttingRecords = cuttingDocs
    .map((d) => mapCuttingRecord(d.id, d.data, cuttingFinMap.get(d.id), true))
    .sort((a, b) => b.cuttingDate - a.cuttingDate);

  const stoneColors = stoneColorDocs
    .map((d) => mapStoneColor(d.id, d.data))
    .sort((a, b) => a.name.localeCompare(b.name));

  const slabWidths = slabWidthDocs
    .map((d) => mapSlabWidth(d.id, d.data))
    .sort((a, b) => a.widthInches - b.widthInches);

  const auditLogs = auditLogDocs
    .map((d) => mapAuditLog(d.id, d.data))
    .sort((a, b) => b.timestamp - a.timestamp);

  return {
    orgId,
    databaseId: boundDatabaseId,
    loadedAt: Date.now(),
    includesFinancials: true,
    accounts,
    transactions,
    journalEntries,
    journalLines,
    rawBlocks,
    finishedSlabs,
    cuttingRecords,
    stoneColors,
    slabWidths,
    auditLogs,
  };
}
