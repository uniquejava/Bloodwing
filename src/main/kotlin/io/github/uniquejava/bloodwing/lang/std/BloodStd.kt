package io.github.uniquejava.bloodwing.lang.std

import io.github.uniquejava.bloodwing.lang.analysis.BloodSymbol

/** Common public paths from Blood 0.0.26 (blood map --sig std and blood show for service operations). */
internal object BloodStd {
    private const val IO = "fails { std.sys.IoError }"
    private fun call(name: String, args: String, type: String = "") =
        BloodSymbol(name, type, if (args.isEmpty()) emptyList() else args.split(", "))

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
        call("std.sys.Stdio.write_out", "bytes: [u8]", IO),
        call("std.sys.Stdio.write_out_no_sigpipe", "bytes: [u8]", IO),
        call("std.sys.Stdio.write_out_or_broken_pipe", "bytes: [u8]", "bool $IO"),
        call("std.sys.Stdio.write_err_bytes", "bytes: [u8]", IO),
        call("std.sys.Stdio.write_err_bytes_no_sigpipe", "bytes: [u8]", IO),
        call("std.sys.Stdio.eprintln", "s: str"),
        call("std.sys.Stdio.read_in", "mut into: std.bytes.Bytes", "u64 $IO"),
        call("std.sys.Stdio.read_in_max", "mut _into: std.bytes.Bytes, _max_bytes: u64", "u64 $IO"),
        call("std.sys.Stdio.read_all_bytes", "cap: u64", "std.bytes.Bytes $IO"),
        call("std.sys.Stdio.stdin_stat", "", "Option<std.sys.Stat>"),
        call("std.sys.Stdio.is_tty", "fd: i32", "bool"),
        call("std.sys.Stdio.Capture.stdout_text", "", "str fails { std.Malformed }"),
        call("std.sys.Stdio.Capture.stderr_text", "", "str fails { std.Malformed }"),
        call("std.sys.Stdio.Capture.feed_text", "s: str"),
        call("std.sys.Fs.read", "path: str", "Vec<u8> $IO"),
        call("std.sys.Fs.read_text", "path: str", "str fails { std.sys.IoError, std.Malformed }"),
        call("std.sys.Fs.write", "path: str, bytes: Vec<u8>", IO),
        call("std.sys.Fs.exists", "path: str", "bool $IO"),
        call("std.sys.Fs.list", "dir: str", "Vec<std.sys.DirEntry> $IO"),
        call("std.sys.write_text", "path: str, text: str", IO),
        call("std.sys.Env.arg", "i: u64", "Option<str>"),
        call("std.sys.Env.var", "name: str", "Option<str>"),
        call("std.sys.Env.hostname", "", "str $IO"),
        call("std.sys.Clock.now", "", "u64"),
        call("std.sys.Clock.wall", "", "std.time.Timestamp"),
        call("std.sys.Clock.sleep", "d: std.time.Duration"),
        call("std.sys.command", "program: str", "std.sys.Command"),
        call("std.sys.Process.run", "cmd: std.sys.Command", "std.sys.Output fails { std.sys.IoError, std.sys.Nonzero }"),
        call("std.sys.Process.pid", "", "u32"),
        call("std.sys.Process.self_path", "", "str $IO"),
        call("std.sys.Random.bytes", "n: u64", "Vec<u8> fails { std.os.Errno }"),
        call("std.tasks.sleep", "d: std.time.Duration", "fails { std.tasks.Cancelled }"),
        call("std.time.millis", "n: i64", "std.time.Duration"),
        call("std.time.seconds", "n: i64", "std.time.Duration"),
        call("std.os.args", "", "Vec<str>"),
        call("std.text.join", "parts: Vec<str>, sep: str", "str"),
        call("std.text.show", "x: T", "str"),
        call("std.bytes.of_str", "s: str", "Vec<u8>"),
        call("std.bytes.Bytes.new", "", "std.bytes.Bytes"),
        call("std.bytes.Bytes.with_capacity", "cap: u64", "std.bytes.Bytes"),
        call("std.num.parse_u64", "s: str", "u64 fails { std.Malformed, std.Overflow }"),
        call("std.num.parse_i64", "s: str", "i64 fails { std.Malformed, std.Overflow }"),
        call("std.num.parse_f64", "s: str", "f64 fails { std.Malformed }"),
        call("std.path.join", "base: str, child: str", "str"),
        call("std.path.parent", "p: str", "str fails { NotFound }"),
        call("std.path.normalize", "p: str", "str"),
        call("std.json.encode", "x: T", "str"),
        call("std.json.decode", "text: str", "T fails { std.json.Bad }"),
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
