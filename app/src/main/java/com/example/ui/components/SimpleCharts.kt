package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.MonthlyTrendItem
import com.example.data.model.StoneColorBreakdown
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.LossRed
import com.example.ui.theme.ProfitGreen
import com.example.ui.theme.SkyBlue
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun MonthlyTrendChart(
    trends: List<MonthlyTrendItem>,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Financial Trends",
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Spacer(modifier = Modifier.width(8.dp))

                // Legend
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LegendItem("Sales", ProfitGreen)
                    LegendItem("Purchases", SkyBlue)
                    LegendItem("Expenses", LossRed)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (trends.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No monthly financial trends recorded yet.",
                        color = TextMuted,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                val maxVal = trends.maxOfOrNull { maxOf(it.sales, it.purchases, it.expenses) }
                    ?.takeIf { it > 0.0 } ?: 1000.0
                val baselineColor = BorderSubtle
                val salesBarColor = ProfitGreen
                val purchaseBarColor = SkyBlue
                val expenseBarColor = LossRed

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(130.dp)
                ) {
                    val groupCount = trends.size
                    if (groupCount == 0) return@Canvas

                    val availableWidth = size.width
                    val groupWidth = availableWidth / groupCount
                    val barWidth = 14.dp.toPx()
                    val spacing = 4.dp.toPx()
                    val totalBarsWidth = (barWidth * 3) + (spacing * 2)

                    trends.forEachIndexed { index, item ->
                        val groupStartX = (index * groupWidth) + ((groupWidth - totalBarsWidth) / 2)

                        // Sales bar
                        val salesHeight = ((item.sales / maxVal) * (size.height - 24.dp.toPx())).toFloat().coerceAtLeast(0f)
                        drawRoundRect(
                            color = salesBarColor,
                            topLeft = Offset(groupStartX, size.height - 20.dp.toPx() - salesHeight),
                            size = Size(barWidth, salesHeight),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )

                        // Purchases bar
                        val purchaseHeight = ((item.purchases / maxVal) * (size.height - 24.dp.toPx())).toFloat().coerceAtLeast(0f)
                        drawRoundRect(
                            color = purchaseBarColor,
                            topLeft = Offset(groupStartX + barWidth + spacing, size.height - 20.dp.toPx() - purchaseHeight),
                            size = Size(barWidth, purchaseHeight),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )

                        // Expenses bar
                        val expenseHeight = ((item.expenses / maxVal) * (size.height - 24.dp.toPx())).toFloat().coerceAtLeast(0f)
                        drawRoundRect(
                            color = expenseBarColor,
                            topLeft = Offset(groupStartX + (barWidth + spacing) * 2, size.height - 20.dp.toPx() - expenseHeight),
                            size = Size(barWidth, expenseHeight),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )
                    }

                    // Baseline
                    drawLine(
                        color = baselineColor,
                        start = Offset(0f, size.height - 20.dp.toPx()),
                        end = Offset(size.width, size.height - 20.dp.toPx()),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                // Month Labels aligned directly under each bar group
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Start
                ) {
                    trends.forEach { item ->
                        Text(
                            text = item.monthName,
                            color = TextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendItem(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            color = TextMuted,
            fontSize = 10.sp
        )
    }
}

@Composable
fun CashAccountSplitCard(
    muhammadCash: Double,
    salmanCash: Double,
    modifier: Modifier = Modifier,
    cashBankBalances: List<Pair<String, Double>> = emptyList()
) {
    val entries = if (cashBankBalances.isNotEmpty()) {
        cashBankBalances
    } else {
        listOf("Muhammad Account" to muhammadCash, "Salman Sb Account" to salmanCash)
    }
    val total = entries.sumOf { it.second }
    val positiveTotal = entries.sumOf { it.second.coerceAtLeast(0.0) }
    val palette = listOf(GoldPrimary, SkyBlue, ProfitGreen, Color(0xFFFFB74D), Color(0xFFBA68C8))

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Cash & Bank Accounts Breakdown",
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Total: Rs. " + String.format(java.util.Locale.US, "%,.0f", total),
                    color = GoldPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(SurfaceElevated)
            ) {
                entries.forEachIndexed { index, (_, amount) ->
                    val weightVal = if (positiveTotal > 0.0) (amount.coerceAtLeast(0.0) / positiveTotal).toFloat() else (1f / entries.size)
                    if (weightVal > 0.005f) {
                        Box(
                            modifier = Modifier
                                .weight(weightVal)
                                .height(8.dp)
                                .background(palette[index % palette.size])
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                entries.forEachIndexed { index, (name, amount) ->
                    val accent = palette[index % palette.size]
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(accent)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = name,
                                color = TextSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        CurrencyText(amount = amount, color = TextPrimary, fontSize = 14)
                    }
                }
            }
        }
    }
}

@Composable
fun StoneDistributionCard(
    breakdowns: List<StoneColorBreakdown>,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Stone Color Inventory Share",
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.height(12.dp))

            if (breakdowns.isEmpty()) {
                Text(
                    text = "No active stone blocks or slabs in yard yet.",
                    color = TextMuted,
                    fontSize = 12.sp
                )
            } else {
                breakdowns.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f, fill = false)) {
                            StoneChip(stoneColor = item.color)
                        }

                        Spacer(modifier = Modifier.width(10.dp))

                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "${String.format(java.util.Locale.US, "%.1f", item.rawTons)} tons  •  ${String.format(java.util.Locale.US, "%.0f", item.slabSqft)} sqft",
                                color = TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                            Text(
                                text = "Valuation: Rs. " + String.format(java.util.Locale.US, "%,.0f", item.rawValue + item.slabValue),
                                color = GoldPrimary,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}
