package com.gomusicdl.android

import com.gomusicdl.android.player.RippleField
import com.gomusicdl.android.player.WaveformFrame
import com.gomusicdl.android.player.WaveformHistory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RippleFieldTest {
    private val head = WaveformHistory.CURSOR
    private val step = WaveformHistory.STEP_US

    private fun pulse(level: Float, age: Int = 0, fractionUs: Long = 0): WaveformFrame {
        val samples = FloatArray(WaveformHistory.SIZE)
        samples[head - age] = level
        return WaveformFrame(samples, (120L + age) * step + fractionUs)
    }

    private fun assertStill(field: RippleField) {
        assertEquals(0f, field.impact, 0f)
        assertTrue(field.forces.all { it == 0f })
        assertTrue(field.radii.all { it == 0f })
    }

    @Test
    fun bufferedFutureAudioCannotCreateOrAmplifyARipple() {
        val field = RippleField()
        val frame = pulse(0f)
        frame.samples.fill(1f, head + 1)
        field.update(frame)
        assertStill(field)

        val expected = RippleField().apply { update(pulse(.2f)) }
        frame.samples[head] = .2f
        field.update(frame)
        assertEquals(expected.impact, field.impact, 0f)
        assertArrayEquals(expected.forces, field.forces, 0f)
        assertArrayEquals(expected.radii, field.radii, 0f)
    }

    @Test
    fun silenceAndMissingPlaybackHeadClearPreviousCrests() {
        val field = RippleField()
        field.update(pulse(1f))
        assertTrue(field.impact > 0f)
        field.update(pulse(0f))
        assertStill(field)
        field.update(pulse(.9f))
        field.update(pulse(.9f).copy(timeUs = -1L))
        assertStill(field)
    }

    @Test
    fun strongerAttackProducesBrighterWiderCrestAtTheSameAge() {
        val quiet = RippleField().apply { update(pulse(.12f, age = 3)) }
        val loud = RippleField().apply { update(pulse(.85f, age = 3)) }
        assertTrue(quiet.radii[0] > 0f && quiet.forces[0] > 0f)
        assertTrue(loud.radii[0] > quiet.radii[0])
        assertTrue(loud.forces[0] > quiet.forces[0])
        assertTrue(loud.impact > quiet.impact)
        val full = RippleField().apply { update(pulse(1f, age = 3)) }
        assertTrue(full.radii[0] > loud.radii[0])
        assertTrue(full.forces[0] > loud.forces[0])
    }

    @Test
    fun onePulseExpandsBetweenSamplesThenFadesWithoutAnotherAttack() {
        val field = RippleField()
        field.update(pulse(1f))
        val start = field.radii[0]
        val strength = field.forces[0]
        field.update(pulse(1f, fractionUs = step / 2))
        val halfway = field.radii[0]
        assertTrue(halfway > start)
        field.update(pulse(1f, age = 20))
        assertTrue(field.radii[0] > halfway)
        assertTrue(field.forces[0] > 0f && field.forces[0] < strength)
        assertEquals(0f, field.impact, 0f)
        field.update(pulse(1f, age = 60))
        assertStill(field)
    }

    @Test
    fun pausedMediaClockFreezesEveryRingAndSeekingBackRebuildsTheSameFrame() {
        val field = RippleField()
        val frame = pulse(.65f, age = 2, fractionUs = step / 3)
        frame.samples[head - 17] = .4f
        field.update(frame)
        val radii = field.radii.copyOf()
        val forces = field.forces.copyOf()
        val impact = field.impact
        assertEquals(2, forces.count { it > 0f })
        repeat(5) {
            field.update(frame)
            assertArrayEquals(radii, field.radii, 0f)
            assertArrayEquals(forces, field.forces, 0f)
            assertEquals(impact, field.impact, 0f)
        }
        field.update(pulse(0f, age = 70))
        field.update(frame)
        assertArrayEquals(radii, field.radii, 0f)
        assertArrayEquals(forces, field.forces, 0f)
        assertEquals(impact, field.impact, 0f)
    }

    @Test
    fun denseAttacksAndSustainedAudioStayWithinTheFixedRingBudget() {
        val field = RippleField()
        var maximum = 0
        for (period in 1..16) {
            for (phase in 0 until period) {
                val samples = FloatArray(WaveformHistory.SIZE) { i ->
                    if ((head - i + phase) % period == 0) 1f else 0f
                }
                field.update(WaveformFrame(samples, (240L + phase) * step + step - 1))
                maximum = maxOf(maximum, field.forces.count { it > 0f })
                assertTrue(field.impact in 0f..1f)
                assertTrue(field.forces.all { it in 0f..1f })
                assertTrue(field.radii.all { it.isFinite() && it >= 0f })
                assertEquals(field.radii.size, field.forces.size)
            }
        }
        assertEquals(field.forces.size, maximum)
    }
}
