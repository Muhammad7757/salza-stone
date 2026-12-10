package com.example.ui.screens

import com.example.data.model.FinishedSlabEntity
import java.util.Locale
import java.util.UUID

data class AggregateSaleLineInput(
    val id: String = UUID.randomUUID().toString(),
    val slabId: String = "",
    val sqftText: String = "",
    val ratePerSqftText: String = ""
)

data class EvaluatedAggregateSaleLine(
    val id: String,
    val slab: FinishedSlabEntity?,
    val slabId: String,
    val rawSqft: Double,
    val validSqft: Double,
    val ratePerSqft: Double,
    val amount: Double,
    val cogs: Double,
    val exceedsAvailable: Boolean
)

data class AggregateMultiLineSalePreview(
    val line1: EvaluatedAggregateSaleLine,
    val extraLines: List<EvaluatedAggregateSaleLine>,
    val totalSqft: Double,
    val totalAmount: Double,
    val totalCogs: Double,
    val weightedRatePerSqft: Double,
    val hasExcessiveAllocation: Boolean
)

data class AggregateSaleAllocationPayload(
    val slabId: String,
    val sqft: Double,
    val ratePerSqft: Double
)

sealed class AggregateSaleValidationResult {
    data class Valid(
        val totalSqft: Double,
        val totalAmount: Double,
        val totalCogs: Double,
        val weightedRatePerSqft: Double,
        val allocations: List<AggregateSaleAllocationPayload>,
        val selectedSlabs: List<FinishedSlabEntity>
    ) : AggregateSaleValidationResult()

    data class Invalid(val error: String) : AggregateSaleValidationResult()
}

private fun evaluateAggregateSaleLine(
    id: String,
    slabId: String,
    sqftText: String,
    rateText: String,
    inStockSlabs: List<FinishedSlabEntity>
): EvaluatedAggregateSaleLine {
    val slab = inStockSlabs.firstOrNull { it.slabId.equals(slabId.trim(), ignoreCase = true) }
    val parsedSqft = sqftText.trim().toDoubleOrNull()
    val rawSqft = if (parsedSqft != null && parsedSqft.isFinite() && parsedSqft > 0.0) parsedSqft else 0.0
    val validSqft = if (slab != null) rawSqft.coerceAtMost(slab.availableSqft) else 0.0
    val parsedRate = rateText.trim().toDoubleOrNull()
    val rate = if (parsedRate != null && parsedRate.isFinite() && parsedRate > 0.0) parsedRate else 0.0
    val amount = validSqft * rate
    val cogs = validSqft * (slab?.costPerSqft ?: 0.0)
    val exceedsAvailable = slab != null && rawSqft > slab.availableSqft + 0.01

    return EvaluatedAggregateSaleLine(
        id = id,
        slab = slab,
        slabId = slab?.slabId ?: slabId.trim(),
        rawSqft = rawSqft,
        validSqft = validSqft,
        ratePerSqft = rate,
        amount = amount,
        cogs = cogs,
        exceedsAvailable = exceedsAvailable
    )
}

fun computeAggregateMultiLineSalePreview(
    primarySlabId: String,
    primarySqft: String,
    primaryRate: String,
    extraLines: List<AggregateSaleLineInput>,
    inStockSlabs: List<FinishedSlabEntity>
): AggregateMultiLineSalePreview {
    val line1 = evaluateAggregateSaleLine("line_1", primarySlabId, primarySqft, primaryRate, inStockSlabs)
    val extras = extraLines.map { line ->
        evaluateAggregateSaleLine(line.id, line.slabId, line.sqftText, line.ratePerSqftText, inStockSlabs)
    }
    val all = listOf(line1) + extras
    val totalSqft = all.sumOf { it.validSqft }
    val totalAmount = all.sumOf { it.amount }
    val totalCogs = all.sumOf { it.cogs }
    return AggregateMultiLineSalePreview(
        line1 = line1,
        extraLines = extras,
        totalSqft = totalSqft,
        totalAmount = totalAmount,
        totalCogs = totalCogs,
        weightedRatePerSqft = if (totalSqft > 0.0001) totalAmount / totalSqft else 0.0,
        hasExcessiveAllocation = all.any { it.exceedsAvailable }
    )
}

fun collectOtherSelectedAggregateSlabIds(
    primarySlabId: String,
    extraLines: List<AggregateSaleLineInput>,
    excludeLineId: String? = null
): Set<String> {
    val used = mutableSetOf<String>()
    if (excludeLineId != "line_1" && primarySlabId.isNotBlank()) {
        used.add(primarySlabId.trim().uppercase(Locale.US))
    }
    for (line in extraLines) {
        if (line.id == excludeLineId) continue
        if (line.slabId.isNotBlank()) {
            used.add(line.slabId.trim().uppercase(Locale.US))
        }
    }
    return used
}

fun getSelectableSlabsForAggregateLine(
    inStockSlabs: List<FinishedSlabEntity>,
    currentSlabId: String,
    otherSelectedUpperIds: Set<String>
): List<FinishedSlabEntity> {
    val normalizedCurrent = currentSlabId.trim().uppercase(Locale.US)
    return inStockSlabs.filter { slab ->
        val key = slab.slabId.trim().uppercase(Locale.US)
        key == normalizedCurrent || key !in otherSelectedUpperIds
    }
}

fun hasUnselectedAggregateStockLot(
    inStockSlabs: List<FinishedSlabEntity>,
    primarySlabId: String,
    extraLines: List<AggregateSaleLineInput>
): Boolean {
    val used = collectOtherSelectedAggregateSlabIds(primarySlabId, extraLines)
    return inStockSlabs.any { it.slabId.trim().uppercase(Locale.US) !in used }
}

fun validateAndBuildAggregateSale(
    primarySlabId: String,
    primarySqft: String,
    primaryRate: String,
    extraLines: List<AggregateSaleLineInput>,
    inStockSlabs: List<FinishedSlabEntity>
): AggregateSaleValidationResult {
    data class RawRow(
        val label: String,
        val slabId: String,
        val sqftText: String,
        val rateText: String
    )

    val rows = buildList {
        add(RawRow("Line #1", primarySlabId, primarySqft, primaryRate))
        extraLines.forEachIndexed { idx, line ->
            add(RawRow("Line #${idx + 2}", line.slabId, line.sqftText, line.ratePerSqftText))
        }
    }

    val seenIds = mutableSetOf<String>()
    val allocations = mutableListOf<AggregateSaleAllocationPayload>()
    val selectedSlabs = mutableListOf<FinishedSlabEntity>()
    var totalSqft = 0.0
    var totalAmount = 0.0
    var totalCogs = 0.0

    for (row in rows) {
        val trimmedId = row.slabId.trim()
        if (trimmedId.isBlank()) {
            return AggregateSaleValidationResult.Invalid("${row.label}: Select a finished stock lot.")
        }

        val slab = inStockSlabs.firstOrNull { it.slabId.trim().equals(trimmedId, ignoreCase = true) }
            ?: return AggregateSaleValidationResult.Invalid(
                "${row.label}: Finished stock lot ($trimmedId) is not available in stock."
            )

        val normKey = slab.slabId.trim().uppercase(Locale.US)
        if (!seenIds.add(normKey)) {
            return AggregateSaleValidationResult.Invalid(
                "Duplicate stock lot selected (${slab.slabId}). Each sale line must select a distinct lot."
            )
        }

        val sqft = row.sqftText.trim().toDoubleOrNull()
        if (sqft == null || !sqft.isFinite() || sqft <= 0.001) {
            return AggregateSaleValidationResult.Invalid(
                "${row.label} (${slab.slabId}): Enter a positive sale sqft."
            )
        }

        if (sqft > slab.availableSqft + 0.01) {
            return AggregateSaleValidationResult.Invalid(
                "${row.label} (${slab.slabId}): Entered sqft (${String.format(Locale.US, "%.1f", sqft)}) exceeds available stock (${String.format(Locale.US, "%.1f", slab.availableSqft)} sqft)."
            )
        }

        val rate = row.rateText.trim().toDoubleOrNull()
        if (rate == null || !rate.isFinite() || rate <= 0.0) {
            return AggregateSaleValidationResult.Invalid(
                "${row.label} (${slab.slabId}): Enter a positive rate per sqft."
            )
        }

        allocations.add(
            AggregateSaleAllocationPayload(
                slabId = slab.slabId,
                sqft = sqft,
                ratePerSqft = rate
            )
        )
        selectedSlabs.add(slab)
        totalSqft += sqft
        totalAmount += sqft * rate
        totalCogs += sqft * slab.costPerSqft
    }

    return AggregateSaleValidationResult.Valid(
        totalSqft = totalSqft,
        totalAmount = totalAmount,
        totalCogs = totalCogs,
        weightedRatePerSqft = if (totalSqft > 0.0001) totalAmount / totalSqft else 0.0,
        allocations = allocations,
        selectedSlabs = selectedSlabs
    )
}

fun buildAggregateSaleNotesWithAllocations(
    userNotes: String,
    allocations: List<AggregateSaleAllocationPayload>
): String? {
    val cleanUserNotes = userNotes
        .replace(Regex("""\[SLAB_ALLOC:[^\]]*]"""), "")
        .trim()
    if (allocations.size <= 1) {
        return cleanUserNotes.ifBlank { null }
    }
    val allocTag = allocations.joinToString(",") { alloc ->
        val safeId = alloc.slabId.replace(",", "_").replace(":", "_")
        "$safeId:${String.format(Locale.US, "%.4f", alloc.sqft)}"
    }
    val fullTag = "[SLAB_ALLOC:$allocTag]"
    return if (cleanUserNotes.isBlank()) fullTag else "$cleanUserNotes $fullTag"
}
