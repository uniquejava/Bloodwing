package io.github.uniquejava.bloodwing

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.generation.actions.CommentByLineCommentAction
import com.intellij.codeInsight.highlighting.BraceMatchingUtil
import com.intellij.ide.fileTemplates.FileTemplateManager
import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.lang.LanguageParserDefinitions
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.editor.HighlighterColors
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.uniquejava.bloodwing.editor.BloodFoldingBuilder
import io.github.uniquejava.bloodwing.ide.actions.NewBloodFileAction
import io.github.uniquejava.bloodwing.ide.actions.bloodNamespace
import io.github.uniquejava.bloodwing.ide.highlighting.BloodColorSettingsPage
import io.github.uniquejava.bloodwing.ide.highlighting.BloodSyntaxHighlighter
import io.github.uniquejava.bloodwing.lang.syntax.BloodFile
import io.github.uniquejava.bloodwing.lang.syntax.BloodLexer
import io.github.uniquejava.bloodwing.lang.syntax.BloodTokenTypes

class BloodFeaturesTest : BasePlatformTestCase() {
    private val d = "$"

    private fun typing(before: String, typed: String, after: String) {
        myFixture.configureByText("a.blood", before)
        myFixture.type(typed)
        myFixture.checkResult(after)
    }

    fun testBloodwingIdentity() {
        val plugin = requireNotNull(PluginManagerCore.getPlugin(PluginId.getId("io.github.uniquejava.bloodwing")))
        assertEquals("Bloodwing", plugin.name)
        assertEquals("uniquejava", plugin.vendor)
        assertEquals("https://github.com/uniquejava/Bloodwing", plugin.url)
    }

    fun testFlatPsi() {
        val text = "/// Doc\nfn f() { \"a${d}{x}\" } // c\n"
        val file = myFixture.configureByText("a.blood", text)
        assertInstanceOf(file, BloodFile::class.java)
        assertEquals(text, file.text)
        assertEquals(2, PsiTreeUtil.findChildrenOfType(file, PsiComment::class.java).size)
        assertEmpty(PsiTreeUtil.findChildrenOfType(file, PsiErrorElement::class.java))
        val definition = LanguageParserDefinitions.INSTANCE.forLanguage(BloodLanguage)
        assertTrue(definition.stringLiteralElements.contains(BloodTokenTypes.CHAR))
    }

    fun testLineComment() {
        myFixture.configureByText("a.blood", "<caret>let x = 1\n")
        myFixture.testAction(CommentByLineCommentAction())
        myFixture.checkResult("//let x = 1\n<caret>")
        myFixture.editor.caretModel.moveToOffset(0)
        myFixture.testAction(CommentByLineCommentAction())
        myFixture.checkResult("let x = 1\n<caret>")
    }

    fun testUncommentDocLine() {
        myFixture.configureByText("a.blood", "    <caret>/// Summary\n")
        myFixture.testAction(CommentByLineCommentAction())
        myFixture.checkResult("    Summary\n<caret>")
    }

    fun testUncommentDocBlockAndMixedComments() {
        for (extra in listOf("", "    //note\n")) {
            val lines = "    /// First\n\t////path\n    ///   indented\n"
            myFixture.configureByText("a.blood", "<selection>$lines$extra<caret></selection>fn f() {}")
            myFixture.testAction(CommentByLineCommentAction())
            val note = if (extra.isEmpty()) "" else "    note\n"
            myFixture.checkResult("<selection>    First\n\t/path\n      indented\n$note<caret></selection>fn f() {}")
        }
    }

    fun testCommentSelectionWithCodeRoundTrips() {
        val original = "<selection>/// Doc\n //note\n//note\nfn f() {}\n<caret></selection>"
        myFixture.configureByText("a.blood", original)
        myFixture.testAction(CommentByLineCommentAction())
        myFixture.checkResult("<selection>////// Doc\n// //note\n/////note\n//fn f() {}\n<caret></selection>")
        myFixture.testAction(CommentByLineCommentAction())
        myFixture.checkResult(original)
    }

    fun testUncommentOrdinaryLinesKeepsNativeSpacing() {
        myFixture.configureByText("a.blood", "<selection>// /path\n    //\n<caret></selection>fn f() {}")
        myFixture.testAction(CommentByLineCommentAction())
        myFixture.checkResult("<selection> /path\n\n<caret></selection>fn f() {}")
    }

    fun testCommentActionLeavesLiteralSlashesInBlockString() {
        myFixture.configureByText("a.blood", "\"\"\"\n<caret>/// literal\n\"\"\"")
        myFixture.testAction(CommentByLineCommentAction())
        myFixture.checkResult("\"\"\"\n/// literal\n<caret>\"\"\"")
    }

    fun testCommentActionInsideBlockStringDoesNotHideTheCloser() {
        for (line in listOf("\"\"\"", "\$name", "\${f()}")) {
            val tail = if (line == "\"\"\"") "let next = 1" else "\"\"\""
            myFixture.configureByText("a.blood", "let s = \"\"\"\ntext\n<caret>$line\n$tail")
            myFixture.testAction(CommentByLineCommentAction())
            myFixture.checkResult("let s = \"\"\"\ntext\n$line\n<caret>$tail")
        }
    }

    fun testBraceMatching() {
        for ((text, open, close) in listOf(
            Triple("f({ [1] })", 1, 9),
            Triple("f({ [1] })", 2, 8),
            Triple("\"a${d}{f({})}b\"", 2, 9),
        )) {
            val file = myFixture.configureByText("a.blood", text)
            val iterator = (myFixture.editor as EditorEx).highlighter.createIterator(open)
            assertTrue(text, BraceMatchingUtil.matchBrace(myFixture.editor.document.charsSequence, file.fileType, iterator, true))
            assertEquals(text, close, iterator.start)
        }
    }

    fun testBracketsAreClosed() {
        typing("f<caret>", "(", "f(<caret>)")
        typing("let x = <caret>\n", "[", "let x = [<caret>]\n")
        typing("f(<caret>)", ")", "f()<caret>")
        typing("<caret>name", "(", "(<caret>name")
    }

    fun testQuotesAreClosed() {
        typing("f(<caret>)", "\"", "f(\"<caret>\")")
        typing("f(<caret>)", "\"a\"", "f(\"a\"<caret>)")
        typing("let x = <caret>\nlet y = \"b\"", "\"", "let x = \"<caret>\"\nlet y = \"b\"")
        typing("<caret>", "b\"x\"", "b\"x\"<caret>")
        typing("<caret>", "r\"x\"", "r\"x\"<caret>")
        typing("<caret>", "'a'", "'a'<caret>")
        typing("<caret>name", "\"", "\"<caret>name")
        typing("\"abc<caret>", "\"", "\"abc\"<caret>")
        typing("\"a <caret>\"", "\\\"", "\"a \\\"<caret>\"")
    }

    fun testBlockStringPairsWithMatchingMargins() {
        val quotes = "\"\"\""
        typing("<caret>", quotes, "$quotes\n<caret>\n$quotes")
        typing("fn f() -> str {\n    <caret>\n}", quotes, "fn f() -> str {\n    $quotes\n    <caret>\n    $quotes\n}")
        typing("\tlet text = <caret>\n\tnext()", quotes + "hello", "\tlet text = $quotes\n\thello<caret>\n\t$quotes\n\tnext()")
        typing("f(<caret>)", quotes, "f($quotes\n<caret>\n$quotes)")
        typing("    let x = 1;<caret>", quotes, "    let x = 1;$quotes\n    <caret>\n    $quotes")
    }

    fun testBlockStringRespectsQuoteSetting() {
        val settings = CodeInsightSettings.getInstance()
        val old = settings.AUTOINSERT_PAIR_QUOTE
        try {
            settings.AUTOINSERT_PAIR_QUOTE = false
            typing("    <caret>\n}", "\"\"\"", "    \"\"\"<caret>\n}")
        } finally {
            settings.AUTOINSERT_PAIR_QUOTE = old
        }
    }

    fun testOnlyBlockOpenersArePaired() {
        val quotes = "\"\"\""
        typing("// <caret>", quotes, "// $quotes<caret>")
        typing("/// <caret>", quotes, "/// $quotes<caret>")
        typing("r#\"<caret>\"#", quotes, "r#\"$quotes<caret>\"#")
        typing("$quotes\ntext <caret>\n$quotes", quotes, "$quotes\ntext $quotes<caret>\n$quotes")
        typing("$quotes\ntext\n<caret>", quotes, "$quotes\ntext\n$quotes<caret>")
        typing("let s = <caret>name", quotes, "let s = $quotes<caret>name")
        typing("name<caret>", quotes, "name$quotes<caret>")
        typing("let s = \"value\"<caret>", quotes, "let s = \"value\"$quotes<caret>")
    }

    fun testRetypingBlockOpenerKeepsExistingContentAndCloser() {
        val quotes = "\"\"\""
        typing("    <caret>\n    $quotes", quotes, "    $quotes\n    <caret>\n    $quotes")
        typing("    <caret>\n        $quotes", quotes + "hello", "    $quotes\n        hello<caret>\n        $quotes")
        val body = "\n    Hello \$name\n    $quotes\n}"
        typing("    <caret>$body", quotes, "    $quotes<caret>$body")
        val later = "\nfn g() {\n    $quotes\n    other\n    $quotes\n}"
        typing("    <caret>$body$later", quotes, "    $quotes<caret>$body$later")
        typing("    <caret>  $body", quotes, "    $quotes<caret>  $body")
        val literal = "\n    He said \"hi\n    \\$quotes\n    $quotes"
        typing("    <caret>$literal", quotes, "    $quotes<caret>$literal")
    }

    fun testNewBlockDoesNotBorrowTheNextBlocksDelimiter() {
        val quotes = "\"\"\""
        for (next in listOf("let other = ", "")) {
            val later = "\n}\nfn g() {\n    $next$quotes\n    other\n    $quotes\n}"
            typing("    <caret>$later", quotes, "    $quotes\n    <caret>\n    $quotes$later")
        }
        val sibling = "\n    let other = $quotes\n    other\n    $quotes\n}"
        typing("    let s = <caret>$sibling", quotes, "    let s = $quotes\n    <caret>\n    $quotes$sibling")
    }

    fun testBlockPairAndDocEnterUndoWithTheKeystroke() {
        fun checkUndo(before: String, key: String, after: String) {
            typing(before, key, after)
            val editor = requireNotNull(FileEditorManager.getInstance(project).selectedEditor)
            UndoManager.getInstance(project).undo(editor)
            myFixture.checkResult(before)
        }
        checkUndo("    \"\"<caret>", "\"", "    \"\"\"\n    <caret>\n    \"\"\"")
        checkUndo("    /// Summary<caret>", "\n", "    /// Summary\n    /// <caret>")
    }

    fun testInterpolationIsClosed() {
        typing("\"a <caret>\"", "$d{", "\"a $d{<caret>}\"")
        typing("\"a <caret>\"", "$d{x} b", "\"a $d{x} b<caret>\"")
        typing("\"$d{f({ x <caret>\"", "}", "\"$d{f({ x }<caret>\"")
        typing("\"a <caret>\"", "{", "\"a {<caret>\"")
    }

    fun testEnterIndents() {
        typing("fn f() {<caret>}", "\n", "fn f() {\n    <caret>\n}")
        typing("fn f() {<caret>", "\n", "fn f() {\n    <caret>\n}")
        typing("fn f() {\n    let x = 1<caret>\n}", "\n", "fn f() {\n    let x = 1\n    <caret>\n}")
        typing("fn f() {\n    g(1,\n        2)<caret>\n}", "\n", "fn f() {\n    g(1,\n        2)\n    <caret>\n}")
        typing("fn f() {\n    if x {\n        y\n    }<caret>\n}", "\n", "fn f() {\n    if x {\n        y\n    }\n    <caret>\n}")
        typing("fn f() {\n    // {<caret>\n}", "\n", "fn f() {\n    // {\n    <caret>\n}")
        typing("let x = \"{\"<caret>", "\n", "let x = \"{\"\n<caret>")
    }

    fun testEnterContinuesDocComment() {
        typing("    /// Summary<caret>\nfn f() {}", "\n", "    /// Summary\n    /// <caret>\nfn f() {}")
        typing("\t/// First<caret>    example", "\n", "\t/// First\n\t/// <caret>    example")
        typing("/// first<caret>second", "\n", "/// first\n/// <caret>second")
    }

    fun testEnterLeavesOtherSlashesAlone() {
        typing("    // Summary<caret>", "\n", "    // Summary\n    <caret>")
        typing("\"\"\"\n/// Summary<caret>\n\"\"\"", "\n", "\"\"\"\n/// Summary\n<caret>\n\"\"\"")
        typing("let s = \"/// Summary<caret>text\"", "\n", "let s = \"/// Summary\n<caret>text\"")
    }

    fun testFolding() {
        myFixture.configureByText(
            "a.blood",
            "/// One\n/// two\nfn f() {\n    { x }\n    \"\"\"\n    ${d}{y}\n    \"\"\"\n}\n\n/// Single\nfn g() {}\n",
        )
        val document = myFixture.editor.document
        val folds = BloodFoldingBuilder().buildFoldRegions(myFixture.file, document, false)
            .map { it.placeholderText to document.getText(it.range).lines().size }.toSet()
        assertEquals(setOf("/// One ..." to 2, "{...}" to 6, "\"\"\"...\"\"\"" to 3), folds)
    }

    fun testColorSettingsPageCoversEveryKey() {
        val page = BloodColorSettingsPage()
        assertEquals(
            BloodSyntaxHighlighter.KEYS.values.toSet() - HighlighterColors.BAD_CHARACTER,
            page.attributeDescriptors.map { it.key }.toSet(),
        )
        val shown = buildSet {
            val lexer = BloodLexer()
            lexer.start(page.demoText)
            while (lexer.tokenType != null) {
                add(BloodSyntaxHighlighter.KEYS[lexer.tokenType])
                lexer.advance()
            }
        }
        val missing = page.attributeDescriptors.filter { it.key !in shown }.map { it.displayName }
        assertEquals("the demo must be valid Blood, so only this is absent", listOf("Strings//Invalid escape sequence"), missing)
    }

    fun testNewFileTemplate() {
        myFixture.addFileToProject("app/package.blood", "Package { name: \"my-app\" }\n")
        val inner = myFixture.addFileToProject("app/src/main.blood", "").virtualFile.parent
        assertEquals("my_app", bloodNamespace(inner))
        myFixture.addFileToProject("ui/package.blood", "Package {\n    name: \"ui.app\"\n}\n")
        assertEquals("ui.app", bloodNamespace(myFixture.addFileToProject("ui/a.blood", "").virtualFile.parent))
        val template = FileTemplateManager.getInstance(project).getInternalTemplate(NewBloodFileAction.TEMPLATE)
        assertEquals("blood", template.extension)
        assertEquals("namespace my_app", template.getText(mapOf("NAMESPACE" to "my_app")).trim())
        assertNotNull(ActionManager.getInstance().getAction("Bloodwing.NewFile"))
    }

    fun testBackspaceDeletesQuotePair() {
        myFixture.configureByText("a.blood", "f(\"<caret>\")")
        myFixture.performEditorAction(IdeActions.ACTION_EDITOR_BACKSPACE)
        myFixture.checkResult("f(<caret>)")
    }
}
