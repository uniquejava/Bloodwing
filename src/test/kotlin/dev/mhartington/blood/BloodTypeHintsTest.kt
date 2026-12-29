package dev.mhartington.blood

import com.intellij.codeInsight.hints.InlayGroup
import com.intellij.codeInsight.hints.declarative.DeclarativeInlayHintsSettings
import com.intellij.codeInsight.hints.declarative.InlayHintsProviderExtensionBean
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class BloodTypeHintsTest : BasePlatformTestCase() {
    private fun checkHints(marked: String) {
        val expected = mutableListOf<Pair<Int, String>>()
        var removed = 0
        val code = Regex("«([^»]+)»").replace(marked) {
            expected.add(it.range.first - removed to it.groupValues[1])
            removed += it.value.length
            ""
        }
        val actual = mutableListOf<Pair<Int, String>>()
        BloodCompletions(code, code.length).collectTypeHints { offset, type -> actual.add(offset to type) }
        assertEquals(expected, actual)
    }

    fun testSettingsAndEditor() {
        val provider = InlayHintsProviderExtensionBean.EP.extensionList.single { it.language == "Blood" }
        assertEquals(InlayGroup.TYPES_GROUP, provider.group)
        assertEquals("Local variable types", provider.getProviderName())
        assertTrue(provider.isEnabledByDefault)
        val code = javaClass.getResource("/inlayProviders/${provider.providerId}/preview.blood")!!.readText()
        myFixture.configureByText("preview.blood", code)
        fun offsets(): List<Int> {
            myFixture.doHighlighting()
            return myFixture.editor.inlayModel.getInlineElementsInRange(0, code.length).map { it.offset }
        }
        assertEquals(listOf(code.indexOf("name =") + 4, code.indexOf("count =") + 5), offsets())
        val settings = DeclarativeInlayHintsSettings.getInstance()
        val saved = DeclarativeInlayHintsSettings.HintsState().apply { copyFrom(settings.state) }
        try {
            settings.setProviderEnabled(provider.requiredProviderId(), false)
            myFixture.type(" ")
            assertEmpty(offsets())
        } finally {
            settings.loadState(saved)
        }
    }

    fun testBindingsAndCalls() = checkHints("""
        struct Line { sku: str }
        fn f(lines: Vec<Line>, counts: Map<str, u64>) {
            let names«Vec<str>» = Vec.new<str>()
            let prices«Map<str, u64>» = Map<str, u64>.new()
            let price«Option<u64>» = prices.remove("tea")
            let first«Line» = lines[0]
            let label«str» = first.sku.trim()
            let size«u64» = sample().sku.trim().len()
            let removed«Option<u64>» = counts.remove(label)
            let copy«Option<u64>» = removed
            let row«Line» = Line { sku: "tea" }
        }
        fn sample() -> Line { Line { sku: "tea" } }
    """)

    fun testLiteralsAndShadowing() = checkHints("""
        fn f() {
            let s«str» = "🍵"
            let ok«bool» = true
            let n«u64» = 17
            let small«i32» = 3i32
            let ratio«f64» = 0.75
            let raw«str» = r"let nope = 1"
            if ok {
                let s«bool» = false
                let local«bool» = s
            }
            let outer«str» = s
        }
    """)

    fun testSkipExplicitUnknownAndPartialExpressions() = checkHints("""
        fn f(s: str) {
            // let fake = true
            let a: str = "typed"
            let _ = s
            let (x, y) = pair()
            let unknown = missing()
            let partial = Vec.new()
            let comparison = s == "tea"
            let unfinished = s.trim(
            let incomplete = s.
            let last = "unfinished
    """)
}
