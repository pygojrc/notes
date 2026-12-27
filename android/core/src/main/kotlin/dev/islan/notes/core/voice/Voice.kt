package dev.islan.notes.core.voice

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

const val VOICE_RATE = 16000
private const val HEADER_BYTES = 44
private const val MAX_BYTES = 16 * 1024 * 1024 - HEADER_BYTES
private const val BYTES_PER_MS = VOICE_RATE * 2 / 1000
private val validKey = Regex("[a-zA-Z0-9_-]{1,80}")

private fun waveHeader(bytes: Int): ByteArray = ByteBuffer.allocate(HEADER_BYTES)
    .order(ByteOrder.LITTLE_ENDIAN)
    .put("RIFF".toByteArray()).putInt(bytes + 36)
    .put("WAVEfmt ".toByteArray()).putInt(16)
    .putShort(1).putShort(1).putInt(VOICE_RATE).putInt(VOICE_RATE * 2)
    .putShort(2).putShort(16)
    .put("data".toByteArray()).putInt(bytes).array()

fun validateVoice(file: File): Long {
    try {
        require(file.isFile) { "缺少录音文件" }
        RandomAccessFile(file, "r").use { input ->
            val size = input.length() - HEADER_BYTES
            require(size in BYTES_PER_MS..MAX_BYTES && size % 2 == 0L) { "录音大小不符合要求" }
            val header = ByteArray(HEADER_BYTES)
            input.readFully(header)
            require(header.contentEquals(waveHeader(size.toInt()))) { "无效的 PCM 录音格式" }
            return size / BYTES_PER_MS
        }
    } catch (error: IOException) {
        throw IllegalArgumentException("录音文件无法读取", error)
    }
}

data class VoiceInfo(
    val durationMs: Long = 0,
    val peaks: List<Int> = emptyList(),
    val full: Boolean = false
)

data class VoiceExport(val file: File, val info: VoiceInfo)

private class Meter {
    private val buckets = IntArray(128)
    private var width = VOICE_RATE / 20
    private var count = 0

    val info: VoiceInfo
        get() = VoiceInfo(
            count.toLong() * 1000 / VOICE_RATE,
            List((count + width - 1) / width) { buckets[it] * 100 / 32768 },
            count * 2 >= MAX_BYTES
        )

    fun add(sample: Short) {
        if (count == width * buckets.size) {
            for (i in 0 until buckets.size / 2) {
                buckets[i] = maxOf(buckets[i * 2], buckets[i * 2 + 1])
            }
            buckets.fill(0, buckets.size / 2)
            width *= 2
        }
        val slot = count / width
        buckets[slot] = maxOf(buckets[slot], abs(sample.toInt()))
        count++
    }

    fun load(raw: RandomAccessFile) {
        require(raw.length() in 0..MAX_BYTES.toLong()) { "录音草稿超出上限" }
        val limit = raw.length() / 2 * 2
        val buffer = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
        raw.seek(0)
        while (raw.filePointer < limit) {
            val length = minOf(buffer.capacity().toLong(), limit - raw.filePointer).toInt()
            raw.readFully(buffer.array(), 0, length)
            buffer.clear()
            repeat(length / 2) { add(buffer.short) }
        }
    }
}

class VoiceDraft(private val directory: File, private val id: String) {
    init { require(validKey.matches(id)) }
    private val pcm = File(directory, "$id.pcm")
    private val wave = File(directory, "$id.wav")

    fun writer(): Writer {
        require(directory.isDirectory || directory.mkdirs()) { "无法创建录音草稿目录" }
        val raw = RandomAccessFile(pcm, "rw")
        try {
            checkNotNull(raw.channel.tryLock()) { "录音草稿正在使用" }
            return Writer(raw)
        } catch (error: Exception) {
            raw.close()
            throw error
        }
    }

    fun inspect(): VoiceInfo {
        if (!pcm.exists()) return VoiceInfo()
        return RandomAccessFile(pcm, "r").use { raw -> Meter().apply { load(raw) }.info }
    }

    fun export(): VoiceExport {
        val info = inspect()
        require(info.durationMs > 0) { "录音为空" }
        val length = (pcm.length() / 2 * 2).toInt()
        require(length in BYTES_PER_MS..MAX_BYTES)
        try {
            wave.outputStream().use { output ->
                output.write(waveHeader(length))
                pcm.inputStream().use { input ->
                    val buffer = ByteArray(16384)
                    var remaining = length
                    while (remaining > 0) {
                        val size = input.read(buffer, 0, minOf(remaining, buffer.size))
                        require(size > 0) { "录音草稿读取不完整" }
                        output.write(buffer, 0, size)
                        remaining -= size
                    }
                }
                output.fd.sync()
            }
            require(validateVoice(wave) == info.durationMs)
            return VoiceExport(wave, info)
        } catch (error: Exception) {
            wave.delete()
            throw error
        }
    }

    fun clear() {
        for (file in listOf(wave, pcm)) {
            check(!file.exists() || file.delete()) { "无法清理录音草稿" }
        }
    }

    class Writer internal constructor(private val raw: RandomAccessFile) : Closeable {
        private val meter = Meter().apply { load(raw) }
        private val buffer = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
        private var flushed = raw.filePointer
        val info: VoiceInfo get() = meter.info

        init {
            if (raw.length() != raw.filePointer) raw.setLength(raw.filePointer)
        }

        fun append(samples: ShortArray, count: Int) {
            require(count in 0..samples.size)
            val limit = minOf(count, (MAX_BYTES - raw.filePointer.toInt()) / 2)
            var offset = 0
            while (offset < limit) {
                buffer.clear()
                val batch = minOf(limit - offset, buffer.capacity() / 2)
                for (i in offset until offset + batch) buffer.putShort(samples[i])
                raw.write(buffer.array(), 0, batch * 2)
                for (i in offset until offset + batch) meter.add(samples[i])
                offset += batch
            }
            if (raw.filePointer - flushed >= VOICE_RATE * 2) {
                raw.fd.sync()
                flushed = raw.filePointer
            }
        }

        override fun close() {
            raw.use { it.fd.sync() }
        }
    }

    companion object {
        fun available(directory: File): List<String> = directory.listFiles().orEmpty()
            .filter { it.isFile && it.extension == "pcm" && it.length() > 0 && validKey.matches(it.nameWithoutExtension) }
            .sortedByDescending { it.lastModified() }
            .map { it.nameWithoutExtension }

        fun clearAll(directory: File) {
            directory.listFiles().orEmpty()
                .filter { it.isFile && it.extension in setOf("pcm", "wav") && validKey.matches(it.nameWithoutExtension) }
                .forEach { check(it.delete()) { "无法清理录音草稿" } }
        }
    }
}
