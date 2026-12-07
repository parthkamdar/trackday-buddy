package com.trackdaybuddy.app

import com.trackdaybuddy.format.LogRecord
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Hands samples from the sensor callbacks to the single writer thread.
 *
 * The contract that matters: **a full queue is a hard, counted, reported error, never a
 * silent drop.** A gap in the gyro is a permanent hole in the attitude solution, so a
 * session that lost samples must be marked rather than quietly presented as sound
 * (handbook/10-product-spec.html, non-functional requirements).
 *
 * Capacity is generous on purpose. At ~430 samples/s a 16k queue is ~37 seconds of
 * slack, which is far more than any plausible write stall, so an overrun means
 * something is genuinely wrong and we want to hear about it.
 */
internal class RecordQueue(capacity: Int = DEFAULT_CAPACITY) {

    private val queue = ArrayBlockingQueue<LogRecord>(capacity)
    private val dropped = AtomicLong(0)
    private val accepted = AtomicLong(0)

    /** Returns false if the record was dropped. Never blocks the sensor thread. */
    fun offer(record: LogRecord): Boolean {
        val ok = queue.offer(record)
        if (ok) accepted.incrementAndGet() else dropped.incrementAndGet()
        return ok
    }

    /** Blocks briefly for the first record, then takes whatever else is already there. */
    fun drainTo(sink: MutableList<LogRecord>, maxBatch: Int): Int {
        val head = queue.poll(POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS) ?: return 0
        sink += head
        return 1 + queue.drainTo(sink, maxBatch - 1)
    }

    fun droppedCount(): Long = dropped.get()

    fun acceptedCount(): Long = accepted.get()

    fun resetDropped(): Long = dropped.getAndSet(0)

    fun size(): Int = queue.size

    companion object {
        const val DEFAULT_CAPACITY = 16_384
        private const val POLL_TIMEOUT_MS = 200L
    }
}
