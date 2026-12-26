// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.util.UUID

internal data class CameraPresetView(
    val records: Map<String, SavedCamera> = emptyMap(),
    val versions: Map<String, String> = emptyMap(),
    val conflicts: Map<String, String> = emptyMap(),
    val full: Boolean = false,
)

internal data class RemotePreset(val version: String, val value: SavedCamera)
internal enum class PresetReply { APPLIED, REPLAYED, CONFLICT, FULL }
internal data class PresetReceipt(val code: PresetReply, val version: String? = null)

internal data class PresetMutation(
    val name: String, val id: String, val expected: String?, val value: SavedCamera?,
) {
    fun bundle() = Bundle().apply {
        putString("name", name)
        putString("id", id)
        putString("expected", expected)
        value?.let {
            putInt("mask", it.mask)
            putFloatArray("values", it.values)
        }
    }

    companion object {
        fun fromStoredRequest(raw: String): PresetMutation? = runCatching {
            val json = JSONObject(raw)
            val name = json.getString("name").takeIf(::validPresetName) ?: return null
            val id = json.getString("id").takeIf(::validVersion) ?: return null
            val expected = if (json.isNull("expected")) null else json.getString("expected").takeIf(::validVersion) ?: return null
            val value = if (json.isNull("value")) null else decodePreset(json.getJSONObject("value").toString()) ?: return null
            PresetMutation(name, id, expected, value)
        }.getOrNull()

        fun fromBundle(bundle: Bundle): PresetMutation? {
            val name = bundle.getString("name")?.takeIf(::validPresetName) ?: return null
            val id = bundle.getString("id")?.takeIf(::validVersion) ?: return null
            val expected = bundle.getString("expected")
            if (expected != null && !validVersion(expected)) return null
            val values = bundle.getFloatArray("values")
            val mask = bundle.getInt("mask")
            val value = if (values == null) {
                if (mask != 0 || expected == null) return null
                null
            } else {
                if (!validMask(mask) || !validValues(values)) return null
                SavedCamera(mask, FloatArray(values.size) { CameraField.entries[it].normalize(values[it]) })
            }
            return PresetMutation(name, id, expected, value)
        }
    }
}

private const val SAVED = "saved."
private const val LEGACY_PENDING = "tuning-v2.saved-pending."
private const val BASELINE = "tuning-v2.saved-baseline"
private const val VERSION = "tuning-v3.saved-version."
private const val REMOTE = "tuning-v3.saved-remote."
private const val DRAFT = "tuning-v3.saved-draft."
private const val FLIGHT = "tuning-v3.saved-flight"

private fun version() = UUID.randomUUID().toString()
internal fun validVersion(value: String) = value.length == 36 && runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)

private fun encodeRequest(request: PresetMutation) = JSONObject()
    .put("id", request.id).put("name", request.name)
    .put("expected", request.expected ?: JSONObject.NULL)
    .put("value", request.value?.let(::encodePreset) ?: JSONObject.NULL).toString()

internal fun PresetMutation.receiptDigest(): String {
    // A fixed field order and binary float representation survive JSON serializer changes.
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { out ->
        out.writeUTF(id)
        out.writeUTF(name)
        out.writeUTF(expected.orEmpty())
        out.writeInt(value?.mask ?: 0)
        value?.values?.forEach(out::writeFloat)
    }
    return MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())
        .joinToString("") { "%02x".format(it) }
}

private fun encodePreset(value: SavedCamera) = JSONObject().put("fields", value.mask)
    .put("values", JSONArray().also { a -> value.values.forEach { a.put(it.toDouble()) } }.toString())

internal fun committedPresetReceipt(digest: String, outcome: PresetReply) = "${outcome.name}:$digest"

internal class CameraPresetSync(private val data: CameraData) {
    // The frozen request survives lost responses and is always retried before another name.
    // Drafts hold the latest UI intent, which can change while that request is in flight.
    private data class Draft(val id: String, val expected: String?, val value: SavedCamera?, val conflicted: Boolean = false)

    fun authoritative() = data.read { authoritative(it) }

    internal fun authoritative(state: Map<String, Any>) = state[BASELINE] == true

    private fun Map<String, Any>.names(prefix: String) = keys.filter { it.startsWith(prefix) }
        .map { it.removePrefix(prefix) }.filter(::validPresetName).sorted()
    private fun Map<String, Any>.record(name: String) = decodePreset(this[SAVED + name] as? String)
    private fun Map<String, Any>.remoteVersion(name: String) = this[REMOTE + name] as? String
    private fun versionKey(name: String) = VERSION + name

    fun serverSnapshot(): Map<String, RemotePreset> = data.write { serverSnapshot(it) }

    internal fun serverSnapshot(state: MutableMap<String, Any>): Map<String, RemotePreset> =
        state.names(SAVED).mapNotNull { name ->
            val value = state.record(name) ?: return@mapNotNull null
            val existing = state[versionKey(name)] as? String
            val id = existing?.takeIf(::validVersion) ?: version().also { state[versionKey(name)] = it }
            name to RemotePreset(id, value)
        }.toMap()

    fun saveServer(name: String, value: SavedCamera, expected: String?): Boolean = onFailure(false) {
        data.write { state ->
            val current = serverSnapshot(state)
            if (!validPresetName(name) || !validMask(value.mask) || !validValues(value.values) ||
                current[name]?.version != expected ||
                (expected == null && current.size >= MAX_PRESETS)) return@write false
            state.putServer(name, value, version())
            true
        }
    }

    fun deleteServer(name: String, expected: String): Boolean = onFailure(false) {
        data.write { state ->
            if (serverSnapshot(state)[name]?.version != expected) return@write false
            state.putServer(name, null, null)
            true
        }
    }

    fun replaceServerPresets(state: MutableMap<String, Any>, values: Map<String, SavedCamera>) {
        for (name in state.names(SAVED) - values.keys) state.putServer(name, null, null)
        for ((name, value) in values) state.putServer(name, value, version())
        state[BASELINE] = true
    }

    fun applyMutation(request: PresetMutation): PresetReceipt = data.writeReceipt(request.id) { state ->
        val receiptKey = CAMERA_RECEIPT_PREFIX + request.id
        val digest = request.receiptDigest()
        val receipt = state[receiptKey]
        if (receipt != null) return@writeReceipt when (receipt) {
            committedPresetReceipt(digest, PresetReply.APPLIED) ->
                PresetReceipt(PresetReply.REPLAYED, request.id.takeIf { request.value != null })
            committedPresetReceipt(digest, PresetReply.FULL) -> PresetReceipt(PresetReply.FULL)
            else -> PresetReceipt(PresetReply.CONFLICT)
        }
        val current = serverSnapshot(state)
        val id = current[request.name]?.version
        val outcome = when {
            id == request.id || id != request.expected || (request.value == null && id == null) -> PresetReply.CONFLICT
            request.value != null && id == null && current.size >= MAX_PRESETS -> PresetReply.FULL
            else -> PresetReply.APPLIED
        }
        // An exact retry must see the same decision even if the name or capacity changes.
        state[receiptKey] = committedPresetReceipt(digest, outcome)
        val next = if (outcome == PresetReply.APPLIED) request.id.takeIf { request.value != null } else null
        if (outcome == PresetReply.APPLIED) state.putServer(request.name, request.value, next)
        PresetReceipt(outcome, next)
    }

    private fun MutableMap<String, Any>.putServer(name: String, value: SavedCamera?, id: String?) {
        putVisible(name, value)
        if (value == null) {
            remove(versionKey(name))
            this[BASELINE] = true
        } else this[versionKey(name)] = checkNotNull(id)
    }

    fun names() = data.read { it.names(SAVED) }
    fun presets(): Map<String, SavedCamera> = data.read(::presets)
    internal fun presets(state: Map<String, Any>): Map<String, SavedCamera> =
        state.names(SAVED).mapNotNull { name -> state.record(name)?.let { name to it } }.toMap()

    fun load(name: String) = data.read { it.record(name) }

    fun editorView(state: MutableMap<String, Any>, game: Boolean): CameraPresetView {
        val records = presets(state)
        val versions = if (game) records.keys.mapNotNull { name ->
            visibleVersion(state, name, true)?.let { name to it }
        }.toMap() else serverSnapshot(state).mapValues { it.value.version }
        val conflicts = if (game) state.names(DRAFT).mapNotNull { name ->
            state.conflictingDraft(name)?.let { name to it.id }
        }.toMap() else emptyMap()
        return CameraPresetView(records, versions, conflicts, game && full(state))
    }

    fun visibleVersion(name: String, game: Boolean): String? = onFailure(null) {
        data.write { state -> visibleVersion(state, name, game) }
    }

    private fun visibleVersion(state: MutableMap<String, Any>, name: String, game: Boolean): String? {
        if (state.record(name) == null) return null
        if (!game) return serverSnapshot(state)[name]?.version
        // An old local record still needs UI confirmation. Its local identity
        // never authorizes changing a server record.
        return state.draft(name)?.id ?: state.remoteVersion(name) ?: state[versionKey(name)] as? String
            ?: version().also { state[versionKey(name)] = it }
    }


    fun editLocal(name: String, value: SavedCamera?, seen: String?): Boolean = onFailure(false) {
        data.write { state ->
            if (!validPresetName(name) || visibleVersion(state, name, game = true) != seen) return@write false
            if (value != null && (!validMask(value.mask) || !validValues(value.values))) return@write false
            val previous = state.draft(name)
            val frozen = state.flight()?.takeIf { it.name == name }
            val visible = state.record(name) != null
            if (value == null && !visible) return@write false
            if (value != null && !visible && state.names(SAVED).size >= MAX_PRESETS) return@write false
            val expected = when {
                previous != null && (!previous.conflicted || visible) -> previous.expected
                !visible -> null
                else -> state.remoteVersion(name)
            }
            state.remove(LEGACY_PENDING + name)
            state.remove(versionKey(name))
            if (value == null && frozen == null && (expected == null || previous?.conflicted == true ||
                    expected != state.remoteVersion(name))) {
                state.remove(DRAFT + name)
            } else {
                state.putDraft(name, Draft(version(), expected, value, previous?.conflicted == true && value != null))
            }
            state.putVisible(name, value)
            true
        }
    }

    private fun Map<String, Any>.isConflicted(name: String, draft: Draft) =
        draft.conflicted || draft.expected != remoteVersion(name)

    fun conflicts(): List<String> = data.read { state ->
        state.names(DRAFT).filter { name -> state.draft(name)?.let { state.isConflicted(name, it) } == true }
    }

    private fun Map<String, Any>.conflictingDraft(name: String) = draft(name)?.takeIf { isConflicted(name, it) }

    fun conflictId(name: String) = data.read { it.conflictingDraft(name)?.id }

    fun renameConflict(name: String, newName: String, draftId: String): Boolean = onFailure(false) {
        data.write { state ->
            val pending = state.conflictingDraft(name)?.takeIf { it.id == draftId } ?: return@write false
            val value = pending.value ?: return@write false
            if (state.flight()?.name == name || !validPresetName(newName) || state.record(newName) != null ||
                state.draft(newName) != null || state.remoteVersion(newName) != null) return@write false
            state.remove(DRAFT + name)
            state.remove(SAVED + name)
            state.putDraft(newName, Draft(version(), null, value))
            state.putVisible(newName, value)
            true
        }
    }

    fun useRemote(name: String, draftId: String): Boolean = onFailure(false) {
        data.write { state ->
            if (state.conflictingDraft(name)?.id != draftId || state.flight()?.name == name) return@write false
            state.remove(DRAFT + name)
            state.remove(SAVED + name)
            true
        }
    }

    fun reconcile(remote: Map<String, RemotePreset>, authoritative: Boolean): Boolean = data.write { state ->
        val local = presets(state)
        val drafts = state.names(DRAFT).mapNotNull { name -> state.draft(name)?.let { name to it } }.toMap().toMutableMap()
        val knownBaseline = authoritative(state)
        state[BASELINE] = true
        // Old booleans cannot prove the user saw the remote record.
        for (name in state.names(LEGACY_PENDING)) {
            state.remove(LEGACY_PENDING + name)
            if (name !in drafts) local[name]?.let {
                val entry = Draft(version(), null, it)
                drafts[name] = entry
                state.putDraft(name, entry)
            }
        }
        if (!authoritative && !knownBaseline) {
            for ((name, value) in local) {
                if (name !in drafts && name !in remote) {
                    val entry = Draft(version(), null, value)
                    drafts[name] = entry
                    state.putDraft(name, entry)
                }
            }
        }
        for (name in state.names(REMOTE) - remote.keys) state.remove(REMOTE + name)
        for ((name, item) in remote) state[REMOTE + name] = item.version
        val retained = drafts.mapNotNull { (name, item) -> item.value?.let { name to it } }.toMap()
        val visible = retained + remote.entries.asSequence().filter { it.key !in drafts }
            .sortedWith(compareBy({ it.key !in local }, { it.key }))
            .take((MAX_PRESETS - retained.size).coerceAtLeast(0)).associate { it.key to it.value.value }
        for (name in local.keys - visible.keys) {
            state.remove(SAVED + name)
            state.remove(versionKey(name))
        }
        for ((name, value) in visible) {
            if (!samePreset(local[name], value)) state.putVisible(name, value)
        }
        local.keys != visible.keys || visible.any { (name, value) -> !samePreset(local[name], value) }
    }

    fun full(): Boolean = data.read(::full)

    private fun full(state: Map<String, Any>): Boolean =
        state.names(REMOTE).size >= MAX_PRESETS && state.names(DRAFT).any {
            val item = state.draft(it)
            item?.value != null && !item.conflicted && item.expected == null && state.remoteVersion(it) == null
        }

    fun nextMutation(): PresetMutation? = onFailure(null) {
        data.write { state ->
            state.flight()?.let { return@write it }
            val remoteCount = state.names(REMOTE).size
            val next = state.names(DRAFT).mapNotNull { name ->
                val pending = state.draft(name) ?: return@mapNotNull null
                if (state.isConflicted(name, pending)) return@mapNotNull null
                if (pending.value == null && pending.expected == null) return@mapNotNull null
                if (pending.value != null && pending.expected == null && remoteCount >= MAX_PRESETS) return@mapNotNull null
                PresetMutation(name, pending.id, pending.expected, pending.value)
            }.sortedBy { if (it.value == null) 0 else if (it.expected != null) 1 else 2 }.firstOrNull() ?: return@write null
            state[FLIGHT] = encodeRequest(next)
            next
        }
    }

    fun acknowledge(id: String, reply: PresetReceipt): Boolean = onFailure(false) {
        data.write { state ->
            val sent = state.flight()?.takeIf { it.id == id } ?: return@write false
            val name = sent.name
            val latest = state.draft(name)
            when (reply.code) {
                PresetReply.APPLIED, PresetReply.REPLAYED -> {
                    if (reply.version != id.takeIf { sent.value != null }) return@write false
                    if (reply.version == null) state.remove(REMOTE + name) else state[REMOTE + name] = reply.version
                    if (latest?.id == id || (latest?.value == null && reply.version == null)) state.remove(DRAFT + name)
                    else if (latest != null) state.putDraft(name, latest.copy(expected = reply.version, conflicted = false))
                }
                PresetReply.CONFLICT, PresetReply.FULL -> {
                    if (latest != null && latest.value == null && latest.expected == null) state.remove(DRAFT + name)
                    else if (latest != null && reply.code == PresetReply.CONFLICT) {
                        state.putDraft(name, latest.copy(conflicted = true))
                    } else if (latest?.id == id) {
                        // Capacity may free later. Retain the intent with a new request ID.
                        state.putDraft(name, latest.copy(id = version()))
                    }
                }
            }
            state.remove(FLIGHT)
            true
        }
    }

    private inline fun <T> onFailure(fallback: T, block: () -> T): T = try {
        block()
    } catch (_: CameraStorageException) {
        fallback
    }


    private fun Map<String, Any>.flight(): PresetMutation? =
        (this[FLIGHT] as? String)?.let { raw ->
            PresetMutation.fromStoredRequest(raw) ?: throw CameraStorageException("Invalid frozen camera preset")
        }

    private fun Map<String, Any>.draft(name: String): Draft? =
        (this[DRAFT + name] as? String)?.let { raw ->
            try {
                val json = JSONObject(raw)
                val id = json.getString("id").takeIf(::validVersion) ?: error("Invalid draft ID")
                val expected = if (json.isNull("expected")) null else json.getString("expected")
                    .takeIf(::validVersion) ?: error("Invalid draft version")
                val value = if (json.isNull("value")) null else decodePreset(json.getJSONObject("value").toString())
                    ?: error("Invalid draft value")
                Draft(id, expected, value, json.optBoolean("conflict"))
            } catch (failure: RuntimeException) {
                throw CameraStorageException("Invalid camera preset draft", failure)
            }
        }

    private fun MutableMap<String, Any>.putDraft(name: String, item: Draft) {
        this[DRAFT + name] = JSONObject().put("id", item.id)
            .put("expected", item.expected ?: JSONObject.NULL)
            .put("value", item.value?.let(::encodePreset) ?: JSONObject.NULL)
            .put("conflict", item.conflicted).toString()
    }

    private fun MutableMap<String, Any>.putVisible(name: String, value: SavedCamera?) {
        if (value == null) remove(SAVED + name) else this[SAVED + name] = encodePreset(value).toString()
    }


    private fun samePreset(before: SavedCamera?, after: SavedCamera) =
        before != null && before.mask == after.mask && before.values.contentEquals(after.values)

}

private fun decodePreset(raw: String?): SavedCamera? = runCatching {
    val entry = JSONObject(raw ?: return null)
    val mask = entry.getInt("fields")
    val fields = JSONArray(entry.getString("values"))
    val length = fields.length()
    if (length !in listOf(15, LEGACY_FIELD_COUNT, CameraField.entries.size) || !validMask(mask) ||
        (mask and ((1 shl length) - 1)) != mask) return null
    val values = defaults(COCKPIT)
    for (i in 0 until length) {
        val v = fields.getDouble(i).toFloat()
        if (!v.isFinite()) return null
        values[i] = CameraField.entries[i].normalize(v)
    }
    SavedCamera(mask, values)
}.getOrNull()
