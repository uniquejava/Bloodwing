package io.github.uniquejava.bloodwing.ide.run

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.Strictness

internal enum class TestOutcome { PASSED, SKIPPED, FAILED, ERROR, REFUSED }

internal data class BloodTestResult(
    val id: BloodTestId,
    val outcome: TestOutcome,
    val detail: String,
    val cached: Boolean = false,
    val executed: Boolean = false,
    val stdout: String = "",
    val stderr: String = "",
) {
    val failed get() = outcome == TestOutcome.FAILED || outcome == TestOutcome.ERROR
}

internal data class BloodTestReport(val tests: List<BloodTestResult>, val summary: String, val problem: String)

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
    val refusals = report.rows("refusals")
    val picked = report.rows("choices")
    // A compile error in one test can coexist with completed results for its siblings.
    val choices = picked.filterNot { refusals.isNotEmpty() && it["observation"]?.isJsonNull == true }.map(::choice)
    val (blocked, completed) = choices.partition { it.outcome == TestOutcome.REFUSED }
    if (blocked.isNotEmpty() && refusals.isEmpty()) invalid("missing refusal")
    val tests = completed + report.rows("exclusions").map {
        BloodTestResult(BloodTestId(it.text("name"), null), TestOutcome.SKIPPED, it.text("why"))
    }
    if (tests.isEmpty() && refusals.isEmpty()) invalid("no test results")
    if (tests.any { it.id.name.isEmpty() } || tests.distinctBy { it.id }.size != tests.size) invalid("missing or duplicate test")

    val passed = tests.count { it.outcome == TestOutcome.PASSED }
    val failed = tests.count { it.failed }
    val cached = choices.count { it.cached }
    val counts = mapOf(
        "picked" to picked.size, "executed" to choices.count { it.executed }, "cached" to cached,
        "passed" to passed, "failed" to failed, "skipped" to tests.count { it.outcome == TestOutcome.SKIPPED },
        "refused" to refusals.size,
    )
    for ((key, expected) in counts) if (report.count(key) != expected) invalid("inconsistent $key count")
    val expectedExit = when {
        failed > 0 -> 1
        refusals.isNotEmpty() -> 2
        else -> 0
    }
    if (report.flag("ok") != (expectedExit == 0) || exitCode != expectedExit) invalid("inconsistent status")
    val summary = counts.entries.joinToString(" ") + " omitted=${report.count("omitted")}"
    val problem = buildString {
        append(report.refusalText())
        for (result in blocked) {
            appendLine()
            append(result.stdout)
            append(result.stderr)
        }
    }
    return BloodTestReport(tests, summary, problem)
}

private fun choice(row: JsonObject): BloodTestResult {
    val observation = row["observation"]?.takeIf { it.isJsonObject }?.asJsonObject ?: invalid("missing observation")
    val stop = observation.text("stop")
    val outcome = when (stop) {
        "Complete" -> TestOutcome.PASSED
        "Skipped" -> TestOutcome.SKIPPED
        "Gap", "Drift" -> TestOutcome.REFUSED
        "Failed" -> TestOutcome.FAILED
        "Crash", "Timeout" -> TestOutcome.ERROR
        else -> invalid("unknown result $stop")
    }
    val ran = observation.count("ran")
    if (outcome == TestOutcome.PASSED && (ran == 0 || ran != row.count("cases"))) invalid("incomplete cases")
    if (outcome == TestOutcome.SKIPPED && ran == 0) invalid("missing skip result")
    val cached = row.flag("cached")
    return BloodTestResult(
        BloodTestId(row.text("name"), row["path"]?.let { row.text("path") }),
        outcome, observation.text("detail").ifEmpty { stop },
        cached = cached, executed = !cached && ran > 0,
        stdout = observation.text("stdout"), stderr = observation.text("stderr"),
    )
}

internal fun JsonObject.refusalText() = rows("refusals").joinToString("\n") { "${it.text("name")}: ${it.text("why")}" }

private fun JsonObject.rows(key: String) = get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.map {
    if (!it.isJsonObject) invalid(key)
    it.asJsonObject
} ?: invalid(key)

private fun JsonObject.field(key: String) = get(key)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: invalid(key)
private fun JsonObject.text(key: String) = field(key).takeIf { it.isString }?.asString ?: invalid(key)
private fun JsonObject.count(key: String): Int {
    val value = field(key).takeIf { it.isNumber }?.asString?.toIntOrNull()
    return value?.takeIf { it >= 0 } ?: invalid(key)
}
private fun JsonObject.flag(key: String) = field(key).takeIf { it.isBoolean }?.asBoolean ?: invalid(key)
private fun invalid(reason: String): Nothing = throw IllegalArgumentException("Invalid Blood test output ($reason)")
