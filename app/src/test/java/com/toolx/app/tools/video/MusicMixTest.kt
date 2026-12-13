package com.toolx.app.tools.video

import com.toolx.app.tools.audio.AudioDsp
import com.toolx.app.tools.audio.Pcm
import com.toolx.app.tools.video.MusicMixer.asSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicMixTest {

    /** Stereo source where both channels of frame i hold [values][i]. */
    private fun source(vararg values: Int) = ShortArray(values.size * 2) { values[it / 2].toShort() }

    /** Left channel of the mix. */
    private fun mixLeft(total: Long, tracks: List<MusicMixer.Track>, block: Int = 1000): IntArray {
        val out = ArrayList<Int>()
        MusicMixer.mix(total, tracks, block) { b, n -> for (i in 0 until n) out += b[i * 2].toInt() }
        return out.toIntArray()
    }

    private fun track(src: ShortArray, start: Long, end: Long, gain: Float = 1f, loop: Boolean = false, fadeIn: Int = 0, fadeOut: Int = 0) =
        MusicMixer.Track(src.asSource(), src.size / 2, start, end, gain, loop, fadeIn, fadeOut)

    @Test fun trackPlaysOnlyInItsStretch() {
        val src = source(*IntArray(10) { 1000 })
        val mix = mixLeft(16, listOf(track(src, 3, 8)))
        assertArrayEquals(intArrayOf(0, 0, 0, 1000, 1000, 1000, 1000, 1000, 0, 0, 0, 0, 0, 0, 0, 0), mix)
    }

    @Test fun shortPartIsSilentAfterOnePassUnlessItRepeats() {
        val src = source(100, 200, 300)
        assertArrayEquals(intArrayOf(0, 100, 200, 300, 0, 0, 0, 0, 0, 0), mixLeft(10, listOf(track(src, 1, 9))))
        assertArrayEquals(intArrayOf(0, 100, 200, 300, 100, 200, 300, 100, 200, 0), mixLeft(10, listOf(track(src, 1, 9, loop = true))))
    }

    @Test fun overlappingTracksAddUpWithTheirOwnVolume() {
        val a = source(1000, 1000, 1000, 1000)
        val b = source(2000, 2000, 2000, 2000)
        val mix = mixLeft(6, listOf(track(a, 0, 4), track(b, 2, 6, gain = 0.5f)))
        assertArrayEquals(intArrayOf(1000, 1000, 2000, 2000, 1000, 1000), mix)
    }

    @Test fun blockSizeDoesNotChangeTheResult() {
        val a = source(*IntArray(23) { it * 37 - 400 })
        val b = source(*IntArray(5) { 900 - it * 100 })
        val tracks = listOf(track(a, 4, 61, gain = 0.7f, loop = true, fadeIn = 6, fadeOut = 9), track(b, 0, 40, loop = true))
        assertArrayEquals(mixLeft(70, tracks, block = 1000), mixLeft(70, tracks, block = 7))
    }

    @Test fun loudOverlapsBendInsteadOfWrapping() {
        val full = source(30000, 30000)
        val mix = mixLeft(2, listOf(track(full, 0, 2), track(full, 0, 2), track(full, 0, 2)))
        assertTrue(mix.all { it in 26_215..32_767 })
        assertEquals(0.5f, MusicMixer.limit(0.5f))
        assertEquals(-0.5f, MusicMixer.limit(-0.5f))
        assertTrue(MusicMixer.limit(0.9f) in 0.8f..0.9f)
        assertTrue(MusicMixer.limit(10f) <= 1f && MusicMixer.limit(10f) > MusicMixer.limit(1.2f))
    }

    @Test fun fadesRampFromSilenceAndBackToSilence() {
        assertEquals(0f, MusicMixer.envelope(0, 100, 10, 10))
        assertEquals(0.5f, MusicMixer.envelope(5, 100, 10, 10))
        assertEquals(1f, MusicMixer.envelope(50, 100, 10, 10))
        assertEquals(0f, MusicMixer.envelope(99, 100, 10, 10))
        val src = source(*IntArray(8) { 1000 })
        val mix = mixLeft(8, listOf(track(src, 0, 8, fadeIn = 4, fadeOut = 4)))
        assertArrayEquals(intArrayOf(0, 250, 500, 750, 1000, 500, 250, 0), mix)
    }

    @Test fun fadeOutFollowsWhereANonRepeatingPartEnds() {
        // The stretch is 10 frames but the part only 4, so the fade ends with the part.
        val src = source(1000, 1000, 1000, 1000)
        assertArrayEquals(intArrayOf(1000, 1000, 1000, 0, 0, 0), mixLeft(6, listOf(track(src, 0, 10, fadeOut = 2))))
    }

    @Test fun newClipCoversTheAudioOrTheRestOfTheVideo() {
        val c = MusicTimeline.newClip(1, "u", audioMs = 30_000, atMs = 5_000, videoMs = 20_000)
        assertEquals(5_000, c.startMs); assertEquals(20_000, c.endMs)
        assertEquals(0, c.fromMs); assertEquals(30_000, c.toMs)
        val short = MusicTimeline.newClip(2, "u", audioMs = 4_000, atMs = 1_000, videoMs = 20_000)
        assertEquals(5_000, short.endMs)
    }

    @Test fun speedChangesHowLongAPassLastsAndAFittedStretchFollows() {
        var c = MusicTimeline.newClip(1, "u", audioMs = 10_000, atMs = 0, videoMs = 60_000)
        assertEquals(10_000, c.endMs)
        c = MusicTimeline.setSpeed(c, 2f, 60_000)
        assertEquals(5_000, c.passMs); assertEquals(5_000, c.endMs)
        c = MusicTimeline.setSpeed(c, 0.5f, 60_000)
        assertEquals(20_000, c.endMs)
        c = MusicTimeline.setPart(c, 2_000, 4_000, 60_000)
        assertEquals(4_000, c.endMs - c.startMs)
        // A stretch the user set by hand is left alone.
        val manual = c.copy(endMs = 30_000)
        assertEquals(30_000, MusicTimeline.setSpeed(manual, 1f, 60_000).endMs)
    }

    @Test fun movingKeepsTheLengthAndStaysOnTheVideo() {
        val c = MusicTimeline.newClip(1, "u", audioMs = 8_000, atMs = 0, videoMs = 20_000)
        assertEquals(12_000, MusicTimeline.moveTo(c, 15_000, 20_000).startMs)
        assertEquals(0, MusicTimeline.moveTo(c, -3_000, 20_000).startMs)
        val m = MusicTimeline.moveTo(c, 4_000, 20_000)
        assertEquals(4_000, m.startMs); assertEquals(12_000, m.endMs)
        val clamped = MusicTimeline.clampTo(m, 10_000)
        assertEquals(4_000, clamped.startMs); assertEquals(10_000, clamped.endMs)
    }

    @Test fun clipsSurviveSaving() {
        val c = MusicClip(7, "content://x/a|b", 9_000, 100, 8_000, 2_000, 9_000, 1.35f, 0.75f, false, true, true, false)
        assertEquals(c, MusicTimeline.decode(MusicTimeline.encode(c)))
        assertNull(MusicTimeline.decode("garbage"))
    }

    @Test fun toStereoCopiesMonoAndFoldsSurround() {
        val mono = AudioDsp.toStereo(Pcm(8000, 1, shortArrayOf(1, 2, 3)))
        assertArrayEquals(shortArrayOf(1, 1, 2, 2, 3, 3), mono.samples)
        val quad = AudioDsp.toStereo(Pcm(8000, 4, shortArrayOf(10, 20, 30, 40)))
        assertArrayEquals(shortArrayOf(20, 30), quad.samples)
    }
}
