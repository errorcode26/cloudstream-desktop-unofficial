package com.lagradost.mihon.runtime

import com.lagradost.mihon.ipc.MihonFilterDto
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList

object MihonFilterMapper {
    fun toDtoList(filterList: FilterList): List<MihonFilterDto> =
        filterList.list.mapIndexed { index, filter -> toDto(index, filter) }

    private fun toDto(
        index: Int,
        filter: Filter<*>,
    ): MihonFilterDto =
        when (filter) {
            is Filter.Header -> MihonFilterDto(index = index, type = "header", name = filter.name)
            is Filter.Separator -> MihonFilterDto(index = index, type = "separator", name = filter.name)
            is Filter.CheckBox -> MihonFilterDto(
                index = index,
                type = "checkbox",
                name = filter.name,
                stateBoolean = filter.state,
            )
            is Filter.TriState -> MihonFilterDto(
                index = index,
                type = "tristate",
                name = filter.name,
                stateInt = filter.state,
            )
            is Filter.Text -> MihonFilterDto(
                index = index,
                type = "text",
                name = filter.name,
                stateString = filter.state,
            )
            is Filter.Select<*> -> MihonFilterDto(
                index = index,
                type = "select",
                name = filter.name,
                values = filter.displayValues,
                stateInt = filter.state,
            )
            is Filter.Sort -> MihonFilterDto(
                index = index,
                type = "sort",
                name = filter.name,
                values = filter.values.toList(),
                sortIndex = filter.state?.index,
                sortAscending = filter.state?.ascending,
            )
            is Filter.Group<*> -> {
                val children = filter.state.mapIndexedNotNull { childIdx, child ->
                    if (child is Filter<*>) toDto(childIdx, child) else null
                }
                MihonFilterDto(
                    index = index,
                    type = "group",
                    name = filter.name,
                    children = children,
                )
            }
            else -> MihonFilterDto(index = index, type = "unknown", name = filter.name)
        }

    fun applyDtos(
        filterList: FilterList,
        dtos: List<MihonFilterDto>?,
    ): FilterList {
        if (dtos.isNullOrEmpty()) return filterList
        val byIndex = dtos.associateBy { it.index }
        filterList.list.forEachIndexed { idx, filter ->
            val dto = byIndex[idx] ?: return@forEachIndexed
            applyOne(filter, dto)
        }
        return filterList
    }

    private fun applyOne(
        filter: Filter<*>,
        dto: MihonFilterDto,
    ) {
        when (filter) {
            is Filter.CheckBox -> dto.stateBoolean?.let { filter.state = it }
            is Filter.TriState -> dto.stateInt?.let { filter.state = it }
            is Filter.Text -> dto.stateString?.let { filter.state = it }
            is Filter.Select<*> -> dto.stateInt?.let { idx ->
                if (idx in filter.values.indices) filter.state = idx
            }
            is Filter.Sort -> {
                val idx = dto.sortIndex
                val asc = dto.sortAscending
                if (idx != null && asc != null) {
                    filter.state = Filter.Sort.Selection(index = idx, ascending = asc)
                }
            }
            is Filter.Group<*> -> {
                val childByIdx = dto.children.associateBy { it.index }
                filter.state.forEachIndexed { childIdx, child ->
                    if (child is Filter<*>) {
                        childByIdx[childIdx]?.let { applyOne(child, it) }
                    }
                }
            }
            else -> {}
        }
    }
}
