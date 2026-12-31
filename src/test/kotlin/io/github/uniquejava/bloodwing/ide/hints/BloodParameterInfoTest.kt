package io.github.uniquejava.bloodwing.ide.hints

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.hint.ParameterInfoControllerBase
import com.intellij.codeInsight.hint.ParameterInfoListener
import com.intellij.lang.parameterInfo.LanguageParameterInfo
import com.intellij.lang.parameterInfo.ParameterInfoHandler
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.testFramework.AutoPopupParameterInfoTestUtil
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.ExtensionTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.utils.parameterInfo.MockCreateParameterInfoContext
import com.intellij.testFramework.utils.parameterInfo.MockParameterInfoUIContext
import com.intellij.testFramework.utils.parameterInfo.MockUpdateParameterInfoContext
import com.intellij.util.ui.UIUtil
import io.github.uniquejava.bloodwing.BloodLanguage
import io.github.uniquejava.bloodwing.ide.completion.withoutServers

class BloodParameterInfoTest : BasePlatformTestCase() {
    override fun setUp() {
        super.setUp()
        withoutServers(testRootDisposable)
    }

    @Suppress("UNCHECKED_CAST")
    private fun info(full: Boolean = false): String? {
        val handler = LanguageParameterInfo.INSTANCE.allForLanguage(BloodLanguage).single()
            as ParameterInfoHandler<PsiElement, Any>
        val create = MockCreateParameterInfoContext(myFixture.editor, myFixture.file)
        val owner = handler.findElementForParameterInfo(create) ?: return null
        val update = object : MockUpdateParameterInfoContext(myFixture.editor, myFixture.file, create.itemsToShow) {
            override fun getParameterListStart() = owner.textOffset
        }
        update.parameterOwner = owner
        val current = handler.findElementForUpdatingParameterInfo(update) ?: return null
        handler.processFoundElementForUpdatingParameterInfo(current, update)
        handler.updateParameterInfo(current, update)
        val ui = MockParameterInfoUIContext(owner)
        ui.currentParameterIndex = update.currentParameter
        val settings = CodeInsightSettings.getInstance()
        val previous = settings.SHOW_FULL_SIGNATURES_IN_PARAMETER_INFO
        try {
            settings.SHOW_FULL_SIGNATURES_IN_PARAMETER_INFO = full
            handler.updateUI(create.itemsToShow.orEmpty().single(), ui)
        } finally {
            settings.SHOW_FULL_SIGNATURES_IN_PARAMETER_INFO = previous
        }
        return if (ui.highlightStart < 0) ui.text else ui.text.replaceRange(
            ui.highlightStart, ui.highlightEnd, "«${ui.text.substring(ui.highlightStart, ui.highlightEnd)}»")
    }

    private fun shop(declarations: String, caller: String) {
        myFixture.addFileToProject("package.blood", """Package { name: "shop" }""")
        myFixture.addFileToProject("src/shop.blood", "namespace shop\n$declarations")
        val file = myFixture.addFileToProject("src/shop_tests.blood", "namespace shop\n$caller")
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
    }

    fun testPatternLocalReceiver() {
        shop("pub struct Line { qty: u64 }\npub fn Line.add(l: Line, n: u64) -> u64 {}",
            "fn f(x: Option<Line>) { if x is .Some(line) { line.add(<caret>1) } }")
        assertEquals("«n: u64»", info())
    }

    fun testGenericMethodFromUnopenedStructureUsesReceiverArgument() {
        shop("""
            pub struct Line { sku: str }
            pub struct Parcel<Contents> { item: Contents }
            pub fn Parcel.replace<Element: std.Storable>(mut p: Parcel<Element>, move next: Element) -> Element {}
        """.trimIndent(), "fn f(p: Parcel<Line>) { p.replace(<caret>) }")
        assertEquals("«move next: Line»", info())
        assertEquals("replace(«move next: Line») -> Line", info(full = true))
    }

    fun testGenericMethodBindsInReceiverOrderAndOnlyReplacesTypeNames() {
        shop("""
            struct Pair<Left, Right> { first: Left, second: Right }
            fn Pair.update<New: Show + Convert<str, u64>, Key>(mut pair: Pair<Key, New>,
                move New: New, key: Key, other: NewEntry, tag: other.New) -> Option<New> needs { Prices } fails { Bad } {}
        """.trimIndent(), "fn f(p: Pair<(str, u64), Map<str, Vec<u64>>>) { p.update(x, <caret>) }")
        assertEquals("update(move New: Map<str, Vec<u64>>, «key: (str, u64)», other: NewEntry, tag: other.New) " +
            "-> Option<Map<str, Vec<u64>>> needs { Prices } fails { Bad }", info(full = true))
    }

    fun testGenericMethodRespectsEscapedNamesAndForwardedEffects() {
        shop("""
            struct Parcel<r#fn> { item: r#fn }
            fn Parcel.transform<E>(p: Parcel<E>, callback: || -> E fails E) -> E fails E {}
        """.trimIndent(), "fn inspect(p: Parcel<str>) { p.transform(<caret>); p.item.trim() }")
        assertEquals("transform(«callback: || -> str fails E») -> str fails E", info(full = true))
        myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.text.indexOf("trim()") + 5)
        assertEquals("trim() -> str", info(full = true))
    }

    fun testGenericMethodMatchesNestedReceiverArgumentsConsistently() {
        shop("""
            struct Parcel<Item> { item: Item }
            fn Parcel.lookup<Value>(p: Parcel<Map<str, Vec<Value>>>, fallback: Value) -> Option<Value> {}
            fn Parcel.same<Value>(p: Parcel<Map<Value, Value>>, fallback: Value) -> Value {}
        """.trimIndent(), "fn inspect(p: Parcel<Map<str, Vec<u64>>>) { p.lookup(<caret>); p.same() }")
        assertEquals("lookup(«fallback: u64») -> Option<u64>", info(full = true))
        myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.text.indexOf("same()") + 5)
        assertNull(info())
    }

    fun testGenericFunctionKeepsBuiltinParameterNamesAndConcreteFieldTypes() {
        shop("""
            struct Product { sku: str }
            struct Envelope { product: Product }
            fn Product.add(p: Product, qty: u64) {}
        """.trimIndent(), "fn f<Product>(v: Vec<Product>, e: Envelope) { v.push(<caret>); e.product.add() }")
        assertEquals("«move x: Product»", info())
        myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.text.indexOf("add()") + 4)
        assertEquals("«qty: u64»", info())
    }

    fun testFullSignatureOfUnopenedAssociatedFunction() {
        shop("""
            pub struct Line { sku: str }
            pub fn Line.new(move sku: str, qty: u64) -> Line fails { TooMany } {}
        """.trimIndent(), """fn f() { Line.new("tea", <caret>2)? }""")
        assertEquals("move sku: str, «qty: u64»", info())
        assertEquals("Line.new(move sku: str, «qty: u64») -> Line fails { TooMany }", info(full = true))
    }

    private fun popup(automatic: Boolean, expected: Boolean = true, action: () -> Unit) {
        val settings = CodeInsightSettings.getInstance()
        val previous = settings.AUTO_POPUP_PARAMETER_INFO
        val delay = settings.PARAMETER_INFO_DELAY
        val editor = myFixture.editor
        UIUtil.markAsShowing(editor.contentComponent, true)
        try {
            settings.AUTO_POPUP_PARAMETER_INFO = automatic
            settings.PARAMETER_INFO_DELAY = 0
            action()
            AutoPopupParameterInfoTestUtil.waitForParameterInfoUpdate(editor)
            AutoPopupParameterInfoTestUtil.waitForAutoPopup(project)
            AutoPopupParameterInfoTestUtil.waitForParameterInfoUpdate(editor)
            PlatformTestUtil.waitWithEventsDispatching("Expected parameter popup visible = $expected",
                { ParameterInfoControllerBase.existsForEditor(editor) == expected }, 5)
        } finally {
            UIUtil.markAsShowing(editor.contentComponent, false)
            settings.AUTO_POPUP_PARAMETER_INFO = previous
            settings.PARAMETER_INFO_DELAY = delay
        }
    }

    fun testTypedParenthesisAndLeavingTheCall() {
        myFixture.configureByText("shop.blood", "fn buy(qty: u64) {}\nfn f() { buy<caret> }")
        popup(true) { myFixture.type('(') }
        myFixture.checkResult("fn buy(qty: u64) {}\nfn f() { buy(<caret>) }")
        popup(true, expected = false) { myFixture.type(')') }
    }

    fun testAcceptingCompletionRequestsParameterInfo() {
        myFixture.configureByText("shop.blood", "fn purchase(qty: u64) {}\nfn f() { purch<caret> }")
        popup(true) { myFixture.completeBasic() }
        myFixture.checkResult("fn purchase(qty: u64) {}\nfn f() { purchase(<caret>) }")
    }

    fun testManualActionWhenAutomaticPopupIsOff() {
        myFixture.configureByText("shop.blood", "fn buy(qty: u64) {}\nfn f() { buy<caret> }")
        popup(false, expected = false) { myFixture.type('(') }
        popup(false) { myFixture.performEditorAction("ParameterInfo") }
        myFixture.checkResult("fn buy(qty: u64) {}\nfn f() { buy(<caret>) }")
    }

    private var shown: Pair<String, Int>? = null

    private fun observePopup() {
        val listener = object : ParameterInfoListener {
            override fun hintUpdated(model: ParameterInfoControllerBase.Model) {
                val signature = model.signatures.single() as ParameterInfoControllerBase.SignatureItem
                shown = signature.text to model.current
            }
            override fun hintHidden(project: Project) { shown = null }
        }
        ExtensionTestUtil.maskExtensions(ParameterInfoListener.EP_NAME, listOf(listener), testRootDisposable)
    }

    private fun expect(text: String, index: Int) {
        PlatformTestUtil.waitWithEventsDispatching({ "Expected $text at $index, saw $shown" },
            { shown == (text to index) }, 5)
    }

    fun testShopAutomaticAndManualPopupsWithOnlyTheTestsOpen() {
        val root = java.io.File("test-project")
        for (path in listOf("package.blood", "src/shop.blood", "src/prices.blood", "src/fixed_prices.blood")) {
            myFixture.addFileToProject(path, root.resolve(path).readText())
        }
        val path = "src/shop_tests.blood"
        val source = root.resolve(path).readText().replace("""let mug = Line.new("mug", 2)?""", "let mug = Line.new<caret>")
        myFixture.configureFromExistingVirtualFile(myFixture.addFileToProject(path, source).virtualFile)
        observePopup()
        popup(true) { myFixture.type('(') }
        expect("move sku: str, qty: u64", 0)
        popup(true) { myFixture.type("\"mug\",") }
        expect("move sku: str, qty: u64", 1)
        popup(false, expected = false) { myFixture.type(" 2)?") }
        val editor = myFixture.editor
        editor.caretModel.moveToOffset(editor.document.text.indexOf("Prices.cents(l.sku)") + "Prices.cents(".length)
        popup(false) { myFixture.performEditorAction("ParameterInfo") }
        expect("sku: str", 0)
        assertEquals(source.replace("<caret>", """("mug", 2)?"""), editor.document.text)
    }

    fun testOnePopupFollowsTheCaretIntoAndOutOfNestedCalls() {
        myFixture.configureByText("shop.blood", """
            fn buy(sku: str, qty: u64) {}
            fn count(cart: Vec<Line>) -> u64 {}
            fn f() { buy(<caret>"tea", count(lines)) }
        """.trimIndent())
        observePopup()
        popup(false) { myFixture.performEditorAction("ParameterInfo") }
        expect("sku: str, qty: u64", 0)
        fun moveTo(text: String) {
            popup(false) { myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.text.lastIndexOf(text)) }
        }
        moveTo("lines")
        expect("cart: Vec<Line>", 0)
        moveTo(") }")
        expect("sku: str, qty: u64", 1)
        moveTo("\"tea\"")
        expect("sku: str, qty: u64", 0)
    }

    fun testOnlySeparatorsAtThisCallDepthAdvanceTheHighlight() {
        val expressions = listOf(
            """"tea, \n, mug"""", "Line { sku: \"tea\", qty: 2 }", "get(1, 2)", "[1, 2]",
            "Map<str, Vec<u64>>.new()", "Map.new<str, Vec<u64>>()", "1 // , ignored\n",
            "Map<(u64, u64), u64>.new()", "gw<str, u64>", "gw<fn(u64) -> u64, str>",
        )
        for (first in expressions) {
            val code = "fn buy(item: Line, qty: u64) {}\nfn f() { buy($first, <caret>2) }"
            myFixture.configureByText("shop.blood", code)
            assertEquals(first, "item: Line, «qty: u64»", info())
        }
    }

    fun testInstanceKeepsEachParameterWholeAndOmitsReceiver() {
        shop("""
            pub struct Line { sku: str }
            pub fn Line.add(l: Line, mut counts: Map<str, u64>, qty: u64) needs { Prices } fails { TooMany } {}
        """.trimIndent(), "fn f(lines: Vec<Line>) { lines[0].add(<caret>) }")
        assertEquals("add(«mut counts: Map<str, u64>», qty: u64) needs { Prices } fails { TooMany }", info(full = true))
    }

    fun testNoHintOutsideCallsOrForUncertainTargets() {
        for (code in listOf(
            "fn buy(<caret>sku: str) {}",
            "fn Line.buy(<caret>sku: str) {}",
            "fn buy(s: str) {}\nfn f() { buy\n(<caret>) }",
            "fn buy(s: str) {}\nfn f() { buy(1; <caret> }",
            "fn buy(s: str) {}\nfn f() { // buy(<caret>\n }",
            "fn buy(s: str) {}\nfn f() { \"buy(<caret>\" }",
            "fn buy(s: str) {}\nfn f() { buy(1)<caret> }",
            "fn buy(s: str) {}\nfn f() { (buy)(<caret>) }",
            "fn buy(s: str) {}\nfn f(buy: str) { buy(<caret>) }",
            "fn buy(s: str) {}\nfn f() { missing.buy(<caret>) }",
            "fn buy(s: str) {}\nfn buy(q: u64) {}\nfn f() { buy(<caret>) }",
            "fn buy(s: str) {}\nfn f() { buy(missing(<caret>)) }",
        )) {
            myFixture.configureByText("shop.blood", code)
            assertNull(code, info())
            myFixture.checkResult(code)
        }
    }

    fun testServiceUsesDeclarationAndRespectsPackageVisibility() {
        myFixture.addFileToProject("src/fixed.blood",
            "namespace shop\npub layer Prices.Fixed: Prices { fn cents(item: str) -> u64 { 450 } }")
        shop("""
            pub service Prices { fn cents(sku: str) -> u64; }
            priv fn Prices.secret(qty: u64) {}
            priv fn count(lines: Vec<Line>) -> u64 {}
            namespace other
            pub fn hidden(x: str) {}
        """.trimIndent(), """
            fn f() needs { Prices } {
                Prices.cents(<caret>); cents(); Prices.secret(); hidden(); count()
            }
        """.trimIndent())
        assertEquals("Prices.cents(«sku: str») -> u64", info(full = true))
        for (call in listOf("cents()", "secret()", "hidden()", "count()")) {
            myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.text.lastIndexOf(call) + call.length - 1)
            if (call == "count()") assertEquals("«lines: Vec<Line>»", info()) else assertNull(call, info())
        }
    }

    fun testIndexingKeepsLocalAndSpecializedBuiltinSignatures() {
        shop("fn sibling(x: str) {}", """
            fn local(x: u64) {}
            fn f(lines: Vec<Line>, tables: Vec<Map<str, u64>>) {
                lines.push(<caret>); tables.push(); local(); sibling()
            }
        """.trimIndent())
        fun moveInside(call: String) {
            myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.text.indexOf(call) + call.length - 1)
        }
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            assertEquals("«move x: Line»", info())
            moveInside("tables.push()")
            assertEquals("«move x: Map<str, u64>»", info())
            moveInside("local()")
            assertEquals("«x: u64»", info())
            moveInside("sibling()")
            assertNull(info())
        }
        assertEquals("«x: str»", info())
    }

    fun testDeclaredTypesAndMultilineEffectsInFullSignature() {
        shop("""
            fn copy_bytes(mut data: [u8], pair: (str, u64)) -> [u8] needs {
                Prices
                std.sys.Stdio
            } fails { TooMany, std.sys.IoError } {}
        """.trimIndent(), "fn f() { copy_bytes(<caret>) }")
        assertEquals("copy_bytes(«mut data: [u8]», pair: (str, u64)) -> [u8] needs { Prices, std.sys.Stdio } " +
            "fails { TooMany, std.sys.IoError }", info(full = true))
    }

    fun testNewlineSeparatorAndLabeledTrailingArgument() {
        val code = """
            fn buy(id: str, options: Line) {}
            fn f() { buy(
                "tea"
                <caret>qty: 2, sku: "tea"
            ) }
        """.trimIndent()
        myFixture.configureByText("shop.blood", code)
        assertEquals("id: str, «options: Line»", info())
        myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.text.indexOf("sku:"))
        assertEquals("id: str, «options: Line»", info())
    }

    fun testViewTypesAndReturnOriginDoNotHideTheEffects() {
        shop("""
            pub struct Line { sku: str }
            pub fn read(line: view Line) -> view str from { line } needs { Prices } { line.sku }
        """.trimIndent(), "fn f() { read(<caret>) }")
        assertEquals("read(«line: view Line») -> view str needs { Prices }", info(full = true))
    }

    fun testKnownOptionAndResultTypesInBuiltinSignatures() {
        myFixture.configureByText("shop.blood", """
            fn f(line: Option<Line>, result: Result<Line, TooMany>) {
                line.unwrap_or(<caret>); result.err()
            }
        """.trimIndent())
        assertEquals("unwrap_or(«move fallback: Line») -> Line", info(full = true))
        myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.text.indexOf("err()") + 4)
        assertEquals("err() -> Option<TooMany>", info(full = true))
    }

    fun testCallableParameterAndReturnTypes() {
        myFixture.configureByText("shop.blood", """
            fn with_cb(cb: fn(u64) -> u64, f: (u64, u64) -> str, item: dyn Show) -> fn(u64) -> u64 { cb }
            fn f() { with_cb(<caret>) }
        """.trimIndent())
        assertEquals("with_cb(«cb: fn(u64) -> u64», f: (u64, u64) -> str, item: dyn Show) -> fn(u64) -> u64",
            info(full = true))
    }

    fun testIncompleteMapTypeDoesNotStartAnotherArgument() {
        myFixture.configureByText("shop.blood", "fn buy(item: Line, qty: u64) {}\nfn f() { buy(Map<str, <caret>) }")
        assertEquals("«item: Line», qty: u64", info())
    }

    fun testBothSpellingsOfExplicitConstructorTypes() {
        for (name in listOf("Vec<Line>.with_capacity", "Vec.with_capacity<Line>")) {
            myFixture.configureByText("shop.blood", "fn f() { $name(<caret>) }")
            assertEquals(name, "Vec.with_capacity(«cap: u64») -> Vec<Line>", info(full = true))
        }
    }

    fun testForwardedFailureOnCallbackAndFunction() {
        shop("priv fn run(cb: |u64| -> u64 fails E, n: u64) -> u64 fails E { cb(n)? }",
            "fn f() { run(work, <caret>) }")
        assertEquals("run(cb: |u64| -> u64 fails E, «n: u64») -> u64 fails E", info(full = true))
    }

    fun testBuiltinWithoutReturnTypeKeepsItsFailureRow() {
        myFixture.configureByText("shop.blood", "fn f() { std.sys.Fs.write(path, <caret>) }")
        assertEquals("write(path: str, «bytes: Vec<u8>») fails { std.sys.IoError }", info(full = true))
    }

    fun testUnfinishedCallAndEditingSeparators() {
        val code = "fn buy(move sku: str, qty: u64) {}\nfn f() { buy(\"tea\"<caret>"
        myFixture.configureByText("shop.blood", code)
        assertEquals("«move sku: str», qty: u64", info())
        myFixture.type(',')
        assertEquals("move sku: str, «qty: u64»", info())
        myFixture.type('\b')
        assertEquals("«move sku: str», qty: u64", info())
        myFixture.checkResult(code)
    }
}
