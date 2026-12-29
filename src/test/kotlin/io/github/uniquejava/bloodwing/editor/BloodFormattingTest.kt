package io.github.uniquejava.bloodwing.editor

import com.intellij.application.options.CodeStyle
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.psi.codeStyle.CommonCodeStyleSettings.IndentOptions
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.uniquejava.bloodwing.BloodFileType

class BloodFormattingTest : BasePlatformTestCase() {
    private fun checkFormat(before: String, after: String) {
        myFixture.configureByText("scratch.blood", before)
        repeat(2) {
            myFixture.performEditorAction(IdeActions.ACTION_EDITOR_REFORMAT)
            assertEquals(after, myFixture.editor.document.text)
        }
    }

    fun testNativeReformatAndBlankLines() {
        checkFormat(
            "pub fn sum(a:u64 ,b: u64)->u64{\n\n\nif a<10&&b>0{\nreturn a+b\n }else{0}\n}\n",
            "pub fn sum(a: u64, b: u64) -> u64 {\n\n\n    if a < 10 && b > 0 {\n        return a + b\n    } else { 0 }\n}\n",
        )
    }

    fun testSelection() {
        checkFormat(
            "fn f(){\nlet a=1\n<selection>let b=a*2</selection>\nlet c=3\n}",
            "fn f(){\nlet a=1\n    let b = a * 2\nlet c=3\n}",
        )
    }

    fun testIncompleteBuffer() {
        checkFormat("fn f(){\nlet s=\"  \${f(1,2)\n", "fn f() {\n    let s = \"  \${f(1,2)\n")
        checkFormat("}\nfn f(){\ng(\n1,2", "}\nfn f() {\n    g(\n        1, 2")
        checkFormat("", "")
    }

    fun testDotAndMinusKeepTheirMeaning() {
        checkFormat(
            "fn f(){\nassert .Some(x)\nfail.value()\nassert\n.value()\n-1\nlet p=pair.1.0\n}",
            "fn f() {\n    assert .Some(x)\n    fail.value()\n    assert\n        .value()\n    -1\n    let p = pair.1.0\n}",
        )
    }

    fun testExplicitTypeArgumentsAndAssignment() {
        checkFormat(
            "let xs:Vec<u64>=Vec.new::<u64>()\nlet ok=n>=1",
            "let xs: Vec<u64> = Vec.new::<u64>()\nlet ok = n >= 1",
        )
        checkFormat(
            "let xs:Vec<Vec<u64>>=[[]]\nf(low:a<b,high:c>=d)\ntrue||false",
            "let xs: Vec<Vec<u64>> = [[]]\nf(low: a < b, high: c >= d)\ntrue || false",
        )
    }

    fun testUnsavedChanges() {
        myFixture.configureByText("scratch.blood", "fn f() {\n    <caret>\n}")
        myFixture.type("let n=2+3")
        myFixture.performEditorAction(IdeActions.ACTION_EDITOR_REFORMAT)
        assertEquals("fn f() {\n    let n = 2 + 3\n}", myFixture.editor.document.text)
    }

    fun testStringsAndComments() {
        val block = "\"\"\"\n   a+b\n     x\n   \"\"\""
        val raw = "r#\"{\n   }  //\"#"
        val ordinary = "\"a\n  ${'$'}{f(1,2)}\""
        val nested = "\"\${f(\"\${a+b}\",x)}\""
        for (literal in listOf(block, raw, ordinary, nested, "'}'", "b\"a+b\"")) {
            checkFormat(
                "/// a+b\nfn f(){\n// }=,\nlet s=$literal // a+b\ns\n}",
                "/// a+b\nfn f() {\n    // }=,\n    let s = $literal // a+b\n    s\n}",
            )
        }
    }

    fun testNestedCallsAndInitializers() {
        checkFormat(
            "fn f(){\ng(\n[\nPoint{x:1,y:-2},\n],\n.Empty,\n)\n}",
            "fn f() {\n    g(\n        [\n            Point { x: 1, y: -2 },\n        ],\n        .Empty,\n    )\n}",
        )
    }

    fun testOperatorsAndTypeArguments() {
        checkFormat(
            "fn f<T>(a:Map<str,Vec<T>>){\nlet x=-1- -2\nif !ok||x<=-1{g<T>(a)?}\nfor i in 0..=n{y+=i>>1}\n}",
            "fn f<T>(a: Map<str, Vec<T>>) {\n    let x = -1 - -2\n    if !ok || x <= -1 { g<T>(a)? }\n    for i in 0..=n { y += i >> 1 }\n}",
        )
    }

    fun testIndentSettings() {
        val options = CodeStyle.getSettings(project).getIndentOptions(BloodFileType.INSTANCE)
        val saved = IndentOptions().apply { copyFrom(options) }
        try {
            options.INDENT_SIZE = 2
            checkFormat("fn f(){\nx\n}", "fn f() {\n  x\n}")
            options.USE_TAB_CHARACTER = true
            options.TAB_SIZE = 2
            checkFormat("fn f(){\nx\n}", "fn f() {\n\tx\n}")
        } finally {
            options.copyFrom(saved)
        }
    }
}
