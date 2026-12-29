package io.github.uniquejava.bloodwing.toolchain

import com.intellij.openapi.util.SystemInfo
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

private val version = Regex("""(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)""")
private val installerVersion = Regex(""""version"\s*:\s*"([^"]+)"""")
private val storeSlot = Regex("""std-store-[A-Za-z0-9._-]{1,118}""")

/** Completion never runs Blood or dispatches a project pin. */
internal fun installedToolchainVersion(): String? = if (SystemInfo.isWindows) {
    System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let { windowsToolchainVersion(Path.of(it)) }
} else {
    installedToolchainVersion(Path.of(System.getProperty("user.home"), ".blood"))
}

internal fun installedToolchainVersion(root: Path): String? {
    val installs = root.resolve("toolchains")
    val default = try {
        root.resolve(Files.readSymbolicLink(root.resolve("default"))).normalize()
    } catch (_: IOException) {
        null
    }
    if (default?.parent == installs) default.installedVersion()?.let { return it }
    return newest(installs.toFile().listFiles().orEmpty().mapNotNull { it.toPath().installedVersion() })
}

private fun Path.installedVersion(): String? {
    val name = fileName.toString()
    val number = name.removePrefix("v")
    if (!name.startsWith('v') || !number.isVersion() || !Files.isDirectory(this, NOFOLLOW_LINKS)) return null
    val binary = resolve("blood")
    return number.takeIf { binary.isNonempty() && Files.isExecutable(binary) && hasStore("std-store") }
}

// The PowerShell installer and the compiler's versioned installations have separate roots.
internal fun windowsToolchainVersion(local: Path): String? {
    val root = local.resolve("Programs/Blood")
    val candidates = buildList {
        if (root.isWindowsInstall()) {
            val manifest = root.resolve(".blood-install-manifest.json").readSmallFile(65536)
            val installed = installerVersion.find(manifest)?.groupValues?.get(1)
            if (installed != null && installed.isVersion()) add(installed)
        }
        for (dir in local.resolve("Blood/toolchains").toFile().listFiles().orEmpty()) {
            val number = dir.name.removePrefix("v")
            if (dir.name.startsWith('v') && number.isVersion() && dir.toPath().isWindowsInstall()) add(number)
        }
    }
    return newest(candidates)
}

private fun Path.isWindowsInstall(): Boolean {
    if (!resolve("bin/blood.exe").isNonempty()) return false
    for (base in listOf(resolve("bin"), resolve("share/blood"))) {
        val slot = base.resolve("std-store.current").readSmallFile(512).trim()
        if (slot.matches(storeSlot) && ".." !in slot && base.hasStore(slot)) return true
        if (base.hasStore("std-store")) return true
    }
    return false
}

private fun Path.hasStore(name: String) = Files.isDirectory(resolve(name), NOFOLLOW_LINKS) &&
    resolve(name).resolve("sysroot.k2").isNonempty()

private fun Path.isNonempty() = Files.isRegularFile(this, NOFOLLOW_LINKS) && toFile().length() > 0

private fun Path.readSmallFile(limit: Int): String = try {
    if (isNonempty() && Files.size(this) <= limit) Files.readString(this) else ""
} catch (_: IOException) {
    ""
}

private fun String.isVersion() = length <= 64 && matches(version)

private fun newest(versions: List<String>): String? = versions.map { it.split('.').map(String::toBigInteger) }
    .maxWithOrNull(compareBy({ it[0] }, { it[1] }, { it[2] }))?.joinToString(".")
