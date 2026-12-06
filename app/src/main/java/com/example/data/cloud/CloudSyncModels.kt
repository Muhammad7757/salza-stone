package com.example.data.cloud

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

/**
 * Salza Stone ERP – Secure Organization-Based Cloud Firestore Data Models & Mapping Specification
 *
 * Complete 13-Collection Room SQLite -> Cloud Firestore Path Hierarchy:
 * 1.  accounts                 -> /organizations/{orgId}/accounts/{accountId}
 * 2.  transactions             -> /organizations/{orgId}/transactions/{txnId}
 * 3.  journal_entries          -> /organizations/{orgId}/journal_entries/{entryId}
 * 4.  journal_lines            -> /organizations/{orgId}/journal_lines/{lineId}
 * 5.  raw_blocks               -> /organizations/{orgId}/raw_blocks/{blockDocId}
 * 6.  raw_block_financials     -> /organizations/{orgId}/raw_block_financials/{blockDocId} (ADMIN/MANAGER only)
 * 7.  finished_slabs           -> /organizations/{orgId}/finished_slabs/{slabDocId}
 * 8.  finished_slab_financials -> /organizations/{orgId}/finished_slab_financials/{slabDocId} (ADMIN/MANAGER only)
 * 9.  cutting_records          -> /organizations/{orgId}/cutting_records/{recordId}
 * 10. cutting_record_financials-> /organizations/{orgId}/cutting_record_financials/{recordId} (ADMIN/MANAGER only)
 * 11. stone_colors             -> /organizations/{orgId}/stone_colors/{colorDocId}
 * 12. slab_widths              -> /organizations/{orgId}/slab_widths/{widthDocId}
 * 13. audit_logs               -> /organizations/{orgId}/audit_logs/{logDocId}
 *
 * Conflict Prevention & Atomic Accounting Invariants:
 * 1. Deterministic transaction IDs and SHA-256 idempotency keys prevent duplicate insertions across retries.
 * 2. Document `version` + `@ServerTimestamp` support optimistic conflict detection.
 * 3. Room SQLite remains the sole active source of truth during Phases 1–4.
 */
object FirestoreCollections {
    const val ORGANIZATIONS = "organizations"
    const val ACCOUNTS = "accounts"
    const val TRANSACTIONS = "transactions"
    const val JOURNAL_ENTRIES = "journal_entries"
    const val JOURNAL_LINES = "journal_lines"
    const val RAW_BLOCKS = "raw_blocks"
    const val RAW_BLOCK_FINANCIALS = "raw_block_financials"
    const val FINISHED_SLABS = "finished_slabs"
    const val FINISHED_SLAB_FINANCIALS = "finished_slab_financials"
    const val CUTTING_RECORDS = "cutting_records"
    const val CUTTING_RECORD_FINANCIALS = "cutting_record_financials"
    const val STONE_COLORS = "stone_colors"
    const val SLAB_WIDTHS = "slab_widths"
    const val AUDIT_LOGS = "audit_logs"

    val ALL_COLLECTIONS = listOf(
        ACCOUNTS,
        STONE_COLORS,
        SLAB_WIDTHS,
        RAW_BLOCKS,
        RAW_BLOCK_FINANCIALS,
        FINISHED_SLABS,
        FINISHED_SLAB_FINANCIALS,
        CUTTING_RECORDS,
        CUTTING_RECORD_FINANCIALS,
        TRANSACTIONS,
        JOURNAL_ENTRIES,
        JOURNAL_LINES,
        AUDIT_LOGS
    )

    val IMMUTABLE_COLLECTIONS = setOf(
        JOURNAL_ENTRIES,
        JOURNAL_LINES,
        AUDIT_LOGS
    )
}

data class TableToFirestoreMapping(
    val sqliteTable: String,
    val firestoreCollection: String,
    val fullPathTemplate: String,
    val primaryKeyColumn: String,
    val foreignKeyLinks: List<String>,
    val syncOrderTier: Int
)

object SalzaCloudSchemaMapping {
    fun getAllMappings(orgId: String = "salza_hq"): List<TableToFirestoreMapping> = listOf(
        TableToFirestoreMapping(
            sqliteTable = "accounts",
            firestoreCollection = FirestoreCollections.ACCOUNTS,
            fullPathTemplate = "organizations/$orgId/${FirestoreCollections.ACCOUNTS}/{id}",
            primaryKeyColumn = "id",
            foreignKeyLinks = emptyList(),
            syncOrderTier = 1
        ),
        TableToFirestoreMapping(
            sqliteTable = "stone_colors",
            firestoreCollection = FirestoreCollections.STONE_COLORS,
            fullPathTemplate = "organizations/$orgId/${FirestoreCollections.STONE_COLORS}/{colorDocId}",
            primaryKeyColumn = "name",
            foreignKeyLinks = emptyList(),
            syncOrderTier = 1
        ),
        TableToFirestoreMapping(
            sqliteTable = "slab_widths",
            firestoreCollection = FirestoreCollections.SLAB_WIDTHS,
            fullPathTemplate = "organizations/$orgId/${FirestoreCollections.SLAB_WIDTHS}/{widthDocId}",
            primaryKeyColumn = "widthInches",
            foreignKeyLinks = emptyList(),
            syncOrderTier = 1
        ),
        TableToFirestoreMapping(
            sqliteTable = "raw_blocks",
            firestoreCollection = FirestoreCollections.RAW_BLOCKS,
            fullPathTemplate = "organizations/$orgId/${FirestoreCollections.RAW_BLOCKS}/{blockDocId}",
            primaryKeyColumn = "blockNumber",
            foreignKeyLinks = listOf("stoneColor -> stone_colors.name"),
            syncOrderTier = 2
        ),
        TableToFirestoreMapping(
            sqliteTable = "raw_blocks",
            firestoreCollection = FirestoreCollections.RAW_BLOCK_FINANCIALS,
            fullPathTemplate = "organizations/$orgId/${FirestoreCollections.RAW_BLOCK_FINANCIALS}/{blockDocId}",
            primaryKeyColumn = "blockNumber",
            foreignKeyLinks = listOf("blockNumber -> raw_blocks.blockNumber", "supplierName -> accounts.name"),
            syncOrderTier = 2
        ),
        TableToFirestoreMapping(
            sqliteTable = "finished_slabs",
            firestoreCollection = FirestoreCollections.FINISHED_SLABS,
            fullPathTemplate = "organizations/$orgId/${FirestoreCollections.FINISHED_SLABS}/{slabDocId}",
            primaryKeyColumn = "slabId",
            foreignKeyLinks = listOf("blockNumber -> raw_blocks.blockNumber", "stoneColor -> stone_colors.name"),
            syncOrderTier = 2
        ),
        TableToFirestoreMapping(
            sqliteTable = "finished_slabs",
            firestoreCollection = FirestoreCollections.FINISHED_SLAB_FINANCIALS,
            fullPathTemplate = "organizations/$orgId/${FirestoreCollections.FINISHED_SLAB_FINANCIALS}/{slabDocId}",
            primaryKeyColumn = "slabId",
            foreignKeyLinks = listOf("slabId -> finished_slabs.slabId", "blockNumber -> raw_blocks.blockNumber"),
            syncOrderTier = 2
        ),
        TableToFirestoreMapping(
            sqliteTable = "cutting_records",
            firestoreCollection = FirestoreCollections.CUTTING_RECORDS,
            fullPathTemplate = "organizations/$orgId/${FirestoreCollections.CUTTING_RECORDS}/{id}",
            primaryKeyColumn = "id",
            foreignKeyLinks = listOf("blockNumber -> raw_blocks.blockNumber"),
            syncOrderTier = 2
        ),
        TableToFirestoreMapping(
            sqliteTable = "cutting_records",
            firestoreCollection = FirestoreCollections.CUTTING_RECORD_FINANCIALS,
            fullPathTemplate = "organizations/$orgId/${FirestoreCollections.CUTTING_RECORD_FINANCIALS}/{id}",
            primaryKeyColumn = "id",
            foreignKeyLinks = listOf("recordId -> cutting_records.id", "blockNumber -> raw_blocks.blockNumber"),
            syncOrderTier = 2
        ),
        TableToFirestoreMapping(
            sqliteTable = "transactions",
            firestoreCollection = FirestoreCollections.TRANSACTIONS,
            fullPathTemplate = "organizations/$orgId/${FirestoreCollections.TRANSACTIONS}/{id}",
            primaryKeyColumn = "id",
            foreignKeyLinks = listOf(
                "cashAccountId -> accounts.id",
                "targetCashAccountId -> accounts.id",
                "blockNumber -> raw_blocks.blockNumber",
                "slabId -> finished_slabs.slabId",
                "parentInvoiceId -> transactions.id",
                "reversalOfTxnId -> transactions.id"
            ),
            syncOrderTier = 3
        ),
        TableToFirestoreMapping(
            sqliteTable = "journal_entries",
            firestoreCollection = FirestoreCollections.JOURNAL_ENTRIES,
            fullPathTemplate = "organizations/$orgId/${FirestoreCollections.JOURNAL_ENTRIES}/{id}",
            primaryKeyColumn = "id",
            foreignKeyLinks = listOf("transactionId -> transactions.id"),
            syncOrderTier = 3
        ),
        TableToFirestoreMapping(
            sqliteTable = "journal_lines",
            firestoreCollection = FirestoreCollections.JOURNAL_LINES,
            fullPathTemplate = "organizations/$orgId/${FirestoreCollections.JOURNAL_LINES}/{lineDocId}",
            primaryKeyColumn = "id (deterministic key in backup)",
            foreignKeyLinks = listOf("journalEntryId -> journal_entries.id", "accountId -> accounts.id"),
            syncOrderTier = 3
        ),
        TableToFirestoreMapping(
            sqliteTable = "audit_logs",
            firestoreCollection = FirestoreCollections.AUDIT_LOGS,
            fullPathTemplate = "organizations/$orgId/${FirestoreCollections.AUDIT_LOGS}/{logDocId}",
            primaryKeyColumn = "id (deterministic key in backup)",
            foreignKeyLinks = emptyList(),
            syncOrderTier = 4
        )
    )
}

@Keep
@IgnoreExtraProperties
data class CloudOrganizationEntity(
    @DocumentId val orgId: String = "salza_hq",
    val orgName: String = "Salza Stone Enterprise HQ",
    val currency: String = "PKR",
    val version: Long = 1L,
    val idempotencyKey: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudAccountDocument(
    @DocumentId val id: String = "",
    val code: String = "",
    val name: String = "",
    val category: String = "",
    val subCategory: String = "",
    val partyType: String? = null,
    val isSystem: Boolean = false,
    val isActive: Boolean = true,
    val openingBalance: Double = 0.0,
    val version: Long = 1L,
    val idempotencyKey: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudTransactionDocument(
    @DocumentId val id: String = "",
    val date: Long = 0L,
    val dateString: String = "",
    val type: String = "",
    val partyName: String? = null,
    val description: String = "",
    val amount: Double = 0.0,
    val paymentMethod: String = "Cash",
    val cashAccountId: String? = null,
    val targetCashAccountId: String? = null,
    val stoneColor: String? = null,
    val blockNumber: String? = null,
    val slabId: String? = null,
    val vehicleNumber: String? = null,
    val weightTons: Double? = null,
    val ratePerTon: Double? = null,
    val squareFeet: Double? = null,
    val ratePerSqft: Double? = null,
    val freightAmount: Double? = null,
    val paidAmount: Double? = null,
    val notes: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val isReversed: Boolean = false,
    val reversalOfTxnId: String? = null,
    val invoiceNumber: String? = null,
    val saleCategory: String? = null,
    val parentInvoiceId: String? = null,
    val paymentStatus: String? = null,
    val purchaseStatus: String = "FINALIZED",
    val version: Long = 1L,
    val idempotencyKey: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudJournalEntryDocument(
    @DocumentId val id: String = "",
    val transactionId: String = "",
    val date: Long = 0L,
    val reference: String = "",
    val description: String = "",
    val version: Long = 1L,
    val idempotencyKey: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudJournalLineDocument(
    @DocumentId val id: String = "",
    val journalEntryId: String = "",
    val accountId: String = "",
    val accountName: String = "",
    val debit: Double = 0.0,
    val credit: Double = 0.0,
    val description: String = "",
    val lineIndex: Int = 0,
    val version: Long = 1L,
    val idempotencyKey: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudRawBlockDocument(
    @DocumentId val docId: String = "",
    val blockNumber: String = "",
    val purchaseDate: Long = 0L,
    val purchaseDateString: String = "",
    val stoneColor: String = "",
    val vehicleNumber: String = "",
    val weightTons: Double = 0.0,
    val cuttingStatus: String = "RAW",
    val notes: String = "",
    val cuttingCompany: String? = null,
    val saleDateString: String? = null,
    val producedSqft: Double = 0.0,
    val purchaseStatus: String = "FINALIZED",
    val auditHistoryJson: String = "[]",
    val version: Long = 1L,
    val idempotencyKey: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudRawBlockFinancialDocument(
    @DocumentId val docId: String = "",
    val blockNumber: String = "",
    val supplierName: String = "",
    val ratePerTon: Double = 0.0,
    val purchaseCost: Double = 0.0,
    val freightCost: Double = 0.0,
    val totalLandedCost: Double = 0.0,
    val cuttingCost: Double = 0.0,
    val additionalCuttingCharges: Double = 0.0,
    val totalProductionCost: Double = 0.0,
    val costPerSqft: Double = 0.0,
    val saleAmount: Double? = null,
    val buyerName: String? = null,
    val provisionalRate: Double = 0.0,
    val version: Long = 1L,
    val idempotencyKey: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudFinishedSlabDocument(
    @DocumentId val docId: String = "",
    val slabId: String = "",
    val blockNumber: String = "",
    val stoneColor: String = "",
    val dateProduced: Long = 0L,
    val totalSqft: Double = 0.0,
    val soldSqft: Double = 0.0,
    val availableSqft: Double = 0.0,
    val status: String = "IN_STOCK",
    val lengthInches: Double = 0.0,
    val widthInches: Double = 0.0,
    val quantityPieces: Int = 1,
    val notes: String = "",
    val version: Long = 1L,
    val idempotencyKey: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudFinishedSlabFinancialDocument(
    @DocumentId val docId: String = "",
    val slabId: String = "",
    val blockNumber: String = "",
    val costPerSqft: Double = 0.0,
    val sellingRatePerSqft: Double = 0.0,
    val totalValuation: Double = 0.0,
    val version: Long = 1L,
    val idempotencyKey: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudCuttingRecordDocument(
    @DocumentId val id: String = "",
    val recordId: String = "",
    val blockNumber: String = "",
    val cuttingDate: Long = 0L,
    val cuttingDateString: String = "",
    val cutterName: String = "",
    val producedSqft: Double = 0.0,
    val wasteTons: Double = 0.0,
    val status: String = "COMPLETED",
    val notes: String = "",
    val dispatchWeightTons: Double = 0.0,
    val completionDateString: String? = null,
    val wastageSqft: Double = 0.0,
    val version: Long = 1L,
    val idempotencyKey: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudCuttingRecordFinancialDocument(
    @DocumentId val id: String = "",
    val recordId: String = "",
    val blockNumber: String = "",
    val cutterCharges: Double = 0.0,
    val cuttingRatePerTon: Double = 10000.0,
    val bladeCharges: Double = 0.0,
    val laborCharges: Double = 0.0,
    val loadingUnloadingCharges: Double = 0.0,
    val transportCharges: Double = 0.0,
    val totalCuttingCost: Double = 0.0,
    val paidAmount: Double = 0.0,
    val version: Long = 1L,
    val idempotencyKey: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudStoneColorDocument(
    @DocumentId val docId: String = "",
    val name: String = "",
    val description: String = "",
    val isActive: Boolean = true,
    val hexCode: String = "#D4AF37",
    val version: Long = 1L,
    val idempotencyKey: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudSlabWidthDocument(
    @DocumentId val docId: String = "",
    val widthInches: Double = 0.0,
    val isCustom: Boolean = false,
    val isActive: Boolean = true,
    val version: Long = 1L,
    val idempotencyKey: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudAuditLogDocument(
    @DocumentId val docId: String = "",
    val id: String = "",
    val timestamp: Timestamp? = null,
    val historicalTimestampMs: Long = 0L,
    val action: String = "",
    val details: String = "",
    val isMigratedHistoricalLog: Boolean = true,
    val historicalAuthor: String? = null,
    val migrationActorUid: String? = null,
    val migrationActorEmail: String? = null,
    val version: Long = 1L,
    val idempotencyKey: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)
