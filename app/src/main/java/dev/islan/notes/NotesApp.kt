package dev.islan.notes

import android.app.Application
import dev.islan.notes.data.Store
import dev.islan.notes.data.openStore

class NotesApp : Application() {
    val store: Store by lazy { openStore(this) }
}
