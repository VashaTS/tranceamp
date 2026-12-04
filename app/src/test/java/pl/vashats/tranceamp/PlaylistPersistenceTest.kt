package pl.vashats.tranceamp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pl.vashats.tranceamp.data.Library
import pl.vashats.tranceamp.data.PlaylistCodec
import pl.vashats.tranceamp.data.Track
import java.io.File

class PlaylistPersistenceTest {
    @get:Rule val tmp = TemporaryFolder()

    private val bundled = listOf(
        Track("b1", "Crystal Horizon", true, "tracks/crystal_horizon.ogg", 170_000, style = "UPLIFTING", bpm = 138),
        Track("b2", "Midnight Meridian", true, "tracks/midnight_meridian.ogg", 175_000, style = "PROGRESSIVE", bpm = 132),
    )

    private fun gen(id: String, title: String) = Track(id, title, false, "$id.mp3", 150_000, "prompt $id", 42, 138, "PSY", "ACE-Step", 1_700_000_000_000)

    @Test fun codecRoundTrip() {
        val state = PlaylistCodec.State(listOf(gen("g1", "Neon Pulse"), gen("g2", "Ünïcödé “quotes” \\ slash")), listOf("g2", "b1", "g1", "b2"), "g1")
        val back = PlaylistCodec.decode(PlaylistCodec.encode(state))
        assertEquals(state, back)
    }

    @Test fun corruptOrEmptyInputGivesEmptyState() {
        for (bad in listOf(null, "", "   ", "{not json", "[]", "{\"tracks\":42}")) {
            val s = PlaylistCodec.decode(bad)
            assertTrue("input=$bad", s.generated.isEmpty())
        }
    }

    @Test fun decodeSkipsInvalidAndDuplicateEntries() {
        val json = """{"version":1,"tracks":[{"id":"a","location":"a.mp3","title":"A"},{"id":"","location":"x.mp3"},{"id":"b"},{"id":"a","location":"dup.mp3"}],"order":["a","a","zzz"]}"""
        val s = PlaylistCodec.decode(json)
        assertEquals(listOf("a"), s.generated.map { it.id })
        assertEquals("a.mp3", s.generated[0].location)
        assertEquals(listOf("a", "zzz"), s.order)
        assertNull(s.lastTrackId)
    }

    @Test fun mergeUsesSavedOrderAndAppendsUnknown() {
        val s = PlaylistCodec.State(listOf(gen("g1", "One"), gen("g2", "Two")), listOf("g1", "b2", "gone"))
        val merged = PlaylistCodec.merge(bundled, s)
        assertEquals(listOf("g1", "b2", "b1", "g2"), merged.map { it.id })
    }

    @Test fun decodeBundledAsset() {
        val json = """{"tracks":[{"id":"b1","title":"Crystal Horizon","file":"tracks/crystal_horizon.ogg","durationMs":170000,"bpm":138,"style":"UPLIFTING","seed":1381138,"prompt":"p"}]}"""
        val t = PlaylistCodec.decodeBundled(json).single()
        assertTrue(t.bundled)
        assertEquals("tracks/crystal_horizon.ogg", t.location)
        assertEquals(1381138L, t.seed)
    }

    private fun newLibrary(dir: File) = Library(File(dir, "playlist.json"), File(dir, "tracks").apply { mkdirs() }, bundled)

    @Test fun libraryPersistsAddRenameDeleteAcrossRestarts() {
        val dir = tmp.newFolder()
        val lib = newLibrary(dir)
        assertEquals(listOf("b1", "b2"), lib.tracks.value.map { it.id })

        File(dir, "tracks/g1.mp3").writeBytes(ByteArray(10))
        File(dir, "tracks/g2.mp3").writeBytes(ByteArray(10))
        lib.add(gen("g1", "Solar Odyssey"))
        lib.add(gen("g2", "Halo of Orion"))
        assertTrue(lib.rename("g1", "  My Favourite  "))
        lib.setLastTrack("g2")

        val lib2 = newLibrary(dir) // simulated app restart
        assertEquals(listOf("b1", "b2", "g1", "g2"), lib2.tracks.value.map { it.id })
        assertEquals("My Favourite", lib2.tracks.value.first { it.id == "g1" }.title)
        assertEquals("g2", lib2.lastTrack)

        assertTrue(lib2.delete("g2"))
        assertFalse(File(dir, "tracks/g2.mp3").exists())
        val lib3 = newLibrary(dir)
        assertEquals(listOf("b1", "b2", "g1"), lib3.tracks.value.map { it.id })
        assertNull(lib3.lastTrack)
    }

    @Test fun bundledTracksCannotBeRenamedOrDeleted() {
        val lib = newLibrary(tmp.newFolder())
        assertFalse(lib.rename("b1", "Hacked"))
        assertFalse(lib.delete("b1"))
        assertFalse(lib.rename("nope", "x"))
        assertEquals("Crystal Horizon", lib.tracks.value.first().title)
    }

    @Test fun blankRenameIsRejected() {
        val dir = tmp.newFolder()
        val lib = newLibrary(dir)
        File(dir, "tracks/g1.mp3").writeBytes(ByteArray(1))
        lib.add(gen("g1", "Keep"))
        assertFalse(lib.rename("g1", "   "))
        assertEquals("Keep", lib.tracks.value.last().title)
    }

    @Test fun generatedTrackWithMissingFileIsDroppedOnLoad() {
        val dir = tmp.newFolder()
        val lib = newLibrary(dir)
        File(dir, "tracks/g1.mp3").writeBytes(ByteArray(1))
        lib.add(gen("g1", "Ghost"))
        File(dir, "tracks/g1.mp3").delete()
        assertEquals(listOf("b1", "b2"), newLibrary(dir).tracks.value.map { it.id })
    }

    @Test fun corruptStateFileFallsBackToBundled() {
        val dir = tmp.newFolder()
        File(dir, "playlist.json").writeText("\u0000garbage{{{")
        assertEquals(listOf("b1", "b2"), newLibrary(dir).tracks.value.map { it.id })
    }
}
