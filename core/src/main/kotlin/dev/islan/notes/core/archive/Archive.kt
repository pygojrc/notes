package dev.islan.notes.core.archive

import dev.islan.notes.core.Snapshot
import java.io.File
import java.io.OutputStream

object Archive {
    fun write(snapshot: Snapshot, blobs: File, output: OutputStream): Unit = TODO()
    fun read(input: File, staging: File): Snapshot = TODO()
    fun markdown(snapshot: Snapshot, blobs: File, output: OutputStream): Unit = TODO()
}
