package dev.mhartington.blood

import com.intellij.codeInsight.lookup.Lookup
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.fixtures.CompletionAutoPopupTestCase

class BloodCompletionTest : BasePlatformTestCase() {
    private fun complete(code: String, name: String, expected: String) {
        myFixture.configureByText("main.blood", code)
        val list = myFixture.completeBasic()
        if (list != null) {
            myFixture.lookup.currentItem = list.first { it.lookupString == name }
            myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)
        }
        myFixture.checkResult(expected)
    }

    fun testGrades() {
        val code = "priv fn average(classroom: Vec<Student>) -> Option<u64> { if classroom.is<caret> { return .None } }"
        complete(code, "is_empty", code.replace("is<caret>", "is_empty()<caret>"))
    }

    fun testExistingParens() {
        val code = "fn f(xs: Vec<u64>) { xs.le<caret>() }"
        complete(code, "len", code.replace("le<caret>()", "len()<caret>"))
    }

    fun testInferredMap() {
        val code = "fn f() needs { Prices } { let scores = index_scores(xs)\n scores.in<caret> }\nfn index_scores(xs: Vec<Student>) -> Map<str, u64> {}"
        complete(code, "insert", code.replace("in<caret>", "insert(<caret>)"))
    }

    private fun names(code: String): Set<String> {
        myFixture.configureByText("main.blood", code)
        return myFixture.completeBasic().orEmpty().map { it.lookupString }.toSet()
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

    fun testNamesAndConstructors() {
        assertContainsElements(names("fn average(xs: Vec<u64>) { let count = 1\n <caret> }"), "average", "count", "xs", "let", "str")
        assertContainsElements(names("fn f() { Vec.<caret> }"), "new", "with_capacity")
        assertContainsElements(names("fn f(o: Option<Vec<u64>>) { o.<caret> }"), "is_none", "is_some")
        assertContainsElements(names("fn f(s: Set<str>) { s.<caret> }"), "contains", "insert")
        assertContainsElements(names("fn f(r: Result<u64, E>) { r.<caret> }"), "is_ok", "is_err")
    }
}

class BloodAutoPopupTest : CompletionAutoPopupTestCase() {
    fun testDotOpensLookup() {
        myFixture.configureByText("main.blood", "fn average(classroom: Vec<Student>) { classroom<caret> }")
        type(".")
        assertContainsElements(lookup.items.map { it.lookupString }, "is_empty", "len")
        type("is\n")
        myFixture.checkResult("fn average(classroom: Vec<Student>) { classroom.is_empty()<caret> }")
    }
}
