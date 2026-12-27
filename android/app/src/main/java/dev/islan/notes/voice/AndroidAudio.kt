package dev.islan.notes.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import dev.islan.notes.core.voice.VOICE_RATE

internal fun speechAttributes(): AudioAttributes = AudioAttributes.Builder()
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .build()

internal class SystemVoiceFocus(context: Context, private val recording: Boolean) : VoiceFocus {
    private val audio = requireNotNull(context.getSystemService(AudioManager::class.java))
    private var request: AudioFocusRequest? = null
    @Volatile private var owner: Any? = null

    @Synchronized
    override fun request(lost: () -> Unit): Boolean {
        release()
        val token = Any()
        val mode = if (recording) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
            else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        val next = AudioFocusRequest.Builder(mode)
            .setAudioAttributes(speechAttributes())
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change ->
                if (owner === token && change < 0) lost()
            }, Handler(Looper.getMainLooper()))
            .build()
        if (audio.requestAudioFocus(next) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        request = next
        owner = token
        return true
    }

    @Synchronized
    override fun release() {
        owner = null
        request?.let { audio.abandonAudioFocusRequest(it) }
        request = null
    }
}

internal fun microphone(context: Context): PcmInput {
    check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    val channel = AudioFormat.CHANNEL_IN_MONO
    val encoding = AudioFormat.ENCODING_PCM_16BIT
    val minimum = AudioRecord.getMinBufferSize(VOICE_RATE, channel, encoding)
    check(minimum > 0) { "设备不支持当前录音格式" }
    val audio = AudioRecord.Builder()
        .setAudioSource(MediaRecorder.AudioSource.MIC)
        .setAudioFormat(AudioFormat.Builder()
            .setSampleRate(VOICE_RATE)
            .setChannelMask(channel)
            .setEncoding(encoding)
            .build())
        .setBufferSizeInBytes(maxOf(minimum * 2, VOICE_RATE))
        .build()
    return object : PcmInput {
        override fun begin() {
            check(audio.state == AudioRecord.STATE_INITIALIZED)
            audio.startRecording()
            check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        }

        override fun read(to: ShortArray): Int =
            audio.read(to, 0, to.size, AudioRecord.READ_NON_BLOCKING)

        override fun stop() {
            if (audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                runCatching { audio.stop() }
            }
        }

        override fun close() {
            audio.release()
        }
    }
}
