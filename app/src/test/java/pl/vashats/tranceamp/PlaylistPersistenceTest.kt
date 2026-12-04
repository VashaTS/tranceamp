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

    // ---- v1.1: reorder, remove/restore built-ins ----

    private fun libWithGenerated(dir: File): Library {
        val lib = newLibrary(dir)
        for (id in listOf("g1", "g2")) { File(dir, "tracks/$id.mp3").writeBytes(ByteArray(4)); lib.add(gen(id, id.uppercase())) }
        return lib
    }

    @Test fun reorderIncludingBuiltinsPersistsAcrossRestarts() {
        val dir = tmp.newFolder()
        val lib = libWithGenerated(dir)
        assertEquals(listOf("b1", "b2", "g1", "g2"), lib.tracks.value.map { it.id })
        assertTrue(lib.move(3, 0))          // g2 to top
        assertTrue(lib.move(1, 3))          // b1 to bottom
        assertEquals(listOf("g2", "b2", "g1", "b1"), lib.tracks.value.map { it.id })
        assertFalse(lib.move(0, 9)); assertFalse(lib.move(2, 2))
        assertEquals(listOf("g2", "b2", "g1", "b1"), newLibrary(dir).tracks.value.map { it.id })

        lib.reorder(listOf("b1", "g1", "unknown", "b1")) // partial list: rest keeps relative order
        assertEquals(listOf("b1", "g1", "g2", "b2"), newLibrary(dir).tracks.value.map { it.id })
    }

    @Test fun newGeneratedTrackGoesToEndOfCustomOrder() {
        val dir = tmp.newFolder()
        val lib = libWithGenerated(dir)
        lib.move(0, 3)
        File(dir, "tracks/g3.mp3").writeBytes(ByteArray(4)); lib.add(gen("g3", "New"))
        assertEquals(listOf("b2", "g1", "g2", "b1", "g3"), newLibrary(dir).tracks.value.map { it.id })
    }

    @Test fun removeBuiltinOnlyHidesItAndRestoreBringsItBackWithoutDuplicates() {
        val dir = tmp.newFolder()
        val lib = libWithGenerated(dir)
        lib.setLastTrack("b1")
        assertTrue(lib.removeBundled("b1"))
        assertFalse(lib.removeBundled("b1"))   // already hidden
        assertFalse(lib.removeBundled("g1"))   // generated tracks use delete()
        assertTrue(File(dir, "tracks/g1.mp3").exists())
        assertEquals(listOf("b2", "g1", "g2"), lib.tracks.value.map { it.id })
        assertEquals(1, lib.hiddenBundledCount)
        assertNull(lib.lastTrack)

        val lib2 = newLibrary(dir) // restart keeps it hidden
        assertEquals(listOf("b2", "g1", "g2"), lib2.tracks.value.map { it.id })
        assertTrue(lib2.removeBundled("b2"))
        assertEquals(listOf("g1", "g2"), lib2.tracks.value.map { it.id })

        assertEquals(2, lib2.restoreBundled())   // appended at the end, original bundled order
        assertEquals(listOf("g1", "g2", "b1", "b2"), lib2.tracks.value.map { it.id })
        assertEquals(0, lib2.restoreBundled())   // second restore: nothing, no duplicates
        assertEquals(0, lib2.hiddenBundledCount)
        val ids = newLibrary(dir).tracks.value.map { it.id }
        assertEquals(listOf("g1", "g2", "b1", "b2"), ids)
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test fun v10StateFileLoadsUnchanged() {
        val dir = tmp.newFolder()
        File(dir, "tracks").mkdirs(); File(dir, "tracks/g1.mp3").writeBytes(ByteArray(4))
        // exactly what TranceAmp 1.0 wrote (no hiddenBundled key)
        File(dir, "playlist.json").writeText("""{"version":1,"lastTrackId":"g1","order":["b1","b2","g1"],
            "tracks":[{"id":"g1","title":"Old One","location":"g1.mp3","durationMs":150000,"prompt":"p","seed":7,"bpm":138,"style":"PSY","model":"m","createdAt":1}]}""")
        val lib = newLibrary(dir)
        assertEquals(listOf("b1", "b2", "g1"), lib.tracks.value.map { it.id })
        assertEquals("g1", lib.lastTrack)
        assertEquals(0, lib.hiddenBundledCount)
        lib.move(2, 0)
        val again = PlaylistCodec.decode(File(dir, "playlist.json").readText())
        assertEquals(listOf("g1", "b1", "b2"), again.order)
        assertTrue(again.hiddenBundled.isEmpty())
    }

    @Test fun codecRoundTripsHiddenBundledAndIgnoresUnknownHiddenIds() {
        val st = PlaylistCodec.State(emptyList(), listOf("b2"), null, setOf("b1", "removed-in-future"))
        assertEquals(st, PlaylistCodec.decode(PlaylistCodec.encode(st)))
        assertEquals(listOf("b2"), PlaylistCodec.merge(bundled, st).map { it.id })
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
