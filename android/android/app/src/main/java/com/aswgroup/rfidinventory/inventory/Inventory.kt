package com.aswgroup.rfidinventory.inventory

/** One line of the store's expected inventory (from the server's "sync inventory"). */
data class ExpectedItem(val gtin: String, val qty: Int, val category: String, val description: String? = null)

/** Progress of one category: units read vs units expected. */
data class CategoryProgress(val name: String, val expected: Int, val counted: Int, val kind: Kind = Kind.CATEGORY) {
    enum class Kind { CATEGORY, NOT_EXPECTED, NO_EAN }
    /** 0..n (can pass 1.0 when more units than expected are read); null when nothing was expected. */
    val ratio: Float? get() = if (expected > 0) counted.toFloat() / expected else null
    val pct: Int? get() = ratio?.let { Math.round(it * 100) }
}

data class InventorySnapshot(
    val categories: List<CategoryProgress> = emptyList(),
    val expected: Int = 0,          // units expected in the store
    val counted: Int = 0,           // units read of EANs that were expected
    val notExpected: Int = 0,       // units read of EANs not in the expected inventory
    val withoutEan: Int = 0,        // tags that are not SGTIN-96
) {
    val ratio: Float? get() = if (expected > 0) counted.toFloat() / expected else null
    val pct: Int? get() = ratio?.let { Math.round(it * 100) }
}

object InventoryMath {
    const val NOT_EXPECTED = "No esperado"
    const val NO_EAN = "Sin EAN (no SGTIN)"
    const val NO_CATEGORY = "Sin categoría"

    /**
     * Groups the expected inventory by category and fills it with the units read.
     * [counts] = units read per GTIN-14. Categories are ordered by expected units (largest first);
     * "No esperado" and "Sin EAN" rows are added at the end only when they have units.
     */
    fun progress(expected: List<ExpectedItem>, counts: Map<String, Int>, withoutEan: Int = 0): InventorySnapshot {
        val categoryOf = HashMap<String, String>(expected.size * 2)
        val exp = LinkedHashMap<String, Int>()
        for (e in expected) {
            val cat = e.category.ifBlank { NO_CATEGORY }
            categoryOf[e.gtin] = cat
            exp[cat] = (exp[cat] ?: 0) + e.qty
        }
        val got = HashMap<String, Int>()
        var notExpected = 0
        for ((gtin, n) in counts) {
            val cat = categoryOf[gtin]
            if (cat == null) notExpected += n else got[cat] = (got[cat] ?: 0) + n
        }
        val rows = exp.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { CategoryProgress(it.key, it.value, got[it.key] ?: 0) }.toMutableList()
        if (notExpected > 0) rows += CategoryProgress(NOT_EXPECTED, 0, notExpected, CategoryProgress.Kind.NOT_EXPECTED)
        if (withoutEan > 0) rows += CategoryProgress(NO_EAN, 0, withoutEan, CategoryProgress.Kind.NO_EAN)
        return InventorySnapshot(rows, exp.values.sum(), got.values.sum(), notExpected, withoutEan)
    }

    /** Saves the expected inventory on the device (tab-separated), so a count can be resumed offline. */
    fun encode(items: List<ExpectedItem>): String = buildString {
        fun clean(s: String?) = s.orEmpty().replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
        for (i in items) append(i.gtin).append('\t').append(i.qty).append('\t').append(clean(i.category)).append('\t').append(clean(i.description)).append('\n')
    }

    fun decode(text: String): List<ExpectedItem> = text.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
        val f = line.split('\t')
        val qty = f.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
        ExpectedItem(f[0], qty, f.getOrNull(2).orEmpty().ifBlank { NO_CATEGORY }, f.getOrNull(3)?.ifBlank { null })
    }.toList()
}
