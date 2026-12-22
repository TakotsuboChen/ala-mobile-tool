// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import android.content.Context
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build
import android.util.Xml
import org.json.JSONException
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException

internal class CameraStorageException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** The result of a write becomes observable only after its transaction commits. */
internal interface CameraData {
    fun <T> read(block: (Map<String, Any>) -> T): T
    fun <T> write(block: (MutableMap<String, Any>) -> T): T
    fun <T> writeReceipt(id: String, block: (MutableMap<String, Any>) -> T): T = write(block)
}

internal const val CAMERA_RECEIPT_PREFIX = "receipt:"

internal class CameraDatabase private constructor(private val app: Context) : CameraData {
    companion object {
        private const val NAME = "ala_view_settings.db"
        private val databases = mutableMapOf<String, CameraDatabase>()

        @Synchronized
        fun forContext(context: Context): CameraDatabase {
            val app = context.applicationContext
            return databases.getOrPut(app.getDatabasePath(NAME).absolutePath) { CameraDatabase(app) }
        }
    }

    private val helper = object : SQLiteOpenHelper(app, NAME, null, 3, {
        // Preserve evidence and fail closed on corruption. The default handler deletes the database.
        throw SQLiteDatabaseCorruptException("Camera settings database is corrupt")
    }) {
        init {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                setOpenParams(SQLiteDatabase.OpenParams.Builder()
                    .setJournalMode("DELETE").setSynchronousMode("FULL").build())
            }
        }

        override fun onConfigure(db: SQLiteDatabase) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) db.execSQL("PRAGMA synchronous=FULL")
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE camera_state (id INTEGER PRIMARY KEY, document TEXT NOT NULL)")
            db.execSQL("CREATE TABLE preset_receipt (id TEXT PRIMARY KEY, digest TEXT NOT NULL)")
            val migrated = readLegacy()
            // One legacy request, if present on disk, may still be awaiting a reply.
            val receipt = migrated.remove("tuning-v3.saved-receipt") as? String
            val legacy = receipt?.let(PresetMutation::fromStoredRequest)
            if (legacy != null) {
                insertReceipt(db, legacy.id, committedPresetReceipt(legacy.receiptDigest(), PresetReply.APPLIED))
            }
            db.execSQL("INSERT INTO camera_state(id, document) VALUES (1, ?)", arrayOf(JSONObject(migrated).toString()))
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion !in 1..2 || newVersion != 3) throw CameraStorageException("Unsupported camera settings database version")
        }
    }

    override fun <T> read(block: (Map<String, Any>) -> T): T = storage {
        block(load(helper.writableDatabase))
    }

    override fun <T> write(block: (MutableMap<String, Any>) -> T): T = transaction(null, block)

    override fun <T> writeReceipt(id: String, block: (MutableMap<String, Any>) -> T): T = transaction(id, block)

    private fun <T> transaction(id: String?, block: (MutableMap<String, Any>) -> T): T = storage {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val before = load(db)
            val next = before.toMutableMap()
            val receiptKey = id?.let { CAMERA_RECEIPT_PREFIX + it }
            val previousReceipt = id?.let { loadReceipt(db, it) }
            if (receiptKey != null && previousReceipt != null) next[receiptKey] = previousReceipt
            val result = block(next)
            val digest = receiptKey?.let { next.remove(it) as? String }
            if (id != null && digest != null && digest != previousReceipt) insertReceipt(db, id, digest)
            if (next != before) {
                db.execSQL("UPDATE camera_state SET document = ? WHERE id = 1", arrayOf(JSONObject(next).toString()))
            }
            db.setTransactionSuccessful()
            result
        } finally {
            // endTransaction performs the actual commit. If it fails the result never escapes.
            db.endTransaction()
        }
    }

    private fun load(db: SQLiteDatabase): Map<String, Any> =
        db.rawQuery("SELECT document FROM camera_state WHERE id = 1", null).use {
            if (!it.moveToFirst()) throw CameraStorageException("Missing camera settings document")
            val json = JSONObject(it.getString(0))
            json.keys().asSequence().associateWith(json::get)
        }

    private fun loadReceipt(db: SQLiteDatabase, id: String): String? =
        db.rawQuery("SELECT digest FROM preset_receipt WHERE id = ?", arrayOf(id)).use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    private fun insertReceipt(db: SQLiteDatabase, id: String, digest: String) {
        db.execSQL("INSERT OR REPLACE INTO preset_receipt(id, digest) VALUES (?, ?)", arrayOf(id, digest))
    }

    // SharedPreferences can expose data from a failed commit in memory. Migrate the XML
    // that would survive a restart. AOSP gives the backup file precedence when present.
    private fun readLegacy(): MutableMap<String, Any> {
        val base = File(app.applicationInfo.dataDir, "shared_prefs/ala_view_v1.xml")
        val backup = File(base.path + ".bak")
        val source = try {
            Files.newInputStream(backup.toPath())
        } catch (_: NoSuchFileException) {
            try {
                Files.newInputStream(base.toPath())
            } catch (_: NoSuchFileException) {
                return mutableMapOf()
            }
        }
        val values = mutableMapOf<String, Any>()
        source.use {
            val parser = Xml.newPullParser()
            parser.setInput(it, "UTF-8")
            parser.nextTag()
            parser.require(XmlPullParser.START_TAG, null, "map")
            while (parser.nextTag() == XmlPullParser.START_TAG) {
                val key = parser.getAttributeValue(null, "name") ?: throw XmlPullParserException("Missing camera preference name")
                when (parser.name) {
                    "string" -> values[key] = parser.nextText()
                    "boolean", "int" -> {
                        val tag = parser.name
                        val value = parser.getAttributeValue(null, "value")
                        values[key] = when (tag) {
                            "boolean" -> value?.toBooleanStrictOrNull()
                            else -> value?.toIntOrNull()
                        } ?: throw XmlPullParserException("Invalid legacy camera preference")
                        parser.nextTag()
                        parser.require(XmlPullParser.END_TAG, null, tag)
                    }
                    else -> throw XmlPullParserException("Unexpected legacy camera preference type")
                }
            }
            parser.require(XmlPullParser.END_TAG, null, "map")
        }
        return values
    }

    private inline fun <T> storage(block: () -> T): T = try {
        block()
    } catch (failure: SQLException) {
        throw CameraStorageException("Camera settings database is unavailable", failure)
    } catch (failure: IOException) {
        throw CameraStorageException("Could not read legacy camera settings", failure)
    } catch (failure: XmlPullParserException) {
        throw CameraStorageException("Invalid legacy camera settings", failure)
    } catch (failure: JSONException) {
        throw CameraStorageException("Invalid camera settings document", failure)
    }
}
