package dev.islan.notes

import android.app.Application
import dev.islan.notes.data.*
import kotlinx.coroutines.*

class NotesApp : Application() {
    val store: Store by lazy { openStore(this) }
    val transfer: Transfer by lazy { Transfer(filesDir, store) }
    val writers = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        writers.launch(Dispatchers.IO) { transfer.clearStaging() }
    }
}
