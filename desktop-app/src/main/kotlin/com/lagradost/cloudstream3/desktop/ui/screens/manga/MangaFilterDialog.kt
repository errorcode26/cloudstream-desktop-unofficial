package com.lagradost.cloudstream3.desktop.ui.screens.manga

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.ui.components.AppDropdownMenu
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopIconButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopVerticalScrollbar
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.components.desktopTextInputFocus
import com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes
import com.lagradost.mihon.ipc.MihonFilterDto

private data class FilterNavSection(
    val id: String,
    val title: String,
    val filterIndices: List<Int>,
)

fun countActiveMangaFilters(
    filters: List<MihonFilterDto>,
    baseline: List<MihonFilterDto> = emptyList(),
): Int {
    var total = 0
    filters.forEachIndexed { idx, filter ->
        val base = baseline.getOrNull(idx)
        total += countFilterDiff(filter, base)
    }
    return total
}

private fun countFilterDiff(
    filter: MihonFilterDto,
    baseline: MihonFilterDto?,
): Int {
    return when (filter.type) {
        "checkbox" -> {
            val defaultVal = baseline?.stateBoolean ?: false
            if ((filter.stateBoolean ?: false) != defaultVal) 1 else 0
        }
        "tristate" -> {
            val defaultVal = baseline?.stateInt ?: 0
            if ((filter.stateInt ?: 0) != defaultVal) 1 else 0
        }
        "text" -> {
            val defaultVal = baseline?.stateString.orEmpty()
            if (filter.stateString.orEmpty() != defaultVal) 1 else 0
        }
        "select" -> {
            val defaultVal = baseline?.stateInt ?: 0
            if ((filter.stateInt ?: 0) != defaultVal) 1 else 0
        }
        "sort" -> {
            if (baseline == null) {
                0
            } else if (filter.sortIndex != baseline.sortIndex || filter.sortAscending != baseline.sortAscending) {
                1
            } else {
                0
            }
        }
        "group" -> {
            var count = 0
            filter.children.forEachIndexed { childIdx, child ->
                count += countFilterDiff(child, baseline?.children?.getOrNull(childIdx))
            }
            count
        }
        else -> 0
    }
}

fun summarizeActiveMangaFilters(
    filters: List<MihonFilterDto>,
    baseline: List<MihonFilterDto> = emptyList(),
    maxItems: Int = 6,
): List<String> {
    val parts = mutableListOf<String>()
    fun collect(filter: MihonFilterDto, base: MihonFilterDto?) {
        if (parts.size >= maxItems) return
        when (filter.type) {
            "checkbox" -> {
                if ((filter.stateBoolean ?: false) && !(base?.stateBoolean ?: false)) {
                    parts += filter.name
                }
            }
            "tristate" -> {
                val stateVal = filter.stateInt ?: 0
                val baseVal = base?.stateInt ?: 0
                if (stateVal != baseVal) {
                    when (stateVal) {
                        1 -> parts += "+${filter.name}"
                        2 -> parts += "-${filter.name}"
                    }
                }
            }
            "text" -> {
                val value = filter.stateString?.trim().orEmpty()
                if (value.isNotBlank() && value != base?.stateString.orEmpty()) {
                    parts += "${filter.name}: $value"
                }
            }
            "select" -> {
                val idx = filter.stateInt ?: 0
                val baseIdx = base?.stateInt ?: 0
                if (idx != baseIdx) {
                    val label = filter.values.getOrNull(idx)
                    if (!label.isNullOrBlank()) {
                        parts += "${filter.name}: $label"
                    }
                }
            }
            "sort" -> {
                val idx = filter.sortIndex ?: 0
                val asc = filter.sortAscending ?: false
                if (base != null && (idx != (base.sortIndex ?: 0) || asc != (base.sortAscending ?: false))) {
                    val label = filter.values.getOrNull(idx)
                    if (!label.isNullOrBlank()) {
                        parts += "Sort: $label ${if (asc) "↑" else "↓"}"
                    }
                }
            }
            "group" -> {
                filter.children.forEachIndexed { childIdx, child ->
                    collect(child, base?.children?.getOrNull(childIdx))
                }
            }
        }
    }
    filters.forEachIndexed { idx, filter -> collect(filter, baseline.getOrNull(idx)) }
    return parts
}

@Composable
fun MangaFilterDialogContent(
    sourceName: String,
    initialFilters: List<MihonFilterDto>,
    defaultFilters: List<MihonFilterDto> = emptyList(),
    onReset: () -> Unit,
    onApply: (List<MihonFilterDto>) -> Unit,
    onClose: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val editable = remember(initialFilters) {
        mutableStateListOf<MihonFilterDto>().apply { addAll(initialFilters) }
    }
    var filterQuery by remember { mutableStateOf("") }
    var selectedSectionId by remember { mutableStateOf("all") }

    val sections = remember(editable.toList()) {
        buildFilterSections(editable)
    }
    val effectiveSectionId = remember(sections, selectedSectionId) {
        if (selectedSectionId == "all" || sections.any { it.id == selectedSectionId }) {
            selectedSectionId
        } else {
            "all"
        }
    }

    val activeCount = remember(editable.toList(), defaultFilters) {
        countActiveMangaFilters(editable, defaultFilters)
    }
    val activeSummary = remember(editable.toList(), defaultFilters) {
        summarizeActiveMangaFilters(editable, defaultFilters, maxItems = 4)
    }

    val visibleIndices = remember(editable.toList(), sections, effectiveSectionId, filterQuery) {
        val baseIndices = if (effectiveSectionId == "all") {
            editable.indices.toList()
        } else {
            sections.firstOrNull { it.id == effectiveSectionId }?.filterIndices ?: editable.indices.toList()
        }
        val q = filterQuery.trim()
        if (q.isBlank()) {
            baseIndices
        } else {
            baseIndices.filter { idx -> filterMatchesQuery(editable[idx], q) }
        }
    }

    val listState = rememberLazyListState()
    val buttonShapes = LocalDesktopButtonShapes.current

    Column(modifier = Modifier.fillMaxSize()) {
        // Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "$sourceName — Catalog Filters",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = theme.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (activeCount > 0) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        ) {
                            Text(
                                text = "$activeCount active",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
                Text(
                    text = "Configure sorting, genres, tags, and source metadata criteria for catalog search.",
                    style = MaterialTheme.typography.bodySmall,
                    color = theme.TextMuted,
                )
            }

            OutlinedTextField(
                value = filterQuery,
                onValueChange = { filterQuery = it },
                placeholder = { Text("Search tags or options...", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(17.dp)) },
                trailingIcon = {
                    if (filterQuery.isNotEmpty()) {
                        DesktopIconButton(onClick = { filterQuery = "" }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Clear, contentDescription = "Clear filter search", modifier = Modifier.size(15.dp))
                        }
                    }
                },
                singleLine = true,
                shape = buttonShapes.medium,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                ),
                modifier = Modifier
                    .width(280.dp)
                    .desktopTextInputFocus(shape = buttonShapes.medium, singleLine = true) {
                        if (filterQuery.isNotEmpty()) {
                            filterQuery = ""
                            true
                        } else {
                            false
                        }
                    },
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

        // Split-Pane Body
        if (editable.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.FilterList, contentDescription = null, modifier = Modifier.size(44.dp), tint = theme.TextMuted.copy(alpha = 0.6f))
                    Text("This source does not expose catalog filters.", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("You can still search directly by title from the Manga bar.", style = MaterialTheme.typography.bodySmall, color = theme.TextMuted)
                }
            }
        } else {
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                // Left Category Navigation Rail
                if (sections.size > 1) {
                    val navScroll = rememberScrollState()
                    Column(
                        modifier = Modifier
                            .width(220.dp)
                            .fillMaxHeight()
                            .verticalScroll(navScroll)
                            .padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FilterNavItem(
                            title = "All Sections",
                            activeBadge = activeCount,
                            selected = effectiveSectionId == "all",
                            onClick = { selectedSectionId = "all" },
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                            modifier = Modifier.padding(vertical = 6.dp),
                        )
                        sections.forEach { section ->
                            val sectionActive = section.filterIndices.sumOf { idx ->
                                countFilterDiff(editable[idx], defaultFilters.getOrNull(idx))
                            }
                            FilterNavItem(
                                title = section.title,
                                activeBadge = sectionActive,
                                selected = effectiveSectionId == section.id,
                                onClick = { selectedSectionId = section.id },
                            )
                        }
                    }

                    VerticalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                        modifier = Modifier.fillMaxHeight(),
                    )
                }

                // Right Workspace
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                ) {
                    if (visibleIndices.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("No filter options match \"$filterQuery\"", color = theme.TextMuted)
                                DesktopOutlinedButton(onClick = { filterQuery = "" }, modifier = Modifier.height(36.dp)) {
                                    Text("Clear Filter Search", fontSize = 12.sp)
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(end = 14.dp, bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            itemsIndexed(visibleIndices, key = { _, idx -> "${idx}_${editable[idx].type}_${editable[idx].name}" }) { _, actualIdx ->
                                val filter = editable[actualIdx]
                                val baseline = defaultFilters.getOrNull(actualIdx)
                                DesktopFilterItemBlock(
                                    filter = filter,
                                    baseline = baseline,
                                    searchQuery = filterQuery.trim(),
                                    onChange = { updated -> editable[actualIdx] = updated },
                                )
                            }
                        }

                        DesktopVerticalScrollbar(
                            listState = listState,
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

        // Grouped Sticky Footer Action Zone (AGENTS.md §9.5)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = when {
                    activeSummary.isNotEmpty() -> activeSummary.joinToString("  •  ")
                    activeCount > 0 -> "$activeCount custom filter modifications"
                    else -> "Using default source filters"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (activeCount > 0) MaterialTheme.colorScheme.primary else theme.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 16.dp),
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DesktopOutlinedButton(onClick = onReset, modifier = Modifier.height(40.dp)) {
                    Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Reset")
                }
                DesktopOutlinedButton(onClick = onClose, modifier = Modifier.height(40.dp)) {
                    Text("Cancel")
                }
                DesktopButton(onClick = { onApply(editable.toList()) }, modifier = Modifier.height(40.dp)) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Apply Filters")
                }
            }
        }
    }
}

@Composable
private fun FilterNavItem(
    title: String,
    activeBadge: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(10.dp)

    Surface(
        onClick = onClick,
        shape = shape,
        interactionSource = interaction,
        color = when {
            selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
            isHovered -> theme.SurfaceElevated.copy(alpha = 0.65f)
            else -> androidx.compose.ui.graphics.Color.Transparent
        },
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)) else null,
        modifier = Modifier
            .fillMaxWidth()
            .pointerHoverIcon(PointerIcon.Hand)
            .desktopInteractiveFocus(interactionSource = interaction, shape = shape),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.primary else theme.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (activeBadge > 0) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                ) {
                    Text(
                        text = activeBadge.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopFilterItemBlock(
    filter: MihonFilterDto,
    baseline: MihonFilterDto?,
    searchQuery: String,
    onChange: (MihonFilterDto) -> Unit,
) {
    val theme = LocalDesktopTheme.current
    when (filter.type) {
        "header" -> {
            Text(
                text = filter.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
            )
        }
        "separator" -> {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
        }
        "checkbox" -> {
            val checked = filter.stateBoolean ?: false
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = theme.SurfaceElevated.copy(alpha = 0.42f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onChange(filter.copy(stateBoolean = !checked)) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(filter.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    androidx.compose.material3.Checkbox(
                        checked = checked,
                        onCheckedChange = { onChange(filter.copy(stateBoolean = it)) },
                    )
                }
            }
        }
        "tristate" -> {
            val stateVal = filter.stateInt ?: 0
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = theme.SurfaceElevated.copy(alpha = 0.42f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onChange(filter.copy(stateInt = (stateVal + 1) % 3)) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(filter.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            text = when (stateVal) {
                                1 -> "Included"
                                2 -> "Excluded"
                                else -> "Ignored (click to include)"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = when (stateVal) {
                                1 -> MaterialTheme.colorScheme.primary
                                2 -> MaterialTheme.colorScheme.error
                                else -> theme.TextMuted
                            },
                        )
                    }
                    FilterStateBadgePill(
                        label = filter.name,
                        state = stateVal,
                        isTriState = true,
                        onClick = { onChange(filter.copy(stateInt = (stateVal + 1) % 3)) },
                    )
                }
            }
        }
        "text" -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = theme.SurfaceElevated.copy(alpha = 0.42f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(filter.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = filter.stateString ?: "",
                        onValueChange = { onChange(filter.copy(stateString = it)) },
                        placeholder = { Text("Enter ${filter.name.lowercase()}...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = LocalDesktopButtonShapes.current.medium,
                    )
                }
            }
        }
        "select" -> {
            var expanded by remember { mutableStateOf(false) }
            val idx = (filter.stateInt ?: 0).coerceIn(0, (filter.values.size - 1).coerceAtLeast(0))
            val currentLabel = filter.values.getOrElse(idx) { "" }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = theme.SurfaceElevated.copy(alpha = 0.42f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = filter.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    Box {
                        DesktopOutlinedButton(onClick = { expanded = true }, modifier = Modifier.height(38.dp)) {
                            Text(currentLabel.ifBlank { "Select" }, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        AppDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            filter.values.forEachIndexed { valueIdx, label ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = label,
                                            fontSize = 13.sp,
                                            fontWeight = if (valueIdx == idx) FontWeight.Bold else FontWeight.Normal,
                                        )
                                    },
                                    onClick = {
                                        onChange(filter.copy(stateInt = valueIdx))
                                        expanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        "sort" -> {
            val activeIdx = filter.sortIndex ?: 0
            val ascending = filter.sortAscending ?: false
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = theme.SurfaceElevated.copy(alpha = 0.42f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(filter.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            text = "Click active sort option to toggle ↑ / ↓",
                            style = MaterialTheme.typography.labelSmall,
                            color = theme.TextMuted,
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        filter.values.forEachIndexed { idx, label ->
                            val selected = idx == activeIdx
                            val chipShape = LocalDesktopButtonShapes.current.compact
                            Surface(
                                onClick = {
                                    val nextAsc = if (selected) !ascending else false
                                    onChange(filter.copy(sortIndex = idx, sortAscending = nextAsc))
                                },
                                shape = chipShape,
                                color = if (selected) MaterialTheme.colorScheme.primary else theme.SurfaceCard.copy(alpha = 0.7f),
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                ),
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) MaterialTheme.colorScheme.onPrimary else theme.TextPrimary,
                                    )
                                    if (selected) {
                                        Icon(
                                            imageVector = if (ascending) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                                            contentDescription = if (ascending) "Ascending" else "Descending",
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        "group" -> {
            val visibleChildren = if (searchQuery.isBlank()) {
                filter.children.indices.toList()
            } else {
                val groupNameMatches = filter.name.contains(searchQuery, ignoreCase = true)
                if (groupNameMatches) {
                    filter.children.indices.toList()
                } else {
                    filter.children.indices.filter { childIdx ->
                        filterMatchesQuery(filter.children[childIdx], searchQuery)
                    }
                }
            }

            if (visibleChildren.isEmpty()) return

            val allTagStyle = visibleChildren.all { idx ->
                val t = filter.children[idx].type
                t == "checkbox" || t == "tristate"
            }
            val hasTriState = visibleChildren.any { filter.children[it].type == "tristate" }
            val activeInGroup = countFilterDiff(filter, baseline)

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = theme.SurfaceElevated.copy(alpha = 0.42f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(filter.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    text = "${filter.children.size} options",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = theme.TextMuted,
                                )
                            }
                            if (hasTriState) {
                                Text(
                                    text = "Click tag pill to cycle: Off → Include (✓) → Exclude (✕)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = theme.TextMuted,
                                )
                            }
                        }
                        if (activeInGroup > 0) {
                            DesktopTextButton(
                                onClick = {
                                    val cleared = filter.children.mapIndexed { idx, child ->
                                        val baseChild = baseline?.children?.getOrNull(idx)
                                        when (child.type) {
                                            "checkbox" -> child.copy(stateBoolean = baseChild?.stateBoolean ?: false)
                                            "tristate" -> child.copy(stateInt = baseChild?.stateInt ?: 0)
                                            else -> child
                                        }
                                    }
                                    onChange(filter.copy(children = cleared))
                                },
                            ) {
                                Text("Clear Group ($activeInGroup)", fontSize = 12.sp)
                            }
                        }
                    }

                    if (allTagStyle) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            visibleChildren.forEach { childIdx ->
                                val child = filter.children[childIdx]
                                val state = when (child.type) {
                                    "checkbox" -> if (child.stateBoolean == true) 1 else 0
                                    "tristate" -> child.stateInt ?: 0
                                    else -> 0
                                }
                                FilterStateBadgePill(
                                    label = child.name,
                                    state = state,
                                    isTriState = child.type == "tristate",
                                    onClick = {
                                        val mutable = filter.children.toMutableList()
                                        mutable[childIdx] = if (child.type == "checkbox") {
                                            child.copy(stateBoolean = !(child.stateBoolean ?: false))
                                        } else {
                                            child.copy(stateInt = ((child.stateInt ?: 0) + 1) % 3)
                                        }
                                        onChange(filter.copy(children = mutable))
                                    },
                                )
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            visibleChildren.forEach { childIdx ->
                                DesktopFilterItemBlock(
                                    filter = filter.children[childIdx],
                                    baseline = baseline?.children?.getOrNull(childIdx),
                                    searchQuery = searchQuery,
                                    onChange = { updatedChild ->
                                        val mutable = filter.children.toMutableList()
                                        mutable[childIdx] = updatedChild
                                        onChange(filter.copy(children = mutable))
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterStateBadgePill(
    label: String,
    state: Int, // 0 = off, 1 = include, 2 = exclude
    isTriState: Boolean,
    onClick: () -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val shape = LocalDesktopButtonShapes.current.compact
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()

    val containerColor = when (state) {
        1 -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
        2 -> MaterialTheme.colorScheme.error.copy(alpha = 0.20f)
        else -> if (isHovered) theme.SurfaceElevated else theme.SurfaceCard.copy(alpha = 0.65f)
    }
    val borderColor = when (state) {
        1 -> MaterialTheme.colorScheme.primary
        2 -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isHovered) 0.6f else 0.35f)
    }
    val textColor = when (state) {
        1 -> MaterialTheme.colorScheme.primary
        2 -> MaterialTheme.colorScheme.error
        else -> theme.TextPrimary
    }

    Surface(
        onClick = onClick,
        shape = shape,
        interactionSource = interaction,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .pointerHoverIcon(PointerIcon.Hand)
            .hoverable(interaction)
            .desktopInteractiveFocus(interactionSource = interaction, shape = shape),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            when (state) {
                1 -> Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "Included",
                    tint = textColor,
                    modifier = Modifier.size(13.dp),
                )
                2 -> Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Excluded",
                    tint = textColor,
                    modifier = Modifier.size(13.dp),
                )
                else -> if (isTriState) {
                    Spacer(Modifier.width(0.dp))
                }
            }
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (state != 0) FontWeight.SemiBold else FontWeight.Normal,
                color = textColor,
                textDecoration = if (state == 2) TextDecoration.LineThrough else TextDecoration.None,
            )
        }
    }
}

private fun buildFilterSections(filters: List<MihonFilterDto>): List<FilterNavSection> {
    val generalIndices = mutableListOf<Int>()
    val sections = mutableListOf<FilterNavSection>()

    filters.forEachIndexed { idx, filter ->
        when (filter.type) {
            "group" -> sections += FilterNavSection(
                id = "group_$idx",
                title = filter.name.ifBlank { "Group ${idx + 1}" },
                filterIndices = listOf(idx),
            )
            "header", "separator" -> {
                // Header dividers sit cleanly inside "General & Sort"
                generalIndices += idx
            }
            else -> generalIndices += idx
        }
    }

    val meaningfulGeneral = generalIndices.filter { idx ->
        val t = filters[idx].type
        t != "header" && t != "separator"
    }
    val finalList = mutableListOf<FilterNavSection>()
    if (meaningfulGeneral.isNotEmpty()) {
        finalList += FilterNavSection(
            id = "general",
            title = "General & Sort",
            filterIndices = generalIndices,
        )
    }
    finalList.addAll(sections)
    return finalList
}

private fun filterMatchesQuery(
    filter: MihonFilterDto,
    query: String,
): Boolean {
    if (query.isBlank()) return true
    if (filter.name.contains(query, ignoreCase = true)) return true
    if (filter.values.any { it.contains(query, ignoreCase = true) }) return true
    return filter.children.any { filterMatchesQuery(it, query) }
}
