package pl.vashats.tranceamp.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import pl.vashats.tranceamp.data.Library
import pl.vashats.tranceamp.data.Track

object MediaItems {
    fun uriFor(library: Library, t: Track): Uri =
        if (t.bundled) Uri.parse("asset:///" + t.location) else Uri.fromFile(library.fileFor(t))

    fun build(library: Library, t: Track): MediaItem = MediaItem.Builder()
        .setMediaId(t.id)
        .setUri(uriFor(library, t))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(t.title)
                .setArtist("TranceAmp")
                .setAlbumTitle(if (t.bundled) "TranceAmp · Built-in" else "TranceAmp · AI generated")
                .setGenre("Trance")
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .build()
        )
        .build()
}
