package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SettingsApplications
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

enum class SettingsCategoryId(val key: String) {
    APPEARANCE("appearance"),
    WORKFLOWS("workflows"),
    ACCOUNT_SYNC("account_sync"),
    MIGRATION("migration"),
    DIAGNOSTICS("diagnostics")
}

data class SettingsCategoryDescriptor(
    val id: SettingsCategoryId,
    val title: String,
    val subtitle: String,
    val defaultExpanded: Boolean,
    val keywords: List<String>
)

val SETTINGS_CATEGORIES: List<SettingsCategoryDescriptor> = listOf(
    SettingsCategoryDescriptor(
        id = SettingsCategoryId.APPEARANCE,
        title = "Appearance & Security Profile",
        subtitle = "Dark / Light / System theme and active role permissions",
        defaultExpanded = true,
        keywords = listOf(
            "theme", "dark", "light", "system", "obsidian", "appearance",
            "color", "role", "security", "owner", "accountant", "yard manager", "profile"
        )
    ),
    SettingsCategoryDescriptor(
        id = SettingsCategoryId.WORKFLOWS,
        title = "Production & Sales Workflows",
        subtitle = "Dimension vs Aggregate Sqft modes and + Add Line sales",
        defaultExpanded = true,
        keywords = listOf(
            "production", "sale", "sales", "finished slab", "slab",
            "dimension", "aggregate", "sqft", "workflow", "mode", "cutting", "add line", "erp"
        )
    ),
    SettingsCategoryDescriptor(
        id = SettingsCategoryId.ACCOUNT_SYNC,
        title = "Account & Cloud Sync",
        subtitle = "Google account, salza_hq org, offline sync queue, retry & conflicts",
        defaultExpanded = false,
        keywords = listOf(
            "account", "auth", "google", "sign in", "sign out", "switch",
            "salza_hq", "cloud", "firestore", "named db", "sync", "retry",
            "queue", "pending", "conflict", "offline", "write guard", "room v6"
        )
    ),
    SettingsCategoryDescriptor(
        id = SettingsCategoryId.MIGRATION,
        title = "Backup & Historical Migration",
        subtitle = "Room v6 to Cloud migration, JSON Downloads export & snapshot restore",
        defaultExpanded = false,
        keywords = listOf(
            "backup", "migration", "historical", "restore", "json", "downloads",
            "snapshot", "export", "copy", "analyze", "compare", "room v6", "admin"
        )
    ),
    SettingsCategoryDescriptor(
        id = SettingsCategoryId.DIAGNOSTICS,
        title = "Integrity, Audit & System Reset",
        subtitle = "Double-entry ledger check, pending-rate reconciliation, audit log & reset",
        defaultExpanded = false,
        keywords = listOf(
            "integrity", "double entry", "debit", "credit", "balance", "variance",
            "pending rate", "reconciliation", "audit", "trail", "logs", "reset", "clear", "wipe"
        )
    )
)

fun buildDefaultExpandedSettingsState(): Map<SettingsCategoryId, Boolean> =
    SETTINGS_CATEGORIES.associate { it.id to it.defaultExpanded }

fun setAllSettingsExpanded(expanded: Boolean): Map<SettingsCategoryId, Boolean> =
    SETTINGS_CATEGORIES.associate { it.id to expanded }

fun filterSettingsCategories(
    query: String,
    extraSearchTextByCategory: Map<SettingsCategoryId, String> = emptyMap()
): List<SettingsCategoryDescriptor> {
    val normalized = query.trim().lowercase(Locale.US)
    if (normalized.isEmpty()) return SETTINGS_CATEGORIES
    val terms = normalized.split(Regex("\\s+")).filter { it.isNotEmpty() }
    return SETTINGS_CATEGORIES.filter { category ->
        val extraText = extraSearchTextByCategory[category.id].orEmpty()
        val haystack = buildString {
            append(category.title)
            append(' ')
            append(category.subtitle)
            append(' ')
            append(category.keywords.joinToString(" "))
            if (extraText.isNotBlank()) {
                append(' ')
                append(extraText)
            }
        }.lowercase(Locale.US)
        terms.all { term -> haystack.contains(term) }
    }
}

fun categoryIcon(id: SettingsCategoryId): ImageVector = when (id) {
    SettingsCategoryId.APPEARANCE -> Icons.Default.Palette
    SettingsCategoryId.WORKFLOWS -> Icons.Default.SettingsApplications
    SettingsCategoryId.ACCOUNT_SYNC -> Icons.Default.CloudSync
    SettingsCategoryId.MIGRATION -> Icons.Default.Restore
    SettingsCategoryId.DIAGNOSTICS -> Icons.Default.Shield
}

@Composable
fun SettingsSearchAndControlsBar(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    visibleCount: Int,
    totalCount: Int,
    allExpanded: Boolean,
    onExpandAll: () -> Unit,
    onCollapseAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = {
                    Text(
                        text = "Search settings...",
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "Search settings",
                        tint = GoldPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(
                            onClick = { onSearchQueryChange("") },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("settings_search_clear_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Clear settings search",
                                tint = TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                } else null,
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("settings_search_input"),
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

            OutlinedButton(
                onClick = onExpandAll,
                enabled = !allExpanded,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("settings_expand_all_btn"),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, if (!allExpanded) GoldPrimary.copy(alpha = 0.6f) else BorderSubtle)
            ) {
                Icon(
                    imageVector = Icons.Default.UnfoldMore,
                    contentDescription = "Expand All Categories",
                    tint = if (!allExpanded) GoldPrimary else TextMuted,
                    modifier = Modifier.size(18.dp)
                )
            }

            OutlinedButton(
                onClick = onCollapseAll,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("settings_collapse_all_btn"),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, BorderSubtle)
            ) {
                Icon(
                    imageVector = Icons.Default.UnfoldLess,
                    contentDescription = "Collapse All Categories",
                    tint = TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        if (searchQuery.isNotBlank()) {
            Text(
                text = "Showing $visibleCount of $totalCount settings categories (auto-expanded)",
                color = GoldPrimary,
                fontSize = 11.sp,
                modifier = Modifier
                    .padding(top = 4.dp, start = 2.dp)
                    .testTag("settings_search_count_label")
            )
        }
    }
}

@Composable
fun SettingsAccordionCategoryHeader(
    descriptor: SettingsCategoryDescriptor,
    expanded: Boolean,
    statusBadgeText: String,
    statusBadgeColor: Color,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (expanded) SurfaceElevated else SurfaceCard)
            .border(
                width = 1.dp,
                color = if (expanded) GoldPrimary.copy(alpha = 0.45f) else BorderSubtle,
                shape = RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("settings_category_header_${descriptor.id.key}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        ) {
            Icon(
                imageVector = categoryIcon(descriptor.id),
                contentDescription = null,
                tint = if (expanded) GoldPrimary else TextSecondary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = descriptor.title,
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!expanded) {
                    Text(
                        text = descriptor.subtitle,
                        color = TextMuted,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(statusBadgeColor.copy(alpha = 0.16f))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(
                    text = statusBadgeText,
                    color = statusBadgeColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "Collapse ${descriptor.title}" else "Expand ${descriptor.title}",
                tint = if (expanded) GoldPrimary else TextSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
