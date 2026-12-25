package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Plain logic behind the 2.1.4 freeze fixes: merging model reloads, the last value of a dragged slider, the tail of a preview, the short stack while waiting for a release */
class A16LiveFixTest {

    // ---------------------------------------------------------------- RetuneQueue

    @Test fun firstRequestSpawnsWorker() {
        val q = RetuneQueue()
        val r = q.request(seq = 10, nowNs = 0)
        assertTrue(r.spawn); assertNull(r.superseded); assertNull(r.busy)
        val j = q.begin()!!
        assertEquals(r.id, j.id); assertEquals(10L, j.seq); assertEquals(1, j.merged)
        assertNull("nothing waiting once it is taken", q.begin())
        q.end(j.id)
        assertNull(q.running())
    }

    @Test fun ph2017SequenceOnlyOneWaits() {
        // The first change starts running; three more arrive while it does
        val q = RetuneQueue()
        val a = q.request(1, 0); assertTrue(a.spawn)
        val ja = q.begin()!!                                     // worker A holds the lock and is busy
        val b = q.request(2, 1); assertTrue("A is busy: B needs a waiting thread", b.spawn); assertEquals(ja.id, b.busy)
        val c = q.request(3, 2); assertFalse("a thread is waiting already: no other one", c.spawn); assertEquals(b.id, c.superseded)
        val d = q.request(4, 3); assertFalse(d.spawn); assertEquals(c.id, d.superseded); assertEquals(ja.id, d.busy)
        q.end(ja.id)
        val jb = q.begin()!!                                     // the waiting thread gets the lock: it takes the latest request
        assertEquals(d.id, jb.id); assertEquals(4L, jb.seq); assertEquals(3, jb.merged)
        assertEquals("the wait counts from the first request", 1L, jb.queuedNs)
        assertNull(q.begin())
        q.end(jb.id)
        assertFalse(q.pending())
    }

    @Test fun staleEndDoesNotClearNewer() {
        val q = RetuneQueue()
        q.request(1, 0); val j1 = q.begin()!!
        q.end(j1.id)
        q.request(2, 0); val j2 = q.begin()!!
        q.end(j1.id)                                             // a repeated / outdated end doesn't touch the running one
        assertEquals(j2.id, q.running())
    }

    @Test fun concurrentRequestsNeverMoreThanTwoWorkers() {
        // Real threads and one lock in place of engineLock: never more than 2 workers (running + waiting), and the last request is always done
        val q = RetuneQueue()
        val lock = Any()
        val live = AtomicInteger(); val peak = AtomicInteger()
        val done = java.util.Collections.synchronizedList(ArrayList<Long>())
        val pool = Executors.newCachedThreadPool()
        val callers = Executors.newFixedThreadPool(4)
        val seq = AtomicInteger()
        val go = CountDownLatch(1)
        repeat(200) {
            callers.execute {
                go.await()
                // Taking the number and registering belong together (in the injection process one binder thread after the other does startSeq++ and registers)
                val r = synchronized(q) { q.request(seq.incrementAndGet().toLong(), System.nanoTime()) }
                if (r.spawn) {
                    peak.accumulateAndGet(live.incrementAndGet(), ::maxOf)
                    pool.execute {
                        synchronized(lock) {
                            val j = q.begin()
                            if (j != null) { Thread.sleep(1); done += j.seq; q.end(j.id) }
                            live.decrementAndGet()
                        }
                    }
                }
            }
        }
        go.countDown()
        callers.shutdown(); assertTrue(callers.awaitTermination(20, TimeUnit.SECONDS))
        pool.shutdown(); assertTrue(pool.awaitTermination(20, TimeUnit.SECONDS))
        assertTrue("most workers at once: ${peak.get()}", peak.get() <= 2)
        assertFalse(q.pending())
        assertEquals("the last change is always done", seq.get().toLong(), done.maxOrNull())
    }

    // ---------------------------------------------------------------- LatestThrottle

    @Test fun throttleFinalValueAlwaysOut() {
        // Slider dragged to 100%: 38% was logged, and none of the values within the next second (100% among them)
        val t = LatestThrottle<Int>(1000)
        assertEquals(38, t.offer(38, 0))
        assertNull(t.offer(60, 100)); assertNull(t.offer(100, 200))
        assertTrue(t.hasPending())
        assertNull("nothing before the window is over", t.flush(500))
        assertEquals(100, t.flush(1050))
        assertFalse(t.hasPending())
        assertNull("not a second time", t.flush(5000))
    }

    @Test fun throttleFlushSkipsSameAsLast() {
        val t = LatestThrottle<Int>(1000)
        t.offer(50, 0); t.offer(70, 10); t.offer(50, 20)
        assertNull("the last value equals the one logged: not again", t.flush(2000))
        assertFalse(t.hasPending())
    }

    @Test fun throttleFinishIgnoresWindow() {
        // In the app: sent about every 100 ms while dragging, and always once on release
        val t = LatestThrottle<Float>(100)
        assertEquals(0.62f, t.offer(0.62f, 0))
        assertNull(t.offer(0.13f, 30))
        assertEquals(1f, t.finish(1f, 40), 0f)
        assertFalse(t.hasPending())
        assertNull("the window starts again on release", t.offer(0.5f, 90))
        assertEquals(0.4f, t.offer(0.4f, 140))
    }

    // ---------------------------------------------------------------- PreviewDrain

    @Test fun previewTailIsNotAWarning() {
        // head=40128 written=40800 captured=40800: 672 samples = 14 ms short
        assertEquals(PreviewDrain.Verdict.TAIL, PreviewDrain.judge(40128, 40800, 40800, 48_000))
        assertEquals(PreviewDrain.Verdict.OK, PreviewDrain.judge(40800, 40800, 40800, 48_000))
        assertEquals(PreviewDrain.Verdict.OK, PreviewDrain.judge(40900, 40800, 40800, 48_000))
        assertEquals("up to 40 ms count as the tail", PreviewDrain.Verdict.TAIL, PreviewDrain.judge(40800 - 1920, 40800, 40800, 48_000))
        assertEquals(PreviewDrain.Verdict.SHORT, PreviewDrain.judge(40800 - 1921, 40800, 40800, 48_000))
        assertEquals("not everything written is a real problem", PreviewDrain.Verdict.SHORT, PreviewDrain.judge(30000, 30000, 40800, 48_000))
        assertEquals("an unreadable play head is only noted", PreviewDrain.Verdict.TAIL, PreviewDrain.judge(-1, 40800, 40800, 48_000))
    }

    // ---------------------------------------------------------------- ReleaseWait

    @Test fun releaseWaitTopSkipsNoise() {
        val f = listOf("OrtSession.run", "LiveRvc.runFcpe", "LiveRvc.runF0", "LiveRvc.swapF0Async\$lambda", "ThreadPoolExecutor.runWorker", "Thread.run")
        assertEquals("OrtSession.run < LiveRvc.runFcpe < LiveRvc.runF0", ReleaseWait.top(f, 3))
        assertEquals("(none)", ReleaseWait.top(listOf("Thread.run")))
        assertTrue(ReleaseWait.WARN_MS in 1_000L..10_000L)
    }
}
