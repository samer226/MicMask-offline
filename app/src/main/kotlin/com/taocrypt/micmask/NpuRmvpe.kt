package com.taocrypt.micmask

/** NPU version of RMVPE (Dimensity [MtkRmvpe] / Snapdragon [QnnRmvpe]): flat = [mel][frames] of Rmvpe.padMel, flattened (t frames) → salience [t·360] */
interface NpuRmvpe : java.io.Closeable {
    val t: Int
    var desc: String
    fun run(flat: FloatArray): FloatArray
}
