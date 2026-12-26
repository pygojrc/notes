package dev.islan.notes.editor

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.islan.notes.core.Note
import java.io.File

@Composable
fun NoteEditor(
    note: Note,
    onChange: (Note) -> Unit,
    imageFile: (String) -> File,
    pickImage: ((String) -> Unit) -> Unit,
    modifier: Modifier = Modifier
) = Unit
