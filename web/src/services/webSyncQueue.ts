import type { Firestore } from "firebase/firestore";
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
  WebQueuedMutation,
  WebSyncQueueOperationType,
} from "../types/erp";
import type { TransactionFieldUpdate } from "./erpTransactionEngine.ts";
import {
  syncCuttingCompletionToFirestore,
  syncDispatchCuttingToFirestore,
  syncMultiCuttingCompletionToFirestore,
  syncRawBlockWeightFreightEditToFirestore,
  syncReversalToFirestore,
  syncSlabAdjustmentToFirestore,
  syncSlabWidthToFirestore,
  syncStoneColorToFirestore,
  syncTransactionBundleToFirestore,
  updateTransactionInFirestore,
  type WebSyncMutationResult,
} from "./firestoreSyncService.ts";

export const CONTROLLED_WEB_BATCH_SIZE = 20 as const;
export const WEB_SYNC_QUEUE_STORAGE_PREFIX = "salza_web_sync_queue_v1" as const;

export interface WebSyncStorageAdapter {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem(key: string): void;
}

const memoryFallbackStore = new Map<string, string>();

const memoryStorageAdapter: WebSyncStorageAdapter = {
  getItem: (key: string) => memoryFallbackStore.get(key) ?? null,
  setItem: (key: string, value: string) => {
    memoryFallbackStore.set(key, value);
  },
  removeItem: (key: string) => {
    memoryFallbackStore.delete(key);
  },
};

function resolveStorageAdapter(customStorage?: WebSyncStorageAdapter): WebSyncStorageAdapter {
  if (customStorage) {
    return customStorage;
  }
  try {
    const ls = (globalThis as unknown as { localStorage?: WebSyncStorageAdapter }).localStorage;
    if (ls && typeof ls.getItem === "function" && typeof ls.setItem === "function") {
      return ls;
    }
  } catch {
    // Restricted storage environment; use in-memory fallback
  }
  return memoryStorageAdapter;
}

export function getWebSyncQueueStorageKey(orgId: string, uid: string): string {
  return `${WEB_SYNC_QUEUE_STORAGE_PREFIX}:${orgId}:${uid}`;
}

export type WebQueuedMutationPayload =
  | {
      readonly kind: "TRANSACTION_CREATE";
      readonly txn: ErpTransaction;
      readonly journalEntry: ErpJournalEntry | null;
      readonly journalLines: readonly ErpJournalLine[];
      readonly rawBlock: ErpRawBlock | null;
      readonly updatedSlab: ErpFinishedSlab | null;
      readonly updatedSlabs?: readonly ErpFinishedSlab[] | undefined;
      readonly createdAccounts?: readonly ErpAccount[] | undefined;
    }
  | {
      readonly kind: "TRANSACTION_UPDATE";
      readonly txnId: string;
      readonly updates: TransactionFieldUpdate;
      readonly expectedVersion: number;
    }
  | {
      readonly kind: "TRANSACTION_REVERSAL";
      readonly originalTxn: ErpTransaction;
      readonly reversalTxn: ErpTransaction;
      readonly reversalJournalEntry: ErpJournalEntry | null;
      readonly reversalJournalLines: readonly ErpJournalLine[];
      readonly updatedRawBlock: ErpRawBlock | null;
      readonly updatedSlab: ErpFinishedSlab | null;
      readonly updatedSlabs?: readonly ErpFinishedSlab[] | undefined;
    }
  | {
      readonly kind: "CUTTING_COMPLETION";
      readonly updatedRecord: ErpCuttingRecord;
      readonly createdSlab: ErpFinishedSlab | null;
      readonly updatedRawBlock: ErpRawBlock | null;
    }
  | {
      readonly kind: "RAW_BLOCK_WEIGHT_FREIGHT_EDIT";
      readonly updatedBlock: ErpRawBlock;
      readonly editTxn: ErpTransaction;
      readonly editJournalEntry: ErpJournalEntry | null;
      readonly editJournalLines: readonly ErpJournalLine[];
      readonly updatedCuttingRecords: readonly ErpCuttingRecord[];
      readonly updatedSlabs: readonly ErpFinishedSlab[];
      readonly createdAccounts?: readonly ErpAccount[] | undefined;
      readonly auditLog: ErpAuditLog | null;
    }
  | {
      readonly kind: "DISPATCH_CUTTING";
      readonly cuttingRecord: ErpCuttingRecord;
      readonly updatedRawBlock: ErpRawBlock;
      readonly txn: ErpTransaction;
      readonly journalEntry: ErpJournalEntry | null;
      readonly journalLines: readonly ErpJournalLine[];
      readonly createdAccounts?: readonly ErpAccount[] | undefined;
      readonly auditLog: ErpAuditLog | null;
    }
  | {
      readonly kind: "MULTI_CUTTING_COMPLETION";
      readonly updatedRecord: ErpCuttingRecord;
      readonly isNewRecord?: boolean | undefined;
      readonly updatedRawBlock: ErpRawBlock;
      readonly createdSlabs: readonly ErpFinishedSlab[];
      readonly updatedExistingSlabs?: readonly ErpFinishedSlab[] | undefined;
      readonly journalEntry?: ErpJournalEntry | null | undefined;
      readonly journalLines?: readonly ErpJournalLine[] | undefined;
      readonly auditLog: ErpAuditLog | null;
    }
  | {
      readonly kind: "SLAB_ADJUSTMENT";
      readonly updatedSlab: ErpFinishedSlab;
      readonly txn: ErpTransaction | null;
      readonly journalEntry: ErpJournalEntry | null;
      readonly journalLines: readonly ErpJournalLine[];
      readonly createdAccounts?: readonly ErpAccount[] | undefined;
      readonly auditLog: ErpAuditLog | null;
    }
  | {
      readonly kind: "STONE_COLOR_UPSERT";
      readonly stoneColor: ErpStoneColor;
    }
  | {
      readonly kind: "SLAB_WIDTH_UPSERT";
      readonly slabWidth: ErpSlabWidth;
    };

function isValidQueuedItem(candidate: unknown): candidate is WebQueuedMutation {
  if (!candidate || typeof candidate !== "object") return false;
  const obj = candidate as Record<string, unknown>;
  return (
    typeof obj["id"] === "string" &&
    typeof obj["orgId"] === "string" &&
    typeof obj["uid"] === "string" &&
    typeof obj["operationType"] === "string" &&
    typeof obj["targetCollection"] === "string" &&
    typeof obj["targetEntityId"] === "string" &&
    typeof obj["payloadJson"] === "string" &&
    (obj["status"] === "PENDING" || obj["status"] === "FAILED" || obj["status"] === "CONFLICT") &&
    typeof obj["retryCount"] === "number" &&
    typeof obj["createdAt"] === "number"
  );
}

export function loadWebSyncQueue(
  orgId: string,
  uid: string,
  storage?: WebSyncStorageAdapter
): WebQueuedMutation[] {
  if (!orgId || !uid) return [];
  const adapter = resolveStorageAdapter(storage);
  const key = getWebSyncQueueStorageKey(orgId, uid);
  try {
    const raw = adapter.getItem(key);
    if (!raw) return [];
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    return parsed
      .filter(isValidQueuedItem)
      .sort((a, b) => a.createdAt - b.createdAt);
  } catch {
    return [];
  }
}

export function saveWebSyncQueue(
  orgId: string,
  uid: string,
  items: readonly WebQueuedMutation[],
  storage?: WebSyncStorageAdapter
): void {
  if (!orgId || !uid) return;
  const adapter = resolveStorageAdapter(storage);
  const key = getWebSyncQueueStorageKey(orgId, uid);
  if (items.length === 0) {
    adapter.removeItem(key);
    return;
  }
  adapter.setItem(key, JSON.stringify(items));
}

export function enqueueWebMutation(params: {
  readonly orgId: string;
  readonly uid: string;
  readonly operationType: WebSyncQueueOperationType;
  readonly targetCollection: string;
  readonly targetEntityId: string;
  readonly payload: WebQueuedMutationPayload;
  readonly storage?: WebSyncStorageAdapter | undefined;
}): { readonly items: readonly WebQueuedMutation[]; readonly added: WebQueuedMutation | null } {
  const { orgId, uid, operationType, targetCollection, targetEntityId, payload, storage } = params;
  if (!orgId || !uid) {
    return { items: [], added: null };
  }

  const current = loadWebSyncQueue(orgId, uid, storage);
  const payloadJson = JSON.stringify(payload);

  // Idempotency / duplicate coalescing for identical pending entry
  const duplicate = current.find(
    (item) =>
      item.status === "PENDING" &&
      item.operationType === operationType &&
      item.targetCollection === targetCollection &&
      item.targetEntityId === targetEntityId &&
      item.payloadJson === payloadJson
  );
  if (duplicate) {
    return { items: current, added: null };
  }

  const now = Date.now();
  const entry: WebQueuedMutation = {
    id: `wq_${operationType.toLowerCase()}_${targetEntityId}_${now}_${Math.random()
      .toString(36)
      .slice(2, 7)}`,
    orgId,
    uid,
    operationType,
    targetCollection,
    targetEntityId,
    payloadJson,
    status: "PENDING",
    retryCount: 0,
    createdAt: now,
  };

  const next = [...current, entry];
  saveWebSyncQueue(orgId, uid, next, storage);
  return { items: next, added: entry };
}

export interface WebProtectedEntitySets {
  readonly accounts: ReadonlySet<string>;
  readonly transactions: ReadonlySet<string>;
  readonly rawBlocks: ReadonlySet<string>;
  readonly finishedSlabs: ReadonlySet<string>;
  readonly cuttingRecords: ReadonlySet<string>;
  readonly allKeys: ReadonlySet<string>;
}

export function getWebQueueProtectedEntityIds(
  orgId: string,
  uid: string,
  storage?: WebSyncStorageAdapter
): WebProtectedEntitySets {
  const queue = loadWebSyncQueue(orgId, uid, storage);
  const accounts = new Set<string>();
  const transactions = new Set<string>();
  const rawBlocks = new Set<string>();
  const finishedSlabs = new Set<string>();
  const cuttingRecords = new Set<string>();
  const allKeys = new Set<string>();

  for (const item of queue) {
    allKeys.add(`${item.targetCollection}:${item.targetEntityId}`);
    if (item.targetCollection === "accounts") {
      accounts.add(item.targetEntityId);
    } else if (item.targetCollection === "transactions") {
      transactions.add(item.targetEntityId);
    } else if (item.targetCollection === "raw_blocks") {
      rawBlocks.add(item.targetEntityId);
    } else if (item.targetCollection === "finished_slabs") {
      finishedSlabs.add(item.targetEntityId);
    } else if (item.targetCollection === "cutting_records") {
      cuttingRecords.add(item.targetEntityId);
    }

    // Also protect secondary entities carried in bundled mutations
    try {
      const parsed = JSON.parse(item.payloadJson) as WebQueuedMutationPayload;
      if (parsed.kind === "TRANSACTION_CREATE") {
        if (parsed.rawBlock) rawBlocks.add(parsed.rawBlock.blockNumber);
        if (parsed.updatedSlab) finishedSlabs.add(parsed.updatedSlab.slabId);
        if (parsed.updatedSlabs) {
          for (const sl of parsed.updatedSlabs) finishedSlabs.add(sl.slabId);
        }
        if (parsed.createdAccounts) {
          for (const acc of parsed.createdAccounts) accounts.add(acc.id);
        }
      } else if (parsed.kind === "TRANSACTION_REVERSAL") {
        transactions.add(parsed.originalTxn.id);
        transactions.add(parsed.reversalTxn.id);
        if (parsed.updatedRawBlock) rawBlocks.add(parsed.updatedRawBlock.blockNumber);
        if (parsed.updatedSlab) finishedSlabs.add(parsed.updatedSlab.slabId);
        if (parsed.updatedSlabs) {
          for (const sl of parsed.updatedSlabs) finishedSlabs.add(sl.slabId);
        }
      } else if (parsed.kind === "CUTTING_COMPLETION") {
        cuttingRecords.add(parsed.updatedRecord.id);
        if (parsed.createdSlab) finishedSlabs.add(parsed.createdSlab.slabId);
        if (parsed.updatedRawBlock) rawBlocks.add(parsed.updatedRawBlock.blockNumber);
      } else if (parsed.kind === "RAW_BLOCK_WEIGHT_FREIGHT_EDIT") {
        rawBlocks.add(parsed.updatedBlock.blockNumber);
        transactions.add(parsed.editTxn.id);
        for (const cr of parsed.updatedCuttingRecords) cuttingRecords.add(cr.id);
        for (const sl of parsed.updatedSlabs) finishedSlabs.add(sl.slabId);
        if (parsed.createdAccounts) {
          for (const acc of parsed.createdAccounts) accounts.add(acc.id);
        }
      } else if (parsed.kind === "DISPATCH_CUTTING") {
        cuttingRecords.add(parsed.cuttingRecord.id);
        rawBlocks.add(parsed.updatedRawBlock.blockNumber);
        transactions.add(parsed.txn.id);
        if (parsed.createdAccounts) {
          for (const acc of parsed.createdAccounts) accounts.add(acc.id);
        }
      } else if (parsed.kind === "MULTI_CUTTING_COMPLETION") {
        cuttingRecords.add(parsed.updatedRecord.id);
        rawBlocks.add(parsed.updatedRawBlock.blockNumber);
        for (const sl of parsed.createdSlabs) finishedSlabs.add(sl.slabId);
        if (parsed.updatedExistingSlabs) {
          for (const sl of parsed.updatedExistingSlabs) finishedSlabs.add(sl.slabId);
        }
      } else if (parsed.kind === "SLAB_ADJUSTMENT") {
        finishedSlabs.add(parsed.updatedSlab.slabId);
        if (parsed.txn) transactions.add(parsed.txn.id);
        if (parsed.createdAccounts) {
          for (const acc of parsed.createdAccounts) accounts.add(acc.id);
        }
      }
    } catch {
      // Primary key already protected
    }
  }

  return { accounts, transactions, rawBlocks, finishedSlabs, cuttingRecords, allKeys };
}

/**
 * Merges incoming remote Firestore documents into local state while preserving any entity
 * that has unsynced or conflicted changes in the durable Web sync queue.
 */
export function mergeRemoteCollectionPreservingLocal<T>(params: {
  readonly existing: readonly T[];
  readonly remote: readonly T[];
  readonly getId: (item: T) => string;
  readonly protectedIds: ReadonlySet<string>;
  readonly sortFn?: ((a: T, b: T) => number) | undefined;
}): readonly T[] {
  const { existing, remote, getId, protectedIds, sortFn } = params;
  const mergedMap = new Map<string, T>();

  for (const item of remote) {
    mergedMap.set(getId(item), item);
  }

  // Re-apply local unsynced/conflicted items so remote snapshots never clobber pending work
  if (protectedIds.size > 0) {
    for (const localItem of existing) {
      const id = getId(localItem);
      if (protectedIds.has(id)) {
        mergedMap.set(id, localItem);
      }
    }
  }

  const result = Array.from(mergedMap.values());
  if (sortFn) {
    result.sort(sortFn);
  }
  return result;
}

export interface FlushWebSyncQueueResult {
  readonly totalBefore: number;
  readonly syncedCount: number;
  readonly skippedDuplicateCount: number;
  readonly conflictCount: number;
  readonly remainingPendingCount: number;
  readonly batchesCompleted: number;
  readonly haltedByGuard: boolean;
  readonly haltedOnError: boolean;
  readonly lastError?: string | undefined;
  readonly remainingQueue: readonly WebQueuedMutation[];
}

export type WebQueueItemRunner = (item: WebQueuedMutation) => Promise<WebSyncMutationResult>;

function classifySyncErrorAsConflict(err: unknown): boolean {
  const msg = err instanceof Error ? err.message : String(err);
  const lower = msg.toLowerCase();
  return (
    lower.includes("security_block") ||
    lower.includes("version conflict") ||
    lower.includes("cannot update missing remote transaction") ||
    lower.includes("permission-denied") ||
    lower.includes("permission denied")
  );
}

export function createDefaultWebQueueRunner(params: {
  readonly firestore: Firestore | null;
  readonly authorization: OrganizationAuthorization;
  readonly identity: AuthenticatedIdentity | null;
}): WebQueueItemRunner {
  const { firestore, authorization, identity } = params;

  return async (item: WebQueuedMutation): Promise<WebSyncMutationResult> => {
    const payload = JSON.parse(item.payloadJson) as WebQueuedMutationPayload;
    switch (payload.kind) {
      case "TRANSACTION_CREATE":
        return syncTransactionBundleToFirestore({
          firestore,
          authorization,
          txn: payload.txn,
          journalEntry: payload.journalEntry,
          journalLines: payload.journalLines,
          rawBlock: payload.rawBlock,
          updatedSlab: payload.updatedSlab,
          updatedSlabs: payload.updatedSlabs,
          createdAccounts: payload.createdAccounts,
        });
      case "TRANSACTION_UPDATE":
        return updateTransactionInFirestore({
          firestore,
          authorization,
          txnId: payload.txnId,
          updates: payload.updates,
          expectedVersion: payload.expectedVersion,
        });
      case "TRANSACTION_REVERSAL":
        return syncReversalToFirestore({
          firestore,
          authorization,
          originalTxn: payload.originalTxn,
          reversalTxn: payload.reversalTxn,
          reversalJournalEntry: payload.reversalJournalEntry,
          reversalJournalLines: payload.reversalJournalLines,
          updatedRawBlock: payload.updatedRawBlock,
          updatedSlab: payload.updatedSlab,
          updatedSlabs: payload.updatedSlabs,
        });
      case "CUTTING_COMPLETION":
        return syncCuttingCompletionToFirestore({
          firestore,
          authorization,
          updatedRecord: payload.updatedRecord,
          createdSlab: payload.createdSlab,
          updatedRawBlock: payload.updatedRawBlock,
        });
      case "RAW_BLOCK_WEIGHT_FREIGHT_EDIT":
        return syncRawBlockWeightFreightEditToFirestore({
          firestore,
          authorization,
          identity,
          updatedBlock: payload.updatedBlock,
          editTxn: payload.editTxn,
          editJournalEntry: payload.editJournalEntry,
          editJournalLines: payload.editJournalLines,
          updatedCuttingRecords: payload.updatedCuttingRecords,
          updatedSlabs: payload.updatedSlabs,
          createdAccounts: payload.createdAccounts,
          auditLog: payload.auditLog,
        });
      case "DISPATCH_CUTTING":
        return syncDispatchCuttingToFirestore({
          firestore,
          authorization,
          identity,
          cuttingRecord: payload.cuttingRecord,
          updatedRawBlock: payload.updatedRawBlock,
          txn: payload.txn,
          journalEntry: payload.journalEntry,
          journalLines: payload.journalLines,
          createdAccounts: payload.createdAccounts,
          auditLog: payload.auditLog,
        });
      case "MULTI_CUTTING_COMPLETION":
        return syncMultiCuttingCompletionToFirestore({
          firestore,
          authorization,
          identity,
          updatedRecord: payload.updatedRecord,
          isNewRecord: payload.isNewRecord,
          updatedRawBlock: payload.updatedRawBlock,
          createdSlabs: payload.createdSlabs,
          updatedExistingSlabs: payload.updatedExistingSlabs,
          journalEntry: payload.journalEntry,
          journalLines: payload.journalLines,
          auditLog: payload.auditLog,
        });
      case "SLAB_ADJUSTMENT":
        return syncSlabAdjustmentToFirestore({
          firestore,
          authorization,
          identity,
          updatedSlab: payload.updatedSlab,
          txn: payload.txn,
          journalEntry: payload.journalEntry,
          journalLines: payload.journalLines,
          createdAccounts: payload.createdAccounts,
          auditLog: payload.auditLog,
        });
      case "STONE_COLOR_UPSERT":
        return syncStoneColorToFirestore({
          firestore,
          authorization,
          stoneColor: payload.stoneColor,
        });
      case "SLAB_WIDTH_UPSERT":
        return syncSlabWidthToFirestore({
          firestore,
          authorization,
          slabWidth: payload.slabWidth,
        });
    }
  };
}

export async function flushWebSyncQueue(params: {
  readonly orgId: string;
  readonly uid: string;
  readonly firestore?: Firestore | null | undefined;
  readonly authorization?: OrganizationAuthorization | undefined;
  readonly identity?: AuthenticatedIdentity | null | undefined;
  readonly itemRunner?: WebQueueItemRunner | undefined;
  readonly storage?: WebSyncStorageAdapter | undefined;
  readonly batchSize?: number | undefined;
}): Promise<FlushWebSyncQueueResult> {
  const {
    orgId,
    uid,
    firestore = null,
    authorization,
    identity = null,
    itemRunner,
    storage,
    batchSize = CONTROLLED_WEB_BATCH_SIZE,
  } = params;

  const initialQueue = loadWebSyncQueue(orgId, uid, storage);
  if (initialQueue.length === 0) {
    return {
      totalBefore: 0,
      syncedCount: 0,
      skippedDuplicateCount: 0,
      conflictCount: 0,
      remainingPendingCount: 0,
      batchesCompleted: 0,
      haltedByGuard: false,
      haltedOnError: false,
      remainingQueue: [],
    };
  }

  const runner: WebQueueItemRunner =
    itemRunner ??
    createDefaultWebQueueRunner({
      firestore,
      authorization: authorization ?? {
        status: "not_checked",
        orgId: null,
        role: null,
        reason: "Missing authorization context",
      },
      identity,
    });

  let workingQueue = [...initialQueue];
  const conflictedEntityKeys = new Set<string>(
    workingQueue
      .filter((i) => i.status === "CONFLICT")
      .map((i) => `${i.targetCollection}:${i.targetEntityId}`)
  );

  const eligible = workingQueue.filter(
    (i) =>
      i.status !== "CONFLICT" &&
      !conflictedEntityKeys.has(`${i.targetCollection}:${i.targetEntityId}`)
  );

  let syncedCount = 0;
  let skippedDuplicateCount = 0;
  let batchesCompleted = 0;
  let haltedByGuard = false;
  let haltedOnError = false;
  let lastError: string | undefined;

  const safeBatchSize = Math.max(1, Math.floor(batchSize));

  for (let offset = 0; offset < eligible.length; offset += safeBatchSize) {
    const chunk = eligible.slice(offset, offset + safeBatchSize);
    let chunkHadFailure = false;

    for (const item of chunk) {
      if (conflictedEntityKeys.has(`${item.targetCollection}:${item.targetEntityId}`)) {
        continue;
      }

      try {
        const result = await runner(item);
        if (result.outcome === "guarded") {
          haltedByGuard = true;
          chunkHadFailure = true;
          lastError = result.reason ?? "Production write guard active.";
          break;
        }
        if (result.outcome === "conflict") {
          const reason = result.reason ?? "Version or integrity conflict detected.";
          workingQueue = workingQueue.map((q) =>
            q.id === item.id
              ? {
                  ...q,
                  status: "CONFLICT" as const,
                  retryCount: q.retryCount + 1,
                  lastError: reason,
                }
              : q
          );
          conflictedEntityKeys.add(`${item.targetCollection}:${item.targetEntityId}`);
          lastError = reason;
          saveWebSyncQueue(orgId, uid, workingQueue, storage);
          continue;
        }

        if (!result.verifiedReadBack) {
          throw new Error("Remote read-back verification failed; retaining item in queue.");
        }

        // Remove confirmed item from durable queue
        workingQueue = workingQueue.filter((q) => q.id !== item.id);
        saveWebSyncQueue(orgId, uid, workingQueue, storage);

        if (result.outcome === "skipped_duplicate") {
          skippedDuplicateCount += 1;
        } else {
          syncedCount += 1;
        }
      } catch (err: unknown) {
        const msg = err instanceof Error ? err.message : String(err);
        lastError = msg;
        if (classifySyncErrorAsConflict(err)) {
          workingQueue = workingQueue.map((q) =>
            q.id === item.id
              ? {
                  ...q,
                  status: "CONFLICT" as const,
                  retryCount: q.retryCount + 1,
                  lastError: msg,
                }
              : q
          );
          conflictedEntityKeys.add(`${item.targetCollection}:${item.targetEntityId}`);
          saveWebSyncQueue(orgId, uid, workingQueue, storage);
          continue;
        }

        // Transient / network error: mark FAILED, increment retryCount, halt batching immediately
        workingQueue = workingQueue.map((q) =>
          q.id === item.id
            ? {
                ...q,
                status: "FAILED" as const,
                retryCount: q.retryCount + 1,
                lastError: msg,
              }
            : q
        );
        saveWebSyncQueue(orgId, uid, workingQueue, storage);
        haltedOnError = true;
        chunkHadFailure = true;
        break;
      }
    }

    if (chunkHadFailure) {
      break;
    }
    batchesCompleted += 1;
  }

  const conflictCount = workingQueue.filter((i) => i.status === "CONFLICT").length;
  const remainingPendingCount = workingQueue.filter((i) => i.status !== "CONFLICT").length;

  return {
    totalBefore: initialQueue.length,
    syncedCount,
    skippedDuplicateCount,
    conflictCount,
    remainingPendingCount,
    batchesCompleted,
    haltedByGuard,
    haltedOnError,
    ...(lastError ? { lastError } : {}),
    remainingQueue: workingQueue,
  };
}
