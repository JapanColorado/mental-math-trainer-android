package dev.russell.mmtrainer

import dev.russell.mmtrainer.py.Rng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ActiveClockTest {
    private var real = 1000.0
    private val clock = ActiveClock { real }

    @Test
    fun timeAwayDoesNotCount() {
        val shownAt = clock()
        real += 3
        clock.pause()
        real += 600
        assertEquals(3.0, clock() - shownAt, 1e-9)  // frozen while away
        clock.resume()
        real += 2
        assertEquals(5.0, clock() - shownAt, 1e-9)
    }

    @Test
    fun repeatedCallsAreHarmless() {
        val start = clock()
        clock.resume()  // the first onStart, never paused
        clock.pause()
        real += 10
        clock.pause()
        real += 10
        clock.resume()
        clock.resume()
        real += 1
        assertEquals(1.0, clock() - start, 1e-9)
    }

    @Test
    fun timeAwayDoesNotUseUpTheSession() {
        val store = memoryStore()
        val session = Session(store, Mode.DAILY, minutes = 1.0, rng = Rng(1), clock = clock)
        assertNotNull(session.nextItem())
        clock.pause()
        real += 3600
        clock.resume()
        assertEquals(0.0, session.fractionDone, 1e-9)
        assertNotNull(session.nextItem())
        real += 200
        assertEquals(1.0, session.fractionDone, 1e-9)
    }
}
