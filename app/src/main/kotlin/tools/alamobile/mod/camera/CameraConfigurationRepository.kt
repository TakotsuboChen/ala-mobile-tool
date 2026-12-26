// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import kotlinx.serialization.encodeToString

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.UUID

internal const val CONFIG_PROTOCOL_VERSION = 5
internal const val MAX_CONFIG_COMMAND_CHARS = 64 * 1024
internal const val MAX_CONFIG_RESPONSE_CHARS = 240 * 1024
internal const val MAX_CONFIG_PENDING = 128
internal const val MAX_CONFIG_QUEUE_CHARS = 192 * 1024

private const val AUTHORITY = "configuration-v4.authority"
private const val CLIENT = "configuration-v4.client"
private const val STREAM = "configuration-v4.stream/"
private const val STREAM_COUNT = "configuration-v4.stream-count"
private const val MAX_STREAMS = 128

internal val configurationJson = Json { encodeDefaults = true }

internal fun configCommandId(epoch: String, origin: String, sequence: Long): String =
    UUID.nameUUIDFromBytes("v5/$epoch/$origin/$sequence".toByteArray(Charsets.UTF_8)).toString()

@Serializable
internal data class ConfigReceipt(val id: String, val code: ConfigResult, val revision: Long, val dependency: Int? = null)

@Serializable
internal data class LegacyConfigDecision(val sequence: Long, val digest: String, val receipt: ConfigReceipt)

@Serializable
internal data class ConfigReply(val receipt: ConfigReceipt, val snapshot: ConfigSnapshot, val committed: Boolean = false)

@Serializable
private data class ConfigStream(
    val peer: String,
    val sequence: Long,
    val digest: String,
    val receipt: ConfigReceipt,
    val history: ConfigHistory,
    val protocol: Int = 4,
    val legacy: LegacyConfigDecision? = null,
) {
    fun legacyDecision() = if (protocol == 4) LegacyConfigDecision(sequence, digest, receipt) else legacy
    fun snapshot(config: CameraConfiguration) = ConfigSnapshot(config, history,
        if (protocol == CONFIG_PROTOCOL_VERSION) sequence else 0, legacyDecision())
}

@Serializable
internal data class ConfigConflict(val payload: String, val code: ConfigResult, val dependency: Int? = null)

@Serializable
internal data class CameraReplica(
    val origin: String = UUID.randomUUID().toString(),
    val mirror: ConfigSnapshot? = null,
    val outbox: List<String> = emptyList(),
    val conflicts: List<ConfigConflict> = emptyList(),
    val nextSequence: Long = 1,
    val previousEpochs: Set<String> = emptySet(),
    val protocol: Int = 4,
    val legacyPending: List<String> = emptyList(),
) {
    fun command(snapshot: ConfigSnapshot, action: ConfigAction, sequence: Long = nextSequence): ConfigCommand =
        prepare(snapshot, action, sequence).first

    fun prepare(snapshot: ConfigSnapshot, action: ConfigAction, sequence: Long): Pair<ConfigCommand, ConfigReduction> {
        val epoch = snapshot.state.epoch
        val id = configCommandId(epoch, origin, sequence)
        val plan = CameraConfigurationReducer.plan(snapshot, action, id)
        return ConfigCommand(epoch, origin, sequence, id, action, dependencyVersion = DEPENDENCY_VERSION,
            dependencies = plan.dependencies) to plan.reduction
    }

    fun queueChars(resolving: String?) = outbox.sumOf(String::length) + legacyPending.sumOf(String::length) +
        conflicts.filterNot { it.payload == resolving }.sumOf { it.payload.length }

    fun projection(): ConfigSnapshot? {
        var view = mirror ?: return null
        for (payload in outbox) {
            val command = configurationJson.decodeFromString<ConfigCommand>(payload)
            if (command.sequence > view.settled) view = CameraConfigurationReducer.apply(view, command).snapshot
        }
        return view
    }
}

/** Each operation here commits through the same CameraData transaction used by CameraDatabase. */
internal class CameraAuthority(private val data: CameraData) {
    fun read(peer: String, origin: String): ConfigSnapshot = data.writeReceipt(STREAM + origin) { state ->
        val config = authority(state)
        val stream = state.stream(origin)
        when {
            stream == null -> ConfigSnapshot(config)
            stream.peer == peer -> stream.snapshot(config)
            else -> ConfigSnapshot(config, blockedOrigin = origin)
        }
    }

    fun submit(peer: String, payload: String): ConfigReply? {
        if (payload.length !in 1..MAX_CONFIG_COMMAND_CHARS) return null
        val command = try {
            configurationJson.decodeFromString<ConfigCommand>(payload)
        } catch (_: SerializationException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (!validVersion(command.epoch) || !validVersion(command.origin) || command.sequence !in 1 until Long.MAX_VALUE ||
            command.id != configCommandId(command.epoch, command.origin, command.sequence)) return null
        return data.writeReceipt(STREAM + command.origin) { state ->
            val config = authority(state)
            val stream = state.stream(command.origin)
            var snapshot = stream?.snapshot(config) ?: ConfigSnapshot(config)
            fun reply(code: ConfigResult) = ConfigReply(ConfigReceipt(command.id, code, config.revision), snapshot)
            if (stream != null && stream.peer != peer) {
                snapshot = ConfigSnapshot(config, blockedOrigin = command.origin)
                return@writeReceipt reply(ConfigResult.INVALID)
            }
            if (command.epoch != config.epoch) return@writeReceipt reply(ConfigResult.WRONG_EPOCH)
            if (command.sequence < snapshot.settled) return@writeReceipt reply(ConfigResult.RETIRED)
            val digest = digest(payload)
            if (command.sequence == snapshot.settled) {
                return@writeReceipt if (stream?.digest == digest) ConfigReply(stream.receipt, snapshot) else reply(ConfigResult.INVALID)
            }
            if (command.sequence != snapshot.settled + 1) return@writeReceipt reply(ConfigResult.OUT_OF_ORDER)
            val streamCount = (state[STREAM_COUNT] as? Int) ?: 0
            if (stream == null && streamCount >= MAX_STREAMS) {
                return@writeReceipt reply(ConfigResult.FULL)
            }
            val gameMayWrite = command.action.scope != ENABLED_SCOPE && command.action.scope != IMPORT_SCOPE
            val decision = if ((peer == "module" || gameMayWrite) && CameraConfigurationReducer.validWire(command))
                CameraConfigurationReducer.apply(snapshot, command)
            else ConfigReduction(ConfigResult.INVALID, snapshot)
            snapshot = decision.snapshot.copy(settled = command.sequence)
            val receipt = ConfigReceipt(command.id, decision.code, snapshot.state.revision, decision.dependency)
            state[AUTHORITY] = configurationJson.encodeToString(snapshot.state)
            if (stream == null) state[STREAM_COUNT] = streamCount + 1
            state[CAMERA_RECEIPT_PREFIX + STREAM + command.origin] = configurationJson.encodeToString(
                ConfigStream(peer, command.sequence, digest, receipt, snapshot.history, CONFIG_PROTOCOL_VERSION, stream?.legacyDecision()),
            )
            ConfigReply(receipt, snapshot, committed = decision.code == ConfigResult.APPLIED)
        }
    }

    private fun authority(state: MutableMap<String, Any>): CameraConfiguration {
        val current = state.decode<CameraConfiguration>(AUTHORITY)
        if (current != null) {
            if (current.enabled || ENABLED_SCOPE in current.stamps || state["enabled"] != false) return current
            return current.copy(stamps = current.stamps + (ENABLED_SCOPE to legacyViewEnabledStamp(current.epoch))).also {
                state[AUTHORITY] = configurationJson.encodeToString(it)
            }
        }
        return CameraStore(data).legacyConfiguration(state, UUID.randomUUID().toString()).also {
            state[AUTHORITY] = configurationJson.encodeToString(it)
        }
    }

    private fun Map<String, Any>.stream(origin: String): ConfigStream? = decode(CAMERA_RECEIPT_PREFIX + STREAM + origin)
}

internal class CameraClient(private val data: CameraData) {
    fun read(): CameraReplica = data.write { state ->
        val previous = state.decode<CameraReplica>(CLIENT)
        when {
            previous == null -> CameraReplica(protocol = CONFIG_PROTOCOL_VERSION).also { state.save(it) }
            previous.protocol == CONFIG_PROTOCOL_VERSION -> previous
            else -> previous.copy(protocol = CONFIG_PROTOCOL_VERSION, outbox = emptyList(), nextSequence = 1,
                mirror = previous.mirror?.copy(settled = 0), legacyPending = previous.outbox).also { state.save(it) }
        }
    }

    fun updateMirror(snapshot: ConfigSnapshot): CameraReplica = data.write { state ->
        val before = checkNotNull(state.decode<CameraReplica>(CLIENT))
        val next = merge(before, snapshot)
        val reconciled = reconcileLegacy(next, snapshot)
        if (reconciled != before) state.save(reconciled)
        reconciled
    }

    /** Freeze the exact wire payload before transport. The sequence belongs to the private database. */
    fun enqueue(payload: String, resolving: String? = null): CameraReplica? = data.write { state ->
        val before = checkNotNull(state.decode<CameraReplica>(CLIENT))
        val command = configurationJson.decodeFromString<ConfigCommand>(payload)
        if (before.outbox.any { it == payload }) return@write before
        val retained = before.conflicts.filterNot { it.payload == resolving }
        val epoch = before.mirror?.state?.epoch
        if (before.outbox.size + before.legacyPending.size + retained.size >= MAX_CONFIG_PENDING ||
            before.queueChars(resolving) + payload.length > MAX_CONFIG_QUEUE_CHARS) return@write null
        val next = if (before.origin != command.origin || epoch != command.epoch) {
            val reason = if (before.origin != command.origin) ConfigResult.ORIGIN_CHANGED else ConfigResult.WRONG_EPOCH
            before.copy(conflicts = retained + ConfigConflict(payload, reason))
        } else {
            if (before.nextSequence != command.sequence) return@write null
            before.copy(outbox = before.outbox + payload, conflicts = retained, nextSequence = command.sequence + 1)
        }
        state.save(next)
        next
    }

    fun acknowledge(payload: String, reply: ConfigReply): CameraReplica? = data.write { state ->
        val before = checkNotNull(state.decode<CameraReplica>(CLIENT))
        if (before.outbox.firstOrNull() != payload) return@write null
        val command = configurationJson.decodeFromString<ConfigCommand>(payload)
        if (command.id != reply.receipt.id) return@write null
        if (reply.receipt.code == ConfigResult.WRONG_EPOCH || reply.snapshot.blockedOrigin == command.origin) {
            val next = merge(before, reply.snapshot)
            if (next != before) state.save(next)
            return@write next
        }
        if (reply.snapshot.state.epoch != command.epoch ||
            reply.snapshot.settled < command.sequence ||
            reply.snapshot.state.revision < reply.receipt.revision) return@write null
        val next = merge(before, reply.snapshot)
        val conflicts = if (reply.receipt.code == ConfigResult.APPLIED) next.conflicts
        else next.conflicts + ConfigConflict(payload, reply.receipt.code, reply.receipt.dependency)
        next.copy(outbox = next.outbox.drop(1), conflicts = conflicts).also { state.save(it) }
    }

    fun discardConflict(payload: String): CameraReplica = data.write { state ->
        val replica = checkNotNull(state.decode<CameraReplica>(CLIENT))
        replica.copy(conflicts = replica.conflicts.filterNot { it.payload == payload }).also { state.save(it) }
    }

    fun legacyPreview(): CameraConfiguration = data.read { CameraStore(data).legacyConfiguration(it, "") }

    private fun reconcileLegacy(replica: CameraReplica, snapshot: ConfigSnapshot): CameraReplica {
        if (replica.legacyPending.isEmpty() || replica.mirror?.state?.epoch != snapshot.state.epoch) return replica
        val exact = snapshot.legacyDecision
        val conflicts = replica.legacyPending.mapNotNull { payload ->
            val old = stateCommand(payload)
            val receipt = exact?.receipt?.takeIf {
                old != null && old.epoch == snapshot.state.epoch && old.origin == replica.origin &&
                    old.sequence == exact.sequence && old.id == it.id && digest(payload) == exact.digest
            }
            if (receipt?.code == ConfigResult.APPLIED) null
            else ConfigConflict(payload, receipt?.code ?: ConfigResult.UPGRADE_UNKNOWN)
        }
        return replica.copy(legacyPending = emptyList(), conflicts = replica.conflicts + conflicts)
    }

    private fun stateCommand(payload: String) =
        runCatching { configurationJson.decodeFromString<ConfigCommand>(payload) }.getOrNull()

    private fun merge(replica: CameraReplica, snapshot: ConfigSnapshot): CameraReplica {
        if (snapshot.state.epoch in replica.previousEpochs) return replica
        if (snapshot.blockedOrigin != null) {
            if (snapshot.blockedOrigin != replica.origin) return replica
            return replica.copy(
                origin = UUID.randomUUID().toString(), mirror = snapshot.copy(blockedOrigin = null),
                nextSequence = 1, outbox = emptyList(), legacyPending = emptyList(),
                conflicts = replica.conflicts + (replica.legacyPending + replica.outbox).map {
                    ConfigConflict(it, ConfigResult.ORIGIN_CHANGED)
                },
            )
        }
        val mirror = replica.mirror ?: return replica.copy(mirror = snapshot)
        if (snapshot.state.epoch == mirror.state.epoch) {
            if (snapshot.state.revision < mirror.state.revision || snapshot.settled < mirror.settled) return replica
            return replica.copy(mirror = snapshot)
        }
        if (replica.previousEpochs.size >= MAX_STREAMS) return replica
        return replica.copy(
            mirror = snapshot,
            outbox = emptyList(),
            conflicts = replica.conflicts + replica.outbox.map { ConfigConflict(it, ConfigResult.WRONG_EPOCH) },
            nextSequence = 1,
            previousEpochs = replica.previousEpochs + mirror.state.epoch,
        )
    }

    private fun MutableMap<String, Any>.save(replica: CameraReplica) {
        this[CLIENT] = configurationJson.encodeToString(replica)
    }
}

private inline fun <reified T> Map<String, Any>.decode(key: String): T? {
    val current = this[key] ?: return null
    try {
        return configurationJson.decodeFromString<T>(current as String)
    } catch (failure: IllegalArgumentException) {
        throw CameraStorageException("Invalid camera configuration record", failure)
    } catch (failure: ClassCastException) {
        throw CameraStorageException("Invalid camera configuration record", failure)
    }
}

private fun digest(payload: String): String = MessageDigest.getInstance("SHA-256")
    .digest(payload.toByteArray(Charsets.UTF_8)).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
