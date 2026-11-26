package app.paceon.core.common.io

import app.paceon.core.common.computeStats
import app.paceon.core.model.ActivityType
import app.paceon.core.model.TrackPoint
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/*
 * The subset of the FIT protocol (Flexible and Interoperable Data Transfer) an activity needs,
 * implemented from the public protocol description rather than the FIT SDK. FIT timestamps have a
 * resolution of 1 s, so sub-second times are truncated on export.
 */

/** 1989-12-31T00:00:00Z, the FIT epoch, in Unix seconds. */
private const val FIT_EPOCH_S = 631_065_600L
private const val SEMICIRCLES_PER_180 = 2_147_483_648.0
private const val TRUNCATED = "The FIT file is truncated or malformed"

private const val MESG_FILE_ID = 0
private const val MESG_SPORT = 12
private const val MESG_SESSION = 18
private const val MESG_LAP = 19
private const val MESG_RECORD = 20
private const val MESG_EVENT = 21
private const val MESG_ACTIVITY = 34
private const val FIELD_TIMESTAMP = 253
private const val EVENT_TIMER = 0L
private const val EVENT_TYPE_START = 0L
private const val EVENT_TYPE_STOP = 1L
private const val EVENT_TYPE_STOP_ALL = 4L
private const val UINT32_INVALID = 0xFFFFFFFFL

/** FIT CRC-16: CRC-16/ARC (reflected polynomial 0xA001, initial value 0), continuing from [crc]. */
internal fun fitCrc(bytes: ByteArray, from: Int, to: Int, crc: Int = 0): Int {
    var c = crc
    for (i in from until to) {
        c = c xor (bytes[i].toInt() and 0xFF)
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xA001 else c ushr 1 }
    }
    return c
}

/**
 * Parses the `record` messages of a FIT activity file. The header, the header CRC (when present)
 * and the file CRC are verified, and nothing past the declared data size is read (chained FIT
 * files after the first are ignored). Records without a position are skipped; a timer stop event
 * starts a new segment. Points are validated by [TrackBuilder]. FIT files carry no activity name.
 */
internal fun parseFit(bytes: ByteArray, nowMs: Long = System.currentTimeMillis()): ParsedTrack {
    if (detectFormat(bytes) != TrackFormat.FIT) throw TrackFileException("Not a FIT file")
    val headerSize = bytes[0].toInt()
    val dataEnd = headerSize + le(bytes, 4, 4)
    if (dataEnd + 2 > bytes.size) throw TrackFileException(TRUNCATED)
    if (headerSize == 14) {
        val headerCrc = le(bytes, 12, 2).toInt()
        if (headerCrc != 0 && headerCrc != fitCrc(bytes, 0, 12)) throw TrackFileException("FIT header checksum mismatch: the file is damaged")
    }
    val end = dataEnd.toInt()
    if (le(bytes, end, 2).toInt() != fitCrc(bytes, 0, end)) throw TrackFileException("FIT checksum mismatch: the file is damaged")

    val reader = FitReader(bytes, headerSize, end)
    val definitions = arrayOfNulls<FitDefinition>(16)
    val track = TrackBuilder(nowMs)
    var lastTimestamp = -1L
    var segment = 0
    var breakPending = false
    var sessionSport: Long? = null
    var sessionSubSport: Long? = null
    var sportMesgSport: Long? = null
    while (reader.pos < end) {
        val header = reader.u8()
        var timestamp: Long? = null
        val local: Int
        if (header and 0x80 != 0) {
            // Compressed timestamp header: a 5-bit offset from the last full timestamp, rolling over every 32 s.
            if (lastTimestamp < 0) throw TrackFileException(TRUNCATED)
            local = (header shr 5) and 0x03
            val offset = (header and 0x1F).toLong()
            timestamp = (lastTimestamp and 0x1FL.inv()) + offset + if (offset < (lastTimestamp and 0x1F)) 0x20 else 0
            lastTimestamp = timestamp
        } else {
            local = header and 0x0F
            if (header and 0x40 != 0) {
                definitions[local] = reader.definition(hasDeveloperFields = header and 0x20 != 0)
                continue
            }
        }
        val def = definitions[local] ?: throw TrackFileException(TRUNCATED)
        reader.data(def)
        def.get(FIELD_TIMESTAMP, 4)?.let {
            timestamp = it
            lastTimestamp = it
        }
        when (def.global) {
            MESG_RECORD -> {
                val lat = def.get(0, 4) ?: continue
                val lon = def.get(1, 4) ?: continue
                if (breakPending) {
                    segment++
                    breakPending = false
                }
                val alt = (def.get(78, 4) ?: def.get(2, 2))?.let { it / 5.0 - 500 }
                val speed = (def.get(73, 4) ?: def.get(6, 2))?.let { (it / 1000.0).toFloat() }
                val time = timestamp?.let { (it + FIT_EPOCH_S) * 1000 }
                track.add(time, lat.toInt() * 180.0 / SEMICIRCLES_PER_180, lon.toInt() * 180.0 / SEMICIRCLES_PER_180, alt, segment, speed)
            }
            MESG_EVENT -> if (def.get(0, 1) == EVENT_TIMER && track.points.isNotEmpty()) {
                val type = def.get(1, 1)
                if (type == EVENT_TYPE_STOP || type == EVENT_TYPE_STOP_ALL) breakPending = true
            }
            MESG_SESSION -> if (sessionSport == null) {
                sessionSport = def.get(5, 1)
                sessionSubSport = def.get(6, 1)
            }
            MESG_SPORT -> if (sportMesgSport == null) sportMesgSport = def.get(0, 1)
        }
    }
    val type = when ((sessionSport ?: sportMesgSport)?.toInt()) {
        1 -> if (sessionSubSport == 1L) ActivityType.INDOOR_RUN else ActivityType.RUN // treadmill
        2 -> if (sessionSubSport == 6L) ActivityType.INDOOR_RIDE else ActivityType.RIDE // indoor_cycling
        11 -> ActivityType.WALK
        17 -> ActivityType.HIKE
        5 -> ActivityType.SWIM
        else -> ActivityType.CUSTOM
    }
    return ParsedTrack(null, type, track.build())
}

private fun le(bytes: ByteArray, offset: Int, size: Int): Long {
    var v = 0L
    for (i in 0 until size) v = v or ((bytes[offset + i].toLong() and 0xFF) shl (8 * i))
    return v
}

private class FitDefinition(
    val global: Int,
    val bigEndian: Boolean,
    val numbers: IntArray,
    val sizes: IntArray,
    val invalid: LongArray,
    val developerBytes: Int,
) {
    /** Raw unsigned values of the last data message read with this definition. */
    val values = LongArray(numbers.size)

    /** Field [number] of the last data message; null when absent, of another [size], or the base type's invalid value. */
    fun get(number: Int, size: Int): Long? {
        for (i in numbers.indices) {
            if (numbers[i] == number && sizes[i] == size) return values[i].takeIf { it != invalid[i] }
        }
        return null
    }
}

/** Reads within [end] only; running past it means a truncated or malformed file. */
private class FitReader(private val bytes: ByteArray, var pos: Int, private val end: Int) {
    fun u8(): Int {
        if (pos >= end) throw TrackFileException(TRUNCATED)
        return bytes[pos++].toInt() and 0xFF
    }

    private fun uint(size: Int, bigEndian: Boolean): Long {
        var v = 0L
        for (i in 0 until size) {
            val b = u8().toLong()
            v = if (bigEndian) (v shl 8) or b else v or (b shl (8 * i))
        }
        return v
    }

    private fun skip(n: Int) {
        if (n > end - pos) throw TrackFileException(TRUNCATED)
        pos += n
    }

    fun definition(hasDeveloperFields: Boolean): FitDefinition {
        skip(1) // reserved
        val bigEndian = when (u8()) {
            0 -> false
            1 -> true
            else -> throw TrackFileException(TRUNCATED)
        }
        val global = uint(2, bigEndian).toInt()
        val count = u8()
        val numbers = IntArray(count)
        val sizes = IntArray(count)
        val invalid = LongArray(count)
        for (i in 0 until count) {
            numbers[i] = u8()
            sizes[i] = u8()
            invalid[i] = when (u8() and 0x1F) { // base type number
                0x01 -> 0x7FL // sint8
                0x03 -> 0x7FFFL // sint16
                0x05 -> 0x7FFFFFFFL // sint32
                0x0A, 0x0B, 0x0C -> 0L // uint8z, uint16z, uint32z
                else -> if (sizes[i] in 1..4) (1L shl (8 * sizes[i])) - 1 else -1 // all bits set
            }
        }
        var developerBytes = 0
        if (hasDeveloperFields) {
            repeat(u8()) {
                skip(1) // field number
                developerBytes += u8()
                skip(1) // developer data index
            }
        }
        return FitDefinition(global, bigEndian, numbers, sizes, invalid, developerBytes)
    }

    fun data(def: FitDefinition) {
        for (i in def.numbers.indices) {
            val size = def.sizes[i]
            if (size == 1 || size == 2 || size == 4) {
                def.values[i] = uint(size, def.bigEndian)
            } else {
                skip(size) // strings, arrays and 64-bit values: no field Paceon reads
                def.values[i] = def.invalid[i]
            }
        }
        skip(def.developerBytes)
    }
}

private enum class FitType(val code: Int, val size: Int) { ENUM(0x00, 1), UINT16(0x84, 2), SINT32(0x85, 4), UINT32(0x86, 4) }

private class FitWriter {
    val data = ByteArrayOutputStream()
    private val sizes = arrayOfNulls<IntArray>(16)

    fun define(local: Int, global: Int, vararg fields: Pair<Int, FitType>) {
        data.write(0x40 or local)
        data.write(0) // reserved
        data.write(0) // little endian
        data.write(global and 0xFF)
        data.write(global shr 8)
        data.write(fields.size)
        for ((number, type) in fields) {
            data.write(number)
            data.write(type.size)
            data.write(type.code)
        }
        sizes[local] = IntArray(fields.size) { fields[it].second.size }
    }

    fun write(local: Int, vararg values: Long) {
        val fieldSizes = sizes[local]!!
        check(values.size == fieldSizes.size)
        data.write(local)
        values.forEachIndexed { i, v -> repeat(fieldSizes[i]) { data.write((v shr (8 * it)).toInt() and 0xFF) } }
    }
}

private fun fitTime(ms: Long): Long = Math.floorDiv(ms, 1000L) - FIT_EPOCH_S

private fun semicircles(degrees: Double): Long =
    Math.round(degrees * SEMICIRCLES_PER_180 / 180.0).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE - 1L) // MAX is "invalid"

/**
 * Writes a FIT 2.0 activity file (little endian): file_id, timer events, one record per point,
 * timer stop/start events between segments, one lap, one session and the activity message.
 * Requires at least one point. Timestamps are truncated to whole seconds.
 */
internal fun writeFit(out: OutputStream, type: ActivityType, points: List<TrackPoint>) {
    require(points.isNotEmpty()) { "FIT needs at least one track point" }
    val (sport, subSport) = when (type) {
        ActivityType.RUN -> 1L to 0L
        ActivityType.INDOOR_RUN -> 1L to 1L // running / treadmill
        ActivityType.RIDE -> 2L to 0L
        ActivityType.INDOOR_RIDE -> 2L to 6L // cycling / indoor_cycling
        ActivityType.WALK -> 11L to 0L
        ActivityType.HIKE -> 17L to 0L
        ActivityType.SWIM -> 5L to 0L
        ActivityType.GYM -> 10L to 0L // training
        ActivityType.CUSTOM -> 0L to 0L // generic
    }
    val start = fitTime(points.first().time)
    val end = fitTime(points.last().time)
    val elapsedMs = points.last().time - points.first().time
    var timerMs = 0L
    val distanceCm = Math.round(computeStats(points).distanceM * 100)

    val w = FitWriter()
    w.define(0, MESG_FILE_ID, 0 to FitType.ENUM, 1 to FitType.UINT16, 4 to FitType.UINT32)
    w.write(0, 4, 255, start) // type activity, manufacturer development, time_created
    w.define(1, MESG_EVENT, FIELD_TIMESTAMP to FitType.UINT32, 0 to FitType.ENUM, 1 to FitType.ENUM)
    w.write(1, start, EVENT_TIMER, EVENT_TYPE_START)
    w.define(
        2, MESG_RECORD,
        FIELD_TIMESTAMP to FitType.UINT32, 0 to FitType.SINT32, 1 to FitType.SINT32, 78 to FitType.UINT32, 73 to FitType.UINT32,
    )
    points.forEachIndexed { i, p ->
        if (i > 0) {
            val prev = points[i - 1]
            if (p.segment != prev.segment) {
                w.write(1, fitTime(prev.time), EVENT_TIMER, EVENT_TYPE_STOP_ALL)
                w.write(1, fitTime(p.time), EVENT_TIMER, EVENT_TYPE_START)
            } else {
                timerMs += p.time - prev.time
            }
        }
        val alt = p.alt?.let { Math.round((it + 500) * 5) }?.takeIf { it in 0 until UINT32_INVALID } ?: UINT32_INVALID
        val speed = p.speed?.let { Math.round(it * 1000.0) }?.takeIf { it in 0 until UINT32_INVALID } ?: UINT32_INVALID
        w.write(2, fitTime(p.time), semicircles(p.lat), semicircles(p.lon), alt, speed)
    }
    w.write(1, end, EVENT_TIMER, EVENT_TYPE_STOP_ALL)

    // Times in lap, session and activity are in ms (scale 1000), distances in cm (scale 100).
    w.define(
        3, MESG_LAP,
        FIELD_TIMESTAMP to FitType.UINT32, 2 to FitType.UINT32, 7 to FitType.UINT32, 8 to FitType.UINT32, 9 to FitType.UINT32,
        0 to FitType.ENUM, 1 to FitType.ENUM,
    )
    w.write(3, end, start, elapsedMs, timerMs, distanceCm, 9, EVENT_TYPE_STOP) // event lap
    w.define(
        4, MESG_SESSION,
        FIELD_TIMESTAMP to FitType.UINT32, 2 to FitType.UINT32, 5 to FitType.ENUM, 6 to FitType.ENUM, 7 to FitType.UINT32,
        8 to FitType.UINT32, 9 to FitType.UINT32, 25 to FitType.UINT16, 26 to FitType.UINT16, 0 to FitType.ENUM, 1 to FitType.ENUM,
    )
    w.write(4, end, start, sport, subSport, elapsedMs, timerMs, distanceCm, 0, 1, 8, EVENT_TYPE_STOP) // event session
    w.define(
        5, MESG_ACTIVITY,
        FIELD_TIMESTAMP to FitType.UINT32, 0 to FitType.UINT32, 1 to FitType.UINT16, 2 to FitType.ENUM, 3 to FitType.ENUM,
        4 to FitType.ENUM,
    )
    w.write(5, end, timerMs, 1, 0, 26, EVENT_TYPE_STOP) // num_sessions 1, type manual, event activity

    val data = w.data.toByteArray()
    val header = ByteArray(14)
    header[0] = 14
    header[1] = 0x20 // protocol 2.0
    header[2] = (2132 and 0xFF).toByte() // profile 21.32
    header[3] = (2132 shr 8).toByte()
    for (i in 0 until 4) header[4 + i] = (data.size shr (8 * i)).toByte()
    ".FIT".forEachIndexed { i, c -> header[8 + i] = c.code.toByte() }
    val headerCrc = fitCrc(header, 0, 12)
    header[12] = headerCrc.toByte()
    header[13] = (headerCrc shr 8).toByte()
    val crc = fitCrc(data, 0, data.size, fitCrc(header, 0, 14))
    out.write(header)
    out.write(data)
    out.write(crc and 0xFF)
    out.write(crc shr 8)
    out.flush()
}
