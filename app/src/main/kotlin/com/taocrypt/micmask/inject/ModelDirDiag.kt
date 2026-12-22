package com.taocrypt.micmask.inject

/**
 * Pure rules for the self-check of the injection process's model folder (/data/local/tmp/micmask-models) (round5; no Android API, no tr(), JVM unit tests in ModelDirDiagTest).
 *
 * 12-10, vivo V2307A: the injection process couldn't create this folder, nobody looked at the result of mkdirs(), and later open("….part") reported ENOENT when models were sent;
 * the screen showed "sending the model failed: ERROR|ErrnoException: open failed: ENOENT" and the user thought that the imported model was broken.
 * Now: lstat at the start shows what the path is (missing / folder / symlink (does the target exist?) / regular file); a broken symlink or a regular file is deleted and the folder recreated;
 * if it can't be created, the real errno is reported to the app (error text starting with [TAG]), which turns it into plain words.
 */
object ModelDirDiag {
    /** Prefix of the error reported by the injection side (the app recognizes it by this) */
    const val TAG = "MODELDIR|"

    enum class Kind { MISSING, DIR, LINK_OK, LINK_DANGLING, FILE, OTHER, UNKNOWN }

    /** What to do about this path */
    enum class Action { OK, MKDIR, REMOVE_AND_MKDIR, FAIL }

    fun action(k: Kind, writable: Boolean): Action = when (k) {
        Kind.DIR, Kind.LINK_OK -> if (writable) Action.OK else Action.FAIL
        Kind.MISSING -> Action.MKDIR
        Kind.LINK_DANGLING, Kind.FILE -> Action.REMOVE_AND_MKDIR
        Kind.OTHER, Kind.UNKNOWN -> Action.FAIL
    }

    fun kindName(k: Kind): String = when (k) {
        Kind.MISSING -> "missing"
        Kind.DIR -> "folder"
        Kind.LINK_OK -> "symlink (target exists)"
        Kind.LINK_DANGLING -> "broken symlink (target missing)"
        Kind.FILE -> "regular file"
        Kind.OTHER -> "something else"
        Kind.UNKNOWN -> "not readable (lstat failed)"
    }

    /** One line for the log / the report: path, kind, parent folder, errno, uid */
    fun detail(path: String, k: Kind, parent: Kind, errno: String?, uid: Int, link: String? = null): String =
        "$path: ${kindName(k)}" + (link?.let { " → $it" } ?: "") + "; parent /data/local/tmp: ${kindName(parent)}" +
            (errno?.let { "; error $it" } ?: "") + "; process uid $uid"

    /** App side: whether this error means that the model folder can't be created (a new injection side sends [TAG]; an old one only ENOENT + path) */
    fun isModelDirError(err: String?): Boolean {
        val e = err ?: return false
        return e.contains(TAG) || (e.contains("ENOENT") && (e.contains("micmask-models") || e.contains("open failed")))
    }

    /** Takes the details for the user out of the error text (without ERROR| / exception class name) */
    fun extract(err: String): String {
        val i = err.indexOf(TAG)
        return if (i >= 0) err.substring(i + TAG.length).trim() else err.removePrefix("ERROR|").trim()
    }
}
