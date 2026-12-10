package com.taocrypt.micmask

import java.io.File

/** Delete everything inside [dir] except [keep]; the folder itself stays. Symlinks are removed, never followed. Returns files deleted. */
fun deleteContents(dir: File, keep: File? = null): Int =
    dir.listFiles()?.sumOf { f ->
        when {
            f == keep -> 0
            f.isDirectory && !java.nio.file.Files.isSymbolicLink(f.toPath()) -> deleteContents(f, keep).also { f.delete() }
            f.delete() -> 1
            else -> 0
        }
    } ?: 0
