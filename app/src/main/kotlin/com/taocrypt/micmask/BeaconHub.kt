package com.taocrypt.micmask

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.taocrypt.beacon.Beacon
import com.taocrypt.beacon.BeaconConfig
import com.taocrypt.beacon.Notice
import com.taocrypt.beacon.Slot

/**
 * Thin wrapper in the App around the Beacon backend (self-hosted: announcements / own recommendation slots / anonymous statistics / feedback).
 *
 * - Initialized only in the App main process ([MicMaskApp]); the Shizuku shell process (InjectorService etc.) does not go through Application and never calls this.
 * - When BEACON_* in BuildConfig is empty (source, local builds, forks) the SDK is off: [enabled]=false, all entry points are hidden and calls are no-ops.
 * - Statistics are reported only after the user ticks "agree to anonymous statistics" (ticked by default) in the first-launch consent dialog and agrees, or turns it on under About → Other.
 */
object BeaconHub {
    /** Version of the consent dialog (disclaimer + data collection notice); +1 on a substantive change so everyone re-confirms */
    const val CONSENT_VERSION = 2  // 2: alpha94 added basic statistics (always on) and anonymous statistics ticked by default
    private const val K_CONSENT = "consent_v"
    private const val K_SLOTS = "show_slots"

    @Volatile private var inited = false
    val enabled: Boolean get() = inited && Beacon.isEnabled

    /** Compose-observable: statistics switch, recommendation slot switch, config */
    @set:JvmName("setAnalyticsState") var analytics by mutableStateOf(false); private set
    /** The master switch for recommendation slots was removed (alpha94) and is always true; the field is kept for existing checks */
    val showSlots = true
    var config by mutableStateOf<BeaconConfig?>(null); private set

    /** Dialog announcements pending for this launch (snapshotted once when the config is first fetched) */
    val dialogQueue = mutableStateListOf<Notice>()
    /** Banner announcement for this launch (removed when dismissed) */
    val banners = mutableStateListOf<Notice>()
    private var queued = false
    /** Recommendation slots: picked once per position per launch, so recomposition does not shuffle them randomly */
    private val picked = HashMap<String, Slot?>()
    /** Multi-item positions (repo_list): ordered once per launch, so the order does not change on recomposition */
    private val pickedMulti = HashMap<String, List<Slot>>()

    fun init(app: Application) {
        if (inited) return
        val o = Beacon.Options(
            baseUrl = BuildConfig.BEACON_URL.trimEnd('/'),
            appId = BuildConfig.BEACON_APP_ID,
            clientKey = BuildConfig.BEACON_KEY,
            versionCode = BuildConfig.VERSION_CODE.toLong(),
            channel = "android",
            track = if (Regex("alpha|beta", RegexOption.IGNORE_CASE).containsMatchIn(BuildConfig.VERSION_NAME)) "beta" else "stable",
            debug = BuildConfig.DEBUG,
        )
        Beacon.init(app, o)
        appCtx = app.applicationContext
        clearLegacyDismiss(appCtx!!)
        inited = true
        analytics = Beacon.isAnalyticsEnabled()
        // Basic statistics are enabled only after consenting to the current version of the notice; a consent to an older version (v1) must be re-confirmed via the dialog
        Beacon.setEssentialEnabled(enabled && !consentNeeded(app))
        if (!Beacon.isEnabled) return
        config = Beacon.config
        installCrashHook()
        fetch()
    }

    fun fetch() {
        if (!enabled) return
        Beacon.fetchConfig { c ->
            config = c
            // Re-pick after the config refreshes
            synchronized(picked) { picked.clear() }
            synchronized(pickedMulti) { pickedMulti.clear() }
            if (!queued && c != null) {
                queued = true
                // Blocking announcements do not enter the queue (they are evaluated live from the config by [blockingNotice]); force-read (ack) announcements are treated as dialogs regardless of style and placed first
                val p = Beacon.pendingNotices().filter { it.force != "block" }
                dialogQueue.addAll(p.filter { it.style == "dialog" || it.force == "ack" }
                    .sortedWith(compareBy<Notice> { if (it.force == "ack") 0 else 1 }.thenByDescending { it.priority }))
                banners.addAll(p.filter { it.style == "banner" && it.force != "ack" }.sortedByDescending { it.priority })
            }
        }
    }

    // ------------------------------------------------ Consent

    fun consentNeeded(ctx: Context) = Prefs.main(ctx).getInt(K_CONSENT, 0) < CONSENT_VERSION

    /** Consent dialog "Agree and continue": records the version; the statistics switch follows the checkbox */
    fun acceptConsent(ctx: Context, stats: Boolean) {
        Prefs.main(ctx).edit().putInt(K_CONSENT, CONSENT_VERSION).apply()
        Beacon.setEssentialEnabled(enabled)
        setAnalytics(stats)
        L.i("Consent dialog v$CONSENT_VERSION: agreed, anonymous statistics=${stats && enabled}")
    }

    fun setAnalytics(on: Boolean) {
        val v = on && enabled
        Beacon.setAnalyticsEnabled(v)
        analytics = v
    }


    // ------------------------------------------------ Statistics

    /** Custom event (no-op when not consented / SDK off). Only categories and values are sent, never user content */
    fun event(name: String, props: Map<String, Any?> = emptyMap()) {
        if (!enabled || !analytics) return
        runCatching { Beacon.track(name, props) }
    }

    /** $crash: exception class name + the first 3 stack frames of this package; written synchronously to the local queue, then handed back to the original handler (chained) */
    private fun installCrashHook() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, ex ->
            runCatching {
                if (Beacon.isAnalyticsEnabled()) {
                    val frames = ArrayList<String>()
                    var t: Throwable? = ex
                    var depth = 0
                    while (t != null && frames.size < 3 && depth < 5) {
                        for (f in t.stackTrace) {
                            if (f.className.startsWith("com.taocrypt.micmask")) {
                                frames += "${f.className.removePrefix("com.taocrypt.micmask.")}.${f.methodName}:${f.lineNumber}".take(100)
                                if (frames.size >= 3) break
                            }
                        }
                        t = t.cause; depth++
                    }
                    val p = linkedMapOf<String, Any?>("cls" to ex.javaClass.name.take(100), "thread" to (if (th.name == "main") "main" else "bg"))
                    frames.forEachIndexed { i, s -> p["f${i + 1}"] = s }
                    Beacon.trackSync("\$crash", p)
                }
            }
            prev?.uncaughtException(th, ex)
        }
    }

    // ------------------------------------------------ Recommendation slots

    // Frequency-cap / dismissal rules (alpha90, adjusted in alpha91):
    // - Each position is picked once per launch ([picked]); the same item stays for this launch and does not change on scrolling/recomposition.
    // - Exposure: the same item (slot id) at the same position reports $slot_view only once per local date, recorded in prefs [K_SEEN] ("yyyyMMdd|id|pos", cleaned up automatically across days);
    //   since alpha91 slot_seen is only used for report de-duplication and no longer affects display: items already exposed that day are picked/shown as usual on later launches (shown long-term, no longer "once per day").
    // - Dismissal (unified for all positions since alpha96): recorded per item in [K_DISMISS_IDS] "yyyyMMdd|id|pos", hiding only that item until local 24:00 that day;
    //   if the position has other items the next one is shown immediately. The old per-position slot_dismiss_<pos> (including home_bottom 7 days) is cleared at startup and no longer takes effect.
    // Multi-item positions (alpha91, currently only repo_list, see [MULTI_POSITIONS] / [slots]):
    // - All items of the position are shown: priority descending, equal priority in weighted random order by weight, ordered once per launch;
    // - Exposure reporting as for single-item positions: $slot_view is reported only once per day per "date|id|position";
    // - Dismissal per item: prefs [K_DISMISS_IDS] records "yyyyMMdd|id|pos", hiding only that item until the end of the day without affecting other items;
    //   the old position-level slot_dismiss_repo_list (written by alpha90, until 24:00 that day) still hides the whole position until it expires; the new version no longer writes it.
    private const val K_SEEN = "slot_seen"
    private const val K_DISMISS = "slot_dismiss_"
    private const val K_DISMISS_IDS = "slot_dismiss_ids"
    val MULTI_POSITIONS = setOf("repo_list")
    private var appCtx: Context? = null
    /** "id|pos" already exposed during this launch: stays displayed and does not vanish because it was exposed that day */
    private val sessionSeen = HashSet<String>()
    /** Trigger Compose recomposition after dismissal */
    private var slotRev by mutableStateOf(0)

    private fun today(): String = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())

    /** alpha96: clear the old per-position dismissal records (home_bottom 7 days etc.), switching to hiding per item for the day */
    private fun clearLegacyDismiss(ctx: Context) {
        val sp = Prefs.main(ctx)
        val keys = sp.all.keys.filter { it.startsWith(K_DISMISS) && it != K_DISMISS_IDS }
        if (keys.isNotEmpty()) sp.edit().apply { keys.forEach { remove(it) } }.apply()
    }

    /** Same as the SDK pickSlot (weighted random within the highest-priority group). Since alpha91 items already exposed that day take part in picking as usual (slot_seen is only for report de-duplication) */
    private fun pickFresh(ctx: Context, c: BeaconConfig, position: String): Slot? {
        val gone = dismissedIdsToday(ctx)
        val list = c.slots.filter { it.position == position && "${it.id}|$position" !in gone }
        if (list.isEmpty()) return null
        val top = list.maxOf { it.priority }
        val cands = list.filter { it.priority == top }
        var r = (Math.random() * cands.sumOf { maxOf(1, it.weight) }).toInt()
        for (s in cands) { r -= maxOf(1, s.weight); if (r < 0) return s }
        return cands.last()
    }

    // ------------------------------------------------------------------ Sponsors (Beacon sponsor backend)

    private val beaconApp get() = BuildConfig.BEACON_APP_ID.ifBlank { "micmask" }
    private fun iid() = Beacon.installId()
    /** This device's ID (shown and copyable in the donation dialog, used when contacting the author about a sponsorship); null when Beacon is off */
    val deviceId: String? get() = if (enabled) runCatching { iid() }.getOrNull() else null

    /** Sponsor expiry time (ms; the Beacon SDK verifies config.sponsor with a built-in public key; 0 = not a sponsor). Reads config so the UI refreshes with the config */
    val sponsorUntil: Long get() { @Suppress("UNUSED_VARIABLE") val c = config; return if (enabled) Beacon.sponsorUntil() ?: 0L else 0L }
    /** Sponsor: hides all recommendation slots while valid */
    val isSponsor: Boolean get() = enabled && sponsorUntil > System.currentTimeMillis()

    /** Afdian order link: the Beacon SDK adds custom_order_id=<app>:<device ID> so the order is bound automatically after payment. Empty planId = custom amount */
    fun donateUrl(planId: String?): String = (if (enabled) Beacon.sponsorOrderUrl(planId) else null)
        ?: ("https://afdian.com/order/create?product_type=0" + (if (planId.isNullOrBlank()) "" else "&plan_id=$planId"))

    /** Order number binding result: ok / not_found / limit / expired / rate_limited / bad_request / not_configured / network */
    data class BindResult(val code: String, val until: Long = 0, val maxDevices: Int = 3, val expire: Long = 0, val evicted: Int = 0, val nextAt: Long = 0)

    /** Bind this device as a sponsor using an Afdian order number (Beacon SDK; the SDK refreshes the config automatically on success). Call on an IO thread. */
    fun bindSponsor(orderNo: String): BindResult {
        if (!enabled) return BindResult("not_configured")
        val latch = java.util.concurrent.CountDownLatch(1)
        var r: com.taocrypt.beacon.SponsorBindResult? = null
        Beacon.bindSponsor(orderNo) { r = it; latch.countDown() }
        if (!latch.await(20, java.util.concurrent.TimeUnit.SECONDS)) return BindResult("network")
        val x = r ?: return BindResult("network")
        if (x.ok) config = Beacon.config
        return if (x.ok) BindResult("ok", x.until ?: 0L, evicted = x.evicted)
        else BindResult(x.error ?: "network", nextAt = x.nextAt ?: 0L)
    }

    fun slot(position: String): Slot? {
        @Suppress("UNUSED_VARIABLE") val rev = slotRev
        if (!enabled || !showSlots) return null
        if (isSponsor) return null
        val c = config ?: return null
        val ctx = appCtx ?: return null
        return synchronized(picked) {
            val cur = picked[position]
            if (cur != null && "${cur.id}|$position" !in dismissedIdsToday(ctx)) cur
            else pickFresh(ctx, c, position).also { if (it != null) picked[position] = it else picked.remove(position) }
        }
    }

    /** Called when actually displayed; the same item at the same position is reported only once per day (fixes duplicate reports when a LazyColumn scrolls back) */
    fun slotViewed(s: Slot, position: String = s.position) {
        val ctx = appCtx ?: return
        val k = "${s.id}|$position"
        synchronized(sessionSeen) {
            if (k in sessionSeen) return
            sessionSeen += k
        }
        val d = today()
        val sp = Prefs.main(ctx)
        val cur = sp.getStringSet(K_SEEN, emptySet())!!
        if ("$d|$k" in cur) return
        sp.edit().putStringSet(K_SEEN, cur.filter { it.startsWith("$d|") }.toSet() + "$d|$k").apply()
        Beacon.reportSlotView(s)
    }

    private fun dismissedIdsToday(ctx: Context): Set<String> {
        val d = today() + "|"
        return Prefs.main(ctx).getStringSet(K_DISMISS_IDS, emptySet())!!.filter { it.startsWith(d) }.map { it.removePrefix(d) }.toSet()
    }

    /** Weighted random ordering (without replacement): within the same priority, items with larger weight are more likely to come first */
    private fun weightedShuffle(list: List<Slot>): List<Slot> {
        val rest = list.toMutableList()
        val out = ArrayList<Slot>(list.size)
        while (rest.isNotEmpty()) {
            var r = Math.random() * rest.sumOf { maxOf(1, it.weight) }
            var idx = rest.lastIndex
            for ((i, s) in rest.withIndex()) { r -= maxOf(1, s.weight); if (r < 0) { idx = i; break } }
            out += rest.removeAt(idx)
        }
        return out
    }

    /**
     * Multi-item positions: returns all displayable items of the position (priority descending, equal priority in weighted random order by weight), ordered once per launch.
     * Items already exposed that day are not excluded; items dismissed per item (that day) are filtered out; use [slot] for single-item positions.
     */
    fun slots(position: String): List<Slot> {
        @Suppress("UNUSED_VARIABLE") val rev = slotRev
        if (!enabled || !showSlots) return emptyList()
        if (isSponsor) return emptyList()
        val c = config ?: return emptyList()
        val ctx = appCtx ?: return emptyList()
        val all = synchronized(pickedMulti) {
            pickedMulti.getOrPut(position) {
                c.slots.filter { it.position == position }.groupBy { it.priority }
                    .toSortedMap(compareByDescending { it }).values.flatMap { weightedShuffle(it) }
            }
        }
        val gone = dismissedIdsToday(ctx)
        return all.filter { "${it.id}|$position" !in gone }
    }

    /** Dismiss one recommendation: hides only that item until local 24:00 that day (applies to all positions) */
    fun dismissSlotItem(s: Slot, position: String = s.position) {
        val ctx = appCtx ?: return
        val d = today()
        val sp = Prefs.main(ctx)
        val cur = sp.getStringSet(K_DISMISS_IDS, emptySet())!!
        sp.edit().putStringSet(K_DISMISS_IDS, cur.filter { it.startsWith("$d|") }.toSet() + "$d|${s.id}|$position").apply()
        slotRev++
    }

    fun openSlot(ctx: Context, s: Slot) = Beacon.openSlot(ctx, s)

    // ------------------------------------------------ Announcements

    fun noticeShown(n: Notice) = Beacon.markNoticeShown(n)
    /** "Don't show again": not shown again for the same version; offered only for ordinary daily / every_launch announcements */
    fun noticeMuted(n: Notice) = Beacon.markNoticeMuted(n)
    /** Force-read announcement confirmed: not shown again for the same version (rev) */
    fun noticeAcked(n: Notice) = Beacon.markNoticeAcked(n)
    /**
     * The currently active blocking announcement (force=block, service-down maintenance etc.). Reads [config] (Compose state); once the config refreshes, an announcement that went offline/expired is lifted automatically.
     * Always null when the SDK is off.
     */
    fun blockingNotice(): Notice? {
        if (!enabled) return null
        val c = config ?: return null
        val now = System.currentTimeMillis()
        return c.notices.firstOrNull { it.force == "block" && endOf(c, it.id).let { e -> e == null || e > now } }
    }

    /** Announcement end time (the end of the delivered JSON, not in the model): when using the cached config offline, an expired blocking announcement no longer blocks users */
    private fun endOf(c: BeaconConfig, id: Long): Long? {
        val arr = c.raw.optJSONArray("notices") ?: return null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optLong("id") == id) return if (o.isNull("end") || !o.has("end")) null else o.optLong("end")
        }
        return null
    }
    fun noticeClick(n: Notice, button: String) = Beacon.reportNoticeClick(n, button)

    // ------------------------------------------------ Feedback

    /** Feedback (2–2000 characters, meta <= 8 entries, attachment File/Uri); the callback runs on the main thread, err looks like "file_too_large (413)", "429", "network" */
    fun sendFeedback(content: String, contact: String?, meta: Map<String, Any?>, files: List<Any>, cb: (Boolean, String?) -> Unit) {
        if (!enabled) { cb(false, "disabled"); return }
        Beacon.sendFeedback(content, contact, meta.entries.take(8).associate { it.key to it.value }, files, cb)
    }

    // ------------------------------------------------ Misc

    /** Main-process check: not initialized in the Shizuku shell / other processes */
    fun isMainProcess(app: Application): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) Application.getProcessName()
        else runCatching { java.io.File("/proc/self/cmdline").readText().trim('\u0000', ' ', '\n') }.getOrNull()
        return name == null || name == app.packageName
    }
}

/** App entry: initializes Beacon only in the main process (the Shizuku shell process is started via app_process and never creates an Application) */
class MicMaskApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (!BeaconHub.isMainProcess(this)) return
        // The crash guard is installed first: uncaught-exception recorder + tidying up the last native crash / ANR (framework APIs only, will not drag down startup)
        runCatching { CrashGuard.onAppCreate(this) }
        runCatching { BeaconHub.init(this) }.onFailure { android.util.Log.w("MicMask", "Beacon init", it) }
        // Leftovers of alpha.28's random-name atomic writes in the model directory (profile-*.tmp); cleaned once in the background
        val app = this
        Thread({ runCatching { sweepAtomicLeftovers(ModelStore.internalDir(app)) } }, "sweep-tmp").start()
    }
}
