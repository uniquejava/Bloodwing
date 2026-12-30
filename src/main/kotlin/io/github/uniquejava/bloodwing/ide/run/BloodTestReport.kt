package io.github.uniquejava.bloodwing.ide.run

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.Strictness

internal data class BloodTest(
    val name: String,
    val path: String?,
    val stop: String,
    val detail: String,
    val cached: Boolean = false,
    val stdout: String = "",
    val stderr: String = "",
) {
    val failed get() = stop == "Failed" || stop == "Crash" || stop == "Timeout"
}

internal data class BloodTestReport(val tests: List<BloodTest>, val summary: String)

private val gson = GsonBuilder().setStrictness(Strictness.STRICT).create()

// Validate the whole receipt before emitting any passes. --list and interrupted runs
// can both contain choices without an execution result.
internal fun readTestReport(output: String, exitCode: Int): BloodTestReport {
    val report = try {
        gson.fromJson(output, JsonObject::class.java)
    } catch (_: JsonParseException) {
        null
    } ?: invalid("expected a JSON object")
    require(report.count("exit_code") == exitCode) { "Blood process stopped with exit code $exitCode" }
    val refusals = report.refusalText()
    require(refusals.isEmpty()) { refusals }

    val choices = report.rows("choices").map(::choice)
    val tests = choices + report.rows("exclusions").map {
        BloodTest(it.text("name"), null, "Skipped", it.text("why"))
    }
    if (tests.isEmpty()) invalid("no test results")
    if (tests.any { it.name.isEmpty() } || tests.distinctBy { it.name }.size != tests.size) invalid("missing or duplicate name")

    val passed = tests.count { it.stop == "Complete" }
    val failed = tests.count { it.failed }
    val cached = tests.count { it.cached }
    val counts = mapOf(
        "picked" to choices.size, "executed" to choices.size - cached, "cached" to cached,
        "passed" to passed, "failed" to failed, "skipped" to tests.count { it.stop == "Skipped" },
        "refused" to 0, "omitted" to 0,
    )
    for ((key, expected) in counts) if (report.count(key) != expected) invalid("inconsistent $key count")
    if (report.flag("ok") != (failed == 0) || exitCode != (if (failed == 0) 0 else 1)) invalid("inconsistent status")
    return BloodTestReport(tests, counts.entries.joinToString(" "))
}

private fun choice(row: JsonObject): BloodTest {
    val observation = row["observation"]?.takeIf { it.isJsonObject }?.asJsonObject ?: invalid("missing observation")
    val test = BloodTest(
        row.text("name"), row["path"]?.let { row.text("path") }, observation.text("stop"), observation.text("detail"),
        row.flag("cached"), observation.text("stdout"), observation.text("stderr"),
    )
    if (!test.failed && test.stop != "Complete" && test.stop != "Skipped") invalid("unknown result ${test.stop}")
    val ran = observation.count("ran")
    if (ran <= 0 || (test.stop == "Complete" && ran != row.count("cases"))) invalid("incomplete cases for ${test.name}")
    return test
}

internal fun JsonObject.refusalText() = rows("refusals").joinToString("\n") { "${it.text("name")}: ${it.text("why")}" }

private fun JsonObject.rows(key: String) = get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.map {
    if (!it.isJsonObject) invalid(key)
    it.asJsonObject
} ?: invalid(key)

private fun JsonObject.field(key: String) = get(key)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: invalid(key)
private fun JsonObject.text(key: String) = field(key).takeIf { it.isString }?.asString ?: invalid(key)
private fun JsonObject.count(key: String) = field(key).takeIf { it.isNumber }?.asString?.toIntOrNull() ?: invalid(key)
private fun JsonObject.flag(key: String) = field(key).takeIf { it.isBoolean }?.asBoolean ?: invalid(key)
private fun invalid(reason: String): Nothing = throw IllegalArgumentException("Invalid Blood test output ($reason)")
