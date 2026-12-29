package io.github.uniquejava.bloodwing.lang.std

import io.github.uniquejava.bloodwing.lang.analysis.BloodSymbol

/** Common public paths from Blood 0.0.26 (blood map --sig std and blood show for service operations). */
internal object BloodStd {
    private const val IO = "fails { std.sys.IoError }"

    val preludeDerives = listOf("Copy", "Eq", "Ord", "Hash", "Default", "Show")
    val stdDerives = preludeDerives + "Json"

    val services = listOf(
        "std.sys.Stdio", "std.sys.Fs", "std.sys.Env", "std.sys.Clock", "std.sys.Process", "std.sys.Random",
        "std.sys.Net", "std.sys.Dns", "std.sys.Tty", "std.sys.Poll", "std.sys.Signals", "std.sys.Threads",
        "std.tasks.Tasks", "std.os.Libc", "std.mem.Arena", "std.Log",
    ).map { BloodSymbol(it, "service") }

    val errors = listOf(
        "std.sys.IoError", "std.sys.Nonzero", "std.NotFound", "std.Malformed", "std.Overflow",
        "std.tasks.Timeout", "std.tasks.Cancelled", "std.json.Bad", "std.os.Errno",
    ).map { BloodSymbol(it, "struct") }

    private val symbols = services + errors + listOf(
        BloodSymbol("std.Vec", "struct"), BloodSymbol("std.Map", "struct"), BloodSymbol("std.Set", "struct"),
        BloodSymbol("std.Option", "enum"), BloodSymbol("std.Result", "enum"), BloodSymbol("std.sys.Host", "layer"),
        BloodSymbol("std.sys.Command", "struct"), BloodSymbol("std.sys.Output", "struct"),
        BloodSymbol("std.time.Duration", "struct"), BloodSymbol("std.time.Timestamp", "struct"),
        BloodSymbol("std.bytes.Bytes", "struct"), BloodSymbol("std.sys.Stdio.Capture", "layer"),
        call("std.sys.Stdio.write_out", "", "bytes: [u8]", effects = IO),
        call("std.sys.Stdio.write_out_no_sigpipe", "", "bytes: [u8]", effects = IO),
        call("std.sys.Stdio.write_out_or_broken_pipe", "bool", "bytes: [u8]", effects = IO),
        call("std.sys.Stdio.write_err_bytes", "", "bytes: [u8]", effects = IO),
        call("std.sys.Stdio.write_err_bytes_no_sigpipe", "", "bytes: [u8]", effects = IO),
        call("std.sys.Stdio.eprintln", "", "s: str"),
        call("std.sys.Stdio.read_in", "u64", "mut into: std.bytes.Bytes", effects = IO),
        call("std.sys.Stdio.read_in_max", "u64", "mut _into: std.bytes.Bytes", "_max_bytes: u64", effects = IO),
        call("std.sys.Stdio.read_all_bytes", "std.bytes.Bytes", "cap: u64", effects = IO),
        call("std.sys.Stdio.stdin_stat", "Option<std.sys.Stat>"),
        call("std.sys.Stdio.is_tty", "bool", "fd: i32"),
        call("std.sys.Stdio.Capture.stdout_text", "str", effects = "fails { std.Malformed }"),
        call("std.sys.Stdio.Capture.stderr_text", "str", effects = "fails { std.Malformed }"),
        call("std.sys.Stdio.Capture.feed_text", "", "s: str"),
        call("std.sys.Fs.read", "Vec<u8>", "path: str", effects = IO),
        call("std.sys.Fs.read_text", "str", "path: str", effects = "fails { std.sys.IoError, std.Malformed }"),
        call("std.sys.Fs.write", "", "path: str", "bytes: Vec<u8>", effects = IO),
        call("std.sys.Fs.exists", "bool", "path: str", effects = IO),
        call("std.sys.Fs.list", "Vec<std.sys.DirEntry>", "dir: str", effects = IO),
        call("std.sys.write_text", "", "path: str", "text: str", effects = IO),
        call("std.sys.Env.arg", "Option<str>", "i: u64"),
        call("std.sys.Env.var", "Option<str>", "name: str"),
        call("std.sys.Env.hostname", "str", effects = IO),
        call("std.sys.Clock.now", "u64"),
        call("std.sys.Clock.wall", "std.time.Timestamp"),
        call("std.sys.Clock.sleep", "", "d: std.time.Duration"),
        call("std.sys.command", "std.sys.Command", "program: str"),
        call("std.sys.Process.run", "std.sys.Output", "cmd: std.sys.Command", effects = "fails { std.sys.IoError, std.sys.Nonzero }"),
        call("std.sys.Process.pid", "u32"),
        call("std.sys.Process.self_path", "str", effects = IO),
        call("std.sys.Random.bytes", "Vec<u8>", "n: u64", effects = "fails { std.os.Errno }"),
        call("std.tasks.sleep", "", "d: std.time.Duration", effects = "fails { std.tasks.Cancelled }"),
        call("std.time.millis", "std.time.Duration", "n: i64"),
        call("std.time.seconds", "std.time.Duration", "n: i64"),
        call("std.os.args", "Vec<str>"),
        call("std.text.join", "str", "parts: Vec<str>", "sep: str"),
        call("std.text.show", "str", "x: T"),
        call("std.bytes.of_str", "Vec<u8>", "s: str"),
        call("std.bytes.Bytes.new", "std.bytes.Bytes"),
        call("std.bytes.Bytes.with_capacity", "std.bytes.Bytes", "cap: u64"),
        call("std.num.parse_u64", "u64", "s: str", effects = "fails { std.Malformed, std.Overflow }"),
        call("std.num.parse_i64", "i64", "s: str", effects = "fails { std.Malformed, std.Overflow }"),
        call("std.num.parse_f64", "f64", "s: str", effects = "fails { std.Malformed }"),
        call("std.path.join", "str", "base: str", "child: str"),
        call("std.path.parent", "str", "p: str", effects = "fails { NotFound }"),
        call("std.path.normalize", "str", "p: str"),
        call("std.json.encode", "str", "x: T"),
        call("std.json.decode", "T", "text: str", effects = "fails { std.json.Bad }"),
    )

    // Build immediate children once. A service such as Stdio can itself have children.
    private fun index(entries: List<BloodSymbol>): Map<String, List<BloodSymbol>> {
        val paths = mutableMapOf<String, MutableMap<String, BloodSymbol>>()
        for (entry in entries) {
            var name = entry.name
            while ('.' in name) {
                val parent = name.substringBeforeLast('.')
                val child = name.substringAfterLast('.')
                val members = paths.getOrPut(parent) { linkedMapOf() }
                if (name == entry.name) members[child] = entry.copy(name = child)
                else members.putIfAbsent(child, BloodSymbol(child, "namespace"))
                name = parent
            }
        }
        return paths.mapValues { it.value.values.toList() }
    }

    private val all = index(symbols) + BloodMembers.constructors.mapKeys { "std." + it.key }
    private val needs = index(services)
    private val fails = index(errors)

    fun members(path: String, clause: String?): List<BloodSymbol> = when (clause) {
        "needs" -> needs[path]
        "fails" -> fails[path]
        else -> all[path]
    }.orEmpty()
}
