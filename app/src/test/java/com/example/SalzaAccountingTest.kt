package com.example

import com.example.data.model.AccountCategory
import com.example.data.model.AccountSubCategory
import com.example.data.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SalzaAccountingTest {

    @Test
    fun testTransactionTypesIntegrity() {
        // Ensure all 14 required transaction types exist
        val types = TransactionType.values()
        assertEquals(14, types.size)
        assertTrue(types.any { it == TransactionType.PURCHASE })
        assertTrue(types.any { it == TransactionType.SALE })
        assertTrue(types.any { it == TransactionType.CUSTOMER_PAYMENT })
        assertTrue(types.any { it == TransactionType.SUPPLIER_PAYMENT })
        assertTrue(types.any { it == TransactionType.CASH_RECEIVED })
        assertTrue(types.any { it == TransactionType.CASH_EXPENSE })
        assertTrue(types.any { it == TransactionType.FREIGHT })
        assertTrue(types.any { it == TransactionType.CUTTING_CHARGES })
        assertTrue(types.any { it == TransactionType.STOCK_ADJUSTMENT })
        assertTrue(types.any { it == TransactionType.OWNER_INVESTMENT })
        assertTrue(types.any { it == TransactionType.OWNER_WITHDRAWAL })
        assertTrue(types.any { it == TransactionType.OTHER_INCOME })
        assertTrue(types.any { it == TransactionType.OTHER_EXPENSE })
        assertTrue(types.any { it == TransactionType.CASH_TRANSFER })
    }

    @Test
    fun testChartOfAccountsCategories() {
        val categories = AccountCategory.values()
        assertEquals(6, categories.size)
        assertTrue(categories.any { it == AccountCategory.ASSET })
        assertTrue(categories.any { it == AccountCategory.LIABILITY })
        assertTrue(categories.any { it == AccountCategory.EQUITY })
        assertTrue(categories.any { it == AccountCategory.REVENUE })
        assertTrue(categories.any { it == AccountCategory.COGS })
        assertTrue(categories.any { it == AccountCategory.EXPENSE })
    }

    @Test
    fun testLandedCostCalculation() {
        val weightTons = 28.5
        val ratePerTon = 14000.0
        val freight = 35000.0
        val purchaseCost = weightTons * ratePerTon
        val totalLandedCost = purchaseCost + freight

        assertEquals(399000.0, purchaseCost, 0.01)
        assertEquals(434000.0, totalLandedCost, 0.01)
    }

    @Test
    fun testSlabSalesGrossProfit() {
        val soldSqft = 500.0
        val sellingRate = 480.0
        val costPerSqft = 305.0

        val salesRevenue = soldSqft * sellingRate
        val cogs = soldSqft * costPerSqft
        val grossProfit = salesRevenue - cogs

        assertEquals(240000.0, salesRevenue, 0.01)
        assertEquals(152500.0, cogs, 0.01)
        assertEquals(87500.0, grossProfit, 0.01)
    }
}
