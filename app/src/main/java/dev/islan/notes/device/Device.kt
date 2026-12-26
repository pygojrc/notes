package dev.islan.notes.device

import android.Manifest
import dev.islan.notes.BuildConfig
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import dev.islan.notes.NotesApp
import dev.islan.notes.core.Reminder
import java.io.File

object Device {
    const val EXTRA_NEW_NOTE = BuildConfig.APPLICATION_ID + ".NEW_NOTE"
    const val EXTRA_NOTE_ID = BuildConfig.APPLICATION_ID + ".NOTE_ID"

    private fun lock(context: Context) = ApplicationLock(File(context.noBackupFilesDir, "lock-enabled"))

    fun locked(context: Context): Boolean = lock(context).enabled

    fun setLock(context: Context, enabled: Boolean) = lock(context).set(enabled)

    fun authenticate(activity: FragmentActivity, result: (Boolean, String?) -> Unit) {
        val biometric = if (Build.VERSION.SDK_INT >= 30) BIOMETRIC_STRONG else BIOMETRIC_WEAK
        val methods = biometric or DEVICE_CREDENTIAL
        val status = BiometricManager.from(activity).canAuthenticate(methods)
        if (status != BiometricManager.BIOMETRIC_SUCCESS) {
            result(false, "请先在系统中设置屏幕锁或生物识别，再重试")
            return
        }
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(authentication: BiometricPrompt.AuthenticationResult) {
                result(true, null)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                result(false, errString.toString())
            }
        }
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("验证身份")
            .setSubtitle("使用生物识别或设备凭据继续使用小鱼笔记")
            .setAllowedAuthenticators(methods)
            .build()
        try {
            BiometricPrompt(activity, activity.mainExecutor, callback).authenticate(info)
        } catch (_: IllegalStateException) {
            result(false, "暂时无法验证，请返回应用重试")
        }
    }

    fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(REMINDER_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private val generation = ReminderGeneration()

    fun sync(context: Context, notes: List<Reminder>) {
        generation.publish { syncReminders(context.applicationContext, notes) }
    }

    internal suspend fun refresh(context: Context) {
        val start = generation.begin()
        try {
            val notes = (context.applicationContext as NotesApp).store.pendingReminders()
            generation.ifCurrent(start) { sync(context, notes) }
        } catch (error: Exception) {
            generation.ifCurrent(start) {
                AlarmSlot(context).update(System.currentTimeMillis() + 600000)
            }
            throw error
        }
    }
}
