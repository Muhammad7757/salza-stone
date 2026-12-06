package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.RawBlockEntity
import com.example.data.preferences.AppThemeMode
import com.example.ui.screens.InventoryScreen
import com.example.ui.theme.SalzaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FinishedSlabsExpandableBlockTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleBlocks(): List<RawBlockEntity> = listOf(
        RawBlockEntity(
            blockNumber = "BLK-101",
            purchaseDate = 1762000000000L,
            purchaseDateString = "2026-11-01",
            supplierName = "Ziarat Quarry",
            stoneColor = "Ziarat White",
            vehicleNumber = "ABC-101",
            weightTons = 20.0,
            ratePerTon = 15000.0,
            purchaseCost = 300000.0,
            freightCost = 15000.0,
            totalLandedCost = 315000.0,
            cuttingStatus = "SLICED",
            purchaseStatus = "FINALIZED"
        ),
        RawBlockEntity(
            blockNumber = "BLK-202",
            purchaseDate = 1762100000000L,
            purchaseDateString = "2026-11-02",
            supplierName = "Khuzdar Stone",
            stoneColor = "Black & Gold",
            vehicleNumber = "XYZ-202",
            weightTons = 18.0,
            ratePerTon = 16000.0,
            purchaseCost = 288000.0,
            freightCost = 14000.0,
            totalLandedCost = 302000.0,
            cuttingStatus = "SLICED",
            purchaseStatus = "FINALIZED"
        )
    )

    private fun sampleSlabs(): List<FinishedSlabEntity> = listOf(
        FinishedSlabEntity(
            slabId = "SLB-101-A",
            blockNumber = "BLK-101",
            stoneColor = "Ziarat White",
            dateProduced = 1762050000000L,
            totalSqft = 120.0,
            soldSqft = 20.0,
            availableSqft = 100.0,
            costPerSqft = 200.0,
            sellingRatePerSqft = 450.0,
            widthInches = 60.0,
            lengthInches = 96.0,
            quantityPieces = 3
        ),
        FinishedSlabEntity(
            slabId = "SLB-101-B",
            blockNumber = "BLK-101",
            stoneColor = "Ziarat White",
            dateProduced = 1762050000000L,
            totalSqft = 80.0,
            soldSqft = 0.0,
            availableSqft = 80.0,
            costPerSqft = 200.0,
            sellingRatePerSqft = 450.0,
            widthInches = 48.0,
            lengthInches = 72.0,
            quantityPieces = 2
        ),
        FinishedSlabEntity(
            slabId = "SLB-202-A",
            blockNumber = "BLK-202",
            stoneColor = "Black & Gold",
            dateProduced = 1762150000000L,
            totalSqft = 150.0,
            soldSqft = 50.0,
            availableSqft = 100.0,
            costPerSqft = 220.0,
            sellingRatePerSqft = 500.0,
            widthInches = 60.0,
            lengthInches = 108.0,
            quantityPieces = 4
        )
    )

    @Test
    fun test1_blocksCollapsedByDefaultAndExpandIndividuallyOnClick() {
        var adjustedSlabId: String? = null

        composeRule.setContent {
            SalzaTheme(themeMode = AppThemeMode.DARK) {
                InventoryScreen(
                    rawBlocks = sampleBlocks(),
                    finishedSlabs = sampleSlabs(),
                    cuttingRecords = emptyList(),
                    stoneColors = emptyList(),
                    accounts = emptyList(),
                    onAddBlockClick = {},
                    onSendBlockForCutting = { _, _, _, _, _, _, _, _, _, _, _, _ -> },
                    onCompleteCutting = { _, _, _, _, _, _, _ -> },
                    onBulkProduceSlabs = { _, _, _, _, _, _, _, _ -> },
                    onAdjustSlabInventory = { slabId, _, _ -> adjustedSlabId = slabId },
                    onSaveStoneColor = {},
                    onDeleteStoneColor = {}
                )
            }
        }

        // Navigate to Finished Slabs tab
        composeRule.onNodeWithText("Finished Slabs").performClick()
        composeRule.waitForIdle()

        // 1 & 2 & 5 & 6: Both blocks shown as separate cards, collapsed by default with summary info + arrow
        composeRule.onNodeWithTag("finished_slabs_list")
            .performScrollToNode(hasTestTag("slab_block_card_BLK-101"))
        composeRule.onNodeWithTag("slab_block_card_BLK-101").assertIsDisplayed()
        composeRule.onNodeWithText("Block #BLK-101").assertIsDisplayed()
        composeRule.onNodeWithText("Ziarat White").assertIsDisplayed()
        composeRule.onNodeWithText("2 Slabs").assertIsDisplayed()
        composeRule.onNodeWithText("200.0 sq ft").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Expand Block BLK-101 slabs").assertIsDisplayed()

        composeRule.onNodeWithTag("finished_slabs_list")
            .performScrollToNode(hasTestTag("slab_block_card_BLK-202"))
        composeRule.onNodeWithTag("slab_block_card_BLK-202").assertIsDisplayed()
        composeRule.onNodeWithText("Block #BLK-202").assertIsDisplayed()
        composeRule.onNodeWithText("Black & Gold").assertIsDisplayed()
        composeRule.onNodeWithText("1 Slab").assertIsDisplayed()
        composeRule.onNodeWithText("150.0 sq ft").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Expand Block BLK-202 slabs").assertIsDisplayed()

        // Slab details must NOT be shown while collapsed
        composeRule.onNodeWithTag("slab_block_details_BLK-101").assertDoesNotExist()
        composeRule.onNodeWithTag("slab_block_details_BLK-202").assertDoesNotExist()
        composeRule.onNodeWithText("SLB-101-A").assertDoesNotExist()
        composeRule.onNodeWithText("SLB-202-A").assertDoesNotExist()

        // 3: Click BLK-101 -> expands ONLY BLK-101's slabs
        composeRule.onNodeWithTag("finished_slabs_list")
            .performScrollToNode(hasTestTag("slab_block_card_BLK-101"))
        composeRule.onNodeWithTag("slab_block_toggle_BLK-101").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("slab_block_details_BLK-101").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("slab_block_toggle_BLK-101").performScrollTo()
        composeRule.onNodeWithContentDescription("Collapse Block BLK-101 slabs").assertIsDisplayed()
        composeRule.onNodeWithText("SLB-101-A").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("SLB-101-B").performScrollTo().assertIsDisplayed()
        // BLK-202 remains collapsed
        composeRule.onNodeWithTag("slab_block_details_BLK-202").assertDoesNotExist()
        composeRule.onNodeWithText("SLB-202-A").assertDoesNotExist()

        // 7: Clicking a slab still opens adjustment dialog cleanly
        composeRule.onNodeWithText("SLB-101-A").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Slab Inventory Adjustment").assertIsDisplayed()
        composeRule.onNodeWithText("Slab: SLB-101-A (Ziarat White)").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Close").performClick()
        composeRule.waitForIdle()
        assertEquals(null, adjustedSlabId)

        // 4: Clicking BLK-101 again collapses it
        composeRule.onNodeWithTag("finished_slabs_list")
            .performScrollToNode(hasTestTag("slab_block_card_BLK-101"))
        composeRule.onNodeWithTag("slab_block_toggle_BLK-101").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("slab_block_details_BLK-101").assertDoesNotExist()
        composeRule.onNodeWithText("SLB-101-A").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Expand Block BLK-101 slabs").assertIsDisplayed()
    }

    @Test
    fun test2_searchFilteringWorksWithExpandableBlocksInLightMode() {
        var themeMode by mutableStateOf(AppThemeMode.LIGHT)

        composeRule.setContent {
            SalzaTheme(themeMode = themeMode) {
                InventoryScreen(
                    rawBlocks = sampleBlocks(),
                    finishedSlabs = sampleSlabs(),
                    cuttingRecords = emptyList(),
                    stoneColors = emptyList(),
                    accounts = emptyList(),
                    onAddBlockClick = {},
                    onSendBlockForCutting = { _, _, _, _, _, _, _, _, _, _, _, _ -> },
                    onCompleteCutting = { _, _, _, _, _, _, _ -> },
                    onBulkProduceSlabs = { _, _, _, _, _, _, _, _ -> },
                    onAdjustSlabInventory = { _, _, _ -> },
                    onSaveStoneColor = {},
                    onDeleteStoneColor = {}
                )
            }
        }

        composeRule.onNodeWithText("Finished Slabs").performClick()
        composeRule.waitForIdle()

        // Search for Black & Gold (BLK-202)
        composeRule.onNodeWithTag("inventory_search_input").performTextInput("Black & Gold")
        composeRule.waitForIdle()

        // Filtered to only BLK-202, still collapsed by default
        composeRule.onNodeWithTag("finished_slabs_list")
            .performScrollToNode(hasTestTag("slab_block_card_BLK-202"))
        composeRule.onNodeWithTag("slab_block_card_BLK-202").assertIsDisplayed()
        composeRule.onNodeWithTag("slab_block_card_BLK-101").assertDoesNotExist()
        composeRule.onNodeWithText("SLB-202-A").assertDoesNotExist()

        // Click to expand BLK-202
        composeRule.onNodeWithTag("slab_block_toggle_BLK-202").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("slab_block_details_BLK-202").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("SLB-202-A").performScrollTo().assertIsDisplayed()
    }
}
