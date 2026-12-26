// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import kotlinx.serialization.encodeToString
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest
import java.util.UUID

internal class CameraDependencyMigrationTest {
    @Test fun oldWireIsQuarantinedAndOnlyExactReceiptCanClearItAcrossRestart() {
        for (oldResult in listOf(ConfigResult.APPLIED, ConfigResult.CONFLICT, null)) {
            val module = ConfigMemoryData()
            val game = ConfigMemoryData()
            val epoch = UUID.randomUUID().toString()
            val origin = UUID.randomUUID().toString()
            val config = ConfigSnapshot(CameraConfiguration(epoch, revision = 4L))
            val field = CameraField.X
            val mask = 1 shl field.ordinal
            val action = ConfigAction(listOf(ConfigChange.Profile(T_CAM, mask, defaults(T_CAM).toList())), profileScope(T_CAM))
            fun oldWire(sequence: Long): String {
                val id = UUID.nameUUIDFromBytes("$epoch/$origin/$sequence".toByteArray()).toString()
                return JSONObject(configurationJson.encodeToString(ConfigCommand(epoch, origin, sequence, id, action,
                    basis = mapOf("source/1" to "")))).apply {
                    remove("dependencyVersion")
                    remove("dependencies")
                }.toString()
            }
            val older = oldWire(6)
            val last = oldWire(7)
            val old = CameraReplica(origin, config.copy(settled = 5L), listOf(older, last), nextSequence = 8L)
            game.write { it["configuration-v4.client"] = configurationJson.encodeToString(old) }
            val authority = CameraAuthority(module)
            module.write { state ->
                state["configuration-v4.authority"] = configurationJson.encodeToString(config.state)
                if (oldResult != null) {
                    val id = JSONObject(last).getString("id")
                    val hash = MessageDigest.getInstance("SHA-256").digest(last.toByteArray())
                        .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
                    state["receipt:configuration-v4.stream/$origin"] = JSONObject().put("peer", "game")
                        .put("sequence", 7).put("digest", hash)
                        .put("receipt", JSONObject(configurationJson.encodeToString(ConfigReceipt(id, oldResult, 4L))))
                        .put("history", JSONObject(configurationJson.encodeToString(ConfigHistory()))).toString()
                }
            }
            val migrated = CameraClient(game).read()
            assertTrue(migrated.outbox.isEmpty())
            assertEquals(listOf(older, last), migrated.legacyPending)
            assertEquals(migrated, CameraClient(game).read())
            assertNull(authority.submit("game", last))
            val client = CameraClient(game)
            val reconciled = client.updateMirror(authority.read("game", origin))
            assertEquals(ConfigResult.UPGRADE_UNKNOWN, reconciled.conflicts.first().code)
            assertEquals(older, reconciled.conflicts.first().payload)
            val expectedTail = if (oldResult == ConfigResult.APPLIED) emptyList()
                else listOf(ConfigConflict(last, oldResult ?: ConfigResult.UPGRADE_UNKNOWN))
            assertEquals(expectedTail, reconciled.conflicts.drop(1))
            assertTrue(reconciled.legacyPending.isEmpty())
            assertEquals(1L, reconciled.nextSequence)
            assertEquals(reconciled, client.updateMirror(authority.read("game", origin)))
            val packet = configurationJson.encodeToString(reconciled.command(checkNotNull(reconciled.projection()), action))
            checkNotNull(client.enqueue(packet, resolving = older))
            val accepted = checkNotNull(authority.submit("game", packet))
            assertEquals(ConfigResult.APPLIED, accepted.receipt.code)
            assertEquals(5L, accepted.receipt.revision)
            assertNotEquals(JSONObject(older).getString("id"), accepted.receipt.id)
            assertEquals(accepted.receipt, authority.submit("game", packet)?.receipt)
        }
    }

    @Test fun newlyApprovedIdentityGetsFreshOriginWithoutAdoptingOldHistory() {
        val s = CameraConfigurationTest.TestSystem()
        val previous = s.replica()
        val mode = T_CAM
        val action = ConfigAction(listOf(ConfigChange.Profile(mode, ALL_FIELDS, defaults(mode).toList())), profileScope(mode))
        val first = s.enqueue(action)
        s.ack(first, s.deliver(first))
        val unsent = s.enqueue(action)
        val blocked = s.authority.read("new installation", previous.origin)
        assertEquals(previous.origin, blocked.blockedOrigin)
        assertTrue(blocked.history.undo.isEmpty())
        val rotated = s.client.updateMirror(blocked)
        assertNotEquals(previous.origin, rotated.origin)
        assertEquals(listOf(ConfigConflict(unsent, ConfigResult.ORIGIN_CHANGED)), rotated.conflicts)
        assertTrue(rotated.outbox.isEmpty())
        assertEquals(rotated, s.client.updateMirror(blocked))
        s.restart()
        val observed = s.client.updateMirror(s.authority.read("new installation", rotated.origin))
        val retry = configurationJson.encodeToString(observed.command(checkNotNull(observed.projection()), action))
        checkNotNull(s.client.enqueue(retry, resolving = unsent))
        val applied = checkNotNull(s.authority.submit("new installation", retry))
        assertEquals(ConfigResult.APPLIED, applied.receipt.code)
        assertEquals(1L, applied.snapshot.settled)
        assertEquals(2L, applied.receipt.revision)
    }
}
