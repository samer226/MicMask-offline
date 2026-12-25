package micmask.core

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import kotlin.math.max

/**
 * Exports a faiss IndexIVFFlat into a structure that mobile can load directly, and reproduces in Kotlin
 * the nprobe=1 / k=8 retrieval semantics (identical to RVC's feature retrieval).
 *
 * File format (little-endian):
 *   char[8]  "ATRIIDX1"
 *   int32    nlist, d, ntotal
 *   int32    starts[nlist+1]        inverted list CSR offsets
 *   float32  centroids[nlist*d]
 *   int32    ids[ntotal]            original vector index for each slot
 *   float32  vectors[ntotal*d]
 *
 * The distance convention is faiss's L2² (metric_type=1).
 */
class FaissIvfIndex private constructor(
    val nlist: Int,
    val d: Int,
    val ntotal: Int,
    private val starts: IntArray,
    private val centroids: FloatArray,
    private val ids: IntArray,
    private val vectors: FloatArray,
) {

    /** Precompute ||v||² for every vector, turning the distance into a single dot product */
    private val vecNormSq: FloatArray = FloatArray(ntotal) { i ->
        var s = 0f
        val off = i * d
        for (k in 0 until d) { val v = vectors[off + k]; s += v * v }
        s
    }
    private val centNormSq: FloatArray = FloatArray(nlist) { i ->
        var s = 0f
        val off = i * d
        for (k in 0 until d) { val v = centroids[off + k]; s += v * v }
        s
    }

    class Result(val distances: FloatArray, val indices: IntArray)

    /**
     * Reproduces faiss IVFFlat retrieval:
     *  1. L2² nearest neighbour over the 256 cluster centers, take argmin (nprobe=1 looks at only 1 inverted list)
     *  2. scan that list, take the k smallest L2²
     * When the list has fewer than k entries pad with (-1, +inf), matching faiss's heap initialization.
     */
    fun search(query: FloatArray, k: Int = 8): Result {
        require(query.size == d)
        val qNorm = FloatArray(1)
        var qs = 0f
        for (i in 0 until d) { val v = query[i]; qs += v * v }
        qNorm[0] = qs

        // --- 1. find the nearest inverted list ---
        var bestList = 0
        var bestDist = Float.MAX_VALUE
        for (li in 0 until nlist) {
            val cOff = li * d
            var dot = 0f
            for (j in 0 until d) dot += query[j] * centroids[cOff + j]
            val dist = qs - 2f * dot + centNormSq[li]
            if (dist < bestDist) { bestDist = dist; bestList = li }
        }

        // --- 2. scan the list for top-k ---
        val from = starts[bestList]
        val to = starts[bestList + 1]
        val cnt = to - from
        val dists = FloatArray(k) { Float.MAX_VALUE }
        val idxs = IntArray(k) { -1 }
        var filled = 0

        for (slot in from until to) {
            val vid = ids[slot]
            val vOff = vid * d
            var dot = 0f
            for (j in 0 until d) dot += query[j] * vectors[vOff + j]
            val dist = qs - 2f * dot + vecNormSq[vid]

            if (filled < k) {
                dists[filled] = dist
                idxs[filled] = vid
                filled++
                if (filled == k) {
                    // one insertion-sort step
                    for (a in 1 until k) {
                        val dv = dists[a]; val iv = idxs[a]
                        var b = a - 1
                        while (b >= 0 && dists[b] > dv) { dists[b + 1] = dists[b]; idxs[b + 1] = idxs[b]; b-- }
                        dists[b + 1] = dv; idxs[b + 1] = iv
                    }
                }
            } else if (dist < dists[k - 1]) {
                dists[k - 1] = dist
                idxs[k - 1] = vid
                var b = k - 2
                while (b >= 0 && dists[b] > dists[b + 1]) {
                    val td = dists[b]; dists[b] = dists[b + 1]; dists[b + 1] = td
                    val ti = idxs[b]; idxs[b] = idxs[b + 1]; idxs[b + 1] = ti
                    b--
                }
            }
        }
        // A sparse list never reaches the full-k insertion-sort branch above.
        // Sort only its valid pairs; keep padding and stable equal-distance order.
        if (filled < k) {
            for (a in 1 until filled) {
                val dv = dists[a]; val iv = idxs[a]
                var b = a - 1
                while (b >= 0 && dists[b] > dv) { dists[b + 1] = dists[b]; idxs[b + 1] = idxs[b]; b-- }
                dists[b + 1] = dv; idxs[b + 1] = iv
            }
        }
        return Result(dists, idxs)
    }

    /**
     * RVC's reproduction: after k=8 weighted averaging, mix with the original features by indexRate.
     * numpy's `big_npy[ix]` takes the last row when ix=-1; this stays consistent with that.
     * @return mixed features (T, d)
     */
    fun mix(feats: Array<FloatArray>, indexRate: Float, k: Int = 8): Array<FloatArray> {
        val t = feats.size
        val out = Array(t) { FloatArray(d) }
        val w = FloatArray(k)
        val blended = FloatArray(d)

        for (f in 0 until t) {
            val r = search(feats[f], k)
            var wsum = 0.0
            for (i in 0 until k) {
                // weight = (1/score)^2
                val s = max(r.distances[i], 1e-12f).toDouble()
                val inv = 1.0 / s
                w[i] = (inv * inv).toFloat()
                wsum += w[i]
            }
            java.util.Arrays.fill(blended, 0f)
            for (i in 0 until k) {
                val wi = (w[i] / wsum).toFloat()
                val vi = if (r.indices[i] < 0) ntotal - 1 else r.indices[i]
                val vOff = vi * d
                for (j in 0 until d) blended[j] += vectors[vOff + j] * wi
            }
            val src = feats[f]
            val dst = out[f]
            for (j in 0 until d) dst[j] = blended[j] * indexRate + (1f - indexRate) * src[j]
        }
        return out
    }

    companion object {
        private val MAGIC = "ATRIIDX1".toByteArray(Charsets.US_ASCII)

        /**
         * Chunked reading (since alpha.27; PR #3 likewise switched to chunks and added length / inverted list / id validation): no longer reads the whole file into one ByteBuffer and copies it again
         * (peak about 2× the file size, and size.toInt() overflows when the file > 2 GB). When [expectedDim] is non-null the dimension is checked against the model.
         */
        @JvmOverloads
        fun load(file: File, expectedDim: Int? = null): FaissIvfIndex {
            FileChannel.open(file.toPath(), StandardOpenOption.READ).use { ch ->
                fun fill(buffer: ByteBuffer) {
                    while (buffer.hasRemaining()) {
                        if (ch.read(buffer) < 0) throw java.io.EOFException("the index data is incomplete")
                    }
                    buffer.flip()
                }
                val header = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                fill(header)
                val magic = ByteArray(8)
                header.get(magic)
                require(magic.contentEquals(MAGIC)) { "not in the ATRIIDX1 format: ${file.name}" }

                val nlist = header.int
                val d = header.int
                val ntotal = header.int
                require(expectedDim == null || d == expectedDim) { "the index has dimension $d, the model $expectedDim" }
                require(nlist > 0 && d > 0 && ntotal > 0) { "invalid index dimension or number of vectors" }
                val words = (nlist.toLong() + ntotal) * (d + 1L) + 1L
                val bytes = ch.size() - 20
                require(bytes % 4 == 0L && bytes / 4 == words && nlist < Int.MAX_VALUE &&
                    nlist.toLong() * d <= Int.MAX_VALUE && ntotal.toLong() * d <= Int.MAX_VALUE) { "the length of the index file doesn't match" }

                // Keep one small transfer buffer even for indices with tens of megabytes of vectors.
                val buf = ByteBuffer.allocate(minOf(64 * 1024L, bytes).toInt()).order(ByteOrder.LITTLE_ENDIAN)
                fun readWords(count: Int, copy: (Int, Int) -> Unit) {
                    var offset = 0
                    while (offset < count) {
                        val n = minOf(count - offset, buf.capacity() / 4)
                        buf.clear().limit(n * 4)
                        fill(buf)
                        copy(offset, n)
                        offset += n
                    }
                }
                fun ints(n: Int) = IntArray(n).also { a -> readWords(n) { at, size -> buf.asIntBuffer().get(a, at, size) } }
                fun floats(n: Int) = FloatArray(n).also { a -> readWords(n) { at, size -> buf.asFloatBuffer().get(a, at, size) } }
                val starts = ints(nlist + 1)
                require(starts.first() == 0 && starts.last() == ntotal && (1..nlist).all { starts[it] >= starts[it - 1] }) { "invalid inverted lists in the index" }
                val centroids = floats(nlist * d)
                val ids = ints(ntotal)
                require(ids.all { it in 0 until ntotal }) { "invalid vector numbers in the index" }
                val vectors = floats(ntotal * d)

                return FaissIvfIndex(nlist, d, ntotal, starts, centroids, ids, vectors)
            }
        }
    }
}
