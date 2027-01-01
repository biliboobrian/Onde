package app.onde.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.net.toUri
import androidx.work.*
import app.onde.OndeApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Copie hebdomadaire de la bibliothèque dans un dossier choisi par l'utilisateur. */
class AutoBackup(private val app: OndeApp) {
    private val lock = Mutex()
    private val resolver get() = app.contentResolver

    suspend fun choose(folder: Uri) {
        resolver.takePersistableUriPermission(folder, ACCESS)
        if (app.settings.backupFolder.value != folder.toString()) release()
        app.settings.backupFolder.value = folder.toString()
        app.settings.backupAt.value = 0
        app.settings.backupFailed.value = false
        runIfDue()
        app.messages.emit(if (app.settings.backupFailed.value) FAILED else "Sauvegarde automatique activée")
    }

    fun disable() { release(); app.settings.backupFolder.value = ""; app.settings.backupFailed.value = false }

    private fun release() {
        val old = app.settings.backupFolder.value
        if (old.isNotEmpty()) runCatching { resolver.releasePersistableUriPermission(old.toUri(), ACCESS) }
    }

    suspend fun runIfDue(): Unit = lock.withLock {
        val folder = app.settings.backupFolder.value
        val age = System.currentTimeMillis() - app.settings.backupAt.value
        if (folder.isEmpty() || (age in 0 until TimeUnit.DAYS.toMillis(7) && !app.settings.backupFailed.value)) return
        try {
            withContext(Dispatchers.IO) { write(folder.toUri()) }
            app.settings.backupFailed.value = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            app.errors.report("stockage", "Sauvegarde automatique échouée", e)
            app.settings.backupFailed.value = true // dossier supprimé, carte retirée ou accès révoqué
        }
    }

    private suspend fun write(tree: Uri) {
        val backup = Backup(app.library, app.settings.mixId.value)
        // Une bibliothèque vide ne doit pas pousser dehors les bonnes copies.
        if (backup.isEmpty()) return
        val text = backup.export()
        val name = "onde-sauvegarde-${LocalDate.now()}.json"
        val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val file = files(tree)[name] ?: DocumentsContract.createDocument(resolver, folder, "application/json", name) ?: error("Création refusée")
        resolver.openOutputStream(file, "wt")!!.use { it.write(text.toByteArray()) }
        app.settings.backupAt.value = System.currentTimeMillis()
        val all = files(tree)
        for (old in outdated(all.keys)) runCatching { DocumentsContract.deleteDocument(resolver, all.getValue(old)) }
    }

    private fun files(tree: Uri): Map<String, Uri> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val found = HashMap<String, Uri>()
        resolver.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME), null, null, null)!!.use {
            while (it.moveToNext()) found[it.getString(1)] = DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0))
        }
        return found
    }

    companion object {
        const val FAILED = "Sauvegarde automatique impossible : choisis à nouveau le dossier dans les réglages"
        private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        private val mine = Regex("onde-sauvegarde-\\d{4}-\\d{2}-\\d{2}\\.json")

        /** Copies automatiques à supprimer : tout sauf les 4 dernières. Les autres fichiers du dossier sont ignorés. */
        fun outdated(names: Collection<String>) = names.filter(mine::matches).sortedDescending().drop(4)

        fun schedule(context: Context, on: Boolean) {
            val work = WorkManager.getInstance(context)
            if (on) work.enqueueUniquePeriodicWork(
                "sauvegarde", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<BackupWorker>(24, TimeUnit.HOURS).build(),
            ) else work.cancelUniqueWork("sauvegarde")
        }
    }
}

/** Passe chaque jour, mais n'écrit qu'une fois par semaine. */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result { (applicationContext as OndeApp).autoBackup.runIfDue(); return Result.success() }
}
