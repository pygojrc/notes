package dev.islan.notes.core.archive

import dev.islan.notes.core.*
import dev.islan.notes.core.mind.mindMarkdown
import dev.islan.notes.core.Snapshot
import dev.islan.notes.core.wire
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.zip.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromStream

private const val MANIFEST = "manifest.json"
private const val DATA = "snapshot.json"
private const val MANIFEST_LIMIT = 1024L

@Serializable
private data class Manifest(val format: String, val version: Int, val snapshotSha256: String)

object Archive {
    const val MAX_ZIP_BYTES = 520L * 1024 * 1024

    fun write(snapshot: Snapshot, blobs: File, output: OutputStream) {
        val data = snapshot.checkedJson()
        val manifest = Manifest("islan-notes", snapshot.archiveVersion, data.hexDigest())
        writeZip(output) {
            put(MANIFEST, wire.encodeToString(manifest).toByteArray())
            put(DATA, data)
            for (blob in snapshot.blobs) putBlob(blobs, blob, "blobs/${blob.hash}")
        }
    }

    fun read(input: File, staging: File): Snapshot {
        val directory = checkedDirectory(input)
        require(!Files.isSymbolicLink(staging.toPath()) && (staging.isDirectory || staging.mkdirs()) &&
            staging.list()?.isEmpty() == true) { "需要独立的空暂存目录" }
        val created = mutableListOf<File>()
        var verified = false
        try {
            val result = ZipInputStream(input.inputStream().buffered()).use { zip ->
                val manifestData = zip.bytes(directory, MANIFEST)
                val manifest = wire.decodeFromString<Manifest>(manifestData.decodeToString(throwOnInvalidSequence = true))
                require(manifest.format == "islan-notes" && manifest.version in 1..2) { "备份格式或版本不支持" }
                require(wire.encodeToString(manifest).toByteArray().contentEquals(manifestData)) { "清单字段异常" }
                val data = zip.bytes(directory, DATA)
                require(data.hexDigest() == manifest.snapshotSha256) { "备份数据摘要不符" }
                val snapshot = checkedSnapshot(data)
                require(snapshot.archiveVersion == manifest.version) { "备份版本和数据不一致" }
                require(directory.size == snapshot.blobs.size) { "附件条目不完整" }
                for (blob in snapshot.blobs) {
                    zip.entry(directory, "blobs/${blob.hash}") { size ->
                        require(size == blob.size) { "附件大小不符" }
                        val target = staging.resolve(blob.hash)
                        Files.newOutputStream(target.toPath(), StandardOpenOption.CREATE_NEW).use { output ->
                            created.add(target)
                            transferBlob(zip, output, blob)
                        }
                    }
                }
                require(directory.isEmpty() && zip.nextEntry == null) { "存在未声明条目" }
                snapshot
            }
            verified = true
            return result
        } finally {
            if (!verified) created.forEach { it.delete() }
        }
    }

    fun markdown(snapshot: Snapshot, blobs: File, output: OutputStream) {
        snapshot.validate()
        val visible = snapshot.notes.filter { it.deletedAt == null }
        val images = snapshot.blobs.associateBy(Blob::hash)
        val used = linkedSetOf<String>()
        writeZip(output) {
            for (note in visible) {
                val markdown = if (note.document.isMind) mindMarkdown(note) else note.renderMarkdown { hash ->
                    used.add(hash)
                    images.getValue(hash).markdownPath()
                }
                put(note.markdownName(), markdown.toByteArray())
            }
            for (hash in used) {
                val blob = images.getValue(hash)
                putBlob(blobs, blob, blob.markdownPath())
            }
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
private fun checkedSnapshot(data: ByteArray): Snapshot {
    data.validateStructure()
    val snapshot = wire.decodeFromStream<Snapshot>(data.inputStream())
    require(snapshot.checkedJson().contentEquals(data)) { "备份字段不完整、重复或编码错误" }
    return snapshot
}

private fun checkedDirectory(input: File): MutableMap<String, ZipEntry> {
    require(input.length() in 22..Archive.MAX_ZIP_BYTES) { "备份文件为空或超过 520 MiB" }
    val footer = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
    RandomAccessFile(input, "r").use {
        it.seek(it.length() - 22)
        it.readFully(footer.array())
    }
    require(footer.int == 0x06054b50 && footer.int == 0 && footer.getShort(20).toInt() == 0) {
        "ZIP 目录损坏或含附加数据"
    }
    val count = footer.short.toInt()
    val size = footer.getInt(12)
    val offset = footer.getInt(16)
    require(count in 2..(MAX_PICTURES + 2) && footer.short.toInt() == count &&
        size in (46 * count)..(512 * count) && offset > 0 && offset.toLong() + size + 22 == input.length()) {
        "ZIP 目录超限或不完整"
    }
    val directory = mutableMapOf<String, ZipEntry>()
    ZipFile(input).use { zip ->
        require(zip.size() == count) { "ZIP 条目数量异常" }
        var total = 0L
        for (entry in zip.entries()) {
            val name = entry.name
            val limit = when (name) {
                MANIFEST -> MANIFEST_LIMIT
                DATA -> MAX_JSON.toLong()
                else -> {
                    require(name.startsWith("blobs/") && digestPattern.matches(name.substring(6))) { "非法 ZIP 路径" }
                    MAX_PICTURE_BYTES
                }
            }
            require(entry.size in 1..limit && entry.compressedSize in 1..input.length()) { "ZIP 条目大小异常" }
            total += entry.size
            require(total <= Archive.MAX_ZIP_BYTES) { "ZIP 展开大小超限" }
            require(directory.put(name, entry) == null) { "ZIP 条目重复" }
        }
    }
    require(directory.size == count && MANIFEST in directory && DATA in directory) { "缺少清单或笔记数据" }
    checkOffsets(input, offset, size, directory.values)
    return directory
}

private fun checkOffsets(input: File, offset: Int, size: Int, entries: Collection<ZipEntry>) {
    RandomAccessFile(input, "r").use { file ->
        val central = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        file.seek(offset.toLong())
        file.readFully(central.array())
        val local = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN)
        var start = 0L
        var pos = 0
        for (entry in entries) {
            require(pos <= size - 46 && central.getInt(pos) == 0x02014b50 &&
                central.getInt(pos + 42).toLong() == start) { "ZIP 条目偏移不正确" }
            file.seek(start)
            file.readFully(local.array())
            val flags = local.getShort(6).toInt()
            require(local.getInt(0) == 0x04034b50 && central.getShort(pos + 8).toInt() == flags &&
                local.getShort(8).toInt() == entry.method && central.getShort(pos + 28).toInt() == entry.name.length &&
                local.getShort(26).toInt() == entry.name.length) { "ZIP 头信息不一致" }
            val localExtra = local.getShort(28).toInt()
            val directoryExtra = central.getShort(pos + 30).toInt()
            require(localExtra in 0..256 && directoryExtra in 0..256 && central.getShort(pos + 32).toInt() == 0) {
                "ZIP 附加字段不支持"
            }
            val descriptor = if (flags and 8 != 0) 16 else 0
            start += 30 + entry.name.length + localExtra + entry.compressedSize + descriptor
            pos += 46 + entry.name.length + directoryExtra
        }
        require(start == offset.toLong() && pos == size) { "ZIP 条目边界不一致" }
    }
}

private inline fun <T> ZipInputStream.entry(
    directory: MutableMap<String, ZipEntry>, name: String, readEntry: (Long) -> T
): T {
    val central = requireNotNull(directory.remove(name)) { "缺少备份条目" }
    val local = requireNotNull(nextEntry) { "ZIP 数据不完整" }
    require(local.name == name && local.method == central.method) { "ZIP 条目顺序或路径异常" }
    val result = readEntry(central.size)
    require(local.size == central.size && local.crc == central.crc && local.compressedSize == central.compressedSize) {
        "ZIP 目录与内容不一致"
    }
    return result
}

private fun ZipInputStream.bytes(directory: MutableMap<String, ZipEntry>, name: String): ByteArray =
    entry(directory, name) { size ->
        val bytes = ByteArray(size.toInt())
        DataInputStream(this).readFully(bytes)
        require(read() == -1) { "ZIP 条目超长" }
        bytes
    }

private fun writeZip(output: OutputStream, block: ZipOutputStream.() -> Unit) {
    val sink = object : FilterOutputStream(output) {
        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
        override fun close() = flush()
    }
    ZipOutputStream(sink.buffered()).use(block)
}

private fun ZipOutputStream.put(name: String, data: ByteArray) {
    putNextEntry(ZipEntry(name))
    write(data)
    closeEntry()
}

private fun ZipOutputStream.putBlob(dir: File, blob: Blob, name: String) {
    val source = dir.resolve(blob.hash)
    require(source.isFile && !Files.isSymbolicLink(source.toPath()) && source.length() == blob.size) { "附件丢失或已损坏" }
    val checksum = CRC32()
    source.inputStream().use { input ->
        val buffer = ByteArray(32768)
        var remaining = blob.size
        while (remaining > 0L) {
            val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
            require(count > 0) { "附件读取不完整" }
            checksum.update(buffer, 0, count)
            remaining -= count
        }
    }
    putNextEntry(ZipEntry(name).apply {
        method = ZipEntry.STORED
        size = blob.size
        compressedSize = blob.size
        crc = checksum.value
    })
    source.inputStream().use { transferBlob(it, this, blob) }
    closeEntry()
}

private fun transferBlob(input: InputStream, output: OutputStream, blob: Blob) {
    val digest = MessageDigest.getInstance("SHA-256")
    val header = ByteArray(12)
    val buffer = ByteArray(32768)
    var total = 0L
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        require(total + n <= blob.size) { "附件超过声明大小" }
        if (total < header.size) {
            val start = total.toInt()
            buffer.copyInto(header, start, 0, minOf(n, header.size - start))
        }
        digest.update(buffer, 0, n)
        output.write(buffer, 0, n)
        total += n
    }
    require(total == blob.size && digest.digest().toHex() == blob.hash) { "附件摘要或长度不符" }
    val valid = when (blob.mime) {
        "image/png" -> header.copyOf(8).contentEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))
        "image/jpeg" -> header[0] == (-1).toByte() && header[1] == (-40).toByte() && header[2] == (-1).toByte()
        "image/webp" -> header.copyOf(4).contentEquals("RIFF".toByteArray()) &&
            header.copyOfRange(8, 12).contentEquals("WEBP".toByteArray())
        INK_MIME -> header.copyOf(8).contentEquals("ISLNINK1".toByteArray()) && total <= 4L * 1024 * 1024
        VOICE_MIME -> header.copyOf(4).contentEquals("RIFF".toByteArray()) && header.copyOfRange(8, 12).contentEquals("WAVE".toByteArray())
        else -> false
    }
    require(valid) { "附件格式与索引不符" }
}
