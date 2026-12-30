package io.github.uniquejava.bloodwing.ide.structure

import com.intellij.ide.structureView.StructureViewModel
import com.intellij.ide.structureView.StructureViewTreeElement
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder
import com.intellij.ide.structureView.newStructureView.StructureViewComponent
import com.intellij.ide.util.FileStructurePopup
import com.intellij.lang.LanguageStructureViewBuilder
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.util.Disposer
import com.intellij.pom.Navigatable
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.uniquejava.bloodwing.ide.completion.withoutServers
import java.io.File

class BloodStructureViewTest : BasePlatformTestCase() {
    fun testQualifiedNamesAndForwardOwners() {
        val code = """
            namespace shop
            fn Cart.Line.total(line: Cart.Line) -> u64 { line.qty }
            const Cart.Line.LIMIT: u64 = 42
            struct Cart.Line { qty: u64 }
            enum Cart.Status { Open }
            fn Cart.Status.label() -> str { "open" }
            const other.DEFAULT: u64 = 1
            fn broken(
        """.trimIndent()
        myFixture.configureByText("cart.blood", code)
        val shop = model().root.child("shop")
        val line = shop.child("Cart.Line")
        assertEquals(listOf("total", "LIMIT", "qty"), line.names())
        line.jump(code.indexOf("Line { qty"))
        line.child("LIMIT").jump(code.indexOf("LIMIT"))
        shop.child("Cart.Status").child("label").jump(code.indexOf("label"))
        shop.child("other.DEFAULT").jump(code.indexOf("DEFAULT"))
    }

    fun testUnsavedRenameMoveDeleteAndUndo() {
        withoutServers(testRootDisposable)
        val file = myFixture.addFileToProject("shop.blood", "fn first() {}\nfn second() {}")
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        val document = myFixture.editor.document
        val editor = FileEditorManager.getInstance(project).getSelectedEditor(file.virtualFile)!!
        fun replace(code: String) {
            WriteCommandAction.runWriteCommandAction(project) { document.setText(code) }
            PsiDocumentManager.getInstance(project).commitAllDocuments()
            assertTrue(FileDocumentManager.getInstance().isDocumentUnsaved(document))
        }
        myFixture.testStructureView { view ->
            val root = view.treeModel.root
            assertEquals(listOf("first", "second"), root.names())
            replace("fn renamed() {}\nfn second() {}")
            PlatformTestUtil.waitWithEventsDispatching("Structure tree did not refresh", {
                PlatformTestUtil.print(view.tree, false).contains("renamed")
            }, 5)
            assertEquals(listOf("renamed", "second"), root.names())
            val moved = "fn second() {}\nfn renamed() {}"
            replace(moved)
            assertEquals(listOf("second", "renamed"), root.names())
            root.child("renamed").jump(moved.indexOf("renamed"))
            replace("fn second() {}")
            assertEquals(listOf("second"), root.names())
            UndoManager.getInstance(project).undo(editor)
            PsiDocumentManager.getInstance(project).commitAllDocuments()
            root.child("renamed").jump(moved.indexOf("renamed"))
            val row = root.child("second")
            replace("\n\n$moved")
            row.jump(document.text.indexOf("second"))
        }
    }

    fun testShopStructureAndFileStructureSearch() {
        val code = File("test-project/src/shop.blood").readText()
        myFixture.configureByText("shop.blood", code)
        myFixture.editor.caretModel.moveToOffset(code.indexOf("assert invoice.amount"))
        myFixture.testStructureView { view ->
            val model = view.treeModel
            val invoice = model.root.child("shop.invoice")
            assertEquals(invoice.child("invoice quantities use the printed label").value, model.currentEditorElement)
            val amount = invoice.child("Line").child("amount")
            PlatformTestUtil.expandAll(view.tree)
            PlatformTestUtil.waitForPromise(view.select(amount.value, false))
            val row = view.tree.selectionPath!!.lastPathComponent
            (StructureViewComponent.unwrapNavigatable(row) as Navigatable).navigate(true)
            assertEquals(code.indexOf("amount: u64"), myFixture.caretOffset)
            assertEquals(amount.value, model.currentEditorElement)
        }
        val editor = FileEditorManager.getInstance(project).getSelectedEditor(myFixture.file.virtualFile)!!
        val popup = FileStructurePopup(project, editor, model())
        try {
            popup.setSearchFilterForTests("amount")
            PlatformTestUtil.waitForPromise(popup.rebuildAndUpdate())
            PlatformTestUtil.expandAll(popup.tree)
            val tree = PlatformTestUtil.print(popup.tree, false)
            assertTrue(tree, tree.contains("shop.invoice") && tree.contains("Line") && tree.contains("amount"))
            assertFalse(tree, tree.contains("sku") || tree.contains("qty"))
        } finally {
            Disposer.dispose(popup)
        }
    }

    fun testStandaloneWhileIndexing() {
        withoutServers(testRootDisposable)
        val code = """
            // struct Comment {}
            const TITLE: str = "fn fake() {}"
            type Amount = u64
            enum Status { Open, Paid }
            fn Status.label(s: Status) -> str { TITLE }
            struct Box<T> { value: T }
            fn Box.get<T>(b: Box<T>) -> T { b.value }
            fn identity<T>(x: T) -> T { x }
            fn std.Box.make<T>(x: T) -> Box<T> { Box { value: x } }
            test "a\x20box" {}
            test "unfinished" {
        """.trimIndent()
        myFixture.configureByText("script.blood", code)
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            val root = model().root
            assertEquals(listOf("TITLE", "Amount", "Status", "Box", "identity", "std.Box.make", "a box"), root.names())
            root.child("TITLE").jump(code.indexOf("TITLE"))
            root.child("Amount").jump(code.indexOf("Amount"))
            root.child("Status").child("label").jump(code.indexOf("label"))
            root.child("Box").child("value").jump(code.indexOf("value"))
            root.child("Box").child("get").jump(code.indexOf("get"))
            root.child("identity").jump(code.indexOf("identity"))
            root.child("std.Box.make").jump(code.indexOf("make"))
        }
    }

    fun testServiceAndLayerKeepTheirOwnMembers() {
        withoutServers(testRootDisposable)
        val sample = File("test-project")
        myFixture.addFileToProject("package.blood", sample.resolve("package.blood").readText())
        val sources = listOf("prices.blood", "fixed_prices.blood", "shop.blood").associateWith {
            myFixture.addFileToProject("src/$it", sample.resolve("src/$it").readText())
        }
        fun check(name: String, owner: String) {
            val file = sources.getValue(name)
            myFixture.configureFromExistingVirtualFile(file.virtualFile)
            val shop = model().root.child("shop")
            assertEquals(listOf(owner), shop.names())
            val declaration = shop.child(owner)
            assertEquals(listOf("cents"), declaration.names())
            declaration.jump(file.text.indexOf(owner, file.text.indexOf("pub ")))
            declaration.child("cents").jump(file.text.indexOf("cents(sku", file.text.indexOf("pub ")))
        }
        check("prices.blood", "Prices")
        check("fixed_prices.blood", "Prices.Fixed")
    }

    private fun model(): StructureViewModel {
        val builder = LanguageStructureViewBuilder.getInstance().getStructureViewBuilder(myFixture.file)
        assertTrue("Expected a Blood structure view", builder is TreeBasedStructureViewBuilder)
        return (builder as TreeBasedStructureViewBuilder).createStructureViewModel(myFixture.editor)
            .also { Disposer.register(testRootDisposable, it) }
    }

    private fun StructureViewTreeElement.names() = children.map { it.presentation.presentableText }

    private fun StructureViewTreeElement.child(name: String) =
        children.single { it.presentation.presentableText == name } as StructureViewTreeElement

    private fun StructureViewTreeElement.jump(offset: Int) {
        assertTrue(canNavigateToSource())
        navigate(true)
        assertEquals(offset, myFixture.caretOffset)
    }

    fun testReopenedNamespaceAndDistinctNames() {
        val code = """
            namespace shop
            struct Line { sku: str, qty: u64 }
            fn Line.new() -> Line { Line { sku: "tea", qty: 2 } }
            namespace shop.invoice
            struct Line { qty: str, amount: u64 }
            test "invoice quantities use the printed label" {}
            namespace shop
            fn Line.total(l: Line) -> u64 { l.qty }
            fn total() -> u64 { 0 }
        """.trimIndent()
        myFixture.configureByText("shop.blood", code)
        val root = model().root
        assertEquals(listOf("shop", "shop.invoice"), root.names())
        val shop = root.child("shop")
        val invoice = root.child("shop.invoice")
        assertEquals(listOf("Line", "total"), shop.names())
        assertEquals(listOf("sku", "qty", "new", "total"), shop.child("Line").names())
        assertEquals(listOf("qty", "amount"), invoice.child("Line").names())
        assertEquals(listOf("Line", "invoice quantities use the printed label"), invoice.names())
        shop.child("Line").jump(code.indexOf("Line"))
        invoice.child("Line").jump(code.indexOf("Line { qty"))
        invoice.child("Line").child("qty").jump(code.indexOf("qty: str"))
        shop.child("Line").child("qty").jump(code.indexOf("qty: u64"))
        shop.child("Line").child("new").jump(code.indexOf("new"))
        shop.child("Line").child("total").jump(code.indexOf("total"))
        shop.child("total").jump(code.lastIndexOf("total"))
        invoice.child("invoice quantities use the printed label").jump(code.indexOf("\"invoice"))
    }
}
