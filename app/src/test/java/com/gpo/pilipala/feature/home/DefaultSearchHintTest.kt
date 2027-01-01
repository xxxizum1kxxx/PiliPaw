package com.gpo.pilipala.feature.home

import com.gpo.pilipala.core.net.BiliJson
import com.gpo.pilipala.core.net.asObj
import com.gpo.pilipala.feature.search.SearchHint
import com.gpo.pilipala.feature.search.SearchTarget
import com.gpo.pilipala.feature.search.resolveSearch
import org.junit.Assert.assertEquals
import org.junit.Test

class DefaultSearchHintTest {
    private fun hint(json: String) = BiliJson.parseToJsonElement(json).asObj.toSearchHint()

    @Test
    fun emptySubmitUsesKeywordAndKeepsFullPlaceholder() {
        val hint = hint("""{"show_name":"黑鸦Heya·8小时前更新","name":"黑鸦Heya"}""")
        assertEquals("黑鸦Heya·8小时前更新", hint.display)
        assertEquals(SearchTarget.Keyword("黑鸦Heya"), resolveSearch(hint.submittedText("  ")))
    }

    @Test
    fun plainRecommendationAndMeaningfulMiddleDotsSurvive() {
        assertEquals(SearchHint("时空GO蛙"), hint("""{"show_name":"时空GO蛙","name":"时空GO蛙"}"""))
        assertEquals("甲·乙", hint("""{"show_name":"推荐标题","name":"甲·乙"}""").submittedText(""))
        assertEquals("甲·8小时前更新记录", hint("""{"show_name":"甲·8小时前更新记录"}""").keyword)
    }

    @Test
    fun missingNameUsesDecodedSearchKeywordOnlyFromSearchLinks() {
        val hint = hint("""{"name":" ","show_name":"推荐标题","url":"https://search.bilibili.com/all?keyword=C%2B%2B&from=home"}""")
        assertEquals(SearchHint("推荐标题", "C++"), hint)
        assertEquals("标题", hint("""{"show_name":"标题","url":"https://www.bilibili.com/video/BV1?keyword=other"}""").keyword)
    }

    @Test
    fun handlesMissingAndRepeatedFields() {
        assertEquals("黑鸦Heya", hint("""{"show_name":"黑鸦Heya·8小时前更新"}""").submittedText(""))
        assertEquals("甲·乙", hint("""{"show_name":"甲·乙·12分钟前更新","name":"甲·乙·12分钟前更新"}""").keyword)
        assertEquals(SearchHint("文字"), hint("""{"name":"文字","show_name":null}"""))
        assertEquals(SearchHint(""), hint("{}"))
    }

    @Test
    fun manualInputAndResultPageResubmitsAreLiteral() {
        val literal = "黑鸦Heya·8小时前更新"
        assertEquals(literal, SearchHint(literal, "黑鸦Heya").submittedText(" $literal "))
        assertEquals(literal, SearchHint(literal).submittedText(""))
    }
}
