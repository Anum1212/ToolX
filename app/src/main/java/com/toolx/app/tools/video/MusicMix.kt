package com.toolx.app.tools.video

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sign
import kotlin.math.tanh

/**
 * One audio track placed on the video in Add music: the part [fromMs]..[toMs] of the audio
 * plays at [speed] on the video from [startMs] to [endMs]. If that stretch is longer than one
 * pass of the part, it repeats with [loop], otherwise the rest stays silent; a shorter stretch
 * cuts the part off. Tracks may overlap; each has its own [volume] (1 = unchanged, up to 2).
 */
data class MusicClip(
    val id: Int,
    val uri: String,
    val audioMs: Long,
    val fromMs: Long,
    val toMs: Long,
    val startMs: Long,
    val endMs: Long,
    val volume: Float = 1f,
    val speed: Float = 1f,
    val keepPitch: Boolean = true,
    val loop: Boolean = false,
    val fadeIn: Boolean = false,
    val fadeOut: Boolean = false,
) {
    /** How long one pass of the chosen part lasts on the video, after the speed change. */
    val passMs: Long get() = ((toMs - fromMs) / speed.toDouble()).roundToLong()

    /** How long it is actually heard: the video stretch, or less when a non-repeating part runs out. */
    val heardMs: Long get() = if (loop) endMs - startMs else min(endMs - startMs, passMs)

    /** Everything that changes the decoded, speed-changed audio (not volume, placement or fades). */
    val sourceKey: String get() = "$uri|$fromMs|$toMs|$speed|$keepPitch"
}

/** Pure timeline editing for [MusicClip]s (unit-tested). */
internal object MusicTimeline {

    const val MAX_CLIPS = 12
    const val MIN_MS = 500L
    const val FADE_MS = 1500L
    val SPEED_RANGE = 0.5f..2f

    /**
     * A new track for an audio file of [audioMs], placed at [atMs] on a video of [videoMs]:
     * the whole audio, for as long as it lasts or until the video ends.
     */
    fun newClip(id: Int, uri: String, audioMs: Long, atMs: Long, videoMs: Long): MusicClip {
        val start = atMs.coerceIn(0, max(0, videoMs - MIN_MS))
        return MusicClip(id, uri, audioMs, 0, audioMs, start, min(videoMs, start + audioMs))
    }

    /** Ends the video stretch where one pass of the part ends (or at the video's end). */
    fun fitToAudio(c: MusicClip, videoMs: Long): MusicClip =
        c.copy(endMs = min(videoMs, c.startMs + c.passMs).coerceAtLeast(c.startMs + MIN_MS).coerceAtMost(videoMs))

    /** Moves the stretch to start at [startMs], keeping its length and staying on the video. */
    fun moveTo(c: MusicClip, startMs: Long, videoMs: Long): MusicClip {
        val len = c.endMs - c.startMs
        val s = startMs.coerceIn(0, max(0, videoMs - len))
        return c.copy(startMs = s, endMs = s + len)
    }

    /** New part of the audio; a stretch that was fitted to the old part stays fitted. */
    fun setPart(c: MusicClip, fromMs: Long, toMs: Long, videoMs: Long): MusicClip {
        val wasFitted = !c.loop && abs((c.endMs - c.startMs) - c.passMs) < 50
        val n = c.copy(fromMs = fromMs.coerceIn(0, c.audioMs), toMs = toMs.coerceIn(0, c.audioMs))
        return if (wasFitted) fitToAudio(n, videoMs) else n
    }

    /** New speed; a fitted stretch stays fitted. */
    fun setSpeed(c: MusicClip, speed: Float, videoMs: Long): MusicClip {
        val wasFitted = !c.loop && abs((c.endMs - c.startMs) - c.passMs) < 50
        val n = c.copy(speed = speed.coerceIn(SPEED_RANGE.start, SPEED_RANGE.endInclusive))
        return if (wasFitted) fitToAudio(n, videoMs) else n
    }

    /** Keeps every clip on a video of [videoMs] (e.g. after the video was changed). */
    fun clampTo(c: MusicClip, videoMs: Long): MusicClip {
        val s = c.startMs.coerceIn(0, max(0, videoMs - MIN_MS))
        return c.copy(startMs = s, endMs = c.endMs.coerceIn(min(videoMs, s + MIN_MS), videoMs))
    }

    /** Serialised for rememberSaveable (one string per clip). */
    fun encode(c: MusicClip): String = listOf(
        c.id, c.uri, c.audioMs, c.fromMs, c.toMs, c.startMs, c.endMs,
        c.volume, c.speed, c.keepPitch, c.loop, c.fadeIn, c.fadeOut,
    ).joinToString(SEP)

    fun decode(s: String): MusicClip? = runCatching {
        val p = s.split(SEP)
        MusicClip(
            p[0].toInt(), p[1], p[2].toLong(), p[3].toLong(), p[4].toLong(), p[5].toLong(), p[6].toLong(),
            p[7].toFloat(), p[8].toFloat(), p[9].toBoolean(), p[10].toBoolean(), p[11].toBoolean(), p[12].toBoolean(),
        )
    }.getOrNull()

    private const val SEP = "\u0001"
}

/**
 * Mixes placed tracks into one stereo 16-bit stream (pure, unit-tested). Each source is the
 * track's part already decoded, resampled to the mix rate and speed-changed: one pass, which
 * repeats when the track loops.
 */
internal object MusicMixer {

    /** Interleaved stereo 16-bit frames of one prepared track. */
    fun interface Source {
        /** Copies [count] frames starting at [frame] into [dst] at frame [dstFrame]. */
        fun read(frame: Int, count: Int, dst: ShortArray, dstFrame: Int)
    }

    /** A track in frames of the mix: [frames] in one pass, heard from [start] to [end]. */
    class Track(
        val source: Source,
        val frames: Int,
        val start: Long,
        val end: Long,
        val gain: Float,
        val loop: Boolean,
        val fadeIn: Int = 0,
        val fadeOut: Int = 0,
    )

    fun ShortArray.asSource() = Source { frame, count, dst, dstFrame -> copyInto(dst, dstFrame * 2, frame * 2, (frame + count) * 2) }

    /**
     * Mixes [total] frames in blocks of [block], handing each finished block (interleaved
     * stereo, [n] frames) to [emit]. Overlapping tracks are summed and then soft-limited so
     * loud overlaps bend instead of clipping harshly.
     */
    fun mix(total: Long, tracks: List<Track>, block: Int = 44_100, check: () -> Unit = {}, emit: (ShortArray, Int) -> Unit) {
        val acc = FloatArray(block * 2)
        val tmp = ShortArray(block * 2)
        val out = ShortArray(block * 2)
        var b0 = 0L
        while (b0 < total) {
            check()
            val n = min(block.toLong(), total - b0).toInt()
            acc.fill(0f, 0, n * 2)
            for (t in tracks) addTrack(t, b0, n, acc, tmp)
            for (i in 0 until n * 2) out[i] = (limit(acc[i] / 32768f) * 32768f).roundToInt().coerceIn(-32768, 32767).toShort()
            emit(out, n)
            b0 += n
        }
    }

    /** Adds the part of [t] that falls in frames [b0, b0 + n) of the mix to [acc]. */
    fun addTrack(t: Track, b0: Long, n: Int, acc: FloatArray, tmp: ShortArray) {
        if (t.frames <= 0) return
        val heardEnd = if (t.loop) t.end else min(t.end, t.start + t.frames)
        val from = max(b0, t.start)
        val to = min(b0 + n, heardEnd)
        var f = from
        while (f < to) {
            val local = f - t.start
            val src = (local % t.frames).toInt()
            val run = min(to - f, (t.frames - src).toLong()).toInt()
            t.source.read(src, run, tmp, 0)
            val off = (f - b0).toInt()
            for (i in 0 until run) {
                val g = t.gain * envelope(local + i, heardEnd - t.start, t.fadeIn, t.fadeOut)
                acc[(off + i) * 2] += tmp[i * 2] * g
                acc[(off + i) * 2 + 1] += tmp[i * 2 + 1] * g
            }
            f += run
        }
    }

    /** Linear fade in over the first [fadeIn] frames and out over the last [fadeOut] of [length]. */
    fun envelope(local: Long, length: Long, fadeIn: Int, fadeOut: Int): Float {
        var g = 1f
        if (fadeIn > 0 && local < fadeIn) g = min(g, local.toFloat() / fadeIn)
        val left = length - local
        if (fadeOut > 0 && left < fadeOut) g = min(g, (left - 1).coerceAtLeast(0).toFloat() / fadeOut)
        return g
    }

    /** Identity up to 0.8 of full scale, then a tanh knee that never passes 1. */
    fun limit(x: Float): Float {
        val a = abs(x)
        if (a <= KNEE) return x
        return sign(x) * (KNEE + (1 - KNEE) * tanh((a - KNEE) / (1 - KNEE)))
    }

    const val KNEE = 0.8f
}
