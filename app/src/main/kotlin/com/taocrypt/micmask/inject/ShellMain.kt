package com.taocrypt.micmask.inject

import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Looper

/**
 * Without the Shizuku UserService, starts the injection service process itself via app_process with shell identity.
 * 1.15~1.18 log: on vivo, after an app restart Shizuku created the service record but never started the process, and only restarting Shizuku helped.
 * Run here by Shizuku.newProcess:
 *   app_process -Djava.class.path=<apk> /system/bin --nice-name=<pkg>:injector com.taocrypt.micmask.inject.ShellMain <pkg>
 * Once up, it hands the binder back through the app's ShellBinderProvider; it also exits when the app process dies.
 */
object ShellMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val pkg = args.getOrNull(0) ?: "com.taocrypt.micmask"
        println("ShellMain start uid=${android.os.Process.myUid()} pid=${android.os.Process.myPid()} pkg=$pkg")
        // exitstuck: on a crash / app death, first let the service unregister injection and restore, then SIGKILL (no System.exit: atexit / static destructors may hang in the ORT thread pool, leaving the process half-dead with injection still active)
        Thread.setDefaultUncaughtExceptionHandler { _, e -> println("ShellMain crashed: $e"); e.printStackTrace(); System.out.flush(); exitVia(svcRef, "injection process crashed: $e") }
        Runtime.getRuntime().addShutdownHook(Thread { println("ShellMain exiting"); System.out.flush() })
        Looper.prepareMainLooper()
        val at = Class.forName("android.app.ActivityThread")
        val thread = at.getMethod("systemMain").invoke(null)
        val sys = at.getMethod("getSystemContext").invoke(thread) as Context
        println("ShellMain systemMain ok")
        val ctx = sys.createPackageContext(pkg, Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY)
        println("ShellMain ctx ok")
        // Load the service with the package context's ClassLoader: it carries the app's native library path (ORT's .so), which the system classpath lacks
        val svc = ctx.classLoader.loadClass("com.taocrypt.micmask.inject.InjectorService")
            .getConstructor(Context::class.java).newInstance(ctx) as IBinder
        svcRef = svc
        println("ShellMain loader=${ctx.classLoader}")
        println("ShellMain service ok, handing over binder")
        val reply = sendBinder("$pkg.shellbinder", svc)
        val token = reply?.getBinder("token")
        if (token == null) { println("ShellMain: app did not accept the binder, exiting"); System.out.flush(); exitVia(svc, "the app did not accept the binder") }
        token!!.linkToDeath({ println("ShellMain: app process is gone"); System.out.flush(); appGone(svc, "app process gone (ShellMain token binder died)") }, 0)
        println("ShellMain ready")
        Looper.loop()
    }

    @Volatile private var svcRef: IBinder? = null

    /** The service is loaded by the package ClassLoader and is not the same class as here: call guardExit by reflection (unregister injection, restore, SIGKILL); if that fails, SIGKILL directly */
    private fun exitVia(svc: IBinder?, why: String) {
        if (svc != null) runCatching { svc.javaClass.getMethod("guardExit", String::class.java).invoke(svc, why) }
            .onFailure { println("ShellMain guardExit failed: $it") }
        System.out.flush()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    /** The service ends the process itself, after sending silence for as long as another app is still recording */
    private fun appGone(svc: IBinder, why: String) {
        runCatching { svc.javaClass.getMethod("appGone", String::class.java).invoke(svc, why) }
            .onFailure { println("ShellMain appGone failed: $it"); exitVia(svc, why) }
    }

    /** Call the app's ContentProvider.call directly with shell identity (IActivityManager.getContentProviderExternal) */
    private fun sendBinder(authority: String, b: IBinder): Bundle? {
        val sm = Class.forName("android.os.ServiceManager")
        val amBinder = sm.getMethod("getService", String::class.java).invoke(null, "activity") as IBinder
        val am = Class.forName("android.app.IActivityManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, amBinder)!!
        val token = Binder()
        val get = am.javaClass.methods.first { it.name == "getContentProviderExternal" }
        val holder = when (get.parameterTypes.size) {
            4 -> get.invoke(am, authority, 0, token, "micmask")
            else -> get.invoke(am, authority, 0, token)
        } ?: throw IllegalStateException("couldn't get the provider $authority")
        val provider = holder.javaClass.getField("provider").get(holder)!!
        val extras = Bundle().apply { putBinder("binder", b) }
        try {
            // Use only the overload that takes an authority (the one with the most parameters); the 4-parameter default method fills authority with "unknown"
            val call = provider.javaClass.methods.filter { it.name == "call" && it.parameterTypes.lastOrNull() == Bundle::class.java }
                .maxByOrNull { it.parameterTypes.size }!!
            println("ShellMain calling " + call.parameterTypes.joinToString { it.simpleName })
            val pt = call.parameterTypes
            val a = arrayOfNulls<Any>(pt.size)
            // The tail is always (…, method, arg, extras); the leading ones are filled by type with AttributionSource / package name / authority
            a[pt.size - 1] = extras; a[pt.size - 2] = null; a[pt.size - 3] = "binder"
            var strings = 0
            for (i in 0 until pt.size - 3) {
                val t = pt[i]
                a[i] = when {
                    android.os.Build.VERSION.SDK_INT >= 31 && t.name == "android.content.AttributionSource" ->
                        android.content.AttributionSource.Builder(android.os.Process.myUid()).setPackageName("com.android.shell").build()
                    t == String::class.java -> (if (strings++ == 0 && pt.size - 3 >= 2 && pt[0] == String::class.java && pt[1] == String::class.java) "com.android.shell" else authority)
                    else -> null
                }
            }
            return call.invoke(provider, *a) as Bundle?
        } finally {
            runCatching { am.javaClass.methods.first { it.name == "removeContentProviderExternalAsUser" }.invoke(am, authority, token, 0) }
                .recoverCatching { am.javaClass.methods.first { it.name == "removeContentProviderExternal" }.invoke(am, authority, token) }
        }
    }
}
