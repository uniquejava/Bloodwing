package io.github.uniquejava.bloodwing.toolchain

import com.intellij.openapi.util.SystemInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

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
        Files.createSymbolicLink(root.resolve("default"), Path.of("toolchains/v0.0.9"))
        assertEquals("0.0.9", installedToolchainVersion(root))
    }

    @Test fun windowsInstallerAndVersionedStore() {
        val local = folder.root.toPath()
        fun install(root: Path) {
            Files.createDirectories(root.resolve("bin"))
            Files.writeString(root.resolve("bin/blood.exe"), "binary")
            val share = Files.createDirectories(root.resolve("share/blood"))
            Files.writeString(share.resolve("std-store.current"), "std-store-abc\n")
            Files.writeString(Files.createDirectory(share.resolve("std-store-abc")).resolve("sysroot.k2"), "index")
        }
        install(local.resolve("Blood/toolchains/v0.0.8"))
        assertEquals("0.0.8", windowsToolchainVersion(local))
        val root = local.resolve("Programs/Blood")
        install(root)
        Files.writeString(root.resolve(".blood-install-manifest.json"), """{"product":"blood","version":"0.0.12"}""")
        assertEquals("0.0.12", windowsToolchainVersion(local))
        Files.writeString(root.resolve("share/blood/std-store.current"), "../escape")
        assertEquals("0.0.8", windowsToolchainVersion(local))
    }
}
