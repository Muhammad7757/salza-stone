export type ErpRouteId =
  | "dashboard"
  | "transactions"
  | "inventory"
  | "raw_blocks"
  | "finished_slabs"
  | "cutting_production"
  | "accounts_ledgers"
  | "customers_suppliers"
  | "reports"
  | "settings"
  | "auth";

export type ErpNavGroup =
  | "CORE OPERATIONS"
  | "INVENTORY & PRODUCTION"
  | "FINANCE & PARTIES"
  | "SYSTEM & ACCESS";

export type ErpThemeMode = "dark" | "light";

export type AuthenticationStatus =
  | "initializing"
  | "unauthenticated"
  | "authenticated"
  | "configuration_missing"
  | "error";

export type AuthorizationStatus =
  | "not_checked"
  | "pending_membership"
  | "claims_verified"
  | "membership_verified"
  | "denied";

export type VerifiedUserRole = "ADMIN" | "MANAGER" | "STAFF";

export interface AuthenticatedIdentity {
  readonly uid: string;
  readonly email: string | null;
  readonly displayName: string | null;
  readonly photoUrl: string | null;
  readonly providerIds: readonly string[];
  readonly emailVerified: boolean;
}

export interface OrganizationAuthorization {
  readonly status: AuthorizationStatus;
  readonly orgId: string | null;
  readonly role: VerifiedUserRole | null;
  readonly reason: string;
  readonly isRootOwner?: boolean;
}

export interface FirebaseProjectMetadata {
  readonly projectId: string;
  readonly projectNumber: string;
  readonly webAppName: string;
  readonly appId: string;
  readonly firestoreDatabaseId: string;
  readonly googleWebClientId: string;
  readonly authDomain: string;
  readonly storageBucket: string;
  readonly sparkPlanOnly: boolean;
  readonly liveSyncEnabled: boolean;
}

export interface ErpModuleDescriptor {
  readonly id: ErpRouteId;
  readonly label: string;
  readonly shortLabel: string;
  readonly group: ErpNavGroup;
  readonly androidSource: string;
  readonly description: string;
  readonly firestoreCollections: readonly string[];
  readonly plannedCapabilities: readonly string[];
  readonly tableColumns: readonly string[];
  readonly disabledActions: readonly string[];
}

// ============================================================================
// Phase 3C-6: Read-Only Room v5 -> Cloud Firestore Entity Models
// ============================================================================

export type AccountCategory =
  | "ASSET"
  | "LIABILITY"
  | "EQUITY"
  | "REVENUE"
  | "COGS"
  | "EXPENSE";

export interface ErpAccount {
  readonly id: string;
  readonly code: string;
  readonly name: string;
  readonly category: string;
  readonly subCategory: string;
  readonly partyType: string | null;
  readonly isSystem: boolean;
  readonly isActive: boolean;
  readonly openingBalance: number;
  readonly version: number;
  readonly idempotencyKey: string;
}

export interface ErpTransaction {
  readonly id: string;
  readonly date: number;
  readonly dateString: string;
  readonly type: string;
  readonly partyName: string | null;
  readonly description: string;
  readonly amount: number;
  readonly paymentMethod: string;
  readonly cashAccountId: string | null;
  readonly targetCashAccountId: string | null;
  readonly stoneColor: string | null;
  readonly blockNumber: string | null;
  readonly slabId: string | null;
  readonly vehicleNumber: string | null;
  readonly weightTons: number | null;
  readonly ratePerTon: number | null;
  readonly squareFeet: number | null;
  readonly ratePerSqft: number | null;
  readonly freightAmount: number | null;
  readonly paidAmount: number | null;
  readonly notes: string | null;
  readonly createdAt: number;
  readonly isReversed: boolean;
  readonly reversalOfTxnId: string | null;
  readonly invoiceNumber: string | null;
  readonly saleCategory: string | null;
  readonly parentInvoiceId: string | null;
  readonly paymentStatus: string | null;
  readonly purchaseStatus: string;
  readonly version: number;
  readonly idempotencyKey: string;
}

export interface ErpJournalEntry {
  readonly id: string;
  readonly transactionId: string;
  readonly date: number;
  readonly reference: string;
  readonly description: string;
  readonly version: number;
  readonly idempotencyKey: string;
}

export interface ErpJournalLine {
  readonly id: string;
  readonly journalEntryId: string;
  readonly accountId: string;
  readonly accountName: string;
  readonly debit: number;
  readonly credit: number;
  readonly description: string;
  readonly lineIndex: number;
}

export interface ErpRawBlock {
  readonly blockNumber: string;
  readonly purchaseDate: number;
  readonly purchaseDateString: string;
  readonly stoneColor: string;
  readonly vehicleNumber: string;
  readonly weightTons: number;
  readonly cuttingStatus: string;
  readonly notes: string;
  readonly cuttingCompany: string | null;
  readonly saleDateString: string | null;
  readonly producedSqft: number;
  readonly purchaseStatus: string;
  readonly auditHistoryJson: string;
  // Financial fields (undefined / stripped for STAFF role)
  readonly supplierName: string | null;
  readonly ratePerTon: number | null;
  readonly purchaseCost: number | null;
  readonly freightCost: number | null;
  readonly totalLandedCost: number | null;
  readonly cuttingCost: number | null;
  readonly additionalCuttingCharges: number | null;
  readonly totalProductionCost: number | null;
  readonly saleAmount: number | null;
  readonly buyerName: string | null;
  readonly costPerSqft: number | null;
  readonly provisionalRate: number | null;
}

export interface ErpFinishedSlab {
  readonly slabId: string;
  readonly blockNumber: string;
  readonly stoneColor: string;
  readonly dateProduced: number;
  readonly totalSqft: number;
  readonly soldSqft: number;
  readonly availableSqft: number;
  readonly status: string;
  readonly lengthInches: number;
  readonly widthInches: number;
  readonly quantityPieces: number;
  readonly notes: string;
  // Financial fields (undefined / stripped for STAFF role)
  readonly costPerSqft: number | null;
  readonly sellingRatePerSqft: number | null;
  readonly totalValuation: number | null;
}

export interface ErpCuttingRecord {
  readonly id: string;
  readonly blockNumber: string;
  readonly cuttingDate: number;
  readonly cuttingDateString: string;
  readonly cutterName: string;
  readonly producedSqft: number;
  readonly wasteTons: number;
  readonly status: string;
  readonly notes: string;
  readonly dispatchWeightTons: number;
  readonly completionDateString: string | null;
  readonly wastageSqft: number;
  // Financial fields (undefined / stripped for STAFF role)
  readonly cutterCharges: number | null;
  readonly cuttingRatePerTon: number | null;
  readonly bladeCharges: number | null;
  readonly laborCharges: number | null;
  readonly loadingUnloadingCharges: number | null;
  readonly transportCharges: number | null;
  readonly totalCuttingCost: number | null;
  readonly paidAmount: number | null;
}

export interface ErpStoneColor {
  readonly id: string;
  readonly name: string;
  readonly description: string;
  readonly isActive: boolean;
  readonly hexCode: string;
}

export interface ErpSlabWidth {
  readonly id: string;
  readonly widthInches: number;
  readonly isCustom: boolean;
  readonly isActive: boolean;
}

export interface ErpAuditLog {
  readonly id: string;
  readonly timestamp: number;
  readonly action: string;
  readonly details: string;
  readonly authorUid?: string;
  readonly authorEmail?: string;
}

// ============================================================================
// Accounting & Report Computed Models (Mirroring SalzaRepository.kt)
// ============================================================================

export interface DashboardSummary {
  readonly totalSales: number;
  readonly totalPurchases: number;
  readonly totalExpenses: number;
  readonly grossProfit: number;
  readonly netProfit: number;
  readonly cashInHand: number;
  readonly muhammadCash: number;
  readonly salmanCash: number;
  readonly totalReceivables: number;
  readonly totalPayables: number;
  readonly rawBlockStockValue: number;
  readonly rawBlockCount: number;
  readonly rawBlockWeightTons: number;
  readonly rawBlocksInCuttingCount: number;
  readonly rawBlocksInCuttingWeight: number;
  readonly finishedSlabStockValue: number;
  readonly availableSlabsSqft: number;
  readonly cuttingChargesTotal: number;
  readonly rawBlockTradingProfit: number;
  readonly finishedSlabTradingProfit: number;
  readonly pendingRateBlocksCount: number;
  readonly pendingRateFreightTotal: number;
  readonly hasProvisionalValuation: boolean;
  readonly hasProvisionalProfitLoss: boolean;
  readonly activeTransactionCount: number;
}

export interface LedgerStatementItem {
  readonly date: string;
  readonly reference: string;
  readonly description: string;
  readonly debit: number;
  readonly credit: number;
  readonly balance: number;
}

export interface LedgerReport {
  readonly accountId: string;
  readonly accountName: string;
  readonly accountCategory: string;
  readonly openingBalance: number;
  readonly items: readonly LedgerStatementItem[];
  readonly totalDebit: number;
  readonly totalCredit: number;
  readonly closingBalance: number;
}

export interface TrialBalanceRow {
  readonly code: string;
  readonly accountName: string;
  readonly category: string;
  readonly debit: number;
  readonly credit: number;
}

export interface CategoryExpenseItem {
  readonly categoryName: string;
  readonly amount: number;
}

export interface ProfitAndLossReport {
  readonly salesRevenue: number;
  readonly rawBlockSalesRevenue: number;
  readonly finishedSlabSalesRevenue: number;
  readonly otherIncome: number;
  readonly totalRevenue: number;
  readonly costOfGoodsSold: number;
  readonly rawBlockTradingCOGS: number;
  readonly finishedSlabCOGS: number;
  readonly cuttingCosts: number;
  readonly rawBlockTradingProfit: number;
  readonly finishedSlabTradingProfit: number;
  readonly grossProfit: number;
  readonly operatingExpenses: readonly CategoryExpenseItem[];
  readonly totalOperatingExpenses: number;
  readonly netProfit: number;
  readonly pendingRateBlocksCount: number;
  readonly pendingRateBlockNumbers: readonly string[];
  readonly hasProvisionalCosts: boolean;
}

export interface NamedAmountItem {
  readonly name: string;
  readonly amount: number;
}

export interface BalanceSheetReport {
  readonly currentAssets: readonly NamedAmountItem[];
  readonly totalCurrentAssets: number;
  readonly fixedAssets: readonly NamedAmountItem[];
  readonly totalAssets: number;
  readonly currentLiabilities: readonly NamedAmountItem[];
  readonly totalLiabilities: number;
  readonly equityItems: readonly NamedAmountItem[];
  readonly retainedEarnings: number;
  readonly totalEquity: number;
  readonly totalLiabilitiesAndEquity: number;
  readonly pendingRateBlocksCount: number;
  readonly pendingRateFreightTotal: number;
  readonly pendingRateBlockNumbers: readonly string[];
  readonly hasProvisionalValuation: boolean;
}

export interface MonthlyTrendItem {
  readonly monthName: string;
  readonly sales: number;
  readonly purchases: number;
  readonly expenses: number;
  readonly netProfit: number;
}

export interface StoneColorBreakdown {
  readonly color: string;
  readonly rawTons: number;
  readonly rawValue: number;
  readonly slabSqft: number;
  readonly slabValue: number;
}

export interface CuttingCompanySummary {
  readonly cutterName: string;
  readonly accountId: string;
  readonly defaultRatePerTon: number;
  readonly totalBlocksDispatched: number;
  readonly totalTonsDispatched: number;
  readonly totalCuttingCharges: number;
  readonly totalPaid: number;
  readonly outstandingBalance: number;
  readonly activeBlocks: readonly string[];
}

export interface PartySummary {
  readonly accountId: string;
  readonly partyName: string;
  readonly accountName: string;
  readonly accountCode: string;
  readonly partyType: "CUSTOMER" | "SUPPLIER" | "CUTTING_COMPANY" | "FREIGHT_VENDOR";
  readonly openingBalance: number;
  readonly totalDebit: number;
  readonly totalCredit: number;
  readonly netBalance: number;
  readonly transactionCount: number;
}

export interface ErpReadSnapshot {
  readonly orgId: string;
  readonly databaseId: string;
  readonly loadedAt: number;
  readonly includesFinancials: boolean;
  readonly accounts: readonly ErpAccount[];
  readonly transactions: readonly ErpTransaction[];
  readonly journalEntries: readonly ErpJournalEntry[];
  readonly journalLines: readonly ErpJournalLine[];
  readonly rawBlocks: readonly ErpRawBlock[];
  readonly finishedSlabs: readonly ErpFinishedSlab[];
  readonly cuttingRecords: readonly ErpCuttingRecord[];
  readonly stoneColors: readonly ErpStoneColor[];
  readonly slabWidths: readonly ErpSlabWidth[];
  readonly auditLogs: readonly ErpAuditLog[];
}

export type ErpDataLoadStatus =
  | "idle"
  | "loading"
  | "ready"
  | "empty"
  | "unauthorized"
  | "permission_denied"
  | "error";

export interface ErpDataError {
  readonly code: string;
  readonly kind: "permission_denied" | "unauthorized_role" | "not_configured" | "network" | "unknown";
  readonly message: string;
}

export type WebSyncStatus =
  | "idle"
  | "listening"
  | "syncing"
  | "offline_queued"
  | "conflict"
  | "guarded"
  | "error";

export type WebSyncOutcome = "synced" | "skipped_duplicate" | "conflict" | "guarded";

export type WebSyncQueueOperationType =
  | "TRANSACTION_CREATE"
  | "TRANSACTION_UPDATE"
  | "TRANSACTION_REVERSAL"
  | "CUTTING_COMPLETION"
  | "RAW_BLOCK_WEIGHT_FREIGHT_EDIT"
  | "DISPATCH_CUTTING"
  | "MULTI_CUTTING_COMPLETION"
  | "BLOCK_RATE_FINALIZE"
  | "BLOCK_RATE_REVISION"
  | "SLAB_ADJUSTMENT"
  | "STONE_COLOR_UPSERT"
  | "STONE_COLOR_DELETE"
  | "SLAB_WIDTH_UPSERT"
  | "SLAB_WIDTH_DELETE"
  | "ACCOUNT_UPSERT";

export interface WebQueuedMutation {
  readonly id: string;
  readonly orgId: string;
  readonly uid: string;
  readonly operationType: WebSyncQueueOperationType;
  readonly targetCollection: string;
  readonly targetEntityId: string;
  readonly payloadJson: string;
  readonly status: "PENDING" | "FAILED" | "CONFLICT";
  readonly retryCount: number;
  readonly createdAt: number;
  readonly lastError?: string;
}

export interface SlabSaleAllocationInput {
  readonly slabId: string;
  readonly sqft: number;
  readonly pieces?: number | undefined;
  readonly ratePerSqft?: number | undefined;
}

export interface ProducedSlabEntryInput {
  readonly slabId?: string | undefined;
  readonly lengthInches: number;
  readonly widthInches: number;
  readonly quantityPieces: number;
  readonly estimatedSellingRate?: number | undefined;
  readonly notes?: string | undefined;
}

export interface BulkSlabItemInput {
  readonly widthInches: number;
  readonly lengthInches: number;
  readonly estimatedSellingRate?: number | undefined;
  readonly notes?: string | undefined;
}

export interface ReversalActionResult {
  readonly success: boolean;
  readonly message: string;
  readonly blockingIds: readonly string[];
  readonly snapshot: ErpReadSnapshot;
}

export interface IntegrityReport {
  readonly checkedAt: number;
  readonly totalTransactions: number;
  readonly activeTransactions: number;
  readonly totalJournalEntries: number;
  readonly balancedEntries: number;
  readonly unbalancedEntries: readonly string[];
  readonly orphanedRawBlocks: readonly string[];
  readonly mismatchedSlabStocks: readonly string[];
  readonly totalAssets: number;
  readonly totalLiabilitiesAndEquity: number;
  readonly isAccountingBalanced: boolean;
  readonly trialBalanceDelta: number;
  readonly pendingRateBlocksCount: number;
  readonly summaryText: string;
}

export interface ErpAssistantMessage {
  readonly id: string;
  readonly sender: "user" | "assistant";
  readonly text: string;
  readonly timestamp: number;
}



