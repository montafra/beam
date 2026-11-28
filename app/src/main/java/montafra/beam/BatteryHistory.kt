package montafra.beam

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlin.random.Random

/** The `historyDays` choices offered in Home settings, and the default. */
val historyDayOptions = listOf(1, 3, 7, 14, 30, 90, 180, 365)
const val historyDefaultDays = 7

/**
 * One point of battery history. Values a snapshot did not report are NaN, never 0, so a chart can
 * tell "no reading" from a real zero. [watts] and [amps] keep BatterySnapshot's sign: positive
 * while discharging, negative while charging. [level] is a percentage.
 */
class HistorySample(
    val timeMs: Long,
    val watts: Float,
    val amps: Float,
    val volts: Float,
    val celsius: Float,
    val level: Float,
    val flags: Int,
) {
    val plugged: Boolean get() = flags and FlagPlugged != 0
    val charging: Boolean get() = flags and FlagCharging != 0
    val screenOn: Boolean get() = flags and FlagScreenOn != 0

    companion object {
        const val FlagPlugged = 1
        const val FlagCharging = 2
        const val FlagScreenOn = 4
    }
}

/** What one [HistoryStore.read] found. */
class HistoryRead(
    /** Identifies one incarnation of the file; changes whenever it is compacted or cleared. */
    val generation: Long,
    /** Where the next tail read should start. */
    val endOffset: Long,
    val samples: List<HistorySample>,
    /** True when [samples] is the whole file rather than a tail to append to what came before. */
    val reset: Boolean,
)

/**
 * The history file: a 32-byte header followed by fixed 32-byte big-endian records.
 *
 * StatusService (the :batteryStatus process) is its only writer; the UI process only reads it,
 * which is safe because both processes share the app's filesDir. Fixed-size records let a reader
 * ignore a record that is still being appended (it reads whole records only), and the header's
 * generation tells a reader holding an offset that the file was rewritten underneath it.
 */
object HistoryStore {
    private const val FileName = "battery-history-v1.bin"
    private const val Magic = 0x424D4831 // "BMH1"
    private const val Version = 1
    const val RecordSize = 32
    private const val HeaderSize = 32

    fun file(context: Context): File = File(context.filesDir, FileName)

    /** Appends [sample], starting a fresh file (with a header) if there is none. Writer only. */
    fun append(context: Context, sample: HistorySample) {
        val f = file(context)
        try {
            val len = f.length()
            if (len < HeaderSize) {
                // Missing, or too short to hold a header: start over.
                writeFile(f, listOf(sample))
                return
            }
            // A record torn by a crash would shift every record after it; cut it off first.
            val misaligned = (len - HeaderSize) % RecordSize
            if (misaligned != 0L) RandomAccessFile(f, "rw").use { it.setLength(len - misaligned) }
            FileOutputStream(f, true).use { it.write(encode(sample)) }
        } catch (e: Exception) {
            Log.w("HistoryStore", "append failed", e)
        }
    }

    /**
     * Reads the records past [fromOffset], or the whole file when its generation is not
     * [knownGeneration] (it was compacted or cleared since, or this is the first read).
     */
    fun read(context: Context, knownGeneration: Long, fromOffset: Long): HistoryRead {
        val f = file(context)
        try {
            RandomAccessFile(f, "r").use { raf ->
                val len = raf.length()
                if (len < HeaderSize) return HistoryRead(0L, 0L, emptyList(), reset = true)
                val header = ByteArray(HeaderSize)
                raf.readFully(header)
                val hb = ByteBuffer.wrap(header)
                if (hb.int != Magic || hb.int != Version) return HistoryRead(0L, 0L, emptyList(), reset = true)
                val generation = hb.long
                val reset = generation != knownGeneration || fromOffset < HeaderSize || fromOffset > len
                val start = if (reset) HeaderSize.toLong() else fromOffset
                val count = ((len - start) / RecordSize).toInt()
                if (count <= 0) return HistoryRead(generation, start, emptyList(), reset)
                val bytes = ByteArray(count * RecordSize)
                raf.seek(start)
                raf.readFully(bytes)
                val buf = ByteBuffer.wrap(bytes)
                val samples = ArrayList<HistorySample>(count)
                repeat(count) { samples.add(decode(buf)) }
                return HistoryRead(generation, start + bytes.size, samples.sortedIfNeeded(), reset)
            }
        } catch (_: java.io.FileNotFoundException) {
            return HistoryRead(0L, 0L, emptyList(), reset = true)
        } catch (e: Exception) {
            Log.w("HistoryStore", "read failed", e)
            return HistoryRead(0L, 0L, emptyList(), reset = true)
        }
    }

    /** Records older than this are merged into [RollupBucketMs] buckets when compacting. */
    private const val RollupAfterMs = 3 * 86_400_000L
    private const val RollupBucketMs = 15 * 60_000L

    /**
     * Drops records older than [retentionMs] (and any dated more than a day ahead, which only a
     * clock that was badly wrong could have written), and rolls records older than
     * [RollupAfterMs] up into [RollupBucketMs] buckets. Full resolution matters for the recent
     * past the short ranges show; a long retention at 30 s buckets would grow the file by tens of
     * MB a year, rolled up it stays around 1 MB. Rewrites the file only when something changes,
     * via a temp file renamed over it so a reader never sees a half-written file. Writer only.
     */
    fun compact(context: Context, retentionMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        val f = file(context)
        if (!f.exists()) return false
        val all = read(context, knownGeneration = -1L, fromOffset = 0L).samples
        val from = nowMs - retentionMs
        val until = nowMs + 86_400_000L
        val kept = rollUp(all.filter { it.timeMs in from..until }, before = nowMs - RollupAfterMs)
        val aligned = f.length() == HeaderSize + all.size.toLong() * RecordSize
        // Dropping and merging only ever remove records, so an unchanged count means no change.
        if (kept.size == all.size && aligned) return false
        return try {
            writeFile(f, kept)
            true
        } catch (e: Exception) {
            Log.w("HistoryStore", "compact failed", e)
            false
        }
    }

    /**
     * Merges consecutive records timed before [before] that share a [RollupBucketMs] bucket and a
     * plug state; later ones are kept as they are. Idempotent: a merged record lands inside its
     * own bucket, so the next compaction finds it alone there and leaves it be.
     */
    private fun rollUp(samples: List<HistorySample>, before: Long): List<HistorySample> {
        val out = ArrayList<HistorySample>(samples.size)
        var i = 0
        while (i < samples.size) {
            val first = samples[i]
            if (first.timeMs >= before) {
                out.add(first)
                i++
                continue
            }
            val bucket = first.timeMs / RollupBucketMs
            var j = i + 1
            while (j < samples.size) {
                val s = samples[j]
                if (s.timeMs >= before || s.timeMs / RollupBucketMs != bucket || s.plugged != first.plugged) break
                j++
            }
            out.add(if (j - i == 1) first else merge(samples.subList(i, j)))
            i = j
        }
        return out
    }

    /**
     * One record for a group: mean time and mean of each value that was reported, the last level
     * (a level is a reading, not a rate), the group's plug state, and charging / screen-on by
     * majority.
     */
    private fun merge(group: List<HistorySample>): HistorySample {
        fun mean(value: (HistorySample) -> Float): Float {
            var sum = 0.0
            var n = 0
            group.forEach { s -> value(s).takeIf { it.isFinite() }?.let { sum += it; n++ } }
            return if (n == 0) Float.NaN else (sum / n).toFloat()
        }
        fun majority(flag: Int) = group.count { it.flags and flag != 0 } * 2 > group.size
        var flags = group[0].flags and HistorySample.FlagPlugged
        if (majority(HistorySample.FlagCharging)) flags = flags or HistorySample.FlagCharging
        if (majority(HistorySample.FlagScreenOn)) flags = flags or HistorySample.FlagScreenOn
        return HistorySample(
            timeMs = (group.sumOf { it.timeMs.toDouble() } / group.size).toLong(),
            watts = mean { it.watts },
            amps = mean { it.amps },
            volts = mean { it.volts },
            celsius = mean { it.celsius },
            level = group.lastOrNull { it.level.isFinite() }?.level ?: Float.NaN,
            flags = flags,
        )
    }

    /** Deletes all history. Writer only. */
    fun clear(context: Context) {
        file(context).delete()
    }

    private fun writeFile(f: File, samples: List<HistorySample>) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            val header = ByteBuffer.allocate(HeaderSize)
                .putInt(Magic)
                .putInt(Version)
                // Never 0 or -1: those stand for "no file" and "always reload" on the read side.
                .putLong(Random.nextLong(1L, Long.MAX_VALUE))
            out.write(header.array())
            val body = ByteBuffer.allocate(samples.size * RecordSize)
            samples.forEach { body.put(encode(it)) }
            out.write(body.array())
            out.fd.sync()
        }
        if (!tmp.renameTo(f)) {
            tmp.delete()
            throw java.io.IOException("rename failed")
        }
    }

    private fun encode(s: HistorySample): ByteArray =
        ByteBuffer.allocate(RecordSize)
            .putLong(s.timeMs)
            .putFloat(s.watts)
            .putFloat(s.amps)
            .putFloat(s.volts)
            .putFloat(s.celsius)
            .putFloat(s.level)
            .putInt(s.flags)
            .array()

    private fun decode(b: ByteBuffer) = HistorySample(
        timeMs = b.long,
        watts = b.float,
        amps = b.float,
        volts = b.float,
        celsius = b.float,
        level = b.float,
        flags = b.int,
    )

    /** Records are appended in wall-clock order, which a clock set backwards breaks. */
    private fun List<HistorySample>.sortedIfNeeded(): List<HistorySample> {
        for (i in 1 until size) if (this[i].timeMs < this[i - 1].timeMs) return sortedBy { it.timeMs }
        return this
    }
}

/**
 * Feeds [HistoryStore] from StatusService. With the screen on, every poll tick is folded into a
 * [BucketMs] bucket that is written as one averaged sample, so the file grows at a fixed rate
 * whatever the poll interval. With the screen off the poll loop is paused, so the battery-changed
 * broadcasts the service still receives are sampled instead, at most once per [OffIntervalMs].
 *
 * Runs on the service's main looper, like everything else there, which is what keeps the store
 * single-writer.
 */
class HistoryRecorder(private val context: Context) {
    companion object {
        private const val BucketMs = 30_000L
        private const val OffIntervalMs = 60_000L
        // Daily: each pass rewrites the file, and retention or roll-up running a day late costs
        // nothing the charts would show.
        private const val CompactIntervalMs = 86_400_000L
    }

    var retentionMs: Long = historyDefaultDays * 86_400_000L
        set(value) {
            val shrunk = value < field
            field = value
            if (shrunk) compact()
        }

    // Running sums of the open bucket. Each value keeps its own count, since any of them can be
    // missing from a given snapshot.
    private var bucketStart = 0L // elapsedRealtime
    private var ticks = 0
    private val sums = DoubleArray(4)
    private val counts = IntArray(4)
    private var bucketLevel = Float.NaN
    private var bucketFlags = 0
    private var lastWrite = 0L // elapsedRealtime
    private var lastCompact = 0L // elapsedRealtime

    /**
     * A fresh snapshot from the service's update(). With the screen on that is a poll tick, folded
     * into the bucket; with it off (a plug or settings broadcast) it counts as a screen-off sample.
     */
    fun onUpdate(snapshot: BatterySnapshot, screenOn: Boolean) {
        if (!screenOn) {
            flush()
            onScreenOffSample(snapshot)
            return
        }
        val now = SystemClock.elapsedRealtime()
        val flags = flagsOf(snapshot, screenOn = true)
        // Never average a charging stretch into a discharging one: close the bucket on a plug edge.
        if (ticks > 0 && (flags and HistorySample.FlagPlugged) != (bucketFlags and HistorySample.FlagPlugged)) {
            flush()
        }
        if (ticks == 0) bucketStart = now
        ticks++
        add(0, snapshot.watts)
        add(1, snapshot.amps)
        add(2, snapshot.volts)
        add(3, snapshot.celsius)
        snapshot.levelPercent?.let { bucketLevel = it.toFloat() }
        bucketFlags = flags
        if (now - bucketStart >= BucketMs) flush()
    }

    /** Whether a screen-off battery-changed broadcast should be sampled now. */
    fun offSampleDue(): Boolean = SystemClock.elapsedRealtime() - lastWrite >= OffIntervalMs

    /** A battery-changed broadcast with the screen off. */
    fun onScreenOffSample(snapshot: BatterySnapshot) {
        if (!offSampleDue()) return
        write(
            HistorySample(
                timeMs = System.currentTimeMillis(),
                watts = snapshot.watts.f(),
                amps = snapshot.amps.f(),
                volts = snapshot.volts.f(),
                celsius = snapshot.celsius.f(),
                level = snapshot.levelPercent.f(),
                flags = flagsOf(snapshot, screenOn = false),
            )
        )
    }

    /** Writes the open bucket, if any. Called when the screen goes off and on the way down. */
    fun flush() {
        if (ticks == 0) return
        val now = SystemClock.elapsedRealtime()
        // Stamped at the middle of the bucket: the averages describe the whole of it.
        val midMs = System.currentTimeMillis() - (now - bucketStart) / 2
        val sample = HistorySample(
            timeMs = midMs,
            watts = mean(0),
            amps = mean(1),
            volts = mean(2),
            celsius = mean(3),
            level = bucketLevel,
            flags = bucketFlags,
        )
        resetBucket()
        write(sample)
    }

    fun clear() {
        resetBucket()
        HistoryStore.clear(context)
        notifyUpdated()
    }

    /** Drops what is past retention. Also run on service start, to repair a torn tail. */
    fun compact() {
        lastCompact = SystemClock.elapsedRealtime()
        if (HistoryStore.compact(context, retentionMs)) notifyUpdated()
    }

    private fun write(sample: HistorySample) {
        val now = SystemClock.elapsedRealtime()
        lastWrite = now
        HistoryStore.append(context, sample)
        if (now - lastCompact >= CompactIntervalMs) compact()
        notifyUpdated()
    }

    private fun notifyUpdated() {
        context.sendBroadcast(Intent(historyUpdatedInd).setPackage(context.packageName))
    }

    private fun add(i: Int, v: Double?) {
        if (v == null || v.isNaN() || v.isInfinite()) return
        sums[i] += v
        counts[i]++
    }

    private fun mean(i: Int): Float = if (counts[i] == 0) Float.NaN else (sums[i] / counts[i]).toFloat()

    private fun resetBucket() {
        ticks = 0
        sums.fill(0.0)
        counts.fill(0)
        bucketLevel = Float.NaN
        bucketFlags = 0
    }

    private fun flagsOf(snapshot: BatterySnapshot, screenOn: Boolean): Int {
        var f = 0
        // Plug state rather than charging status, as everywhere else in the service: charge-limit
        // pauses report NOT_CHARGING while still on the cable.
        if (snapshot.plugged ?: snapshot.charging) f = f or HistorySample.FlagPlugged
        if (snapshot.charging) f = f or HistorySample.FlagCharging
        if (screenOn) f = f or HistorySample.FlagScreenOn
        return f
    }

    private fun Double?.f(): Float = this?.toFloat()?.takeIf { it.isFinite() } ?: Float.NaN
}
