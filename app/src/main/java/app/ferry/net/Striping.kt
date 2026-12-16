package app.ferry.net

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Spreads one byte stream over several encrypted connections and puts it back together.
 *
 * Chunk k always goes on connection k % n, so the receiver needs no reordering: it reads
 * the connections in turn. Several TCP connections fill a Wi‑Fi link better than one,
 * because each recovers from lost packets on its own.
 */
object Striping {
    /** Payload per frame. Leaves room in a frame for nothing else: the frame type is the only header. */
    const val CHUNK = SecureChannel.MAX_FRAME

    private class Chunk(val buf: ByteArray, var len: Int)

    fun send(input: InputStream, channels: List<SecureChannel>, onBytes: (Int) -> Unit) {
        val n = channels.size
        val pool = ArrayBlockingQueue<Chunk>(n * 3)
        repeat(n * 3) { pool.add(Chunk(ByteArray(CHUNK), 0)) }
        val end = Chunk(ByteArray(0), 0)
        val queues = List(n) { ArrayBlockingQueue<Chunk>(2) }
        val error = AtomicReference<Throwable?>(null)

        val writers = channels.mapIndexed { i, ch ->
            thread(name = "ferry-send-$i") {
                try {
                    while (true) {
                        val c = queues[i].take()
                        if (c === end) {
                            ch.send(Frame.DATA, c.buf, 0, 0) // empty frame = this connection is done
                            ch.flush()
                            break
                        }
                        ch.send(Frame.DATA, c.buf, 0, c.len)
                        pool.put(c)
                    }
                } catch (t: Throwable) {
                    error.compareAndSet(null, t)
                }
            }
        }

        fun <T> put(q: ArrayBlockingQueue<T>, v: T) {
            while (!q.offer(v, 200, TimeUnit.MILLISECONDS)) error.get()?.let { throw IOException("A connection dropped", it) }
        }
        fun take(): Chunk {
            while (true) {
                pool.poll(200, TimeUnit.MILLISECONDS)?.let { return it }
                error.get()?.let { throw IOException("A connection dropped", it) }
            }
        }

        var k = 0
        var finished = false
        try {
            while (true) {
                val c = take()
                var filled = 0
                while (filled < CHUNK) {
                    val r = input.read(c.buf, filled, CHUNK - filled)
                    if (r < 0) break
                    filled += r
                }
                if (filled == 0) { pool.put(c); break }
                c.len = filled
                put(queues[k % n], c)
                onBytes(filled)
                k++
                if (filled < CHUNK) break // short read only happens at the end of the stream
            }
            // The first end marker in sequence order is at position k; send it there first.
            for (j in 0 until n) put(queues[(k + j) % n], end)
            finished = true
        } finally {
            if (!finished) writers.forEach { it.interrupt() }
            writers.forEach { it.join(30_000) }
        }
        error.get()?.let { throw IOException("A connection dropped", it) }
    }

    fun receive(output: OutputStream, channels: List<SecureChannel>, onBytes: (Int) -> Unit) {
        val n = channels.size
        var k = 0
        while (true) {
            val f = channels[k % n].receive()
            if (f.type != Frame.DATA) throw IOException("Unexpected message during transfer")
            if (f.length == 0) return
            output.write(f.buffer, f.offset, f.length)
            onBytes(f.length)
            k++
        }
    }
}
