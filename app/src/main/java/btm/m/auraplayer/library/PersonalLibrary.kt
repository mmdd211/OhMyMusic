package btm.m.auraplayer.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import btm.m.auraplayer.catalog.MusicPlatform
import btm.m.auraplayer.data.LocalPlaylist
import btm.m.auraplayer.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

internal class PersonalLibrary(private val context: Context) {
    private val helper = Database(context)
    private val prefs = context.getSharedPreferences("ohmymusic.library.settings", Context.MODE_PRIVATE)
    private val changes = MutableStateFlow(0L)
    val revision: StateFlow<Long> = changes.asStateFlow()
    private val target = MutableStateFlow(
        FavoriteTarget.entries.firstOrNull { it.name == prefs.getString("favorites", null) } ?: FavoriteTarget.PERSONAL,
    )
    val favoriteTarget = target.asStateFlow()

    fun setFavoriteTarget(next: FavoriteTarget) {
        prefs.edit().putString("favorites", next.name).apply()
        target.value = next
    }

    suspend fun favoriteKeys(): Set<String> = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery("SELECT track FROM favorites", emptyArray()).mapRows { it.getString(0) }.toSet()
    }

    suspend fun isFavorite(trackKey: String): Boolean = withContext(Dispatchers.IO) {
        helper.readableDatabase.hasFavorite(trackKey)
    }

    private fun SQLiteDatabase.hasFavorite(trackKey: String): Boolean =
        rawQuery("SELECT 1 FROM favorites WHERE track=?", arrayOf(trackKey)).use { it.moveToFirst() }

    suspend fun tracksForPlatforms(platforms: Collection<MusicPlatform>): List<LibraryTrack> = withContext(Dispatchers.IO) {
        if (platforms.isEmpty()) return@withContext emptyList()
        val providers = platforms.joinToString(" OR ") { "id GLOB ?" }
        helper.readableDatabase.rawQuery(
            """
            SELECT data FROM tracks WHERE ($providers) AND id IN (
                SELECT track FROM members UNION SELECT track FROM favorites UNION SELECT track FROM history
            )
            """.trimIndent(), platforms.map { "${it.lxId}:*" }.toTypedArray(),
        ).mapRows { libraryTrack(it.getString(0)) }
    }

    suspend fun toggleFavorite(track: LibraryTrack): Boolean = change {
        val exists = hasFavorite(track.key)
        if (exists) delete("favorites", "track=?", arrayOf(track.key))
        else {
            upsertTrack(track)
            insertOrThrow("favorites", null, ContentValues().apply {
                put("track", track.key); put("saved", System.currentTimeMillis())
            })
        }
        !exists
    }

    suspend fun addFavorite(track: LibraryTrack) = change {
        upsertTrack(track)
        insertWithOnConflict("favorites", null, ContentValues().apply {
            put("track", track.key); put("saved", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    suspend fun rememberPlay(track: LibraryTrack, whenMs: Long = System.currentTimeMillis()) = change {
        upsertTrack(track)
        execSQL("INSERT INTO history(track,lastPlayed,count) VALUES(?,?,1) ON CONFLICT(track) DO UPDATE SET lastPlayed=MAX(lastPlayed,excluded.lastPlayed), count=count+1",
            arrayOf<Any>(track.key, whenMs))
    }

    suspend fun createPlaylist(name: String, tracks: List<LibraryTrack> = emptyList()): String = change {
        val id = UUID.randomUUID().toString()
        val title = name.trim().take(100)
        require(title.isNotBlank())
        putPlaylist(id, title)
        appendTracks(id, tracks)
        id
    }

    suspend fun renamePlaylist(id: String, name: String) = change {
        val title = name.trim().take(100)
        require(title.isNotBlank())
        update("playlists", ContentValues().apply { put("name", title) }, "id=?", arrayOf(id))
    }

    suspend fun removePlaylist(id: String) = change { delete("playlists", "id=?", arrayOf(id)) }

    suspend fun addTracks(id: String, tracks: List<LibraryTrack>) = change { appendTracks(id, tracks) }

    suspend fun removeTracks(id: String, keys: Set<String>) = change {
        keys.forEach { delete("members", "playlist=? AND track=?", arrayOf(id, it)) }
    }

    suspend fun moveTracks(from: String, to: String, items: List<LibraryTrack>) = change {
        if (from != to) {
            appendTracks(to, items)
            items.forEach { delete("members", "playlist=? AND track=?", arrayOf(from, it.key)) }
        }
    }

    suspend fun movePlaylist(id: String, delta: Int) = change {
        val current = rawQuery("SELECT id FROM playlists ORDER BY rank, id", emptyArray()).mapRows { it.getString(0) }
        move(current, id, delta).forEachIndexed { index, key ->
            update("playlists", ContentValues().apply { put("rank", index) }, "id=?", arrayOf(key))
        }
    }

    suspend fun moveTrack(id: String, track: String, delta: Int) = change {
        val current = rawQuery("SELECT track FROM members WHERE playlist=? ORDER BY rank, track", arrayOf(id))
            .mapRows { it.getString(0) }
        move(current, track, delta).forEachIndexed { index, key ->
            update("members", ContentValues().apply { put("rank", index) }, "playlist=? AND track=?", arrayOf(id, key))
        }
    }

    suspend fun toggleBookmark(bookmark: LibraryBookmark) = change {
        if (delete("bookmarks", "id=?", arrayOf(bookmark.key)) == 0) putBookmark(bookmark)
    }

    suspend fun removeBookmark(key: String) = change { delete("bookmarks", "id=?", arrayOf(key)) }

    suspend fun recentTracks(limit: Int): List<LibraryTrack> = withContext(Dispatchers.IO) {
        require(limit > 0)
        helper.readableDatabase.readHistory(limit).map(LibraryPlay::track)
    }

    suspend fun snapshot(): PersonalLibrarySnapshot = withContext(Dispatchers.IO) {
        val db = helper.readableDatabase
        db.transaction {
            val stars = rawQuery("SELECT t.data FROM favorites f JOIN tracks t ON t.id=f.track ORDER BY f.saved DESC", emptyArray())
                .mapRows { libraryTrack(it.getString(0)) }
            val lists = rawQuery("SELECT id,name FROM playlists ORDER BY rank,id", emptyArray()).mapRows {
                PersonalPlaylist(it.getString(0), it.getString(1), emptyList())
            }
            val rows = rawQuery("SELECT m.playlist,t.data FROM members m JOIN tracks t ON t.id=m.track ORDER BY m.rank,m.track",
                emptyArray()).mapRows { it.getString(0) to libraryTrack(it.getString(1)) }.groupBy({ it.first }, { it.second })
            val history = readHistory()
            val bookmarks = rawQuery("SELECT payload FROM bookmarks ORDER BY name", emptyArray()).mapRows {
                val json = JSONObject(it.getString(0))
                LibraryBookmark(json.getString("type"), json.getString("platform"), json.getString("id"), json.getString("name"))
            }
            PersonalLibrarySnapshot(stars, lists.map { it.copy(tracks = rows[it.id].orEmpty()) }, history, bookmarks)
        }
    }

    private fun SQLiteDatabase.readHistory(limit: Int = -1): List<LibraryPlay> =
        rawQuery(
            "SELECT t.data,h.lastPlayed,h.count FROM history h JOIN tracks t ON t.id=h.track ORDER BY h.lastPlayed DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).mapRows { LibraryPlay(libraryTrack(it.getString(0)), it.getLong(1), it.getInt(2)) }

    suspend fun merge(snapshot: PersonalLibrarySnapshot) = change {
        snapshot.favorites.forEach { track ->
            upsertTrack(track)
            insertWithOnConflict("favorites", null, ContentValues().apply {
                put("track", track.key); put("saved", System.currentTimeMillis())
            }, SQLiteDatabase.CONFLICT_IGNORE)
        }
        snapshot.playlists.forEach {
            putPlaylist(it.id, it.name)
            appendTracks(it.id, it.tracks)
        }
        snapshot.history.forEach { play ->
            upsertTrack(play.track)
            execSQL("INSERT INTO history(track,lastPlayed,count) VALUES(?,?,?) ON CONFLICT(track) DO UPDATE SET lastPlayed=MAX(lastPlayed,excluded.lastPlayed), count=MAX(count,excluded.count)",
                arrayOf<Any>(play.track.key, play.lastPlayed, play.count))
        }
        snapshot.bookmarks.forEach { putBookmark(it) }
    }

    suspend fun importLegacy(songs: List<Song>, playlists: List<LocalPlaylist>) {
        val old = context.getSharedPreferences("aura.library", Context.MODE_PRIVATE)
        val favorites = old.getStringSet("favorites", emptySet()).orEmpty()
        val known = songs.associateBy(Song::key)
        if (known.isEmpty() || favorites.isEmpty() && playlists.isEmpty() && old.all.keys.none { it.startsWith("recent.") }) return
        change {
            known.forEach { (legacyKey, song) ->
                val recent = old.getLong("recent." + legacyKey, 0)
                if (recent <= 0 && legacyKey !in favorites) return@forEach
                val stamp = "legacy-song:" + legacyKey
                if (migrationDone(stamp)) return@forEach
                val track = LibraryTrack.from(song) ?: return@forEach
                upsertTrack(track)
                if (legacyKey in favorites) execSQL("INSERT OR IGNORE INTO favorites(track,saved) VALUES(?,?)",
                    arrayOf<Any>(track.key, System.currentTimeMillis()))
                if (recent > 0) execSQL("INSERT OR IGNORE INTO history(track,lastPlayed,count) VALUES(?,?,?)",
                    arrayOf<Any>(track.key, recent, old.getInt("count." + legacyKey, 1)))
                execSQL("INSERT INTO migrations(id) VALUES(?)", arrayOf(stamp))
            }
            playlists.filter { it.name.isNotBlank() }.forEach { list ->
                val id = "legacy:" + list.id
                if (!migrationDone(id)) {
                    putPlaylist(id, list.name.take(100))
                    execSQL("INSERT INTO migrations(id) VALUES(?)", arrayOf(id))
                }
                if (!rawQuery("SELECT 1 FROM playlists WHERE id=?", arrayOf(id)).use { it.moveToFirst() }) return@forEach
                list.songKeys.forEachIndexed { rank, key ->
                    val stamp = "legacy-member:" + id + ":" + key
                    if (migrationDone(stamp)) return@forEachIndexed
                    val track = known[key]?.let(LibraryTrack::from) ?: return@forEachIndexed
                    upsertTrack(track)
                    putMember(id, track.key, rank)
                    execSQL("INSERT INTO migrations(id) VALUES(?)", arrayOf(stamp))
                }
            }
        }
    }

    private suspend fun <T> change(block: SQLiteDatabase.() -> T): T = withContext(Dispatchers.IO) {
        helper.writableDatabase.transaction(block).also { changes.update { value -> value + 1L } }
    }

    private class Database(context: Context) : SQLiteOpenHelper(context, "ohmymusic-library.db", null, 1) {
        override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE tracks(id TEXT PRIMARY KEY, data TEXT NOT NULL)")
            db.execSQL("CREATE TABLE playlists(id TEXT PRIMARY KEY, name TEXT NOT NULL, rank INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE members(playlist TEXT NOT NULL REFERENCES playlists(id) ON DELETE CASCADE, track TEXT NOT NULL REFERENCES tracks(id), rank INTEGER NOT NULL, PRIMARY KEY(playlist,track))")
            db.execSQL("CREATE INDEX playlist_member_rank ON members(playlist,rank)")
            db.execSQL("CREATE TABLE favorites(track TEXT PRIMARY KEY REFERENCES tracks(id), saved INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE history(track TEXT PRIMARY KEY REFERENCES tracks(id), lastPlayed INTEGER NOT NULL, count INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE bookmarks(id TEXT PRIMARY KEY, name TEXT NOT NULL, payload TEXT NOT NULL)")
            db.execSQL("CREATE TABLE migrations(id TEXT PRIMARY KEY)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            error("No migration from database version $oldVersion to $newVersion")
        }
    }
}

private fun SQLiteDatabase.migrationDone(stamp: String): Boolean =
    rawQuery("SELECT 1 FROM migrations WHERE id=?", arrayOf(stamp)).use { it.moveToFirst() }

private fun SQLiteDatabase.upsertTrack(track: LibraryTrack) {
    execSQL("INSERT INTO tracks(id,data) VALUES(?,?) ON CONFLICT(id) DO UPDATE SET data=excluded.data",
        arrayOf(track.key, track.toJson().toString()))
}

private fun SQLiteDatabase.putPlaylist(id: String, name: String) {
    execSQL("INSERT OR IGNORE INTO playlists(id,name,rank) VALUES(?,?,(SELECT COALESCE(MAX(rank),-1)+1 FROM playlists))",
        arrayOf(id, name))
}

private fun SQLiteDatabase.appendTracks(id: String, tracks: List<LibraryTrack>) {
    check(rawQuery("SELECT 1 FROM playlists WHERE id=?", arrayOf(id)).use { it.moveToFirst() }) { "Playlist no longer exists" }
    var rank = rawQuery("SELECT COALESCE(MAX(rank),-1)+1 FROM members WHERE playlist=?", arrayOf(id)).use {
        it.moveToFirst()
        it.getInt(0)
    }
    tracks.distinctBy(LibraryTrack::key).forEach { track ->
        upsertTrack(track)
        putMember(id, track.key, rank++)
    }
}

private fun SQLiteDatabase.putMember(id: String, key: String, rank: Int) {
    execSQL("INSERT OR IGNORE INTO members(playlist,track,rank) VALUES(?,?,?)", arrayOf<Any>(id, key, rank))
}

private fun SQLiteDatabase.putBookmark(mark: LibraryBookmark) {
    execSQL("INSERT OR REPLACE INTO bookmarks(id,name,payload) VALUES(?,?,?)", arrayOf(mark.key, mark.name, mark.toJson().toString()))
}

private fun <T> SQLiteDatabase.transaction(block: SQLiteDatabase.() -> T): T {
    beginTransactionNonExclusive()
    try {
        val result = block()
        setTransactionSuccessful()
        return result
    } finally {
        endTransaction()
    }
}

private fun <T> Cursor.mapRows(read: (Cursor) -> T): List<T> =
    use { rows -> buildList { while (rows.moveToNext()) add(read(rows)) } }

private fun libraryTrack(data: String): LibraryTrack = LibraryTrack.decode(JSONObject(data))

private fun move(ids: List<String>, id: String, delta: Int): List<String> {
    val index = ids.indexOf(id)
    if (index !in ids.indices || index + delta !in ids.indices) return ids
    return ids.toMutableList().apply { add(index + delta, removeAt(index)) }
}
