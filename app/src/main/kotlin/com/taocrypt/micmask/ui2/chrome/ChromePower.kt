// MicMask: watches the system's battery saver mode + reads the system's animator duration scale (for "No blur in battery saver mode" under Appearance and for the opening / closing animations).
// Idea from core/PowerSaveWatcher.kt of katiusu/NetPilot (Apache-2.0): ACTION_POWER_SAVE_MODE_CHANGED is registered only once per process,
// and everything reads the same state. This file was written for MicMask (as a StateFlow that Compose can observe directly), GPL-3.0.
package com.taocrypt.micmask.ui2.chrome

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The system's battery saver mode (PowerManager.isPowerSaveMode). Treated as off if it can't be read: rather use a bit more power than reduce the looks by mistake */
object PowerSave {
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on
    @Volatile private var registered = false

    /** Can be called repeatedly: the first call reads the current value and registers the broadcast */
    fun install(ctx: Context) {
        val app = ctx.applicationContext
        _on.value = read(app)
        if (registered) return
        registered = true
        runCatching {
            ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
                override fun onReceive(c: Context?, i: Intent?) {
                    if (i?.action != PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) return
                    val v = read(app)
                    if (v != _on.value) {
                        _on.value = v
                        runCatching { com.taocrypt.micmask.L.i(if (v) "system battery saver: on (blur turned off, as set under Appearance)" else "system battery saver: off") }
                    }
                }
            }, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        }.onFailure { runCatching { com.taocrypt.micmask.L.w("listening for the battery saver failed: ${it.message ?: it.javaClass.simpleName}") } }
    }

    private fun read(ctx: Context): Boolean = runCatching {
        (ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode ?: false
    }.getOrDefault(false)
}

/** Whether the system is in battery saver mode now (follows changes at once) */
@Composable
fun rememberPowerSave(): Boolean {
    val ctx = LocalContext.current
    remember { PowerSave.install(ctx) }
    val on by PowerSave.on.collectAsState()
    return on
}

/** Developer option "Animator duration scale"; "remove animations" = 0 */
fun animatorScale(ctx: Context): Float = runCatching {
    Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
}.getOrDefault(1f)

/** Whether the system switched animations off (duration scale 0). Compose animations follow this scale too; here it is used to skip the opening / closing transition altogether */
@Composable
fun rememberAnimationsOff(): Boolean {
    val ctx = LocalContext.current
    return remember(ctx) { animatorScale(ctx) == 0f }
}
