package io.github.x45651454.ao3reader

import io.github.x45651454.ao3reader.data.Rating
import io.github.x45651454.ao3reader.data.WorkSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NsfwFilterTest {

    private fun work(id: Long, rating: String) = WorkSummary(
        id = id,
        title = "t$id",
        author = "a",
        rating = rating,
        warning = "",
        category = "",
        isComplete = true,
        fandoms = emptyList(),
        tags = emptyList(),
        summary = "",
        updated = "",
        stats = emptyMap(),
    )

    private val works = listOf(
        work(1, "Explicit"),
        work(2, "Mature"),
        work(3, "Teen And Up Audiences"),
        work(4, "General Audiences"),
        work(5, "Not Rated"),
        work(6, ""),
    )

    private fun visible(v: Rating.Visibility) =
        Rating.filterVisible(works, v).map { it.id }

    @Test
    fun allOnReturnsOriginalList() {
        assertSame(works, Rating.filterVisible(works, Rating.Visibility()))
    }

    @Test
    fun explicitOffDropsOnlyExplicit() {
        assertEquals(listOf(2L, 3L, 4L, 5L, 6L), visible(Rating.Visibility(explicit = false)))
    }

    @Test
    fun matureOffKeepsExplicit() {
        // 独立开关：关掉 Mature 不影响 Explicit 的显示
        assertEquals(listOf(1L, 3L, 4L, 5L, 6L), visible(Rating.Visibility(mature = false)))
    }

    @Test
    fun notRatedOffDropsNotRatedButKeepsUnknown() {
        // 无法识别分级的（空串）始终显示：AO3 改版导致解析失效时不至于清空列表
        assertEquals(listOf(1L, 2L, 3L, 4L, 6L), visible(Rating.Visibility(notRated = false)))
    }

    @Test
    fun generalOffLeavesNotRatedAndUnknown() {
        assertEquals(listOf(1L, 2L, 3L, 5L, 6L), visible(Rating.Visibility(general = false)))
    }

    @Test
    fun onlyGeneralOnShowsOnlyGeneral() {
        val v = Rating.Visibility(explicit = false, mature = false, teen = false, notRated = false)
        assertEquals(listOf(4L, 6L), visible(v))
    }

    @Test
    fun slugInputFollowsSameRules() {
        val mixed = listOf(work(1, "explicit"), work(2, "teen-audience"), work(3, "notrated"))
        assertEquals(
            listOf(2L, 3L),
            Rating.filterVisible(mixed, Rating.Visibility(explicit = false)).map { it.id },
        )
    }

    @Test
    fun emptyListStaysEmpty() {
        assertEquals(
            emptyList<WorkSummary>(),
            Rating.filterVisible(emptyList(), Rating.Visibility(teen = false)),
        )
    }
}
