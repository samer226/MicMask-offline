package com.taocrypt.micmask

/** Shown file sizes (P3): from 1 MB on "x.x MB", below that "x KB" (at least 1 KB), "0 KB" for 0. Pure logic, no tr() */
object SizeFmt {
    fun of(bytes: Long): String = when {
        bytes <= 0L -> "0 KB"
        bytes < 1024L * 1024 -> "${maxOf(1L, (bytes + 512) / 1024)} KB"
        else -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1048576.0)
    }
}
