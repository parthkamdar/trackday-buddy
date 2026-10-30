package com.trackdaybuddy.app

import android.content.Context
import com.trackdaybuddy.format.track.TrackDefinition
import java.io.File

/**
 * The tracks this phone knows about: the bundled ones, and the ones the rider made.
 *
 * Bundled tracks ship inside the APK and are read-only; a start/finish placed on the
 * map has to go somewhere writable. Both are the same kind of thing to everything
 * downstream, so they are read through one door — three screens used to each call
 * `assets.list("tracks")` for themselves, and a rider's own track would have been
 * invisible to all of them.
 *
 * **A rider's own track wins over a bundled one of the same id.** They placed it on
 * their own ride at their own circuit; our guess at where Aruani's line goes is the
 * thing they are correcting.
 */
internal class TrackStore(private val context: Context) {

    /** Everything, rider's own first. */
    fun all(): List<TrackDefinition> {
        val mine = mine()
        val ids = mine.map { it.id }.toSet()
        return mine + bundled().filterNot { it.id in ids }
    }

    fun mine(): List<TrackDefinition> =
        dir().listFiles { f -> f.extension == EXTENSION }.orEmpty()
            .sortedBy { it.name }
            .mapNotNull { file -> runCatching { TrackDefinition.fromJson(file.readText()) }.getOrNull() }

    fun bundled(): List<TrackDefinition> =
        runCatching {
            context.assets.list(ASSET_DIR).orEmpty().mapNotNull { name ->
                runCatching {
                    TrackDefinition.fromJson(
                        context.assets.open("$ASSET_DIR/$name").bufferedReader().use { it.readText() },
                    )
                }.getOrNull()
            }
        }.getOrDefault(emptyList())

    /**
     * Writes [track] and returns the file.
     *
     * Named by id, so placing a line twice on the same track replaces it rather than
     * leaving two tracks of the same name for proximity to choose between.
     */
    fun save(track: TrackDefinition): File {
        val file = File(dir(), "${track.id}.$EXTENSION")
        file.writeText(track.toJson())
        return file
    }

    private fun dir(): File = File(context.getExternalFilesDir(null), DIR_NAME).apply { mkdirs() }

    private companion object {
        const val DIR_NAME = "tracks"
        const val ASSET_DIR = "tracks"
        const val EXTENSION = "tdbtrack"
    }
}
