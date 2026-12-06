package com.example.data.model

data class DashboardSummary(
    val totalSales: Double = 0.0,
    val totalPurchases: Double = 0.0,
    val totalExpenses: Double = 0.0,
    val grossProfit: Double = 0.0,
    val netProfit: Double = 0.0,
    val cashInHand: Double = 0.0,
    val muhammadCash: Double = 0.0,
    val salmanCash: Double = 0.0,
    val totalReceivables: Double = 0.0,
    val totalPayables: Double = 0.0,
    val rawBlockStockValue: Double = 0.0,
    val rawBlockCount: Int = 0,
    val rawBlockWeightTons: Double = 0.0,
    val rawBlocksInCuttingCount: Int = 0,
    val rawBlocksInCuttingWeight: Double = 0.0,
    val finishedSlabStockValue: Double = 0.0,
    val availableSlabsSqft: Double = 0.0,
    val cuttingChargesTotal: Double = 0.0,
    val rawBlockTradingProfit: Double = 0.0,
    val finishedSlabTradingProfit: Double = 0.0,
    val pendingRateBlocksCount: Int = 0,
    val pendingRateFreightTotal: Double = 0.0,
    val hasProvisionalValuation: Boolean = false,
    val hasProvisionalProfitLoss: Boolean = false
)

data class LedgerStatementItem(
    val date: String,
    val reference: String,
    val description: String,
    val debit: Double,
    val credit: Double,
    val balance: Double
)

data class LedgerReport(
    val accountId: String,
    val accountName: String,
    val accountCategory: String,
    val openingBalance: Double,
    val items: List<LedgerStatementItem>,
    val totalDebit: Double,
    val totalCredit: Double,
    val closingBalance: Double
)

data class TrialBalanceRow(
    val code: String,
    val accountName: String,
    val category: String,
    val debit: Double,
    val credit: Double
)

data class ProfitAndLossReport(
    val salesRevenue: Double,
    val rawBlockSalesRevenue: Double = 0.0,
    val finishedSlabSalesRevenue: Double = 0.0,
    val otherIncome: Double,
    val totalRevenue: Double,
    val costOfGoodsSold: Double,
    val rawBlockTradingCOGS: Double = 0.0,
    val finishedSlabCOGS: Double = 0.0,
    val cuttingCosts: Double,
    val rawBlockTradingProfit: Double = 0.0,
    val finishedSlabTradingProfit: Double = 0.0,
    val grossProfit: Double,
    val operatingExpenses: List<CategoryExpenseItem>,
    val totalOperatingExpenses: Double,
    val netProfit: Double,
    val pendingRateBlocksCount: Int = 0,
    val pendingRateBlockNumbers: List<String> = emptyList(),
    val hasProvisionalCosts: Boolean = false
)

data class CategoryExpenseItem(
    val categoryName: String,
    val amount: Double
)

data class BalanceSheetReport(
    val currentAssets: List<NamedAmountItem>,
    val totalCurrentAssets: Double,
    val fixedAssets: List<NamedAmountItem>,
    val totalAssets: Double,
    val currentLiabilities: List<NamedAmountItem>,
    val totalLiabilities: Double,
    val equityItems: List<NamedAmountItem>,
    val retainedEarnings: Double,
    val totalEquity: Double,
    val totalLiabilitiesAndEquity: Double,
    val pendingRateBlocksCount: Int = 0,
    val pendingRateFreightTotal: Double = 0.0,
    val pendingRateBlockNumbers: List<String> = emptyList(),
    val hasProvisionalValuation: Boolean = false
)

data class NamedAmountItem(
    val name: String,
    val amount: Double
)

data class CashFlowReport(
    val operatingCashIn: Double,
    val operatingCashOut: Double,
    val netOperatingCash: Double,
    val investingCash: Double,
    val financingCash: Double,
    val netCashChange: Double,
    val openingCash: Double,
    val closingCash: Double
)

data class MonthlyTrendItem(
    val monthName: String,
    val sales: Double,
    val purchases: Double,
    val expenses: Double,
    val netProfit: Double
)

data class StoneColorBreakdown(
    val color: String,
    val rawTons: Double,
    val rawValue: Double,
    val slabSqft: Double,
    val slabValue: Double
)

data class CuttingCompanySummary(
    val cutterName: String,
    val accountId: String,
    val defaultRatePerTon: Double = 10000.0,
    val totalBlocksDispatched: Int = 0,
    val totalTonsDispatched: Double = 0.0,
    val totalCuttingCharges: Double = 0.0,
    val totalPaid: Double = 0.0,
    val outstandingBalance: Double = 0.0,
    val activeBlocks: List<String> = emptyList()
)

data class ProducedSlabEntryInput(
    val slabId: String,
    val stoneColor: String,
    val lengthInches: Double,
    val widthInches: Double,
    val quantityPieces: Int,
    val directSqft: Double? = null,
    val estimatedSellingRate: Double = 450.0
) {
    val computedSqft: Double
        get() = directSqft ?: if (lengthInches > 0 && widthInches > 0 && quantityPieces > 0) {
            (lengthInches * widthInches / 144.0) * quantityPieces
        } else 0.0
}
