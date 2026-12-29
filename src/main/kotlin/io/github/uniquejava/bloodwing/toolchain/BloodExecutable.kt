package io.github.uniquejava.bloodwing.toolchain

import com.intellij.openapi.util.SystemInfo
import com.intellij.util.EnvironmentUtil
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

private val EXECUTABLE = if (SystemInfo.isWindows) "blood.exe" else "blood"

/** `blood` from PATH, else from where its installers put it: GUI apps often don't see the shell's PATH. */
internal fun findBlood(home: Path = Path.of(System.getProperty("user.home"))): Path? {
    // EnvironmentUtil reads the login shell's PATH where it can.
    val onPath = EnvironmentUtil.getValue("PATH").orEmpty().split(File.pathSeparator)
        .filter { it.isNotBlank() }
        .map { File(it, EXECUTABLE) }
        .firstOrNull { it.isFile && it.canExecute() }
    return onPath?.toPath() ?: installedBlood(home)
}

internal fun installedBlood(home: Path): Path? {
    val candidates = listOfNotNull(
        home.resolve(".blood/bin"),
        home.resolve(".local/blood"),
        System.getenv("LOCALAPPDATA")?.takeIf { SystemInfo.isWindows }?.let { Path.of(it, "Programs", "Blood", "bin") },
    )
    return candidates.map { it.resolve(EXECUTABLE) }.firstOrNull(Files::isExecutable)
}
