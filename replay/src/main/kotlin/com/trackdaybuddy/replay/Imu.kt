package com.trackdaybuddy.replay

import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.LogRecord
import java.io.BufferedWriter
import java.io.File
import kotlin.math.sqrt

/**
 * Dumps the inertial channels of a session as CSV, one row per sample.
 *
 * The companion to [Fixes], and the same rule applies: raw only. A 500 Hz session runs to
 * hundreds of thousands of rows, so `--every N` keeps every Nth sample when you only want
 * the shape of the thing. The gravity-magnitude column is the one cheap sanity check we
 * have on a mounted phone — at rest it must sit on 9.8, and if it does not then the
 * sensor, the units or the write path is wrong before any filter gets a chance to hide it.
 */
internal object Imu {

    private const val HEADER = "tSeconds,channel,x,y,z,magnitude"

    fun run(args: List<String>): Int {
        val path = args.firstOrNull { !it.startsWith("--") }
        if (path == null) {
            System.err.println("imu needs a path to a .tdblog file")
            return 2
        }
        val file = File(path)
        if (!file.isFile) {
            System.err.println("not a file: $path")
            return 2
        }
        val every = args.indexOf("--every").takeIf { it >= 0 }
            ?.let { args.getOrNull(it + 1)?.toIntOrNull() }
            ?: 1
        if (every < 1) {
            System.err.println("--every needs a positive count")
            return 2
        }

        val out = System.out.bufferedWriter()
        out.write(HEADER)
        out.newLine()

        var firstNanos: Long? = null
        var accelSeen = 0L
        var gyroSeen = 0L

        LogReader.open(file).use { reader ->
            for (record in reader.records()) {
                val t0 = firstNanos
                when (record) {
                    is LogRecord.Accel -> {
                        if (t0 == null) firstNanos = record.tNanos
                        if (accelSeen++ % every != 0L) continue
                        out.row(record.tNanos, firstNanos!!, "accel", record.xMps2, record.yMps2, record.zMps2)
                    }
                    is LogRecord.Gyro -> {
                        if (t0 == null) firstNanos = record.tNanos
                        if (gyroSeen++ % every != 0L) continue
                        out.row(record.tNanos, firstNanos!!, "gyro", record.xRadps, record.yRadps, record.zRadps)
                    }
                    else -> continue
                }
            }
        }
        out.flush()
        return 0
    }

    private fun BufferedWriter.row(tNanos: Long, t0: Long, channel: String, x: Float, y: Float, z: Float) {
        val seconds = (tNanos - t0) / 1e9
        val magnitude = sqrt((x * x + y * y + z * z).toDouble())
        write("%.4f,%s,%.5f,%.5f,%.5f,%.5f".format(seconds, channel, x, y, z, magnitude))
        newLine()
    }
}
