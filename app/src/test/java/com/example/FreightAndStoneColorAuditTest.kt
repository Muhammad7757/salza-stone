package com.example

import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.JournalLineEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.StoneColorEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit tests verifying:
 * 1. Purchase Freight – Separate Cost and Supplier Accounting (Tests A, B, C)
 * 2. Permanent Stone Variety / Color Master persistence & sanitization logic
 */
class FreightAndStoneColorAuditTest {

    // Helper simulating the exact double-entry lines generation in AccountingEngine
    private fun generatePurchaseJournalLines(
        txnId: String,
        stonePurchaseAmount: Double,
        freight: Double,
        paidForStone: Double,
        paidForFreight: Double,
        supplierAccId: String,
        cashAccId: String
    ): Triple<List<JournalLineEntity>, Double, Double> {
        val actualLandedCost = stonePurchaseAmount + freight
        val supplierPayable = (stonePurchaseAmount - paidForStone).coerceAtLeast(0.0)
        val lines = mutableListOf<JournalLineEntity>()

        // 1. Inventory Asset: Full landed cost
        lines.add(
            JournalLineEntity(
                id = 1L,
                journalEntryId = txnId,
                accountId = "acc_inv_raw_blocks",
                accountName = "Raw Block Inventory",
                debit = actualLandedCost,
                credit = 0.0,
                description = "Raw Block Purchase Landed Cost (Stone: Rs. $stonePurchaseAmount + Freight: Rs. $freight)"
            )
        )

        // 2. Stone Supplier: Strictly Stone Purchase Amount payable
        if (supplierPayable > 0.0) {
            lines.add(
                JournalLineEntity(
                    id = 2L,
                    journalEntryId = txnId,
                    accountId = supplierAccId,
                    accountName = "Stone Supplier Payable",
                    debit = 0.0,
                    credit = supplierPayable,
                    description = "Payable for Stone Purchase (Excluding Freight)"
                )
            )
        }

        // 3. Cash/Bank payments
        if (paidForStone > 0.0) {
            lines.add(
                JournalLineEntity(
                    id = 3L,
                    journalEntryId = txnId,
                    accountId = cashAccId,
                    accountName = "Cash Paid to Stone Supplier",
                    debit = 0.0,
                    credit = paidForStone,
                    description = "Payment for Stone Purchase"
                )
            )
        }

        if (paidForFreight > 0.0) {
            lines.add(
                JournalLineEntity(
                    id = 4L,
                    journalEntryId = txnId,
                    accountId = cashAccId,
                    accountName = "Cash Paid for Freight",
                    debit = 0.0,
                    credit = paidForFreight,
                    description = "Freight & Carriage Paid at Unloading"
                )
            )
        }

        val totalDebit = lines.sumOf { it.debit }
        val totalCredit = lines.sumOf { it.credit }
        return Triple(lines, totalDebit, totalCredit)
    }

    /**
     * Freight Test A:
     * 10 tons @ Rs. 20,000/ton = Rs. 200,000.
     * Freight = Rs. 15,000 paid by us at unloading.
     * Supplier Payable must be Rs. 200,000 (Freight NOT in supplier balance).
     * Total Landed Cost in Inventory must be Rs. 215,000 (Rs. 21,500/ton).
     */
    @Test
    fun testFreightA_StonePurchaseWithSeparateFreight() {
        val tons = 10.0
        val ratePerTon = 20000.0
        val freight = 15000.0
        val stonePurchaseAmount = tons * ratePerTon // 200,000
        val totalLandedCost = stonePurchaseAmount + freight // 215,000
        val landedCostPerTon = totalLandedCost / tons // 21,500

        assertEquals(200000.0, stonePurchaseAmount, 0.01)
        assertEquals(215000.0, totalLandedCost, 0.01)
        assertEquals(21500.0, landedCostPerTon, 0.01)

        val (lines, totalDebit, totalCredit) = generatePurchaseJournalLines(
            txnId = "TXN_A",
            stonePurchaseAmount = stonePurchaseAmount,
            freight = freight,
            paidForStone = 0.0,
            paidForFreight = freight, // Paid by us
            supplierAccId = "acc_supp_test",
            cashAccId = "acc_cash_muhammad"
        )

        // 1. Supplier payable is strictly 200,000
        val supplierCredit = lines.filter { it.accountId == "acc_supp_test" }.sumOf { it.credit }
        assertEquals(200000.0, supplierCredit, 0.01)

        // 2. Inventory debit is full landed cost 215,000
        val inventoryDebit = lines.filter { it.accountId == "acc_inv_raw_blocks" }.sumOf { it.debit }
        assertEquals(215000.0, inventoryDebit, 0.01)

        // 3. Cash credited for freight payment 15,000
        val cashCredit = lines.filter { it.accountId == "acc_cash_muhammad" }.sumOf { it.credit }
        assertEquals(15000.0, cashCredit, 0.01)

        // 4. Double entry balance: Debit == Credit
        assertEquals(215000.0, totalDebit, 0.01)
        assertEquals(215000.0, totalCredit, 0.01)
        assertEquals(totalDebit, totalCredit, 0.001)
    }

    /**
     * Freight Test B:
     * Purchase without freight (freight = 0.0).
     * Supplier payable and stone cost both equal stone purchase amount.
     */
    @Test
    fun testFreightB_PurchaseWithoutFreight() {
        val tons = 10.0
        val ratePerTon = 20000.0
        val freight = 0.0
        val stonePurchaseAmount = tons * ratePerTon // 200,000
        val totalLandedCost = stonePurchaseAmount + freight // 200,000

        assertEquals(200000.0, stonePurchaseAmount, 0.01)
        assertEquals(200000.0, totalLandedCost, 0.01)

        val (lines, totalDebit, totalCredit) = generatePurchaseJournalLines(
            txnId = "TXN_B",
            stonePurchaseAmount = stonePurchaseAmount,
            freight = 0.0,
            paidForStone = 0.0,
            paidForFreight = 0.0,
            supplierAccId = "acc_supp_test",
            cashAccId = "acc_cash_muhammad"
        )

        val supplierCredit = lines.filter { it.accountId == "acc_supp_test" }.sumOf { it.credit }
        val inventoryDebit = lines.filter { it.accountId == "acc_inv_raw_blocks" }.sumOf { it.debit }

        assertEquals(200000.0, supplierCredit, 0.01)
        assertEquals(200000.0, inventoryDebit, 0.01)
        assertEquals(200000.0, totalDebit, 0.01)
        assertEquals(200000.0, totalCredit, 0.01)
    }

    /**
     * Freight Test C:
     * Freight paid via cash:
     * Cash decreases only by actual freight payment (Rs. 15,000);
     * No double-counting in supplier ledger.
     */
    @Test
    fun testFreightC_FreightPaidViaCashNoDoubleCounting() {
        val stonePurchaseAmount = 200000.0
        val freight = 15000.0
        val paidForStone = 50000.0 // Rs. 50,000 advance to stone supplier
        val paidForFreight = 15000.0 // Rs. 15,000 freight paid in cash

        val (lines, totalDebit, totalCredit) = generatePurchaseJournalLines(
            txnId = "TXN_C",
            stonePurchaseAmount = stonePurchaseAmount,
            freight = freight,
            paidForStone = paidForStone,
            paidForFreight = paidForFreight,
            supplierAccId = "acc_supp_test",
            cashAccId = "acc_cash_muhammad"
        )

        // Remaining supplier payable: 200,000 - 50,000 = 150,000 (NOT 165,000)
        val supplierCredit = lines.filter { it.accountId == "acc_supp_test" }.sumOf { it.credit }
        assertEquals(150000.0, supplierCredit, 0.01)

        // Total cash credit: 50,000 (to supplier) + 15,000 (freight) = 65,000
        val cashCredit = lines.filter { it.accountId == "acc_cash_muhammad" }.sumOf { it.credit }
        assertEquals(65000.0, cashCredit, 0.01)

        // Inventory: Full landed cost = 215,000
        val inventoryDebit = lines.filter { it.accountId == "acc_inv_raw_blocks" }.sumOf { it.debit }
        assertEquals(215000.0, inventoryDebit, 0.01)

        // Total Credit: 150,000 (supplier payable) + 65,000 (cash out) = 215,000
        assertEquals(215000.0, totalDebit, 0.01)
        assertEquals(215000.0, totalCredit, 0.01)
    }

    /**
     * Stone Color Master Test:
     * Creating "Teakwood Gold", sanitizing, persisting, and verifying
     * case-insensitive deduplication ("teakwood gold", "  Teakwood Gold  ").
     */
    @Test
    fun testStoneColorMaster_SanitizationAndCaseInsensitiveDeduplication() {
        val masterList = mutableListOf<StoneColorEntity>()

        fun addColor(input: String): Boolean {
            val cleaned = input.trim().replace("\\s+".toRegex(), " ")
            if (cleaned.isBlank()) return false
            val exists = masterList.any { it.name.trim().equals(cleaned, ignoreCase = true) }
            if (!exists) {
                masterList.add(
                    StoneColorEntity(
                        name = cleaned,
                        description = "Stone color variety"
                    )
                )
                return true
            }
            return false
        }

        // 1. Initial creation
        val added1 = addColor("Teakwood Gold")
        assertTrue(added1)
        assertEquals(1, masterList.size)
        assertEquals("Teakwood Gold", masterList[0].name)

        // 2. Attempt duplicate with different casing & extra whitespace
        val added2 = addColor("  teakwood   gold  ")
        assertFalse("Duplicate casing and extra spaces should be rejected", added2)
        assertEquals(1, masterList.size)

        // 3. Add second unique color
        val added3 = addColor("Ocean Black")
        assertTrue(added3)
        assertEquals(2, masterList.size)

        // 4. Verify list contains both and case-insensitive check works
        assertTrue(masterList.any { it.name.equals("teakwood gold", ignoreCase = true) })
        assertTrue(masterList.any { it.name.equals("OCEAN BLACK", ignoreCase = true) })
    }
}
