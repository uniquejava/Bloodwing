package io.github.uniquejava.bloodwing.ide.hints

import com.intellij.codeInsight.hints.InlayGroup
import com.intellij.codeInsight.hints.declarative.DeclarativeInlayHintsSettings
import com.intellij.codeInsight.hints.declarative.InlayHintsProviderExtensionBean
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.testFramework.utils.inlays.declarative.DeclarativeInlayHintsProviderTestCase

class BloodTypeHintsTest : DeclarativeInlayHintsProviderTestCase() {
    private fun checkHints(marked: String) {
        val expected = if ('«' in marked) marked.replace("«", "/*<# : ").replace("»", " #>*/")
            else "// NO_HINTS\n$marked"
        doTestProvider("shop.blood", expected, BloodTypeHintsProvider(), testMode = ProviderTestMode.SIMPLE)
    }

    fun testLineHintsFollowEachUse() = checkHints("""
        namespace shop
        fn read(line: Line) { let qty«u64» = line.qty }
        namespace shop.invoice
        struct Line { qty: str, amount: u64 }
        fn read(line: Line) {
            let qty«str» = line.qty
            let size«u64» = qty.trim().len()
        }
        namespace shop
        struct Line { qty: u64 }
        fn again(line: Line) { let qty«u64» = line.qty }
    """)

    fun testGenericFieldsFollowEachReceiverAndNamespace() = checkHints("""
        namespace shop
        struct Line { sku: str }
        struct Parcel<Contents> { item: Contents }
        fn inspect(p: Parcel<Line>, q: Parcel<str>) {
            let item«Line» = p.item
            let label«str» = q.item.trim()
            let sku«str» = p.item.sku
        }
        namespace shop.invoice
        struct Line { sku: u64 }
        struct Parcel<Contents> { item: Option<Contents> }
        fn inspect(p: Parcel<Line>) { let item«Option<Line>» = p.item }
    """)

    fun testGenericFieldsAndCallsRequireKnownArguments() = checkHints("""
        struct Plain { item: str }
        struct Parcel<Contents> { item: Contents }
        fn Parcel.replace<Value>(mut p: Parcel<Value>, move next: Value) -> Value {}
        struct Line { sku: str }
        struct Line { amount: u64 }
        fn inspect<Value>(plain: Plain<str>, bare: Parcel, extra: Parcel<str, u64>, hole: Parcel<_>, missing: Parcel<Missing>,
                           ambiguous: Parcel<Line>, generic: Parcel<Value>, nested: Parcel<Map<str, Missing>>) {
            let a = bare.item
            let b = extra.item
            let c = hole.replace("tea")
            let d = missing.item
            let e = ambiguous.replace("tea")
            let f = generic.item
            let g = nested.item
            let h = plain.item
        }
    """)

    fun testGenericFunctionParameterDoesNotResolveToSameNamedStructure() = checkHints("""
        struct Parcel<Contents> { item: Contents }
        struct Product { sku: str }
        fn make() -> Parcel<Product> {}
        fn before(p: Parcel<Product>) { let a«Product» = p.item }
        fn inspect<Product>(p: Parcel<Product>) {
            let b = p.item
            let c = p.item.sku
            let local: Parcel<Product> = p
            let e = local.item
            let from_factory«Product» = make().item
        }
        fn after(p: Parcel<Product>) { let d«Product» = p.item }
    """)

    fun testGenericArgumentNamedLikeABuiltinPlaceholder() = checkHints("""
        struct T { sku: str }
        struct Parcel<Contents> { item: Contents }
        fn Parcel.replace<Value>(mut p: Parcel<Value>, move next: Value) -> Value {}
        fn inspect(p: Parcel<T>, values: Vec<_>) {
            let item«T» = p.item
            let old«T» = p.replace(item)
            let label«str» = old.sku
            let unknown = Vec.new()
            let uncertain = values.get_cloned(0)
        }
    """)

    fun testGenericListsAcceptNewlineSeparatorsAndTrailingCommas() = checkHints("""
        struct Pair<First: Convert<str, u64>
                    Second,> { one: First, two: Second }
        fn inspect(p: Pair<Map<str, u64,>
                           str,>) {
            let counts«Map<str, u64>» = p.one
            let label«str» = p.two.trim()
        }
    """)

    fun testGenericArgumentsCheckTheNestedTypeArity() = checkHints("""
        struct Parcel<Contents> { item: Contents }
        enum Maybe<Value> { No, Yes(Value) }
        fn inspect(a: Parcel<[u8; 4]>, b: Parcel<buf<u8>>, c: Parcel<simd<u32, 4>>,
                    d: Parcel<Box<str>>, e: Parcel<Maybe>, f: Parcel<Maybe<str>>, g: Parcel<Map<str>>) {
            let array«[u8; 4]» = a.item
            let buffer«buf<u8>» = b.item
            let lanes«simd<u32, 4>» = c.item
            let boxed«Box<str>» = d.item
            let missing = e.item
            let maybe«Maybe<str>» = f.item
            let incomplete = g.item
        }
    """)

    fun testServiceResultAndShadowing() = checkHints("""
        namespace shop
        priv fn cents(count: u64) -> str {}
        fn price() needs { Prices } {
            let result«u64» = Prices.cents("tea")
            let label«str» = cents(7)
            if true {
                let Prices«str» = "local"
                let local«str» = Prices.trim()
                let unknown = Prices.cents("tea")
            }
            let restored«u64» = Prices.cents("tea")
            let unfinished = Prices.cents(
        }
        service Prices default Prices.Fixed { fn cents(sku: str) -> u64; }
        layer Prices.Fixed: Prices { fn cents(item: str) -> u64 { item.len() } }
        namespace shop.invoice
        service Prices { fn cents(count: u64) -> str; }
        fn quote() needs { Prices } {
            let result«str» = Prices.cents(2)
            let unknown = cents(2)
            let incomplete = Prices.cents(2
        }
    """)

    fun testAmbiguousDeclarationsHaveNoInferredResult() = checkHints("""
        struct Line { qty: u64 }
        struct Line { qty: str }
        service Prices { fn cents(sku: str) -> u64; }
        service Prices { fn cents(sku: str) -> str; }
        fn price() -> u64 {}
        fn price() -> str {}
        fn f(line: Line) needs { Prices } {
            let a = line.qty
            let b = Prices.cents("tea")
            let c = price()
            let d = Line { qty: 1 }
        }
    """)

    fun testAmbiguousContainerDoesNotFallBackToBuiltInConstructors() = checkHints("""
        struct Vec { qty: u64 }
        struct Vec { qty: str }
        fn f() {
            let a = Vec.new<str>()
            let b = Vec<str>.new()
        }
    """)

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

    fun testCompletionFollowsUnsavedQuantityEditsWithHintsOff() {
        val code = """
            namespace shop
            struct Line { qty: u64 }
            namespace shop.invoice
            fn show(line: Line) {
                let qty = line.qty
                qty.<caret>
            }
            struct Line { qty: str, amount: u64 }
        """.trimIndent()
        myFixture.configureByText("shop.blood", code)
        val editor = myFixture.editor
        val caret = editor.caretModel.offset
        val settings = DeclarativeInlayHintsSettings.getInstance()
        val saved = DeclarativeInlayHintsSettings.HintsState().apply { copyFrom(settings.state) }
        try {
            val provider = InlayHintsProviderExtensionBean.EP.extensionList.single { it.language == "Blood" }
            settings.setProviderEnabled(provider.requiredProviderId(), false)
            myFixture.doHighlighting()
            assertEmpty(editor.inlayModel.getInlineElementsInRange(0, editor.document.textLength))
            assertContainsElements(myFixture.completeBasic().map { it.lookupString }, "trim", "len")
            myFixture.performEditorAction(IdeActions.ACTION_EDITOR_ESCAPE)
            val type = editor.document.text.lastIndexOf("str,")
            editor.caretModel.moveToOffset(type)
            editor.selectionModel.setSelection(type, type + 3)
            myFixture.type("u64")
            editor.caretModel.moveToOffset(caret)
            assertDoesntContain(myFixture.completeBasic().orEmpty().map { it.lookupString }, "trim", "len")
            myFixture.checkResult(code.replace("str,", "u64,"))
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
