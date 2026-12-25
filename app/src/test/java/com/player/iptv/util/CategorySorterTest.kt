package com.player.iptv.util

import com.player.iptv.data.db.entity.CategoryEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class CategorySorterTest {
    private fun cat(
        name: String,
        id: String = name,
    ): CategoryEntity = CategoryEntity(categoryId = id, categoryName = name, type = "movie")

    @Test
    fun sortCategories_ordersIranianHierarchyCorrectly() {
        val shuffled =
            listOf(
                cat("فیلم ایرانی کلاسیک"),
                cat("Iran Generic"),
                cat("Persian 50"),
                cat("ایرانی دهه ۶۰"),
                cat("ایرانی دهه 70"),
                cat("Iran 80s"),
                cat("ایرانی دهه ۹۰"),
                cat("IRIB Iranian"),
                cat("Persian VOD"),
                cat("فیلم ایرانی جدید"),
                cat("Iranian NEW"),
            )

        val sortedNames = CategorySorter.sortCategories(shuffled).map { it.categoryName }

        assertEquals(
            listOf(
                "Iranian NEW",
                "فیلم ایرانی جدید",
                "Persian VOD",
                "IRIB Iranian",
                "ایرانی دهه ۹۰",
                "Iran 80s",
                "ایرانی دهه 70",
                "ایرانی دهه ۶۰",
                "Persian 50",
                "Iran Generic",
                "فیلم ایرانی کلاسیک",
            ),
            sortedNames,
        )
    }

    @Test
    fun sortCategories_keepsIranianCategoryWithYearInGroup0AheadOfForeignYear() {
        val input =
            listOf(
                cat("2027"),
                cat("2025"),
                cat("Iran 2025"),
            )

        val sortedNames = CategorySorter.sortCategories(input).map { it.categoryName }
        assertEquals(listOf("Iran 2025", "2027", "2025"), sortedNames)
    }

    @Test
    fun sortCategories_ordersYearsDescendingAndUsesUpperBoundForRanges() {
        val input =
            listOf(
                cat("1945"),
                cat("1940~1949"),
                cat("2025"),
                cat("2027"),
                cat("2026"),
            )

        val sortedNames = CategorySorter.sortCategories(input).map { it.categoryName }
        assertEquals(listOf("2027", "2026", "2025", "1940~1949", "1945"), sortedNames)
    }

    @Test
    fun sortCategories_placesNormalBefore4kForSameYear() {
        val input =
            listOf(
                cat("2025 4K"),
                cat("2025"),
                cat("2024 4k"),
                cat("2024"),
            )

        val sortedNames = CategorySorter.sortCategories(input).map { it.categoryName }
        assertEquals(listOf("2025", "2025 4K", "2024", "2024 4k"), sortedNames)
    }

    @Test
    fun sortCategories_placesForeignCategoriesAfterYearsSortedAlphabeticallyCaseInsensitive() {
        val input =
            listOf(
                cat("Turkish"),
                cat("korean"),
                cat("Animations"),
                cat("2024"),
                cat("Iranian"),
            )

        val sortedNames = CategorySorter.sortCategories(input).map { it.categoryName }
        assertEquals(listOf("Iranian", "2024", "Animations", "korean", "Turkish"), sortedNames)
    }

    @Test
    fun sortCategories_handlesEmptyAndSingleElementLists() {
        assertEquals(emptyList<CategoryEntity>(), CategorySorter.sortCategories(emptyList()))

        val single = listOf(cat("Documentary"))
        assertEquals(single, CategorySorter.sortCategories(single))
    }
}
