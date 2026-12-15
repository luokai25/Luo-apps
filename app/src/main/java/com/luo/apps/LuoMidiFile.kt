package com.luo.apps

import java.io.ByteArrayOutputStream

internal data class LuoMidiNote(
    val pitch: Int,
    val startMillis: Long,
    val durationMillis: Long,
    val velocity: Int = 96
)

internal object LuoMidiEncoder {
    private const val TICKS_PER_QUARTER = 480

    fun encode(notes: List<LuoMidiNote>, bpm: Int = 120): ByteArray {
        require(bpm in 20..300) { "Tempo must be between 20 and 300 BPM" }
        require(notes.isNotEmpty()) { "At least one note is required" }
        val safeNotes = notes.map {
            require(it.pitch in 0..127)
            require(it.startMillis >= 0L)
            require(it.durationMillis > 0L)
            require(it.velocity in 1..127)
            it
        }
        val tempoMicros = 60_000_000 / bpm
        data class Event(val tick: Long, val order: Int, val bytes: ByteArray)
        val events = mutableListOf<Event>()
        events += Event(0L, -1, byteArrayOf(0xFF.toByte(), 0x51, 0x03,
            (tempoMicros shr 16).toByte(), (tempoMicros shr 8).toByte(), tempoMicros.toByte()))
        safeNotes.forEach { note ->
            val onTick = note.startMillis * bpm * TICKS_PER_QUARTER / 60_000L
            val offTick = (note.startMillis + note.durationMillis) * bpm * TICKS_PER_QUARTER / 60_000L
            events += Event(onTick, 1, byteArrayOf(0x90.toByte(), note.pitch.toByte(), note.velocity.toByte()))
            events += Event(maxOf(onTick + 1L, offTick), 0, byteArrayOf(0x80.toByte(), note.pitch.toByte(), 0))
        }
        events.sortWith(compareBy<Event> { it.tick }.thenBy { it.order })
        val track = ByteArrayOutputStream()
        var previousTick = 0L
        events.forEach { event ->
            writeVariableLength(track, event.tick - previousTick)
            track.write(event.bytes)
            previousTick = event.tick
        }
        writeVariableLength(track, 0)
        track.write(byteArrayOf(0xFF.toByte(), 0x2F, 0x00))
        val trackBytes = track.toByteArray()
        val output = ByteArrayOutputStream()
        output.write("MThd".toByteArray(Charsets.US_ASCII))
        writeInt32(output, 6)
        writeInt16(output, 0)
        writeInt16(output, 1)
        writeInt16(output, TICKS_PER_QUARTER)
        output.write("MTrk".toByteArray(Charsets.US_ASCII))
        writeInt32(output, trackBytes.size)
        output.write(trackBytes)
        return output.toByteArray()
    }

    private fun writeVariableLength(output: ByteArrayOutputStream, value: Long) {
        require(value >= 0L)
        var buffer = (value and 0x7F).toInt()
        var remaining = value ushr 7
        while (remaining > 0L) {
            buffer = (buffer shl 8) or ((remaining.toInt() and 0x7F) or 0x80)
            remaining = remaining ushr 7
        }
        while (true) {
            output.write(buffer and 0xFF)
            if (buffer and 0x80 != 0) buffer = buffer ushr 8 else break
        }
    }

    private fun writeInt16(output: ByteArrayOutputStream, value: Int) {
        output.write((value ushr 8) and 0xFF)
        output.write(value and 0xFF)
    }

    private fun writeInt32(output: ByteArrayOutputStream, value: Int) {
        output.write((value ushr 24) and 0xFF)
        output.write((value ushr 16) and 0xFF)
        output.write((value ushr 8) and 0xFF)
        output.write(value and 0xFF)
    }
}
