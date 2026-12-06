package com.example.data.database

import com.example.data.dao.AccountDao
import com.example.data.dao.AuditDao
import com.example.data.dao.InventoryDao
import com.example.data.dao.TransactionDao
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.AuditLogEntity
import com.example.data.model.CuttingRecordEntity
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.AccountingEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

object InitialDataSeeder {

    suspend fun seedIfEmpty(
        database: SalzaDatabase,
        accountingEngine: AccountingEngine
    ) = withContext(Dispatchers.IO) {
        val accountDao = database.accountDao()
        val transactionDao = database.transactionDao()
        val inventoryDao = database.inventoryDao()
        val auditDao = database.auditDao()
        val slabWidthDao = database.slabWidthDao()

        // Empty master data as requested - users will enter custom widths & colors manually
        if (accountDao.countAccounts() > 0) {
            return@withContext
        }

        // 1. Seed Core System Chart of Accounts (all opening balances 0.0, no sample party accounts)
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
        accountDao.insertAccounts(coreAccounts)

        auditDao.insertLog(
            AuditLogEntity(
                action = "SYSTEM_INITIALIZED",
                details = "Initialized clean production database: Core Chart of Accounts ready with 0.0 balances. Master data lists empty."
            )
        )
    }

    private fun parseDate(str: String): Long {
        return try {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(str)?.time ?: System.currentTimeMillis()
        } catch (e: Exception) {
            System.currentTimeMillis()
        }
    }
}
