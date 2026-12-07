package app.katmobile

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class RemoteJournalTest {
    @Test fun missingEventClosesGapOnceAndSurvivesReopen() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val site="test-"+UUID.randomUUID()
        val id="1234abcd"
        val first="E|$id|1|1800000000|433920000"
        val second="E|$id|2|1800000005|315000000"
        try {
            RemoteJournal(context).use { db ->
                assertTrue(db.ingest(site,second))
                assertEquals(0L,db.cursor(site,id))
                val digits="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
                val us=(1..49).map { 120+it }+14000
                val encoded=us.joinToString("") { v -> "${digits[v shr 12]}${digits[(v shr 6) and 63]}${digits[v and 63]}" }
                assertFalse(db.ingest(site,"W|$id|2|${encoded.dropLast(1)}"))
                assertTrue(db.ingest(site,"W|$id|2|$encoded"))
                assertFalse(db.ingest(site,"W|$id|2|$encoded"))
                assertTrue(db.ingest(site,first))
                assertFalse(db.ingest(site,second))
            }
            RemoteJournal(context).use { db ->
                val pulses=decodeLedWave(db.recent(site).first().wave)
                assertEquals(50,pulses.size)
                assertEquals(Pulse(true,121),pulses.first())
                assertEquals(Pulse(false,14000),pulses.last())
                assertTrue(db.recent(site).last().wave.isEmpty())
                val trace="2f".repeat(23)+"ff"
                assertTrue(db.ingest(site,"$second|$trace"))
                assertEquals(trace,db.recent(site).first().trace)
                assertFalse(db.ingest(site,"$second|$trace"))
                assertEquals(2L,db.cursor(site,id))
                assertEquals(listOf(315000000L,433920000L),db.recent(site).map { it.hz })
                assertEquals(0L,db.cursor(site+"other",id))
                db.remove(site,db.recent(site).first())
                assertFalse(db.ingest(site,second))
                assertEquals(listOf(1L),db.recent(site).map { it.seq })
                db.remove(site,null)
                assertTrue(db.recent(site).isEmpty())
                assertEquals(2L,db.cursor(site,id))
                db.restore(site)
                assertEquals(listOf(1L,2L),db.recent(site,false).map { it.seq })
            }
        } finally {
            RemoteJournal(context).use { db ->
                db.writableDatabase.delete("press","site=?",arrayOf(site))
                db.writableDatabase.delete("progress","site=?",arrayOf(site))
            }
        }
    }
}
