package com.example.data.model

import androidx.compose.ui.graphics.Color

enum class UserRole(
    val title: String,
    val subtitle: String,
    val description: String,
    val badgeColor: Long,
    val canAccessBackups: Boolean,
    val canAccessFinancialReports: Boolean,
    val canCreateTransactions: Boolean,
    val canManageInventory: Boolean,
    val canManageCutting: Boolean
) {
    OWNER(
        title = "Owner / Executive",
        subtitle = "Full Administrative & Financial Authority",
        description = "Complete access to P&L, Balance Sheet, Equity, Chart of Accounts, Invoicing, Inventory, Audit Logs & System Backups.",
        badgeColor = 0xFFD4AF37, // Gold
        canAccessBackups = true,
        canAccessFinancialReports = true,
        canCreateTransactions = true,
        canManageInventory = true,
        canManageCutting = true
    ),
    ACCOUNTANT(
        title = "Finance & Accounts",
        subtitle = "Ledgers, Invoicing & Cash Reconciliations",
        description = "Full control over General Ledger, Customer/Supplier Ledgers, Cash & Bank accounts, Multi-Payment Invoicing, and Trial Balance.",
        badgeColor = 0xFF3B82F6, // Blue
        canAccessBackups = false,
        canAccessFinancialReports = true,
        canCreateTransactions = true,
        canManageInventory = false,
        canManageCutting = false
    ),
    YARD_MANAGER(
        title = "Quarry & Yard Operations",
        subtitle = "Raw Blocks, Gang Saw Cutting & Slab Production",
        description = "Manages Yard stock, Dispatches raw blocks to third-party cutters, records gang-saw yields, and updates finished slab inventories.",
        badgeColor = 0xFF10B981, // Emerald Green
        canAccessBackups = false,
        canAccessFinancialReports = false,
        canCreateTransactions = true,
        canManageInventory = true,
        canManageCutting = true
    )
}
