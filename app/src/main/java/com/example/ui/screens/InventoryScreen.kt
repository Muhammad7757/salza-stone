package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Inventory
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.BulkSlabItemInput
import com.example.data.model.CuttingRecordEntity
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.ProducedSlabEntryInput
import com.example.data.model.RawBlockEntity
import com.example.data.model.SlabWidthEntity
import com.example.data.model.StoneColorEntity
import com.example.ui.components.CurrencyText
import com.example.ui.components.DropdownItem
import com.example.ui.components.SmartSearchableDropdown
import com.example.ui.components.StatusBadge
import com.example.ui.components.StoneChip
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryScreen(
    rawBlocks: List<RawBlockEntity>,
    finishedSlabs: List<FinishedSlabEntity>,
    cuttingRecords: List<CuttingRecordEntity>,
    stoneColors: List<StoneColorEntity>,
    accounts: List<AccountEntity>,
    slabWidths: List<SlabWidthEntity> = emptyList(),
    onAddBlockClick: () -> Unit,
    onSendBlockForCutting: (blockNumber: String, cutterName: String, dispatchDate: String, weight: Double, rate: Double, blade: Double, labor: Double, loading: Double, transport: Double, paidNow: Double, cashAccId: String, notes: String) -> Unit,
    onCompleteCutting: (blockNumber: String, completionDate: String, slabs: List<ProducedSlabEntryInput>, wasteTons: Double, wasteSqft: Double, isPartial: Boolean, notes: String) -> Unit,
    onBulkProduceSlabs: (blockNumber: String, completionDate: String, slabs: List<BulkSlabItemInput>, estimatedSellingRate: Double, wasteTons: Double, wasteSqft: Double, isPartial: Boolean, notes: String) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onAdjustSlabInventory: (slabId: String, adjustmentSqft: Double, reason: String) -> Unit,
    onSaveStoneColor: (StoneColorEntity) -> Unit,
    onDeleteStoneColor: (String) -> Unit,
    onAddCustomWidth: (Double) -> Unit = {},
    onToggleWidthActive: (Double, Boolean) -> Unit = { _, _ -> },
    onDeleteCustomWidth: (Double) -> Unit = {},
    unpurchasedOrphanedBlocks: List<RawBlockEntity> = emptyList(),
    onRemoveOrphanedBlock: (String) -> Unit = {},
    onFinalizeBlockRate: (blockNumber: String, perTonRate: Double) -> Unit = { _, _ -> },
    onReviseBlockRate: (blockNumber: String, newRate: Double, reason: String) -> Unit = { _, _, _ -> },
    onEditWeightFreight: (blockNumber: String, newWeight: Double, newFreight: Double, reason: String) -> Unit = { _, _, _, _ -> },
    productionMode: String = "DIMENSION",
    onAggregateProduceSlabs: ((
        blockNumber: String,
        completionDate: String,
        totalPieces: Int,
        producedSqft: Double,
        estimatedSellingRate: Double,
        wasteTons: Double,
        wasteSqft: Double,
        isPartial: Boolean,
        notes: String
    ) -> Unit)? = null
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }

    // Dialog controllers
    var blockToSendForCutting by remember { mutableStateOf<RawBlockEntity?>(null) }
    var blockToCompleteCutting by remember { mutableStateOf<RawBlockEntity?>(null) }
    var slabToAdjust by remember { mutableStateOf<FinishedSlabEntity?>(null) }
    var showStoneColorsManager by remember { mutableStateOf(false) }
    var showBulkProductionDialog by remember { mutableStateOf(false) }
    var showWidthsManagerDialog by remember { mutableStateOf(false) }
    var preselectedBlockForBulk by remember { mutableStateOf<RawBlockEntity?>(null) }
    var orphanedBlockToConfirmRemove by remember { mutableStateOf<RawBlockEntity?>(null) }
    var blockToFinalizeRate by remember { mutableStateOf<RawBlockEntity?>(null) }
    var blockToReviseRate by remember { mutableStateOf<RawBlockEntity?>(null) }
    var blockToEditWeightFreight by remember { mutableStateOf<RawBlockEntity?>(null) }

    val tabs = listOf("Raw Blocks", "Finished Slabs", "Cutting Log")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBackground)
            .padding(horizontal = 16.dp)
            .testTag("inventory_screen")
    ) {
        Spacer(modifier = Modifier.height(12.dp))

        // Title and Actions Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = "Inventory & Production",
                    color = TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Raw blocks, bulk slab cutting & inventory yields",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Widths Manager Action
                IconButton(
                    onClick = { showWidthsManagerDialog = true },
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(SurfaceElevated)
                ) {
                    Icon(Icons.Default.Straighten, contentDescription = "Manage Slab Widths", tint = GoldLight, modifier = Modifier.size(18.dp))
                }

                // Stone Colors Action
                IconButton(
                    onClick = { showStoneColorsManager = true },
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(SurfaceElevated)
                ) {
                    Icon(Icons.Default.Palette, contentDescription = "Manage Stone Colors", tint = GoldPrimary, modifier = Modifier.size(18.dp))
                }

                Button(
                    onClick = onAddBlockClick,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(40.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = OnGoldAccent, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add Block", color = OnGoldAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Search Bar
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search block #, color, supplier, slab ID, cutter...", color = TextMuted) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = GoldPrimary) },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("inventory_search_input"),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = GoldPrimary,
                unfocusedBorderColor = BorderSubtle,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary,
                focusedContainerColor = SurfaceCard,
                unfocusedContainerColor = SurfaceCard
            ),
            shape = RoundedCornerShape(12.dp),
            singleLine = true
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Tabs
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = SurfaceDark,
            contentColor = GoldPrimary,
            indicator = { tabPositions ->
                TabRowDefaults.Indicator(
                    modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                    color = GoldPrimary,
                    height = 3.dp
                )
            }
        ) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = selectedTab == index,
                    onClick = { selectedTab = index },
                    text = {
                        Text(
                            text = title,
                            color = if (selectedTab == index) GoldPrimary else TextSecondary,
                            fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        when (selectedTab) {
            0 -> RawBlocksEnhancedTab(
                rawBlocks = rawBlocks,
                unpurchasedOrphanedBlocks = unpurchasedOrphanedBlocks,
                searchQuery = searchQuery,
                productionMode = productionMode,
                onSendForCutting = { block -> blockToSendForCutting = block },
                onCompleteCutting = { block -> blockToCompleteCutting = block },
                onBulkProduce = { block ->
                    preselectedBlockForBulk = block
                    showBulkProductionDialog = true
                },
                onInspectOrphanedBlock = { block -> orphanedBlockToConfirmRemove = block },
                onFinalizeRate = { block -> blockToFinalizeRate = block },
                onReviseRate = { block -> blockToReviseRate = block },
                onEditWeightFreight = { block -> blockToEditWeightFreight = block }
            )
            1 -> FinishedSlabsEnhancedTab(
                finishedSlabs = finishedSlabs,
                rawBlocks = rawBlocks,
                slabWidths = slabWidths,
                searchQuery = searchQuery,
                productionMode = productionMode,
                onAdjustInventory = { slab -> slabToAdjust = slab },
                onOpenBulkProduction = { block ->
                    preselectedBlockForBulk = block
                    showBulkProductionDialog = true
                },
                onOpenWidthsManager = { showWidthsManagerDialog = true }
            )
            2 -> CuttingRecordsEnhancedTab(
                cuttingRecords = cuttingRecords,
                searchQuery = searchQuery
            )
        }
    }

    // DIALOG 1: SEND BLOCK FOR CUTTING
    blockToSendForCutting?.let { block ->
        SendBlockForCuttingDialog(
            block = block,
            accounts = accounts,
            onDismiss = { blockToSendForCutting = null },
            onConfirmDispatch = { cutterName, dateStr, weight, rate, blade, labor, loading, transport, paidNow, cashAccId, notes ->
                onSendBlockForCutting(block.blockNumber, cutterName, dateStr, weight, rate, blade, labor, loading, transport, paidNow, cashAccId, notes)
                blockToSendForCutting = null
            }
        )
    }

    // DIALOG 2: COMPLETE CUTTING & SLAB PRODUCTION
    blockToCompleteCutting?.let { block ->
        val record = cuttingRecords.find { it.blockNumber == block.blockNumber }
        CompleteCuttingDialog(
            block = block,
            cuttingRecord = record,
            onDismiss = { blockToCompleteCutting = null },
            onConfirmCompletion = { completionDate, slabs, wasteTons, wasteSqft, isPartial, notes ->
                onCompleteCutting(block.blockNumber, completionDate, slabs, wasteTons, wasteSqft, isPartial, notes)
                blockToCompleteCutting = null
            }
        )
    }

    // DIALOG 3: STOCK ADJUSTMENT
    slabToAdjust?.let { slab ->
        StockAdjustmentDialog(
            slab = slab,
            onDismiss = { slabToAdjust = null },
            onConfirmAdjustment = { sqft, reason ->
                onAdjustSlabInventory(slab.slabId, sqft, reason)
                slabToAdjust = null
            }
        )
    }

    // DIALOG 4: STONE COLOR MANAGEMENT
    if (showStoneColorsManager) {
        StoneColorManagerDialog(
            colors = stoneColors,
            onDismiss = { showStoneColorsManager = false },
            onSaveColor = onSaveStoneColor,
            onDeleteColor = onDeleteStoneColor
        )
    }

    // DIALOG 5: BULK SLAB PRODUCTION (BULK LENGTH ENTRY)
    if (showBulkProductionDialog) {
        BulkSlabProductionDialog(
            rawBlocks = rawBlocks,
            cuttingRecords = cuttingRecords,
            preselectedBlock = preselectedBlockForBulk,
            slabWidths = slabWidths,
            productionMode = productionMode,
            onDismiss = {
                showBulkProductionDialog = false
                preselectedBlockForBulk = null
            },
            onAddCustomWidth = onAddCustomWidth,
            onConfirmBulkProduction = { blockNum, compDate, slabs, estRate, wasteT, wasteSq, isPart, nts ->
                onBulkProduceSlabs(blockNum, compDate, slabs, estRate, wasteT, wasteSq, isPart, nts)
                showBulkProductionDialog = false
                preselectedBlockForBulk = null
            },
            onConfirmAggregateProduction = { blockNum, compDate, pieces, sqft, estRate, wasteT, wasteSq, isPart, nts ->
                onAggregateProduceSlabs?.invoke(blockNum, compDate, pieces, sqft, estRate, wasteT, wasteSq, isPart, nts)
                showBulkProductionDialog = false
                preselectedBlockForBulk = null
            }
        )
    }

    // DIALOG 6: SLAB WIDTHS MANAGER
    if (showWidthsManagerDialog) {
        SlabWidthsManagerDialog(
            widths = slabWidths,
            onDismiss = { showWidthsManagerDialog = false },
            onAddCustomWidth = onAddCustomWidth,
            onToggleWidthActive = onToggleWidthActive,
            onDeleteCustomWidth = onDeleteCustomWidth
        )
    }

    // DIALOG 7: SAFE CONFIRMED REMOVAL OF UNPURCHASED ORPHANED BLOCK
    orphanedBlockToConfirmRemove?.let { orphanBlock ->
        AlertDialog(
            onDismissRequest = { orphanedBlockToConfirmRemove = null },
            containerColor = SurfaceDark,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            icon = {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = "Warning",
                    tint = AmberPending,
                    modifier = Modifier.size(32.dp)
                )
            },
            title = {
                Text(
                    text = "Remove Unpurchased Block?",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "This stock record was created without a matching saved Purchase transaction (likely from a cancelled entry):",
                        fontSize = 13.sp,
                        color = TextSecondary
                    )
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SurfaceElevated),
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, AmberPending.copy(alpha = 0.5f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Block #: ${orphanBlock.blockNumber}", color = GoldPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("Stone Color: ${orphanBlock.stoneColor}", color = TextPrimary, fontSize = 13.sp)
                            Text("Weight: ${String.format(Locale.US, "%.2f", orphanBlock.weightTons)} Tons", color = TextPrimary, fontSize = 13.sp)
                            Text("Supplier Listed: ${orphanBlock.supplierName}", color = TextSecondary, fontSize = 12.sp)
                            Text("Date: ${orphanBlock.purchaseDateString}", color = TextSecondary, fontSize = 12.sp)
                        }
                    }
                    Text(
                        text = "Safety Check: 0 Purchase Txns • 0 Cutting Records • 0 Slabs • 0 Journal Entries reference this block.",
                        color = ProfitGreen,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Removing this will delete ONLY Block #${orphanBlock.blockNumber}. All other stock, ledgers, and transactions remain untouched.",
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRemoveOrphanedBlock(orphanBlock.blockNumber)
                        orphanedBlockToConfirmRemove = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LossRed),
                    modifier = Modifier.testTag("confirm_remove_orphaned_block")
                ) {
                    Text("Remove Only This Block", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { orphanedBlockToConfirmRemove = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    // DIALOG 8: FINALIZE BLOCK PURCHASE RATE
    blockToFinalizeRate?.let { block ->
        FinalizeBlockRateDialog(
            block = block,
            onDismiss = { blockToFinalizeRate = null },
            onConfirm = { ratePerTon ->
                onFinalizeBlockRate(block.blockNumber, ratePerTon)
                blockToFinalizeRate = null
            }
        )
    }

    // DIALOG 9: REVISE FINALIZED BLOCK RATE
    blockToReviseRate?.let { block ->
        ReviseBlockRateDialog(
            block = block,
            onDismiss = { blockToReviseRate = null },
            onConfirm = { newRate, reason ->
                onReviseBlockRate(block.blockNumber, newRate, reason)
                blockToReviseRate = null
            }
        )
    }

    // DIALOG 10: EDIT RAW BLOCK WEIGHT & FREIGHT
    blockToEditWeightFreight?.let { block ->
        EditBlockWeightFreightDialog(
            block = block,
            onDismiss = { blockToEditWeightFreight = null },
            onConfirm = { weight, freight, reason ->
                onEditWeightFreight(block.blockNumber, weight, freight, reason)
                blockToEditWeightFreight = null
            }
        )
    }
}

@Composable
fun RawBlocksEnhancedTab(
    rawBlocks: List<RawBlockEntity>,
    unpurchasedOrphanedBlocks: List<RawBlockEntity> = emptyList(),
    searchQuery: String,
    onSendForCutting: (RawBlockEntity) -> Unit,
    onCompleteCutting: (RawBlockEntity) -> Unit,
    productionMode: String = "DIMENSION",
    onBulkProduce: (RawBlockEntity) -> Unit = {},
    onInspectOrphanedBlock: (RawBlockEntity) -> Unit = {},
    onFinalizeRate: (RawBlockEntity) -> Unit = {},
    onReviseRate: (RawBlockEntity) -> Unit = {},
    onEditWeightFreight: (RawBlockEntity) -> Unit = {}
) {
    var statusFilter by remember { mutableStateOf("ALL") }
    val statusOptions = listOf(
        "ALL" to "All",
        "PENDING_RATE" to "Rate Pending",
        "RAW" to "In Yard (Available)",
        "PROCESSING" to "At Gang Saw",
        "SLICED" to "Completed",
        "SOLD_RAW" to "Sold Raw"
    )
    val orphanedBlockNumbers = remember(unpurchasedOrphanedBlocks) {
        unpurchasedOrphanedBlocks.map { it.blockNumber.trim().uppercase(Locale.US) }.toSet()
    }

    val activeRawBlocks = remember(rawBlocks) {
        rawBlocks.filter {
            val cs = it.cuttingStatus.trim().uppercase(Locale.US)
            val ps = it.purchaseStatus.trim().uppercase(Locale.US)
            cs != "REVERSED" && ps != "REVERSED"
        }
    }

    val pendingRateStatuses = remember { setOf("PENDING_RATE", "RATE_PENDING", "PENDING") }
    val q = searchQuery.trim().lowercase(Locale.ROOT)
    val filtered = activeRawBlocks.filter {
        val cs = it.cuttingStatus.trim().uppercase(Locale.US).ifBlank { "RAW" }
        val ps = it.purchaseStatus.trim().uppercase(Locale.US)
        val matchesStatus = when (statusFilter) {
            "ALL" -> true
            "PENDING_RATE" -> ps in pendingRateStatuses ||
                (it.ratePerTon <= 0.0 && it.purchaseCost <= 0.0 && ps != "REVERSED")
            "PROCESSING" -> cs == "PROCESSING" || cs == "IN_CUTTING"
            else -> cs == statusFilter
        }
        val matchesSearch = q.isEmpty() ||
                it.blockNumber.lowercase(Locale.ROOT).contains(q) ||
                it.stoneColor.lowercase(Locale.ROOT).contains(q) ||
                it.supplierName.lowercase(Locale.ROOT).contains(q) ||
                (it.cuttingCompany?.lowercase(Locale.ROOT)?.contains(q) == true) ||
                it.vehicleNumber.lowercase(Locale.ROOT).contains(q)

        matchesStatus && matchesSearch
    }

    val availableCount = activeRawBlocks.count { it.cuttingStatus.trim().uppercase(Locale.US).ifBlank { "RAW" } == "RAW" }
    val processingCount = activeRawBlocks.count {
        val cs = it.cuttingStatus.trim().uppercase(Locale.US)
        cs == "PROCESSING" || cs == "IN_CUTTING"
    }
    val availableTons = activeRawBlocks.filter { it.cuttingStatus.trim().uppercase(Locale.US).ifBlank { "RAW" } == "RAW" }.sumOf { it.weightTons }
    val availableValue = activeRawBlocks.filter { it.cuttingStatus.trim().uppercase(Locale.US).ifBlank { "RAW" } == "RAW" }.sumOf { it.totalLandedCost }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("raw_blocks_list"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Unpurchased / Cancelled-Draft Orphaned Stock Warning Banner
        if (unpurchasedOrphanedBlocks.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("unpurchased_stock_banner"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = AmberPending.copy(alpha = 0.14f)),
                    border = androidx.compose.foundation.BorderStroke(1.dp, AmberPending)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Warning, contentDescription = "Unpurchased Stock Alert", tint = AmberPending, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Unpurchased Stock Detected (${unpurchasedOrphanedBlocks.size})",
                                color = AmberPending,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "The block(s) below exist in inventory with NO saved Purchase transaction or accounting entry. Review and remove only incorrect stock from cancelled entries:",
                            color = TextSecondary,
                            fontSize = 12.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        unpurchasedOrphanedBlocks.forEach { orphan ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(SurfaceDark)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = "Block #${orphan.blockNumber} (${orphan.stoneColor})",
                                        color = TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${String.format(Locale.US, "%.2f", orphan.weightTons)} Tons • Added ${orphan.purchaseDateString}",
                                        color = TextMuted,
                                        fontSize = 11.sp
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onInspectOrphanedBlock(orphan) },
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, LossRed),
                                    modifier = Modifier.heightIn(min = 38.dp).testTag("inspect_orphan_btn_${orphan.blockNumber}")
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Inspect & Remove", tint = LossRed, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Inspect & Remove", color = LossRed, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Summary Header Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Available Yard Stock", color = TextSecondary, fontSize = 11.sp)
                        Text("$availableCount Blocks  •  ${String.format(Locale.US, "%.1f", availableTons)} Tons", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("$processingCount blocks currently at Gang Saw", color = AmberPending, fontSize = 11.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Available Landed Value", color = TextSecondary, fontSize = 11.sp)
                        CurrencyText(amount = availableValue, color = SkyBlue, fontSize = 15)
                    }
                }
            }
        }

        // Status filter pills
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(statusOptions) { (key, label) ->
                    val isSel = statusFilter == key
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSel) GoldPrimary else SurfaceCard)
                            .clickable { statusFilter = key }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = label,
                            color = if (isSel) OnGoldAccent else TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }

        items(filtered, key = { it.blockNumber }) { block ->
            val isOrphanedUnpurchased = orphanedBlockNumbers.contains(block.blockNumber.trim().uppercase(Locale.US))
            RawBlockEnhancedCard(
                block = block,
                isOrphanedUnpurchased = isOrphanedUnpurchased,
                productionMode = productionMode,
                onSendForCutting = { onSendForCutting(block) },
                onCompleteCutting = { onCompleteCutting(block) },
                onBulkProduce = { onBulkProduce(block) },
                onRemoveOrphaned = { onInspectOrphanedBlock(block) },
                onFinalizeRate = { onFinalizeRate(block) },
                onReviseRate = { onReviseRate(block) },
                onEditWeightFreight = { onEditWeightFreight(block) }
            )
        }

        item { Spacer(modifier = Modifier.height(90.dp)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RawBlockEnhancedCard(
    block: RawBlockEntity,
    isOrphanedUnpurchased: Boolean = false,
    productionMode: String = "DIMENSION",
    onSendForCutting: () -> Unit,
    onCompleteCutting: () -> Unit,
    onBulkProduce: () -> Unit = {},
    onRemoveOrphaned: () -> Unit = {},
    onFinalizeRate: () -> Unit = {},
    onReviseRate: () -> Unit = {},
    onEditWeightFreight: () -> Unit = {}
) {
    val normPs = block.purchaseStatus.trim().uppercase(Locale.US)
    val normCs = block.cuttingStatus.trim().uppercase(Locale.US).ifBlank { "RAW" }
    val isPendingRate = normPs in setOf("PENDING_RATE", "RATE_PENDING", "PENDING") ||
        (block.ratePerTon <= 0.0 && block.purchaseCost <= 0.0 && normPs != "REVERSED")
    val isRevisedRate = normPs == "REVISED"

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        border = CardDefaults.outlinedCardBorder().copy(
            brush = androidx.compose.ui.graphics.SolidColor(
                when {
                    isOrphanedUnpurchased || isPendingRate -> AmberPending
                    else -> BorderSubtle
                }
            )
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Header: Block # and status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                ) {
                    Text(
                        text = block.blockNumber,
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.CenterVertically)
                    )
                    val statusText = when (normCs) {
                        "RAW" -> "In Yard (Available)"
                        "PROCESSING", "IN_CUTTING" -> "At Gang Saw"
                        "SLICED" -> "Sliced"
                        "SOLD_RAW" -> "Sold Raw"
                        else -> normCs
                    }
                    StatusBadge(status = statusText, modifier = Modifier.align(Alignment.CenterVertically))
                    if (isPendingRate) {
                        StatusBadge(status = "RATE PENDING", modifier = Modifier.align(Alignment.CenterVertically))
                    } else if (isRevisedRate) {
                        StatusBadge(status = "RATE REVISED", modifier = Modifier.align(Alignment.CenterVertically))
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    CurrencyText(
                        amount = block.totalLandedCost,
                        color = if (isPendingRate) AmberPending else GoldPrimary,
                        fontSize = 16
                    )
                    if (isPendingRate) {
                        Text(
                            text = "Provisional (Freight Only)",
                            color = AmberPending,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            if (isOrphanedUnpurchased) {
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(AmberPending.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "⚠ NO PURCHASE RECORD (UNSAVED DRAFT STOCK)",
                        color = AmberPending,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                StoneChip(stoneColor = block.stoneColor)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Supplier: ${block.supplierName}",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Specs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Weight & Rate", color = TextMuted, fontSize = 11.sp)
                    Text(
                        text = if (isPendingRate) {
                            "${String.format(Locale.US, "%.1f", block.weightTons)} tons • Rate Pending"
                        } else {
                            "${String.format(Locale.US, "%.1f", block.weightTons)} tons @ Rs. ${String.format(Locale.US, "%,.0f", block.ratePerTon)}"
                        },
                        color = if (isPendingRate) AmberPending else TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Freight & Cost/Ton", color = TextMuted, fontSize = 11.sp)
                    CurrencyText(amount = block.freightCost, color = TextSecondary, fontSize = 12)
                    if (block.weightTons > 0.0 && block.totalLandedCost > 0.0) {
                        val costPerTon = block.totalLandedCost / block.weightTons
                        Text(
                            text = "Rs. ${String.format(Locale.US, "%,.0f", costPerTon)}/t landed",
                            color = TextMuted,
                            fontSize = 10.sp
                        )
                    }
                }
            }

            // Production & Cutting Details if dispatched or finished
            if (!block.cuttingCompany.isNullOrBlank() || block.cuttingCost > 0) {
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(SurfaceElevated)
                        .padding(8.dp)
                ) {
                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(text = "Cutting Co: ${block.cuttingCompany ?: "Cutter"}", color = AmberPending, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Text(text = "Charges: Rs. " + String.format(Locale.US, "%,.0f", block.cuttingCost), color = GoldLight, fontSize = 11.sp)
                        }
                        if (block.producedSqft > 0) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(text = "Yield: ${String.format(Locale.US, "%,.0f", block.producedSqft)} sqft", color = ProfitGreen, fontSize = 11.sp)
                                Text(text = "Total Prod Cost: Rs. " + String.format(Locale.US, "%,.0f", block.totalProductionCost), color = GoldPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Sale details if sold as raw block
            if (block.cuttingStatus == "SOLD_RAW") {
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(ProfitGreen.copy(alpha = 0.15f))
                        .padding(8.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(text = "Sold to: ${block.buyerName ?: "Customer"}", color = ProfitGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(text = "Sale: Rs. " + String.format(Locale.US, "%,.0f", block.saleAmount ?: 0.0), color = ProfitGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Action Buttons
            Spacer(modifier = Modifier.height(10.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isOrphanedUnpurchased) {
                    OutlinedButton(
                        onClick = onRemoveOrphaned,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, LossRed),
                        modifier = Modifier.height(40.dp).testTag("btn_remove_orphan_${block.blockNumber}")
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = "Remove Unpurchased Block", tint = LossRed, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Remove Unpurchased", color = LossRed, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                    }
                }
                if (normCs == "RAW") {
                    Button(
                        onClick = onSendForCutting,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary),
                        modifier = Modifier.height(40.dp).testTag("btn_send_cutting_${block.blockNumber}")
                    ) {
                        Icon(Icons.Default.ContentCut, contentDescription = null, tint = OnGoldAccent, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Send for Cutting", color = OnGoldAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                    }
                } else if (normCs == "PROCESSING" || normCs == "IN_CUTTING") {
                    Button(
                        onClick = onBulkProduce,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary),
                        modifier = Modifier.height(40.dp).testTag("btn_bulk_produce_${block.blockNumber}")
                    ) {
                        Icon(Icons.Default.Layers, contentDescription = null, tint = OnGoldAccent, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (productionMode == "AGGREGATE") "Aggregate Slabs" else "Bulk Slabs",
                            color = OnGoldAccent,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                    if (productionMode != "AGGREGATE") {
                        OutlinedButton(
                            onClick = onCompleteCutting,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(40.dp).testTag("btn_complete_cutting_${block.blockNumber}")
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, tint = ProfitGreen, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Full Details", color = ProfitGreen, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
                if (isPendingRate) {
                    Button(
                        onClick = onFinalizeRate,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AmberPending),
                        modifier = Modifier.height(40.dp).testTag("btn_finalize_rate_${block.blockNumber}")
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = OnGoldAccent, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Finalize Rate", color = OnGoldAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                    }
                } else if (!isOrphanedUnpurchased && (block.purchaseStatus == "FINALIZED" || isRevisedRate)) {
                    OutlinedButton(
                        onClick = onReviseRate,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle),
                        modifier = Modifier.height(40.dp).testTag("btn_revise_rate_${block.blockNumber}")
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = GoldLight, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Revise Rate", color = GoldLight, fontSize = 11.sp, maxLines = 1)
                    }
                }
                if (!isOrphanedUnpurchased && normCs !in listOf("SLICED", "SOLD_RAW", "REVERSED") && normPs != "REVERSED") {
                    OutlinedButton(
                        onClick = onEditWeightFreight,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, SkyBlue.copy(alpha = 0.7f)),
                        modifier = Modifier.height(40.dp).testTag("btn_edit_weight_freight_${block.blockNumber}")
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = SkyBlue, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Edit Wt/Frt", color = SkyBlue, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FinishedSlabsEnhancedTab(
    finishedSlabs: List<FinishedSlabEntity>,
    rawBlocks: List<RawBlockEntity>,
    slabWidths: List<SlabWidthEntity>,
    searchQuery: String,
    productionMode: String = "DIMENSION",
    onAdjustInventory: (FinishedSlabEntity) -> Unit,
    onOpenBulkProduction: (RawBlockEntity?) -> Unit,
    onOpenWidthsManager: () -> Unit
) {
    val activeSlabs = remember(finishedSlabs) {
        finishedSlabs.filter { it.status != "REVERSED" }
    }

    val q = searchQuery.trim().lowercase(Locale.ROOT)
    val filtered = activeSlabs.filter {
        q.isEmpty() ||
                it.slabId.lowercase(Locale.ROOT).contains(q) ||
                it.blockNumber.lowercase(Locale.ROOT).contains(q) ||
                it.stoneColor.lowercase(Locale.ROOT).contains(q) ||
                it.widthInches.toString().contains(q) ||
                it.lengthInches.toString().contains(q)
    }

    val totalAvailableSqft = filtered.sumOf { it.availableSqft }
    val totalProducedSqft = filtered.sumOf { it.totalSqft }
    val totalSoldSqft = filtered.sumOf { it.soldSqft }
    val totalValuation = filtered.sumOf { it.availableSqft * it.costPerSqft }

    // Group slabs by original block number (all blocks collapsed by default)
    val blockGroups = filtered.groupBy { it.blockNumber }
    var expandedBlocks by remember { mutableStateOf<Set<String>>(emptySet()) }
    val pendingSlabBlocks = remember(filtered, rawBlocks) {
        val pendingBlockNums = rawBlocks.filter { it.purchaseStatus == "PENDING_RATE" && it.cuttingStatus != "REVERSED" }
            .map { it.blockNumber.trim().uppercase(Locale.US) }.toSet()
        filtered.map { it.blockNumber.trim().uppercase(Locale.US) }.distinct().filter { it in pendingBlockNums }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("finished_slabs_list"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // SUMMARY BANNER & ACTION BAR
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Available Finished Slabs", color = TextSecondary, fontSize = 11.sp)
                            Text("${String.format(Locale.US, "%,.1f", totalAvailableSqft)} Sqft Ready", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = if (pendingSlabBlocks.isNotEmpty()) "Provisional Valuation (Excl. Stone Rate)" else "Stock Valuation at Cost",
                                color = if (pendingSlabBlocks.isNotEmpty()) AmberPending else TextSecondary,
                                fontSize = 11.sp
                            )
                            CurrencyText(amount = totalValuation, color = if (pendingSlabBlocks.isNotEmpty()) AmberPending else ProfitGreen, fontSize = 15)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Produced: ${String.format(Locale.US, "%,.0f", totalProducedSqft)} sqft",
                            color = TextMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "Sold: ${String.format(Locale.US, "%,.0f", totalSoldSqft)} sqft",
                            color = AmberPending,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${filtered.size} Records",
                            color = SkyBlue,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = BorderSubtle)
                    Spacer(modifier = Modifier.height(10.dp))

                    // Action buttons: Bulk Length / Aggregate Production & Manage Widths
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { onOpenBulkProduction(null) },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary),
                            modifier = Modifier.weight(1.3f).height(42.dp).testTag("btn_bulk_length_entry")
                        ) {
                            Icon(Icons.Default.Layers, contentDescription = null, tint = OnGoldAccent, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (productionMode == "AGGREGATE") "+ Aggregate Sqft Entry" else "+ Bulk Length Entry",
                                color = OnGoldAccent,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = onOpenWidthsManager,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.weight(1f).height(42.dp).testTag("btn_open_widths_manager")
                        ) {
                            Icon(Icons.Default.Straighten, contentDescription = null, tint = GoldLight, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Widths (6\"-48\")", color = GoldLight, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        if (blockGroups.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Default.Layers, contentDescription = null, tint = TextMuted, modifier = Modifier.size(36.dp))
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("No Finished Slabs Found", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            text = if (productionMode == "AGGREGATE") {
                                "Use Aggregate Sqft Entry to add total pieces & sqft produced from a block."
                            } else {
                                "Use Bulk Length Entry to record slabs cut from gang saw blocks."
                            },
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = { onOpenBulkProduction(null) },
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                        ) {
                            Text(
                                text = if (productionMode == "AGGREGATE") "Start Aggregate Sqft Entry" else "Start Bulk Length Entry",
                                color = OnGoldAccent,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        // Render each Block group as an expandable/collapsible card (collapsed by default)
        items(blockGroups.keys.toList(), key = { it }) { blockNum ->
            val blockSlabs = blockGroups[blockNum] ?: emptyList()
            val stoneColor = blockSlabs.firstOrNull()?.stoneColor ?: "Stone"
            val blockProducedSqft = blockSlabs.sumOf { it.totalSqft }
            val blockSoldSqft = blockSlabs.sumOf { it.soldSqft }
            val blockAvailSqft = blockSlabs.sumOf { it.availableSqft }
            val linkedRawBlock = rawBlocks.find { it.blockNumber == blockNum }
            val isBlockRatePending = linkedRawBlock?.purchaseStatus == "PENDING_RATE"
            val isExpanded = blockNum in expandedBlocks
            val toggleExpand: () -> Unit = {
                expandedBlocks = if (isExpanded) {
                    expandedBlocks - blockNum
                } else {
                    expandedBlocks + blockNum
                }
            }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("slab_block_card_$blockNum"),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(
                    brush = androidx.compose.ui.graphics.SolidColor(
                        if (isExpanded) GoldPrimary.copy(alpha = 0.65f) else BorderSubtle
                    )
                )
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Collapsed Summary Header (Always Visible — Tap to Expand/Collapse)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = toggleExpand)
                            .padding(14.dp)
                            .testTag("slab_block_toggle_$blockNum")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            ) {
                                Text(
                                    text = "Block #$blockNum",
                                    color = GoldPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                StoneChip(stoneColor = stoneColor)
                            }

                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(if (isExpanded) GoldPrimary.copy(alpha = 0.16f) else SurfaceElevated)
                                    .border(
                                        width = 1.dp,
                                        color = if (isExpanded) GoldPrimary.copy(alpha = 0.6f) else BorderSubtle,
                                        shape = CircleShape
                                    )
                                    .testTag("slab_block_arrow_$blockNum"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    contentDescription = if (isExpanded) "Collapse Block $blockNum slabs" else "Expand Block $blockNum slabs",
                                    tint = if (isExpanded) GoldPrimary else TextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        if (isBlockRatePending) {
                            Spacer(modifier = Modifier.height(6.dp))
                            StatusBadge(status = "RATE PENDING • PROVISIONAL COST")
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Block Summary Metrics (Total Slabs & Total Sq Ft)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(SurfaceElevated)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                val hasAggregateLots = blockSlabs.any { it.widthInches <= 0.0 || it.lengthInches <= 0.0 }
                                val totalPieces = blockSlabs.sumOf { maxOf(0, it.quantityPieces) }
                                Text(if (hasAggregateLots) "Slabs / Lots" else "Total Slabs", color = TextMuted, fontSize = 10.sp)
                                Text(
                                    text = if (hasAggregateLots) {
                                        "$totalPieces pcs (${blockSlabs.size} ${if (blockSlabs.size == 1) "lot" else "lots"})"
                                    } else {
                                        "${blockSlabs.size} ${if (blockSlabs.size == 1) "Slab" else "Slabs"}"
                                    },
                                    color = SkyBlue,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("Total Sq Ft", color = TextMuted, fontSize = 10.sp)
                                Text(
                                    text = "${String.format(Locale.US, "%,.1f", blockProducedSqft)} sq ft",
                                    color = TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.End
                            ) {
                                Text("Available", color = TextMuted, fontSize = 10.sp)
                                Text(
                                    text = "${String.format(Locale.US, "%,.1f", blockAvailSqft)} sq ft",
                                    color = if (blockAvailSqft > 0.0) ProfitGreen else TextMuted,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    // Expandable Slab Details Section (Shown Only When Expanded)
                    AnimatedVisibility(
                        visible = isExpanded,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                                .testTag("slab_block_details_$blockNum")
                        ) {
                            HorizontalDivider(color = BorderSubtle)
                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        text = "Sold: ${String.format(Locale.US, "%,.1f", blockSoldSqft)} sq ft",
                                        color = AmberPending,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Tap any slab to adjust",
                                        color = TextMuted,
                                        fontSize = 11.sp
                                    )
                                }
                                TextButton(
                                    onClick = { onOpenBulkProduction(linkedRawBlock) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.heightIn(min = 32.dp)
                                ) {
                                    Text("+ Add Slabs", color = GoldLight, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            // Sub-group slabs by Width (Aggregate lots use width <= 0.0)
                            val widthGroups = blockSlabs.groupBy {
                                if (it.widthInches <= 0.0 || it.lengthInches <= 0.0) 0.0 else it.widthInches
                            }.toSortedMap()

                            widthGroups.forEach { (width, slabsForWidth) ->
                                val isAggregateGroup = width <= 0.0
                                val widthProduced = slabsForWidth.sumOf { it.totalSqft }
                                val widthSold = slabsForWidth.sumOf { it.soldSqft }
                                val widthAvail = slabsForWidth.sumOf { it.availableSqft }
                                val widthLabel = if (width == width.toInt().toDouble()) "${width.toInt()}\"" else "$width\""

                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    color = SurfaceElevated
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(end = 6.dp)
                                            ) {
                                                Icon(
                                                    if (isAggregateGroup) Icons.Default.Layers else Icons.Default.Straighten,
                                                    contentDescription = null,
                                                    tint = GoldLight,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = if (isAggregateGroup) "Aggregate Stock (Sqft Lots)" else "Width: $widthLabel",
                                                    color = GoldLight,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = if (isAggregateGroup) {
                                                        "(${slabsForWidth.sumOf { it.quantityPieces }} pcs)"
                                                    } else {
                                                        "(${slabsForWidth.size} slabs)"
                                                    },
                                                    color = TextMuted,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }

                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Text(
                                                    text = "Prod: ${String.format(Locale.US, "%.0f", widthProduced)}s",
                                                    color = TextSecondary,
                                                    fontSize = 10.sp
                                                )
                                                Text(
                                                    text = "Sold: ${String.format(Locale.US, "%.0f", widthSold)}s",
                                                    color = AmberPending,
                                                    fontSize = 10.sp
                                                )
                                                Text(
                                                    text = "Avail: ${String.format(Locale.US, "%.0f", widthAvail)}s",
                                                    color = ProfitGreen,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(8.dp))

                                        // Individual Slabs or Aggregate Lots in FlowRow
                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            slabsForWidth.forEach { slab ->
                                                val isSoldOut = slab.status == "SOLD_OUT" || slab.availableSqft <= 0
                                                val isAggregateSlab = slab.widthInches <= 0.0 || slab.lengthInches <= 0.0
                                                val lenLabel = if (slab.lengthInches == slab.lengthInches.toInt().toDouble()) "${slab.lengthInches.toInt()}\"" else "${slab.lengthInches}\""

                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(if (isSoldOut) SurfaceCard.copy(alpha = 0.6f) else SurfaceCard)
                                                        .border(
                                                            width = 1.dp,
                                                            color = if (isSoldOut) BorderSubtle.copy(alpha = 0.5f) else if (slab.availableSqft > 0) ProfitGreen.copy(alpha = 0.45f) else BorderSubtle,
                                                            shape = RoundedCornerShape(8.dp)
                                                        )
                                                        .clickable { onAdjustInventory(slab) }
                                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                                ) {
                                                    Column {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                        ) {
                                                            Text(
                                                                text = if (isAggregateSlab) {
                                                                    "${slab.quantityPieces} pcs • ${String.format(Locale.US, "%.1f", slab.availableSqft)} avail"
                                                                } else {
                                                                    "L: $lenLabel"
                                                                },
                                                                color = if (isSoldOut) TextMuted else TextPrimary,
                                                                fontSize = 12.sp,
                                                                fontWeight = FontWeight.Bold
                                                            )
                                                            Text(
                                                                text = "(${String.format(Locale.US, "%.1f", slab.totalSqft)} sqft)",
                                                                color = if (isSoldOut) TextMuted else GoldLight,
                                                                fontSize = 10.sp
                                                            )
                                                        }
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                        ) {
                                                            Text(
                                                                text = slab.slabId,
                                                                color = TextMuted,
                                                                fontSize = 9.sp,
                                                                maxLines = 1
                                                            )
                                                            Box(
                                                                modifier = Modifier
                                                                    .size(6.dp)
                                                                    .clip(CircleShape)
                                                                    .background(if (isSoldOut) AmberPending else ProfitGreen)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(90.dp)) }
    }
}

@Composable
fun CuttingRecordsEnhancedTab(
    cuttingRecords: List<CuttingRecordEntity>,
    searchQuery: String
) {
    val activeRecords = remember(cuttingRecords) {
        cuttingRecords.filter { it.status != "REVERSED" }
    }

    val q = searchQuery.trim().lowercase(Locale.ROOT)
    val filtered = activeRecords.filter {
        q.isEmpty() ||
                it.id.lowercase(Locale.ROOT).contains(q) ||
                it.blockNumber.lowercase(Locale.ROOT).contains(q) ||
                it.cutterName.lowercase(Locale.ROOT).contains(q)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(filtered, key = { it.id }) { record ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Cutting Log #${record.id}",
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        StatusBadge(status = record.status)
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = "Block: ${record.blockNumber}  •  Cutter: ${record.cutterName}", color = SkyBlue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Dispatch Weight & Rate", color = TextMuted, fontSize = 11.sp)
                            Text(
                                text = "${String.format(Locale.US, "%.1f", record.dispatchWeightTons)} tons @ Rs. ${String.format(Locale.US, "%,.0f", record.cuttingRatePerTon)}/ton",
                                color = TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Total Cutting Cost", color = TextMuted, fontSize = 11.sp)
                            CurrencyText(amount = if (record.totalCuttingCost > 0) record.totalCuttingCost else record.cutterCharges, color = GoldPrimary, fontSize = 14)
                        }
                    }

                    val addtlCharges = record.bladeCharges + record.laborCharges + record.loadingUnloadingCharges + record.transportCharges
                    if (addtlCharges > 0) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Addtl Charges: Blade: Rs. ${record.bladeCharges.toInt()} | Labor: Rs. ${record.laborCharges.toInt()} | Transport: Rs. ${record.transportCharges.toInt()}",
                            color = TextMuted,
                            fontSize = 10.sp
                        )
                    }

                    if (record.producedSqft > 0) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(text = "Produced Slabs: ${String.format(Locale.US, "%,.0f", record.producedSqft)} sqft", color = ProfitGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            if (record.wasteTons > 0) {
                                Text(text = "Waste: ${record.wasteTons} tons", color = LossRed, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(90.dp)) }
    }
}

// DIALOG 1: SEND BLOCK FOR CUTTING IMPLEMENTATION
@Composable
fun SendBlockForCuttingDialog(
    block: RawBlockEntity,
    accounts: List<AccountEntity>,
    onDismiss: () -> Unit,
    onConfirmDispatch: (cutterName: String, dateStr: String, weight: Double, rate: Double, blade: Double, labor: Double, loading: Double, transport: Double, paidNow: Double, cashAccId: String, notes: String) -> Unit
) {
    val scrollState = rememberScrollState()

    var cutterName by remember { mutableStateOf(block.cuttingCompany ?: "Al-Madina Gang Saw") }
    var dispatchDateString by remember { mutableStateOf(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())) }
    var dispatchWeightText by remember { mutableStateOf(block.weightTons.toString()) }
    var ratePerTonText by remember { mutableStateOf("10000") } // Default PKR 10,000 per ton as specified

    var bladeChargesText by remember { mutableStateOf("0") }
    var laborChargesText by remember { mutableStateOf("0") }
    var loadingChargesText by remember { mutableStateOf("0") }
    var transportChargesText by remember { mutableStateOf("0") }

    var paidNowText by remember { mutableStateOf("0") }
    val cashBankAccounts = remember(accounts) {
        accounts.filter {
            it.isActive &&
                it.category == AccountCategory.ASSET.name && (
                it.subCategory == AccountSubCategory.CASH.name ||
                    it.subCategory == AccountSubCategory.BANK.name ||
                    it.partyType == "CASH_HOLDER"
                )
        }
    }
    var cashAccountId by remember(cashBankAccounts) {
        mutableStateOf(
            cashBankAccounts.firstOrNull { it.id == "acc_cash_muhammad" }?.id
                ?: cashBankAccounts.firstOrNull()?.id
                ?: "acc_cash_muhammad"
        )
    }
    var notes by remember { mutableStateOf("") }

    val cashDropdownItems = remember(cashBankAccounts) {
        cashBankAccounts.map { acc ->
            val label = if (acc.subCategory == AccountSubCategory.BANK.name) "Bank Account" else "Cash Account"
            DropdownItem(acc.id, acc.name, subtitle = label, icon = Icons.Default.Payments)
        }
    }
    val selectedCashName = cashBankAccounts.find { it.id == cashAccountId }?.name
        ?: cashBankAccounts.firstOrNull()?.name
        ?: "Select Account"

    val cutterAccounts = accounts.filter { it.partyType == "CUTTING_COMPANY" || it.id.startsWith("acc_cutter_") }
    val cutterDropdownItems = cutterAccounts.map {
        DropdownItem(it.name.replace("– Cutting Payable", "").trim(), it.name.replace("– Cutting Payable", "").trim(), subtitle = "Cutting Company", icon = Icons.Default.Engineering)
    }

    val computedNormal = (dispatchWeightText.toDoubleOrNull() ?: 0.0) * (ratePerTonText.toDoubleOrNull() ?: 0.0)
    val computedAddtl = (bladeChargesText.toDoubleOrNull() ?: 0.0) + (laborChargesText.toDoubleOrNull() ?: 0.0) + (loadingChargesText.toDoubleOrNull() ?: 0.0) + (transportChargesText.toDoubleOrNull() ?: 0.0)
    val computedTotal = computedNormal + computedAddtl

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .clip(RoundedCornerShape(20.dp)),
            color = SurfaceDark
        ) {
            Column(modifier = Modifier.padding(18.dp).verticalScroll(scrollState)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Send Block for Cutting", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("Block: ${block.blockNumber} (${block.stoneColor}, ${block.weightTons}T)", color = GoldPrimary, fontSize = 12.sp)
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                SmartSearchableDropdown(
                    label = "Cutting Company / Gang Saw",
                    selectedValue = cutterName,
                    items = cutterDropdownItems,
                    onItemSelected = { item -> cutterName = item.title },
                    placeholder = "Select or enter cutting company...",
                    leadIcon = Icons.Default.Engineering,
                    allowQuickCreate = true,
                    quickCreateLabelPrefix = "Add Cutter",
                    onQuickCreate = { typed -> cutterName = typed },
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = dispatchDateString,
                        onValueChange = { dispatchDateString = it },
                        label = { Text("Dispatch Date", maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
                        value = dispatchWeightText,
                        onValueChange = { dispatchWeightText = it },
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
                }

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = ratePerTonText,
                    onValueChange = { ratePerTonText = it },
                    label = { Text("Cutting Rate per Ton (PKR)") },
                    placeholder = { Text("10000") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))
                Text("Additional Cutting Charges", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(4.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = bladeChargesText,
                        onValueChange = { bladeChargesText = it },
                        label = { Text("Blade Charges", maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
                    OutlinedTextField(
                        value = laborChargesText,
                        onValueChange = { laborChargesText = it },
                        label = { Text("Labor Charges", maxLines = 1, overflow = TextOverflow.Ellipsis) },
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

                Spacer(modifier = Modifier.height(8.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = loadingChargesText,
                        onValueChange = { loadingChargesText = it },
                        label = { Text("Loading / Unloading", maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
                    OutlinedTextField(
                        value = transportChargesText,
                        onValueChange = { transportChargesText = it },
                        label = { Text("Transportation", maxLines = 1, overflow = TextOverflow.Ellipsis) },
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

                // Cost Summary Box
                Spacer(modifier = Modifier.height(14.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = SurfaceElevated)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Normal Charges (${dispatchWeightText}T @ Rs. $ratePerTonText):", color = TextSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            CurrencyText(amount = computedNormal, color = TextPrimary, fontSize = 13)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Additional Charges Total:", color = TextSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            CurrencyText(amount = computedAddtl, color = TextPrimary, fontSize = 13)
                        }
                HorizontalDivider(color = BorderSubtle, modifier = Modifier.padding(vertical = 6.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("TOTAL CUTTING COST:", color = GoldPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            CurrencyText(amount = computedTotal, color = GoldPrimary, fontSize = 16, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = paidNowText,
                    onValueChange = { paidNowText = it },
                    label = { Text("Advance / Paid Now (PKR)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                SmartSearchableDropdown(
                    label = "Paid From (Cash / Bank Account)",
                    selectedValue = selectedCashName,
                    items = cashDropdownItems,
                    onItemSelected = { item -> cashAccountId = item.id },
                    placeholder = "Select Cash or Bank account...",
                    leadIcon = Icons.Default.Payments,
                    allowQuickCreate = false,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        val w = dispatchWeightText.toDoubleOrNull() ?: block.weightTons
                        val r = ratePerTonText.toDoubleOrNull() ?: 10000.0
                        val b = bladeChargesText.toDoubleOrNull() ?: 0.0
                        val l = laborChargesText.toDoubleOrNull() ?: 0.0
                        val lo = loadingChargesText.toDoubleOrNull() ?: 0.0
                        val tr = transportChargesText.toDoubleOrNull() ?: 0.0
                        val pd = paidNowText.toDoubleOrNull() ?: 0.0

                        onConfirmDispatch(cutterName, dispatchDateString, w, r, b, l, lo, tr, pd, cashAccountId, notes)
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                ) {
                    Text("DISPATCH & UPDATE LEDGER", color = OnGoldAccent, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// DIALOG 2: COMPLETE CUTTING & SLAB PRODUCTION IMPLEMENTATION
@Composable
fun CompleteCuttingDialog(
    block: RawBlockEntity,
    cuttingRecord: CuttingRecordEntity?,
    onDismiss: () -> Unit,
    onConfirmCompletion: (completionDate: String, slabs: List<ProducedSlabEntryInput>, wasteTons: Double, wasteSqft: Double, isPartial: Boolean, notes: String) -> Unit
) {
    val scrollState = rememberScrollState()

    var completionDateString by remember { mutableStateOf(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())) }
    var wasteTonsText by remember { mutableStateOf("1.0") }
    var wasteSqftText by remember { mutableStateOf("0") }
    var isPartialProduction by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf("") }

    // Multi-slab entries list
    val slabEntries = remember {
        mutableStateListOf(
            ProducedSlabEntryInput(
                slabId = "${block.blockNumber}-A",
                stoneColor = block.stoneColor,
                lengthInches = 120.0,
                widthInches = 72.0,
                quantityPieces = 25,
                estimatedSellingRate = 480.0
            )
        )
    }

    val totalBlockProductionCost = block.totalLandedCost + block.cuttingCost
    val totalProducedSqft = slabEntries.sumOf { it.computedSqft }
    val allocatedCostPerSqft = if (totalProducedSqft > 0) totalBlockProductionCost / totalProducedSqft else 0.0

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .clip(RoundedCornerShape(20.dp)),
            color = SurfaceDark
        ) {
            Column(modifier = Modifier.padding(18.dp).verticalScroll(scrollState)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Complete Cutting & Production", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("Block ${block.blockNumber} (${block.stoneColor})", color = GoldPrimary, fontSize = 12.sp)
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Costing Formula Banner
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = SurfaceElevated)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        if (block.purchaseStatus == "PENDING_RATE") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(AmberPending.copy(alpha = 0.14f))
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Warning, contentDescription = "Rate Pending", tint = AmberPending, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "RATE PENDING (Provisional Cost): Stone purchase rate not finalized yet. Only freight & cutting charges are currently allocated; slab cost will auto-update upon rate finalization.",
                                    color = AmberPending,
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Block Landed Cost:", color = TextSecondary, fontSize = 11.sp)
                            CurrencyText(amount = block.totalLandedCost, color = TextPrimary, fontSize = 12)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Total Cutting Charges:", color = TextSecondary, fontSize = 11.sp)
                            CurrencyText(amount = block.cuttingCost, color = TextPrimary, fontSize = 12)
                        }
                        HorizontalDivider(color = BorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                if (block.purchaseStatus == "PENDING_RATE") "PROVISIONAL PRODUCTION COST:" else "TOTAL PRODUCTION COST:",
                                color = if (block.purchaseStatus == "PENDING_RATE") AmberPending else GoldPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            CurrencyText(
                                amount = totalBlockProductionCost,
                                color = if (block.purchaseStatus == "PENDING_RATE") AmberPending else GoldPrimary,
                                fontSize = 14,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                if (block.purchaseStatus == "PENDING_RATE") "Provisional Cost per Sqft:" else "Allocated Cost per Sqft:",
                                color = if (block.purchaseStatus == "PENDING_RATE") AmberPending else ProfitGreen,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "Rs. " + String.format(Locale.US, "%.2f", allocatedCostPerSqft) + " / sqft",
                                color = if (block.purchaseStatus == "PENDING_RATE") AmberPending else ProfitGreen,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Multi Slabs Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Produced Slabs Lots", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))

                    TextButton(onClick = {
                        val nextSuffix = ('A' + slabEntries.size).toString()
                        slabEntries.add(
                            ProducedSlabEntryInput(
                                slabId = "${block.blockNumber}-$nextSuffix",
                                stoneColor = block.stoneColor,
                                lengthInches = 100.0,
                                widthInches = 60.0,
                                quantityPieces = 10,
                                estimatedSellingRate = 480.0
                            )
                        )
                    }) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = GoldPrimary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("+ Add Slab Lot", color = GoldPrimary, fontSize = 12.sp)
                    }
                }

                // Slabs list
                slabEntries.forEachIndexed { index, entry ->
                    var ref by remember { mutableStateOf(entry.slabId) }
                    var lenText by remember { mutableStateOf(entry.lengthInches.toInt().toString()) }
                    var widText by remember { mutableStateOf(entry.widthInches.toInt().toString()) }
                    var qtyText by remember { mutableStateOf(entry.quantityPieces.toString()) }
                    var rateText by remember { mutableStateOf(entry.estimatedSellingRate.toInt().toString()) }

                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                        border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Lot #${index + 1}: $ref", color = SkyBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                if (slabEntries.size > 1) {
                                    IconButton(onClick = { slabEntries.removeAt(index) }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = LossRed, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(
                                    value = lenText,
                                    onValueChange = {
                                        lenText = it
                                        val l = it.toDoubleOrNull() ?: 0.0
                                        val w = widText.toDoubleOrNull() ?: 0.0
                                        val q = qtyText.toIntOrNull() ?: 1
                                        slabEntries[index] = slabEntries[index].copy(lengthInches = l, widthInches = w, quantityPieces = q)
                                    },
                                    label = { Text("Length (\")", fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(10.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = GoldPrimary,
                                        unfocusedBorderColor = BorderSubtle,
                                        focusedTextColor = TextPrimary,
                                        unfocusedTextColor = TextPrimary
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = widText,
                                    onValueChange = {
                                        widText = it
                                        val l = lenText.toDoubleOrNull() ?: 0.0
                                        val w = it.toDoubleOrNull() ?: 0.0
                                        val q = qtyText.toIntOrNull() ?: 1
                                        slabEntries[index] = slabEntries[index].copy(lengthInches = l, widthInches = w, quantityPieces = q)
                                    },
                                    label = { Text("Width (\")", fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(10.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = GoldPrimary,
                                        unfocusedBorderColor = BorderSubtle,
                                        focusedTextColor = TextPrimary,
                                        unfocusedTextColor = TextPrimary
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = qtyText,
                                    onValueChange = {
                                        qtyText = it
                                        val l = lenText.toDoubleOrNull() ?: 0.0
                                        val w = widText.toDoubleOrNull() ?: 0.0
                                        val q = it.toIntOrNull() ?: 1
                                        slabEntries[index] = slabEntries[index].copy(lengthInches = l, widthInches = w, quantityPieces = q)
                                    },
                                    label = { Text("Pieces", fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(10.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = GoldPrimary,
                                        unfocusedBorderColor = BorderSubtle,
                                        focusedTextColor = TextPrimary,
                                        unfocusedTextColor = TextPrimary
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            Spacer(modifier = Modifier.height(4.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    text = "Yield: ${String.format(Locale.US, "%,.1f", slabEntries[index].computedSqft)} sqft",
                                    color = ProfitGreen,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Cost: Rs. ${String.format(Locale.US, "%.1f", allocatedCostPerSqft)}/sqft",
                                    color = GoldLight,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Wastage & Partial settings
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = wasteTonsText,
                        onValueChange = { wasteTonsText = it },
                        label = { Text("Wastage (Tons)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
                        value = wasteSqftText,
                        onValueChange = { wasteSqftText = it },
                        label = { Text("Damaged/Waste (Sqft)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Switch(
                        checked = isPartialProduction,
                        onCheckedChange = { isPartialProduction = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = GoldPrimary)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text("Partial Production", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text("Leave remaining block at gang saw for subsequent cuts", color = TextMuted, fontSize = 10.sp)
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        val wt = wasteTonsText.toDoubleOrNull() ?: 0.0
                        val ws = wasteSqftText.toDoubleOrNull() ?: 0.0
                        onConfirmCompletion(completionDateString, slabEntries.toList(), wt, ws, isPartialProduction, notes)
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ProfitGreen)
                ) {
                    Text("FINALIZE & TRANSFER TO SLABS INVENTORY", color = OnGoldAccent, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// DIALOG 3: STOCK ADJUSTMENT IMPLEMENTATION
@Composable
fun StockAdjustmentDialog(
    slab: FinishedSlabEntity,
    onDismiss: () -> Unit,
    onConfirmAdjustment: (adjustmentSqft: Double, reason: String) -> Unit
) {
    var adjustmentSqftText by remember { mutableStateOf("") }
    var isDeduction by remember { mutableStateOf(true) }
    var reason by remember { mutableStateOf("Damaged during yard transport") }

    val rawSqft = adjustmentSqftText.toDoubleOrNull() ?: 0.0
    val effectiveAdjustment = if (isDeduction) -rawSqft else rawSqft
    val resultingAvailable = slab.availableSqft + effectiveAdjustment
    val isValid = resultingAvailable >= 0.0 && rawSqft > 0.0

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxWidth(0.94f).clip(RoundedCornerShape(18.dp)), color = SurfaceDark) {
            Column(modifier = Modifier.padding(18.dp).verticalScroll(rememberScrollState())) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Slab Inventory Adjustment", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text("Slab: ${slab.slabId} (${slab.stoneColor})", color = GoldPrimary, fontSize = 12.sp)
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text("Current Available: ${String.format(Locale.US, "%,.0f", slab.availableSqft)} sqft", color = TextSecondary, fontSize = 12.sp)

                Spacer(modifier = Modifier.height(12.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isDeduction) LossRed else SurfaceCard)
                            .clickable { isDeduction = true }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Deduct / Damage", color = if (isDeduction) Color.White else TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (!isDeduction) ProfitGreen else SurfaceCard)
                            .clickable { isDeduction = false }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Add / Stock In", color = if (!isDeduction) OnGoldAccent else TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = adjustmentSqftText,
                    onValueChange = { adjustmentSqftText = it },
                    label = { Text("Adjustment Quantity (Sqft)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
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
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("Reason for Adjustment") },
                    placeholder = { Text("e.g. Broken in handling or recount") },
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

                Text(
                    text = "Resulting Available: ${String.format(Locale.US, "%,.1f", resultingAvailable)} sqft",
                    color = if (isValid) ProfitGreen else LossRed,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        if (isValid) {
                            onConfirmAdjustment(effectiveAdjustment, reason)
                        }
                    },
                    enabled = isValid,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = if (isDeduction) LossRed else ProfitGreen)
                ) {
                    Text("APPLY AUDITED ADJUSTMENT", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// DIALOG 4: STONE COLOR MANAGEMENT IMPLEMENTATION
@Composable
fun StoneColorManagerDialog(
    colors: List<StoneColorEntity>,
    onDismiss: () -> Unit,
    onSaveColor: (StoneColorEntity) -> Unit,
    onDeleteColor: (String) -> Unit
) {
    var newColorName by remember { mutableStateOf("") }
    var newColorDesc by remember { mutableStateOf("") }
    var showAddForm by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxWidth(0.94f).clip(RoundedCornerShape(18.dp)), color = SurfaceDark) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Stone Varieties & Colors", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(end = 8.dp))
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Text("Add, activate or deactivate stone varieties in your system.", color = TextMuted, fontSize = 11.sp)

                Spacer(modifier = Modifier.height(12.dp))

                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(colors, key = { it.name }) { col ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(SurfaceCard)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            ) {
                                Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(GoldPrimary))
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(text = col.name, color = if (col.isActive) TextPrimary else TextMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    if (col.description.isNotBlank()) {
                                        Text(text = col.description, color = TextMuted, fontSize = 10.sp)
                                    }
                                }
                            }

                            Switch(
                                checked = col.isActive,
                                onCheckedChange = { active ->
                                    onSaveColor(col.copy(isActive = active))
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = GoldPrimary)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (!showAddForm) {
                    OutlinedButton(
                        onClick = { showAddForm = true },
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = GoldPrimary)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("+ Add New Stone Color", color = GoldPrimary)
                    }
                } else {
                    OutlinedTextField(
                        value = newColorName,
                        onValueChange = { newColorName = it },
                        label = { Text("Variety / Color Name") },
                        placeholder = { Text("e.g. Royal Portoro") },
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
                    OutlinedTextField(
                        value = newColorDesc,
                        onValueChange = { newColorDesc = it },
                        label = { Text("Description (optional)") },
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
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (newColorName.isNotBlank()) {
                                    onSaveColor(StoneColorEntity(newColorName.trim(), newColorDesc.trim(), isActive = true))
                                    newColorName = ""
                                    newColorDesc = ""
                                    showAddForm = false
                                }
                            },
                            modifier = Modifier.weight(1f).height(44.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                        ) {
                            Text("Save Color", color = OnGoldAccent, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { showAddForm = false },
                            modifier = Modifier.weight(1f).height(44.dp),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Cancel", color = TextSecondary)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun BulkSlabProductionDialog(
    rawBlocks: List<RawBlockEntity>,
    cuttingRecords: List<CuttingRecordEntity>,
    preselectedBlock: RawBlockEntity?,
    slabWidths: List<SlabWidthEntity>,
    productionMode: String = "DIMENSION",
    onDismiss: () -> Unit,
    onAddCustomWidth: (Double) -> Unit,
    onConfirmBulkProduction: (
        blockNumber: String,
        completionDate: String,
        slabs: List<BulkSlabItemInput>,
        estimatedSellingRate: Double,
        wasteTons: Double,
        wasteSqft: Double,
        isPartial: Boolean,
        notes: String
    ) -> Unit,
    onConfirmAggregateProduction: ((
        blockNumber: String,
        completionDate: String,
        totalPieces: Int,
        producedSqft: Double,
        estimatedSellingRate: Double,
        wasteTons: Double,
        wasteSqft: Double,
        isPartial: Boolean,
        notes: String
    ) -> Unit)? = null
) {
    val scrollState = rememberScrollState()

    // Available blocks that can be cut/yielded
    val eligibleBlocks = remember(rawBlocks) {
        val validBlocks = rawBlocks.filter {
            it.cuttingStatus != "REVERSED" && it.purchaseStatus != "REVERSED" && it.cuttingStatus != "SOLD_RAW"
        }
        val inProcessing = validBlocks.filter { it.cuttingStatus == "PROCESSING" || it.cuttingStatus == "IN_CUTTING" }
        if (inProcessing.isNotEmpty()) inProcessing else validBlocks
    }

    var selectedBlockNumber by remember {
        mutableStateOf(preselectedBlock?.blockNumber ?: eligibleBlocks.firstOrNull()?.blockNumber ?: "")
    }

    if (productionMode == "AGGREGATE") {
        val aggBlock = rawBlocks.find { it.blockNumber == selectedBlockNumber }
        var aggPiecesText by remember { mutableStateOf("") }
        var aggSqftText by remember { mutableStateOf("") }
        var completionDateString by remember { mutableStateOf(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())) }
        var estimatedSellingRateText by remember { mutableStateOf("480") }
        var wasteTonsText by remember { mutableStateOf("0") }
        var wasteSqftText by remember { mutableStateOf("0") }
        var isPartialProduction by remember { mutableStateOf(false) }
        var notes by remember { mutableStateOf("") }
        var aggErrorMsg by remember { mutableStateOf<String?>(null) }

        val enteredSqft = aggSqftText.toDoubleOrNull() ?: 0.0
        val aggTotalBlockCost = (aggBlock?.totalLandedCost ?: 0.0) + (aggBlock?.cuttingCost ?: 0.0)
        val cumulativeSqftEstimate = (aggBlock?.producedSqft ?: 0.0) + enteredSqft
        val aggCostPerSqft = if (cumulativeSqftEstimate > 0.0) aggTotalBlockCost / cumulativeSqftEstimate else 0.0

        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.96f)
                    .clip(RoundedCornerShape(20.dp))
                    .testTag("aggregate_production_dialog"),
                color = SurfaceDark
            ) {
                Column(
                    modifier = Modifier
                        .padding(18.dp)
                        .verticalScroll(scrollState)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Aggregate Sqft Slab Production", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text("Select block and enter total slabs & total produced sqft directly", color = GoldPrimary, fontSize = 11.sp)
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))

                    val aggBlockItems = eligibleBlocks.map { b ->
                        DropdownItem(
                            id = b.blockNumber,
                            title = "Block #${b.blockNumber} (${b.stoneColor})",
                            subtitle = "Weight: ${b.weightTons}T • Landed: Rs. ${String.format(Locale.US, "%,.0f", b.totalLandedCost)} • Status: ${b.cuttingStatus}",
                            badge = "${b.weightTons} Tons",
                            icon = Icons.Default.GridOn
                        )
                    }

                    SmartSearchableDropdown(
                        label = "Select Raw Block",
                        selectedValue = selectedBlockNumber,
                        items = aggBlockItems,
                        onItemSelected = { item ->
                            selectedBlockNumber = item.id
                            aggErrorMsg = null
                        },
                        placeholder = if (eligibleBlocks.isEmpty()) "No eligible blocks available" else "Search block being cut...",
                        leadIcon = Icons.Default.GridOn,
                        allowQuickCreate = false,
                        modifier = Modifier.fillMaxWidth()
                    )

                    aggBlock?.let { blk ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceElevated)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Stone: ${blk.stoneColor} • ${blk.weightTons} Tons", color = TextSecondary, fontSize = 11.sp)
                                    Text("Landed Cost: Rs. ${String.format(Locale.US, "%,.0f", blk.totalLandedCost)}", color = TextPrimary, fontSize = 11.sp)
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Cutting Charges: Rs. ${String.format(Locale.US, "%,.0f", blk.cuttingCost)}", color = TextSecondary, fontSize = 11.sp)
                                    Text("Total Cost: Rs. ${String.format(Locale.US, "%,.0f", aggTotalBlockCost)}", color = GoldPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                if (enteredSqft > 0.0) {
                                    HorizontalDivider(color = BorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Allocated Cost per Sqft:", color = ProfitGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        Text("Rs. ${String.format(Locale.US, "%.2f", aggCostPerSqft)} / sqft", color = ProfitGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = aggPiecesText,
                            onValueChange = {
                                aggPiecesText = it
                                aggErrorMsg = null
                            },
                            label = { Text("Total Slabs (Pieces)") },
                            placeholder = { Text("e.g. 20") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f).testTag("agg_pieces_input"),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = GoldPrimary,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            shape = RoundedCornerShape(10.dp)
                        )

                        OutlinedTextField(
                            value = aggSqftText,
                            onValueChange = {
                                aggSqftText = it
                                aggErrorMsg = null
                            },
                            label = { Text("Total Produced Sqft") },
                            placeholder = { Text("e.g. 1200") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f).testTag("agg_sqft_input"),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = GoldPrimary,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            shape = RoundedCornerShape(10.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = completionDateString,
                            onValueChange = { completionDateString = it },
                            label = { Text("Completion Date") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = GoldPrimary,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            shape = RoundedCornerShape(10.dp)
                        )

                        OutlinedTextField(
                            value = estimatedSellingRateText,
                            onValueChange = { estimatedSellingRateText = it },
                            label = { Text("Est. Rate / Sqft (Rs.)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f).testTag("agg_rate_input"),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = GoldPrimary,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            shape = RoundedCornerShape(10.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = wasteTonsText,
                            onValueChange = { wasteTonsText = it },
                            label = { Text("Waste (Tons)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = GoldPrimary,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            shape = RoundedCornerShape(10.dp)
                        )

                        OutlinedTextField(
                            value = wasteSqftText,
                            onValueChange = { wasteSqftText = it },
                            label = { Text("Waste (Sqft)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = GoldPrimary,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            shape = RoundedCornerShape(10.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Switch(
                            checked = isPartialProduction,
                            onCheckedChange = { isPartialProduction = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = GoldPrimary)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Partial Production (Keep block in cutting for additional slabs)",
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("Production Notes (optional)") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GoldPrimary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )

                    aggErrorMsg?.let { err ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(text = err, color = LossRed, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)
                    ) {
                        OutlinedButton(onClick = onDismiss) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = {
                                if (selectedBlockNumber.isBlank()) {
                                    aggErrorMsg = "Please select a raw block."
                                    return@Button
                                }
                                val pieces = aggPiecesText.toIntOrNull()
                                val sqft = aggSqftText.toDoubleOrNull()
                                if (pieces == null || pieces <= 0) {
                                    aggErrorMsg = "Enter a valid number of slabs (pieces > 0)."
                                    return@Button
                                }
                                if (sqft == null || sqft <= 0.0) {
                                    aggErrorMsg = "Enter valid total produced square feet (> 0)."
                                    return@Button
                                }
                                val estRate = estimatedSellingRateText.toDoubleOrNull() ?: 0.0
                                val wasteT = wasteTonsText.toDoubleOrNull() ?: 0.0
                                val wasteSq = wasteSqftText.toDoubleOrNull() ?: 0.0
                                onConfirmAggregateProduction?.invoke(
                                    selectedBlockNumber,
                                    completionDateString.ifBlank { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) },
                                    pieces,
                                    sqft,
                                    estRate,
                                    wasteT,
                                    wasteSq,
                                    isPartialProduction,
                                    notes
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary),
                            modifier = Modifier.testTag("agg_confirm_button")
                        ) {
                            Text("Add to Finished Stock", color = OnGoldAccent, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        return
    }

    val currentBlock = rawBlocks.find { it.blockNumber == selectedBlockNumber }

    // Active widths: standard 6, 12, 18, 24, 30, 36, 48 + custom widths
    val activeWidthsList = remember(slabWidths) {
        val list = slabWidths.filter { it.isActive }.map { it.widthInches }
        if (list.isNotEmpty()) list.sorted() else listOf(6.0, 12.0, 18.0, 24.0, 30.0, 36.0, 48.0)
    }

    var selectedWidth by remember {
        mutableDoubleStateOf(if (activeWidthsList.contains(24.0)) 24.0 else activeWidthsList.firstOrNull() ?: 24.0)
    }

    var lengthInputText by remember { mutableStateOf("") }
    val stagedSlabs = remember { mutableStateListOf<BulkSlabItemInput>() }

    var completionDateString by remember { mutableStateOf(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())) }
    var estimatedSellingRateText by remember { mutableStateOf("480") }
    var wasteTonsText by remember { mutableStateOf("0.5") }
    var wasteSqftText by remember { mutableStateOf("0") }
    var isPartialProduction by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf("") }

    var showAddCustomWidthInline by remember { mutableStateOf(false) }
    var newCustomWidthText by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun addLengths(input: String) {
        if (input.isBlank()) return
        val tokens = input.split(',', ' ', '\n', '\t').map { it.trim() }.filter { it.isNotEmpty() }
        var addedCount = 0
        for (token in tokens) {
            val len = token.toDoubleOrNull()
            if (len != null && len > 0.0) {
                val sqft = (selectedWidth * len) / 144.0
                stagedSlabs.add(BulkSlabItemInput(widthInches = selectedWidth, lengthInches = len, computedSqft = sqft))
                addedCount++
            }
        }
        if (addedCount > 0) {
            lengthInputText = ""
            errorMessage = null
        }
    }

    val totalProducedSqft = stagedSlabs.sumOf { it.computedSqft }
    val totalBlockCost = (currentBlock?.totalLandedCost ?: 0.0) + (currentBlock?.cuttingCost ?: 0.0)
    val allocatedCostPerSqft = if (totalProducedSqft > 0) totalBlockCost / totalProducedSqft else 0.0

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .clip(RoundedCornerShape(20.dp)),
            color = SurfaceDark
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
                            text = "Bulk Slab Production",
                            color = TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Rapid length-by-length entry with auto sqft (W×L÷144)",
                            color = GoldPrimary,
                            fontSize = 11.sp
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // BLOCK SELECTOR
                val blockItems = eligibleBlocks.map { b ->
                    DropdownItem(
                        id = b.blockNumber,
                        title = "Block #${b.blockNumber} (${b.stoneColor})",
                        subtitle = "Weight: ${b.weightTons}T • Landed: Rs. ${String.format(Locale.US, "%,.0f", b.totalLandedCost)} • Status: ${b.cuttingStatus}",
                        badge = "${b.weightTons} Tons",
                        icon = Icons.Default.GridOn
                    )
                }

                SmartSearchableDropdown(
                    label = "Select Block Number",
                    selectedValue = selectedBlockNumber,
                    items = blockItems,
                    onItemSelected = { item -> selectedBlockNumber = item.id },
                    placeholder = "Select block being cut...",
                    leadIcon = Icons.Default.GridOn,
                    allowQuickCreate = false,
                    modifier = Modifier.fillMaxWidth()
                )

                // Cost banner for selected block
                currentBlock?.let { blk ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = SurfaceElevated)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Stone: ${blk.stoneColor} • ${blk.weightTons} Tons", color = TextSecondary, fontSize = 11.sp)
                                Text("Landed Cost: Rs. ${String.format(Locale.US, "%,.0f", blk.totalLandedCost)}", color = TextPrimary, fontSize = 11.sp)
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Cutting Charges: Rs. ${String.format(Locale.US, "%,.0f", blk.cuttingCost)}", color = TextSecondary, fontSize = 11.sp)
                                Text("Total Prod: Rs. ${String.format(Locale.US, "%,.0f", totalBlockCost)}", color = GoldPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            if (totalProducedSqft > 0) {
                                HorizontalDivider(color = BorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Allocated Cost per Sqft:", color = ProfitGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Text("Rs. ${String.format(Locale.US, "%.2f", allocatedCostPerSqft)} / sqft", color = ProfitGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = BorderSubtle)
                Spacer(modifier = Modifier.height(14.dp))

                // WIDTH SELECTOR (STANDARD + CUSTOM)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "1. Select Slab Width (Inches)",
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(
                        onClick = { showAddCustomWidthInline = !showAddCustomWidthInline },
                        modifier = Modifier.height(30.dp)
                    ) {
                        Text("+ Custom Width", color = GoldLight, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // Inline custom width adder
                if (showAddCustomWidthInline) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = newCustomWidthText,
                            onValueChange = { newCustomWidthText = it },
                            placeholder = { Text("e.g. 54", color = TextMuted) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = GoldPrimary,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            shape = RoundedCornerShape(10.dp)
                        )
                        Button(
                            onClick = {
                                val w = newCustomWidthText.toDoubleOrNull()
                                if (w != null && w > 0) {
                                    onAddCustomWidth(w)
                                    selectedWidth = w
                                    newCustomWidthText = ""
                                    showAddCustomWidthInline = false
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.height(56.dp)
                        ) {
                            Text("Add", color = OnGoldAccent, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }

                // Width chips (6, 12, 18, 24, 30, 36, 48 + custom)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    activeWidthsList.forEach { width ->
                        val isSelected = selectedWidth == width
                        val widthLabel = if (width == width.toInt().toDouble()) "${width.toInt()}\"" else "$width\""

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) GoldPrimary else SurfaceElevated)
                                .border(
                                    width = 1.dp,
                                    color = if (isSelected) GoldPrimary else BorderSubtle,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .clickable { selectedWidth = width }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = widthLabel,
                                color = if (isSelected) OnGoldAccent else TextPrimary,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 13.sp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // BULK LENGTH ENTRY FIELD
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "2. Bulk Length Entry (Inches)",
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Selected Width: ${if (selectedWidth == selectedWidth.toInt().toDouble()) selectedWidth.toInt() else selectedWidth}\"",
                        color = GoldLight,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = lengthInputText,
                        onValueChange = { lengthInputText = it },
                        placeholder = { Text("Type length (e.g. 79) & press Enter", color = TextMuted) },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { addLengths(lengthInputText) }
                        ),
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("bulk_length_input"),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GoldPrimary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedContainerColor = SurfaceCard,
                            unfocusedContainerColor = SurfaceCard
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )

                    Button(
                        onClick = { addLengths(lengthInputText) },
                        colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.height(56.dp).testTag("btn_add_length")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = OnGoldAccent)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Add", color = OnGoldAccent, fontWeight = FontWeight.Bold)
                    }
                }

                Text(
                    text = "Tip: You can enter multiple lengths at once separated by spaces (e.g. 79 89 95 102).",
                    color = TextMuted,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                )

                Spacer(modifier = Modifier.height(14.dp))

                // STAGED SLABS LIST
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Staged Slabs (${stagedSlabs.size}):",
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (stagedSlabs.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${String.format(Locale.US, "%.1f", totalProducedSqft)} sqft total",
                                color = ProfitGreen,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Clear All",
                                color = LossRed,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { stagedSlabs.clear() }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (stagedSlabs.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(SurfaceElevated)
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No slabs staged yet. Type a length above and hit Enter or Add.",
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                    }
                } else {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        stagedSlabs.forEachIndexed { index, slab ->
                            val widthStr = if (slab.widthInches == slab.widthInches.toInt().toDouble()) "${slab.widthInches.toInt()}" else "${slab.widthInches}"
                            val lenStr = if (slab.lengthInches == slab.lengthInches.toInt().toDouble()) "${slab.lengthInches.toInt()}" else "${slab.lengthInches}"

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(SurfaceElevated)
                                    .border(1.dp, BorderSubtle, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "#${index + 1}: ${widthStr}\" × ${lenStr}\"",
                                        color = TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "(${String.format(Locale.US, "%.1f", slab.computedSqft)}s)",
                                        color = GoldLight,
                                        fontSize = 10.sp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(
                                        Icons.Default.Clear,
                                        contentDescription = "Remove",
                                        tint = TextMuted,
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clickable { stagedSlabs.removeAt(index) }
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = BorderSubtle)
                Spacer(modifier = Modifier.height(14.dp))

                // ADDITIONAL PRODUCTION METRICS
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = completionDateString,
                        onValueChange = { completionDateString = it },
                        label = { Text("Completion Date") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GoldPrimary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )

                    OutlinedTextField(
                        value = estimatedSellingRateText,
                        onValueChange = { estimatedSellingRateText = it },
                        label = { Text("Est. Rate / Sqft (Rs.)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GoldPrimary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = wasteTonsText,
                        onValueChange = { wasteTonsText = it },
                        label = { Text("Waste (Tons)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GoldPrimary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )

                    OutlinedTextField(
                        value = wasteSqftText,
                        onValueChange = { wasteSqftText = it },
                        label = { Text("Waste (Sqft)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GoldPrimary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Switch(
                        checked = isPartialProduction,
                        onCheckedChange = { isPartialProduction = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = GoldPrimary)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Partial Production (Keep block at gang saw for remaining slabs)",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Production Notes (optional)") },
                    placeholder = { Text("e.g. Gang saw blade run #12", color = TextMuted) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    shape = RoundedCornerShape(10.dp)
                )

                errorMessage?.let { err ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = err, color = LossRed, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }

                Spacer(modifier = Modifier.height(16.dp))

                // SAVE ALL SLABS ACTION
                Button(
                    onClick = {
                        if (selectedBlockNumber.isBlank()) {
                            errorMessage = "Please select a block number."
                            return@Button
                        }
                        if (stagedSlabs.isEmpty()) {
                            errorMessage = "Please enter at least one slab length."
                            return@Button
                        }
                        onConfirmBulkProduction(
                            selectedBlockNumber.trim(),
                            completionDateString.trim(),
                            stagedSlabs.toList(),
                            estimatedSellingRateText.toDoubleOrNull() ?: 480.0,
                            wasteTonsText.toDoubleOrNull() ?: 0.5,
                            wasteSqftText.toDoubleOrNull() ?: 0.0,
                            isPartialProduction,
                            notes.trim()
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("btn_save_all_bulk_slabs"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                ) {
                    Icon(Icons.Default.Layers, contentDescription = null, tint = OnGoldAccent)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "SAVE ALL SLABS (${stagedSlabs.size} Slabs • ${String.format(Locale.US, "%.1f", totalProducedSqft)} Sqft)",
                        color = OnGoldAccent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        }
    }
}

@Composable
fun SlabWidthsManagerDialog(
    widths: List<SlabWidthEntity>,
    onDismiss: () -> Unit,
    onAddCustomWidth: (Double) -> Unit,
    onToggleWidthActive: (Double, Boolean) -> Unit,
    onDeleteCustomWidth: (Double) -> Unit
) {
    var newWidthText by remember { mutableStateOf("") }
    var widthError by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(18.dp)),
            color = SurfaceDark
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    ) {
                        Icon(Icons.Default.Straighten, contentDescription = null, tint = GoldLight)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Standard Slab Widths", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Text(
                    text = "Standard widths: 6, 12, 18, 24, 30, 36, 48 inches. Add custom widths or toggle visibility.",
                    color = TextMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(vertical = 4.dp)
                )

                Spacer(modifier = Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val sortedWidths = widths.sortedBy { it.widthInches }
                    items(sortedWidths, key = { it.widthInches }) { item ->
                        val label = if (item.widthInches == item.widthInches.toInt().toDouble()) "${item.widthInches.toInt()}\" inches" else "${item.widthInches}\" inches"

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(SurfaceCard)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            ) {
                                Text(
                                    text = label,
                                    color = if (item.isActive) TextPrimary else TextMuted,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                if (item.isCustom) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(SkyBlue.copy(alpha = 0.2f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text("Custom", color = SkyBlue, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Switch(
                                    checked = item.isActive,
                                    onCheckedChange = { active -> onToggleWidthActive(item.widthInches, active) },
                                    colors = SwitchDefaults.colors(checkedThumbColor = GoldPrimary)
                                )
                                if (item.isCustom) {
                                    Spacer(modifier = Modifier.width(4.dp))
                                    IconButton(
                                        onClick = { onDeleteCustomWidth(item.widthInches) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = LossRed, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = BorderSubtle)
                Spacer(modifier = Modifier.height(10.dp))

                // Add Custom Width
                Text("Add Custom Width (Inches)", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = newWidthText,
                        onValueChange = { newWidthText = it },
                        placeholder = { Text("e.g. 54", color = TextMuted) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GoldPrimary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )

                    Button(
                        onClick = {
                            val w = newWidthText.toDoubleOrNull()
                            if (w == null || w <= 0) {
                                widthError = "Enter a valid positive number"
                            } else {
                                onAddCustomWidth(w)
                                newWidthText = ""
                                widthError = null
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.height(56.dp)
                    ) {
                        Text("+ Add Width", color = OnGoldAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }

                widthError?.let { err ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = err, color = LossRed, fontSize = 11.sp)
                }

                Spacer(modifier = Modifier.height(14.dp))

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = SurfaceElevated)
                ) {
                    Text("Done", color = TextPrimary, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun FinalizeBlockRateDialog(
    block: RawBlockEntity,
    onDismiss: () -> Unit,
    onConfirm: (Double) -> Unit
) {
    var rateText by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val enteredRate = rateText.toDoubleOrNull() ?: 0.0
    val purchaseAmount = block.weightTons * enteredRate
    val totalLandedCost = purchaseAmount + block.freightCost

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(20.dp))
                .background(SurfaceDark),
            color = SurfaceDark
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Finalize Block Rate",
                            color = TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Confirm final supplier rate & post payable",
                            color = AmberPending,
                            fontSize = 11.sp
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = SurfaceElevated)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Block Number:", color = TextMuted, fontSize = 12.sp)
                            Text(block.blockNumber, color = GoldPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Supplier:", color = TextMuted, fontSize = 12.sp)
                            Text(block.supplierName, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Weight:", color = TextMuted, fontSize = 12.sp)
                            Text("${String.format(Locale.US, "%.2f", block.weightTons)} Tons", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Freight:", color = TextMuted, fontSize = 12.sp)
                            CurrencyText(amount = block.freightCost, color = TextPrimary, fontSize = 13)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                OutlinedTextField(
                    value = rateText,
                    onValueChange = {
                        rateText = it
                        errorMsg = null
                    },
                    label = { Text("Final Per-Ton Rate (Rs.)") },
                    placeholder = { Text("Enter supplier rate per ton...") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_final_per_ton_rate"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    shape = RoundedCornerShape(12.dp)
                )

                errorMsg?.let { err ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(err, color = LossRed, fontSize = 11.sp)
                }

                Spacer(modifier = Modifier.height(14.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    border = androidx.compose.foundation.BorderStroke(1.dp, GoldPrimary.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Purchase Amount (Weight × Rate):", color = TextSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            CurrencyText(amount = purchaseAmount, color = TextPrimary, fontSize = 14, fontWeight = FontWeight.Bold)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Freight Cost:", color = TextMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            CurrencyText(amount = block.freightCost, color = GoldLight, fontSize = 13)
                        }
                        HorizontalDivider(color = BorderSubtle)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Total Landed Cost:", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            CurrencyText(amount = totalLandedCost, color = GoldPrimary, fontSize = 16, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            text = "Supplier Payable of Rs. ${String.format(Locale.US, "%,.0f", purchaseAmount)} will be posted once. Freight is not duplicated.",
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Cancel", color = TextSecondary)
                    }
                    Button(
                        onClick = {
                            val rate = rateText.toDoubleOrNull()
                            when {
                                block.weightTons <= 0.0 -> errorMsg = "Block weight must be greater than 0."
                                rate == null || rate <= 0.0 -> errorMsg = "Enter a valid positive per-ton rate."
                                else -> onConfirm(rate)
                            }
                        },
                        modifier = Modifier
                            .weight(1.4f)
                            .height(48.dp)
                            .testTag("btn_confirm_finalize_rate"),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                    ) {
                        Text(
                            text = "Confirm & Finalize",
                            color = OnGoldAccent,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ReviseBlockRateDialog(
    block: RawBlockEntity,
    onDismiss: () -> Unit,
    onConfirm: (Double, String) -> Unit
) {
    var rateText by remember { mutableStateOf(String.format(Locale.US, "%.0f", block.ratePerTon)) }
    var reasonText by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val enteredRate = rateText.toDoubleOrNull() ?: 0.0
    val newPurchaseAmount = block.weightTons * enteredRate
    val newLandedCost = newPurchaseAmount + block.freightCost

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(20.dp))
                .background(SurfaceDark),
            color = SurfaceDark
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Revise Finalized Rate", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("Block #${block.blockNumber} • ${block.supplierName}", color = GoldPrimary, fontSize = 12.sp)
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Current Rate: Rs. ${String.format(Locale.US, "%,.0f", block.ratePerTon)}/Ton (${String.format(Locale.US, "%.2f", block.weightTons)} Tons)",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = rateText,
                    onValueChange = {
                        rateText = it
                        errorMsg = null
                    },
                    label = { Text("Revised Per-Ton Rate (Rs.)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("input_revised_per_ton_rate"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = reasonText,
                    onValueChange = { reasonText = it },
                    label = { Text("Reason for Revision") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("input_revision_reason"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    shape = RoundedCornerShape(12.dp)
                )

                errorMsg?.let { err ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(err, color = LossRed, fontSize = 11.sp)
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("New Purchase Amount:", color = TextSecondary, fontSize = 12.sp)
                    CurrencyText(amount = newPurchaseAmount, color = TextPrimary, fontSize = 13, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("New Total Landed Cost:", color = TextSecondary, fontSize = 12.sp)
                    CurrencyText(amount = newLandedCost, color = GoldPrimary, fontSize = 14, fontWeight = FontWeight.Bold)
                }

                if (block.auditHistoryJson.isNotBlank() && block.auditHistoryJson != "[]") {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Revision Audit History:", color = GoldLight, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Text(block.auditHistoryJson, color = TextMuted, fontSize = 10.sp)
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Cancel", color = TextSecondary)
                    }
                    Button(
                        onClick = {
                            val r = rateText.toDoubleOrNull()
                            if (r == null || r <= 0.0) {
                                errorMsg = "Enter a valid positive rate."
                            } else {
                                onConfirm(r, reasonText.trim().ifBlank { "Supplier Rate Correction" })
                            }
                        },
                        modifier = Modifier.weight(1.4f).height(48.dp).testTag("btn_confirm_revise_rate"),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                    ) {
                        Text("Save Revision", color = OnGoldAccent, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun EditBlockWeightFreightDialog(
    block: RawBlockEntity,
    onDismiss: () -> Unit,
    onConfirm: (Double, Double, String) -> Unit
) {
    var weightText by remember { mutableStateOf(String.format(Locale.US, "%.2f", block.weightTons)) }
    var freightText by remember { mutableStateOf(String.format(Locale.US, "%.2f", block.freightCost)) }
    var reasonText by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val enteredWeight = weightText.toDoubleOrNull() ?: block.weightTons
    val enteredFreight = freightText.toDoubleOrNull() ?: block.freightCost
    val rate = block.ratePerTon
    val isPendingRate = block.purchaseStatus.trim().equals("PENDING_RATE", ignoreCase = true)
    val isInCutting = block.cuttingStatus.trim().uppercase(Locale.US) in listOf("PROCESSING", "IN_CUTTING")
    val newPurchaseAmount = if (isPendingRate) 0.0 else enteredWeight * rate
    val newLandedCost = newPurchaseAmount + enteredFreight
    val newCostPerTon = if (enteredWeight > 0.0) newLandedCost / enteredWeight else 0.0

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(20.dp))
                .background(SurfaceDark),
            color = SurfaceDark
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Edit Weight & Freight", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("Block #${block.blockNumber} • ${block.supplierName}", color = GoldPrimary, fontSize = 12.sp)
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Current: ${String.format(Locale.US, "%.2f", block.weightTons)} Tons • Freight Rs. ${String.format(Locale.US, "%,.0f", block.freightCost)}",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
                if (isInCutting) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(AmberPending.copy(alpha = 0.14f))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "Block is in cutting (${block.cuttingStatus}). Dispatched cutting weight, cutter charges, WIP valuation & any partial slab costs will recalculate automatically.",
                            color = AmberPending,
                            fontSize = 11.sp
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = weightText,
                    onValueChange = { weightText = it; errorMsg = null },
                    label = { Text("Weight (Tons)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("input_edit_weight"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = freightText,
                    onValueChange = { freightText = it; errorMsg = null },
                    label = { Text("Freight / Carriage Amount (PKR)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("input_edit_freight"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = reasonText,
                    onValueChange = { reasonText = it },
                    label = { Text("Reason for Adjustment") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("input_edit_reason"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    shape = RoundedCornerShape(12.dp)
                )

                errorMsg?.let { err ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(err, color = LossRed, fontSize = 11.sp)
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        if (isPendingRate) "New Stone Purchase (Rate Pending):" else "New Stone Purchase:",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                    CurrencyText(amount = newPurchaseAmount, color = if (isPendingRate) AmberPending else TextPrimary, fontSize = 13, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("New Total Landed Cost:", color = TextSecondary, fontSize = 12.sp)
                    CurrencyText(amount = newLandedCost, color = GoldPrimary, fontSize = 14, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("New Landed Cost / Ton:", color = TextSecondary, fontSize = 12.sp)
                    CurrencyText(amount = newCostPerTon, color = SkyBlue, fontSize = 12, fontWeight = FontWeight.SemiBold)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Note: Freight is included in Landed Cost but does NOT affect stone supplier payable.",
                    color = SkyBlue,
                    fontSize = 10.sp
                )

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Cancel", color = TextSecondary)
                    }
                    Button(
                        onClick = {
                            val w = weightText.toDoubleOrNull()
                            val f = freightText.toDoubleOrNull()
                            when {
                                w == null || w <= 0.0 -> errorMsg = "Enter a valid positive weight."
                                f == null || f < 0.0 -> errorMsg = "Enter a valid freight amount."
                                else -> onConfirm(w, f, reasonText.trim().ifBlank { "Weight & Freight Correction" })
                            }
                        },
                        modifier = Modifier.weight(1.4f).height(48.dp).testTag("btn_confirm_edit_weight_freight"),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                    ) {
                        Text("Save & Reconcile", color = OnGoldAccent, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
