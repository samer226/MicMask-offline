package com.taocrypt.micmask

import kotlin.math.roundToInt

/**
 * "Pin inference to big cores" when there is no benchmark configuration (ai_pin, on by default): restores the alpha.27 behaviour.
 *
 * alpha.27 used `taskset -ap` in the injection process (uid 2000) after every load / hot switch to pin the whole process to the big cores; from alpha.28 (PR #3)
 * with no benchmark configuration it is always left to the system scheduler, so the default behaviour changed on Snapdragon and similar models. This restores only the non-Dimensity, no-benchmark-configuration path,
 * and switches to [CpuPin]'s per-thread affinity: only the feature / synthesis threads and the ORT / NEON helper threads they create are pinned;
 * capture, playback and Binder threads are left as they are (the PR #3 convention), restored when the engine is released.
 * Dimensity still uses system scheduling + runtime adaptation; with a benchmark configuration, the core allocation in that configuration prevails. Pure logic, easy to unit-test.
 */
object RvcDefaultPin {
    data class Plan(val cores: List<Int>, val reason: String) {
        val pinned get() = cores.isNotEmpty()
    }

    fun plan(mediaTek: Boolean, measured: Boolean, pinBig: Boolean, shell: Boolean,
             affinityJni: Boolean, bigCores: () -> List<Int>): Plan {
        if (measured) return Plan(emptyList(), "the speed test settings bring their own core placement")
        if (mediaTek) return Plan(emptyList(), "Dimensity phone, left to the system's scheduling")
        if (!pinBig) return Plan(emptyList(), "switch is off, left to the system's scheduling")
        // alpha.27's pinSelf only takes effect in the shell (uid 2000); the app process (including in-process injection and file voice changing) is not pinned
        if (!shell) return Plan(emptyList(), "not in the shell injection process")
        if (!affinityJni) return Plan(emptyList(), "thread affinity interface not available")
        val big = bigCores().distinct().sorted()
        if (big.size < 2) return Plan(emptyList(), "big and small cores can't be told apart, or all are performance cores")
        return Plan(big, "bound to the big cores")
    }

    /**
     * alpha.27 CpuPin.bigCores: first exclude little cores by CPU microarchitecture; when the microarchitecture can't be fully read, cores with frequency ≥ 1.8 GHz or ≥ 70% of the highest frequency count as big.
     * Returns empty (= no pinning) when all are performance cores or only 1 remains. Sorted by highest frequency descending.
     */
    fun legacyBig(maxKhz: Map<Int, Long>, parts: Map<Int, Int>, littleParts: Set<Int>): List<Int> {
        if (maxKhz.isEmpty()) return emptyList()
        val top = maxKhz.values.max()
        val pick = if (parts.isNotEmpty() && maxKhz.keys.all { parts.containsKey(it) }) {
            maxKhz.filterKeys { parts[it] !in littleParts }
        } else {
            if (maxKhz.values.distinct().size < 2) return emptyList()
            maxKhz.filterValues { it >= 1_800_000L || it * 10 >= top * 7 }
        }
        if (pick.size == maxKhz.size || pick.size < 2) return emptyList()
        return pick.entries.sortedByDescending { it.value }.map { it.key }
    }

    data class Threads(val feat: Int, val syn: Int, val serial: Boolean)

    /**
     * Thread counts when alpha.27 pins to big cores (n = number of big cores):
     * - Default 3/4: if the total ≤ n+1, use parallel as is; otherwise serial, with n threads each for feature / synthesis;
     * - Manual setting: if the total > n+1, scale down proportionally to a total of n+1 and still run parallel; otherwise use as is.
     */
    fun threads(feat: Int, syn: Int, defaultFeat: Int, defaultSyn: Int, big: Int): Threads {
        if (feat != defaultFeat || syn != defaultSyn) {
            if (big >= 2 && feat + syn > big + 1) {
                val total = big + 1
                val f = (total * feat.toFloat() / (feat + syn)).roundToInt().coerceIn(1, total - 1)
                return Threads(f, total - f, false)
            }
            return Threads(feat, syn, false)
        }
        if (big < 2 || feat + syn <= big + 1) return Threads(feat, syn, false)
        return Threads(big, big, true)
    }

    /**
     * The "default pin to big cores" baseline in benchmarking ("CPU/NEON experimental benchmark" / Dimensity joint benchmark): the setup that would actually run when there is no benchmark configuration
     * ([plan] pin to big cores + the thread / serial rules of [threads]). It can be reproduced exactly only when the baseline's big cores equal the FAST core group the benchmark can express;
     * otherwise it returns null (the log says it was skipped). With Dimensity, switch off, not in shell, or big/little cores indistinguishable, [plan] doesn't pin at all → no baseline (system scheduling is already a candidate).
     */
    fun calBaseline(plan: Plan, fast: List<Int>, feat: Int, syn: Int, defaultFeat: Int, defaultSyn: Int): Threads? {
        if (!plan.pinned || plan.cores.toSet() != fast.toSet()) return null
        val t = threads(feat, syn, defaultFeat, defaultSyn, plan.cores.size)
        return Threads(t.feat.coerceIn(1, 8), t.syn.coerceIn(1, 8), t.serial)
    }

    /**
     * Old performance test (non-Dimensity "Performance test") compares per-block time of thread combinations: parallel = the slower of the two stages, serial = the sum of the two.
     * The default 3/4 runs serial under the alpha.27 rule when big cores are few ([threads]); previously it was always counted as parallel, which made the serial baseline look too fast.
     */
    fun benchCost(featMs: Int, synMs: Int, serial: Boolean): Int = if (serial) featMs + synMs else maxOf(featMs, synMs)

    /** A candidate is clearly faster than the current best (5 ms or more faster per block), or within 5 ms but saves 5 ms or more across the two stages combined */
    fun benchBetter(cost: Int, sum: Int, bestCost: Int, bestSum: Int): Boolean =
        cost < bestCost - 5 || (cost <= bestCost + 5 && sum < bestSum - 5)
}
