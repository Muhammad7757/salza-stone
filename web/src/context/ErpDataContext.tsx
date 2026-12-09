import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { firebaseProjectMetadata, firebaseRuntime } from "../config/firebase";
import { useAuth } from "./AuthContext";
import {
  canViewFinancialData,
  classifyFirestoreError,
  fetchReadOnlyErpSnapshot,
  isAuthorizationVerified,
} from "../services/firestoreReadRepository";
import {
  isEmulatorEnvironment,
  subscribeToAllAuthorizedCollections,
} from "../services/firestoreSyncService";
import {
  enqueueWebMutation,
  flushWebSyncQueue,
  getWebQueueProtectedEntityIds,
  loadWebSyncQueue,
  mergeRemoteCollectionPreservingLocal,
  type WebQueuedMutationPayload,
} from "../services/webSyncQueue";
import {
  computeBalanceSheet,
  computeCutterLedgerSummaries,
  computeDashboardSummary,
  computeMonthlyTrends,
  computePartySummaries,
  computeProfitAndLoss,
  computeStoneBreakdown,
  computeTrialBalance,
} from "../services/erpAccounting";
import {
  applyCuttingRecordCompletion,
  applyEditRawBlockWeightAndFreight,
  applyTransactionFieldUpdate,
  applyTransactionMutation,
  applyTransactionReversal,
  type TransactionFieldUpdate,
  type TransactionInput,
} from "../services/erpTransactionEngine";
import {
  applyAdjustSlabInventory,
  applyDispatchBlockForCutting,
  applyMultiLotCuttingCompletion,
  applyUpsertSlabWidth,
  applyUpsertStoneColor,
  type DispatchCuttingInput,
  type MultiLotProductionInput,
} from "../services/erpProductionEngine";
import {
  loadErpModePreferences,
  saveSlabProductionMode,
  saveSlabSaleMode,
  subscribeErpModePreferences,
  type SlabWorkflowMode,
} from "../services/erpPreferences";
import type {
  BalanceSheetReport,
  CuttingCompanySummary,
  DashboardSummary,
  ErpDataError,
  ErpDataLoadStatus,
  ErpReadSnapshot,
  ErpTransaction,
  MonthlyTrendItem,
  PartySummary,
  ProfitAndLossReport,
  StoneColorBreakdown,
  TrialBalanceRow,
  WebSyncQueueOperationType,
  WebSyncStatus,
} from "../types/erp";

interface ErpDataContextValue {
  readonly loadStatus: ErpDataLoadStatus;
  readonly snapshot: ErpReadSnapshot | null;
  readonly error: ErpDataError | null;
  readonly lastRefreshedAt: number | null;
  readonly isRefreshing: boolean;
  readonly syncStatus: WebSyncStatus;
  readonly pendingSyncCount: number;
  readonly conflictCount: number;
  readonly lastSyncedAt: number | null;
  readonly syncError: string | null;
  readonly isSyncing: boolean;
  readonly slabProductionMode: SlabWorkflowMode;
  readonly slabSaleMode: SlabWorkflowMode;
  readonly setSlabProductionMode: (mode: SlabWorkflowMode) => void;
  readonly setSlabSaleMode: (mode: SlabWorkflowMode) => void;
  readonly refreshSnapshot: () => Promise<void>;
  readonly retryPendingSync: () => Promise<void>;
  readonly recordTransaction: (input: TransactionInput) => void;
  readonly updateTransaction: (txnId: string, updates: TransactionFieldUpdate) => void;
  readonly reverseTransaction: (txnId: string) => void;
  readonly completeCuttingRecord: (
    recordId: string,
    producedSqft: number,
    wasteTons: number,
    totalCuttingCost: number
  ) => void;
  readonly dispatchBlockForCutting: (input: DispatchCuttingInput) => void;
  readonly completeCuttingMultiLot: (input: MultiLotProductionInput) => void;
  readonly adjustSlabInventory: (
    slabId: string,
    newAvailableSqft: number,
    reason: string
  ) => void;
  readonly upsertStoneColor: (
    name: string,
    hexCode: string,
    description?: string
  ) => void;
  readonly upsertSlabWidth: (widthInches: number, isActive?: boolean) => void;
  readonly editRawBlockWeightAndFreight: (
    blockNumber: string,
    newWeightTons: number,
    newFreightCost: number,
    reason: string
  ) => void;
  readonly dashboardSummary: DashboardSummary | null;
  readonly trialBalance: readonly TrialBalanceRow[];
  readonly profitAndLoss: ProfitAndLossReport | null;
  readonly balanceSheet: BalanceSheetReport | null;
  readonly stoneBreakdown: readonly StoneColorBreakdown[];
  readonly monthlyTrends: readonly MonthlyTrendItem[];
  readonly cutterSummaries: readonly CuttingCompanySummary[];
  readonly partySummaries: readonly PartySummary[];
}

const ErpDataContext = createContext<ErpDataContextValue | null>(null);

function isSnapshotEmpty(snap: ErpReadSnapshot): boolean {
  return (
    snap.accounts.length === 0 &&
    snap.transactions.length === 0 &&
    snap.journalEntries.length === 0 &&
    snap.journalLines.length === 0 &&
    snap.rawBlocks.length === 0 &&
    snap.finishedSlabs.length === 0 &&
    snap.cuttingRecords.length === 0 &&
    snap.stoneColors.length === 0 &&
    snap.slabWidths.length === 0
  );
}

export function mergeRemoteTransactions(
  existing: readonly ErpTransaction[],
  remote: readonly ErpTransaction[]
): { readonly merged: readonly ErpTransaction[]; readonly changed: boolean } {
  if (remote.length === 0) {
    return { merged: existing, changed: false };
  }

  const byId = new Map<string, ErpTransaction>();
  for (const item of existing) {
    byId.set(item.id, item);
  }

  let changed = false;
  for (const item of remote) {
    const prev = byId.get(item.id);
    if (!prev) {
      byId.set(item.id, item);
      changed = true;
    } else if (
      item.version > prev.version ||
      item.isReversed !== prev.isReversed ||
      item.paidAmount !== prev.paidAmount ||
      item.paymentStatus !== prev.paymentStatus ||
      item.notes !== prev.notes
    ) {
      byId.set(item.id, item);
      changed = true;
    }
  }

  if (!changed) {
    return { merged: existing, changed: false };
  }

  const sorted = Array.from(byId.values()).sort(
    (a, b) => b.date - a.date || b.createdAt - a.createdAt
  );
  return { merged: sorted, changed: true };
}

function isLiveSyncPermitted(): boolean {
  return firebaseProjectMetadata.liveSyncEnabled || isEmulatorEnvironment();
}

export function ErpDataProvider({ children }: { readonly children: ReactNode }) {
  const { authStatus, authorization, identity } = useAuth();
  const [loadStatus, setLoadStatus] = useState<ErpDataLoadStatus>("idle");
  const [snapshot, setSnapshot] = useState<ErpReadSnapshot | null>(null);
  const [error, setError] = useState<ErpDataError | null>(null);
  const [isRefreshing, setIsRefreshing] = useState(false);

  const [syncStatus, setSyncStatus] = useState<WebSyncStatus>("idle");
  const [pendingSyncCount, setPendingSyncCount] = useState(0);
  const [conflictCount, setConflictCount] = useState(0);
  const [lastSyncedAt, setLastSyncedAt] = useState<number | null>(null);
  const [syncError, setSyncError] = useState<string | null>(null);
  const [isSyncing, setIsSyncing] = useState(false);
  const [modePrefs, setModePrefs] = useState(() => loadErpModePreferences());

  useEffect(() => {
    return subscribeErpModePreferences((nextPrefs) => {
      setModePrefs(nextPrefs);
    });
  }, []);

  const setSlabProductionMode = useCallback((mode: SlabWorkflowMode) => {
    setModePrefs(saveSlabProductionMode(mode));
  }, []);

  const setSlabSaleMode = useCallback((mode: SlabWorkflowMode) => {
    setModePrefs(saveSlabSaleMode(mode));
  }, []);

  const snapshotRef = useRef<ErpReadSnapshot | null>(null);
  snapshotRef.current = snapshot;
  const flushInFlightRef = useRef(false);

  const isAuthorized =
    authStatus === "authenticated" && isAuthorizationVerified(authorization);
  const activeOrgId = authorization.orgId ?? "";
  const activeUid = identity?.uid ?? "";

  const refreshQueueMetrics = useCallback(() => {
    if (!activeOrgId || !activeUid) {
      setPendingSyncCount(0);
      setConflictCount(0);
      return { pending: 0, conflicts: 0 };
    }
    const queue = loadWebSyncQueue(activeOrgId, activeUid);
    const conflicts = queue.filter((q) => q.status === "CONFLICT").length;
    const pending = queue.filter((q) => q.status !== "CONFLICT").length;
    setConflictCount(conflicts);
    setPendingSyncCount(pending);
    return { pending, conflicts };
  }, [activeOrgId, activeUid]);

  const deriveIdleSyncStatus = useCallback(
    (pending: number, conflicts: number): WebSyncStatus => {
      if (!isAuthorized) return "idle";
      if (conflicts > 0) return "conflict";
      if (!isLiveSyncPermitted()) {
        return pending > 0 ? "offline_queued" : "guarded";
      }
      if (typeof navigator !== "undefined" && navigator.onLine === false) {
        return pending > 0 ? "offline_queued" : "listening";
      }
      if (pending > 0) return "offline_queued";
      return "listening";
    },
    [isAuthorized]
  );

  const retryPendingSync = useCallback(async () => {
    if (!isAuthorized || !activeOrgId || !activeUid || !firebaseRuntime.firestore) {
      return;
    }
    const { pending, conflicts } = refreshQueueMetrics();

    if (!isLiveSyncPermitted()) {
      setSyncStatus(deriveIdleSyncStatus(pending, conflicts));
      if (pending > 0) {
        setSyncError("Production write guard active (liveSyncEnabled=false); mutations safely queued.");
      }
      return;
    }

    if (typeof navigator !== "undefined" && navigator.onLine === false) {
      setSyncStatus("offline_queued");
      setSyncError("Browser is offline; pending mutations will auto-sync when connection returns.");
      return;
    }

    if (flushInFlightRef.current) return;
    flushInFlightRef.current = true;
    setIsSyncing(true);
    setSyncStatus("syncing");
    setSyncError(null);

    try {
      const result = await flushWebSyncQueue({
        orgId: activeOrgId,
        uid: activeUid,
        firestore: firebaseRuntime.firestore,
        authorization,
        identity,
      });
      setPendingSyncCount(result.remainingPendingCount);
      setConflictCount(result.conflictCount);
      if (result.syncedCount > 0 || result.skippedDuplicateCount > 0) {
        setLastSyncedAt(Date.now());
      }
      if (result.conflictCount > 0) {
        setSyncStatus("conflict");
        setSyncError(result.lastError ?? "One or more queued items have version/rule conflicts.");
      } else if (result.haltedByGuard) {
        setSyncStatus(result.remainingPendingCount > 0 ? "offline_queued" : "guarded");
        setSyncError(result.lastError ?? "Production write guard active.");
      } else if (result.haltedOnError) {
        setSyncStatus(
          typeof navigator !== "undefined" && navigator.onLine === false
            ? "offline_queued"
            : "error"
        );
        setSyncError(result.lastError ?? "Sync halted cleanly on transient error; will retry.");
      } else {
        setSyncStatus("listening");
        setSyncError(null);
      }
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : String(err);
      setSyncStatus("error");
      setSyncError(msg);
    } finally {
      flushInFlightRef.current = false;
      setIsSyncing(false);
    }
  }, [
    isAuthorized,
    activeOrgId,
    activeUid,
    authorization,
    identity,
    refreshQueueMetrics,
    deriveIdleSyncStatus,
  ]);

  const queueMutationAndAttemptFlush = useCallback(
    (params: {
      readonly operationType: WebSyncQueueOperationType;
      readonly targetCollection: string;
      readonly targetEntityId: string;
      readonly payload: WebQueuedMutationPayload;
    }) => {
      if (!activeOrgId || !activeUid) return;
      enqueueWebMutation({
        orgId: activeOrgId,
        uid: activeUid,
        operationType: params.operationType,
        targetCollection: params.targetCollection,
        targetEntityId: params.targetEntityId,
        payload: params.payload,
      });
      const { pending, conflicts } = refreshQueueMetrics();
      setSyncStatus(deriveIdleSyncStatus(pending, conflicts));
      void retryPendingSync();
    },
    [activeOrgId, activeUid, refreshQueueMetrics, deriveIdleSyncStatus, retryPendingSync]
  );

  const loadSnapshot = useCallback(async () => {
    if (authStatus !== "authenticated" || !isAuthorizationVerified(authorization)) {
      setSnapshot(null);
      setError(null);
      setLoadStatus("unauthorized");
      return;
    }

    setIsRefreshing(true);
    setError(null);
    if (!snapshotRef.current) {
      setLoadStatus("loading");
    }

    try {
      const result = await fetchReadOnlyErpSnapshot({
        authorization,
        firestore: firebaseRuntime.firestore,
        boundDatabaseId: firebaseRuntime.boundDatabaseId,
      });

      const currentSnap = snapshotRef.current;
      const protectedSets =
        activeOrgId && activeUid
          ? getWebQueueProtectedEntityIds(activeOrgId, activeUid)
          : null;

      if (currentSnap && protectedSets && protectedSets.allKeys.size > 0) {
        setSnapshot({
          ...result,
          accounts: mergeRemoteCollectionPreservingLocal({
            existing: currentSnap.accounts,
            remote: result.accounts,
            getId: (a) => a.id,
            protectedIds: protectedSets.accounts,
            sortFn: (a, b) => a.code.localeCompare(b.code),
          }),
          transactions: mergeRemoteCollectionPreservingLocal({
            existing: currentSnap.transactions,
            remote: result.transactions,
            getId: (t) => t.id,
            protectedIds: protectedSets.transactions,
            sortFn: (a, b) => b.date - a.date || b.createdAt - a.createdAt,
          }),
          rawBlocks: mergeRemoteCollectionPreservingLocal({
            existing: currentSnap.rawBlocks,
            remote: result.rawBlocks,
            getId: (b) => b.blockNumber,
            protectedIds: protectedSets.rawBlocks,
            sortFn: (a, b) => b.purchaseDate - a.purchaseDate,
          }),
          finishedSlabs: mergeRemoteCollectionPreservingLocal({
            existing: currentSnap.finishedSlabs,
            remote: result.finishedSlabs,
            getId: (s) => s.slabId,
            protectedIds: protectedSets.finishedSlabs,
            sortFn: (a, b) => b.dateProduced - a.dateProduced,
          }),
          cuttingRecords: mergeRemoteCollectionPreservingLocal({
            existing: currentSnap.cuttingRecords,
            remote: result.cuttingRecords,
            getId: (c) => c.id,
            protectedIds: protectedSets.cuttingRecords,
            sortFn: (a, b) => b.cuttingDate - a.cuttingDate,
          }),
        });
      } else {
        setSnapshot(result);
      }

      setLoadStatus(isSnapshotEmpty(result) ? "empty" : "ready");
      setLastSyncedAt(Date.now());
    } catch (err: unknown) {
      const classified = classifyFirestoreError(err);
      setError(classified);
      if (!snapshotRef.current) {
        setSnapshot(null);
      }
      if (classified.kind === "permission_denied") {
        setLoadStatus("permission_denied");
      } else if (classified.kind === "unauthorized_role") {
        setLoadStatus("unauthorized");
      } else {
        setLoadStatus("error");
      }
    } finally {
      setIsRefreshing(false);
    }
  }, [authStatus, authorization, activeOrgId, activeUid]);

  useEffect(() => {
    if (!isAuthorized) {
      setSnapshot(null);
      setError(null);
      setLoadStatus("unauthorized");
      setSyncStatus("idle");
      setPendingSyncCount(0);
      setConflictCount(0);
      setSyncError(null);
      return;
    }

    let cancelled = false;
    setLoadStatus("loading");
    setError(null);
    const { pending, conflicts } = refreshQueueMetrics();
    setSyncStatus(deriveIdleSyncStatus(pending, conflicts));

    void fetchReadOnlyErpSnapshot({
      authorization,
      firestore: firebaseRuntime.firestore,
      boundDatabaseId: firebaseRuntime.boundDatabaseId,
    })
      .then((result) => {
        if (cancelled) return;
        setSnapshot(result);
        setLoadStatus(isSnapshotEmpty(result) ? "empty" : "ready");
        setLastSyncedAt(Date.now());
      })
      .catch((err: unknown) => {
        if (cancelled) return;
        const classified = classifyFirestoreError(err);
        setError(classified);
        setSnapshot(null);
        setLoadStatus(
          classified.kind === "permission_denied"
            ? "permission_denied"
            : classified.kind === "unauthorized_role"
              ? "unauthorized"
              : "error"
        );
      });

    // Attach multi-collection live Firestore listeners (STAFF strictly operational only)
    let unsubscribe: (() => void) | null = null;
    if (firebaseRuntime.firestore && authorization.orgId && isLiveSyncPermitted()) {
      try {
        unsubscribe = subscribeToAllAuthorizedCollections({
          firestore: firebaseRuntime.firestore,
          authorization,
          callbacks: {
            onAccounts: (remoteAccounts) => {
              if (cancelled) return;
              const protectedIds = getWebQueueProtectedEntityIds(
                activeOrgId,
                activeUid
              ).accounts;
              setSnapshot((prev) => {
                if (!prev) return prev;
                const accounts = mergeRemoteCollectionPreservingLocal({
                  existing: prev.accounts,
                  remote: remoteAccounts,
                  getId: (a) => a.id,
                  protectedIds,
                  sortFn: (a, b) => a.code.localeCompare(b.code),
                });
                return { ...prev, accounts, loadedAt: Date.now() };
              });
            },
            onTransactions: (remoteTxns) => {
              if (cancelled) return;
              const protectedIds = getWebQueueProtectedEntityIds(
                activeOrgId,
                activeUid
              ).transactions;
              setSnapshot((prev) => {
                if (!prev) return prev;
                const transactions = mergeRemoteCollectionPreservingLocal({
                  existing: prev.transactions,
                  remote: remoteTxns,
                  getId: (t) => t.id,
                  protectedIds,
                  sortFn: (a, b) => b.date - a.date || b.createdAt - a.createdAt,
                });
                return { ...prev, transactions, loadedAt: Date.now() };
              });
            },
            onJournalEntries: (journalEntries) => {
              if (cancelled) return;
              setSnapshot((prev) =>
                prev ? { ...prev, journalEntries, loadedAt: Date.now() } : prev
              );
            },
            onJournalLines: (journalLines) => {
              if (cancelled) return;
              setSnapshot((prev) =>
                prev ? { ...prev, journalLines, loadedAt: Date.now() } : prev
              );
            },
            onRawBlocks: (remoteBlocks) => {
              if (cancelled) return;
              const protectedIds = getWebQueueProtectedEntityIds(
                activeOrgId,
                activeUid
              ).rawBlocks;
              setSnapshot((prev) => {
                if (!prev) return prev;
                const rawBlocks = mergeRemoteCollectionPreservingLocal({
                  existing: prev.rawBlocks,
                  remote: remoteBlocks,
                  getId: (b) => b.blockNumber,
                  protectedIds,
                  sortFn: (a, b) => b.purchaseDate - a.purchaseDate,
                });
                return { ...prev, rawBlocks, loadedAt: Date.now() };
              });
            },
            onFinishedSlabs: (remoteSlabs) => {
              if (cancelled) return;
              const protectedIds = getWebQueueProtectedEntityIds(
                activeOrgId,
                activeUid
              ).finishedSlabs;
              setSnapshot((prev) => {
                if (!prev) return prev;
                const finishedSlabs = mergeRemoteCollectionPreservingLocal({
                  existing: prev.finishedSlabs,
                  remote: remoteSlabs,
                  getId: (s) => s.slabId,
                  protectedIds,
                  sortFn: (a, b) => b.dateProduced - a.dateProduced,
                });
                return { ...prev, finishedSlabs, loadedAt: Date.now() };
              });
            },
            onCuttingRecords: (remoteRecords) => {
              if (cancelled) return;
              const protectedIds = getWebQueueProtectedEntityIds(
                activeOrgId,
                activeUid
              ).cuttingRecords;
              setSnapshot((prev) => {
                if (!prev) return prev;
                const cuttingRecords = mergeRemoteCollectionPreservingLocal({
                  existing: prev.cuttingRecords,
                  remote: remoteRecords,
                  getId: (c) => c.id,
                  protectedIds,
                  sortFn: (a, b) => b.cuttingDate - a.cuttingDate,
                });
                return { ...prev, cuttingRecords, loadedAt: Date.now() };
              });
            },
            onStoneColors: (stoneColors) => {
              if (cancelled) return;
              setSnapshot((prev) =>
                prev ? { ...prev, stoneColors, loadedAt: Date.now() } : prev
              );
            },
            onSlabWidths: (slabWidths) => {
              if (cancelled) return;
              setSnapshot((prev) =>
                prev ? { ...prev, slabWidths, loadedAt: Date.now() } : prev
              );
            },
            onAuditLogs: (auditLogs) => {
              if (cancelled) return;
              setSnapshot((prev) =>
                prev ? { ...prev, auditLogs, loadedAt: Date.now() } : prev
              );
            },
            onSyncActivity: ({ hasPendingWrites }) => {
              if (cancelled) return;
              if (!hasPendingWrites) {
                setLastSyncedAt(Date.now());
              }
            },
            onError: (collectionName, err) => {
              if (cancelled) return;
              const classified = classifyFirestoreError(err);
              console.warn(`Firestore listener error on ${collectionName}:`, classified.message);
              setSyncError(`${collectionName}: ${classified.message}`);
            },
          },
        });
      } catch (e) {
        console.warn("Failed to attach multi-collection Firestore listeners:", e);
      }
    }

    // Attempt initial queue flush if allowed and pending items exist
    if (pending > 0 && isLiveSyncPermitted()) {
      void retryPendingSync();
    }

    const handleOnline = () => {
      if (!cancelled) {
        void retryPendingSync();
      }
    };
    const handleOffline = () => {
      if (!cancelled) {
        const metrics = refreshQueueMetrics();
        if (metrics.pending > 0) {
          setSyncStatus("offline_queued");
        }
      }
    };

    if (typeof window !== "undefined") {
      window.addEventListener("online", handleOnline);
      window.addEventListener("offline", handleOffline);
    }

    return () => {
      cancelled = true;
      if (unsubscribe) unsubscribe();
      if (typeof window !== "undefined") {
        window.removeEventListener("online", handleOnline);
        window.removeEventListener("offline", handleOffline);
      }
    };
  }, [
    isAuthorized,
    authorization,
    activeOrgId,
    activeUid,
    refreshQueueMetrics,
    deriveIdleSyncStatus,
    retryPendingSync,
  ]);

  const dashboardSummary = useMemo(() => {
    if (!snapshot || !snapshot.includesFinancials) return null;
    return computeDashboardSummary(
      snapshot.accounts,
      snapshot.transactions,
      snapshot.journalLines,
      snapshot.rawBlocks,
      snapshot.finishedSlabs
    );
  }, [snapshot]);

  const trialBalance = useMemo(() => {
    if (!snapshot || !snapshot.includesFinancials) return [];
    return computeTrialBalance(snapshot.accounts, snapshot.journalLines);
  }, [snapshot]);

  const profitAndLoss = useMemo(() => {
    if (!snapshot || !snapshot.includesFinancials) return null;
    return computeProfitAndLoss(
      snapshot.accounts,
      snapshot.journalLines,
      snapshot.rawBlocks,
      snapshot.finishedSlabs
    );
  }, [snapshot]);

  const balanceSheet = useMemo(() => {
    if (!snapshot || !snapshot.includesFinancials) return null;
    return computeBalanceSheet(
      snapshot.accounts,
      snapshot.journalLines,
      snapshot.rawBlocks,
      snapshot.finishedSlabs
    );
  }, [snapshot]);

  const stoneBreakdown = useMemo(() => {
    if (!snapshot) return [];
    return computeStoneBreakdown(snapshot.rawBlocks, snapshot.finishedSlabs);
  }, [snapshot]);

  const monthlyTrends = useMemo(() => {
    if (!snapshot || !snapshot.includesFinancials) return [];
    return computeMonthlyTrends(
      snapshot.accounts,
      snapshot.journalEntries,
      snapshot.journalLines,
      snapshot.transactions
    );
  }, [snapshot]);

  const cutterSummaries = useMemo(() => {
    if (!snapshot || !snapshot.includesFinancials) return [];
    return computeCutterLedgerSummaries(
      snapshot.accounts,
      snapshot.cuttingRecords,
      snapshot.journalLines
    );
  }, [snapshot]);

  const partySummaries = useMemo(() => {
    if (!snapshot || !snapshot.includesFinancials) return [];
    return computePartySummaries(
      snapshot.accounts,
      snapshot.transactions,
      snapshot.journalLines
    );
  }, [snapshot]);

  const recordTransaction = useCallback(
    (input: TransactionInput) => {
      const prev = snapshotRef.current;
      if (!prev) return;
      const updated = applyTransactionMutation(prev, input);
      snapshotRef.current = updated;
      setSnapshot(updated);

      const newTxn = updated.transactions[0];
      if (newTxn && isAuthorized && canViewFinancialData(authorization.role)) {
        const newJe = updated.journalEntries.find((je) => je.transactionId === newTxn.id) ?? null;
        const newLines = newJe
          ? updated.journalLines.filter((jl) => jl.journalEntryId === newJe.id)
          : [];
        const newBlock =
          newTxn.blockNumber &&
          (newTxn.type === "PURCHASE" ||
            (newTxn.type === "SALE" && newTxn.saleCategory === "RAW_BLOCK_SALE"))
            ? updated.rawBlocks.find((b) => b.blockNumber === newTxn.blockNumber) ?? null
            : null;
        const updatedSlabs =
          newTxn.type === "SALE" && newTxn.saleCategory !== "RAW_BLOCK_SALE"
            ? updated.finishedSlabs.filter((s) => {
                const prevSlab = prev.finishedSlabs.find((ps) => ps.slabId === s.slabId);
                return (
                  !prevSlab ||
                  prevSlab.soldSqft !== s.soldSqft ||
                  prevSlab.availableSqft !== s.availableSqft
                );
              })
            : [];
        const updatedSlab = updatedSlabs[0] ?? null;
        const createdAccounts = updated.accounts.filter(
          (acc) => !prev.accounts.some((existingAcc) => existingAcc.id === acc.id)
        );

        queueMutationAndAttemptFlush({
          operationType: "TRANSACTION_CREATE",
          targetCollection: "transactions",
          targetEntityId: newTxn.id,
          payload: {
            kind: "TRANSACTION_CREATE",
            txn: newTxn,
            journalEntry: newJe,
            journalLines: newLines,
            rawBlock: newBlock,
            updatedSlab,
            updatedSlabs,
            createdAccounts,
          },
        });
      }
    },
    [isAuthorized, authorization.role, queueMutationAndAttemptFlush]
  );

  const updateTransaction = useCallback(
    (txnId: string, updates: TransactionFieldUpdate) => {
      const prev = snapshotRef.current;
      if (!prev) return;
      const prevTxn = prev.transactions.find((t) => t.id === txnId);
      const updated = applyTransactionFieldUpdate(prev, txnId, updates);
      if (updated === prev) return;

      snapshotRef.current = updated;
      setSnapshot(updated);

      if (isAuthorized && canViewFinancialData(authorization.role)) {
        queueMutationAndAttemptFlush({
          operationType: "TRANSACTION_UPDATE",
          targetCollection: "transactions",
          targetEntityId: txnId,
          payload: {
            kind: "TRANSACTION_UPDATE",
            txnId,
            updates,
            expectedVersion: prevTxn?.version ?? 1,
          },
        });
      }
    },
    [isAuthorized, authorization.role, queueMutationAndAttemptFlush]
  );

  const reverseTransaction = useCallback(
    (txnId: string) => {
      const prev = snapshotRef.current;
      if (!prev) return;
      const updated = applyTransactionReversal(prev, txnId);
      if (updated === prev) return;

      snapshotRef.current = updated;
      setSnapshot(updated);

      if (isAuthorized && canViewFinancialData(authorization.role)) {
        const origTxn = updated.transactions.find((t) => t.id === txnId);
        const revTxn = updated.transactions.find((t) => t.reversalOfTxnId === txnId);
        if (origTxn && revTxn) {
          const revJe = updated.journalEntries.find((je) => je.transactionId === revTxn.id) ?? null;
          const revLines = revJe
            ? updated.journalLines.filter((jl) => jl.journalEntryId === revJe.id)
            : [];
          const updatedRawBlock =
            origTxn.blockNumber &&
            (origTxn.type === "PURCHASE" ||
              (origTxn.type === "SALE" && origTxn.saleCategory === "RAW_BLOCK_SALE"))
              ? updated.rawBlocks.find((b) => b.blockNumber === origTxn.blockNumber) ?? null
              : null;
          const updatedSlabs =
            origTxn.type === "SALE" && origTxn.saleCategory !== "RAW_BLOCK_SALE"
              ? updated.finishedSlabs.filter((s) => {
                  const prevSlab = prev.finishedSlabs.find((ps) => ps.slabId === s.slabId);
                  return (
                    !prevSlab ||
                    prevSlab.soldSqft !== s.soldSqft ||
                    prevSlab.availableSqft !== s.availableSqft
                  );
                })
              : [];
          const updatedSlab = updatedSlabs[0] ?? null;

          queueMutationAndAttemptFlush({
            operationType: "TRANSACTION_REVERSAL",
            targetCollection: "transactions",
            targetEntityId: origTxn.id,
            payload: {
              kind: "TRANSACTION_REVERSAL",
              originalTxn: origTxn,
              reversalTxn: revTxn,
              reversalJournalEntry: revJe,
              reversalJournalLines: revLines,
              updatedRawBlock,
              updatedSlab,
              updatedSlabs,
            },
          });
        }
      }
    },
    [isAuthorized, authorization.role, queueMutationAndAttemptFlush]
  );

  const completeCuttingRecord = useCallback(
    (recordId: string, producedSqft: number, wasteTons: number, totalCuttingCost: number) => {
      const prev = snapshotRef.current;
      if (!prev) return;
      const updated = applyCuttingRecordCompletion(
        prev,
        recordId,
        producedSqft,
        wasteTons,
        totalCuttingCost
      );
      if (updated === prev) return;

      snapshotRef.current = updated;
      setSnapshot(updated);

      if (isAuthorized && authorization.orgId) {
        const updatedRecord = updated.cuttingRecords.find((cr) => cr.id === recordId);
        const createdSlab = updated.finishedSlabs[0] ?? null;
        const updatedRawBlock = updatedRecord
          ? updated.rawBlocks.find((b) => b.blockNumber === updatedRecord.blockNumber) ?? null
          : null;
        if (updatedRecord) {
          queueMutationAndAttemptFlush({
            operationType: "CUTTING_COMPLETION",
            targetCollection: "cutting_records",
            targetEntityId: updatedRecord.id,
            payload: {
              kind: "CUTTING_COMPLETION",
              updatedRecord,
              createdSlab,
              updatedRawBlock,
            },
          });
        }
      }
    },
    [isAuthorized, authorization.orgId, queueMutationAndAttemptFlush]
  );

  const editRawBlockWeightAndFreight = useCallback(
    (blockNumber: string, newWeightTons: number, newFreightCost: number, reason: string) => {
      const prev = snapshotRef.current;
      if (!prev) return;
      const updated = applyEditRawBlockWeightAndFreight(
        prev,
        blockNumber,
        newWeightTons,
        newFreightCost,
        reason
      );
      if (updated === prev) return;

      snapshotRef.current = updated;
      setSnapshot(updated);

      if (isAuthorized && canViewFinancialData(authorization.role)) {
        const updatedBlock = updated.rawBlocks.find(
          (b) => b.blockNumber.trim().toUpperCase() === blockNumber.trim().toUpperCase()
        );
        const editTxn = updated.transactions[0];
        if (updatedBlock && editTxn && editTxn.id.startsWith("TXN-EDIT-")) {
          const editJe = updated.journalEntries.find((je) => je.transactionId === editTxn.id) ?? null;
          const editLines = editJe
            ? updated.journalLines.filter((jl) => jl.journalEntryId === editJe.id)
            : [];
          const normBlock = updatedBlock.blockNumber.trim().toUpperCase();
          const updatedCutting = updated.cuttingRecords.filter(
            (cr) => cr.blockNumber.trim().toUpperCase() === normBlock
          );
          const updatedSlabs = updated.finishedSlabs.filter(
            (sl) => sl.blockNumber.trim().toUpperCase() === normBlock
          );
          const createdAccounts = updated.accounts.filter(
            (acc) => !prev.accounts.some((existingAcc) => existingAcc.id === acc.id)
          );
          const auditLog = updated.auditLogs[0] ?? null;

          queueMutationAndAttemptFlush({
            operationType: "RAW_BLOCK_WEIGHT_FREIGHT_EDIT",
            targetCollection: "raw_blocks",
            targetEntityId: updatedBlock.blockNumber,
            payload: {
              kind: "RAW_BLOCK_WEIGHT_FREIGHT_EDIT",
              updatedBlock,
              editTxn,
              editJournalEntry: editJe,
              editJournalLines: editLines,
              updatedCuttingRecords: updatedCutting,
              updatedSlabs,
              createdAccounts,
              auditLog,
            },
          });
        }
      }
    },
    [isAuthorized, authorization.role, queueMutationAndAttemptFlush]
  );

  const dispatchBlockForCutting = useCallback(
    (input: DispatchCuttingInput) => {
      const prev = snapshotRef.current;
      if (!prev) return;
      const res = applyDispatchBlockForCutting(prev, input);
      if (!res) return;

      snapshotRef.current = res.snapshot;
      setSnapshot(res.snapshot);

      if (isAuthorized && canViewFinancialData(authorization.role)) {
        queueMutationAndAttemptFlush({
          operationType: "DISPATCH_CUTTING",
          targetCollection: "cutting_records",
          targetEntityId: res.cuttingRecord.id,
          payload: {
            kind: "DISPATCH_CUTTING",
            cuttingRecord: res.cuttingRecord,
            updatedRawBlock: res.updatedRawBlock,
            txn: res.txn,
            journalEntry: res.journalEntry,
            journalLines: res.journalLines,
            createdAccounts: res.createdAccounts,
            auditLog: res.auditLog,
          },
        });
      }
    },
    [isAuthorized, authorization.role, queueMutationAndAttemptFlush]
  );

  const completeCuttingMultiLot = useCallback(
    (input: MultiLotProductionInput) => {
      const prev = snapshotRef.current;
      if (!prev) return;
      const res = applyMultiLotCuttingCompletion(prev, input);
      if (!res) return;

      snapshotRef.current = res.snapshot;
      setSnapshot(res.snapshot);

      if (isAuthorized && authorization.orgId) {
        queueMutationAndAttemptFlush({
          operationType: "MULTI_CUTTING_COMPLETION",
          targetCollection: "cutting_records",
          targetEntityId: res.updatedRecord.id,
          payload: {
            kind: "MULTI_CUTTING_COMPLETION",
            updatedRecord: res.updatedRecord,
            isNewRecord: res.isNewRecord,
            updatedRawBlock: res.updatedRawBlock,
            createdSlabs: res.createdSlabs,
            updatedExistingSlabs: res.updatedExistingSlabs,
            journalEntry: res.journalEntry,
            journalLines: res.journalLines,
            auditLog: res.auditLog,
          },
        });
      }
    },
    [isAuthorized, authorization.orgId, queueMutationAndAttemptFlush]
  );

  const adjustSlabInventory = useCallback(
    (slabId: string, newAvailableSqft: number, reason: string) => {
      const prev = snapshotRef.current;
      if (!prev) return;
      const res = applyAdjustSlabInventory(prev, slabId, newAvailableSqft, reason);
      if (!res) return;

      snapshotRef.current = res.snapshot;
      setSnapshot(res.snapshot);

      if (isAuthorized && authorization.orgId) {
        queueMutationAndAttemptFlush({
          operationType: "SLAB_ADJUSTMENT",
          targetCollection: "finished_slabs",
          targetEntityId: res.updatedSlab.slabId,
          payload: {
            kind: "SLAB_ADJUSTMENT",
            updatedSlab: res.updatedSlab,
            txn: res.txn,
            journalEntry: res.journalEntry,
            journalLines: res.journalLines,
            createdAccounts: res.createdAccounts,
            auditLog: res.auditLog,
          },
        });
      }
    },
    [isAuthorized, authorization.orgId, queueMutationAndAttemptFlush]
  );

  const upsertStoneColor = useCallback(
    (name: string, hexCode: string, description = "") => {
      const prev = snapshotRef.current;
      if (!prev || !name.trim()) return;
      const res = applyUpsertStoneColor(prev, name, hexCode, description);

      snapshotRef.current = res.snapshot;
      setSnapshot(res.snapshot);

      if (isAuthorized && canViewFinancialData(authorization.role)) {
        queueMutationAndAttemptFlush({
          operationType: "STONE_COLOR_UPSERT",
          targetCollection: "stone_colors",
          targetEntityId: res.stoneColor.id,
          payload: {
            kind: "STONE_COLOR_UPSERT",
            stoneColor: res.stoneColor,
          },
        });
      }
    },
    [isAuthorized, authorization.role, queueMutationAndAttemptFlush]
  );

  const upsertSlabWidth = useCallback(
    (widthInches: number, isActive = true) => {
      const prev = snapshotRef.current;
      if (!prev || !Number.isFinite(widthInches) || widthInches <= 0) return;
      const res = applyUpsertSlabWidth(prev, widthInches, isActive);

      snapshotRef.current = res.snapshot;
      setSnapshot(res.snapshot);

      if (isAuthorized && canViewFinancialData(authorization.role)) {
        queueMutationAndAttemptFlush({
          operationType: "SLAB_WIDTH_UPSERT",
          targetCollection: "slab_widths",
          targetEntityId: res.slabWidth.id,
          payload: {
            kind: "SLAB_WIDTH_UPSERT",
            slabWidth: res.slabWidth,
          },
        });
      }
    },
    [isAuthorized, authorization.role, queueMutationAndAttemptFlush]
  );

  const value = useMemo<ErpDataContextValue>(
    () => ({
      loadStatus,
      snapshot,
      error,
      lastRefreshedAt: snapshot?.loadedAt ?? null,
      isRefreshing,
      syncStatus,
      pendingSyncCount,
      conflictCount,
      lastSyncedAt,
      syncError,
      isSyncing,
      slabProductionMode: modePrefs.slabProductionMode,
      slabSaleMode: modePrefs.slabSaleMode,
      setSlabProductionMode,
      setSlabSaleMode,
      refreshSnapshot: loadSnapshot,
      retryPendingSync,
      recordTransaction,
      updateTransaction,
      reverseTransaction,
      completeCuttingRecord,
      dispatchBlockForCutting,
      completeCuttingMultiLot,
      adjustSlabInventory,
      upsertStoneColor,
      upsertSlabWidth,
      editRawBlockWeightAndFreight,
      dashboardSummary,
      trialBalance,
      profitAndLoss,
      balanceSheet,
      stoneBreakdown,
      monthlyTrends,
      cutterSummaries,
      partySummaries,
    }),
    [
      loadStatus,
      snapshot,
      error,
      isRefreshing,
      syncStatus,
      pendingSyncCount,
      conflictCount,
      lastSyncedAt,
      syncError,
      isSyncing,
      modePrefs,
      setSlabProductionMode,
      setSlabSaleMode,
      loadSnapshot,
      retryPendingSync,
      recordTransaction,
      updateTransaction,
      reverseTransaction,
      completeCuttingRecord,
      dispatchBlockForCutting,
      completeCuttingMultiLot,
      adjustSlabInventory,
      upsertStoneColor,
      upsertSlabWidth,
      editRawBlockWeightAndFreight,
      dashboardSummary,
      trialBalance,
      profitAndLoss,
      balanceSheet,
      stoneBreakdown,
      monthlyTrends,
      cutterSummaries,
      partySummaries,
    ]
  );

  return <ErpDataContext.Provider value={value}>{children}</ErpDataContext.Provider>;
}

export function useErpData(): ErpDataContextValue {
  const ctx = useContext(ErpDataContext);
  if (!ctx) {
    throw new Error("useErpData must be used inside ErpDataProvider");
  }
  return ctx;
}
