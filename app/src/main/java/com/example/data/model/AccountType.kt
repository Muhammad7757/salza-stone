package com.example.data.model

enum class AccountCategory(val displayName: String) {
    ASSET("Assets"),
    LIABILITY("Liabilities"),
    EQUITY("Owner's Equity"),
    REVENUE("Revenue"),
    COGS("Cost of Goods Sold"),
    EXPENSE("Operating Expenses")
}

enum class AccountSubCategory(val displayName: String) {
    CASH("Cash in Hand"),
    BANK("Bank Account"),
    RECEIVABLE("Accounts Receivable"),
    PAYABLE("Accounts Payable"),
    INVENTORY_RAW("Raw Block Inventory"),
    INVENTORY_FINISHED("Finished Slab Inventory"),
    SALES("Sales Revenue"),
    PURCHASES("Raw Block Purchases"),
    CUTTING_EXPENSE("Cutting Charges"),
    TRANSPORT_EXPENSE("Freight / Transport"),
    OPERATING_EXPENSE("Operating Expenses"),
    CAPITAL("Owner Investment"),
    DRAWINGS("Owner Withdrawal")
}

enum class TransactionType(val displayName: String, val code: String) {
    PURCHASE("Purchase", "PUR"),
    SALE("Sale", "SAL"),
    CUSTOMER_PAYMENT("Customer Payment Received", "CPR"),
    SUPPLIER_PAYMENT("Supplier Payment", "SPP"),
    CASH_RECEIVED("Cash Received", "CRV"),
    CASH_EXPENSE("Cash Expense", "CEX"),
    FREIGHT("Freight / Transportation", "FRT"),
    CUTTING_CHARGES("Cutting Charges", "CUT"),
    STOCK_ADJUSTMENT("Stock Adjustment", "ADJ"),
    OWNER_INVESTMENT("Owner Investment", "OIN"),
    OWNER_WITHDRAWAL("Owner Withdrawal", "OWD"),
    OTHER_INCOME("Other Income", "INC"),
    OTHER_EXPENSE("Other Expenses", "OEX"),
    CASH_TRANSFER("Transfer Between Cash Accounts", "TRF")
}

enum class PaymentMethod(val displayName: String) {
    CASH("Cash"),
    BANK_TRANSFER("Bank Transfer"),
    CHEQUE("Cheque"),
    CREDIT("Credit / Payable")
}

object StoneColors {
    val ALL = listOf(
        "Black Marble",
        "Golden Onyx",
        "Ziarat White",
        "Ocean Green",
        "Teakwood",
        "Afghan White",
        "Botocino",
        "Verde Guatemala"
    )
}

enum class CuttingStatus(val displayName: String) {
    RAW("Raw Block in Yard"),
    IN_CUTTING("At Gang Saw"),
    SLICED("Finished & Sliced"),
    ADJUSTED("Adjusted / Sold Raw")
}

enum class SlabStatus(val displayName: String) {
    IN_STOCK("In Stock"),
    PARTIALLY_SOLD("Partially Sold"),
    SOLD_OUT("Sold Out")
}
