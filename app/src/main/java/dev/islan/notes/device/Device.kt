package dev.islan.notes.device

import android.content.Context
import androidx.fragment.app.FragmentActivity
import dev.islan.notes.core.Note

object Device {
    fun locked(context: Context): Boolean = false
    fun authenticate(activity: FragmentActivity, result: (Boolean, String?) -> Unit) = Unit
    fun setLock(context: Context, enabled: Boolean) = Unit
    fun sync(context: Context, notes: List<Note>) = Unit
}
