package com.taocrypt.micmask

/**
 * This fork never uses the network. The OS enforces it (the manifest removes the INTERNET permission, so every socket
 * fails); this object gates the code paths so nothing tries, online-only UI is hidden, and any path that was missed
 * fails with a clear message instead of a SecurityException. Models and add-ons are imported from local files.
 */
object Offline {
    const val BUILD = true
    fun deny(): Nothing = throw java.io.IOException(tr("离线版本：已禁用网络"))
}
