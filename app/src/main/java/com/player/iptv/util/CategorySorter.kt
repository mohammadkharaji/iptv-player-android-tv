package com.player.iptv.util

import com.player.iptv.data.db.entity.CategoryEntity
import java.util.Locale

internal data class CategorySortKey(
    val group: Int,
    val primaryScore: Int,
    val is4k: Int,
    val name: String,
) : Comparable<CategorySortKey> {
    override fun compareTo(other: CategorySortKey): Int {
        if (group != other.group) return group.compareTo(other.group)
        if (primaryScore != other.primaryScore) return other.primaryScore.compareTo(primaryScore) // descending (higher first)
        if (is4k != other.is4k) return is4k.compareTo(other.is4k) // normal before 4k
        return name.compareTo(other.name, ignoreCase = true)
    }
}

object CategorySorter {
    private val YEAR_REGEX = Regex("(\\d{4})")
    private val YEAR_RANGE_REGEX = Regex("\\d{4}~(\\d{4})")

    fun sortCategories(list: List<CategoryEntity>): List<CategoryEntity> =
        list.sortedWith { c1, c2 ->
            val k1 = getCategorySortKey(c1.categoryName)
            val k2 = getCategorySortKey(c2.categoryName)
            k1.compareTo(k2)
        }

    internal fun getCategorySortKey(name: String): CategorySortKey {
        val u = name.uppercase(Locale.ROOT)
        val isIrani = u.contains("IRAN") || u.contains("ایران") || u.contains("PERSIAN")
        if (isIrani) {
            val score =
                when {
                    u.contains("NEW") || u.contains("جدید") -> 1000
                    u.contains("VOD") -> 950
                    u.contains("IRIB") -> 920
                    u.contains("90") || u.contains("۹۰") -> 900
                    u.contains("80") || u.contains("۸۰") -> 800
                    u.contains("70") || u.contains("۷۰") -> 700
                    u.contains("60") || u.contains("۶۰") -> 600
                    u.contains("50") || u.contains("۵۰") -> 500
                    u.contains("CLASSIC") || u.contains("کلاسیک") -> 100
                    else -> 200
                }
            return CategorySortKey(group = 0, primaryScore = score, is4k = 0, name = name)
        }

        // Check for 4-digit years (e.g. 2027, 2026, or ranges 1940~1949)
        val match = YEAR_REGEX.find(name)
        if (match != null) {
            var year = match.groupValues[1].toIntOrNull() ?: 0
            val rangeMatch = YEAR_RANGE_REGEX.find(name)
            if (rangeMatch != null) {
                year = rangeMatch.groupValues[1].toIntOrNull() ?: year
            }
            val is4k = if (u.contains("4K")) 1 else 0
            return CategorySortKey(group = 1, primaryScore = year, is4k = is4k, name = name)
        }

        // Other foreign categories (e.g. Animations, Turkish, Korean)
        return CategorySortKey(group = 2, primaryScore = 0, is4k = 0, name = name)
    }
}
