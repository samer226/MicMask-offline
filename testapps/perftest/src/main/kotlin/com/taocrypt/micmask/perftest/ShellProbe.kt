package com.taocrypt.micmask.perftest

import java.io.File

/**
 * Entry point of the shell process (one process per model × tier):
 *   app_process ... com.taocrypt.micmask.perftest.ShellProbe header [q9]
 *   app_process ... com.taocrypt.micmask.perftest.ShellProbe <model file> <tier> [q6|q9]
 * qnntest-9: environment variable MICMASK_LIBDIR = the app's nativeLibraryDir (where LiteRT looks for MediaTek's compiler plugin / dispatch library),
 *   MICMASK_LRTCACHE = root folder of the compile cache (writable by the shell, /data/local/tmp/micmask-lrtcache by default)
 */
object ShellProbe {
    @JvmStatic fun main(args: Array<String>) {
        val out: (String) -> Unit = { println(it); System.out.flush() }
        try {
            if (args.getOrNull(0) == "header") { Probe.header(out, "shell process"); if (args.getOrNull(1) == "q9") LiteRtProbe.header(out, System.getenv("MICMASK_LIBDIR")) }
            else if (args.getOrNull(0) == "stress") TierStress.run(File(args[1]), File(args[2]), args.getOrNull(3)?.toIntOrNull() ?: 60, args.getOrNull(4)?.toIntOrNull() ?: 4, args.getOrNull(5)?.toIntOrNull() ?: 3, out)
            else if (args.getOrNull(2) == "q9") LiteRtProbe.runOne9(File(args[0]), args[1], System.getenv("MICMASK_LIBDIR"),
                File(System.getenv("MICMASK_LRTCACHE") ?: "/data/local/tmp/micmask-lrtcache").also { it.mkdirs() }, out)
            else if (args.getOrNull(2) == "q6") Probe.runOne6(File(args[0]), args[1], System.getenv("MICMASK_QNN_DIR"), System.getenv("MICMASK_QNN_NOPREP"), out)
            else Probe.runOne(File(args[0]), args[1], out)
        } catch (t: Throwable) {
            out("error in the shell test: $t"); t.stackTrace.take(8).forEach { out("  at $it") }
        }
        System.exit(0)
    }
}
