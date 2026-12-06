package com.example.domain

import com.example.data.model.AccountCategory
import com.example.data.model.AccountSubCategory
import com.example.data.model.DashboardSummary
import com.example.data.repository.SalzaRepository
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AiMessage(
    val id: String = java.util.UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    val relatedAction: String? = null
)

class AiAssistantEngine(private val repository: SalzaRepository) {

    private fun formatRs(amount: Double): String {
        return "Rs. " + String.format(Locale.US, "%,.0f", amount)
    }

    suspend fun processQuery(query: String, summary: DashboardSummary): String {
        val q = query.trim().lowercase(Locale.ROOT)
        val currentMonthYear = SimpleDateFormat("MMMM yyyy", Locale.US).format(Date())

        val allAccounts = repository.accounts.first()
        val partyAccounts = allAccounts.filter {
            it.isActive && (
                it.subCategory == AccountSubCategory.RECEIVABLE.name ||
                    it.subCategory == AccountSubCategory.PAYABLE.name ||
                    it.id.startsWith("acc_cust_") ||
                    it.id.startsWith("acc_supp_") ||
                    it.id.startsWith("acc_cutter_")
                )
        }
        val matchedParty = partyAccounts.firstOrNull { acc ->
            val shortName = acc.name
                .replace("– Supplier Payable", "")
                .replace("– Customer Receivable", "")
                .replace("– Cutting Payable", "")
                .trim()
                .lowercase(Locale.ROOT)
            shortName.isNotBlank() && (q.contains(shortName) || q.contains(acc.name.lowercase(Locale.ROOT)))
        }

        if (matchedParty != null && (q.contains("owe") || q.contains("pending") || q.contains("balance") || q.contains("ledger") || q.contains("payable") || q.contains("receivable") || q.contains("how much"))) {
            val ledger = repository.getLedgerReport(matchedParty.id)
            val isReceivable = matchedParty.subCategory == AccountSubCategory.RECEIVABLE.name
            val label = if (isReceivable) "Customer Receivable" else "Payable Balance"
            return """
                ${matchedParty.name} ($label)

                • Current Outstanding Balance: ${formatRs(ledger.closingBalance)}
                • Total Debits Posted: ${formatRs(ledger.totalDebit)}
                • Total Credits Posted: ${formatRs(ledger.totalCredit)}
                • Journal Entries Logged: ${ledger.items.size}

                Computed directly from double-entry General Ledger postings.
            """.trimIndent()
        }

        return when {
            q.contains("profit") || q.contains("net profit") || q.contains("gross profit") -> {
                val pnl = repository.getProfitAndLoss()
                val provisionalNote = if (pnl.hasProvisionalCosts) {
                    "\n\nProvisional Notice: ${pnl.pendingRateBlocksCount} pending-rate block(s) have unfinalized stone rates (${pnl.pendingRateBlockNumbers.joinToString(", ")}). Net profit excludes unfinalized stone cost until rates are entered."
                } else ""
                """
                Profitability Analysis for SalZa Stone (As of $currentMonthYear):

                • Sales Revenue: ${formatRs(pnl.salesRevenue)}
                • Cost of Goods Sold (COGS): ${formatRs(pnl.costOfGoodsSold)}
                • Cutting Charges (WIP Cost): ${formatRs(pnl.cuttingCosts)}
                • Gross Profit: ${formatRs(pnl.grossProfit)} (${if (pnl.salesRevenue > 0) String.format(Locale.US, "%.1f%%", (pnl.grossProfit / pnl.salesRevenue) * 100) else "0%"})
                • Total Operating Expenses: ${formatRs(pnl.totalOperatingExpenses)}

                Net Profit: ${formatRs(pnl.netProfit)} (${if (pnl.salesRevenue > 0) String.format(Locale.US, "%.1f%%", (pnl.netProfit / pnl.salesRevenue) * 100) else "0%"})$provisionalNote
                """.trimIndent()
            }

            q.contains("owe") || q.contains("payable") || q.contains("supplier") -> {
                val payableRows = partyAccounts
                    .filter { it.subCategory == AccountSubCategory.PAYABLE.name }
                    .mapNotNull { acc ->
                        val ledger = repository.getLedgerReport(acc.id)
                        if (kotlin.math.abs(ledger.closingBalance) > 0.01) acc.name to ledger.closingBalance else null
                    }
                    .sortedByDescending { it.second }
                val breakdownText = if (payableRows.isEmpty()) {
                    "  • No outstanding finalized payables."
                } else {
                    payableRows.joinToString("\n") { "  • ${it.first}: ${formatRs(it.second)}" }
                }
                val pendingNotice = if (summary.pendingRateBlocksCount > 0) {
                    "\n\nNote: ${summary.pendingRateBlocksCount} Pending-Rate block(s) do not create supplier payables until rates are finalized."
                } else ""
                """
                Accounts Payable Summary:

                • Total Verified Payables: ${formatRs(summary.totalPayables)}

                $breakdownText$pendingNotice
                """.trimIndent()
            }

            q.contains("pending") && !q.contains("rate") || q.contains("receivable") || q.contains("customer") -> {
                val receivableRows = partyAccounts
                    .filter { it.subCategory == AccountSubCategory.RECEIVABLE.name }
                    .mapNotNull { acc ->
                        val ledger = repository.getLedgerReport(acc.id)
                        if (kotlin.math.abs(ledger.closingBalance) > 0.01) acc.name to ledger.closingBalance else null
                    }
                    .sortedByDescending { it.second }
                val breakdownText = if (receivableRows.isEmpty()) {
                    "  • No pending customer receivables."
                } else {
                    receivableRows.joinToString("\n") { "  • ${it.first}: ${formatRs(it.second)}" }
                }
                """
                Accounts Receivable Summary:

                • Total Pending From Customers: ${formatRs(summary.totalReceivables)}

                $breakdownText
                """.trimIndent()
            }

            q.contains("expense") || q.contains("expenditure") || q.contains("spending") -> {
                val pnl = repository.getProfitAndLoss()
                val breakdown = if (pnl.operatingExpenses.isEmpty()) {
                    "  • No operating expenses posted yet."
                } else {
                    pnl.operatingExpenses.joinToString("\n") { "  • ${it.categoryName}: ${formatRs(it.amount)}" }
                }
                val topCategory = pnl.operatingExpenses.firstOrNull()?.categoryName ?: "None"
                """
                Operating Expenses Breakdown:

                • Total Operating Expenses: ${formatRs(pnl.totalOperatingExpenses)}

                $breakdown

                Largest expense category: $topCategory
                """.trimIndent()
            }

            q.contains("cash") || q.contains("bank") || q.contains("in hand") || q.contains("muhammad") || q.contains("salman") -> {
                val cashBankAccounts = allAccounts.filter {
                    it.isActive &&
                        it.category == AccountCategory.ASSET.name && (
                        it.subCategory == AccountSubCategory.CASH.name ||
                            it.subCategory == AccountSubCategory.BANK.name ||
                            it.partyType == "CASH_HOLDER"
                        )
                }
                val liveLines = repository.journalLines.first()
                val linesByAcc = if (cashBankAccounts.isEmpty()) {
                    "  • Total Balance: ${formatRs(summary.cashInHand)}"
                } else {
                    cashBankAccounts.joinToString("\n") { acc ->
                        val net = liveLines.filter { it.accountId == acc.id }.sumOf { it.debit - it.credit }
                        "  • ${acc.name}: ${formatRs(acc.openingBalance + net)}"
                    }
                }
                """
                Liquid Cash & Bank Balances:

                • Total Cash & Bank: ${formatRs(summary.cashInHand)}
                $linesByAcc

                Internal cash/bank transfers are balanced and excluded from revenue/expenses.
                """.trimIndent()
            }

            q.contains("stock") || q.contains("inventory") || q.contains("blocks") || q.contains("slabs") || q.contains("pending") -> {
                val breakdown = repository.getStoneBreakdown()
                val colorSummary = if (breakdown.isEmpty()) {
                    "  • No active blocks or slabs in inventory."
                } else {
                    breakdown.joinToString("\n") {
                        "  • ${it.color}: ${String.format(Locale.US, "%.1f", it.rawTons)} tons raw (${formatRs(it.rawValue)}), ${String.format(Locale.US, "%.0f", it.slabSqft)} sqft slabs (${formatRs(it.slabValue)})"
                    }
                }
                val pendingLine = if (summary.pendingRateBlocksCount > 0) {
                    "\n• Pending-Rate Blocks: ${summary.pendingRateBlocksCount} block(s) with Rs. ${String.format(Locale.US, "%,.0f", summary.pendingRateFreightTotal)} freight recorded (provisional valuation)"
                } else ""

                """
                Stone & Slab Inventory Status:

                • Raw Blocks in Yard: ${summary.rawBlockCount} blocks (${String.format(Locale.US, "%.1f", summary.rawBlockWeightTons)} tons)
                • Raw Block Valuation: ${formatRs(summary.rawBlockStockValue)}
                • In Cutting Processing: ${summary.rawBlocksInCuttingCount} blocks (${String.format(Locale.US, "%.1f", summary.rawBlocksInCuttingWeight)} tons)
                • Finished Available Slabs: ${String.format(Locale.US, "%,.0f", summary.availableSlabsSqft)} sqft
                • Finished Slab Valuation: ${formatRs(summary.finishedSlabStockValue)}
                • Combined Stock Value: ${formatRs(summary.rawBlockStockValue + summary.finishedSlabStockValue)}$pendingLine

                Breakdown by Stone Variety:
                $colorSummary
                """.trimIndent()
            }

            q.contains("color") || q.contains("best selling") || q.contains("highest") -> {
                val breakdown = repository.getStoneBreakdown()
                val txns = repository.transactions.first()
                    .filter { !it.isReversed && it.reversalOfTxnId.isNullOrBlank() && !it.id.startsWith("REV-") && it.type == "SALE" }
                val revenueByColor = txns
                    .groupBy { it.stoneColor?.ifBlank { "Unspecified" } ?: "Unspecified" }
                    .mapValues { (_, list) -> list.sumOf { it.amount } }
                    .toList()
                    .sortedByDescending { it.second }
                val salesText = if (revenueByColor.isEmpty()) {
                    "  • No completed sales recorded yet."
                } else {
                    revenueByColor.take(5).joinToString("\n") { "  • ${it.first}: ${formatRs(it.second)} sales revenue" }
                }
                val topStock = breakdown.maxByOrNull { it.rawValue + it.slabValue }
                val stockLine = if (topStock != null) {
                    "\n• Highest Inventory Value: ${topStock.color} (${formatRs(topStock.rawValue + topStock.slabValue)})"
                } else ""
                """
                Stone Variety Performance (Live Data):

                $salesText$stockLine
                """.trimIndent()
            }

            q.contains("summary") || q.contains("month") || q.contains("compare") || q.contains("report") -> {
                """
                SalZa Stone Executive Business Summary ($currentMonthYear):

                • Sales Revenue: ${formatRs(summary.totalSales)}
                • Finalized Block Purchases: ${formatRs(summary.totalPurchases)}
                • Cutting & Processing Charges: ${formatRs(summary.cuttingChargesTotal)}
                • Operating Expenses: ${formatRs(summary.totalExpenses)}
                • Gross Profit: ${formatRs(summary.grossProfit)}
                • Net Profit: ${formatRs(summary.netProfit)}
                • Total Cash & Bank Balance: ${formatRs(summary.cashInHand)}
                • Accounts Receivable: ${formatRs(summary.totalReceivables)}
                • Accounts Payable: ${formatRs(summary.totalPayables)}
                • Total Inventory Value: ${formatRs(summary.rawBlockStockValue + summary.finishedSlabStockValue)}
                """.trimIndent()
            }

            else -> {
                val sampleParty = partyAccounts.firstOrNull()?.name
                    ?.replace("– Supplier Payable", "")
                    ?.replace("– Customer Receivable", "")
                    ?.trim() ?: "a party"
                """
                SalZa Stone ERP Assistant is connected to your live double-entry books. Try asking:

                • "How much profit did we make?"
                • "What is the balance for $sampleParty?"
                • "List all accounts payable and pending-rate blocks"
                • "What are our operating expenses?"
                • "How much cash and bank balance do we have?"
                • "How much stone stock is available?"
                • "Show our complete financial summary"
                """.trimIndent()
            }
        }
    }
}
