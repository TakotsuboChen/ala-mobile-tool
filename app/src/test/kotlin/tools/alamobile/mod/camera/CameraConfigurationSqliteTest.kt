// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import kotlinx.serialization.encodeToString
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Runs the production repository over two real files using the SDK SQLite host executable. */
internal class CameraConfigurationSqliteTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun reopenBothFilesAcrossRollbackCommitLostReplyAndAckFailure() {
        val executable = System.getenv("ALA_CONFIG_SQLITE")
        assumeNotNull(executable)
        val authorityFile = File(files.root, "authority.sqlite")
        val clientFile = File(files.root, "client.sqlite")
        val module = HostCameraSqlite(checkNotNull(executable), authorityFile)
        val game = HostCameraSqlite(executable, clientFile)
        val authority = CameraAuthority(module)
        val client = CameraClient(game)
        val origin = client.read().origin
        val base = client.updateMirror(authority.read("game", origin))
        val pose = defaults(COCKPIT).also { it[CameraField.FOV.ordinal] = 89f }
        val action = ConfigAction(listOf(ConfigChange.Profile(COCKPIT, ALL_FIELDS, pose.toList())), profileScope(COCKPIT))
        val payload = configurationJson.encodeToString(base.command(checkNotNull(base.mirror), action))
        game.failBeforeCommit = true
        assertThrows(CameraStorageException::class.java) { client.enqueue(payload) }
        assertTrue(CameraClient(HostCameraSqlite(executable, clientFile)).read().outbox.isEmpty())
        checkNotNull(client.enqueue(payload))

        module.failBeforeCommit = true
        assertThrows(CameraStorageException::class.java) { authority.submit("game", payload) }
        val restartedAuthority = CameraAuthority(HostCameraSqlite(executable, authorityFile))
        assertEquals(base.mirror, restartedAuthority.read("game", origin))

        val committed = checkNotNull(restartedAuthority.submit("game", payload))
        val reopenedAuthority = CameraAuthority(HostCameraSqlite(executable, authorityFile))
        val retried = checkNotNull(reopenedAuthority.submit("game", payload))
        assertEquals(committed.receipt, retried.receipt)
        assertEquals(committed.snapshot, retried.snapshot)
        assertEquals(1L, retried.snapshot.state.revision)

        game.failBeforeCommit = true
        assertThrows(CameraStorageException::class.java) { client.acknowledge(payload, retried) }
        val restartedClient = CameraClient(HostCameraSqlite(executable, clientFile))
        assertEquals(listOf(payload), restartedClient.read().outbox)
        checkNotNull(restartedClient.acknowledge(payload, retried))
        val finalClient = CameraClient(HostCameraSqlite(executable, clientFile)).read()
        assertTrue(finalClient.outbox.isEmpty())
        assertEquals(committed.snapshot, finalClient.mirror)
        assertEquals("ok", module.query("PRAGMA integrity_check;"))
        assertEquals("ok", game.query("PRAGMA integrity_check;"))
    }

    private class HostCameraSqlite(private val executable: String, private val file: File) : CameraData {
        var failBeforeCommit = false

        init {
            query("CREATE TABLE IF NOT EXISTS camera_state (id INTEGER PRIMARY KEY, document TEXT NOT NULL);" +
                " INSERT OR IGNORE INTO camera_state VALUES (1, '{}');")
        }

        fun query(sql: String): String = connection { execute(sql).joinToString("\n") }

        override fun <T> read(block: (Map<String, Any>) -> T): T = connection { block(load()) }

        override fun <T> write(block: (MutableMap<String, Any>) -> T): T = connection {
            execute("PRAGMA synchronous=FULL; BEGIN IMMEDIATE;")
            val state = load()
            val next = state.toMutableMap()
            val result = block(next)
            if (state != next) {
                val hex = JSONObject(next).toString().toByteArray(Charsets.UTF_8)
                    .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
                execute("UPDATE camera_state SET document = CAST(X'$hex' AS TEXT) WHERE id = 1;")
            }
            if (failBeforeCommit) {
                failBeforeCommit = false
                // Closing stdin exits the SQLite process with the write transaction uncommitted.
                throw CameraStorageException("injected process exit before SQLite COMMIT")
            }
            execute("COMMIT;")
            result
        }

        private fun <T> connection(block: Shell.() -> T): T {
            try {
                return Shell(executable, file).use { it.block() }
            } catch (failure: IOException) {
                throw CameraStorageException("SQLite host unavailable", failure)
            }
        }

        private class Shell(executable: String, file: File) : AutoCloseable {
            private val process = ProcessBuilder(executable, "-batch", "-noheader", file.absolutePath)
                .redirectErrorStream(true).start()
            private val input = process.outputStream.bufferedWriter()
            private val output = process.inputStream.bufferedReader()

            fun execute(sql: String): List<String> {
                input.appendLine(sql).appendLine(".print ---END---")
                input.flush()
                val records = mutableListOf<String>()
                while (true) {
                    val line = output.readLine() ?: throw IOException("SQLite exited")
                    if (line == "---END---") break
                    records += line
                }
                if (records.any { it.contains("error", ignoreCase = true) }) throw IOException(records.joinToString("\n"))
                return records
            }

            fun load(): Map<String, Any> {
                val hex = execute("SELECT hex(document) FROM camera_state WHERE id = 1;").single()
                val bytes = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                val json = JSONObject(bytes.toString(Charsets.UTF_8))
                return json.keys().asSequence().associateWith(json::get)
            }

            override fun close() {
                input.close()
                output.close()
                if (!process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
            }
        }
    }
}
