package io.github.uniquejava.bloodwing.toolchain

import com.intellij.openapi.util.SystemInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class BloodManifestVersionTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun preferDefaultThenNewestCompleteInstallation() {
        assumeFalse(SystemInfo.isWindows)
        val root = folder.root.toPath()
        assertNull(installedToolchainVersion(root))
        for (version in listOf("0.0.9", "0.0.10", "0.1.0", "01.2.3", "1.2.3-dev")) {
            val dir = Files.createDirectories(root.resolve("toolchains/v$version"))
            Files.writeString(dir.resolve("blood"), "binary").toFile().setExecutable(true)
            if (version != "0.1.0") {
                val store = Files.createDirectory(dir.resolve("std-store"))
                Files.writeString(store.resolve("sysroot.k2"), "index")
            }
        }
        assertEquals("0.0.10", installedToolchainVersion(root))
        Files.createSymbolicLink(root.resolve("default"), java.nio.file.Path.of("toolchains/v0.0.9"))
        assertEquals("0.0.9", installedToolchainVersion(root))
    }
}
