package dev.russell.mmtrainer

import dev.russell.mmtrainer.py.Rng
import dev.russell.mmtrainer.py.pyStr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone

/** Sessions the system killed before they were finished, closed when the store is next opened. */
class OrphanedSessionsTest {
    private val db = JdbcDb()
    private val clock = Clock()
    private lateinit var store: Store

    @Before
    fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))  // day boundaries (4 am local) at fixed clock times
        store = open()
    }

    /** The app's process starting (again) on the same database. */
    private fun open() = Store(db).also { it.now = clock }

    /** Answers [n] problems, one every ten seconds, without finishing. */
    private fun answer(session: Session, n: Int, seconds: Double = 1.0, correct: Boolean = true) {
        session.budget = null
        var left = n
        while (left > 0) {
            val item = session.nextItem()!!
            if (item.isLesson) continue
            val p = item.problem!!
            val value = if (correct) p.answer else p.answer * 3 + 7
            clock.t += 10
            session.submit(item, pyStr(value), value, seconds)
            left--
        }
    }

    private fun daily(seed: Long = 7) = Session(store, Mode.DAILY, rng = Rng(seed))
    private fun sessionRow(id: Long) = db.query("SELECT * FROM sessions WHERE id=?", listOf(id)).single()
    private fun items() = db.query("SELECT * FROM items ORDER BY id").map { it.toString() }

    @Test
    fun killedSessionCountsOnTheDayItHappened() {
        val session = daily()
        answer(session, 3)
        val lastAnswer = clock.t
        clock.t += DAY
        store = open()
        val row = sessionRow(session.sessionId)
        assertEquals(lastAnswer, row.double("end_ts"), 1e-6)
        assertEquals(3, row.int("n"))
        assertEquals(3, row.int("n_correct"))
        assertEquals(0, store.sessionsToday())
        assertEquals(listOf(true, false), store.recentActivity(2))
        assertEquals(1, store.streak())
    }

    @Test
    fun oneAnswerCountsLikeAnEndedSessionAndNoneDoesNot() {
        val unanswered = daily()
        store = open()
        assertEquals(0, store.sessionsToday())
        assertEquals(0, sessionRow(unanswered.sessionId).int("n"))

        val ended = daily()
        answer(ended, 1)
        ended.finish()
        assertEquals(1, store.sessionsToday())
        answer(daily(), 1)
        store = open()
        assertEquals(2, store.sessionsToday())
    }

    /** The same answers, finished in one database and killed in the other, leave the same schedule. */
    @Test
    fun reschedulesSkillsAsFinishingWould() {
        for ((seconds, correct) in listOf(0.5 to true, 3.0 to true, 60.0 to true, 1.0 to false)) {
            fun run(kill: Boolean): List<String> {
                val db = JdbcDb()
                val clock = Clock()
                var store = Store(db).also { it.now = clock }
                store.introduce("s_add")
                store.introduce("s_sub")
                clock.t += 3 * DAY
                val session = Session(store, Mode.DAILY, rng = Rng(3))
                session.budget = null
                repeat(12) {
                    var item = session.nextItem()!!
                    while (item.isLesson) item = session.nextItem()!!
                    val value = if (correct) item.problem!!.answer else item.problem!!.answer * 3 + 7
                    session.submit(item, pyStr(value), value, seconds)
                }
                if (kill) {
                    clock.t += 2 * DAY
                    store = Store(db)
                } else session.finish()
                return db.query("SELECT id, level, interval_days, due_ts FROM items ORDER BY id").map { it.toString() }
            }
            assertEquals("$seconds s, correct=$correct", run(kill = false), run(kill = true))
        }
    }

    @Test
    fun closingHappensOnce() {
        store.introduce("s_add")
        clock.t += DAY
        answer(daily(), 8)
        store = open()
        val items = items()
        val sessions = db.query("SELECT * FROM sessions").map { it.toString() }
        clock.t += 5 * DAY
        store = open()
        assertEquals(items, items())
        assertEquals(sessions, db.query("SELECT * FROM sessions").map { it.toString() })
    }

    @Test
    fun anOldOrphanDoesNotUndoLaterRescheduling() {
        store.introduce("s_add")
        answer(daily(), 8, correct = false)                // killed, and left open by an older version
        clock.t += DAY
        val later = store.startSession("daily")
        store.record(later, "daily", "skill", "s_add", level = 0, correct = true, timeMs = 1000.0, targetMs = 4000.0)
        store.rescheduleSkill("s_add", 1.0, 2.0, false)
        store.endSession(later, 1, 1)
        val before = db.query("SELECT due_ts, interval_days FROM items WHERE id='s_add'").single().toString()
        store = open()
        assertEquals(before, db.query("SELECT due_ts, interval_days FROM items WHERE id='s_add'").single().toString())
    }

    @Test
    fun killedPracticeAndBenchmarkDoNotCountAsQuickSessions() {
        store.introduce("s_add")
        val schedule = items()
        val practice = Session(store, Mode.PRACTICE, itemIds = listOf("s_add"), rng = Rng(2))
        answer(practice, 3, seconds = 100.0)
        val benchmark = Session(store, Mode.BENCHMARK, rng = Rng(5))
        answer(benchmark, 3)
        store = open()
        assertEquals(3, sessionRow(practice.sessionId).int("n"))
        assertEquals(schedule, items())
        assertTrue(store.benchmarks().isEmpty())
        assertEquals(0, store.sessionsToday())
    }

    @Test
    fun aRunningSessionIsLeftOpen() {
        val abandoned = daily()
        answer(abandoned, 2)
        val running = daily()
        answer(running, 2)
        store.abandonSession(abandoned.sessionId)
        assertEquals(2, sessionRow(abandoned.sessionId).int("n"))
        assertEquals(null, sessionRow(running.sessionId).doubleOrNull("end_ts"))
        assertEquals(1, store.sessionsToday())
        answer(running, 1)
        running.finish()
        assertEquals(3, sessionRow(running.sessionId).int("n"))
        assertEquals(2, store.sessionsToday())
    }
}
