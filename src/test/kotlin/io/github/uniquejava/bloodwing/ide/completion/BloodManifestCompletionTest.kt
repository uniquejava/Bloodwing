package io.github.uniquejava.bloodwing.ide.completion

import com.intellij.codeInsight.lookup.Lookup
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.fixtures.CompletionAutoPopupTestCase
import io.github.uniquejava.bloodwing.toolchain.installedToolchainVersion

class BloodManifestCompletionTest : BasePlatformTestCase() {
    override fun setUp() {
        super.setUp()
        withoutServers(testRootDisposable)
    }

    private fun names(code: String, path: String = "package.blood"): Set<String> {
        myFixture.configureByText(path, code)
        val names = myFixture.completeBasic().orEmpty().map { it.lookupString }.toSet()
        myFixture.lookup?.hideLookup(true)
        return names
    }

    fun testOnlyMissingFieldsOfThisManifest() {
        val fields = names("""Package { name: "shop", <caret> deps: [Dep { name: "csv" }] }""")
        assertContainsElements(fields, "entry", "toolchain", "test_deps", "version")
        assertDoesntContain(fields, "members", "name", "deps", "fn", "main")
        assertEquals(setOf("members", "default", "grants", "toolchain"),
            names("Workspace { <caret> }", "workspace.blood"))
    }

    private fun complete(code: String, name: String, expected: String, path: String = "package.blood") {
        myFixture.configureByText(path, code)
        val items = myFixture.completeBasic()
        if (items != null) {
            myFixture.lookup.currentItem = items.first { it.lookupString == name }
            myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)
        }
        myFixture.checkResult(expected)
    }

    fun testInsertSkeletonAndFieldValues() {
        complete("Pac<caret>", "Package", "Package {\n    name: \"<caret>\"\n}")
        complete("Wor<caret>", "Workspace", "Workspace {\n    members: [\"<caret>\"]\n}", "workspace.blood")
        complete("Package { ver<caret> }", "version", """Package { version: "<caret>" }""")
        complete("Package { dep<caret> }", "deps", "Package { deps: [<caret>] }")
        complete("Package { dep<caret>s: [] }", "deps", "Package { deps: <caret>[] }")
        complete("Package { version: \"1\", na<caret> entry: \"main\" }", "name",
            """Package { version: "1", name: "<caret>", entry: "main" }""")
    }

    fun testNestedRecordsAndChoices() {
        val dep = "Package { deps: [Dep { name: \"csv\", # }] }"
        fun inDep(text: String) = dep.replace("#", text)
        assertEquals(setOf("caps", "source", "allow_ffi", "allow_callbacks"), names(inDep("<caret>")))
        assertEquals(setOf("Workspace", "Blood", "Git", "Path"), names(inDep("source: .<caret>")))
        assertEquals(setOf("url", "path", "version", "hash"), names(inDep("source: .Git { tag: \"v1\", <caret> }")))
        complete(inDep("source: .Pa<caret>"), "Path", inDep("source: .Path { path: \"<caret>\" }"))
        complete("Package { deps: [De<caret>] }", "Dep",
            """Package { deps: [Dep { name: "<caret>", source: .Blood }] }""")
        val caps = names(inDep("caps: [.Fs, .<caret>, .Net]"))
        assertContainsElements(caps, "Process", "Stdio", "Scheduler")
        assertDoesntContain(caps, "Fs", "Net", "name")
        assertEquals(setOf("Early", "Group", "Test"),
            names("Package { batches: [Batch { marks: [.Leaf, .<caret>] }] }"))
        assertContainsElements(names("Workspace { grants: [Grant { <caret> }] }", "workspace.blood"), "via", "caps")
        assertContainsElements(names("Package { ffi: Ffi { windows: Link { <caret> } } }"), "libs", "ld_flags")
        assertContainsElements(names("Package { windows: Windows { <caret> } }"), "icon", "product")
        assertEmpty(names("Package { // <caret>\n}"))
        assertEmpty(names("""Package { name: "<caret>" }"""))
        assertContainsElements(names("namespace app\nfn f() { <caret> }", "workspace.blood"), "let", "return")
    }

    fun testSeparatorsAndAlternativeSpellings() {
        complete("""Package { name: "shop" ve<caret> }""", "version",
            """Package { name: "shop", version: "<caret>" }""")
        complete("Package { caps: [.Fs .Ne<caret>] }", "Net", "Package { caps: [.Fs, .Net<caret>] }")
        assertDoesntContain(names("Package { caps: [Fs, .<caret>] }"), "Fs")
        val dep = "Package { deps: [Dep { source: DepSource."
        complete(dep + "Pa<caret> }] }", "Path", dep + "Path { path: \"<caret>\" } }] }")
    }

    fun testWorkspaceOwnsPinOnlyForItsMembersAndRoot() {
        myFixture.addFileToProject("workspace.blood", """Workspace { members: ["apps/*"] }""")
        for (dir in listOf("", "apps/shop/", "other/")) {
            val file = myFixture.addFileToProject(dir + "package.blood", """Package { name: "shop", <caret> }""")
            myFixture.configureFromExistingVirtualFile(file.virtualFile)
            val items = myFixture.completeBasic().orEmpty().map { it.lookupString }
            assertContainsElements(items, "entry")
            assertEquals(dir, dir == "other/", "toolchain" in items)
            assertEquals(dir, dir != "apps/shop/", "grants" in items)
            myFixture.lookup?.hideLookup(true)
        }
    }

    fun testToolchainValue() {
        assertEmpty(names("""namespace app
            fn f() { let x = Workspace { toolchain: "<caret>" } }""", "workspace.blood"))
        complete("Package { too<caret> }", "toolchain", """Package { toolchain: "<caret>" }""")
        val version = installedToolchainVersion()
        if (version == null) {
            assertEmpty(names("""Package { toolchain: "<caret>" }"""))
            return
        }
        complete("Package { toolchain: <caret> }", version, """Package { toolchain: "$version<caret>" }""")
        complete("""Package { toolchain: "<caret>" }""", version, """Package { toolchain: "$version<caret>" }""")
        complete("""Workspace { toolchain: "${version.substringBeforeLast('.')}.<caret>123" }""",
            version, """Workspace { toolchain: "$version<caret>" }""", "workspace.blood")
        assertEmpty(names("""Package { version: "<caret>" }"""))
    }

    fun testPathsAndEntryPointsRespectSourceLayout() {
        myFixture.addFileToProject("lib/code/main.blood", "namespace app\npub fn main() {}")
        myFixture.addFileToProject("lib/code/admin.blood", "namespace app.admin\npub fn main() {}")
        myFixture.addFileToProject("lib/code/tmp.blood", "namespace tmp\npub fn main() {}")
        myFixture.addFileToProject("lib/code/no.blood", "namespace no\npriv fn main() {}")
        myFixture.addFileToProject("lib/other.blood", "namespace other\npub fn main() {}")
        myFixture.addFileToProject("src/file.blood", "namespace other\npub fn main() {}")
        myFixture.addFileToProject("lib/code/child/package.blood", """Package { name: "child" }""")
        myFixture.addFileToProject("lib/code/child/main.blood", "namespace child\npub fn main() {}")
        assertEquals(setOf("lib", "src"), names("""Package { src: "<caret>" }"""))
        complete("""Package { src: "lib/c<caret>" }""", "lib/code", """Package { src: "lib/code<caret>" }""")
        val code = """Package { name: "app", src: "lib/code", unloaded: ["lib/code/tmp.blood"], entry: "<caret>" }"""
        assertEquals(setOf("app.main", "app.admin.main"), names(code))
        complete(code.replace("<caret>", "app.ad<caret>"), "app.admin.main", code.replace("<caret>", "app.admin.main<caret>"))
    }

    fun testSourcePathSegmentsStayInPackage() {
        for (dir in listOf("lib/-dir", "lib/bin", "lib/not valid", "lib/@bad")) {
            myFixture.addFileToProject("$dir/code.blood", "namespace app")
        }
        assertEquals(setOf("lib/-dir", "lib/bin"), names("""Package { src: "lib/<caret>" }"""))
        assertEmpty(names("""Package { src: "../<caret>" }"""))
    }
}

class BloodManifestPopupTest : CompletionAutoPopupTestCase() {
    fun testPopupAfterColonInStandalonePackage() {
        val version = installedToolchainVersion()
        myFixture.configureByText("package.blood", "Package { toolchain:<caret> }")
        type(" ")
        if (version == null) {
            assertNull(myFixture.lookup)
            return
        }
        assertEquals(listOf(version), lookup.items.map { it.lookupString })
        type("\t")
        myFixture.checkResult("""Package { toolchain: "$version<caret>" }""")
    }

    fun testToolchainPopupAfterFieldAndQuote() {
        val version = installedToolchainVersion()
        myFixture.configureByText("package.blood", """Package { name: "app", <caret> }""")
        type("too\t")
        myFixture.checkResult("""Package { name: "app", toolchain: "<caret>" }""")
        if (version == null) {
            assertNull(myFixture.lookup)
            return
        }
        assertEquals(listOf(version), lookup.items.map { it.lookupString })
        type("\t")
        myFixture.checkResult("""Package { name: "app", toolchain: "$version<caret>" }""")
        myFixture.configureByText("workspace.blood", "Workspace { toolchain: <caret> }")
        type("\"")
        assertEquals(listOf(version), lookup.items.map { it.lookupString })
    }

    fun testSourceAndCapabilityPopup() {
        myFixture.configureByText("package.blood", """Package { deps: [Dep { name: "csv", source: <caret> }] }""")
        type(".")
        assertContainsElements(lookup.items.map { it.lookupString }, "Blood", "Git", "Path")
        type("Pa\t")
        myFixture.checkResult("""Package { deps: [Dep { name: "csv", source: .Path { path: "<caret>" } }] }""")
        myFixture.configureByText("package.blood", "Package { caps: <caret> }")
        type("[")
        assertContainsElements(lookup.items.map { it.lookupString }, "Fs", "Clock")
        type("Cl\t")
        myFixture.checkResult("Package { caps: [.Clock<caret>] }")
    }
}
