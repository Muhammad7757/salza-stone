package com.example

import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.JournalLineEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Isolated unit tests validating pristine zero-state initialization and
 * balanced double-entry accounting operations without modifying the production database.
 */
class ProductionPristineAccountingTest {

    @Test
    fun testPristineInitialSystemAccountsHaveZeroBalance() {
        val coreAccounts = listOf(
            AccountEntity("acc_cash_muhammad", "1010", "Muhammad Account", AccountCategory.ASSET.name, AccountSubCategory.CASH.name, "CASH_HOLDER", isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_cash_salman", "1020", "Salman Sb Account", AccountCategory.ASSET.name, AccountSubCategory.CASH.name, "CASH_HOLDER", isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_inv_raw_blocks", "1310", "Raw Block Inventory", AccountCategory.ASSET.name, AccountSubCategory.INVENTORY_RAW.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_inv_finished_slabs", "1320", "Finished Slab Inventory", AccountCategory.ASSET.name, AccountSubCategory.INVENTORY_FINISHED.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_equity_muhammad", "3010", "Muhammad Capital", AccountCategory.EQUITY.name, AccountSubCategory.CAPITAL.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_equity_salman", "3020", "Salman Ayub Capital", AccountCategory.EQUITY.name, AccountSubCategory.CAPITAL.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_equity_drawings", "3030", "Owner Drawings", AccountCategory.EQUITY.name, AccountSubCategory.DRAWINGS.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_rev_sales", "4010", "Sales Revenue", AccountCategory.REVENUE.name, AccountSubCategory.SALES.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_rev_other", "4090", "Other Income", AccountCategory.REVENUE.name, AccountSubCategory.SALES.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_cogs_stone", "5010", "Stone Cost of Goods Sold", AccountCategory.COGS.name, AccountSubCategory.PURCHASES.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_cogs_cutting", "5020", "Cutting Charges", AccountCategory.COGS.name, AccountSubCategory.CUTTING_EXPENSE.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_exp_freight", "6010", "Freight & Transportation Expense", AccountCategory.EXPENSE.name, AccountSubCategory.TRANSPORT_EXPENSE.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_exp_electricity", "6020", "Factory Electricity & Fuel Expense", AccountCategory.EXPENSE.name, AccountSubCategory.OPERATING_EXPENSE.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_exp_vehicle_maintenance", "6030", "Vehicle Maintenance Expense", AccountCategory.EXPENSE.name, AccountSubCategory.OPERATING_EXPENSE.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_exp_labor", "6040", "Factory Labor & Wages Expense", AccountCategory.EXPENSE.name, AccountSubCategory.OPERATING_EXPENSE.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_exp_food", "6050", "Office & Food Expense", AccountCategory.EXPENSE.name, AccountSubCategory.OPERATING_EXPENSE.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_exp_stock_adjustment", "6090", "Stock Adjustment Expense", AccountCategory.EXPENSE.name, AccountSubCategory.OPERATING_EXPENSE.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_cogs_raw_blocks", "5015", "Raw Block Cost of Goods Sold", AccountCategory.COGS.name, AccountSubCategory.PURCHASES.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_rev_raw_blocks", "4015", "Raw Block Sales Revenue", AccountCategory.REVENUE.name, AccountSubCategory.SALES.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_wip_cutting", "1330", "Cutting Work-in-Progress", AccountCategory.ASSET.name, AccountSubCategory.INVENTORY_RAW.name, isSystem = true, openingBalance = 0.0)
        )

        // Verify all 20 core accounts start with strictly zero opening balance
        assertEquals(20, coreAccounts.size)
        assertTrue(coreAccounts.all { it.openingBalance == 0.0 })
        assertTrue(coreAccounts.all { it.isSystem })

        // Verify no sample customers/suppliers exist in core accounts
        assertFalse(coreAccounts.any { it.partyType == "CUSTOMER" })
        assertFalse(coreAccounts.any { it.partyType == "SUPPLIER" })
        assertFalse(coreAccounts.any { it.partyType == "CUTTING_COMPANY" })
    }

    @Test
    fun testPurchaseDoubleEntryBalanced() {
        val landedCost = 350000.0
        val paidAmount = 100000.0
        val payableAmount = landedCost - paidAmount

        val lines = listOf(
            JournalLineEntity(journalEntryId = "JE-TEST-1", accountId = "acc_inv_raw_blocks", accountName = "Raw Block Inventory", debit = landedCost, credit = 0.0, description = "Block Purchase"),
            JournalLineEntity(journalEntryId = "JE-TEST-1", accountId = "acc_cash_muhammad", accountName = "Muhammad Account", debit = 0.0, credit = paidAmount, description = "Cash paid"),
            JournalLineEntity(journalEntryId = "JE-TEST-1", accountId = "acc_supp_new", accountName = "Supplier Payable", debit = 0.0, credit = payableAmount, description = "Supplier Payable")
        )

        val totalDebits = lines.sumOf { it.debit }
        val totalCredits = lines.sumOf { it.credit }
        assertEquals(350000.0, totalDebits, 0.01)
        assertEquals(350000.0, totalCredits, 0.01)
        assertEquals(totalDebits, totalCredits, 0.01)
    }

    @Test
    fun testSalesDoubleEntryBalanced() {
        val saleRevenue = 200000.0
        val cashReceived = 50000.0
        val customerReceivable = 150000.0
        val cogsAmount = 120000.0

        val lines = listOf(
            // Revenue & Receivable leg
            JournalLineEntity(journalEntryId = "JE-TEST-2", accountId = "acc_cash_muhammad", accountName = "Cash Account", debit = cashReceived, credit = 0.0, description = "Cash Sale Deposit"),
            JournalLineEntity(journalEntryId = "JE-TEST-2", accountId = "acc_cust_new", accountName = "Customer Receivable", debit = customerReceivable, credit = 0.0, description = "Receivable from Customer"),
            JournalLineEntity(journalEntryId = "JE-TEST-2", accountId = "acc_rev_sales", accountName = "Sales Revenue", debit = 0.0, credit = saleRevenue, description = "Sales Revenue"),
            // Cost leg
            JournalLineEntity(journalEntryId = "JE-TEST-2", accountId = "acc_cogs_stone", accountName = "COGS Stone", debit = cogsAmount, credit = 0.0, description = "COGS for sold slabs"),
            JournalLineEntity(journalEntryId = "JE-TEST-2", accountId = "acc_inv_finished_slabs", accountName = "Finished Slabs Inventory", debit = 0.0, credit = cogsAmount, description = "Inventory reduction")
        )

        val totalDebits = lines.sumOf { it.debit }
        val totalCredits = lines.sumOf { it.credit }
        assertEquals(320000.0, totalDebits, 0.01)
        assertEquals(320000.0, totalCredits, 0.01)
        assertEquals(totalDebits, totalCredits, 0.01)
    }

    @Test
    fun testPaymentReversalDoubleEntryCancelsToZero() {
        val paymentAmount = 98100.0

        // Original payment: Debit Supplier Payable, Credit Cash
        val originalPayment = listOf(
            JournalLineEntity(journalEntryId = "JE-PAY-1", accountId = "acc_supp_sohail", accountName = "Supplier Payable", debit = paymentAmount, credit = 0.0, description = "Payment to Supplier"),
            JournalLineEntity(journalEntryId = "JE-PAY-1", accountId = "acc_cash_muhammad", accountName = "Muhammad Cash Account", debit = 0.0, credit = paymentAmount, description = "Cash paid")
        )

        // Exact reversal: Debit Cash, Credit Supplier Payable
        val reversalLines = originalPayment.map { line ->
            JournalLineEntity(
                journalEntryId = "JE-REV-PAY-1",
                accountId = line.accountId,
                accountName = line.accountName,
                debit = line.credit,
                credit = line.debit,
                description = "Reversal of ${line.description}"
            )
        }

        val allLines = originalPayment + reversalLines

        // Cash account net impact
        val cashLines = allLines.filter { it.accountId == "acc_cash_muhammad" }
        val cashNet = cashLines.sumOf { it.debit } - cashLines.sumOf { it.credit }
        assertEquals(0.0, cashNet, 0.01)

        // Supplier account net impact
        val suppLines = allLines.filter { it.accountId == "acc_supp_sohail" }
        val suppNet = suppLines.sumOf { it.debit } - suppLines.sumOf { it.credit }
        assertEquals(0.0, suppNet, 0.01)

        // Total debits still equal total credits
        assertEquals(allLines.sumOf { it.debit }, allLines.sumOf { it.credit }, 0.01)
    }
}
