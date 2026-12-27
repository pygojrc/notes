package dev.islan.notes.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import dev.islan.notes.core.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UpgradeTest {
    @Test fun versionOneOpensWithDocumentAndIdsIntact() = verifyOldSchema(1)
    @Test fun versionTwoOpensWithDocumentAndIdsIntact() = verifyOldSchema(2)

    private fun verifyOldSchema(oldVersion: Int) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val db = "upgrade-${newId()}.db"
        val old = Note(title = "第一版", document = Document(blocks = listOf(Block(text = "迁移前正文"))))
        try {
            val entities = instrumentation.context.assets.open("dev.islan.notes.data.NotesDatabase/$oldVersion.json")
                .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database").getJSONArray("entities") }
            context.openOrCreateDatabase(db, 0, null).use { database ->
                for (index in 0 until entities.length()) {
                    val entity = entities.getJSONObject(index)
                    val name = entity.getString("tableName")
                    fun execute(sql: String) = database.execSQL(sql.replace("\${TABLE_NAME}", name))
                    execute(entity.getString("createSql"))
                    val indices = entity.optJSONArray("indices") ?: continue
                    for (i in 0 until indices.length()) {
                        execute(indices.getJSONObject(i).getString("createSql"))
                    }
                }
                database.insertOrThrow("notes", null, ContentValues().apply {
                    put("id", old.id)
                    put("title", old.title)
                    put("body", wire.encodeToString(old.document))
                    put("search", old.document.plainText())
                    put("createdAt", old.createdAt)
                    put("updatedAt", old.updatedAt)
                    for (key in listOf("archived", "pinned", "color", "tasks", "images", "completed")) put(key, 0)
                })
                database.version = oldVersion
            }
            runBlocking { openStore(context, db).use { assertEquals(old, it.get(old.id)) } }
            assertEquals(3, SQLiteDatabase.openDatabase(context.getDatabasePath(db).path, null, SQLiteDatabase.OPEN_READONLY).use { it.version })
        } finally {
            context.deleteDatabase(db)
        }
    }
}
