package dev.islan.notes.data

import android.graphics.ImageDecoder
import android.net.Uri
import dev.islan.notes.core.*
import dev.islan.notes.core.archive.Archive
import dev.islan.notes.core.ink.validateInk
import dev.islan.notes.core.voice.validateVoice
import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class Prepared internal constructor(val snapshot: Snapshot, val stage: File) : Closeable {
    override fun close() { stage.deleteRecursively() }
}

class Transfer(private val root: File, private val store: Store) {
    private val pictures = root.resolve("images")
    private val sessions = root.resolve("transfer")
    private val work = sessions.resolve(newId())
    private val stagingLock = Mutex()
    private var initialized = false
    private val hashPattern = Regex("[0-9a-f]{64}")

    fun image(hash: String): File {
        require(hashPattern.matches(hash))
        return pictures.resolve(hash)
    }

    fun temporary(): File {
        check(work.isDirectory || work.mkdirs())
        return File.createTempFile("xiaoyu-", ".tmp", work)
    }

    private fun publish(source: File, hash: String) {
        check(pictures.isDirectory || pictures.mkdirs())
        val target = image(hash)
        if (target.isFile && target.sha256() == hash) return
        RandomAccessFile(source, "rw").use { it.fd.sync() }
        Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    suspend fun addImage(input: InputStream) = add(input, null)
    suspend fun addInk(bytes: ByteArray) = add(bytes.inputStream(), INK_MIME)
    suspend fun addVoice(file: File, durationMs: Long) = file.inputStream().use { add(it, VOICE_MIME, durationMs) }

    private suspend fun add(input: InputStream, mime: String?, durationMs: Long = 0L): String {
        clearStaging()
        val source = temporary()
        try {
            source.copyLimited(input, (if (mime == INK_MIME) 4L else 16L) * 1024 * 1024)
            when (mime) {
                INK_MIME -> validateInk(source.readBytes())
                VOICE_MIME -> require(validateVoice(source) == durationMs) { "录音时长与文件不一致" }
            }
            val blob = Blob(source.sha256(), source.length(), mime ?: source.imageMime())
            publish(source, blob.hash)
            store.register(blob)
            return blob.hash
        } finally {
            source.delete()
        }
    }

    suspend fun export(file: File, markdown: Boolean = false) {
        val snapshot = store.snapshot()
        file.outputStream().buffered().use {
            if (markdown) Archive.markdown(snapshot, pictures, it) else Archive.write(snapshot, pictures, it)
        }
    }

    fun verifyExport(file: File, input: InputStream) {
        val expected = file.length()
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        var total = 0L
        while (total <= expected) {
            val bytes = input.read(buffer)
            if (bytes < 0) break
            digest.update(buffer, 0, bytes)
            total += bytes
        }
        require(total == expected && digest.digest().hex() == file.sha256()) {
            "导出文件回读不一致，请勿使用该文件，检查空间后重新导出。"
        }
    }

    fun prepare(input: InputStream): Prepared {
        val source = temporary()
        val stage = work.resolve(newId())
        try {
            source.copyLimited(input, Archive.MAX_ZIP_BYTES)
            val snapshot = Archive.read(source, stage)
            val durations = mutableMapOf<String,Long>()
            for (blob in snapshot.blobs) {
                val asset = stage.resolve(blob.hash)
                when (blob.mime) {
                    INK_MIME -> validateInk(asset.readBytes())
                    VOICE_MIME -> durations[blob.hash] = validateVoice(asset)
                    else -> require(asset.imageMime() == blob.mime) { "图片与声明格式不符" }
                }
            }
            val documents = snapshot.notes.asSequence().map { it.document } + snapshot.history.asSequence().map { it.document }
            for (block in documents.flatMap { it.blocks.asSequence() }) {
                if (block.kind == Kind.VOICE) require(durations[block.hash] == block.durationMs) { "录音时长校验失败" }
            }
            return Prepared(snapshot, stage)
        } catch (e: Exception) {
            stage.deleteRecursively()
            throw e
        } finally {
            source.delete()
        }
    }

    suspend fun restore(prepared: Prepared) {
        clearStaging()
        val journal = work.resolve("publishing")
        val additions = prepared.snapshot.blobs.map { it.hash }.filterNot { image(it).exists() }
        journal.outputStream().use { output ->
            output.write(additions.joinToString("\n").toByteArray())
            output.fd.sync()
        }
        try {
            for (blob in prepared.snapshot.blobs) {
                val source = prepared.stage.resolve(blob.hash)
                require(source.length() == blob.size && source.sha256() == blob.hash) { "暂存附件校验失败" }
                publish(source, blob.hash)
            }
            store.replace(prepared.snapshot)
            journal.delete()
        } catch (e: Exception) {
            withContext(NonCancellable) { runCatching { rollBackOrphans(journal) } }
            throw e
        }
    }

    suspend fun cleanUnused() {
        val live = store.snapshot().blobs.mapTo(hashSetOf()) { it.hash }
        pictures.listFiles()?.filter { hashPattern.matches(it.name) && it.name !in live }?.forEach { it.delete() }
    }

    private suspend fun rollBackOrphans(journal: File) {
        if (!journal.isFile) return
        val retained = store.snapshot().blobs.mapTo(hashSetOf()) { it.hash }
        for (hash in journal.readLines()) {
            if (hashPattern.matches(hash) && hash !in retained) {
                val orphan = image(hash)
                check(orphan.delete() || !orphan.exists())
            }
        }
        journal.delete()
    }

    suspend fun clearStaging() = stagingLock.withLock {
        if (!initialized) {
            sessions.listFiles()?.filterNot { it == work }?.forEach { previous ->
                runCatching {
                    rollBackOrphans(previous.resolve("publishing"))
                    previous.deleteRecursively()
                }
            }
            initialized = true
        }
    }

    companion object {
        fun requireLocal(uri: Uri) {
            require(uri.scheme == "content" && uri.authority in setOf(
                "com.android.externalstorage.documents", "com.android.providers.downloads.documents",
                "com.android.providers.media.documents", "media"
            )) { "请使用系统文件选择器中的本机存储或下载目录" }
        }
    }
}

private fun File.copyLimited(input: InputStream, limit: Long) {
    outputStream().buffered().use { output ->
        val buffer = ByteArray(65536)
        var size = 0L
        while (true) {
            val bytes = input.read(buffer)
            if (bytes < 0) break
            size += bytes
            require(size <= limit) { "文件超出 ${limit / 1048576} MiB 上限" }
            output.write(buffer, 0, bytes)
        }
        require(size > 0L) { "所选文件为空" }
    }
}

private fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { source ->
        val buffer = ByteArray(65536)
        while (true) {
            val size = source.read(buffer)
            if (size < 0) break
            digest.update(buffer, 0, size)
        }
    }
    return digest.digest().hex()
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

private fun File.imageMime(): String {
    var mime = ""
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(this)) { decoder, info, _ ->
        mime = info.mimeType
        require(mime in setOf("image/png", "image/jpeg", "image/webp")) { "仅支持 PNG、JPEG 和 WebP 图片" }
        val width = info.size.width
        val height = info.size.height
        require(width in 1..16384 && height in 1..16384 && width.toLong() * height <= 64_000_000L) {
            "图片分辨率过大"
        }
        decoder.setTargetSampleSize(maxOf(1, maxOf(width, height) / 256))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }.recycle()
    return mime
}
