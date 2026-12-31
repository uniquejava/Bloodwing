package io.github.uniquejava.bloodwing.ide.completion

import com.intellij.codeInsight.hints.declarative.DeclarativeInlayHintsSettings
import com.intellij.codeInsight.hints.declarative.InlayHintsProviderExtensionBean
import com.intellij.codeInsight.hints.declarative.impl.util.DeclarativeHintsDumpUtil
import com.intellij.codeInsight.hints.declarative.impl.views.TextInlayPresentationEntry
import com.intellij.codeInsight.lookup.Lookup
import com.intellij.codeInsight.lookup.LookupElementPresentation
import com.intellij.codeInsight.template.impl.TemplateManagerImpl
import com.intellij.openapi.Disposable
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.ExtensionTestUtil
import com.intellij.testFramework.fixtures.CompletionAutoPopupTestCase
import com.intellij.testFramework.utils.inlays.declarative.DeclarativeInlayHintsProviderTestCase
import io.github.uniquejava.bloodwing.ide.hints.BloodTypeHintsProvider

internal fun withoutServers(disposable: Disposable) {
    val servers = ExtensionPointName<Any>("com.intellij.platform.lsp.serverSupportProvider")
    if (servers.extensionsIfPointIsRegistered.isNotEmpty()) {
        ExtensionTestUtil.maskExtensions(servers, emptyList(), disposable)
    }
}

class BloodPackageCompletionTest : DeclarativeInlayHintsProviderTestCase() {
    override fun setUp() {
        super.setUp()
        withoutServers(testRootDisposable)
    }

    private fun open(code: String, path: String = "src/shop_tests.blood") {
        val caller = myFixture.addFileToProject(path, "namespace shop\n$code")
        myFixture.configureFromExistingVirtualFile(caller.virtualFile)
    }

    private fun names(): List<String> {
        val items = myFixture.completeBasic().orEmpty().map { it.lookupString }
        myFixture.lookup?.hideLookup(true)
        return items
    }

    fun testTypeFromUnopenedSource() {
        myFixture.addFileToProject("package.blood", """Package { name: "shop" }""")
        myFixture.addFileToProject("src/shop.blood", "namespace shop\npub struct Line { pub sku: str }")
        open("fn f(line: <caret>) {}")
        assertContainsElements(names(), "Line", "u64")
    }

    fun testOnlySourcesOfThisPackageAndNamespace() {
        myFixture.addFileToProject("workspace.blood", "Workspace { members: [\"apps/*\"] }")
        myFixture.addFileToProject("apps/shop/package.blood",
            "Package { // src: \"other\"\n name: \"shop\", src: \"./lib/code/\" }")
        myFixture.addFileToProject("apps/other/package.blood", "Package { name: \"other\" }")
        myFixture.addFileToProject("apps/shop/lib/code/child/package.blood", "Package { name: \"child\" }")
        val root = "apps/shop/lib/code"
        for (folder in listOf("apps/other", "$root/child", "apps/shop/lib", "apps/shop/lib/code2", "$root/.hidden")) {
            myFixture.addFileToProject("$folder/other.blood", "namespace shop\npub struct Line { wrong: str }")
        }
        myFixture.addFileToProject("$root/data/shop.blood",
            "namespace shop.invoice\npub struct Line { amount: str }\nnamespace shop\npub struct Line { sku: str }")
        open("fn f(line: Line) { line.<caret> }", "$root/shop_tests.blood")
        assertEquals(listOf("sku"), names())
        open("fn f(line: Line) { line.<caret> }", "apps/shop/excluded.blood")
        assertEmpty(names())
    }

    private fun shop(declarations: String): PsiFile {
        myFixture.addFileToProject("package.blood", "Package { name: \"shop\" }")
        return myFixture.addFileToProject("data.blood", "namespace shop\n$declarations")
    }

    fun testPrivateNamesDependOnHowTheyAreUsed() {
        shop("""
            priv struct Ticket { priv sku: str, priv qty: u64 }
            priv fn item_count(t: Ticket) -> u64 { t.qty }
            priv fn Ticket.new() -> Ticket {}
            priv fn Ticket.total(t: Ticket) -> u64 { item_count(t) }
        """.trimIndent())
        open("fn f(t: Ticket) { t.<caret> }")
        assertEquals(setOf("sku", "qty"), names().toSet())
        open("fn f() { Ticket.<caret> }", "static.blood")
        assertEmpty(names())
        open("fn f() { Ticket { <caret> } }", "init.blood")
        assertEquals(setOf("sku", "qty", "Fill required fields"), names().toSet())
        open("fn f() { shop.<caret> }", "qualified.blood")
        assertDoesntContain(names(), "item_count")
        open("fn f() { <caret> }", "bare.blood")
        assertContainsElements(names(), "Ticket", "item_count")
        open("fn f(item_count: str) { item_count.<caret> }", "shadow.blood")
        assertContainsElements(names(), "trim", "len")
    }

    private val lines = """
        pub struct Line { pub sku: str, pub qty: u64 = 1, pub status: Status = Status.Open }
        pub fn Line.new(move sku: str, qty: u64) -> Line fails { TooMany } {}
        pub fn Line.total(l: Line) -> u64 needs { Prices } {}
        pub fn describe(l: Line) -> str {}
    """.trimIndent()

    private fun choose(name: String, tail: String? = null, type: String? = null) {
        val item = myFixture.completeBasic().single { it.lookupString == name }
        val display = LookupElementPresentation()
        item.renderElement(display)
        if (tail != null) assertEquals(tail, display.tailText)
        if (type != null) assertEquals(type, display.typeText)
        myFixture.lookup.currentItem = item
        myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)
    }

    fun testCustomEnumPayloadFromUnopenedSourceAndUnsavedEdit() {
        val model = shop("enum Status { Open, Paid { at: u64, by: str } }\nnamespace shop.invoice\nenum Status { Other }")
        myFixture.addFileToProject("child/package.blood", """Package { name: "child" }""")
        myFixture.addFileToProject("child/wrong.blood", "namespace shop\nenum Status { Wrong }")
        open("fn f() -> Status { return .<caret> { at: 7, by: \"cash\" } }")
        assertEquals(setOf("Open", "Paid"), names().toSet())
        choose("Paid", " { at: u64, by: str }", "Status")
        myFixture.checkResult("namespace shop\nfn f() -> Status { return .Paid { <caret>at: 7, by: \"cash\" } }")
        replace(model, "namespace shop\nenum Status { Open, Closed }")
        myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.text.indexOf(".Paid") + 1)
        assertEquals(setOf("Open", "Closed"), names().toSet())
    }

    fun testCustomEnumPositionalPayloadUsesParentheses() {
        shop("enum Event { @tag(id: 2) Pair(Map<str, u64>, str), Skip, Note { tag: str, n: u64 } }")
        open("fn f() -> Event { .<caret> }")
        assertEquals(setOf("Skip", "Pair", "Note"), names().toSet())
        choose("Pair", "(Map<str, u64>, str)", "Event")
        myFixture.checkResult("namespace shop\nfn f() -> Event { .Pair(<caret>) }")
        open("fn g() -> Event { .<caret> }", "src/note.blood")
        choose("Note", " { tag: str, n: u64 }", "Event")
        myFixture.checkResult("namespace shop\nfn g() -> Event { .Note { <caret> } }")
    }

    fun testCustomEnumPreservesContextualNamesAndCompletePayloadTypes() {
        shop("""
            enum Event {
                pub(u64)
                pub Stop
                Pair(u64
                    str)
                Run { name: str, run: fn(u64) -> u64 }
            }
        """.trimIndent())
        open("fn f() -> Event { .<caret> }")
        val signatures = myFixture.completeBasic().associate { item ->
            val display = LookupElementPresentation()
            item.renderElement(display)
            item.lookupString to display.tailText
        }
        assertEquals(mapOf("pub" to "(u64)", "Stop" to null, "Pair" to "(u64, str)",
            "Run" to " { name: str, run: fn(u64) -> u64 }"), signatures)
    }

    fun testCustomEnumDuringIndexingAndConflictingEdits() {
        val sibling = shop("enum Status { Open, Paid { at: u64 } }")
        open("enum Local { A, B }\nfn f(s: Status) { let n: Local = .A\n match s { .<caret> } }")
        assertEquals(setOf("Open", "Paid"), names().toSet())
        val editor = myFixture.editor
        val arm = editor.caretModel.offset
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            assertEmpty(names())
            editor.caretModel.moveToOffset(editor.document.text.indexOf(".A") + 1)
            assertEquals(setOf("A", "B"), names().toSet())
            editor.caretModel.moveToOffset(arm)
        }
        assertEquals(setOf("Open", "Paid"), names().toSet())
        replace(sibling, "namespace shop\nenum Status { A, B }\nenum Status { C, D }")
        assertEmpty(names())
    }

    fun testGenericMethodCompletionAndChainsUseTheExplicitReceiver() {
        shop(lines + "\n" + """
            pub struct Parcel<Contents> { item: Contents }
            pub fn Parcel.replace<U: std.Storable>(mut p: Parcel<U>, move next: U) -> U {}
            priv fn Parcel.hidden<U>(p: Parcel<U>) -> U {}
        """.trimIndent())
        val header = "fn f(p: Parcel<Line>, q: Parcel<str>, line: Line) { "
        open(header + "p.<caret>(line) }")
        assertEquals(setOf("item", "replace"), names().toSet())
        choose("replace", "(move next: Line)", "Line")
        myFixture.checkResult("namespace shop\n" + header + "p.replace(<caret>line) }")
        open(header + "p.replace(line).<caret> }", "chain.blood")
        assertEquals(setOf("sku", "qty", "status", "total"), names().toSet())
        open(header + "q.<caret> }", "string.blood")
        choose("replace", "(move next: str)", "str")
        open(header + "p.replace().<caret> }", "missing.blood")
        assertEmpty(names())
    }

    fun testGenericFieldsFollowUnsavedEditsUndoAndIndexAvailability() {
        val manifest = myFixture.addFileToProject("package.blood", """Package { name: "shop" }""")
        val original = "namespace shop\nstruct Pair<First, Second> { item: First }"
        val model = myFixture.addFileToProject("src/pair.blood", original)
        val caller = """
            struct Line { sku: str, qty: u64 }
            struct Local<Value> { value: Value }
            fn f(pair: Pair<Line, str>, local: Local<str>) {
                let item = pair.item
                item.sku
                local.value.trim()
            }
        """.trimIndent()
        open(caller)
        fun after(fragment: String): List<String> {
            val editor = myFixture.editor
            editor.caretModel.moveToOffset(editor.document.text.indexOf(fragment) + fragment.length)
            return names()
        }
        fun verifyLine() {
            checkHints(caller.replace("let item", "let item«Line»"))
            assertEquals(setOf("sku", "qty"), after("item.").toSet())
        }
        verifyLine()
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            assertEmpty(after("item."))
            assertContainsElements(after("local.value."), "trim", "len")
        }
        verifyLine()
        val editor = FileEditorManager.getInstance(project).openFile(model.virtualFile, false).first()
        replace(model, original.replace("item: First", "item: Second"))
        checkHints(caller.replace("let item", "let item«str»"))
        assertContainsElements(after("item."), "trim", "len")
        UndoManager.getInstance(project).undo(editor)
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        verifyLine()
        replace(manifest, """Package { name: "shop", unloaded: ["src/pair.blood"] }""")
        assertEmpty(after("item."))
        checkHints(caller)
    }

    fun testExplicitSignaturesAndCallInsertion() {
        shop(lines)
        open("fn f() { Line.<caret>(\"tea\", 2)? }")
        choose("new", "(move sku: str, qty: u64)", "Line")
        myFixture.checkResult("namespace shop\nfn f() { Line.new(<caret>\"tea\", 2)? }")
        open("fn f(line: Line) { <caret> }", "describe.blood")
        choose("describe", "(l: Line)", "str")
        myFixture.checkResult("namespace shop\nfn f(line: Line) { describe(<caret>) }")
        open("fn f(lines: Vec<Line>) { lines[0].<caret>() }", "total.blood")
        choose("total", "()", "u64")
        myFixture.checkResult("namespace shop\nfn f(lines: Vec<Line>) { lines[0].total()<caret> }")
    }

    private fun checkHints(expected: String) {
        myFixture.doHighlighting()
        val source = myFixture.editor.document.text
        val rendered = DeclarativeHintsDumpUtil.dumpHints(source, myFixture.editor) { hint ->
            hint.getEntries().joinToString("") { (it as TextInlayPresentationEntry).text }
        }
        assertEquals("namespace shop\n" + expected.replace("«", "/*<# : ").replace("»", " #>*/"), rendered)
    }

    fun testOnlyCompletePropagatedCallsSupplyTypes() {
        shop(lines)
        val marked = """
            fn f() fails { TooMany } {
                let line«Line» = Line.new("tea", 2)?
                let cost«u64» = line.total()
                let sku«str» = Line.new("tea", 2)?.sku
                let label«str» = describe(line)
                let unhandled = Line.new("tea", 2)
                let unknown = missing(line)
                let incomplete = Line.new("tea",
            }
        """.trimIndent()
        open(marked.replace(Regex("«[^»]+»"), ""))
        checkHints(marked)
        open("fn f() { Line.new(\"tea\", 2)?.<caret> }", "chain.blood")
        assertEquals(setOf("sku", "qty", "status", "total"), names().toSet())
        open("fn f() { Line.new(\"tea\", 2).<caret> }", "unhandled.blood")
        assertEmpty(names())
        open("fn f(line: Line) { describe(line).<caret> }", "string.blood")
        assertContainsElements(names(), "trim", "len")
    }

    fun testEmptyArgumentSlotsDoNotImplyAResult() {
        shop(lines)
        val code = """
            fn f() {
                let empty = describe()
                let partial = Line.new("tea", )?
                let missing = Line.new(, 2)?
            }
        """.trimIndent()
        open(code)
        checkHints(code)
        open("fn f() { Line.new()?.<caret> }", "chain.blood")
        assertEmpty(names())
    }

    private fun replace(file: PsiFile, text: String) {
        val document = FileDocumentManager.getInstance().getDocument(file.virtualFile)!!
        WriteCommandAction.runWriteCommandAction(project) { document.setText(text) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        assertTrue(FileDocumentManager.getInstance().isDocumentUnsaved(document))
    }

    fun testPatternLocalSiblingPayloadRefreshAndFallback() {
        val data = shop("pub enum Status { Open, Paid { at: u64 } }")
        val code = "fn f(s: Status) { match s { .Paid(at) => { let time = at\n <caret> }\n.Open => {} } }"
        open(code)
        fun verify(type: String) {
            val source = code.replace("<caret>", "")
            if (type.isNotEmpty()) checkHints(source.replace("let time", "let time«$type»"))
            val item = myFixture.completeBasic().single { it.lookupString == "at" }
            val display = LookupElementPresentation()
            item.renderElement(display)
            assertEquals(type, display.typeText.orEmpty())
            myFixture.lookup.hideLookup(true)
        }
        verify("u64")
        DumbModeTestUtils.runInDumbModeSynchronously(project) { verify("") }
        verify("u64")
        val editor = FileEditorManager.getInstance(project).openFile(data.virtualFile, false).first()
        replace(data, data.text.replace("u64", "str"))
        verify("str")
        UndoManager.getInstance(project).undo(editor)
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        verify("u64")
    }

    fun testPatternLocalReceiver() {
        shop(lines)
        val code = "fn f(x: Option<Line>) { if x is .Some(line) { let count = line.qty\n line.<caret> } }"
        open(code)
        checkHints(code.replace("<caret>", "").replace("let count", "let count«u64»"))
        assertEquals(setOf("sku", "qty", "status", "total"), names().toSet())
    }

    fun testUnsavedFieldsAndUndoRefreshAnUnchangedCaller() {
        shop("pub fn describe(l: Line) -> str {}")
        val original = "namespace shop\npub struct Line { pub sku: str, pub qty: u64 }"
        val data = myFixture.addFileToProject("model.blood", original)
        val editor = FileEditorManager.getInstance(project).openFile(data.virtualFile, false).first()
        val caller = "fn f(l: Line) { let n = l.qty\n l.<caret> }"
        open(caller)
        fun verify(type: String, field: String) {
            checkHints(caller.replace("<caret>", "").replace("let n", "let n«$type»"))
            assertEquals(listOf(field, "qty").sorted(), names().sorted())
        }
        verify("u64", "sku")
        replace(data, original.replace("sku", "code").replace("u64", "str"))
        verify("str", "code")
        UndoManager.getInstance(project).undo(editor)
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        verify("u64", "sku")
    }

    fun testUnsavedFunctionAndServiceSignaturesDriveHintsAndCompletion() {
        shop(lines)
        val original = "namespace shop\npub fn label() -> str {}\n" +
            "pub service Prices default Prices.Fixed { fn cents(sku: str) -> u64; }"
        val api = myFixture.addFileToProject("api.blood", original)
        val layer = myFixture.addFileToProject("layer.blood", "namespace shop\n" +
            "pub layer Prices.Fixed: Prices { fn cents(item: str) -> u64 { item.len() } }")
        val code = "fn show() needs { Prices } {\n let name = label()\n let price = Prices.cents(\"tea\")\n Prices.<caret>\n}"
        open(code)
        val source = code.replace("<caret>", "")
        checkHints(source.replace("let name", "let name«str»").replace("let price", "let price«u64»"))
        assertEquals(listOf("cents"), names())
        FileEditorManager.getInstance(project).openFile(layer.virtualFile, false)
        replace(api, original.replace("str {}", "bool {}").replace("cents", "quote"))
        checkHints(source.replace("let name", "let name«bool»"))
        assertEquals(listOf("quote"), names())
        replace(api, original.replace("Prices", "Rates"))
        assertEmpty(names())
        checkHints(source.replace("let name", "let name«str»"))
        open("fn show() needs { std.sys.Stdio, <caret> } {}", "caller.blood")
        val needs = names()
        assertContainsElements(needs, "Rates", "std.sys.Fs")
        assertDoesntContain(needs, "Prices", "Fixed", "Line", "describe", "label")
    }

    fun testSourceRangeMoveRenameAndDeleteInvalidateTheCaller() {
        val manifest = myFixture.addFileToProject("package.blood", "Package { name: \"shop\" }")
        val model = myFixture.addFileToProject("lib/model.blood", "namespace shop\npub struct Line { qty: u64 }")
        val file = model.virtualFile
        val code = "fn read(l: Line) {\n let n = l.qty\n l.<caret>\n}"
        open(code)
        fun verify(visible: Boolean) {
            val source = code.replace("<caret>", "")
            checkHints(if (visible) source.replace("let n", "let n«u64»") else source)
            assertEquals(if (visible) listOf("qty") else emptyList<String>(), names())
        }
        verify(true)
        replace(manifest, "Package { name: \"shop\", src: \"src\" }")
        verify(false)
        val src = myFixture.file.virtualFile.parent
        val outside = file.parent
        WriteCommandAction.runWriteCommandAction(project) { file.move(this, src) }
        verify(true)
        WriteCommandAction.runWriteCommandAction(project) { file.rename(this, "renamed.blood") }
        verify(true)
        WriteCommandAction.runWriteCommandAction(project) { file.move(this, outside) }
        verify(false)
        WriteCommandAction.runWriteCommandAction(project) { file.move(this, src) }
        verify(true)
        WriteCommandAction.runWriteCommandAction(project) { file.delete(this) }
        verify(false)
    }

    fun testIndexingKeepsLocalCompletionAndRecovers() {
        shop(lines)
        val code = """
            priv struct Local { sku: str }
            priv fn make() -> Local {}
            priv service Rates { fn quote() -> str; }
            fn use(l: Line, names: Vec<str>) needs { Rates } {
                let local = make()
                let cross = l.qty
                l.qty
                local.sku
                Rates.quote()
                std.sys.Fs
                names.
                sout
            }
        """.trimIndent()
        open(code)
        fun after(text: String) {
            myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.text.indexOf("\n    $text") + 5 + text.length)
        }
        after("l.")
        assertContainsElements(names(), "qty")
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            assertEmpty(names())
            after("local.")
            assertEquals(listOf("sku"), names())
            after("Rates.")
            assertEquals(listOf("quote"), names())
            after("std.sys.")
            assertContainsElements(names(), "Stdio", "Fs")
            after("names.")
            choose("push", "(move x: str)")
            after("sout")
            assertContainsElements(names(), "sout")
        }
        after("l.")
        assertContainsElements(names(), "sku", "qty", "total")
    }

    fun testOnlyTheServiceDeclaresOperationsAndEffects() {
        shop(lines)
        myFixture.addFileToProject("prices.blood", "namespace shop\n" +
            "pub service Prices default Prices.Fixed { fn cents(sku: str) -> u64; }")
        myFixture.addFileToProject("fixed.blood", "namespace shop\n" +
            "pub layer Prices.Fixed: Prices { fn cents(item: str) -> u64 { 450 } }")
        myFixture.addFileToProject("other.blood", "namespace shop\n" +
            "pub layer Prices.Other: Prices { fn cents(key: str) -> u64 { 100 } }")
        open("fn f() needs { <caret> } {}")
        val effects = names()
        assertEquals(1, effects.count { it == "Prices" })
        assertContainsElements(effects, "std.sys.Stdio")
        assertDoesntContain(effects, "Fixed", "Other", "Line", "describe")
        open("fn f() needs { Prices } fails { <caret> } {}", "errors.blood")
        val errors = names()
        assertContainsElements(errors, "std.sys.IoError")
        assertDoesntContain(errors, "Prices", "Fixed", "cents")
        open("fn f() needs { Prices } { <caret> }", "free.blood")
        assertDoesntContain(names(), "cents")
        myFixture.addFileToProject("free_function.blood", "namespace shop\npriv fn cents(n: u64) -> str {}")
        choose("cents", "(n: u64)", "str")
        myFixture.checkResult("namespace shop\nfn f() needs { Prices } { cents(<caret>) }")
        open("fn f() needs { Prices } { Prices.<caret> }", "call.blood")
        choose("cents", "(sku: str)", "u64")
        myFixture.checkResult("namespace shop\nfn f() needs { Prices } { Prices.cents(<caret>) }")
    }

    fun testFillAndOverrideOnlyRemainingFieldsInDeclarationOrder() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
        shop(lines + "\npriv struct Shipment { priv sku: str, units: u64, packed: bool = false, name: str }")
        val line = "fn f() { let line = Line { <caret> } }"
        open(line)
        choose("Fill required fields")
        myFixture.checkResult("namespace shop\n" + line.replace("<caret>", "sku: <caret>"))
        myFixture.type("\"tea\"\t")
        myFixture.checkResult("namespace shop\n" + line.replace("<caret>", "sku: \"tea\"<caret>"))
        checkHints("fn f() { let line«Line» = Line { sku: \"tea\" } }")
        val shipment = "fn f(sku: str) { Shipment { sku, <caret>, packed: true } }"
        open(shipment, "shipment.blood")
        assertEquals(setOf("units", "name", "Fill required fields"), names().toSet())
        choose("Fill required fields")
        myFixture.type("2\t")
        myFixture.checkResult("namespace shop\n" + shipment.replace("<caret>", "units: 2, name: <caret>"))
        myFixture.type("\"Tea\"\t")
        myFixture.checkResult("namespace shop\n" + shipment.replace("<caret>", "units: 2, name: \"Tea\"<caret>"))
        open("fn f(sku: str) { Line { sku, <caret> } }", "remaining.blood")
        assertEquals(setOf("qty", "status"), names().toSet())
        open("fn f(sku: str) { Line { sku, <caret>: 2 } }", "override.blood")
        choose("qty", type = "u64")
        myFixture.checkResult("namespace shop\nfn f(sku: str) { Line { sku, qty: <caret>2 } }")
    }

    fun testAmbiguityAndLooseFilesKeepOnlyReliableHints() {
        myFixture.addFileToProject("model.blood", "namespace shop\npub struct Line { item: str }")
        val code = "priv struct Line { qty: u64 }\nfn f(line: Line) { let n = line.qty\n line.<caret> }"
        open(code)
        val source = code.replace("<caret>", "")
        checkHints(source.replace("let n", "let n«u64»"))
        assertEquals(listOf("qty"), names())
        val manifest = myFixture.addFileToProject("package.blood", "Package { name: \"shop\" }")
        checkHints(source)
        assertEmpty(names())
        replace(manifest, "Package { name: \"shop\", src: ")
        checkHints(source.replace("let n", "let n«u64»"))
        assertEquals(listOf("qty"), names())
    }

    fun testCrossFileCallsWorkWithTypeHintsOff() {
        shop(lines)
        val code = "fn f() { let line = Line.new(\"tea\", 2)?\n line.<caret> }"
        val settings = DeclarativeInlayHintsSettings.getInstance()
        val saved = DeclarativeInlayHintsSettings.HintsState().apply { copyFrom(settings.state) }
        try {
            val provider = InlayHintsProviderExtensionBean.EP.extensionList.single { it.language == "Blood" }
            settings.setProviderEnabled(provider.requiredProviderId(), false)
            open(code)
            checkHints(code.replace("<caret>", ""))
            assertEquals(setOf("sku", "qty", "status", "total"), names().toSet())
            myFixture.checkResult("namespace shop\n$code")
            open("fn g(x: Option<Line>) { if x is .Some(line) { line.<caret> } }", "pattern.blood")
            assertEquals(setOf("sku", "qty", "status", "total"), names().toSet())
        } finally {
            settings.loadState(saved)
        }
    }

    fun testShopWalkthroughWithOnlyTheTestsOpen() {
        val root = java.io.File("test-project")
        for (path in listOf("package.blood", "src/shop.blood", "src/prices.blood", "src/fixed_prices.blood")) {
            myFixture.addFileToProject(path, root.resolve(path).readText())
        }
        val path = "src/shop_tests.blood"
        val text = root.resolve(path).readText()
        myFixture.configureFromExistingVirtualFile(myFixture.addFileToProject(path, text).virtualFile)
        fun after(fragment: String): List<String> {
            val offset = text.indexOf(fragment)
            assertTrue(fragment, offset >= 0)
            myFixture.editor.caretModel.moveToOffset(offset + fragment.length)
            return names()
        }
        assertEquals(setOf("sku", "qty", "status", "total"), after("assert cart[0].").toSet())
        assertEquals(setOf("sku", "qty", "status", "total"), after("assert p.item.").toSet())
        assertContainsElements(after("assert q.item."), "trim", "len")
        assertEquals(setOf("item", "replace"), after("let old = p.").toSet())
        assertEquals(setOf("Open", "Paid"), after("status: .").toSet())
        assertEquals(listOf("Paid"), after(".Open => \"open\"\n        ."))
        assertEquals(listOf("cents"), after("let price = Prices."))
        assertContainsElements(after("assert label."), "trim", "len")
        val expected = text.substringAfter("namespace shop\n")
            .replace("let l =", "let l«Line» =")
            .replace("let sku =", "let sku«str» =")
            .replace("let order =", "let order«Shipment» =")
            .replace("let spare =", "let spare«Shipment» =")
            .replace("let price =", "let price«u64» =")
            .replace("let tea =", "let tea«Line» =")
            .replace("let mug =", "let mug«Line» =")
            .replace("let first =", "let first«Line» =")
            .replace("let label =", "let label«str» =")
            .replace("let old =", "let old«Line» =")
            .replace("let item =", "let item«Line» =")
        checkHints(expected)
    }

    fun testTypeArgumentCommasAndMultilineCallArguments() {
        shop(lines + "\npub fn ticket(values: Map<str, u64>) -> Line {}")
        val marked = """
            fn f() fails { TooMany } {
                let tea«Line» = ticket(Map<str, u64>.new())
                let mug«Line» = Line.new(
                    "mug"
                    2
                )?
                let sku«str» = ticket(Map.new<str, u64>()).sku
                ticket(Map<str, u64>.new()).<caret>
            }
        """.trimIndent()
        open(marked.replace(Regex("«[^»]+»"), ""))
        checkHints(marked.replace("<caret>", ""))
        assertEquals(setOf("sku", "qty", "status", "total"), names().toSet())
    }

    fun testLabelsFillOneTrailingStructParameter() {
        shop(lines)
        val call = "describe(sku: \"tea\", qty: 2)"
        val code = "fn f() {\n let label = $call\n $call.<caret>\n}"
        open(code)
        checkHints(code.replace("<caret>", "").replace("let label", "let label«str»"))
        assertContainsElements(names(), "trim", "len")
    }

    fun testClosingParenthesesDoNotCompleteUnfinishedArguments() {
        shop(lines)
        val code = """
            fn f(line: Line) {
                let label = describe(line.)
                let missing = describe(sku: )
                let result = Line.new("tea", 2 +)?
                describe(line.).<caret>
            }
        """.trimIndent()
        open(code)
        checkHints(code.replace("<caret>", ""))
        assertEmpty(names())
    }

    fun testClosingDelimitersDoNotCompleteUnfinishedValues() {
        shop(lines)
        val code = """
            fn f(lines: Vec<Line>) {
                let tea = Line { sku: }
                let mug = Line { sku: "mug", qty: 1 + }
                let label = describe(Line { sku: })
                let first = lines[1 + ]
                tea.<caret>
            }
        """.trimIndent()
        open(code)
        checkHints(code.replace("<caret>", ""))
        assertEmpty(names())
    }

    fun testCompletedSliceAndLoopArgumentsKeepCallResults() {
        shop("""
            pub fn describe(s: str) -> str { s.clone() }
            pub fn done(value: ()) -> str { "done" }
        """.trimIndent())
        val code = """
            fn read(text: str) {
                let label«str» = describe(text[1..].clone())
                let message«str» = done(loop { break })
                describe(text[1..].clone()).<caret>
            }
        """.trimIndent()
        open(code.replace(Regex("«[^»]+»"), ""))
        checkHints(code.replace("<caret>", ""))
        assertContainsElements(names(), "trim", "len")
    }

    fun testPropagationUsesTheSuccessTypeOfTheDeclaredCall() {
        shop(lines + "\npub fn parsed() -> Result<Line, TooMany> {}\npub fn some_line() -> Option<Line> {}")
        val code = """
            fn read() fails { TooMany } {
                let line«Line» = parsed()?
                let label = describe(line)?
                parsed()?.<caret>
            }
            fn optional() -> Option<str> {
                let tea«Line» = some_line()?
                let sku«str» = tea.sku
                return .Some(sku)
            }
        """.trimIndent()
        open(code.replace(Regex("«[^»]+»"), ""))
        checkHints(code.replace("<caret>", ""))
        assertEquals(setOf("sku", "qty", "status", "total"), names().toSet())
    }

    fun testUnloadedPathsAreRelativeToThePackageAndFollowManifestEdits() {
        val manifest = myFixture.addFileToProject("package.blood", """
            Package {
                name: "shop"
                src: "src"
                unloaded: ["src/loose.blood", "src/examples", "src/*scratch.blood"]
            }
        """.trimIndent())
        for (path in listOf("loose.blood", "examples/other.blood", "tools/scratch.blood")) {
            myFixture.addFileToProject("src/$path", "namespace shop\npub struct Line { wrong: str }")
        }
        myFixture.addFileToProject("src/shop.blood", "namespace shop\npub struct Line { sku: str }")
        open("fn f(line: Line) { line.<caret> }")
        assertEquals(listOf("sku"), names())
        val active = manifest.text
        replace(manifest, active.replace("]", ", \"src/shop_tests.blood\"]"))
        assertEmpty(names())
        replace(manifest, active.replace("src/loose.blood", "src/shop.blood"))
        assertEquals(listOf("wrong"), names())
        replace(manifest, active.replace("src/loose.blood", "src/examples/other.blood"))
        assertEmpty(names())
    }

    fun testWorkspaceMemberExcludesUnloadedDeclarationsFromHintsAndCompletion() {
        val member = "apps/shop"
        val workspace = myFixture.addFileToProject("workspace.blood", """Workspace { members: ["apps/*"] }""")
        myFixture.addFileToProject("apps/other/package.blood", """Package { name: "other" }""")
        val manifest = myFixture.addFileToProject("$member/package.blood",
            """Package { name: "shop", src: "src", unloaded: ["apps/shop/src/refusals/*.blood"] }""")
        myFixture.addFileToProject("$member/src/refusals/no.blood", "namespace shop\npub struct Line { wrong: str }")
        myFixture.addFileToProject("$member/src/model.blood", "namespace shop\npub struct Line { qty: u64 }")
        val caller = "fn read(line: Line) { let n = line.qty\n line.<caret> }"
        open(caller, "$member/src/shop_tests.blood")
        val source = caller.replace("<caret>", "")
        checkHints(source.replace("let n", "let n«u64»"))
        assertEquals(listOf("qty"), names())
        replace(manifest, manifest.text.replace("refusals/*.blood", "model.blood"))
        checkHints(source)
        assertEquals(listOf("wrong"), names())
        replace(workspace, """Workspace { members: ["apps/other"] }""")
        replace(manifest, manifest.text.replace("apps/shop/src/model.blood", "src/refusals/*.blood"))
        assertEquals(listOf("qty"), names())
    }

    fun testNearestWorkspaceCanLeaveANestedPackageIndependent() {
        myFixture.addFileToProject("workspace.blood", """Workspace { members: ["inner/shop"] }""")
        myFixture.addFileToProject("inner/workspace.blood", """Workspace { members: ["other"] }""")
        myFixture.addFileToProject("inner/other/package.blood", """Package { name: "other" }""")
        myFixture.addFileToProject("inner/shop/package.blood",
            """Package { name: "shop", unloaded: ["src/old.blood"] }""")
        myFixture.addFileToProject("inner/shop/src/old.blood", "namespace shop\npub struct Line { wrong: str }")
        myFixture.addFileToProject("inner/shop/src/model.blood", "namespace shop\npub struct Line { qty: u64 }")
        open("fn read(line: Line) { line.<caret> }", "inner/shop/src/shop_tests.blood")
        assertEquals(listOf("qty"), names())
    }

    fun testGlobstarExcludesDirectAndNestedFilesButKeepsSiblingPaths() {
        myFixture.addFileToProject("package.blood",
            """Package { name: "shop", unloaded: ["src/**/old.blood"] }""")
        for (path in listOf("old.blood", "tools/old.blood", "tools/v1/old.blood")) {
            myFixture.addFileToProject("src/$path", "namespace shop\npub struct Line { wrong: str }")
        }
        myFixture.addFileToProject("src/gold.blood", "namespace shop\npub struct Line { qty: u64 }")
        open("fn read(line: Line) { line.<caret> }")
        assertEquals(listOf("qty"), names())
    }

    fun testOnlyFilesSelectedByABatchContributeDeclarations() {
        val manifest = myFixture.addFileToProject("package.blood", """
            Package {
                name: "shop", src: "src"
                batches: [
                    Batch { name: "main", include: ["src/models/"], exclude: ["src/models/legacy"] }
                    Batch { name: "tests", marks: [.Test], include: ["src/*_tests.blood"] }
                ]
            }
        """.trimIndent())
        myFixture.addFileToProject("src/models/model.blood", "namespace shop\npub struct Line { qty: u64 }")
        myFixture.addFileToProject("src/models/legacy/model.blood", "namespace shop\npub struct Line { sku: str }")
        myFixture.addFileToProject("src/other.blood", "namespace shop\npub struct Line { wrong: bool }")
        val caller = "fn read(line: Line) { let n = line.qty\n line.<caret> }"
        open(caller)
        val source = caller.replace("<caret>", "")
        assertEquals(listOf("qty"), names())
        checkHints(source.replace("let n", "let n«u64»"))
        replace(manifest, manifest.text.replace("Batch {", ".Batch {"))
        assertEquals(listOf("qty"), names())
        replace(manifest, "." + manifest.text)
        checkHints(source.replace("let n", "let n«u64»"))
        replace(manifest, manifest.text.replace("src/models/", ".//src/models/").replace("src/*", "././src/*"))
        assertEquals(listOf("qty"), names())
        replace(manifest, manifest.text.replace("models/legacy", "models/model.blood"))
        assertEquals(listOf("sku"), names())
        checkHints(source)
        replace(manifest, manifest.text.replace("*_tests.blood", "other.blood"))
        assertEmpty(names())
    }

    fun testSourceNamedWorkspaceIsDistinctFromANestedWorkspaceBoundary() {
        myFixture.addFileToProject("package.blood", """Package { name: "shop", src: "src" }""")
        myFixture.addFileToProject("src/workspace.blood", "namespace shop\npub struct Line { qty: u64 }")
        myFixture.addFileToProject("src/.old.blood", "namespace shop\npub struct Line { hidden: str }")
        val nested = myFixture.addFileToProject("src/tools/workspace.blood", "// tools\nWorkspace { members: [\"*\"] }")
        myFixture.addFileToProject("src/tools/other.blood", "namespace shop\npub struct Cart { items: str }")
        open("fn read(line: Line) { line.<caret> }")
        assertEquals(listOf("qty"), names())
        open("fn read(cart: Cart) { cart.<caret> }", "src/other_tests.blood")
        assertEmpty(names())
        replace(nested, "namespace shop")
        assertEquals(listOf("items"), names())
    }

    fun testIndexingKeepsLocalHintsAndRestoresPackageHints() {
        shop(lines)
        val code = "priv struct Local { sku: str }\nfn f(l: Line) {\n let local = Local { sku: l.sku }\n let n = l.qty\n}"
        open(code)
        val source = myFixture.editor.document.text
        val local = source.replace("let local", "let local/*<# : Local #>*/")
        // The full highlighting harness waits for smart mode. Run just the inlay pass here.
        fun verify(expected: String) = doTestProviderWithConfigured(
            source, expected, BloodTypeHintsProvider(), emptyMap(), testMode = ProviderTestMode.SIMPLE,
        )
        DumbModeTestUtils.runInDumbModeSynchronously(project) { verify(local) }
        verify(local.replace("let n", "let n/*<# : u64 #>*/"))
    }

    fun testContractParameterNamedFailsDoesNotRequireErrorPropagation() {
        shop("""pub fn answer(fails: bool) -> str requires fails { "yes" }""")
        val code = "fn read() { let result = answer(true)\n answer(true).<caret> }"
        open(code)
        checkHints(code.replace("<caret>", "").replace("let result", "let result«str»"))
        assertContainsElements(names(), "trim", "len")
        open("fn label(fails: bool, text: str) -> str requires fails { text.<caret> }", "contract.blood")
        assertContainsElements(names(), "trim", "len")
    }

    fun testComparisonsStillSeparateCallArguments() {
        shop("pub fn pick(x: bool, y: bool) -> str {}")
        val code = """
            fn f(a: u64, b: u64, values: Vec<u64>) {
                let label«str» = pick(2u64 < 3, 4u64 > (1))
                let other«str» = pick(a < 3, b > (1))
                let last«str» = pick(a < b, 4u64 > (1))
                let result«str» = pick(a < b + 1, b > (1))
                let indexed«str» = pick(a < values[0], b > (1))
                pick(a < b + 1, b > (1)).<caret>
            }
        """.trimIndent()
        open(code.replace(Regex("«[^»]+»"), ""))
        checkHints(code.replace("<caret>", ""))
        assertContainsElements(names(), "trim", "len")
    }
}

class BloodPackageAutoPopupTest : CompletionAutoPopupTestCase() {
    override fun setUp() {
        super.setUp()
        withoutServers(testRootDisposable)
        myFixture.addFileToProject("package.blood", """Package { name: "shop", src: "src" }""")
    }

    fun testOpeningBraceOffersFieldsFromAnotherFile() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
        myFixture.addFileToProject("src/shop.blood",
            "namespace shop\npriv struct Shipment { sku: str, units: u64, packed: bool = false }")
        val code = "namespace shop\nfn f() { let order = Shipment <caret> }"
        val caller = myFixture.addFileToProject("src/shop_tests.blood", code)
        myFixture.configureFromExistingVirtualFile(caller.virtualFile)
        type("{")
        assertEquals("Fill required fields", lookup.currentItem?.lookupString)
        assertContainsElements(lookup.items.map { it.lookupString }, "sku", "units", "packed")
        type("\t")
        myFixture.checkResult(code.replace("<caret>", "{sku: <caret>, units: }"))
        type("\"tea\"\t2")
        assertNull(lookup)
        type("\t")
        myFixture.checkResult(code.replace("<caret>", "{sku: \"tea\", units: 2<caret>}"))
    }

    fun testCustomEnumPopupUsesTheInnermostInitializerField() {
        myFixture.addFileToProject("src/shop.blood", """
            namespace shop
            pub enum Status { Open, Paid { at: u64 } }
            pub struct Line { sku: str, status: Status }
            pub struct Order { status: Option<Line>, line: Line }
        """.trimIndent())
        val code = """namespace shop
            |fn f() { Order { line: Line { sku: "tea", status: <caret>(7) } } }""".trimMargin()
        val caller = myFixture.addFileToProject("src/shop_tests.blood", code)
        myFixture.configureFromExistingVirtualFile(caller.virtualFile)
        type(".")
        val tails = lookup.items.associate { item ->
            val display = LookupElementPresentation()
            item.renderElement(display)
            item.lookupString to display.tailText
        }
        assertEquals(mapOf("Open" to null, "Paid" to "(at: u64)"), tails)
        type("Pa\t")
        myFixture.checkResult(code.replace("<caret>(", ".Paid(<caret>"))
    }

    fun testCustomEnumMatchPopupKeepsTheEditedAndGuardedCase() {
        myFixture.addFileToProject("src/shop.blood",
            "namespace shop\nenum Status { Open, Paid { at: u64 } }\nstruct Line { status: Status }")
        val code = """
            namespace shop
            fn f(l: Line) -> u64 {
                match l.status {
                    .Paid(at) if at > 5 => 2
                    .Open => 0
                    <caret>Paid(_) => 1
                }
            }
        """.trimIndent()
        val caller = myFixture.addFileToProject("src/shop_tests.blood", code)
        myFixture.configureFromExistingVirtualFile(caller.virtualFile)
        type(".")
        assertEquals(listOf("Paid"), lookup.items.map { it.lookupString })
        type("\n")
        myFixture.checkResult(code.replace("<caret>Paid(", ".Paid(<caret>"))
    }

    fun testTypeAndIndexedLinePopup() {
        myFixture.addFileToProject("src/shop.blood", """
            namespace shop
            pub struct Line { pub sku: str, pub qty: u64 = 1, pub status: Status = Status.Open }
            pub fn Line.total(l: Line) -> u64 {}
            pub fn Line.new() -> Line {}
        """.trimIndent())
        val caller = myFixture.addFileToProject("src/shop_tests.blood", "namespace shop\nfn f(lines: Vec<<caret>")
        myFixture.configureFromExistingVirtualFile(caller.virtualFile)
        type("Lin")
        assertContainsElements(lookup.items.map { it.lookupString }, "Line")
        type("\n>) { lines[0].")
        val signatures = lookup.items.associate { item ->
            val display = LookupElementPresentation()
            item.renderElement(display)
            item.lookupString to display.typeText
        }
        assertEquals(mapOf("sku" to "str", "qty" to "u64", "status" to "Status", "total" to "u64"), signatures)
        type("to\n")
        myFixture.checkResult("namespace shop\nfn f(lines: Vec<Line>) { lines[0].total()<caret>}")
    }

    fun testServicePopupReusesArgumentsAcrossThreeFiles() {
        myFixture.addFileToProject("src/prices.blood",
            "namespace shop\npub service Prices default Prices.Fixed { fn cents(sku: str) -> u64; }")
        myFixture.addFileToProject("src/layer.blood",
            "namespace shop\npub layer Prices.Fixed: Prices { fn cents(item: str) -> u64 { 450 } }")
        val code = "namespace shop\nfn f() needs { Prices } { let result = Prices<caret>(\"tea\") }"
        val caller = myFixture.addFileToProject("src/shop_tests.blood", code)
        myFixture.configureFromExistingVirtualFile(caller.virtualFile)
        type(".")
        assertEquals(listOf("cents"), lookup.items.map { it.lookupString })
        val display = LookupElementPresentation()
        lookup.items.single().renderElement(display)
        assertEquals("(sku: str)" to "u64", display.tailText to display.typeText)
        type("\t")
        myFixture.checkResult(code.replace("<caret>(", ".cents(<caret>"))
    }
}
