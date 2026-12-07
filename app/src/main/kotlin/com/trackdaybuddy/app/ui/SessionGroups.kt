package com.trackdaybuddy.app.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Pure date-grouping and collapse-state logic for the Sessions list.
 *
 * Kept Android-free and generic over a `startedAtMs` selector so ordering, zone boundaries
 * and the undated group can be unit-tested on the JVM without device or Compose state.
 */
internal object SessionGroups {

    data class Group<T>(val date: LocalDate?, val items: List<T>)

    fun <T> of(items: List<T>, zone: ZoneId, startedAtMs: (T) -> Long): List<Group<T>> {
        if (items.isEmpty()) return emptyList()

        val byDate = LinkedHashMap<LocalDate, MutableList<T>>()
        val undated = mutableListOf<T>()

        for (item in items) {
            val ms = startedAtMs(item)
            if (ms <= 0L) {
                undated.add(item)
            } else {
                val date = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
                byDate.getOrPut(date) { mutableListOf() }.add(item)
            }
        }

        val groups = ArrayList<Group<T>>(byDate.size + if (undated.isEmpty()) 0 else 1)
        for (date in byDate.keys.sortedDescending()) {
            val dayItems = byDate.getValue(date).sortedByDescending(startedAtMs)
            groups.add(Group(date = date, items = dayItems))
        }
        if (undated.isNotEmpty()) {
            groups.add(Group(date = null, items = undated.toList()))
        }
        return groups
    }

    fun key(group: Group<*>): String = group.date?.toString() ?: "unknown"

    fun initialCollapsed(groups: List<Group<*>>): Set<String> =
        groups.drop(1).mapTo(LinkedHashSet()) { key(it) }

    fun toggle(collapsed: Set<String>, key: String): Set<String> =
        if (key in collapsed) collapsed - key else collapsed + key
}
