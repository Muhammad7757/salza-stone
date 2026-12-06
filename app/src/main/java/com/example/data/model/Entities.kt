package com.example.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "accounts",
    indices = [Index(value = ["name"], unique = true)]
)
data class AccountEntity(
    @PrimaryKey val id: String,
    val code: String,
    val name: String,
    val category: String, // ASSET, LIABILITY, EQUITY, REVENUE, COGS, EXPENSE
    val subCategory: String, // CASH, BANK, RECEIVABLE, PAYABLE, etc.
    val partyType: String? = null, // CUSTOMER, SUPPLIER, EXPENSE_PARTY, CASH_HOLDER, CUTTING_COMPANY
    val isSystem: Boolean = false,
    val isActive: Boolean = true,
    val openingBalance: Double = 0.0
)

@Entity(
    tableName = "transactions",
    indices = [
        Index(value = ["date"]),
        Index(value = ["type"]),
        Index(value = ["partyName"]),
        Index(value = ["blockNumber"]),
        Index(value = ["parentInvoiceId"])
    ]
)
data class TransactionEntity(
    @PrimaryKey val id: String,
    val date: Long,
    val dateString: String,
    val type: String, // TransactionType enum name
    val partyName: String? = null,
    val description: String,
    val amount: Double,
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
    val saleCategory: String? = null, // "SLAB_SALE", "RAW_BLOCK_SALE"
    val parentInvoiceId: String? = null, // for multiple payments against same invoice
    val paymentStatus: String? = null, // "PAID", "PARTIALLY_PAID", "UNPAID"
    val purchaseStatus: String = "FINALIZED" // FINALIZED, PENDING_RATE, FINALIZED_LATER
)

@Entity(
    tableName = "journal_entries",
    indices = [Index(value = ["transactionId"])]
)
data class JournalEntryEntity(
    @PrimaryKey val id: String,
    val transactionId: String,
    val date: Long,
    val reference: String,
    val description: String
)

@Entity(
    tableName = "journal_lines",
    indices = [
        Index(value = ["journalEntryId"]),
        Index(value = ["accountId"])
    ]
)
data class JournalLineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val journalEntryId: String,
    val accountId: String,
    val accountName: String,
    val debit: Double,
    val credit: Double,
    val description: String
)

@Entity(
    tableName = "raw_blocks",
    indices = [
        Index(value = ["supplierName"]),
        Index(value = ["stoneColor"]),
        Index(value = ["cuttingStatus"])
    ]
)
data class RawBlockEntity(
    @PrimaryKey val blockNumber: String,
    val purchaseDate: Long,
    val purchaseDateString: String,
    val supplierName: String,
    val stoneColor: String,
    val vehicleNumber: String,
    val weightTons: Double,
    val ratePerTon: Double,
    val purchaseCost: Double,
    val freightCost: Double,
    val totalLandedCost: Double,
    val cuttingStatus: String = "RAW", // RAW (Available in yard), PROCESSING (At Gang Saw), SLICED (Finished), SOLD_RAW (Sold as raw block)
    val notes: String = "",
    val cuttingCompany: String? = null,
    val cuttingCost: Double = 0.0,
    val additionalCuttingCharges: Double = 0.0,
    val totalProductionCost: Double = 0.0,
    val saleDateString: String? = null,
    val saleAmount: Double? = null,
    val buyerName: String? = null,
    val producedSqft: Double = 0.0,
    val costPerSqft: Double = 0.0,
    val purchaseStatus: String = "FINALIZED", // FINALIZED, PENDING_RATE, REVISED
    val provisionalRate: Double = 0.0,
    val auditHistoryJson: String = "[]"
)

@Entity(
    tableName = "finished_slabs",
    indices = [
        Index(value = ["blockNumber"]),
        Index(value = ["stoneColor"]),
        Index(value = ["status"])
    ]
)
data class FinishedSlabEntity(
    @PrimaryKey val slabId: String,
    val blockNumber: String,
    val stoneColor: String,
    val dateProduced: Long,
    val totalSqft: Double,
    val soldSqft: Double,
    val availableSqft: Double,
    val costPerSqft: Double,
    val sellingRatePerSqft: Double,
    val status: String = "IN_STOCK", // IN_STOCK, PARTIALLY_SOLD, SOLD_OUT
    val lengthInches: Double = 0.0,
    val widthInches: Double = 0.0,
    val quantityPieces: Int = 1,
    val notes: String = ""
)

@Entity(
    tableName = "cutting_records",
    indices = [
        Index(value = ["blockNumber"]),
        Index(value = ["cutterName"])
    ]
)
data class CuttingRecordEntity(
    @PrimaryKey val id: String,
    val blockNumber: String,
    val cuttingDate: Long,
    val cuttingDateString: String,
    val cutterCharges: Double,
    val cutterName: String,
    val producedSqft: Double = 0.0,
    val wasteTons: Double = 0.0,
    val status: String = "COMPLETED", // PROCESSING, PARTIAL, COMPLETED
    val notes: String = "",
    val cuttingRatePerTon: Double = 10000.0,
    val dispatchWeightTons: Double = 0.0,
    val bladeCharges: Double = 0.0,
    val laborCharges: Double = 0.0,
    val loadingUnloadingCharges: Double = 0.0,
    val transportCharges: Double = 0.0,
    val totalCuttingCost: Double = 0.0,
    val paidAmount: Double = 0.0,
    val completionDateString: String? = null,
    val wastageSqft: Double = 0.0
)

@Entity(tableName = "stone_colors")
data class StoneColorEntity(
    @PrimaryKey val name: String,
    val description: String = "",
    val isActive: Boolean = true,
    val hexCode: String = "#D4AF37"
)

@Entity(tableName = "audit_logs")
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val action: String,
    val details: String
)

@Entity(tableName = "slab_widths")
data class SlabWidthEntity(
    @PrimaryKey val widthInches: Double,
    val isCustom: Boolean = false,
    val isActive: Boolean = true
)

data class BulkSlabItemInput(
    val widthInches: Double,
    val lengthInches: Double,
    val computedSqft: Double
)

data class ReversalResult(
    val success: Boolean,
    val message: String,
    val blockingItems: List<String> = emptyList()
)

