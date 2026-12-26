package dev.islan.notes

import android.app.Application
import dev.islan.notes.data.Store

class NotesApp : Application() {
    val store: Store by lazy { TODO() }
}
