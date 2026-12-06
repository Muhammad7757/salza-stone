package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AmberPending
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.GoldDark
import com.example.ui.theme.GoldLight
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.LossRed
import com.example.ui.theme.ProfitGreen
import com.example.ui.theme.SkyBlue
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.text.NumberFormat
import java.util.Locale

@Composable
fun CurrencyText(
    amount: Double,
    modifier: Modifier = Modifier,
    color: Color = GoldPrimary,
    fontSize: Int = 18,
    fontWeight: FontWeight = FontWeight.Bold,
    prefix: String = "Rs. "
) {
    val formatted = prefix + String.format(Locale.US, "%,.0f", amount)
    Text(
        text = formatted,
        modifier = modifier,
        color = color,
        fontSize = fontSize.sp,
        fontWeight = fontWeight,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
fun MetricCard(
    title: String,
    amount: Double,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    accentColor: Color = GoldPrimary,
    onClick: (() -> Unit)? = null
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    color = TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accentColor.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            CurrencyText(
                amount = amount,
                color = accentColor,
                fontSize = 20,
                fontWeight = FontWeight.Bold
            )

            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    color = TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = GoldPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = title,
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (actionLabel != null && onActionClick != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = actionLabel,
                color = GoldPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onActionClick() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
fun StatusBadge(
    status: String,
    modifier: Modifier = Modifier
) {
    val (bg, fg) = when (status.uppercase(Locale.ROOT)) {
        "PURCHASE", "PUR" -> Pair(SkyBlue.copy(alpha = 0.18f), SkyBlue)
        "SALE", "SAL" -> Pair(ProfitGreen.copy(alpha = 0.18f), ProfitGreen)
        "CUSTOMER_PAYMENT", "CPR" -> Pair(ProfitGreen.copy(alpha = 0.18f), ProfitGreen)
        "SUPPLIER_PAYMENT", "SPP" -> Pair(LossRed.copy(alpha = 0.18f), LossRed)
        "CASH_EXPENSE", "CEX" -> Pair(LossRed.copy(alpha = 0.18f), LossRed)
        "CUTTING_CHARGES", "CUT", "IN_CUTTING" -> Pair(AmberPending.copy(alpha = 0.18f), AmberPending)
        "CASH_TRANSFER", "TRF" -> Pair(GoldPrimary.copy(alpha = 0.18f), GoldLight)
        "RAW", "IN_STOCK" -> Pair(SkyBlue.copy(alpha = 0.18f), SkyBlue)
        "SLICED", "COMPLETED", "RATE FINALIZED", "RATE_FINALIZED", "FINALIZED" -> Pair(ProfitGreen.copy(alpha = 0.18f), ProfitGreen)
        "PARTIALLY_SOLD", "RATE PENDING", "PENDING_RATE", "RATE_PENDING", "RATE PENDING • PROVISIONAL COST" -> Pair(AmberPending.copy(alpha = 0.18f), AmberPending)
        "RATE REVISED", "RATE_REVISED", "REVISED" -> Pair(SkyBlue.copy(alpha = 0.18f), SkyBlue)
        "SOLD_OUT" -> Pair(TextMuted.copy(alpha = 0.2f), TextSecondary)
        else -> if (status.contains("PROVISIONAL", ignoreCase = true) || status.contains("PENDING", ignoreCase = true)) {
            Pair(AmberPending.copy(alpha = 0.18f), AmberPending)
        } else {
            Pair(SurfaceCard, TextSecondary)
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = status.replace("_", " "),
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun StoneChip(
    stoneColor: String,
    modifier: Modifier = Modifier
) {
    val dotColor = when {
        stoneColor.contains("Black", ignoreCase = true) -> Color(0xFF262626)
        stoneColor.contains("Golden", ignoreCase = true) -> GoldPrimary
        stoneColor.contains("White", ignoreCase = true) -> Color(0xFFF1F5F9)
        stoneColor.contains("Green", ignoreCase = true) -> Color(0xFF059669)
        stoneColor.contains("Teak", ignoreCase = true) -> Color(0xFFB45309)
        else -> SkyBlue
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(SurfaceCard)
            .border(1.dp, BorderSubtle, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor)
                .border(0.75.dp, BorderSubtle, CircleShape)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = stoneColor,
            color = TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
