package btm.m.auraplayer.library

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.sources.readLimited
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

internal class LibraryBackup(private val context: Context) {
    private companion object { val localBackupLock = Mutex() }
    private val prefs = context.getSharedPreferences("ohmymusic.library.settings", Context.MODE_PRIVATE)
    private val autoFile = AtomicFile(File(context.noBackupFilesDir, "ohmymusic-library-backup.json"))

    val automatic: Boolean get() = prefs.getBoolean("automaticBackup", false)
    val hasLocalBackup: Boolean get() = autoFile.baseFile.exists()

    fun setAutomatic(enabled: Boolean) {
        val work = WorkManager.getInstance(context)
        if (enabled) {
            work.enqueueUniquePeriodicWork(
                "ohmymusic-library-backup",
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<LibraryBackupWorker>(1, TimeUnit.DAYS).build(),
            )
        } else work.cancelUniqueWork("ohmymusic-library-backup")
        prefs.edit().putBoolean("automaticBackup", enabled).apply()
    }

    suspend fun writeLocal(snapshot: PersonalLibrarySnapshot) = withContext(Dispatchers.IO) {
        val bytes = LibraryBackupCodec.encode(snapshot)
        localBackupLock.withLock {
            val stream = autoFile.startWrite()
            try {
                stream.write(bytes)
                autoFile.finishWrite(stream)
            } catch (failure: Exception) {
                autoFile.failWrite(stream)
                throw failure
            }
        }
    }

    suspend fun readLocal(): PersonalLibrarySnapshot = withContext(Dispatchers.IO) {
        localBackupLock.withLock {
            autoFile.openRead().use { LibraryBackupCodec.decode(it.readLimited(LibraryBackupCodec.LIMIT)) }
        }
    }

    suspend fun read(uri: Uri): PersonalLibrarySnapshot = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readLimited(LibraryBackupCodec.LIMIT) }
            ?: error("Cannot open backup")
        LibraryBackupCodec.decode(bytes)
    }

    suspend fun write(uri: Uri, snapshot: PersonalLibrarySnapshot) = withContext(Dispatchers.IO) {
        val bytes = LibraryBackupCodec.encode(snapshot)
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: error("Cannot write backup")
    }
}

class LibraryBackupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as AuraApplication
        val backup = LibraryBackup(app)
        if (!backup.automatic) return Result.success()
        return try {
            backup.writeLocal(app.personalLibrary.snapshot())
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
