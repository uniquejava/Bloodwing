package io.github.uniquejava.bloodwing.ide.completion

import com.intellij.codeInsight.hints.declarative.impl.util.DeclarativeHintsDumpUtil
import com.intellij.codeInsight.hints.declarative.impl.views.TextInlayPresentationEntry
import com.intellij.codeInsight.lookup.Lookup
import com.intellij.codeInsight.lookup.LookupElementPresentation
import com.intellij.codeInsight.template.impl.TemplateManagerImpl
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.fixtures.CompletionAutoPopupTestCase

private const val prices = "pub service Prices default Prices.Fixed { fn cents(sku: str) -> u64; }\n"
private const val layers = "pub layer Prices.Fixed: Prices { fn cents(item: str) -> u64 { item.len() } }\n" +
    "pub layer Prices.Wrap: Prices needs { Prices } { fn cents(key: str) -> u64 { Prices.cents(key) } }\n"
private const val otherPrices = "namespace shop.invoice\nservice Prices { fn print() -> str; }\n"

class BloodCompletionTest : BasePlatformTestCase() {
    private val student = "struct Student { name: str, score: u64 = 0 }\n"

    private fun assertLocal(code: String, name: String, type: String?) {
        myFixture.configureByText("main.blood", code)
        val items = myFixture.completeBasic().orEmpty().filter { it.lookupString == name }
        if (type == null) assertEmpty(code, items)
        else {
            assertEquals(code, 1, items.size)
            val display = LookupElementPresentation()
            items.single().renderElement(display)
            assertEquals(code, type, display.typeText.orEmpty())
        }
        myFixture.lookup?.hideLookup(true)
    }

    fun testPatternLocalConditions() {
        val start = "fn f(scores: Map<str, u64>) { "
        val test = "scores.get_cloned(\"小夏\") is .Some(score)"
        for (body in listOf("if $test && <caret> > 0 {}", "if $test && score > 0 { if true { <caret> } }",
            "while $test { <caret> }", "if !($test) || <caret> > 0 {}")) {
            assertLocal("$start$body }", "score", "u64")
        }
        for (body in listOf("if <caret> is .Some(score) {}", "if scores is .Some(<caret>score) {}",
            "if $test {} else { <caret> }", "while $test {}\n<caret>", "if $test {}\n<caret>",
            "if $test || <caret> {}", "if $test || false { <caret> }", "if !($test) || true { <caret> }",
            "if $test && score > 0 {} }\nfn g() { <caret>", "if $test {} }\nnamespace next\nfn g() { <caret>")) {
            assertLocal("$start$body }", "score", null)
        }
        val outer = "fn f(x: Option<u64>, v: str) { if x is .Some(v) "
        assertLocal("$outer{ <caret> } }", "v", "u64")
        assertLocal("$outer{} else { <caret> } }", "v", "str")
        assertLocal("$outer{}\n<caret> }", "v", "str")
    }

    fun testPatternLocalBasicCompletion() {
        val start = "fn f(x: Option<u64>) { if x is .Some(mean) { "
        for (expr in listOf("\"平均分 \$me<caret>.\\n\"", "\"平均分 \${me<caret>}.\\n\"", "me<caret>")) {
            val code = "$start$expr } }"
            complete(code, "mean", code.replace("me<caret>", "mean<caret>"))
        }
        for (expr in listOf("\"平均分 me<caret>\"", "// me<caret>\n")) {
            assertEmpty(names("$start$expr } }"))
        }
    }

    fun testPatternLocalMatchArms() {
        val start = "fn f(r: Result<u64, str>) { match r { "
        val arms = ".Ok(v) if v > 0 => v,\nOk(other) => { other }\nResult.Err(reason) => reason"
        fun at(position: String) = start + arms.replace(position, "<caret>") + " } }"
        assertLocal(at("v > 0"), "v", "u64")
        assertLocal(at("v,"), "v", "u64")
        assertLocal(at("other "), "other", "u64")
        assertLocal(at("other "), "v", null)
        assertLocal(at(" reason"), "reason", "str")
        assertLocal(at(" reason"), "other", null)
        assertLocal("$start$arms }\n<caret> }", "reason", null)
        assertLocal("$start.Ok(first) => first\n.Err(<caret>err) => err } }", "first", null)
        assertLocal("$start.Ok(v) => <caret>", "v", "u64")
        assertLocal("$start.Ok(partial<caret>", "partial", null)
    }

    fun testPatternLocalLetElseAndDestructuring() {
        val start = "fn f(x: Option<str>) { "
        val statement = "let .Some(v) = x else { return }"
        assertLocal("$start$statement\n<caret> }", "v", "str")
        assertLocal("$start$statement; <caret> }", "v", "str")
        assertLocal(start + statement.replace("= x", "= <caret>") + " }", "v", null)
        assertLocal(start + statement.replace("return", "<caret>") + " }", "v", null)
        assertLocal("$start if true { $statement }\n<caret> }", "v", null)
        assertLocal("$start let Some(v) = x\nelse { <caret> } }", "v", null)
        assertLocal("$start let Option.Some(v) = x\nelse { return }\n<caret> }", "v", "str")
        assertLocal("$start let .Some(unfinished = x\n<caret> }", "unfinished", null)
        val row = student + "fn f(s: Student) { let Student { name, score: points } = s\n<caret> }"
        assertLocal(row, "name", "str")
        assertLocal(row, "points", "u64")
        assertLocal(row, "score", null)
        assertLocal(student + "fn f(s: Student) { let Student { name, .. } = s\n<caret> }", "name", "str")
    }

    fun testPatternLocalPayloads() {
        val header = "enum Event { A(u64), B(u64), C(str), Pair(u64, str), Note { tag: str, n: u64 } }\n"
        fun arm(pattern: String) = header + "fn f(e: Event) { match e { $pattern => <caret> } }"
        assertLocal(arm(".Pair(count, label)"), "label", "str")
        // The wildcard remains a keyword suggestion, never a value with the field's type.
        assertLocal(arm(".Pair(42, _)"), "_", "")
        assertLocal(arm(".Pair(42, _)"), "42", null)
        assertLocal(arm(".Note { tag: label, .. }"), "label", "str")
        assertLocal(arm(".Note { tag: label, .. }"), "tag", null)
        assertLocal(arm(".Note { tag, n: 2 }"), "tag", "str")
        assertLocal(arm(".A(v) | .B(v)"), "v", "u64")
        assertLocal(arm(".A(v) | .C(v)"), "v", null)
        assertLocal(arm(".A(v) | .B(other)"), "v", null)
        assertLocal(arm(".A(v)"), "A", null)
        assertLocal("fn f(x: Option<Option<u64>>) { if x is .Some(.Some(inner)) { <caret> } }", "inner", "u64")
        assertLocal("fn f(x: Option<str>) { if x is Option.Some { value: s } { <caret> } }", "s", "str")
        assertLocal("fn f() { if unknown() is .Some(item) { <caret> } }", "item", "")
        assertEmpty(names("fn f() { if unknown() is .Some(item) { item.<caret> } }"))
        assertLocal("fn f(x: Option<_>) { if x is .Some(item) { <caret> } }", "item", "")
    }

    fun testPatternLocalStopsBeforeUnfinishedSiblingArm() {
        val start = "fn f(r: Result<u64, str>) { match r { .Ok(first) => first"
        assertLocal("$start, .Err(<caret>", "first", null)
        assertLocal("$start\n.Err(<caret>", "first", null)
        assertLocal("$start\n.Err(error) => { <caret> } } }", "first", null)
        assertLocal("$start,\n<caret> } }", "first", null)
    }

    fun testPatternLocalGroupedConditions() {
        val prefix = "fn f(x: Option<u64>) { if "
        for (condition in listOf("(x is .Some(v) && v > 0)", "((x is .Some(v)))", "x is .Some(v) &&\nv > 0\n")) {
            assertLocal("$prefix$condition { <caret> } }", "v", "u64")
        }
        for (condition in listOf("check(x is .Some(v))", "(x is .Some(v) || true)", "!((x is .Some(v)))")) {
            assertLocal("$prefix$condition { <caret> } }", "v", null)
        }
    }

    fun testPatternLocalSharedConditionBoundary() {
        val start = "fn f(x: Option<u64>, y: Option<str>) { if (x is .Some(v) && y is .Some(w)) && "
        assertLocal("$start<caret> {}", "v", "u64")
        assertLocal("$start<caret> {}", "w", "str")
        assertLocal("$start true {}\n<caret> }", "x", "Option<u64>")
    }

    fun testPatternLocalGroupedPayloadsAndSignedLiterals() {
        val pair = "enum Event { Pair(i64, str) }\nfn f(e: Event) { match e { .Pair(-1, (label)) => <caret> } }"
        assertLocal(pair, "label", "str")
        val tuple = "fn f(x: Option<(u64, str)>) { if x is .Some((number, label)) { <caret> } }"
        assertLocal(tuple, "label", "str")
        assertLocal(tuple, "number", "u64")
    }

    fun testPatternLocalQualifiedPaths() {
        assertLocal("fn f(x: std.Option<u64>) { if x is std.Option.Some(v) { <caret> } }", "v", "u64")
        val start = "namespace shop\nenum Status { Paid(u64) }\nfn f(x: Status) { match x { "
        assertLocal("$start shop.Status.Paid(at) => <caret> } }", "at", "u64")
        assertLocal("$start other.Status.Paid(at) => <caret> } }", "at", "")
    }

    fun testPatternLocalContinuedExpressions() {
        val start = "fn f(x: Option<u64>) { "
        assertLocal("$start if (true || false) && x is .Some(v) { <caret> } }", "v", "u64")
        assertLocal("$start if (true || x is .Some(v)) { <caret> } }", "v", null)
        assertLocal("$start match x { .Some(v) => v\n + <caret>, .None => 0 } }", "v", "u64")
    }

    fun testPatternLocalMultilineInitializer() {
        val start = "fn f(x: Option<Option<u64>>, v: u64) { let .Some(v) = x\n ?? .Some("
        assertLocal("$start<caret>) else { return v }; v }", "v", "u64")
        assertLocal("${start}v) else { return <caret> }; v }", "v", "u64")
        assertLocal("${start}v) else { return v }; <caret> }", "v", "")
    }

    fun testPatternLocalMatchExpressions() {
        val prefix = "fn f(move x: Option<u64>) { "
        assertLocal("$prefix match move x { .Some(v) => <caret> } }", "v", "u64")
        assertLocal("$prefix match x { .Some(v) => if true { v }\nelse { <caret> }, .None => 0 } }", "v", "u64")
        assertLocal("$prefix match x { .Some(v) => v is 0 .None => <caret> } }", "v", null)
        val test = "if x is .Some(v) && match true { true => v > 0, _ => false }"
        assertLocal("$prefix $test { <caret> } }", "v", "u64")
        assertLocal("$prefix if !(x is .Some(v) && false) || <caret> {} }", "v", null)
    }

    fun testPatternLocalEndsAtNewArmPrefix() {
        val code = "fn f(x: Option<u64>) { match x { .Some(value) => value\n<caret>None => 0 } }"
        assertLocal(code, "value", null)
    }

    private fun assertTypeChoices(code: String) {
        val items = names(student + "enum Status { Open, Paid }\nfn label() -> str {}\n" + code)
        assertContainsElements(items, "str", "u64", "Vec", "Student", "Status")
        assertDoesntContain(items, "local", "label", "return", "let", "fn")
    }

    fun testBindingAndReturnTypes() {
        assertTypeChoices("fn f(local: str) { let x: <caret> = local }")
        assertTypeChoices("fn f() { let (a, b): <caret> = pair }")
        assertTypeChoices("const LIMIT: <caret> = 3")
        assertTypeChoices("fn f() -> // return type\n <caret>")
        assertTypeChoices("fn f(local: str, x: view <caret>) {}")
        assertTypeChoices("struct Row { pub name: <caret> }")
    }

    fun testDeclarationNamesAfterMultilineTypes() {
        val type = "scores: Map<str, Vec<u64>> // by name\n    "
        assertEquals(setOf("mut", "move"), names("fn f(${type}<caret>) {}"))
        assertEquals(setOf("pub", "priv"), names("struct Row { ${type}<caret> }"))
        assertEquals(setOf("pub", "priv"), names("struct Row<T> { values: Vec<T>\n <caret> }"))
        assertTypeChoices("fn f(scores: Map<Vec<str>, <caret>>) {}")
        assertTypeChoices("struct Row { grades: Map<str, <caret>> }")
    }

    fun testDeclarationModifiersDoNotReplaceTypeArguments() {
        assertTypeChoices("fn f(scores: Pair<str, <caret>>) {}")
        assertTypeChoices("fn f(scores: pkg.Pair<str, <caret>>) {}")
        assertTypeChoices("fn f(scores: Map<str, Pair<str, <caret>>>) {}")
        assertTypeChoices("fn f(scores: Triple<str, u64, <caret>>) {}")
        assertTypeChoices("fn f(x: u64 = make<str, <caret>>()) {}")
        assertTypeChoices("struct Row<T> { value: <caret> }")
        assertTypeChoices("struct Row { scores: Pair<str, <caret>> }")
        assertTypeChoices("fn f() { for score: <caret> in scores {} }")
        assertTypeChoices("fn f() { for (name, score): <caret> in pairs {} }")
        assertTypeChoices("fn f() { loop (score: <caret> = 0) {} }")
    }

    fun testDeclarationDefaultsAndArgumentsKeepExpressionChoices() {
        for (position in listOf(
            "struct Row { score: u64 = <caret> }",
            "fn f(score: u64 = <caret>) {}",
            "fn f(score: u64 = move <caret>) {}",
            "fn f(score: u64 = pick(1, <caret>)) {}",
            "fn f() { let score = <caret> }",
            "fn f() { for score in <caret> {} }",
            "fn f() { loop (score = <caret>) {} }",
            "fn f() { let pair = (1, <caret>) }",
        )) {
            val items = names("fn index_scores() {}\n" + position)
            assertTrue(position, "index_scores" in items)
        }
    }

    fun testDeclarationParametersAndFunctionPointerTypes() {
        assertEquals(setOf("mut", "move"), names("fn std.Box.new<T>(<caret>) {}"))
        assertTypeChoices("fn std.Box.new<T>(move value: <caret>) {}")
        val tuple = names(student + "fn f(callback: fn((u64, <caret>), u64) -> u64) {}")
        assertTrue("Student" in tuple)
    }

    fun testTypeNamesFromDeclarationsOnly() {
        val items = names(
            "type Score = u64\n// struct Fake {}\nfn f() { let type = \"enum Hidden {}\"\nlet x: <caret> }\n" + student
        )
        assertContainsElements(items, "Score", "Student", "buf", "simd")
        assertDoesntContain(items, "type", "Fake", "Hidden", "=", "f")
        assertFalse("score" in names("fn f(type: u64) { let value = type\nscore = 1\nlet x: <caret> }"))
    }

    fun testTypeInsertionPreservesSuffix() {
        for ((prefix, type) in listOf("st" to "str", "u6" to "u64", "Ve" to "Vec", "Stu" to "Student")) {
            val suffix = if (type == "Vec") "<Student>" else ""
            for (position in listOf("fn f() -> # { body() }", "fn f() { let x: # = value }", "fn f() -> Map<str, #> {}")) {
                val code = student + position.replace("#", "$prefix<caret>$suffix")
                complete(code, type, code.replace("$prefix<caret>", "$type<caret>"))
            }
        }
    }

    fun testKnownTypeArguments() {
        assertTypeChoices("fn f() { let xs: Vec<<caret>")
        assertTypeChoices("fn f() -> Map<str, // value\n Vec<<caret>>> {}")
        assertTypeChoices("fn f() { let xs: Map<Option<Vec<str>>, <caret>> = Map.new() }")
        assertTypeChoices("fn f() -> Map<[u8; 4], <caret>> {}")
        assertTypeChoices("fn f() -> Map<str\n <caret>> {}")
        assertTypeChoices("fn f(Vec: u64) { let xs: Vec<<caret>> = [] }")
        assertTypeChoices("fn f() { let x = Result<u64, <caret>>.Ok(7) }")
        assertTypeChoices("fn f() { \"\${show(Option<<caret>>.None)}\" }")
    }

    fun testComparisonsAndValuesKeepExpressions() {
        val header = student + "struct Row { Map: u64 }\nfn label() -> str {}\nfn f(local: u64, Vec: u64, row: Row) { "
        for (value in listOf(
            "let x = <caret>", "if local < <caret>", "if Vec < <caret>", "pick(local < 3, <caret>)",
            "if row.Map < <caret>", "pick(row.Map < local, <caret>)",
            "pick(value: <caret>)", "pick(Map<str, u64>.new(), <caret>)", "Student { name: <caret> }",
            "let s = \"Map<str, \"\n label(<caret>)", "\"\${local < <caret>}\"",
        )) {
            assertContainsElements(names(header + value + " }"), "local", "label", "return")
        }
    }

    fun testTopLevelVisibility() {
        val header = student + "const COUNT: u64 = 1\nfn label() { let local = 2 }\n"
        for (modifier in listOf("priv", "pub")) {
            val items = names(header + "$modifier // declaration\n <caret>")
            assertContainsElements(items, "fn", "struct", "enum", "const")
            assertDoesntContain(items, "Student", "COUNT", "local", "label", "str", "u64", "Vec", "if", "return")
            complete("$modifier st<caret> Record {}", "struct", "$modifier struct<caret> Record {}")
        }
        assertContainsElements(names("fn f(pub: str) { pub <caret> }"), "pub", "str", "return")
        assertEquals(setOf("pub", "priv"), names("struct Row { <caret> }"))
        assertEmpty(names("struct Row { pub <caret> }"))
        assertContainsElements(names("const X: u64 = pick(pub <caret>)"), "str", "u64")
        assertContainsElements(names("const X: u64 = pub <caret>"), "str", "u64")
    }

    private val required = "struct Student { name: str, score: u64, active: bool = true }\nfn f(name: str) { Student { "
    private val fill = "Fill required fields"

    fun testLineFieldsFollowTheNamespaceAtTheCaret() {
        val shop = "namespace shop\nstruct Line { qty: u64 }\n"
        val invoice = "namespace shop.invoice\nstruct Line { qty: str, amount: u64 }\nstruct Receipt {}\n"
        val use = "fn read(line: Line) { line.<caret> }\n"
        for (code in listOf(shop + use + invoice, invoice + shop + use,
            "namespace shop\n" + use + invoice + shop, shop + invoice + "namespace shop\n" + use)) {
            assertEquals(setOf("qty"), names(code))
            assertEquals(setOf("qty", fill), names(code.replace("line.<caret>", "Line { <caret> }")))
            val types = names(code.replace("line.<caret>", "let x: <caret>"))
            assertContainsElements(types, "Line")
            assertDoesntContain(types, "Receipt")
        }
        assertEquals(setOf("qty", "amount"), names(invoice + use + shop))
        assertEquals(setOf("qty", "amount", fill), names(invoice + "fn f() { Line { <caret> } }\n" + shop))
    }

    fun testFillRequiredFieldsWithTab() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
        val code = required + "<caret> } }"
        complete(code, fill, required + "name: <caret>, score:  } }")
        myFixture.type("name\t")
        myFixture.checkResult(required + "name: name, score: <caret> } }")
        myFixture.type("42\t")
        myFixture.checkResult(required + "name: name, score: 42<caret> } }")
    }

    fun testInvoiceTemplateUsesOnlyInvoiceFieldsInOrder() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
        val code = "namespace shop.invoice\nfn f() { Line { <caret> } }\n" +
            "struct Line { qty: str, amount: u64 }\nnamespace shop\nstruct Line { qty: u64 }"
        complete(code, fill, code.replace("<caret>", "qty: <caret>, amount: "))
        myFixture.type("\"2\"\t")
        myFixture.checkResult(code.replace("<caret>", "qty: \"2\", amount: <caret>"))
        myFixture.type("900\t")
        myFixture.checkResult(code.replace("<caret>", "qty: \"2\", amount: 900<caret>"))
    }

    fun testCreateStudentAndReadName() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
        val header = required.substringBefore("fn f(") +
            "fn f(name: str) { let xs: Vec<Student> = [Student { "
        complete(header + "<caret> }]\n}", fill, header + "name: <caret>, score:  }]\n}")
        myFixture.type("name\t42\t")
        myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.textLength - 1)
        myFixture.type("xs[0].")
        val items = myFixture.completeBasic()
        myFixture.lookup.currentItem = items.first { it.lookupString == "name" }
        myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)
        myFixture.checkResult(header + "name: name, score: 42 }]\nxs[0].name<caret>}")
    }

    fun testFillAroundExistingFields() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
        for (value in listOf("name", "name: pick(Pair { a: 1, b: 2 })")) {
            val code = required + "$value, <caret>, active: false } }"
            complete(code, fill, code.replace("<caret>", "score: <caret>"))
            myFixture.type("7\t")
            myFixture.checkResult(code.replace("<caret>", "score: 7<caret>"))
        }
        val before = required + "<caret> name: \"Ada\" } }"
        complete(before, fill, before.replace("<caret>", "score: <caret>,"))
    }

    fun testFillMultilineKeepsCommentsAndIndentation() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
        val code = required + "\n  // details\n  <caret>\n  active: false\n} }"
        complete(code, fill, code.replace("<caret>", "name: <caret>,\n  score: "))
        myFixture.type("name\t")
        myFixture.checkResult(code.replace("<caret>", "name: name,\n  score: <caret>"))
        myFixture.type("9\t")
        myFixture.checkResult(code.replace("<caret>", "name: name,\n  score: 9<caret>"))
    }

    fun testFillSkipsArrayDefaultsAndPatterns() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
        val header = "struct Row { id: u64, counts: [u64; 2] = [1, 2] }\nfn f(row: Row) { "
        val code = header + "Row { <caret> } }"
        complete(code, fill, code.replace("<caret>", "id: <caret>"))
        myFixture.type("5\t")
        assertFalse(fill in names(header + "match row { Row { <caret> } => 0 } }"))
        assertFalse(fill in names(header + "match row { Row { <caret> } if true => 0 } }"))
    }

    fun testFillOnlyInEmptyFieldPositions() {
        for (body in listOf("name, score: 7, <caret>", "name: <caret>", "<caret>, ..base", "..base, <caret>",
            "name: pick(<caret>)", "name: \"<caret>\"", "// <caret>\n")) {
            assertFalse(body, fill in names(required + body + " } }"))
        }
        assertFalse(fill in names("fn f() { Unknown { <caret> } }"))
        val code = required + "n<caret> } }"
        complete(code, "name", code.replace("n<caret>", "name: <caret>"))
    }

    fun testInitializerFieldsAndTypes() {
        myFixture.configureByText("main.blood", student + "fn f() { let xs = [Student{<caret>}] }")
        val fields = myFixture.completeBasic().associate { item ->
            val presentation = LookupElementPresentation()
            item.renderElement(presentation)
            item.lookupString to presentation.typeText
        }
        assertEquals(mapOf("name" to "str", "score" to "u64", fill to ""), fields)
    }

    fun testRemainingFieldsOnBothSides() {
        val code = """
            struct Row { id: u64, name: str, score: u64 = 0, active: bool }
            fn f(active: bool) { Row { id: pick(1, 2), <caret>, active } }
        """.trimIndent()
        assertEquals(setOf("name", "score", fill), names(code))
    }

    fun testTabForRemainingDefaultField() {
        val code = student + "fn f(name: str) { Student { name, <caret> } }"
        myFixture.configureByText("main.blood", code)
        assertEquals(listOf("score"), myFixture.completeBasic().orEmpty().map { it.lookupString })
        myFixture.finishLookup(Lookup.REPLACE_SELECT_CHAR)
        myFixture.checkResult(code.replace("<caret>", "score: <caret>"))
    }

    fun testAcceptingWithColonAtEndOfFile() {
        val code = student + "fn f() { Student { <caret>"
        myFixture.configureByText("main.blood", code)
        val items = myFixture.completeBasic()
        myFixture.lookup.currentItem = items.first { it.lookupString == "name" }
        myFixture.finishLookup(':')
        myFixture.checkResult(code.replace("<caret>", "name: <caret>"))
    }

    fun testEditingFieldKeepsExistingValue() {
        val code = student + "fn f() { Student { n<caret>ame :  \"Ada\", score: 7 } }"
        complete(code, "name", code.replace("n<caret>ame :  ", "name :  <caret>"))
    }

    fun testExistingSeparatorWithComments() {
        val code = student + "fn f() { Student { n<caret> // label\n : // value\n \"Ada\" } }"
        complete(code, "name", code.replace("n<caret>", "name").replace("\"Ada\"", "<caret>\"Ada\""))
    }

    fun testNewlineFieldsAroundEmptyLine() {
        val code = """
            struct Row { id: u64, name: str, score: u64 = 0, active: bool }
            fn f(active: bool) {
                Row {
                    id: 1 // ignore }, name:
                    <caret>
                    active
                }
            }
        """.trimIndent()
        assertEquals(setOf("name", "score", fill), names(code))
    }

    fun testNewlineAfterFallibleFieldValue() {
        val code = student + "fn f() { Student { name: get_name()?\n    <caret>\n} }"
        assertEquals(setOf("score"), names(code))
    }

    fun testOnlyKnownInitializersNarrowCompletion() {
        for (code in listOf(
            student + "fn f() -> Student { <caret> }",
            student + "fn f() { other.Student { <caret> } }",
            student + "fn f() { Unknown { <caret> } }",
            student + "fn f(Student: bool) { if Student { <caret> } }",
            student + "fn f(good: bool, Student: bool) { if good && Student { <caret> } }",
        )) {
            val items = names(code)
            assertTrue(code, "let" in items)
            assertFalse(code, "score" in items)
        }
    }

    fun testNestedInitializersAndDefaults() {
        val header = student +
            "struct Team { lead: Student = Student { name: \"Ada\" }, title: str, score: u64 }\nfn f() { Team { "
        assertEquals(setOf("name", "score", fill), names(header + "lead: Student { <caret>"))
        assertEquals(setOf("title", "score", fill), names(header + "lead: Student { name: \"A, B\", score: 7 }, <caret> } }"))
        assertEquals(setOf("lead", "title", "score", fill), names(header + "<caret> } }"))
    }

    fun testInitializerValuesKeepOrdinaryCompletion() {
        val header = student + "fn label() -> str {}\nfn f(s: Student) { let local = 1\n Student { name: "
        for (value in listOf("<caret>", "\n<caret>", "move\n<caret>", "pick(1, <caret>)", "\"\${<caret>}\"")) {
            assertContainsElements(names(header + value + " } }"), "s", "local", "label")
        }
        assertContainsElements(names(header + "s.name.<caret> } }"), "trim", "clone")
    }

    fun testNoFieldInsertionInCommentsOrLiteralText() {
        // IntelliJ can still offer plain words from the file in comments.
        for (line in listOf("// Student { n<caret>", "\"Student { n<caret>\"")) {
            myFixture.configureByText("main.blood", student + "fn f() { " + line)
            val items = myFixture.completeBasic().orEmpty()
            val name = items.find { it.lookupString == "name" }
            if (name != null) {
                myFixture.lookup.currentItem = name
                myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)
            }
            assertFalse(myFixture.editor.document.text.substringAfter("fn f()").contains("name:"))
        }
    }

    fun testInitializerInsideInterpolation() {
        val code = student + "fn f() { \"\${show(Student { <caret> })}\" }"
        assertEquals(setOf("name", "score", fill), names(code))
    }

    fun testCommasInsideValuesDoNotConsumeFields() {
        val code = student + "fn f() { Student { name: join(\"A, score\", score), <caret>"
        assertEquals(setOf("score"), names(code))
    }

    fun testTypeArgumentCommaIsNotAFieldSeparator() {
        val code = "struct Row { result: Result<u64, bool>, score: u64 }\n" +
            "fn f() { Row { result: Result<u64, <caret>bool>.Ok(7), score: 2 } }"
        assertContainsElements(names(code), "bool")
    }

    private fun complete(code: String, name: String, expected: String) {
        myFixture.configureByText("main.blood", code)
        val list = myFixture.completeBasic()
        if (list != null) {
            myFixture.lookup.currentItem = list.first { it.lookupString == name }
            myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)
        }
        myFixture.checkResult(expected)
    }

    fun testLeadingDotResultReturn() {
        val code = "fn parse() -> std.Result<Vec<u64>, str> fails { Missing } { return .<caret> }"
        assertEquals(setOf("Ok", "Err"), names(code))
        complete(code, "Ok", code.replace("<caret>", "Ok(<caret>)"))
        val withArgument = code.replace("<caret>", "Er<caret>(\"bad\")")
        complete(withArgument, "Err", withArgument.replace("Er<caret>(", "Err(<caret>"))
    }

    fun testLeadingDotTypedInitializer() {
        val code = "fn f() -> Result<u64, str> { let n: Option<Vec<u64>> = .<caret>\n .Ok(1) }"
        assertEquals(setOf("Some", "None"), names(code))
        complete(code, "None", code.replace("<caret>", "None<caret>"))
        assertEquals(setOf("Ok", "Err"), names("fn f() { let r: std.Result<Map<str, u64>, E> = .<caret> }"))
        assertEmpty(names("fn f() -> Option<u64> { let n = .<caret> }"))
    }

    fun testLeadingDotIsPattern() {
        val code = "fn f(r: Result<str, E>) -> Option<str> { if r is .<caret> { return .None } }"
        assertEquals(setOf("Ok", "Err"), names(code))
        complete(code, "Err", code.replace("<caret>", "Err(<caret>)"))
        val inferred = "fn f(xs: Vec<str>) -> bool { let x = xs.get_cloned(0)\n x is .<caret> }"
        assertEquals(setOf("Some", "None"), names(inferred))
        assertEmpty(names("fn f() -> Option<u64> { if unknown is .<caret> {} }"))
        assertContainsElements(names("fn f(is: Option<u64>) { is.<caret> }"), "is_some", "is_none")
    }

    fun testLeadingDotFunctionTail() {
        val code = "fn f() -> Option<u64> { if true { return .Some(1) }\n .<caret> }"
        assertEquals(setOf("Some", "None"), names(code))
        complete(code, "None", code.replace("<caret>", "None<caret>"))
        val method = "fn Row.get(r: Row) -> Result<u64, E> { .<caret> }"
        assertEquals(setOf("Ok", "Err"), names(method))
        complete(method.replace("<caret>", "O<caret>(5)"), "Ok", method.replace("<caret>", "Ok(<caret>5)"))
        assertEmpty(names("fn f() -> Option<u64> { .<caret>\n return .None }"))
        assertEmpty(names("fn f() -> Option<u64> { consume(.<caret>) }"))
        assertEmpty(names("fn f() -> Option<u64> { if true { .<caret> }\n .None }"))
        assertContainsElements(names("fn f(xs: Vec<str>) -> Option<str> { xs.<caret> }"), "get_cloned")
    }

    fun testLeadingDotPreservesMultilineMemberChains() {
        for (type in listOf("u64", "Option<str>")) {
            val code = "fn f(xs: Vec<str>) -> $type { xs\n .<caret> }"
            assertContainsElements(names(code), "get_cloned", "len")
        }
    }

    private val status = "enum Status { Open\n Paid { at: u64 } }\n"

    fun testCustomEnumInTypedExpressionsAndPatterns() {
        val variants = setOf("Open", "Paid")
        val local = status + "fn f() { let s: Status = .<caret> }"
        assertEquals(variants, names(local))
        complete(local, "Open", local.replace("<caret>", "Open<caret>"))
        val tail = status + "fn f() -> Status { if ready { return .Open }\n .<caret> }"
        assertEquals(variants, names(tail))
        complete(tail, "Paid", tail.replace("<caret>", "Paid(<caret>)"))
        assertEquals(variants, names(status + "fn f() -> Status { return .<caret> }"))
        val pattern = status + "fn f(s: Status) -> bool { s is .Pa<caret>id(7) }"
        complete(pattern, "Paid", pattern.replace("Pa<caret>id(", "Paid(<caret>"))
    }

    fun testCustomEnumKeepsNamedArgumentsAndBindings() {
        val expression = status + "fn f() -> Status { .Pa<caret>id { at: 7 } }"
        complete(expression, "Paid", expression.replace("Pa<caret>id { ", "Paid { <caret>"))
        val pattern = status + "fn f(s: Status) { match s { .Pa<caret>id { at } => at } }"
        complete(pattern, "Paid", pattern.replace("Pa<caret>id { ", "Paid { <caret>"))
        val condition = status + "fn f(s: Status) { if s is .Pa<caret> { return } }"
        complete(condition, "Paid", condition.replace("Pa<caret>", "Paid(<caret>)"))
        val pair = condition.replace("at: u64", "at: u64, by: str")
        complete(pair, "Paid", pair.replace("Pa<caret>", "Paid { <caret> }"))
    }

    fun testCustomEnumMatchFiltersOnlyUnrestrictedPayloads() {
        val header = "enum Status { Open, Paid { at: u64 }, Closed }\nfn f(s: Status) { match s { "
        fun choices(arms: String) = names(header + arms + " } }")
        val all = setOf("Open", "Paid", "Closed")
        val remaining = all - "Paid"
        assertEquals(remaining, choices(".Paid(_) => 1, .<caret>"))
        assertEquals(remaining, choices(".Paid(_at) => 1, .<caret>"))
        assertEquals(remaining, names("const mark: u64 = 7\n" + header + ".Paid(mark) => mark, .<caret> } }"))
        assertEquals(remaining, choices(".<caret>Open => 0\n .Paid(at) => at"))
        assertEquals(all, choices(".Paid(7) => 1, .Paid(at) if at > 5 => 2, .<caret>"))
        assertEquals(all, choices(".Paid(true) => 1, .Paid(MAX) => 2, .Paid(.Some(_)) => 3, .<caret>"))
        assertEquals(all, choices("// .Open => 0\n .Paid(3) => match s { .Closed => 0, .Paid(_) => 1 }\n .<caret>"))
        assertEquals(all, choices(".Open if ready => 0, .<caret>Paid(at) => at"))
    }

    fun testCustomEnumMatchRecognizesBareQualifiedAndNamedPatterns() {
        val header = "enum State { Open, Paid { at: u64 }, Pair { a: u64, b: u64 } }\nfn f(s: State) { match s { "
        fun choices(arm: String) = names(header + arm + " => 0, .<caret> } }")
        assertEquals(setOf("Paid", "Pair"), choices("Open"))
        for (pattern in listOf("State.Paid(at)", "Paid(_)", ".Paid { at }", ".Paid { at: _ }")) {
            assertEquals(pattern, setOf("Open", "Pair"), choices(pattern))
        }
        for (pattern in listOf(".Pair { a, b }", ".Pair { b: value, .. }", "State.Pair { .. }")) {
            assertEquals(pattern, setOf("Open", "Paid"), choices(pattern))
        }
        for (pattern in listOf(".Pair { a: 7, b }", ".Pair { b }", ".Pair { a, b } if a > 0", "Other.Open")) {
            assertEquals(pattern, setOf("Open", "Paid", "Pair"), choices(pattern))
        }
    }

    fun testCustomEnumRequiresAnUnambiguousType() {
        val code = status + "struct Line { status: Status }\nfn f(l: Line, status: Status) { "
        for (subject in listOf("missing", "missing.status", "l.missing", "unknown(status)", "l.status == status")) {
            assertEmpty(names(code + "match $subject { .<caret> } }"))
        }
        assertEmpty(names(code + "other.Line { status: .<caret> } }"))
        assertEmpty(names(code + "Unknown { status: .<caret> } }"))
        assertEmpty(names(code + "let s: other.Status = .<caret> }"))
        assertEquals(setOf("status"), names(code + "match l.status { .Open => l.<caret> } }"))
        assertEquals(setOf("Open", "Paid"), names(code + "match (l.status) { .<caret> } }"))
    }

    fun testCustomEnumArmDoesNotBorrowMembersFromThePreviousBody() {
        val header = status + "fn f(s: Status, label: str) -> str { match s { .Open => label\n "
        assertEquals(setOf("Paid"), names(header + ".<caret> } }"))
        assertEquals(setOf("Paid"), names(header + ".<caret>Paid(at) => \"paid\" } }"))
        val chain = names(header + ".<caret>trim()\n .Paid(7) => \"paid\" } }")
        assertContainsElements(chain, "trim")
        assertDoesntContain(chain, "Paid")
    }

    fun testCustomEnumShadowingLeavesExplicitStandardPathsAvailable() {
        val custom = "enum Option { Empty, Full(u64) }\nenum Result { Won, Lost }\n"
        assertEquals(setOf("Empty", "Full"), names(custom + "fn f() -> Option { .<caret> }"))
        assertEmpty(names(custom + "fn f() -> Option<u64> { .<caret> }"))
        assertEquals(setOf("Some", "None"), names(custom + "fn f() -> std.Option<u64> { .<caret> }"))
        assertEquals(setOf("Ok", "Err"), names(custom + "fn f() -> std.Result<u64, E> { .<caret> }"))
    }

    fun testLeadingDotOnlyForStandardEnums() {
        val custom = "enum Option<T> { Empty, Value(T) }\n"
        assertEmpty(names(custom + "fn f() -> Option<u64> { return .<caret> }"))
        assertEquals(setOf("Some", "None"), names(custom + "fn f() -> std.Option<u64> { .<caret> }"))
        for (type in listOf("other.Result<u64, str>", "Color", "Vec<Option<u64>>", "Option", "Result<u64>")) {
            assertEmpty(names("fn f() -> $type { return .<caret> }"))
        }
    }

    fun testLeadingDotPatternUsesWholeSubject() {
        val code = "fn f(xs: Vec<u64>) -> bool { xs.get_cloned(0) is .<caret> }"
        assertEquals(setOf("Some", "None"), names(code))
        val header = "struct Row { value: Result<u64, E> }\nfn f(row: Row, value: Option<u64>) -> bool { "
        assertEquals(setOf("Ok", "Err"), names(header + "row.value is .<caret> }"))
        assertEmpty(names(header + "other.value is .<caret> }"))
    }

    fun testLeadingDotResultWithUnitPayload() {
        val code = "fn f() -> Result<(), str> { .<caret> }"
        assertEquals(setOf("Ok", "Err"), names(code))
        complete(code, "Ok", code.replace("<caret>", "Ok(<caret>)"))
    }

    fun testLeadingDotGenericFunctionBody() {
        val code = "fn wrap<T>(move value: T) -> Option<T> { .<caret> }"
        assertEquals(setOf("Some", "None"), names(code))
        val bounded = "fn attempt<T: Copy, E>(value: T) -> Result<T, E> { return .<caret> }"
        assertEquals(setOf("Ok", "Err"), names(bounded))
        assertContainsElements(names("fn f<T>(label: str, value: T) { label.<caret> }"), "trim")
    }

    fun testLeadingDotGroupedSubject() {
        val header = "fn f(x: Option<u64>) -> bool { "
        assertEquals(setOf("Some", "None"), names(header + "(x) is .<caret> }"))
        assertEquals(setOf("Some", "None"), names(header + "if (x) is .<caret> {} }"))
        assertEmpty(names(header + "unknown(x) is .<caret> }"))
    }

    fun testLeadingDotTypedPatternInitializer() {
        val code = "fn f() { let assert .Some(n): Option<u64> = .<caret> }"
        assertEquals(setOf("Some", "None"), names(code))
    }

    fun testLeadingDotUnitTypeParsingPreservesComparisonArguments() {
        val code = "fn choose(a: bool, b: bool) -> Option<u64> { .None }\n" +
            "fn f(left: u64, other: u64, right: u64) { choose(left < (right), other > (right)).<caret> }"
        assertContainsElements(names(code), "is_some", "is_none")
    }

    fun testLeadingDotAcceptInsideVariantName() {
        val code = "fn f() -> Option<u64> { return .So<caret>me(1) }"
        complete(code, "Some", "fn f() -> Option<u64> { return .Some(<caret>1) }")
        val none = "fn f() -> Option<u64> { .N<caret>one }"
        complete(none, "None", "fn f() -> Option<u64> { .None<caret> }")
    }

    fun testLeadingDotUppercaseStartsNewValue() {
        val code = "struct Row { Number: u64 }\nfn f(row: Row) -> Option<u64> { row\n .N<caret> }"
        myFixture.configureByText("main.blood", code)
        val choices = myFixture.completeBasic()
        if (choices == null) myFixture.checkResult(code.replace("N<caret>", "None<caret>"))
        else assertEquals(listOf("None"), choices.map { it.lookupString })
    }

    fun testLeadingDotReturnStaysInsideClosure() {
        val header = "fn wrap() -> Option<u64> { "
        val typed = "let work: fn() -> Result<u64, str> = { () -> Result<u64, str> => return .<caret> }"
        assertEquals(setOf("Ok", "Err"), names(header + typed + "\n .None }"))
        assertEmpty(names(header + "xs.filter { x => return .<caret> }\n .None }"))
        assertEmpty(names(header + "retry() { return .<caret> }\n .None }"))
        assertEquals(setOf("Some", "None"), names(header + "if ready() { return .<caret> }\n .None }"))
    }

    fun testGrades() {
        val code = "priv fn average(classroom: Vec<Student>) -> Option<u64> { if classroom.is<caret> { return .None } }"
        complete(code, "is_empty", code.replace("is<caret>", "is_empty()<caret>"))
    }

    fun testExistingParens() {
        val code = "fn f(xs: Vec<u64>) { xs.le<caret>() }"
        complete(code, "len", code.replace("le<caret>()", "len()<caret>"))
    }

    fun testCollectionSignatures() {
        val header = student + "fn f(xs: Vec<Student>, scores: Map<str, u64>, tags: Set<str>, " +
            "groups: Map<str, Vec<Student>>, words: Vec<str>, " +
            "nested: Map<V, Map<str, Ticket>>, partial: Map<str, _>, unknown: Vec) { "
        fun signatures(receiver: String): Map<String, Pair<String?, String?>> {
            myFixture.configureByText("main.blood", header + "$receiver.<caret> }")
            return myFixture.completeBasic().associate { item ->
                val display = LookupElementPresentation()
                item.renderElement(display)
                item.lookupString to (display.tailText to display.typeText)
            }
        }
        val xs = signatures("xs")
        assertEquals("(move x: Student)", xs["push"]?.first)
        assertEquals("(x: Student)" to "bool", xs["contains"])
        assertEquals("(i: u64)" to "Option<Student>", xs["get_cloned"])
        assertEquals("Student fails { NotFound }", xs["get"]?.second)
        val scores = signatures("scores")
        assertEquals("(move k: str, move v: u64)", scores["insert"]?.first)
        assertEquals("(k: str)" to "Option<u64>", scores["get_cloned"])
        assertEquals("(x: str)" to "bool", signatures("tags")["contains"])
        assertEquals("Option<Vec<Student>>", signatures("groups")["get_cloned"]?.second)
        assertEquals("(move k: V, move v: Map<str, Ticket>)", signatures("nested")["insert"]?.first)
        assertEquals("(move k: str, move v: V)", signatures("partial")["insert"]?.first)
        assertEquals("Vec<str>", signatures("scores")["keys"]?.second)
        assertEquals("(move x: str)", signatures("words")["push"]?.first)
        assertEquals("(move x: T)", signatures("unknown")["push"]?.first)
        val code = header + "xs.pu<caret> }"
        complete(code, "push", code.replace("pu<caret>", "push(<caret>)"))
    }

    fun testInferredMap() {
        val code = "fn f() needs { Prices } { let scores = index_scores(xs)\n scores.in<caret> }\nfn index_scores(xs: Vec<Student>) -> Map<str, u64> {}"
        complete(code, "insert", code.replace("in<caret>", "insert(<caret>)"))
    }

    private fun names(code: String): Set<String> {
        myFixture.configureByText("main.blood", code)
        return myFixture.completeBasic().orEmpty().map { it.lookupString }.toSet()
    }

    fun testServiceAndFreeFunctionHaveIndependentSignatures() {
        val header = "namespace shop\n$prices$layers"
        val call = "fn price() needs { Prices } { <caret> }\n"
        val other = otherPrices + "fn cents(flag: bool) -> bool {}\n"
        assertDoesntContain(names(header + call + other), "cents", "print")
        val code = "namespace shop\npriv fn cents(count: u64) -> str {}\n" + header + call + other
        for ((prefix, signature) in listOf("" to ("(count: u64)" to "str"), "Prices." to ("(sku: str)" to "u64"))) {
            myFixture.configureByText("shop.blood", code.replace("<caret>", "$prefix<caret>"))
            val items = myFixture.completeBasic()
            if (prefix.isNotEmpty()) assertEquals(listOf("cents"), items.map { it.lookupString })
            val display = LookupElementPresentation()
            items.single { it.lookupString == "cents" }.renderElement(display)
            assertEquals(signature, display.tailText to display.typeText)
        }
        for (body in listOf("// Prices.<caret>\n", "\"Prices.<caret>\"")) {
            assertDoesntContain(names(header + call.replace("<caret>", body)), "cents")
        }
        val hole = code.replace("<caret>", "\"\${Prices.ce<caret>(\"tea\")}\"")
        complete(hole, "cents", hole.replace("ce<caret>(", "cents(<caret>"))
    }

    fun testAmbiguousAndUnfinishedReceiversDoNotBorrowFields() {
        val shop = "namespace shop\nstruct Line { qty: u64 }\n"
        val conflict = shop + "namespace shop\nstruct Line { amount: str }\n"
        for (code in listOf(
            conflict + "fn f(x: Line) { x.<caret> }",
            conflict + "fn f() { Line { <caret> } }",
            shop + "fn f(x: remote.Line) { x.<caret> }",
            shop + "fn f(x: Line<) { x.<caret> }",
            shop + "fn f() { let x = Line { qty: 2\n x.<caret> }",
            shop + "fn f() { let x = other.Line { qty: 2 }\n x.<caret> }",
            shop + "fn f() { let x = Line { qty: 2 }\n let y = x.\n y.<caret> }",
        )) {
            assertDoesntContain(names(code), "qty", "amount", fill)
        }
    }

    fun testNamespaceAppliesToMethodsAndEffectLists() {
        val code = """
            namespace shop
            fn f(line: Line) needs { Prices } { line.<caret> }
            namespace shop.invoice
            service Prices { fn print() -> str; }
            service Invoice {}
            bundle Billing = { Invoice }
            struct Line { amount: str }
            fn Line.print(line: Line) -> str {}
            namespace shop
            struct Line { qty: u64 }
            fn Line.total(line: Line) -> u64 {}
            service Prices { fn cents(sku: str) -> u64; }
            bundle Cart = { Prices }
        """.trimIndent()
        assertEquals(setOf("qty", "total"), names(code))
        assertEquals(setOf("total"), names(code.replace("line.", "Line.")))
        myFixture.configureByText("shop.blood", code.replace("Prices } { line.<caret>", "<caret> } {"))
        val services = myFixture.completeBasic().map { it.lookupString }
        assertEquals(1, services.count { it == "Prices" })
        assertContainsElements(services, "Cart", "std.sys.Stdio")
        assertDoesntContain(services, "Billing", "Invoice", "Line")
    }

    fun testEffectListsExcludeServiceCalls() {
        for (clause in listOf("needs", "fails")) {
            assertDoesntContain(names(prices + "fn f() $clause { Prices.<caret> } {}"), "cents")
        }
    }

    fun testBindingsShadowOnlyAfterTheirInitializerAndInsideTheirBlock() {
        val header = prices + "struct Line { qty: str }\nfn f(line: Line) needs { Prices } { "
        val local = "if true { let line = line.qty\nlet Prices = line\n"
        assertEquals(setOf("qty"), names(header + "if true { let line = line.<caret> } }"))
        assertContainsElements(names(header + local + "Prices.<caret> } }"), "trim", "len")
        assertDoesntContain(names(header + local + "Prices.<caret> } }"), "cents")
        assertEquals(setOf("cents"), names(header + local + "} Prices.<caret> }"))
        assertEquals(setOf("qty"), names(header + local + "} line.<caret> }"))
        assertEquals(setOf("qty"), names(prices + "struct Line { qty: str }\nfn f(Prices: Line) { Prices.<caret> }"))
        assertEquals(setOf("cents"), names(header + "let Prices = Prices.<caret> }"))
    }

    fun testOuterNameRemainsVisibleInMultilineArguments() {
        val code = "struct Line { qty: str }\nfn read_qty(qty: str) -> str {}\n" +
            "fn f(line: Line) { let line = read_qty(\n    line.<caret>\n)\nline.trim() }"
        assertEquals(setOf("qty"), names(code))
        val after = code.replace("line.<caret>", "line.qty").replace("trim()", "<caret>")
        assertContainsElements(names(after), "trim", "len")
    }

    fun testReopenedNamespaceKeepsItsOwnConstants() {
        val code = """
            namespace shop
            priv const ITEM: str = "tea"
            namespace shop.invoice
            priv const ITEM: u64 = 7
            namespace shop
            fn f() { let label = ITEM
                label.<caret> }
        """.trimIndent()
        assertContainsElements(names(code), "trim", "len")
        val forward = code.replace("let label = ITEM", "let label = UNIT") + "\npriv const UNIT: str = \"mug\""
        assertContainsElements(names(forward), "trim", "len")
    }

    fun testKeywordPathSegmentsDoNotIntroduceDeclarations() {
        for (part in listOf("namespace", "test")) {
            val code = "namespace shop.$part\nstruct Line { qty: u64 }\n" +
                "namespace shop.r#$part\nfn read(line: Line) { line.<caret> }"
            assertEquals(setOf("qty"), names(code))
        }
        val header = "service Prices default Prices.layer { fn cents(sku: str) -> u64; }\n"
        assertEquals(setOf("cents"), names(header + "fn f() needs { Prices } { Prices.<caret> }"))
    }

    fun testMethodReceiver() {
        val code = """
            struct Line { qty: u64 }
            fn Line.new() -> Line { Line { qty: 1 } }
            fn Line.total(l: Line) -> u64 needs { Prices } { l.qty }
            fn f() { let line = Line.new()
                line.to<caret> }
        """.trimIndent()
        complete(code, "total", code.replace("to<caret>", "total()<caret>"))
        val members = names(code.replace("to<caret>", "<caret>"))
        assertContainsElements(members, "qty", "total")
        assertFalse("new" in members)
    }

    fun testNestedCallsAndMethodResults() {
        val header = student + """
            fn Student.new() -> Student {}
            fn Student.label(s: Student, prefix: str) -> str {}
            fn pick(i: u64) -> Student {}
            fn f() {
        """.trimIndent()
        val call = "pick(index(ids[0], \")\") // )\n)"
        assertEquals(setOf("name", "score", "label"), names(header + "$call.<caret> }"))
        assertContainsElements(names(header + "\"\${Student.new().label(\"x\").<caret>}\" }"), "trim", "len")
        val code = header + "$call.la<caret>(\"x\") }"
        complete(code, "label", code.replace("la<caret>(", "label(<caret>"))
    }

    fun testUnresolvedCallsDoNotBorrowMembers() {
        val header = student + "fn first() -> Student {}\nfn remote() -> other.Student {}\nfn noop() {}\nfn f(s: Student) { "
        for (value in listOf("unknown()", "remote()", "noop()", "s.unknown()", "s.name()", "s.name.trim",
            "first(", "first([0)", "first([0))", "first())", "other.first()", "let first = s\nfirst()")) {
            assertDoesntContain(names(header + value + ".<caret> }"), "name", "score", "trim", "len")
        }
    }

    fun testIndexedFieldChain() {
        val header = student + "fn f(classroom: Vec<Student>) { let i: u64 = 0\n"
        assertEquals(setOf("name", "score"), names(header + "classroom[i].<caret> }"))
        assertContainsElements(names(header + "classroom[i].name.<caret> }"), "trim", "len")
        for (parens in listOf("", "()")) {
            val code = header + "classroom[i].name.tr<caret>$parens }"
            complete(code, "trim", header + "classroom[i].name.trim()<caret> }")
        }
    }

    fun testIndexedElementBindingAndShadowing() {
        val header = student + "fn f(classroom: Vec<Student>, i: u64) { let first = classroom[i]\n"
        val shadow = "{ let first = \"other\"\n"
        assertEquals(setOf("name", "score"), names(header + "first.<caret> }"))
        assertContainsElements(names(header + shadow + "first.<caret> } }"), "trim", "len")
        assertEquals(setOf("name", "score"), names(header + shadow + "} first.<caret> }"))
        assertContainsElements(names(header + "classroom.<caret> }"), "push", "len")
    }

    fun testIndexedElementInInterpolationAndNestedIndex() {
        val header = student + "fn f(classroom: Vec<Student>, ids: Vec<u64>) { "
        val access = "classroom[pick(ids[0], \"]\") // ]\n].<caret>"
        assertEquals(setOf("name", "score"), names(header + "\"\${$access}\" }"))
        for (literal in listOf("// classroom[0].<caret>", "\"classroom[0].<caret>\"")) {
            assertDoesntContain(names(header + literal + "\n}"), "name", "score")
        }
    }

    fun testIndexedBindingRequiresCompleteAccess() {
        val header = student + "fn f(classroom: Vec<Student>) { let x = "
        for (value in listOf("classroom[0", "classroom[]", "classroom[(0]]", "classroom[0].score", "classroom[0] == other")) {
            val items = names(header + value + "\n x.<caret> }")
            assertDoesntContain(items, "name", "score", "push", "len")
        }
    }

    fun testIndexedReceiverMustBeAKnownVecAccess() {
        val header = student + "fn f(classroom: Vec<Student>, group: Set<Student>, xs: Vec<Unknown>) { "
        for (value in listOf(
            "classroom[0", "classroom[]", "classroom[[0)]", "classroom\n[0]", "other.classroom[0]", "[classroom]",
            "xs[0]", "missing[0]", "group[0]", "classroom[0..1]", "classroom[0, 1]",
        )) {
            val items = names(header + value + ".<caret> }")
            assertDoesntContain(items, "name", "score", "push", "len")
        }
    }

    fun testIndexedQualifiedTypes() {
        fun membersOf(type: String) = names(student + "fn f(xs: $type) { xs[0].<caret> }")
        assertDoesntContain(membersOf("other.Vec<Student>"), "name", "score")
        assertDoesntContain(membersOf("Vec<other.Student>"), "name", "score")
        assertEquals(setOf("name", "score"), membersOf("std.Vec<view Student>"))
        assertContainsElements(membersOf("Vec<view str>"), "trim", "len")
    }

    fun testLoopFields() {
        val code = "struct Student { name: str, score: u64 }\nfn f(xs: Vec<Student>) { for student in xs { student.<caret> } }"
        val fields = names(code)
        assertContainsElements(fields, "name", "score")
        assertFalse("len" in fields)
        assertContainsElements(names(code.replace("student.", "student.name.")), "clone", "trim")
        assertFalse("score" in names(code.replace("student.<caret> }", "} student.<caret>")))
    }

    fun testScopesAndLiterals() {
        val header = "fn f(xs: Vec<str>) { "
        val items = names(header + "{ let xs: Map<str, u64> = Map.new() } xs.<caret> }")
        assertContainsElements(items, "is_empty", "push")
        assertFalse("insert" in items)
        assertFalse("push" in names(header + "// xs.<caret>"))
        assertFalse("push" in names(header + "\"xs.<caret>\" }"))
        assertContainsElements(names(header + "\"\${xs.<caret>}\" }"), "push", "len")
    }

    fun testQualifiedConstructorsAndChaining() {
        assertContainsElements(names("fn f() { std.Vec.<caret> }"), "new", "with_capacity")
        assertContainsElements(names("fn f() { std.Vec.new().<caret> }"), "push", "len")
        assertDoesntContain(names("fn f(std: str) { std.Vec.<caret> }"), "new", "with_capacity")
    }

    fun testAttributeNamesStayAtDeclarations() {
        assertContainsElements(names("namespace shop\n@<caret>"), "derive", "inline")
        for (code in listOf(
            "// @<caret>", "/// @derive(std.<caret>)", "const S = \"@<caret>\"",
            "const S = r\"@derive(<caret>)\"", "@#1f<caret>", "@<caret>#1f2e",
            "fn f() { @<caret> }", "const PIN = item@<caret>", "@blood.<caret>",
            "@<caret>\ntest \"example\" { true }", "@<caret>\nprop \"example\" { true }",
        )) {
            assertDoesntContain(names(code), "derive", "inline", "Copy", "Show")
        }
    }

    fun testAttributeInlineOnImplementationMethods() {
        for (owner in listOf("impl Hop for Score", "layer Prices.Test: Prices")) {
            val method = "$owner { @inl<caret>\nfn get() -> u64 { 1 } }"
            complete(method, "inline", method.replace("@inl<caret>", "@inline<caret>"))
        }
        assertDoesntContain(names("trait Hop { @<caret> fn go(x: Self) -> u64; }"), "inline", "derive")
    }

    fun testAttributeEditingPreservesExistingArguments() {
        for (prefix in listOf("@der<caret>", "@der<caret>ive")) {
            complete("$prefix(Eq, std.Show)\n$student", "derive", "@derive(<caret>Eq, std.Show)\n$student")
        }
        complete("@der<caret> // display\n(Show)\n$student", "derive", "@derive // display\n(<caret>Show)\n$student")
        complete("@derive(std.Sh<caret>ow, Eq)\n$student", "Show", "@derive(std.Show<caret>, Eq)\n$student")
        complete("@in<caret>line\nfn f() {}", "inline", "@inline<caret>\nfn f() {}")
    }

    fun testAttributeTargetsIgnoreOtherEntriesButKeepTheEditedOne() {
        val bare = names("@derive(std.Show, <caret>Eq, std.Hash)")
        assertContainsElements(bare, "Eq", "Copy", "std")
        assertDoesntContain(bare, "Show", "Hash", "Json")
        val qualified = names("@derive(Eq, std.<caret>Show, Copy)")
        assertContainsElements(qualified, "Show", "Json")
        assertDoesntContain(qualified, "Eq", "Copy", "sys")
        assertDoesntContain(names("@derive(other.<caret>)"), "Eq", "Show")
        assertContainsElements(names("@derive(other.Show, <caret>)"), "Show")
        assertContainsElements(names("@derive(Eq)\nfn f() { std.<caret> }"), "Vec", "sys")
    }

    fun testAttributeTargetsSeparatedByNewlines() {
        val targets = names("@derive(Eq\n  std.Show\n  <caret>\n  Hash)\n$student")
        assertContainsElements(targets, "Copy", "std")
        assertDoesntContain(targets, "Eq", "Show", "Hash")
        complete("@derive(Eq\n  std.Sh<caret>", "Show", "@derive(Eq\n  std.Show<caret>")
    }

    fun testAttributeUnfinishedListWhileIndexing() {
        myFixture.configureByText("main.blood", "@derive(Eq, std.<caret>\n$student")
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            val targets = myFixture.completeBasic().map { it.lookupString }
            assertContainsElements(targets, "Show", "Hash", "Json")
            assertDoesntContain(targets, "Eq", "sys", "Student")
        }
    }

    fun testAttributeMissingParenthesisDoesNotHideLaterStdPaths() {
        val items = names("@derive(Eq\nstruct Student {}\nfn labels() -> std.<caret> {}")
        assertContainsElements(items, "Vec", "Option")
        assertDoesntContain(items, "Show", "Json")
    }

    fun testEffectLists() {
        val header = "service Prices {}\nbundle Shop = { Prices }\nstruct Bad {}\nfn f(x: str) "
        val services = names(header + "needs { <caret> } {}")
        assertContainsElements(services, "Prices", "Shop", "std", "std.sys.Stdio", "std.sys.Fs", "std.tasks.Tasks")
        assertDoesntContain(services, "x", "Bad", "let", "f", "std.sys.IoError")
        val sys = names(header + "needs { Prices, // more\n std.sys.<caret>")
        assertContainsElements(sys, "Stdio", "Fs", "Env", "Clock")
        assertDoesntContain(sys, "IoError", "Host", "command")
        val errors = names(header + "needs { Prices } fails { <caret> } {}")
        assertContainsElements(errors, "std.sys.IoError", "std.Malformed", "Bad")
        assertDoesntContain(errors, "Prices", "std.sys.Stdio", "return")
        complete(header + "needs { Prices, Std<caret> } {}", "std.sys.Stdio", header + "needs { Prices, std.sys.Stdio<caret> } {}")
        complete(header + "fails { std.sys.Io<caret> } {}", "IoError", header + "fails { std.sys.IoError<caret> } {}")
    }

    fun testEffectKeywordsAndOrdinaryNames() {
        complete("fn f() ne<caret>", "needs", "fn f() needs { <caret> }")
        complete("fn f() ne<caret> {}", "needs", "fn f() needs { <caret> } {}")
        complete("fn f() -> Vec<str> ne<caret> fails { Bad } {}", "needs", "fn f() -> Vec<str> needs { <caret> } fails { Bad } {}")
        complete("fn f() needs { Prices } fa<caret>", "fails", "fn f() needs { Prices } fails { <caret> }")
        complete("fn f() fa<caret> { work() }", "fails", "fn f() fails { <caret> } { work() }")
        complete("fn f() ne<caret> { Prices } {}", "needs", "fn f() needs<caret> { Prices } {}")
        val code = "fn f(needs: bool) { if needs { <caret> } }"
        assertContainsElements(names(code), "needs", "let", "return")
        complete("fn f(needs: str) { ne<caret> }", "needs", "fn f(needs: str) { needs<caret> }")
    }

    fun testStdPathsAndCalls() {
        assertContainsElements(names("fn f() { std.<caret> }"), "sys", "tasks", "text", "Vec", "Map", "Set")
        assertContainsElements(names("fn f() { std.sys.<caret> }"), "Stdio", "Fs", "IoError", "Env")
        assertContainsElements(names("fn f() { std.sys.Fs.<caret> }"), "read", "read_text", "write")
        assertContainsElements(names("fn f() { std.text.join(parts, sep).<caret> }"), "trim", "len")
        assertContainsElements(names("fn f() { \"\${std.sys.Stdio.<caret>}\" }"), "write_out", "eprintln")
        val code = "fn f() { std.sys.Stdio.<caret> }"
        myFixture.configureByText("main.blood", code)
        val display = LookupElementPresentation()
        myFixture.completeBasic().first { it.lookupString == "write_out" }.renderElement(display)
        assertEquals("(bytes: [u8])", display.tailText)
        assertEquals("fails { std.sys.IoError }", display.typeText)
        complete("fn f() { std.sys.Stdio.wr<caret>(msg)? }", "write_out", "fn f() { std.sys.Stdio.write_out(<caret>msg)? }")
    }

    fun testStdShadowingAndUnknownPaths() {
        val local = names("fn f(std: str) { std.<caret> }")
        assertContainsElements(local, "trim", "len")
        assertDoesntContain(local, "sys", "Vec")
        for (line in listOf(
            "let std = false\nstd.sys.", "a.std.sys.", "std.unknown.", "std.sys().", "std.sys.Stdio().",
            "// std.sys.", "\"std.sys.",
        )) {
            assertDoesntContain(names("fn f() { $line<caret>\n}"), "Stdio", "write_out", "sys")
        }
    }

    fun testEntryOnlyAtTopLevelDeclarationBoundaries() {
        for (position in listOf(
            "fn f() { # }", "test \"shop\" { # }", "struct Row { # }", "service Shop { # }",
            "// #", "const TEXT = \"#\"", "const TEXT = \"\${#}\"", "const TEXT = \"\${if true { # }}\"",
            "shop.#", "fn f(x: #) {}", "fn f() -> #", "pub fn #", "priv struct #", "namespace #",
            "const VALUE =\n#", "fn f()\n#", "fn f() needs { Shop }\n#", "#()", "#.name",
            "pub type Alias = Pair<str,\n#\n>", "fn f() -> u64 ensures { value => value > 0 }\n#\n{ 1 }",
        )) {
            assertNoTemplate(position.replace("#", "main<caret>"), "main")
        }
    }

    private fun assertNoTemplate(code: String, key: String) {
        assertFalse(code, key in names(code))
        // Basic Completion may auto-insert a single match without showing a lookup.
        myFixture.checkResult(code)
    }

    fun testEntrySkipsExistingMainButKeepsCalls() {
        val main = "pub fn main() {}"
        for (code in listOf("$main\n#", "#\n$main")) {
            complete(code.replace("#", "main<caret>"), "main", code.replace("#", "main()<caret>"))
        }
        complete("$main\nfn f() { mai<caret> }", "main", "$main\nfn f() { main()<caret> }")
        assertNoTemplate("main<caret>\npriv fn main(", "main")
        val other = "// fn main()\nconst TEXT = \"fn main\"\nservice App { fn main() }\nfn App.main() {}\n"
        complete(other + "main<caret>", "main", other + "pub fn main() needs { std.sys.Stdio } fails { std.sys.IoError } {\n    <caret>\n}")
    }

    fun testOnlyMainStartsAnEntryPoint() {
        assertNoTemplate("namespace shop\n\nhw<caret>", "hw")
        complete("fn hw() {}\nfn f() { hw<caret> }", "hw", "fn hw() {}\nfn f() { hw()<caret> }")
    }

    fun testPrintTemplateRespectsContext() {
        val header = "struct Row { name: str }\nfn f(s: str) { "
        for (line in listOf("s.p", "let x: p", "Row { p", "let p", "foo(p", "// p", "\"p", "let std = s\np")) {
            assertFalse(line, "p" in names(header + line + "<caret> }"))
        }
        assertFalse("p" in names("pub p<caret>"))
        assertFalse("p" in names("struct Record { p<caret> }"))
        assertFalse("p" in names("fn f() needs { p<caret> }"))
        complete("fn f(p: str) { p<caret> }", "p", "fn f(p: str) { p<caret> }")
    }

    fun testPrintTemplatesLeaveNamesAlone() {
        for (key in listOf("sout", "soutn", "serr")) {
            for (position in listOf(
                "namespace shop\n#", "struct Row { # }", "fn f() needs { # }",
                "fn f() { // #\n}", "fn f() { \"#\" }", "fn f() { let x: # }", "fn f() { x.# }",
                "fn f() { let # }", "fn f() { call(#) }", "fn f(std: str) { # }", "fn f() { #_count }",
                "fn f() { #() }", "fn f() { #.len() }",
            )) {
                assertNoTemplate(position.replace("#", "$key<caret>"), key)
            }
            for (code in listOf("fn f($key: str) { $key<caret> }", "fn f() { let $key = 1\n$key<caret> }")) {
                complete(code, key, code)
            }
            val call = "fn $key() {}\nfn f() { $key<caret> }"
            complete(call, key, call.replace("<caret>", "()<caret>"))
        }
    }

    fun testPrintOnlyInsideExecutableBlocks() {
        for (position in listOf(
            "pub service Prices default Prices.Fixed { # }", "pub layer Prices.Fixed: Prices { # }",
            "pub layer Prices.Wrap: Prices needs { Prices } { # }",
            "pub struct Box<T> { # }", "fn f() -> u64 ensures { value => # } { 1 }",
        )) {
            for (key in listOf("sout", "p")) assertNoTemplate(position.replace("#", "$key<caret>"), key)
        }
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
        val code = "pub layer Prices.Fixed: Prices { fn show() { sout<caret> } }"
        complete(code, "sout", code.replace("sout<caret>", "std.sys.Stdio.write_out(\"<caret>\\n\")?"))
    }

    fun testNamesAndConstructors() {
        assertContainsElements(names("fn average(xs: Vec<u64>) { let count = 1\n <caret> }"), "average", "count", "xs", "let", "str")
        assertContainsElements(names("fn f() { Vec.<caret> }"), "new", "with_capacity")
        assertContainsElements(names("fn f(o: Option<Vec<u64>>) { o.<caret> }"), "is_none", "is_some")
        assertContainsElements(names("fn f(s: Set<str>) { s.<caret> }"), "contains", "insert")
        assertContainsElements(names("fn f(r: Result<u64, E>) { r.<caret> }"), "is_ok", "is_err")
    }
}

class BloodAutoPopupTest : CompletionAutoPopupTestCase() {
    fun testPatternLocalPopup() {
        for (expression in listOf("\"平均分 \$<caret>.\\n\"", "\"平均分 \${<caret>}.\\n\"", "<caret>")) {
            val code = "fn average(xs: Vec<Student>) -> Option<u64> {}\n" +
                "fn f(classroom: Vec<Student>) { if average(classroom) is .Some(mean) { $expression } }"
            myFixture.configureByText("main.blood", code)
            type("me")
            val mean = lookup.items.single { it.lookupString == "mean" }
            val display = LookupElementPresentation()
            mean.renderElement(display)
            assertEquals("u64", display.typeText)
            lookup.currentItem = mean
            type("\n")
            myFixture.checkResult(code.replace("<caret>", "mean<caret>"))
        }
    }

    fun testTypingBindingNamesDoesNotOpenCompletion() {
        for (position in listOf(
            "fn f() { let <caret>",
            "fn f() { let // result\n    <caret>: u64 = score() }",
            "fn f() { let (name, <caret>) = pair }",
            "fn f() { let assert <caret> = score() }",
            "fn f() { let assert (name, <caret>) = pair }",
            "fn f() { for <caret> in scores {} }",
            "fn f() { loop (i = 0, <caret> = 1) {} }",
            "const <caret>: u64 = 0",
        )) {
            myFixture.configureByText("main.blood", "fn score() -> u64 { 1 }\n" + position)
            type("sc")
            assertNull(position, lookup)
        }
    }

    fun testTypingParameterNamesDoesNotOpenCompletion() {
        for (position in listOf(
            "fn f(<caret>",
            "fn f(x: u64, <caret>: u64) {}",
            "fn Student.set(mut self: Student, move <caret>) {}",
            "fn f<T>(x: T\n    mut <caret>) {}",
        )) {
            myFixture.configureByText("main.blood", "fn score() {}\n" + position)
            type("sc")
            assertNull(position, lookup)
        }
    }

    fun testTypingStructFieldNameDoesNotOpenCompletion() {
        val code = "priv struct Student { name: str, grade: Grade, <caret> }\n" +
            "priv fn index_scores() {}\npriv fn into_scores() {}"
        myFixture.configureByText("main.blood", code)
        type("sc")
        assertNull(lookup)
    }

    fun testTypingFieldAfterAttributeArguments() {
        val code = "struct Student { @std.Json(omit_empty) pub <caret> }\nfn score() {}\nfn u6_value() {}"
        myFixture.configureByText("main.blood", code)
        type("sc")
        assertNull(lookup)
        type("ore: u6")
        val types = lookup.items.map { it.lookupString }
        assertContainsElements(types, "u64")
        assertDoesntContain(types, "u6_value")
    }

    fun testAttributePopupAfterCommentBeforeArguments() {
        myFixture.configureByText("main.blood", "@derive // display\n<caret>")
        type("(")
        assertContainsElements(lookup.items.map { it.lookupString }, "Eq", "Show")
        type("Eq, ")
        assertDoesntContain(lookup.items.map { it.lookupString }, "Eq")
        type("Sh\n")
        myFixture.checkResult("@derive // display\n(Eq, Show<caret>)")
    }

    fun testAttributePopupAfterMultilineDerive() {
        val code = "@derive(\n    Eq, // compare\n    std.Show<caret>\n)\nstruct Point { x: u64 }"
        myFixture.configureByText("main.blood", code)
        type(", ")
        val choices = lookup.items.map { it.lookupString }
        assertContainsElements(choices, "Copy", "Hash")
        assertDoesntContain(choices, "Eq", "Show")
        type("Ha\n")
        myFixture.checkResult(code.replace("<caret>", ", Hash<caret>"))
    }

    fun testAttributePopupOnTypedParenthesisAndSeparators() {
        myFixture.configureByText("main.blood", "@derive<caret>")
        type("(")
        assertContainsElements(lookup.items.map { it.lookupString }, "Show", "Eq")
        type("Eq,")
        assertDoesntContain(lookup.items.map { it.lookupString }, "Eq")
        type(" ")
        assertContainsElements(lookup.items.map { it.lookupString }, "Show", "std")
        type("std.")
        assertDoesntContain(lookup.items.map { it.lookupString }, "Eq")
        type("Sh\t")
        myFixture.checkResult("@derive(Eq, std.Show<caret>)")
    }

    fun testAttributePopupThroughStdShow() {
        val code = "namespace shop\n<caret>\nstruct Student { name: str, score: u64 }"
        for (accept in listOf("\n", "\t")) {
            myFixture.configureByText("main.blood", code)
            type("@der$accept")
            myFixture.checkResult(code.replace("<caret>", "@derive(<caret>)"))
            val targets = lookup.items.map { it.lookupString }
            assertContainsElements(targets, "Copy", "Eq", "Show", "std")
            assertDoesntContain(targets, "fn", "Student", "Json")
            type("std.")
            val qualified = lookup.items.map { it.lookupString }
            assertContainsElements(qualified, "Show", "Eq", "Hash", "Json")
            assertDoesntContain(qualified, "sys", "Vec", "text")
            type("Sh$accept")
            myFixture.checkResult(code.replace("<caret>", "@derive(std.Show<caret>)"))
        }
    }

    fun testAttributePopupCompletesInline() {
        myFixture.configureByText("main.blood", "<caret>\nfn twice(n: u64) -> u64 { n + n }")
        type("@")
        assertEquals(listOf("inline"), lookup.items.map { it.lookupString })
        type("inl")
        assertEquals(listOf("inline"), lookup.items.map { it.lookupString })
        type("\t")
        myFixture.checkResult("@inline<caret>\nfn twice(n: u64) -> u64 { n + n }")
    }

    fun testAttributePopupBeforeKnownType() {
        myFixture.configureByText("main.blood", "<caret>\npub struct Student { name: str, score: u64 }")
        type("@")
        assertEquals(listOf("derive"), lookup.items.map { it.lookupString })
    }

    fun testOpeningBraceOffersRequiredFieldsAndTabVisitsTheirValues() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
        val code = "struct Student { name: str, score: u64, active: bool = true }\nfn f() { let stu = Student<caret> }"
        myFixture.configureByText("main.blood", code)
        type("{")
        assertEquals("Fill required fields", lookup.currentItem?.lookupString)
        myFixture.checkResult(code.replace("<caret>", "{<caret>}"))
        type("\t")
        myFixture.checkResult(code.replace("<caret>", "{name: <caret>, score: }"))
        type("\"Ada\"\t")
        myFixture.checkResult(code.replace("<caret>", "{name: \"Ada\", score: <caret>}"))
        type("98\t")
        myFixture.checkResult(code.replace("<caret>", "{name: \"Ada\", score: 98<caret>}"))
    }

    fun testTabAfterATypedLocalValueMovesToTheNextField() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
        val code = "struct Student { name: str, score: u64 }\nfn make(f: str, mark: u64, max: u64) { Student<caret> }"
        myFixture.configureByText("main.blood", code)
        type("{\tf\t")
        myFixture.checkResult(code.replace("<caret>", "{name: f, score: <caret>}"))
        type("ma")
        assertContainsElements(lookup.items.map { it.lookupString }, "mark", "max")
        type("rk\t")
        myFixture.checkResult(code.replace("<caret>", "{name: f, score: mark<caret>}"))
    }

    fun testTypingAFieldPrefixAfterTheBraceOverridesFill() {
        val code = "struct Student { first: str, score: u64 }\nfn f() { let stu = <caret> }"
        myFixture.configureByText("main.blood", code)
        type("Student {")
        assertEquals("Fill required fields", lookup.currentItem?.lookupString)
        type("f")
        assertEquals(listOf("first"), lookup.items.map { it.lookupString })
        type("\t")
        myFixture.checkResult(code.replace("<caret>", "Student {first: <caret>}"))
    }

    fun testTypingAnUpdateAfterTheBraceLeavesTheTemplateUnused() {
        val code = "struct Student { name: str, score: u64 }\nfn f(old: Student) { let stu = <caret> }"
        myFixture.configureByText("main.blood", code)
        type("Student{")
        assertEquals("Fill required fields", lookup.currentItem?.lookupString)
        type(" name: \"Ada\", ..old}")
        myFixture.checkResult(code.replace("<caret>", "Student{ name: \"Ada\", ..old}<caret>"))
    }

    fun testOpeningBraceInAnUnfinishedPatternDoesNotOfferAnInitializer() {
        val header = "struct Student { name: str, score: u64 }\nfn f(s: Student) { "
        for (arm in listOf(
            "match s { ", "match read() { Student { name, .. } if name == \"\" => 0,\n", "try { read()? } catch { ",
        )) {
            myFixture.configureByText("main.blood", header + arm + "Student<caret> } }")
            type("{")
            assertNull(arm, lookup)
        }
        myFixture.configureByText("main.blood", header + "match s { _ => Student<caret> } }")
        type("{")
        assertEquals("Fill required fields", lookup.currentItem?.lookupString)
    }

    fun testOrdinaryBracesDoNotOpenFieldCompletion() {
        val header = "struct Student { name: str, score: u64 }\n"
        for (before in listOf("struct Student ", "fn f() -> Student ", "fn f() { if Student ", "fn f() { let s = Unknown")) {
            myFixture.configureByText("main.blood", header + before + "<caret>")
            type("{")
            assertNull(before, lookup)
        }
    }

    fun testLeadingDotOptionReturnPopup() {
        val code = "fn first() -> Option<u64> { if true { return <caret> } .None }"
        myFixture.configureByText("main.blood", code)
        type(".")
        assertEquals(setOf("Some", "None"), lookup.items.map { it.lookupString }.toSet())
        type("So\n")
        myFixture.checkResult(code.replace("<caret>", ".Some(<caret>)"))
    }

    fun testServicePopupShowsOnlyDeclaredOperationAndKeepsArguments() {
        val call = "fn price() needs { Prices } { let result = Prices<caret>"
        for ((accept, suffix) in listOf("\n" to "", "\t" to "(\"tea\")", "\n" to " (\"tea\")")) {
            val code = "namespace shop\n$call$suffix }\n$layers$prices$otherPrices"
            myFixture.configureByText("shop.blood", code)
            type(".")
            assertEquals(listOf("cents"), lookup.items.map { it.lookupString })
            val display = LookupElementPresentation()
            lookup.items.single().renderElement(display)
            assertEquals("(sku: str)", display.tailText)
            assertEquals("u64", display.typeText)
            type(accept)
            val arguments = suffix.ifEmpty { "()" }.replace("(", "(<caret>")
            val expected = code.replace("<caret>$suffix", ".cents$arguments")
            myFixture.checkResult(expected)
            if (suffix.isNotEmpty()) {
                myFixture.doHighlighting()
                val source = expected.replace("<caret>", "")
                val rendered = DeclarativeHintsDumpUtil.dumpHints(source, myFixture.editor) { hint ->
                    hint.getEntries().joinToString("") { (it as TextInlayPresentationEntry).text }
                }
                assertEquals(source.replace("let result", "let result/*<# : u64 #>*/"), rendered)
            }
        }
    }

    private val entry = "pub fn main() needs { std.sys.Stdio } fails { std.sys.IoError } {\n    "

    fun testMainPopupBetweenDeclarations() {
        val code = "namespace shop\n\npriv fn price() -> u64 { 5 }\n// Start here\n<caret>\n\npriv struct Line {}"
        for (accept in listOf("\n", "\t")) {
            myFixture.configureByText("shop.blood", code)
            type("main")
            assertEquals("main", lookup.currentItem?.lookupString)
            type(accept)
            myFixture.checkResult(code.replace("<caret>", "$entry<caret>\n}"))
        }
    }

    fun testStdPopupThroughWriteOut() {
        val code = "fn f() { std<caret> }"
        myFixture.configureByText("main.blood", code)
        type(".")
        assertContainsElements(lookup.items.map { it.lookupString }, "sys", "Vec")
        type("sy\n.")
        assertContainsElements(lookup.items.map { it.lookupString }, "Stdio", "Fs")
        type("Stdi\n.")
        assertContainsElements(lookup.items.map { it.lookupString }, "write_out", "read_in", "eprintln")
        type("write_o\n")
        myFixture.checkResult(code.replace("<caret>", ".sys.Stdio.write_out(<caret>)"))
    }

    fun testNeedsPopup() {
        myFixture.configureByText("main.blood", "fn f() <caret>")
        type("nee\n")
        myFixture.checkResult("fn f() needs { <caret> }")
        assertContainsElements(lookup.items.map { it.lookupString }, "std.sys.Stdio", "std.sys.Fs")
        type("std.")
        assertContainsElements(lookup.items.map { it.lookupString }, "sys", "tasks")
        type("sys.Stdi\n")
        myFixture.checkResult("fn f() needs { std.sys.Stdio<caret> }")
    }

    fun testTypedNeedsAndFails() {
        myFixture.configureByText("main.blood", "fn f() <caret>")
        type("needs ")
        assertContainsElements(lookup.items.map { it.lookupString }, "std.sys.Stdio", "std.sys.Fs")
        type("Stdi\n")
        myFixture.checkResult("fn f() needs { std.sys.Stdio }<caret>")
        type(" fails ")
        assertContainsElements(lookup.items.map { it.lookupString }, "std.sys.IoError", "std.NotFound")
        type("IoE\n")
        myFixture.checkResult("fn f() needs { std.sys.Stdio } fails { std.sys.IoError }<caret>")
    }

    fun testManualEffectBraces() {
        myFixture.configureByText("main.blood", "fn f() <caret>")
        type("needs { ")
        assertContainsElements(lookup.items.map { it.lookupString }, "std.sys.Stdio")
        type("Fs\n, ")
        assertContainsElements(lookup.items.map { it.lookupString }, "std.sys.Stdio")
        type("Stdi\n")
        myFixture.checkResult("fn f() needs { std.sys.Fs, std.sys.Stdio<caret>}")
    }

    fun testStdPathTypedFromScratch() {
        myFixture.configureByText("main.blood", "fn f() { <caret> }")
        type("std.sys.Stdio.write_o\n")
        myFixture.checkResult("fn f() { std.sys.Stdio.write_out(<caret>) }")
    }

    fun testMainToFirstPrint() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
        myFixture.configureByText("shop.blood", "namespace shop\n\n<caret>")
        type("main\nsout\tHello World\t")
        myFixture.checkResult("namespace shop\n\n${entry}std.sys.Stdio.write_out(\"Hello World\\n\")?<caret>\n}")
    }

    fun testOutputPopupAndTabStops() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
        val code = "fn show() {\n    let count = 3\n    <caret>\n    done()\n}"
        for ((key, statement) in listOf(
            "sout" to "std.sys.Stdio.write_out(\"<caret>\\n\")?",
            "soutn" to "std.sys.Stdio.write_out(\"<caret>\")?",
            "serr" to "std.sys.Stdio.eprintln(\"<caret>\")",
        )) {
            for (accept in listOf("\n", "\t")) {
                myFixture.configureByText("shop.blood", code)
                type(key)
                if (key == "sout") assertEquals(listOf("sout", "soutn"), lookup.items.take(2).map { it.lookupString })
                assertEquals(key, lookup.currentItem?.lookupString)
                val display = LookupElementPresentation()
                lookup.currentItem!!.renderElement(display)
                assertEquals("$key  " + statement.replace("<caret>", "…"), display.itemText)
                assertEquals(if (key == "serr") "stderr" else "stdout", display.tailText?.trim())
                type(accept)
                myFixture.checkResult(code.replace("<caret>", statement))
                type("items\t")
                myFixture.checkResult(code.replace("<caret>", statement.replace("<caret>", "items") + "<caret>"))
            }
        }
    }

    fun testPrintLinePopup() {
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
        val code = "fn main() needs { std.sys.Stdio } fails { std.sys.IoError } {\n    if true {\n        <caret>\n    }\n}"
        for (accept in listOf("\n", "\t")) {
            myFixture.configureByText("main.blood", code)
            type("p")
            val display = LookupElementPresentation()
            lookup.currentItem!!.renderElement(display)
            assertEquals("p  std.sys.Stdio.write_out(\"…\\n\")?", display.itemText)
            type(accept)
            myFixture.checkResult(code.replace("<caret>", "std.sys.Stdio.write_out(\"<caret>\\n\")?"))
            type("hello\t")
            myFixture.checkResult(code.replace("<caret>", "std.sys.Stdio.write_out(\"hello\\n\")?<caret>"))
        }
    }

    fun testKeepTypingAfterP() {
        myFixture.configureByText("main.blood", "fn price() -> u64 {}\nfn f() { <caret> }")
        type("pri\n")
        myFixture.checkResult("fn price() -> u64 {}\nfn f() { price()<caret> }")
    }

    fun testCallChainPopup() {
        val code = "struct Student { name: str, score: u64 }\nfn first() -> Student {}\nfn f() { first()<caret> }"
        myFixture.configureByText("main.blood", code)
        type(".")
        assertEquals(setOf("name", "score"), lookup.items.map { it.lookupString }.toSet())
        type("na\n.tr\n")
        myFixture.checkResult(code.replace("<caret>", ".name.trim()<caret>"))
        type(".")
        val items = lookup.items.map { it.lookupString }
        assertContainsElements(items, "len", "trim")
        assertDoesntContain(items, "name", "score")
        type("le\n")
        myFixture.checkResult(code.replace("<caret>", ".name.trim().len()<caret>"))
    }

    fun testIndexedElementPopupShowsFieldTypes() {
        val code = "struct Student { name: str, score: u64 }\nfn f(classroom: Vec<Student>) { classroom[0]<caret> }"
        myFixture.configureByText("main.blood", code)
        type(".")
        val fields = lookup.items.associate { item ->
            val presentation = LookupElementPresentation()
            item.renderElement(presentation)
            item.lookupString to presentation.typeText
        }
        assertEquals(mapOf("name" to "str", "score" to "u64"), fields)
        type("na\n")
        myFixture.checkResult(code.replace("<caret>", ".name<caret>"))
    }

    fun testTypePopupOmitsMatchingValues() {
        val code = "struct Student {}\nfn study() {}\nfn f(stuff: str) { let x: Vec<<caret>> = [] }"
        myFixture.configureByText("main.blood", code)
        type("Stu")
        assertEquals(listOf("Student"), lookup.items.map { it.lookupString })
        type("\n")
        myFixture.checkResult(code.replace("<caret>", "Student<caret>"))
    }

    fun testInitializerPopupAndEnter() {
        val code = "struct Student { name: str, score: u64 }\nfn f() { let xs = [Student {<caret>}] }"
        myFixture.configureByText("main.blood", code)
        type("n")
        assertEquals(listOf("name"), lookup.items.map { it.lookupString })
        type("\n")
        myFixture.checkResult(code.replace("<caret>", "name: <caret>"))
    }

    fun testDotOpensLookup() {
        myFixture.configureByText("main.blood", "fn average(classroom: Vec<Student>) { classroom<caret> }")
        type(".")
        assertContainsElements(lookup.items.map { it.lookupString }, "is_empty", "len")
        type("is\n")
        myFixture.checkResult("fn average(classroom: Vec<Student>) { classroom.is_empty()<caret> }")
    }
}
