package io.github.uniquejava.bloodwing.toolchain

import com.intellij.openapi.util.SystemInfo
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

private val versionDirectory = Regex("""v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)""")

private fun toolchainRoot(): Path? = if (SystemInfo.isWindows) {
    System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let { Path.of(it, "Blood") }
} else {
    Path.of(System.getProperty("user.home"), ".blood")
}

/** Read the installer's default link first. Completion never runs Blood or dispatches a project pin. */
internal fun installedToolchainVersion(root: Path? = toolchainRoot()): String? {
    val installs = root?.resolve("toolchains") ?: return null
    val default = try {
        root.resolve(Files.readSymbolicLink(root.resolve("default"))).normalize()
    } catch (_: IOException) {
        null
    }
    if (default?.parent == installs && default.isInstalled()) return default.fileName.toString().drop(1)
    return installs.toFile().listFiles()?.asSequence()?.map { it.toPath() }?.filter { it.isInstalled() }
        ?.map { it.fileName.toString().drop(1) }
        ?.maxWithOrNull(compareBy({ it.substringBefore('.').toBigInteger() },
            { it.substringAfter('.').substringBefore('.').toBigInteger() }, { it.substringAfterLast('.').toBigInteger() }))
}

private fun Path.isInstalled(): Boolean {
    val name = fileName.toString()
    if (name.length > 65 || !versionDirectory.matches(name) || !Files.isDirectory(this, NOFOLLOW_LINKS)) return false
    val compiler = resolve(if (SystemInfo.isWindows) "bin/blood.exe" else "blood")
    if (!compiler.isNonempty() || !Files.isExecutable(compiler)) return false
    return compiler.resolveSibling("std-store/sysroot.k2").isNonempty() ||
        SystemInfo.isWindows && resolve("share/blood/std-store/sysroot.k2").isNonempty()
}

private fun Path.isNonempty() = Files.isRegularFile(this, NOFOLLOW_LINKS) && toFile().length() > 0
