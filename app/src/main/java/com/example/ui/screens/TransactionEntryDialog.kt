package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.StoneColorEntity
import com.example.data.model.StoneColors
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.TransactionStagingBundle
import com.example.ui.components.CurrencyText
import com.example.ui.components.DropdownItem
import com.example.ui.components.SmartSearchableDropdown
import com.example.ui.theme.AmberPending
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.GoldDark
import com.example.ui.theme.GoldLight
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.LossRed
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.OnGoldAccent
import com.example.ui.theme.ProfitGreen
import com.example.ui.theme.SkyBlue
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SlabSaleLineItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    var blockNumber: String = "",
    var widthInches: Double = 24.0,
    var lengthInputText: String = "",
    var ratePerSqftText: String = "520"
)

data class LineMatchResult(
    val lineId: String,
    val matchedSlabs: List<FinishedSlabEntity>,
    val unmatchedLengths: List<Double>,
    val totalLineSqft: Double,
    val lineTotalAmount: Double
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TransactionEntryDialog(
    allAccounts: List<AccountEntity>,
    rawBlocks: List<RawBlockEntity>,
    finishedSlabs: List<FinishedSlabEntity> = emptyList(),
    initialType: TransactionType = TransactionType.SALE,
    initialSaleCategory: String = "SLAB_SALE",
    initialBlockNumber: String? = null,
    onDismiss: () -> Unit,
    onSaveTransaction: (TransactionEntity, TransactionStagingBundle) -> Unit,
    onViewInvoice: ((TransactionEntity) -> Unit)? = null,
    masterStoneColors: List<StoneColorEntity> = emptyList(),
    saleMode: String = "DIMENSION"
) {
    val scrollState = rememberScrollState()

    var selectedType by remember { mutableStateOf(initialType) }
    var typeDropdownExpanded by remember { mutableStateOf(false) }

    // Sale Sub-Category: "SLAB_SALE" vs "RAW_BLOCK_SALE"
    var selectedSaleCategory by remember { mutableStateOf(initialSaleCategory) }

    // Payment Mode: "CASH" (Fully Paid), "CREDIT" (Unpaid), "PARTIAL" (Partial Payment)
    var selectedPaymentMode by remember { mutableStateOf("CASH") }

    val currentDateStr = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
    var dateString by remember { mutableStateOf(currentDateStr) }

    // Parties
    var partyName by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }

    // Amounts
    var directAmountText by remember { mutableStateOf("") }
    var paidAmountText by remember { mutableStateOf("") }

    // In-memory staged items created during this dialog session.
    // These are NEVER written to Room until the user explicitly presses Save/Post.
    // Closing, cancelling, or pressing Back discards them immediately.
    val stagedAccounts = remember { mutableStateListOf<AccountEntity>() }
    val stagedStoneColors = remember { mutableStateListOf<StoneColorEntity>() }
    val stagedRawBlocks = remember { mutableStateListOf<RawBlockEntity>() }

    val effectiveAccounts = remember(allAccounts, stagedAccounts.size) {
        (allAccounts + stagedAccounts).distinctBy { it.id }
    }

    val effectiveRawBlocks = remember(rawBlocks, stagedRawBlocks.size) {
        (stagedRawBlocks + rawBlocks)
            .filter { it.cuttingStatus != "REVERSED" && it.purchaseStatus != "REVERSED" }
            .distinctBy { it.blockNumber.trim().uppercase(Locale.US) }
    }

    val allStoneColors = remember(masterStoneColors, stagedStoneColors.size) {
        val masterNames = masterStoneColors.filter { it.isActive }.map { it.name.trim() }
        val stagedNames = stagedStoneColors.filter { it.isActive }.map { it.name.trim() }
        val combined = (masterNames + stagedNames).filter { it.isNotBlank() }
        // Case-insensitive deduplication while preserving original formatting
        val seen = mutableSetOf<String>()
        val distinctList = mutableListOf<String>()
        for (item in combined) {
            val key = item.lowercase(Locale.US).trim()
            if (seen.add(key)) {
                distinctList.add(item.trim())
            }
        }
        distinctList
    }
    var selectedStoneColor by remember {
        mutableStateOf(allStoneColors.firstOrNull() ?: "Black Marble")
    }

    // Block & Slab state
    var blockNumber by remember { mutableStateOf(initialBlockNumber ?: "") }
    var slabId by remember { mutableStateOf("") }
    val selectedSlabIds = remember { mutableStateListOf<String>() }
    var vehicleNumber by remember { mutableStateOf("") }

    var selectedSlabEntity by remember { mutableStateOf<FinishedSlabEntity?>(null) }
    var selectedRawBlockForSale by remember {
        mutableStateOf(rawBlocks.find { it.blockNumber == initialBlockNumber })
    }

    // Quantities & rates
    var weightTonsText by remember {
        mutableStateOf(selectedRawBlockForSale?.weightTons?.toString() ?: "")
    }
    var ratePerTonText by remember { mutableStateOf("") }
    var freightAmountText by remember { mutableStateOf("") }

    var sqftText by remember { mutableStateOf("") }
    var ratePerSqftText by remember { mutableStateOf("") }

    // Cash Accounts (Cash in Hand + Bank Accounts)
    val cashAccounts = effectiveAccounts.filter {
        it.isActive &&
            it.category == AccountCategory.ASSET.name && (
            it.subCategory == AccountSubCategory.CASH.name ||
                it.subCategory == AccountSubCategory.BANK.name ||
                it.partyType == "CASH_HOLDER"
            )
    }

    var selectedCashAccountId by remember {
        mutableStateOf(cashAccounts.firstOrNull()?.id ?: "acc_cash_muhammad")
    }
    var selectedFreightCashAccountId by remember {
        mutableStateOf("")
    }
    var targetCashAccountId by remember {
        mutableStateOf(cashAccounts.getOrNull(1)?.id ?: "acc_cash_salman")
    }
    var notes by remember { mutableStateOf("") }

    // Quick Creation Popups state
    var showQuickCreatePartyDialog by remember { mutableStateOf(false) }
    var pendingPartyInitialName by remember { mutableStateOf("") }

    var showQuickCreateBlockDialog by remember { mutableStateOf(false) }
    var pendingBlockInitialNumber by remember { mutableStateOf("") }

    var showQuickCreateStoneColorDialog by remember { mutableStateOf(false) }
    var pendingStoneColorInitialName by remember { mutableStateOf("") }

    var showQuickCreateCashAccountDialog by remember { mutableStateOf(false) }
    var pendingCashAccountInitialName by remember { mutableStateOf("") }
    var pendingCashAccountIsTarget by remember { mutableStateOf(false) }
    var pendingCashAccountIsFreight by remember { mutableStateOf(false) }

    // Multi-Block Bulk Entry Slab Sale Line Items
    val slabSaleLines = remember {
        mutableStateListOf(
            SlabSaleLineItem(
                blockNumber = initialBlockNumber ?: rawBlocks.firstOrNull()?.blockNumber ?: "",
                widthInches = 24.0,
                lengthInputText = "",
                ratePerSqftText = "520"
            )
        )
    }

    // Additional sale lines when selling multiple finished stock lots in AGGREGATE mode
    val aggExtraLines = remember { mutableStateListOf<AggregateSaleLineInput>() }

    val availableSlabs = remember(finishedSlabs) {
        finishedSlabs.filter { it.status != "REVERSED" && it.availableSqft > 0 }
    }

    val lineMatchResults = remember(
        slabSaleLines.map { Triple(it.blockNumber, it.widthInches, Pair(it.lengthInputText, it.ratePerSqftText)) },
        availableSlabs
    ) {
        val usedSlabIds = mutableSetOf<String>()
        slabSaleLines.map { line ->
            val blockSlabs = availableSlabs.filter {
                it.blockNumber.equals(line.blockNumber.trim(), ignoreCase = true) &&
                        Math.abs(it.widthInches - line.widthInches) < 0.1 &&
                        !usedSlabIds.contains(it.slabId)
            }
            val lengthTokens = line.lengthInputText.split(",", " ", "\n", "\t")
                .mapNotNull { it.trim().toDoubleOrNull() }
                .filter { it > 0 }

            val matchedForLine = mutableListOf<FinishedSlabEntity>()
            val unmatchedForLine = mutableListOf<Double>()

            lengthTokens.forEach { tokenLen ->
                val match = blockSlabs.firstOrNull { slab ->
                    !usedSlabIds.contains(slab.slabId) &&
                            !matchedForLine.contains(slab) &&
                            Math.abs(slab.lengthInches - tokenLen) < 0.1
                }
                if (match != null) {
                    matchedForLine.add(match)
                    usedSlabIds.add(match.slabId)
                } else {
                    unmatchedForLine.add(tokenLen)
                }
            }

            val rate = line.ratePerSqftText.toDoubleOrNull() ?: 0.0
            val lineSqft = matchedForLine.sumOf { it.availableSqft }
            val lineTotal = lineSqft * rate

            LineMatchResult(
                lineId = line.id,
                matchedSlabs = matchedForLine,
                unmatchedLengths = unmatchedForLine,
                totalLineSqft = lineSqft,
                lineTotalAmount = lineTotal
            )
        }
    }

    val totalSlabSaleAmount = lineMatchResults.sumOf { it.lineTotalAmount }
    val totalSlabSaleSqft = lineMatchResults.sumOf { it.totalLineSqft }
    val allMatchedSlabIds = lineMatchResults.flatMap { it.matchedSlabs.map { slab -> slab.slabId } }

    // Automatic Computations
    val hasStoneRateEntered = (ratePerTonText.toDoubleOrNull() ?: 0.0) > 0.0
    val computedPurchaseCost: Double = run {
        val w = weightTonsText.toDoubleOrNull() ?: 0.0
        val r = ratePerTonText.toDoubleOrNull() ?: 0.0
        val f = freightAmountText.toDoubleOrNull() ?: 0.0
        (w * r) + f
    }

    val aggregateSalePreview = remember(
        selectedSlabEntity,
        sqftText,
        ratePerSqftText,
        aggExtraLines.toList(),
        availableSlabs
    ) {
        computeAggregateMultiLineSalePreview(
            primarySlabId = selectedSlabEntity?.slabId.orEmpty(),
            primarySqft = sqftText,
            primaryRate = ratePerSqftText,
            extraLines = aggExtraLines.toList(),
            inStockSlabs = availableSlabs
        )
    }

    val computedSaleAmount: Double = run {
        if (selectedSaleCategory == "RAW_BLOCK_SALE") {
            val w = weightTonsText.toDoubleOrNull() ?: 0.0
            val r = ratePerTonText.toDoubleOrNull() ?: 0.0
            w * r
        } else if (saleMode == "AGGREGATE") {
            aggregateSalePreview.totalAmount
        } else {
            if (totalSlabSaleAmount > 0) totalSlabSaleAmount
            else {
                val s = sqftText.toDoubleOrNull() ?: 0.0
                val r = ratePerSqftText.toDoubleOrNull() ?: 0.0
                s * r
            }
        }
    }

    val effectiveTotalAmount: Double = when (selectedType) {
        TransactionType.PURCHASE -> if (computedPurchaseCost > 0) computedPurchaseCost else directAmountText.toDoubleOrNull() ?: 0.0
        TransactionType.SALE -> if (computedSaleAmount > 0) computedSaleAmount else directAmountText.toDoubleOrNull() ?: 0.0
        else -> directAmountText.toDoubleOrNull() ?: 0.0
    }

    val effectivePaidAmount: Double = when (selectedType) {
        TransactionType.PURCHASE, TransactionType.SALE -> {
            when (selectedPaymentMode) {
                "CASH" -> effectiveTotalAmount
                "CREDIT" -> 0.0
                "PARTIAL" -> (paidAmountText.toDoubleOrNull() ?: 0.0).coerceIn(0.0, effectiveTotalAmount)
                else -> effectiveTotalAmount
            }
        }
        else -> effectiveTotalAmount
    }

    val outstandingAmount: Double = (effectiveTotalAmount - effectivePaidAmount).coerceAtLeast(0.0)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .clip(RoundedCornerShape(20.dp))
                .background(SurfaceDark),
            color = SurfaceDark,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(scrollState)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "New Transaction",
                            color = TextPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Searchable dropdowns with automated ledgers & stock",
                            color = GoldPrimary,
                            fontSize = 11.sp
                        )
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(36.dp).testTag("close_txn_dialog")
                    ) {
                        Icon(imageVector = Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Transaction Type Dropdown
                Text(text = "Transaction Type", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Spacer(modifier = Modifier.height(4.dp))
                ExposedDropdownMenuBox(
                    expanded = typeDropdownExpanded,
                    onExpandedChange = { typeDropdownExpanded = it }
                ) {
                    OutlinedTextField(
                        value = selectedType.displayName,
                        onValueChange = {},
                        readOnly = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = typeDropdownExpanded) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GoldPrimary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        shape = RoundedCornerShape(12.dp)
                    )

                    ExposedDropdownMenu(
                        expanded = typeDropdownExpanded,
                        onDismissRequest = { typeDropdownExpanded = false }
                    ) {
                        TransactionType.values().forEach { type ->
                            DropdownMenuItem(
                                text = { Text(type.displayName) },
                                onClick = {
                                    selectedType = type
                                    typeDropdownExpanded = false
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Date Picker field
                OutlinedTextField(
                    value = dateString,
                    onValueChange = { dateString = it },
                    label = { Text("Date (YYYY-MM-DD)") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    shape = RoundedCornerShape(12.dp),
                    leadingIcon = { Icon(Icons.Default.DateRange, contentDescription = null, tint = GoldPrimary) }
                )

                // -------------------------------------------------------------
                // SALES MODULE: DUAL PATHWAY (SLAB SALE vs RAW BLOCK SALE)
                // -------------------------------------------------------------
                if (selectedType == TransactionType.SALE) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Sale Category Selection",
                        color = GoldLight,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Option A: Slab Sale
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    selectedSaleCategory = "SLAB_SALE"
                                },
                            color = if (selectedSaleCategory == "SLAB_SALE") GoldPrimary else SurfaceElevated,
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (selectedSaleCategory == "SLAB_SALE") GoldPrimary else BorderSubtle
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Layers,
                                    contentDescription = null,
                                    tint = if (selectedSaleCategory == "SLAB_SALE") OnGoldAccent else GoldPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "A. Slab Sale",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (selectedSaleCategory == "SLAB_SALE") OnGoldAccent else TextPrimary
                                )
                            }
                        }

                        // Option B: Raw Block Sale
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    selectedSaleCategory = "RAW_BLOCK_SALE"
                                },
                            color = if (selectedSaleCategory == "RAW_BLOCK_SALE") GoldPrimary else SurfaceElevated,
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (selectedSaleCategory == "RAW_BLOCK_SALE") GoldPrimary else BorderSubtle
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Inventory2,
                                    contentDescription = null,
                                    tint = if (selectedSaleCategory == "RAW_BLOCK_SALE") OnGoldAccent else GoldPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "B. Raw Block Sale",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (selectedSaleCategory == "RAW_BLOCK_SALE") OnGoldAccent else TextPrimary
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 1. SMART SEARCHABLE DROPDOWN FOR PARTY (Customer / Supplier / Payee)
                val partyLabel = when (selectedType) {
                    TransactionType.PURCHASE, TransactionType.SUPPLIER_PAYMENT -> "Supplier"
                    TransactionType.SALE, TransactionType.CUSTOMER_PAYMENT -> "Customer"
                    TransactionType.CASH_EXPENSE -> "Expense Category / Payee"
                    TransactionType.CUTTING_CHARGES -> "Cutter / Gang Saw"
                    else -> "Party / Beneficiary"
                }

                val relevantAccounts = when (selectedType) {
                    TransactionType.PURCHASE, TransactionType.SUPPLIER_PAYMENT -> {
                        effectiveAccounts.filter { it.subCategory == AccountSubCategory.PAYABLE.name || it.partyType == "SUPPLIER" || it.id.startsWith("acc_supp_") }
                    }
                    TransactionType.SALE, TransactionType.CUSTOMER_PAYMENT -> {
                        effectiveAccounts.filter { it.subCategory == AccountSubCategory.RECEIVABLE.name || it.partyType == "CUSTOMER" || it.id.startsWith("acc_cust_") }
                    }
                    TransactionType.CASH_EXPENSE -> {
                        effectiveAccounts.filter { it.category == AccountCategory.EXPENSE.name }
                    }
                    else -> effectiveAccounts
                }

                val partyDropdownItems = relevantAccounts.map { acc ->
                    DropdownItem(
                        id = acc.name.replace("– Supplier Payable", "").replace("– Customer Receivable", "").replace("Expense", "").trim(),
                        title = acc.name.replace("– Supplier Payable", "").replace("– Customer Receivable", "").replace("Expense", "").trim(),
                        subtitle = "${acc.code} • ${acc.category}",
                        icon = Icons.Default.Person
                    )
                }.distinctBy { it.title }

                SmartSearchableDropdown(
                    label = partyLabel,
                    selectedValue = partyName,
                    items = partyDropdownItems,
                    onItemSelected = { item -> partyName = item.title },
                    placeholder = "Search or select $partyLabel...",
                    leadIcon = Icons.Default.Person,
                    allowQuickCreate = true,
                    quickCreateLabelPrefix = "Add $partyLabel",
                    onQuickCreate = { typedName ->
                        pendingPartyInitialName = typedName
                        showQuickCreatePartyDialog = true
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                // -------------------------------------------------------------
                // FIELDS FOR OPTION A: SLAB SALE (AGGREGATE SQFT vs MULTI-BLOCK DIMENSION)
                // -------------------------------------------------------------
                if (selectedType == TransactionType.SALE && selectedSaleCategory == "SLAB_SALE") {
                    Spacer(modifier = Modifier.height(14.dp))

                    if (saleMode == "AGGREGATE") {
                        Text(
                            text = "Aggregate Sqft Slab Sale",
                            color = GoldLight,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Select finished stock lot, enter total sqft sold & rate per sqft. Use + Add Line for multiple stock lots in one bill.",
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        val sortedAggLots = remember(availableSlabs) {
                            availableSlabs.sortedWith(
                                compareByDescending<FinishedSlabEntity> { it.widthInches <= 0.0 || it.lengthInches <= 0.0 }
                                    .thenByDescending { it.availableSqft }
                            )
                        }

                        val line1OtherSelected = collectOtherSelectedAggregateSlabIds(
                            primarySlabId = selectedSlabEntity?.slabId.orEmpty(),
                            extraLines = aggExtraLines.toList(),
                            excludeLineId = "line_1"
                        )
                        val line1SelectableLots = getSelectableSlabsForAggregateLine(
                            inStockSlabs = sortedAggLots,
                            currentSlabId = selectedSlabEntity?.slabId.orEmpty(),
                            otherSelectedUpperIds = line1OtherSelected
                        )

                        val stockDropdownItems = line1SelectableLots.map { s ->
                            val isAggLot = s.widthInches <= 0.0 || s.lengthInches <= 0.0
                            val sizeDesc = if (isAggLot) {
                                "${s.quantityPieces} pcs (Aggregate Lot)"
                            } else {
                                "${s.widthInches.toInt()}\" × ${s.lengthInches.toInt()}\" (${s.quantityPieces} pc)"
                            }
                            DropdownItem(
                                id = s.slabId,
                                title = "Block #${s.blockNumber} • ${s.stoneColor} (${s.slabId})",
                                subtitle = "$sizeDesc • ${String.format(Locale.US, "%.1f", s.availableSqft)} sqft avail • Cost: Rs. ${String.format(Locale.US, "%.0f", s.costPerSqft)}/s",
                                badge = "${String.format(Locale.US, "%.1f", s.availableSqft)} sqft",
                                icon = Icons.Default.Layers
                            )
                        }

                        SmartSearchableDropdown(
                            label = if (aggExtraLines.isEmpty()) "Select Finished Stock Lot" else "Line #1 — Finished Stock Lot",
                            selectedValue = selectedSlabEntity?.slabId ?: "",
                            items = stockDropdownItems,
                            onItemSelected = { item ->
                                val chosen = sortedAggLots.find { it.slabId == item.id }
                                selectedSlabEntity = chosen
                                if (chosen != null) {
                                    slabId = chosen.slabId
                                    blockNumber = chosen.blockNumber
                                    selectedStoneColor = chosen.stoneColor
                                    if (ratePerSqftText.isBlank()) {
                                        ratePerSqftText = if (chosen.sellingRatePerSqft > 0) {
                                            String.format(Locale.US, "%.0f", chosen.sellingRatePerSqft)
                                        } else {
                                            "520"
                                        }
                                    }
                                }
                            },
                            placeholder = if (sortedAggLots.isEmpty()) "No finished slabs in stock" else "Search finished stock by block or color...",
                            leadIcon = Icons.Default.Layers,
                            allowQuickCreate = false,
                            modifier = Modifier.fillMaxWidth().testTag("agg_sale_stock_dropdown")
                        )

                        val enteredAggSqft = sqftText.toDoubleOrNull() ?: 0.0
                        val enteredAggRate = ratePerSqftText.toDoubleOrNull() ?: 0.0
                        selectedSlabEntity?.let { lot ->
                            Spacer(modifier = Modifier.height(10.dp))
                            val estCogs = enteredAggSqft * lot.costPerSqft
                            val estRevenue = enteredAggSqft * enteredAggRate
                            val estMargin = estRevenue - estCogs
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(containerColor = SurfaceElevated),
                                border = androidx.compose.foundation.BorderStroke(1.dp, GoldPrimary.copy(alpha = 0.4f))
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Stock: ${lot.slabId}",
                                            color = GoldPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${lot.quantityPieces} pcs • ${String.format(Locale.US, "%.1f", lot.availableSqft)} sqft Ready",
                                            color = ProfitGreen,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Block #${lot.blockNumber} (${lot.stoneColor}) • Cost: Rs. ${String.format(Locale.US, "%.1f", lot.costPerSqft)}/sqft",
                                            color = TextSecondary,
                                            fontSize = 11.sp,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(
                                            onClick = { sqftText = String.format(Locale.US, "%.2f", lot.availableSqft).trimEnd('0').trimEnd('.') },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                            modifier = Modifier.heightIn(min = 36.dp)
                                        ) {
                                            Text("Sell All", color = GoldLight, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    if (enteredAggSqft > 0.0 && enteredAggSqft <= lot.availableSqft + 0.01) {
                                        HorizontalDivider(color = BorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "Est. COGS: Rs. ${String.format(Locale.US, "%,.0f", estCogs)}",
                                                color = TextMuted,
                                                fontSize = 11.sp
                                            )
                                            Text(
                                                text = "Est. Profit: Rs. ${String.format(Locale.US, "%,.0f", estMargin)}",
                                                color = if (estMargin >= 0) ProfitGreen else LossRed,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = sqftText,
                                onValueChange = { sqftText = it },
                                label = { Text(if (aggExtraLines.isEmpty()) "Total Sqft Sold" else "Line #1 Sqft", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                placeholder = { Text("e.g. 350") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f).testTag("agg_sale_sqft_input"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = GoldPrimary,
                                    unfocusedBorderColor = BorderSubtle,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                ),
                                shape = RoundedCornerShape(12.dp)
                            )

                            OutlinedTextField(
                                value = ratePerSqftText,
                                onValueChange = { ratePerSqftText = it },
                                label = { Text("Rate / Sqft (Rs.)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                placeholder = { Text("e.g. 520") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f).testTag("agg_sale_rate_input"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = GoldPrimary,
                                    unfocusedBorderColor = BorderSubtle,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                ),
                                shape = RoundedCornerShape(12.dp)
                            )
                        }

                        if (selectedSlabEntity != null && enteredAggSqft > (selectedSlabEntity?.availableSqft ?: 0.0) + 0.01) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Entered sqft (${String.format(Locale.US, "%.1f", enteredAggSqft)}) exceeds available stock (${String.format(Locale.US, "%.1f", selectedSlabEntity?.availableSqft ?: 0.0)} sqft).",
                                color = LossRed,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.testTag("agg_sale_stock_error")
                            )
                        }

                        // Additional finished stock sale lines added via "+ Add Line"
                        aggExtraLines.forEachIndexed { extraIdx, extraLine ->
                            Spacer(modifier = Modifier.height(10.dp))
                            val otherUpperIds = collectOtherSelectedAggregateSlabIds(
                                primarySlabId = selectedSlabEntity?.slabId.orEmpty(),
                                extraLines = aggExtraLines.toList(),
                                excludeLineId = extraLine.id
                            )
                            val lineSelectableLots = getSelectableSlabsForAggregateLine(
                                inStockSlabs = sortedAggLots,
                                currentSlabId = extraLine.slabId,
                                otherSelectedUpperIds = otherUpperIds
                            )
                            val lineDropdownItems = lineSelectableLots.map { s ->
                                val isAggLot = s.widthInches <= 0.0 || s.lengthInches <= 0.0
                                val sizeDesc = if (isAggLot) {
                                    "${s.quantityPieces} pcs (Aggregate Lot)"
                                } else {
                                    "${s.widthInches.toInt()}\" × ${s.lengthInches.toInt()}\" (${s.quantityPieces} pc)"
                                }
                                DropdownItem(
                                    id = s.slabId,
                                    title = "Block #${s.blockNumber} • ${s.stoneColor} (${s.slabId})",
                                    subtitle = "$sizeDesc • ${String.format(Locale.US, "%.1f", s.availableSqft)} sqft avail • Cost: Rs. ${String.format(Locale.US, "%.0f", s.costPerSqft)}/s",
                                    badge = "${String.format(Locale.US, "%.1f", s.availableSqft)} sqft",
                                    icon = Icons.Default.Layers
                                )
                            }
                            val lineSlab = sortedAggLots.firstOrNull {
                                it.slabId.equals(extraLine.slabId.trim(), ignoreCase = true)
                            }
                            val lineSqft = extraLine.sqftText.toDoubleOrNull() ?: 0.0
                            val lineRate = extraLine.ratePerSqftText.toDoubleOrNull() ?: 0.0
                            val lineAmount = (if (lineSlab != null) lineSqft.coerceAtMost(lineSlab.availableSqft) else 0.0).coerceAtLeast(0.0) * lineRate.coerceAtLeast(0.0)

                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("agg_sale_extra_line_card_$extraIdx"),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                                border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Default.Layers, contentDescription = null, tint = GoldPrimary, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "Line #${extraIdx + 2}",
                                                color = GoldLight,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        TextButton(
                                            onClick = { aggExtraLines.removeAt(extraIdx) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("agg_remove_sale_line_btn_$extraIdx")
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = "Remove Line", tint = LossRed, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Remove Line", color = LossRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }

                                    SmartSearchableDropdown(
                                        label = "Line #${extraIdx + 2} — Finished Stock Lot",
                                        selectedValue = extraLine.slabId,
                                        items = lineDropdownItems,
                                        onItemSelected = { item ->
                                            val chosen = sortedAggLots.firstOrNull { it.slabId == item.id }
                                            val defaultRate = if (extraLine.ratePerSqftText.isBlank() && chosen != null) {
                                                if (chosen.sellingRatePerSqft > 0) {
                                                    String.format(Locale.US, "%.0f", chosen.sellingRatePerSqft)
                                                } else {
                                                    "520"
                                                }
                                            } else extraLine.ratePerSqftText
                                            aggExtraLines[extraIdx] = extraLine.copy(
                                                slabId = item.id,
                                                ratePerSqftText = defaultRate
                                            )
                                        },
                                        placeholder = "Select another finished stock lot...",
                                        leadIcon = Icons.Default.Layers,
                                        allowQuickCreate = false,
                                        selectorTestTag = "agg_sale_extra_stock_dropdown_$extraIdx",
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    if (lineSlab != null) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Avail: ${String.format(Locale.US, "%.1f", lineSlab.availableSqft)} sqft (${lineSlab.quantityPieces} pcs) • Cost Rs. ${String.format(Locale.US, "%.0f", lineSlab.costPerSqft)}/s",
                                                color = ProfitGreen,
                                                fontSize = 11.sp,
                                                modifier = Modifier.weight(1f)
                                            )
                                            TextButton(
                                                onClick = {
                                                    val maxText = String.format(Locale.US, "%.2f", lineSlab.availableSqft).trimEnd('0').trimEnd('.')
                                                    aggExtraLines[extraIdx] = extraLine.copy(sqftText = maxText)
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                                modifier = Modifier.heightIn(min = 36.dp)
                                            ) {
                                                Text("Sell All", color = GoldLight, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = extraLine.sqftText,
                                            onValueChange = { updated ->
                                                aggExtraLines[extraIdx] = extraLine.copy(sqftText = updated)
                                            },
                                            label = { Text("Sale Sqft", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            placeholder = { Text("e.g. 150") },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("agg_sale_extra_sqft_input_$extraIdx"),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = GoldPrimary,
                                                unfocusedBorderColor = BorderSubtle,
                                                focusedTextColor = TextPrimary,
                                                unfocusedTextColor = TextPrimary
                                            ),
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        OutlinedTextField(
                                            value = extraLine.ratePerSqftText,
                                            onValueChange = { updated ->
                                                aggExtraLines[extraIdx] = extraLine.copy(ratePerSqftText = updated)
                                            },
                                            label = { Text("Rate / Sqft", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            placeholder = { Text("e.g. 540") },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("agg_sale_extra_rate_input_$extraIdx"),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = GoldPrimary,
                                                unfocusedBorderColor = BorderSubtle,
                                                focusedTextColor = TextPrimary,
                                                unfocusedTextColor = TextPrimary
                                            ),
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                    }

                                    if (lineSlab != null && lineSqft > lineSlab.availableSqft + 0.01) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = "Entered sqft (${String.format(Locale.US, "%.1f", lineSqft)}) exceeds available stock (${String.format(Locale.US, "%.1f", lineSlab.availableSqft)} sqft).",
                                            color = LossRed,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.testTag("agg_sale_extra_stock_error_$extraIdx")
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Line #${extraIdx + 2} Amount:",
                                            color = TextSecondary,
                                            fontSize = 11.sp
                                        )
                                        CurrencyText(
                                            amount = lineAmount,
                                            color = GoldPrimary,
                                            fontSize = 13,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.testTag("agg_sale_extra_amount_$extraIdx")
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        val canAddAnotherAggLine = hasUnselectedAggregateStockLot(
                            inStockSlabs = sortedAggLots,
                            primarySlabId = selectedSlabEntity?.slabId.orEmpty(),
                            extraLines = aggExtraLines.toList()
                        )
                        OutlinedButton(
                            onClick = { aggExtraLines.add(AggregateSaleLineInput()) },
                            enabled = canAddAnotherAggLine,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("agg_add_sale_line_btn"),
                            shape = RoundedCornerShape(10.dp),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (canAddAnotherAggLine) GoldPrimary.copy(alpha = 0.7f) else BorderSubtle
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Add another finished stock line",
                                tint = if (canAddAnotherAggLine) GoldPrimary else TextMuted,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (canAddAnotherAggLine) "+ Add Line (Another Stock Lot)" else "All Available Stock Lots Selected",
                                color = if (canAddAnotherAggLine) GoldPrimary else TextMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (aggExtraLines.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("agg_multi_line_summary"),
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(containerColor = SurfaceElevated),
                                border = androidx.compose.foundation.BorderStroke(1.dp, GoldPrimary.copy(alpha = 0.5f))
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Combined Multi-Line Total (${1 + aggExtraLines.size} Lots)",
                                            color = GoldLight,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "${String.format(Locale.US, "%.1f", aggregateSalePreview.totalSqft)} Sqft",
                                            color = SkyBlue,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "Avg Rate: Rs. ${String.format(Locale.US, "%,.0f", aggregateSalePreview.weightedRatePerSqft)}/sqft",
                                            color = TextSecondary,
                                            fontSize = 11.sp
                                        )
                                        val estCombinedProfit = aggregateSalePreview.totalAmount - aggregateSalePreview.totalCogs
                                        Text(
                                            text = "Est. Profit: Rs. ${String.format(Locale.US, "%,.0f", estCombinedProfit)}",
                                            color = if (estCombinedProfit >= 0) ProfitGreen else LossRed,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Grand Total Bill:",
                                            color = TextPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        CurrencyText(
                                            amount = aggregateSalePreview.totalAmount,
                                            color = GoldPrimary,
                                            fontSize = 15,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                    val blocksWithAvailableSlabs = remember(availableSlabs) {
                        availableSlabs.map { it.blockNumber }.distinct().sorted()
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Multi-Block Slab Bulk Sales",
                                color = GoldLight,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Add lines: Block # + Width + Bulk Lengths (e.g. 78, 98, 45, 65)",
                                color = TextMuted,
                                fontSize = 11.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    val standardWidths = listOf(12.0, 18.0, 24.0, 30.0, 36.0, 42.0, 48.0, 60.0, 72.0)

                    slabSaleLines.forEachIndexed { index, line ->
                        val result = lineMatchResults.getOrNull(index)

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                            border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.Layers, contentDescription = null, tint = GoldPrimary, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Line #${index + 1}",
                                            color = GoldPrimary,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp
                                        )
                                    }

                                    if (slabSaleLines.size > 1) {
                                        IconButton(
                                            onClick = { slabSaleLines.removeAt(index) },
                                            modifier = Modifier.size(24.dp)
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = "Remove Line", tint = LossRed, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                // Block selection dropdown
                                val blockDropdownItems = blocksWithAvailableSlabs.map { bNum ->
                                    val count = availableSlabs.count { it.blockNumber == bNum }
                                    val sqft = availableSlabs.filter { it.blockNumber == bNum }.sumOf { it.availableSqft }
                                    DropdownItem(
                                        id = bNum,
                                        title = "Block #$bNum",
                                        subtitle = "$count slabs • ${String.format(Locale.US, "%,.1f", sqft)} sqft available",
                                        badge = "$count slabs",
                                        icon = Icons.Default.GridOn
                                    )
                                }

                                SmartSearchableDropdown(
                                    label = "Block Number",
                                    selectedValue = line.blockNumber,
                                    items = blockDropdownItems,
                                    onItemSelected = { item ->
                                        slabSaleLines[index] = line.copy(blockNumber = item.id)
                                    },
                                    placeholder = if (blocksWithAvailableSlabs.isEmpty()) "No slabs in stock" else "Search block number...",
                                    leadIcon = Icons.Default.GridOn,
                                    allowQuickCreate = false,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Spacer(modifier = Modifier.height(8.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // Width Dropdown
                                    var widthDropdownExpanded by remember { mutableStateOf(false) }
                                    ExposedDropdownMenuBox(
                                        expanded = widthDropdownExpanded,
                                        onExpandedChange = { widthDropdownExpanded = it },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        OutlinedTextField(
                                            value = "${if (line.widthInches == line.widthInches.toInt().toDouble()) line.widthInches.toInt().toString() else line.widthInches.toString()}\" Width",
                                            onValueChange = {},
                                            readOnly = true,
                                            label = { Text("Standard Width") },
                                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = widthDropdownExpanded) },
                                            modifier = Modifier.menuAnchor().fillMaxWidth(),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = GoldPrimary,
                                                unfocusedBorderColor = BorderSubtle,
                                                focusedTextColor = TextPrimary,
                                                unfocusedTextColor = TextPrimary
                                            ),
                                            shape = RoundedCornerShape(12.dp)
                                        )

                                        ExposedDropdownMenu(
                                            expanded = widthDropdownExpanded,
                                            onDismissRequest = { widthDropdownExpanded = false }
                                        ) {
                                            standardWidths.forEach { w ->
                                                val label = if (w == w.toInt().toDouble()) "${w.toInt()}\" Width" else "$w\" Width"
                                                DropdownMenuItem(
                                                    text = { Text(label) },
                                                    onClick = {
                                                        slabSaleLines[index] = line.copy(widthInches = w)
                                                        widthDropdownExpanded = false
                                                    }
                                                )
                                            }
                                        }
                                    }

                                    // Rate per Sqft
                                    OutlinedTextField(
                                        value = line.ratePerSqftText,
                                        onValueChange = { newRate ->
                                            slabSaleLines[index] = line.copy(ratePerSqftText = newRate)
                                        },
                                        label = { Text("Rate / Sqft (Rs.)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.weight(1f),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = GoldPrimary,
                                            unfocusedBorderColor = BorderSubtle,
                                            focusedTextColor = TextPrimary,
                                            unfocusedTextColor = TextPrimary
                                        ),
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                // Bulk Lengths Entry
                                OutlinedTextField(
                                    value = line.lengthInputText,
                                    onValueChange = { newText ->
                                        slabSaleLines[index] = line.copy(lengthInputText = newText)
                                    },
                                    label = { Text("Bulk Slab Lengths (inches)") },
                                    placeholder = { Text("e.g. 78, 98, 45, 65") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().testTag("bulk_lengths_input_${index}"),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = GoldPrimary,
                                        unfocusedBorderColor = BorderSubtle,
                                        focusedTextColor = TextPrimary,
                                        unfocusedTextColor = TextPrimary
                                    ),
                                    shape = RoundedCornerShape(12.dp)
                                )

                                // Realtime matched chips and warning badges
                                result?.let { res ->
                                    if (res.matchedSlabs.isNotEmpty() || res.unmatchedLengths.isNotEmpty()) {
                                        Spacer(modifier = Modifier.height(8.dp))

                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            // Matched slabs (Green)
                                            res.matchedSlabs.forEach { slab ->
                                                val lenLabel = if (slab.lengthInches == slab.lengthInches.toInt().toDouble()) "${slab.lengthInches.toInt()}\"" else "${slab.lengthInches}\""
                                                Surface(
                                                    color = ProfitGreen.copy(alpha = 0.15f),
                                                    border = androidx.compose.foundation.BorderStroke(1.dp, ProfitGreen),
                                                    shape = RoundedCornerShape(6.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Icon(Icons.Default.Check, contentDescription = null, tint = ProfitGreen, modifier = Modifier.size(12.dp))
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text(
                                                            text = "L: $lenLabel (${String.format(Locale.US, "%.1f", slab.availableSqft)} s)",
                                                            color = ProfitGreen,
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    }
                                                }
                                            }

                                            // Unmatched lengths (Warning Badges)
                                            res.unmatchedLengths.forEach { unmatch ->
                                                val lenLabel = if (unmatch == unmatch.toInt().toDouble()) "${unmatch.toInt()}\"" else "$unmatch\""
                                                Surface(
                                                    color = LossRed.copy(alpha = 0.15f),
                                                    border = androidx.compose.foundation.BorderStroke(1.dp, LossRed),
                                                    shape = RoundedCornerShape(6.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Icon(Icons.Default.Warning, contentDescription = null, tint = LossRed, modifier = Modifier.size(12.dp))
                                                        Spacer(modifier = Modifier.width(4.dp))
                                                        Text(
                                                            text = "$lenLabel - Not in stock",
                                                            color = LossRed,
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Line total bar
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(SurfaceElevated)
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Matched: ${res.matchedSlabs.size} slabs • ${String.format(Locale.US, "%.1f", res.totalLineSqft)} Sqft",
                                            color = TextSecondary,
                                            fontSize = 11.sp
                                        )
                                        CurrencyText(amount = res.lineTotalAmount, color = GoldPrimary, fontSize = 13, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Add line item button
                    TextButton(
                        onClick = {
                            val lastBlock = slabSaleLines.lastOrNull()?.blockNumber ?: ""
                            val lastRate = slabSaleLines.lastOrNull()?.ratePerSqftText ?: "520"
                            slabSaleLines.add(
                                SlabSaleLineItem(
                                    blockNumber = lastBlock,
                                    widthInches = 24.0,
                                    lengthInputText = "",
                                    ratePerSqftText = lastRate
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth().testTag("add_slab_sale_line_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = GoldPrimary, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("+ Add Line Item (Different Block / Width)", color = GoldPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }

                    // Grand Invoice Preview Card
                    if (allMatchedSlabIds.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceElevated),
                            border = androidx.compose.foundation.BorderStroke(1.dp, GoldPrimary.copy(alpha = 0.4f))
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text("Invoice Slabs Summary Preview", color = GoldPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        Text("${slabSaleLines.size} Sale Line Items • ${allMatchedSlabIds.size} Total Matched Slabs", color = TextSecondary, fontSize = 11.sp)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text("${String.format(Locale.US, "%.1f", totalSlabSaleSqft)} Sqft Total", color = ProfitGreen, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        CurrencyText(amount = totalSlabSaleAmount, color = GoldPrimary, fontSize = 15, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                    }
                }

                // -------------------------------------------------------------
                // FIELDS FOR OPTION B: RAW BLOCK SALE
                // -------------------------------------------------------------
                if (selectedType == TransactionType.SALE && selectedSaleCategory == "RAW_BLOCK_SALE") {
                    Spacer(modifier = Modifier.height(12.dp))

                    val rawBlockInventory = rawBlocks.filter { it.cuttingStatus == "RAW" && it.purchaseStatus != "REVERSED" }
                    val rawBlockItems = rawBlockInventory.map { blk ->
                        DropdownItem(
                            id = blk.blockNumber,
                            title = "Block #${blk.blockNumber}",
                            subtitle = "${blk.stoneColor} • ${String.format(Locale.US, "%.1f", blk.weightTons)}T • Cost: Rs. ${String.format(Locale.US, "%,.0f", blk.totalLandedCost)}",
                            badge = "${String.format(Locale.US, "%.1f", blk.weightTons)} Tons",
                            icon = Icons.Default.GridOn
                        )
                    }

                    SmartSearchableDropdown(
                        label = "Select Available Raw Block",
                        selectedValue = blockNumber,
                        items = rawBlockItems,
                        onItemSelected = { item ->
                            blockNumber = item.id
                            val foundBlock = rawBlocks.find { it.blockNumber == item.id }
                            selectedRawBlockForSale = foundBlock
                            if (foundBlock != null) {
                                selectedStoneColor = foundBlock.stoneColor
                                weightTonsText = foundBlock.weightTons.toString()
                                slabId = ""
                            }
                        },
                        placeholder = if (rawBlockInventory.isEmpty()) "No raw blocks currently in stock" else "Search available block from inventory...",
                        leadIcon = Icons.Default.GridOn,
                        allowQuickCreate = false,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Auto-loaded Block Details Card
                    selectedRawBlockForSale?.let { blk ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceElevated)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Block #${blk.blockNumber} Details",
                                        color = GoldPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = blk.stoneColor,
                                        color = SkyBlue,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Weight: ${String.format(Locale.US, "%.2f", blk.weightTons)} Tons",
                                        color = TextSecondary,
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        text = if (blk.purchaseStatus == "PENDING_RATE") {
                                            "Provisional Freight: Rs. ${String.format(Locale.US, "%,.0f", blk.totalLandedCost)}"
                                        } else {
                                            "Landed Cost: Rs. ${String.format(Locale.US, "%,.0f", blk.totalLandedCost)}"
                                        },
                                        color = if (blk.purchaseStatus == "PENDING_RATE") AmberPending else GoldLight,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                if (blk.purchaseStatus == "PENDING_RATE") {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "RATE PENDING — Stone rate not finalized yet; profit/cost will be provisional until rate finalization.",
                                        color = AmberPending,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                if (!blk.supplierName.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = "Original Supplier: ${blk.supplierName}",
                                        color = TextMuted,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = weightTonsText,
                            onValueChange = { weightTonsText = it },
                            label = { Text("Weight (Tons)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = GoldPrimary,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            shape = RoundedCornerShape(12.dp)
                        )

                        OutlinedTextField(
                            value = ratePerTonText,
                            onValueChange = { ratePerTonText = it },
                            label = { Text("Selling Rate / Ton (Rs.)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = GoldPrimary,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                }

                // -------------------------------------------------------------
                // FIELDS FOR PURCHASE OR CUTTING CHARGES
                // -------------------------------------------------------------
                if (selectedType == TransactionType.PURCHASE || selectedType == TransactionType.CUTTING_CHARGES) {
                    Spacer(modifier = Modifier.height(12.dp))

                    val stoneItems = allStoneColors.map { color ->
                        DropdownItem(id = color, title = color, icon = Icons.Default.Palette)
                    }
                    SmartSearchableDropdown(
                        label = "Stone Variety / Color",
                        selectedValue = selectedStoneColor,
                        items = stoneItems,
                        onItemSelected = { item -> selectedStoneColor = item.title },
                        placeholder = "Search stone color...",
                        leadIcon = Icons.Default.Palette,
                        allowQuickCreate = true,
                        quickCreateLabelPrefix = "Add Color",
                        onQuickCreate = { typedColor ->
                            pendingStoneColorInitialName = typedColor
                            showQuickCreateStoneColorDialog = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    val blockItems = effectiveRawBlocks.map { blk ->
                        val isStaged = stagedRawBlocks.any { it.blockNumber.equals(blk.blockNumber, ignoreCase = true) }
                        DropdownItem(
                            id = blk.blockNumber,
                            title = blk.blockNumber,
                            subtitle = "${blk.stoneColor} • ${String.format(Locale.US, "%.1f", blk.weightTons)}T • ${if (isStaged) "Staged until Save" else blk.cuttingStatus}",
                            badge = if (isStaged) "STAGED" else blk.cuttingStatus,
                            icon = Icons.Default.GridOn
                        )
                    }

                    SmartSearchableDropdown(
                        label = "Block Number",
                        selectedValue = blockNumber,
                        items = blockItems,
                        onItemSelected = { item ->
                            blockNumber = item.id
                            val found = effectiveRawBlocks.find { it.blockNumber == item.id }
                            if (found != null) {
                                selectedStoneColor = found.stoneColor
                                if (vehicleNumber.isBlank()) vehicleNumber = found.vehicleNumber
                            }
                        },
                        placeholder = "Search existing block or create new...",
                        leadIcon = Icons.Default.GridOn,
                        allowQuickCreate = true,
                        quickCreateLabelPrefix = "Create Block",
                        onQuickCreate = { typedBlockNum ->
                            pendingBlockInitialNumber = typedBlockNum
                            showQuickCreateBlockDialog = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (blockNumber.isNotBlank() && stagedRawBlocks.any { it.blockNumber.equals(blockNumber.trim(), ignoreCase = true) }) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Block #${blockNumber.trim()} is staged in draft only — inventory updates when Save Purchase is pressed.",
                            color = GoldLight,
                            fontSize = 11.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    if (selectedType == TransactionType.PURCHASE) {
                        OutlinedTextField(
                            value = vehicleNumber,
                            onValueChange = { vehicleNumber = it },
                            label = { Text("Vehicle # (e.g. TL-4821)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = GoldPrimary,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            shape = RoundedCornerShape(12.dp)
                        )

                        Spacer(modifier = Modifier.height(12.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = weightTonsText,
                                onValueChange = { weightTonsText = it },
                                label = { Text("Weight (Tons)", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = GoldPrimary,
                                    unfocusedBorderColor = BorderSubtle,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                ),
                                shape = RoundedCornerShape(12.dp)
                            )

                            OutlinedTextField(
                                value = ratePerTonText,
                                onValueChange = { ratePerTonText = it },
                                label = { Text("Rate / Ton", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = GoldPrimary,
                                    unfocusedBorderColor = BorderSubtle,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                ),
                                shape = RoundedCornerShape(12.dp)
                            )

                            OutlinedTextField(
                                value = freightAmountText,
                                onValueChange = { freightAmountText = it },
                                label = { Text("Freight", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = GoldPrimary,
                                    unfocusedBorderColor = BorderSubtle,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                ),
                                shape = RoundedCornerShape(12.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Mandatory Paid From Cash/Bank Dropdown for Freight (Always Paid Immediately)
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                            border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Freight Payment",
                                        color = GoldLight,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Surface(
                                        color = ProfitGreen.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = "PAID IMMEDIATELY",
                                            color = ProfitGreen,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Recorded as Freight Expense & deducted from selected account (no Unpaid / Freight Payable).",
                                    color = TextMuted,
                                    fontSize = 11.sp
                                )
                                Spacer(modifier = Modifier.height(8.dp))

                                val paidFromDropdownItems = cashAccounts.map { acc ->
                                    val isBank = acc.subCategory == AccountSubCategory.BANK.name || acc.id.contains("bank", ignoreCase = true)
                                    DropdownItem(
                                        id = acc.id,
                                        title = acc.name,
                                        subtitle = "Code: ${acc.code} • ${if (isBank) "Bank Account" else "Cash in Hand"}",
                                        badge = if (isBank) "Bank Account" else "Cash in Hand",
                                        icon = if (isBank) Icons.Default.AccountBalance else Icons.Default.Payments
                                    )
                                }

                                SmartSearchableDropdown(
                                    label = "Paid From (Cash / Bank) *",
                                    selectedValue = selectedFreightCashAccountId,
                                    items = paidFromDropdownItems,
                                    onItemSelected = { item -> selectedFreightCashAccountId = item.id },
                                    placeholder = "Select Cash in Hand or Bank Account...",
                                    leadIcon = Icons.Default.Payments,
                                    allowQuickCreate = true,
                                    quickCreateLabelPrefix = "Add Bank/Cash Account",
                                    onQuickCreate = { typedName ->
                                        pendingCashAccountInitialName = typedName
                                        pendingCashAccountIsTarget = false
                                        pendingCashAccountIsFreight = true
                                        showQuickCreateCashAccountDialog = true
                                    },
                                    selectorTestTag = "dropdown_freight_paid_from",
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }

                // Direct Amount for non-purchase/sale transactions
                if (selectedType != TransactionType.PURCHASE && selectedType != TransactionType.SALE) {
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = directAmountText,
                        onValueChange = { directAmountText = it },
                        label = { Text("Amount (Rs.)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("amount_input"),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GoldPrimary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        shape = RoundedCornerShape(12.dp)
                    )
                }

                // -------------------------------------------------------------
                // PAYMENT OPTIONS & SETTLEMENT (NOT SHOWN FOR PENDING-RATE PURCHASES)
                // -------------------------------------------------------------
                if (selectedType == TransactionType.SALE || (selectedType == TransactionType.PURCHASE && hasStoneRateEntered)) {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = if (selectedType == TransactionType.PURCHASE) "Stone Payment Settlement Options" else "Payment Settlement Options",
                        color = GoldLight,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val paymentModes = listOf(
                            "CASH" to "Cash / Fully Paid",
                            "CREDIT" to "Credit / Unpaid",
                            "PARTIAL" to "Partial Payment"
                        )

                        paymentModes.forEach { (mode, label) ->
                            val isSelected = selectedPaymentMode == mode
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 40.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        selectedPaymentMode = mode
                                        when (mode) {
                                            "CASH" -> paidAmountText = if (effectiveTotalAmount > 0) String.format(Locale.US, "%.0f", effectiveTotalAmount) else ""
                                            "CREDIT" -> paidAmountText = "0"
                                            "PARTIAL" -> {
                                                if (paidAmountText == "0" || paidAmountText == String.format(Locale.US, "%.0f", effectiveTotalAmount)) {
                                                    paidAmountText = if (effectiveTotalAmount > 0) String.format(Locale.US, "%.0f", effectiveTotalAmount / 2) else ""
                                                }
                                            }
                                        }
                                    },
                                color = if (isSelected) GoldPrimary else SurfaceElevated,
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (isSelected) GoldPrimary else BorderSubtle
                                ),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 11.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) OnGoldAccent else TextSecondary,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    if (selectedPaymentMode == "PARTIAL") {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = paidAmountText,
                            onValueChange = { paidAmountText = it },
                            label = { Text(if (selectedType == TransactionType.SALE) "Initial Cash Received (Rs.)" else "Initial Cash Paid (Rs.)") },
                            placeholder = { Text("Enter initial payment amount...") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ProfitGreen,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                }

                // Summary Calculation Card
                Spacer(modifier = Modifier.height(14.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = SurfaceElevated)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        if (selectedType == TransactionType.PURCHASE) {
                            val w = weightTonsText.toDoubleOrNull() ?: 0.0
                            val r = ratePerTonText.toDoubleOrNull() ?: 0.0
                            val f = freightAmountText.toDoubleOrNull() ?: 0.0

                            if (!hasStoneRateEntered) {
                                val paidFromName = cashAccounts.find { it.id == selectedFreightCashAccountId }?.name
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(text = "Stone Purchase Amount:", color = TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                                    Text(text = "Rate Pending", color = GoldLight, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                }

                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(text = "Freight Expense (Paid Now):", color = TextMuted, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                                    CurrencyText(amount = f, color = GoldLight, fontSize = 14, fontWeight = FontWeight.SemiBold)
                                }

                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(text = "Paid From:", color = TextMuted, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                                    Text(
                                        text = paidFromName ?: "Select Cash or Bank *",
                                        color = if (paidFromName != null) ProfitGreen else LossRed,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Spacer(modifier = Modifier.height(6.dp))
                                HorizontalDivider(color = BorderSubtle.copy(alpha = 0.5f))
                                Spacer(modifier = Modifier.height(6.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(text = "Provisional Block Cost (Freight):", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        Text(text = "Supplier Payable: Rs. 0 • Freight Payable: Rs. 0", color = TextMuted, fontSize = 10.sp)
                                    }
                                    CurrencyText(amount = f, color = GoldPrimary, fontSize = 17, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                val stoneAmt = if (w > 0 && r > 0) w * r else if (f > 0 && effectiveTotalAmount > f) effectiveTotalAmount - f else effectiveTotalAmount
                                val landedPerTon = if (w > 0) effectiveTotalAmount / w else 0.0
                                val stonePaid = effectivePaidAmount.coerceAtMost(stoneAmt)
                                val supplierPayable = (stoneAmt - stonePaid).coerceAtLeast(0.0)
                                val paidFromName = cashAccounts.find { it.id == selectedFreightCashAccountId }?.name

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(text = "Stone Purchase Amount:", color = TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                                    CurrencyText(amount = stoneAmt, color = TextPrimary, fontSize = 15, fontWeight = FontWeight.Bold)
                                }

                                if (f > 0) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(text = "Freight (Paid Immediately):", color = TextMuted, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                                        CurrencyText(amount = f, color = GoldLight, fontSize = 13)
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(text = "Freight Paid From:", color = TextMuted, fontSize = 11.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                                        Text(
                                            text = paidFromName ?: "Select Cash or Bank *",
                                            color = if (paidFromName != null) ProfitGreen else LossRed,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(6.dp))
                                HorizontalDivider(color = BorderSubtle.copy(alpha = 0.5f))
                                Spacer(modifier = Modifier.height(6.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(text = "Total Landed Stone Cost:", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        if (w > 0) {
                                            Text(text = "Actual: Rs. ${String.format(Locale.US, "%,.0f", landedPerTon)}/Ton", color = GoldPrimary, fontSize = 11.sp)
                                        }
                                    }
                                    CurrencyText(amount = effectiveTotalAmount, color = GoldPrimary, fontSize = 17, fontWeight = FontWeight.Bold)
                                }

                                Spacer(modifier = Modifier.height(6.dp))
                                HorizontalDivider(color = BorderSubtle.copy(alpha = 0.5f))
                                Spacer(modifier = Modifier.height(6.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(text = "Paid to Supplier Now:", color = TextMuted, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                                    CurrencyText(amount = stonePaid, color = ProfitGreen, fontSize = 14)
                                }

                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(text = "Supplier Payable (Excl. Freight):", color = TextMuted, fontSize = 12.sp)
                                        Text(text = "Freight Payable: Rs. 0 (Paid immediately from Cash/Bank)", color = ProfitGreen, fontSize = 10.sp)
                                    }
                                    CurrencyText(
                                        amount = supplierPayable,
                                        color = if (supplierPayable > 0) GoldLight else TextMuted,
                                        fontSize = 15,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "Total Transaction Bill:", color = TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                                CurrencyText(amount = effectiveTotalAmount, color = GoldPrimary, fontSize = 18)
                            }

                            if (selectedType == TransactionType.SALE) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Paid / Received Now:",
                                        color = TextMuted,
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                                    )
                                    CurrencyText(amount = effectivePaidAmount, color = ProfitGreen, fontSize = 15)
                                }

                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Remaining Receivable:",
                                        color = TextMuted,
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                                    )
                                    CurrencyText(
                                        amount = outstandingAmount,
                                        color = if (outstandingAmount > 0) GoldLight else TextMuted,
                                        fontSize = 15
                                    )
                                }
                            }
                        }
                    }
                }

                // SMART SEARCHABLE DROPDOWN FOR CASH / PAYMENT ACCOUNT (hidden when Pending-Rate Purchase uses Paid From card above)
                if ((selectedType != TransactionType.PURCHASE || hasStoneRateEntered) &&
                    (effectivePaidAmount > 0 || selectedType == TransactionType.CASH_TRANSFER || (selectedType != TransactionType.PURCHASE && selectedType != TransactionType.SALE))
                ) {
                    Spacer(modifier = Modifier.height(14.dp))

                    val cashDropdownItems = cashAccounts.map { acc ->
                        val isBank = acc.subCategory == AccountSubCategory.BANK.name || acc.id.contains("bank", ignoreCase = true)
                        DropdownItem(
                            id = acc.id,
                            title = acc.name,
                            subtitle = "Code: ${acc.code} • ${if (isBank) "Bank Account" else "Cash in Hand"}",
                            badge = if (acc.id.contains("muhammad")) "Muhammad" else if (acc.id.contains("salman")) "Salman Sb" else if (isBank) "Bank" else "Cash",
                            icon = if (isBank) Icons.Default.AccountBalance else Icons.Default.Payments
                        )
                    }

                    SmartSearchableDropdown(
                        label = if (selectedType == TransactionType.CASH_TRANSFER) "Paying Cash Account" else "Cash / Bank Settlement Account",
                        selectedValue = selectedCashAccountId,
                        items = cashDropdownItems,
                        onItemSelected = { item -> selectedCashAccountId = item.id },
                        placeholder = "Select cash/bank account...",
                        leadIcon = Icons.Default.Payments,
                        allowQuickCreate = true,
                        quickCreateLabelPrefix = "Add Bank/Cash Account",
                        onQuickCreate = { typedName ->
                            pendingCashAccountInitialName = typedName
                            pendingCashAccountIsTarget = false
                            pendingCashAccountIsFreight = false
                            showQuickCreateCashAccountDialog = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Target Cash account if Transfer
                if (selectedType == TransactionType.CASH_TRANSFER) {
                    Spacer(modifier = Modifier.height(12.dp))
                    val cashDropdownItems = cashAccounts.map { acc ->
                        DropdownItem(
                            id = acc.id,
                            title = acc.name,
                            subtitle = "Code: ${acc.code} • ${acc.subCategory}",
                            badge = if (acc.id.contains("muhammad")) "Muhammad" else if (acc.id.contains("salman")) "Salman Sb" else "Bank",
                            icon = Icons.Default.Payments
                        )
                    }

                    SmartSearchableDropdown(
                        label = "Receiving Cash Account",
                        selectedValue = targetCashAccountId,
                        items = cashDropdownItems,
                        onItemSelected = { item -> targetCashAccountId = item.id },
                        placeholder = "Select receiving cash account...",
                        leadIcon = Icons.Default.AccountBalance,
                        allowQuickCreate = true,
                        quickCreateLabelPrefix = "Add Bank/Cash Account",
                        onQuickCreate = { typedName ->
                            pendingCashAccountInitialName = typedName
                            pendingCashAccountIsTarget = true
                            showQuickCreateCashAccountDialog = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Description & Notes
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description / Particulars") },
                    placeholder = { Text("e.g. Slabs delivery or diesel expense") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes / Receipt Reference") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    shape = RoundedCornerShape(12.dp)
                )

                // Post Button
                Spacer(modifier = Modifier.height(20.dp))
                var purchaseFreightErrorMsg by remember(
                    selectedType, selectedSaleCategory, saleMode, selectedSlabEntity, sqftText, ratePerSqftText,
                    aggExtraLines.size, aggExtraLines.map { Triple(it.slabId, it.sqftText, it.ratePerSqftText) },
                    blockNumber, partyName, weightTonsText, ratePerTonText,
                    freightAmountText, selectedFreightCashAccountId, selectedPaymentMode
                ) { mutableStateOf<String?>(null) }
                purchaseFreightErrorMsg?.let { err ->
                    Text(
                        text = err,
                        color = LossRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(bottom = 8.dp).testTag("purchase_freight_error_text")
                    )
                }
                val aggregateSaleValidation = if (selectedType == TransactionType.SALE && selectedSaleCategory == "SLAB_SALE" && saleMode == "AGGREGATE") {
                    validateAndBuildAggregateSale(
                        primarySlabId = selectedSlabEntity?.slabId.orEmpty(),
                        primarySqft = sqftText,
                        primaryRate = ratePerSqftText,
                        extraLines = aggExtraLines.toList(),
                        inStockSlabs = availableSlabs
                    )
                } else null

                val isAggregateSaleValid = if (selectedType == TransactionType.SALE && selectedSaleCategory == "SLAB_SALE" && saleMode == "AGGREGATE") {
                    aggregateSaleValidation is AggregateSaleValidationResult.Valid && effectiveTotalAmount > 0.0
                } else true

                val isFinalizedSaveEnabled = when {
                    selectedType == TransactionType.PURCHASE -> hasStoneRateEntered && effectiveTotalAmount > 0.0
                    selectedType == TransactionType.SALE && selectedSaleCategory == "SLAB_SALE" && saleMode == "AGGREGATE" -> isAggregateSaleValid
                    else -> effectiveTotalAmount > 0.0
                }
                Button(
                    onClick = {
                        if (!isFinalizedSaveEnabled) return@Button

                        val enteredFreight = (freightAmountText.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
                        if (selectedType == TransactionType.PURCHASE && enteredFreight > 0.0 &&
                            (selectedFreightCashAccountId.isBlank() || cashAccounts.none { it.id == selectedFreightCashAccountId })
                        ) {
                            purchaseFreightErrorMsg = "Please select a Paid From cash or bank account for freight."
                            return@Button
                        }
                        if (selectedType == TransactionType.SALE && selectedSaleCategory == "SLAB_SALE" && saleMode == "AGGREGATE") {
                            if (partyName.isBlank()) {
                                purchaseFreightErrorMsg = "Please select or enter a customer name."
                                return@Button
                            }
                            if (aggregateSaleValidation is AggregateSaleValidationResult.Invalid) {
                                purchaseFreightErrorMsg = aggregateSaleValidation.error
                                return@Button
                            }
                        }

                        val randomSuffix = (100..999).random()
                        val newTxnId = "TXN-${System.currentTimeMillis().toString().takeLast(6)}-$randomSuffix"
                        val invoiceNum = "INV-${System.currentTimeMillis().toString().takeLast(6)}-$randomSuffix"

                        val parsedDate = try {
                            SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dateString)?.time ?: System.currentTimeMillis()
                        } catch (e: Exception) {
                            System.currentTimeMillis()
                        }

                        val wVal = weightTonsText.toDoubleOrNull() ?: 0.0
                        val rVal = ratePerTonText.toDoubleOrNull() ?: 0.0
                        val stoneAmt = if (selectedType == TransactionType.PURCHASE) {
                            if (wVal > 0 && rVal > 0) wVal * rVal
                            else if (enteredFreight > 0 && effectiveTotalAmount > enteredFreight) effectiveTotalAmount - enteredFreight
                            else effectiveTotalAmount
                        } else effectiveTotalAmount
                        val stonePaidNow = if (selectedType == TransactionType.PURCHASE) {
                            effectivePaidAmount.coerceAtMost(stoneAmt)
                        } else effectivePaidAmount
                        val totalCashPaidNow = if (selectedType == TransactionType.PURCHASE) {
                            (stonePaidNow + enteredFreight).coerceAtMost(effectiveTotalAmount)
                        } else effectivePaidAmount

                        val computedStatus = when {
                            totalCashPaidNow >= effectiveTotalAmount - 0.01 && effectiveTotalAmount > 0 -> "PAID"
                            totalCashPaidNow > 0.01 -> "PARTIALLY_PAID"
                            else -> "UNPAID"
                        }

                        val validAggResult = aggregateSaleValidation as? AggregateSaleValidationResult.Valid

                        val autoDescription = description.ifBlank {
                            if (selectedType == TransactionType.SALE) {
                                if (selectedSaleCategory == "RAW_BLOCK_SALE") {
                                    "Raw Block Sale: #${blockNumber.trim()} to ${partyName.trim()}"
                                } else if (saleMode == "AGGREGATE" && validAggResult != null) {
                                    if (validAggResult.allocations.size > 1) {
                                        "Aggregate Slab Sale: ${String.format(Locale.US, "%.1f", validAggResult.totalSqft)} sqft (${validAggResult.allocations.size} lots) to ${partyName.trim()}"
                                    } else {
                                        "Aggregate Slab Sale: ${String.format(Locale.US, "%.1f", validAggResult.totalSqft)} sqft (${validAggResult.selectedSlabs.firstOrNull()?.stoneColor ?: selectedStoneColor}) to ${partyName.trim()}"
                                    }
                                } else {
                                    "Slab Sale: $selectedStoneColor to ${partyName.trim()}"
                                }
                            } else {
                                "${selectedType.displayName}: ${partyName.trim()}"
                            }
                        }

                        val resolvedCashAccId = when {
                            selectedType == TransactionType.PURCHASE && stonePaidNow <= 0.01 && enteredFreight > 0.01 ->
                                selectedFreightCashAccountId
                            totalCashPaidNow > 0.01 -> selectedCashAccountId
                            else -> null
                        }
                        val resolvedTargetCashAccId = when {
                            selectedType == TransactionType.CASH_TRANSFER -> targetCashAccountId
                            selectedType == TransactionType.PURCHASE && enteredFreight > 0.01 -> selectedFreightCashAccountId
                            else -> null
                        }

                        val resolvedStoneColor = if (selectedType == TransactionType.SALE && selectedSaleCategory == "SLAB_SALE" && saleMode == "AGGREGATE" && validAggResult != null) {
                            validAggResult.selectedSlabs.map { it.stoneColor.trim() }.filter { it.isNotBlank() }.distinct().joinToString(", ").ifBlank { selectedStoneColor }
                        } else {
                            selectedStoneColor
                        }

                        val txn = TransactionEntity(
                            id = newTxnId,
                            date = parsedDate,
                            dateString = dateString,
                            type = selectedType.name,
                            partyName = partyName.trim(),
                            description = autoDescription,
                            amount = effectiveTotalAmount,
                            paymentMethod = if (selectedPaymentMode == "CREDIT") "Credit" else "Cash",
                            cashAccountId = resolvedCashAccId,
                            targetCashAccountId = resolvedTargetCashAccId,
                            stoneColor = resolvedStoneColor,
                            blockNumber = if (selectedType == TransactionType.SALE && selectedSaleCategory == "SLAB_SALE") {
                                if (saleMode == "AGGREGATE") {
                                    validAggResult?.selectedSlabs?.map { it.blockNumber.trim() }?.filter { it.isNotBlank() }?.distinct()?.joinToString(", ")
                                        ?: selectedSlabEntity?.blockNumber
                                        ?: blockNumber.trim().ifBlank { null }
                                } else {
                                    slabSaleLines.map { it.blockNumber.trim() }.filter { it.isNotBlank() }.distinct().joinToString(", ").ifBlank { null }
                                }
                            } else {
                                blockNumber.trim().ifBlank { null }
                            },
                            slabId = if (selectedType == TransactionType.SALE && selectedSaleCategory == "RAW_BLOCK_SALE") null
                            else if (selectedType == TransactionType.SALE && selectedSaleCategory == "SLAB_SALE") {
                                if (saleMode == "AGGREGATE") {
                                    validAggResult?.allocations?.joinToString(",") { it.slabId }
                                        ?: selectedSlabEntity?.slabId
                                        ?: slabId.trim().ifBlank { null }
                                } else {
                                    if (allMatchedSlabIds.isNotEmpty()) allMatchedSlabIds.joinToString(",") else slabId.trim().ifBlank { null }
                                }
                            } else slabId.trim().ifBlank { null },
                            vehicleNumber = vehicleNumber.trim().ifBlank { null },
                            weightTons = weightTonsText.toDoubleOrNull(),
                            ratePerTon = ratePerTonText.toDoubleOrNull(),
                            squareFeet = when {
                                selectedType == TransactionType.SALE && selectedSaleCategory == "SLAB_SALE" && saleMode == "AGGREGATE" && validAggResult != null ->
                                    validAggResult.totalSqft
                                selectedType == TransactionType.SALE && selectedSaleCategory == "SLAB_SALE" && saleMode != "AGGREGATE" && totalSlabSaleSqft > 0 ->
                                    totalSlabSaleSqft
                                else -> sqftText.toDoubleOrNull()
                            },
                            ratePerSqft = when {
                                selectedType == TransactionType.SALE && selectedSaleCategory == "SLAB_SALE" && saleMode == "AGGREGATE" && validAggResult != null ->
                                    if (validAggResult.allocations.size == 1) validAggResult.allocations.first().ratePerSqft else validAggResult.weightedRatePerSqft
                                selectedType == TransactionType.SALE && selectedSaleCategory == "SLAB_SALE" && saleMode != "AGGREGATE" && totalSlabSaleSqft > 0 ->
                                    (totalSlabSaleAmount / totalSlabSaleSqft)
                                else -> ratePerSqftText.toDoubleOrNull()
                            },
                            freightAmount = freightAmountText.toDoubleOrNull(),
                            paidAmount = totalCashPaidNow,
                            notes = if (selectedType == TransactionType.SALE && selectedSaleCategory == "SLAB_SALE" && saleMode == "AGGREGATE" && validAggResult != null) {
                                buildAggregateSaleNotesWithAllocations(notes, validAggResult.allocations)
                            } else {
                                notes.trim().ifBlank { null }
                            },
                            invoiceNumber = if (selectedType == TransactionType.SALE || selectedType == TransactionType.PURCHASE) invoiceNum else null,
                            saleCategory = if (selectedType == TransactionType.SALE) selectedSaleCategory else null,
                            paymentStatus = computedStatus
                        )

                        // Bundle any staged stone colors, accounts, and blocks to commit atomically on Save
                        val colorsToCommit = stagedStoneColors.toMutableList()
                        val colorToSave = selectedStoneColor.trim().replace("\\s+".toRegex(), " ")
                        if (colorToSave.isNotBlank() &&
                            (selectedType == TransactionType.PURCHASE || selectedType == TransactionType.SALE || selectedType == TransactionType.CUTTING_CHARGES) &&
                            colorsToCommit.none { it.name.trim().equals(colorToSave, ignoreCase = true) } &&
                            masterStoneColors.none { it.name.trim().equals(colorToSave, ignoreCase = true) }
                        ) {
                            colorsToCommit.add(
                                StoneColorEntity(
                                    name = colorToSave,
                                    description = "Saved stone variety",
                                    isActive = true
                                )
                            )
                        }

                        val stagingBundle = TransactionStagingBundle(
                            stagedAccounts = stagedAccounts.toList(),
                            stagedColors = colorsToCommit.toList(),
                            stagedBlocks = stagedRawBlocks.toList()
                        )

                        onSaveTransaction(txn, stagingBundle)
                        onViewInvoice?.invoke(txn)
                    },
                    enabled = isFinalizedSaveEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("save_transaction_button"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GoldPrimary,
                        disabledContainerColor = SurfaceElevated,
                        disabledContentColor = TextMuted
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.ReceiptLong,
                        contentDescription = null,
                        tint = if (isFinalizedSaveEnabled) OnGoldAccent else TextMuted,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (selectedType == TransactionType.PURCHASE && !hasStoneRateEntered) {
                            "ENTER RATE ABOVE FOR FINAL INVOICE"
                        } else if (selectedType == TransactionType.SALE || selectedType == TransactionType.PURCHASE) {
                            "POST & GENERATE INVOICE"
                        } else {
                            "POST TRANSACTION (DOUBLE-ENTRY)"
                        },
                        color = if (isFinalizedSaveEnabled) OnGoldAccent else TextMuted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (selectedType == TransactionType.PURCHASE) {
                    var pendingRateErrorMsg by remember(blockNumber, partyName, weightTonsText, selectedFreightCashAccountId, freightAmountText) { mutableStateOf<String?>(null) }
                    pendingRateErrorMsg?.let { err ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = err,
                            color = LossRed,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.testTag("pending_rate_error_text")
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = {
                            val normalizedBlockNum = blockNumber.trim().uppercase(Locale.US)
                            val trimmedParty = partyName.trim()
                            val stagedBlk = stagedRawBlocks.find { it.blockNumber.equals(normalizedBlockNum, ignoreCase = true) }
                            val weight = (weightTonsText.toDoubleOrNull() ?: 0.0).let { if (it > 0.0) it else (stagedBlk?.weightTons ?: 0.0) }
                            val freight = freightAmountText.toDoubleOrNull() ?: 0.0
                            when {
                                normalizedBlockNum.isBlank() -> {
                                    pendingRateErrorMsg = "Please enter a Block Number before saving."
                                    return@Button
                                }
                                trimmedParty.isBlank() -> {
                                    pendingRateErrorMsg = "Please select or enter a Supplier."
                                    return@Button
                                }
                                weight <= 0.0 -> {
                                    pendingRateErrorMsg = "Please enter Block Weight (Tons) greater than 0."
                                    return@Button
                                }
                                rawBlocks.any { it.blockNumber.trim().equals(normalizedBlockNum, ignoreCase = true) && it.cuttingStatus != "REVERSED" } -> {
                                    pendingRateErrorMsg = "Block #$normalizedBlockNum already exists in inventory."
                                    return@Button
                                }
                                freight < 0.0 -> {
                                    pendingRateErrorMsg = "Freight amount cannot be negative."
                                    return@Button
                                }
                                selectedFreightCashAccountId.isBlank() || cashAccounts.none { it.id == selectedFreightCashAccountId } -> {
                                    pendingRateErrorMsg = "Please select a Paid From cash or bank account."
                                    return@Button
                                }
                            }
                            val randomSuffix = (100..999).random()
                            val newTxnId = "TXN-PENDING-${System.currentTimeMillis().toString().takeLast(6)}-$randomSuffix"
                            val parsedDate = try {
                                SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dateString)?.time ?: System.currentTimeMillis()
                            } catch (e: Exception) {
                                System.currentTimeMillis()
                            }
                            val freightPayStatus = if (freight > 0.0) "PAID" else "UNPAID"

                            val txn = TransactionEntity(
                                id = newTxnId,
                                date = parsedDate,
                                dateString = dateString,
                                type = TransactionType.PURCHASE.name,
                                partyName = trimmedParty,
                                description = description.ifBlank { "Pending Rate Purchase of Block #$normalizedBlockNum from $trimmedParty" },
                                amount = freight,
                                paymentMethod = "Cash",
                                cashAccountId = selectedFreightCashAccountId,
                                stoneColor = selectedStoneColor,
                                blockNumber = normalizedBlockNum,
                                vehicleNumber = vehicleNumber.trim().ifBlank { null },
                                weightTons = weight,
                                ratePerTon = 0.0,
                                freightAmount = freight,
                                paidAmount = freight,
                                notes = notes.trim().ifBlank { null },
                                purchaseStatus = "PENDING_RATE",
                                paymentStatus = freightPayStatus
                            )

                            val colorsToCommit = stagedStoneColors.toMutableList()
                            val colorToSave = selectedStoneColor.trim().replace("\\s+".toRegex(), " ")
                            if (colorToSave.isNotBlank() &&
                                colorsToCommit.none { it.name.trim().equals(colorToSave, ignoreCase = true) } &&
                                masterStoneColors.none { it.name.trim().equals(colorToSave, ignoreCase = true) }
                            ) {
                                colorsToCommit.add(
                                    StoneColorEntity(
                                        name = colorToSave,
                                        description = "Saved stone variety",
                                        isActive = true
                                    )
                                )
                            }

                            val stagingBundle = TransactionStagingBundle(
                                stagedAccounts = stagedAccounts.toList(),
                                stagedColors = colorsToCommit.toList(),
                                stagedBlocks = listOf(
                                    RawBlockEntity(
                                        blockNumber = normalizedBlockNum,
                                        purchaseDate = parsedDate,
                                        purchaseDateString = dateString,
                                        supplierName = trimmedParty,
                                        stoneColor = selectedStoneColor,
                                        vehicleNumber = vehicleNumber.trim(),
                                        weightTons = weight,
                                        ratePerTon = 0.0,
                                        purchaseCost = 0.0,
                                        freightCost = freight,
                                        totalLandedCost = freight,
                                        cuttingStatus = "RAW",
                                        purchaseStatus = "PENDING_RATE"
                                    )
                                )
                            )

                            onSaveTransaction(txn, stagingBundle)
                            onDismiss()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("save_pending_rate_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (!hasStoneRateEntered) GoldPrimary else SurfaceElevated
                        )
                    ) {
                        Text(
                            text = "SAVE AS PENDING RATE",
                            color = if (!hasStoneRateEntered) OnGoldAccent else GoldPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }

    // QUICK CREATE POPUP 1: PARTY / ACCOUNT (STAGED IN MEMORY ONLY)
    if (showQuickCreatePartyDialog) {
        QuickCreatePartyDialog(
            initialName = pendingPartyInitialName,
            transactionType = selectedType,
            onDismiss = { showQuickCreatePartyDialog = false },
            onSave = { newAccount ->
                stagedAccounts.removeAll { it.id == newAccount.id }
                stagedAccounts.add(newAccount)
                partyName = newAccount.name.replace("– Supplier Payable", "").replace("– Customer Receivable", "").replace("Expense", "").trim()
                showQuickCreatePartyDialog = false
            }
        )
    }

    // QUICK CREATE POPUP 2: BLOCK NUMBER (STAGED IN MEMORY ONLY — NEVER SAVED TO DB UNTIL SAVE PURCHASE)
    if (showQuickCreateBlockDialog) {
        QuickCreateBlockDialog(
            initialBlockNumber = pendingBlockInitialNumber,
            defaultStoneColor = selectedStoneColor,
            defaultSupplier = partyName,
            onDismiss = { showQuickCreateBlockDialog = false },
            onSave = { newBlock ->
                stagedRawBlocks.removeAll { it.blockNumber.equals(newBlock.blockNumber, ignoreCase = true) }
                stagedRawBlocks.add(newBlock)
                blockNumber = newBlock.blockNumber
                if (newBlock.vehicleNumber.isNotBlank() && vehicleNumber.isBlank()) {
                    vehicleNumber = newBlock.vehicleNumber
                }
                if (partyName.isBlank() && newBlock.supplierName.isNotBlank() && newBlock.supplierName != "Supplier") {
                    partyName = newBlock.supplierName
                }
                val blkColor = newBlock.stoneColor.trim().replace("\\s+".toRegex(), " ")
                if (blkColor.isNotBlank()) {
                    val alreadyInMasterOrStaged = stagedStoneColors.any { it.name.trim().equals(blkColor, ignoreCase = true) } ||
                            masterStoneColors.any { it.name.trim().equals(blkColor, ignoreCase = true) }
                    if (!alreadyInMasterOrStaged) {
                        stagedStoneColors.add(
                            StoneColorEntity(
                                name = blkColor,
                                description = "Stone variety added with block",
                                isActive = true
                            )
                        )
                    }
                    selectedStoneColor = blkColor
                } else {
                    selectedStoneColor = newBlock.stoneColor
                }
                if (newBlock.weightTons > 0 && weightTonsText.isBlank()) {
                    weightTonsText = newBlock.weightTons.toString()
                }
                if (newBlock.ratePerTon > 0 && ratePerTonText.isBlank()) {
                    ratePerTonText = newBlock.ratePerTon.toString()
                }
                showQuickCreateBlockDialog = false
            }
        )
    }

    // QUICK CREATE POPUP 3: STONE COLOR (STAGED IN MEMORY ONLY)
    if (showQuickCreateStoneColorDialog) {
        QuickCreateStoneColorDialog(
            initialColor = pendingStoneColorInitialName,
            onDismiss = { showQuickCreateStoneColorDialog = false },
            onSave = { enteredColor ->
                val cleanedColor = enteredColor.trim().replace("\\s+".toRegex(), " ")
                if (cleanedColor.isNotBlank()) {
                    val alreadyExists = stagedStoneColors.any { it.name.trim().equals(cleanedColor, ignoreCase = true) } ||
                            masterStoneColors.any { it.name.trim().equals(cleanedColor, ignoreCase = true) }
                    if (!alreadyExists) {
                        stagedStoneColors.add(
                            StoneColorEntity(
                                name = cleanedColor,
                                description = "Custom stone variety added during transaction entry",
                                isActive = true,
                                hexCode = "#D4AF37"
                            )
                        )
                    }
                    selectedStoneColor = cleanedColor
                }
                showQuickCreateStoneColorDialog = false
            }
        )
    }

    // QUICK CREATE POPUP 4: CASH / BANK ACCOUNT (STAGED IN MEMORY ONLY)
    if (showQuickCreateCashAccountDialog) {
        QuickCreateCashAccountDialog(
            initialName = pendingCashAccountInitialName,
            onDismiss = { showQuickCreateCashAccountDialog = false },
            onSave = { newAccount ->
                stagedAccounts.removeAll { it.id == newAccount.id }
                stagedAccounts.add(newAccount)
                if (pendingCashAccountIsTarget) {
                    targetCashAccountId = newAccount.id
                } else if (pendingCashAccountIsFreight) {
                    selectedFreightCashAccountId = newAccount.id
                } else {
                    selectedCashAccountId = newAccount.id
                }
                showQuickCreateCashAccountDialog = false
            }
        )
    }
}

@Composable
fun QuickCreatePartyDialog(
    initialName: String,
    transactionType: TransactionType,
    onDismiss: () -> Unit,
    onSave: (AccountEntity) -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    var code by remember { mutableStateOf("") }

    val isCustomer = transactionType == TransactionType.SALE || transactionType == TransactionType.CUSTOMER_PAYMENT
    val isSupplier = transactionType == TransactionType.PURCHASE || transactionType == TransactionType.SUPPLIER_PAYMENT
    val isExpense = transactionType == TransactionType.CASH_EXPENSE

    val title = when {
        isCustomer -> "Quick Create Customer"
        isSupplier -> "Quick Create Supplier"
        isExpense -> "Quick Create Expense Category"
        else -> "Quick Create Party Account"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(18.dp)),
            color = SurfaceDark
        ) {
            Column(modifier = Modifier.padding(18.dp).verticalScroll(rememberScrollState())) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = title, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(end = 8.dp))
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Text(
                    text = "Automatically creates linked Chart of Accounts ledger.",
                    color = GoldLight,
                    fontSize = 11.sp
                )

                Spacer(modifier = Modifier.height(14.dp))

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    placeholder = { Text("e.g. Al-Hamd Traders") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("Account Code (optional)") },
                    placeholder = { Text(if (isCustomer) "1200-${name.take(3).uppercase()}" else "2100-${name.take(3).uppercase()}") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        if (name.isBlank()) return@Button
                        val clean = name.trim()
                        val safeId = "acc_" + (if (isCustomer) "cust_" else if (isSupplier) "supp_" else "exp_") + clean.lowercase().replace("[^a-z0-9]".toRegex(), "_")
                        val finalCode = code.ifBlank {
                            if (isCustomer) "1200-${clean.take(3).uppercase()}"
                            else if (isSupplier) "2100-${clean.take(3).uppercase()}"
                            else "6000-${clean.take(3).uppercase()}"
                        }
                        val fullAccountName = when {
                            isCustomer -> "$clean – Customer Receivable"
                            isSupplier -> "$clean – Supplier Payable"
                            isExpense -> "$clean Expense"
                            else -> clean
                        }

                        val newAccount = AccountEntity(
                            id = safeId,
                            code = finalCode,
                            name = fullAccountName,
                            category = if (isCustomer) AccountCategory.ASSET.name else if (isSupplier) AccountCategory.LIABILITY.name else AccountCategory.EXPENSE.name,
                            subCategory = if (isCustomer) AccountSubCategory.RECEIVABLE.name else if (isSupplier) AccountSubCategory.PAYABLE.name else AccountSubCategory.OPERATING_EXPENSE.name,
                            partyType = if (isCustomer) "CUSTOMER" else if (isSupplier) "SUPPLIER" else "EXPENSE_PARTY",
                            isSystem = false,
                            isActive = true
                        )
                        onSave(newAccount)
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                ) {
                    Text("SAVE & LINK LEDGER", color = OnGoldAccent, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun QuickCreateBlockDialog(
    initialBlockNumber: String,
    defaultStoneColor: String,
    defaultSupplier: String,
    onDismiss: () -> Unit,
    onSave: (RawBlockEntity) -> Unit
) {
    var blockNum by remember { mutableStateOf(initialBlockNumber) }
    var stoneColor by remember { mutableStateOf(defaultStoneColor) }
    var supplier by remember { mutableStateOf(defaultSupplier) }
    var vehicleNum by remember { mutableStateOf("") }
    var weightText by remember { mutableStateOf("") }
    var rateText by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(18.dp)),
            color = SurfaceDark
        ) {
            Column(modifier = Modifier.padding(18.dp).verticalScroll(rememberScrollState())) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = "Quick Create Raw Block", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(end = 8.dp))
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = blockNum,
                    onValueChange = { blockNum = it },
                    label = { Text("Block Number") },
                    placeholder = { Text("e.g. BLK-105") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = stoneColor,
                        onValueChange = { stoneColor = it },
                        label = { Text("Stone Color", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GoldPrimary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = supplier,
                        onValueChange = { supplier = it },
                        label = { Text("Supplier", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GoldPrimary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = weightText,
                        onValueChange = { weightText = it },
                        label = { Text("Weight (Tons)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GoldPrimary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = rateText,
                        onValueChange = { rateText = it },
                        label = { Text("Rate / Ton", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GoldPrimary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        if (blockNum.isBlank()) return@Button
                        val w = weightText.toDoubleOrNull() ?: 0.0
                        val r = rateText.toDoubleOrNull() ?: 0.0
                        val cost = w * r
                        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

                        val block = RawBlockEntity(
                            blockNumber = blockNum.trim().uppercase(),
                            purchaseDate = System.currentTimeMillis(),
                            purchaseDateString = dateStr,
                            supplierName = supplier.ifBlank { "Supplier" },
                            stoneColor = stoneColor.ifBlank { "Stone" },
                            vehicleNumber = vehicleNum,
                            weightTons = w,
                            ratePerTon = r,
                            purchaseCost = cost,
                            freightCost = 0.0,
                            totalLandedCost = cost,
                            cuttingStatus = "RAW"
                        )
                        onSave(block)
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                ) {
                    Text("ADD & SELECT BLOCK", color = OnGoldAccent, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun QuickCreateStoneColorDialog(
    initialColor: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var colorName by remember { mutableStateOf(initialColor) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(18.dp)),
            color = SurfaceDark
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Add New Stone Variety / Color",
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = colorName,
                    onValueChange = { colorName = it },
                    label = { Text("Stone Color / Pattern Name") },
                    placeholder = { Text("e.g. Royal Portoro or Afghan White") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        if (colorName.isNotBlank()) {
                            onSave(colorName.trim())
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                ) {
                    Text("ADD & SELECT COLOR", color = OnGoldAccent, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun QuickCreateCashAccountDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onSave: (AccountEntity) -> Unit
) {
    var accountName by remember { mutableStateOf(initialName) }
    var code by remember { mutableStateOf("") }
    var isBank by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(18.dp)),
            color = SurfaceDark
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Add Cash or Bank Account",
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = accountName,
                    onValueChange = { accountName = it },
                    label = { Text("Account Name") },
                    placeholder = { Text("e.g. Meezan Bank Account or Safe Cash") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (!isBank) GoldPrimary else SurfaceElevated)
                            .clickable { isBank = false }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Cash in Hand", color = if (!isBank) OnGoldAccent else TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isBank) GoldPrimary else SurfaceElevated)
                            .clickable { isBank = true }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Bank Account", color = if (isBank) OnGoldAccent else TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        if (accountName.isBlank()) return@Button
                        val clean = accountName.trim()
                        val safeId = "acc_" + (if (isBank) "bank_" else "cash_") + clean.lowercase().replace("[^a-z0-9]".toRegex(), "_")
                        val finalCode = code.ifBlank { if (isBank) "1030" else "1015" }
                        val acc = AccountEntity(
                            id = safeId,
                            code = finalCode,
                            name = clean,
                            category = AccountCategory.ASSET.name,
                            subCategory = if (isBank) AccountSubCategory.BANK.name else AccountSubCategory.CASH.name,
                            partyType = "CASH_HOLDER",
                            isSystem = false,
                            isActive = true
                        )
                        onSave(acc)
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                ) {
                    Text("CREATE & SELECT ACCOUNT", color = OnGoldAccent, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
