package com.example

import com.example.data.model.UserRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SalzaBusinessLogicUnitTest {

    @Test
    fun testRawBlockPurchaseLandedCostCalculation() {
        val weightTons = 28.50
        val ratePerTon = 12000.0
        val freightAmount = 45000.0

        val purchaseCost = weightTons * ratePerTon
        val totalLandedCost = purchaseCost + freightAmount

        assertEquals(342000.0, purchaseCost, 0.01)
        assertEquals(387000.0, totalLandedCost, 0.01)
    }

    @Test
    fun testRawBlockSaleProfitAndRevenue() {
        val weightTons = 25.0
        val landedCost = 350000.0
        val sellingRatePerTon = 18000.0

        val saleAmount = weightTons * sellingRatePerTon
        val profit = saleAmount - landedCost

        assertEquals(450000.0, saleAmount, 0.01)
        assertEquals(100000.0, profit, 0.01)
        assertTrue("Sale should be profitable", profit > 0)
    }

    @Test
    fun testGangSawCuttingCostAndSlabYieldDerivation() {
        val landedCost = 380000.0
        val dispatchWeight = 26.5
        val defaultCuttingRate = 10000.0 // PKR 10,000 / ton

        val cutterCharges = dispatchWeight * defaultCuttingRate
        val bladeCharges = 15000.0
        val laborCharges = 8000.0
        val loadingCharges = 6000.0
        val transportCharges = 12000.0

        val totalCuttingCost = cutterCharges + bladeCharges + laborCharges + loadingCharges + transportCharges
        val totalProductionCost = landedCost + totalCuttingCost

        val producedSqft = 3500.0
        val costPerSqft = totalProductionCost / producedSqft

        assertEquals(265000.0, cutterCharges, 0.01)
        assertEquals(306000.0, totalCuttingCost, 0.01)
        assertEquals(686000.0, totalProductionCost, 0.01)
        assertEquals(196.0, costPerSqft, 0.01)
    }

    @Test
    fun testSlabSaleBillAndNegativeInventoryPrevention() {
        val initialAvailableSqft = 850.0
        val requestedSoldSqft = 1000.0 // User attempts to sell more than available
        val ratePerSqft = 320.0

        // Business Rule: Clamp sold amount to available stock to prevent negative inventory
        val effectiveSoldSqft = requestedSoldSqft.coerceAtMost(initialAvailableSqft)
        val remainingAvailableSqft = (initialAvailableSqft - effectiveSoldSqft).coerceAtLeast(0.0)
        val billAmount = effectiveSoldSqft * ratePerSqft

        assertEquals(850.0, effectiveSoldSqft, 0.01)
        assertEquals(0.0, remainingAvailableSqft, 0.01)
        assertEquals(272000.0, billAmount, 0.01)
        assertTrue("Stock must never be negative", remainingAvailableSqft >= 0.0)
    }

    @Test
    fun testDoubleEntryEquationMathematicalBalancing() {
        data class SyntheticLine(val account: String, val debit: Double, val credit: Double)

        // Simulating a multi-legged Raw Block Purchase transaction with Cash + Credit split
        val lines = listOf(
            SyntheticLine("Raw Stone Inventory (Asset)", 380000.0, 0.0), // Landed inventory cost
            SyntheticLine("Muhammad Cash Account (Asset)", 0.0, 100000.0), // Immediate cash paid
            SyntheticLine("Sohail Supplier Payable (Liability)", 0.0, 280000.0) // Credit balance
        )

        val totalDebits = lines.sumOf { it.debit }
        val totalCredits = lines.sumOf { it.credit }
        val variance = abs(totalDebits - totalCredits)

        assertEquals(380000.0, totalDebits, 0.01)
        assertEquals(380000.0, totalCredits, 0.01)
        assertTrue("Double entry must balance to zero variance", variance < 0.0001)
    }

    @Test
    fun testMultiPaymentPartialInvoiceCalculation() {
        val invoiceAmount = 500000.0

        // Initial state: Unpaid
        var paidAmount = 0.0
        var balance = invoiceAmount - paidAmount
        var status = when {
            paidAmount >= invoiceAmount - 0.01 -> "PAID"
            paidAmount > 0.01 -> "PARTIALLY_PAID"
            else -> "UNPAID"
        }
        assertEquals("UNPAID", status)
        assertEquals(500000.0, balance, 0.01)

        // Payment 1: Rs. 200,000
        paidAmount += 200000.0
        balance = invoiceAmount - paidAmount
        status = when {
            paidAmount >= invoiceAmount - 0.01 -> "PAID"
            paidAmount > 0.01 -> "PARTIALLY_PAID"
            else -> "UNPAID"
        }
        assertEquals("PARTIALLY_PAID", status)
        assertEquals(300000.0, balance, 0.01)

        // Payment 2: Rs. 300,000 (Remaining settlement)
        paidAmount += 300000.0
        balance = invoiceAmount - paidAmount
        status = when {
            paidAmount >= invoiceAmount - 0.01 -> "PAID"
            paidAmount > 0.01 -> "PARTIALLY_PAID"
            else -> "UNPAID"
        }
        assertEquals("PAID", status)
        assertEquals(0.0, balance, 0.01)
    }

    @Test
    fun testUserRolePermissionsMatrix() {
        val owner = UserRole.OWNER
        val accountant = UserRole.ACCOUNTANT
        val yardManager = UserRole.YARD_MANAGER

        // Owner permissions
        assertTrue(owner.canAccessBackups)
        assertTrue(owner.canAccessFinancialReports)
        assertTrue(owner.canCreateTransactions)
        assertTrue(owner.canManageInventory)
        assertTrue(owner.canManageCutting)

        // Accountant permissions
        assertFalse(accountant.canAccessBackups)
        assertTrue(accountant.canAccessFinancialReports)
        assertTrue(accountant.canCreateTransactions)
        assertFalse(accountant.canManageInventory)
        assertFalse(accountant.canManageCutting)

        // Yard Manager permissions
        assertFalse(yardManager.canAccessBackups)
        assertFalse(yardManager.canAccessFinancialReports)
        assertTrue(yardManager.canCreateTransactions)
        assertTrue(yardManager.canManageInventory)
        assertTrue(yardManager.canManageCutting)
    }
}
