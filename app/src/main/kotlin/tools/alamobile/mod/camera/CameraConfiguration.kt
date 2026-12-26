// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Slot IDs and mask bits use the persisted ordering in CameraSettings. */
@Serializable
internal data class ConfigSlot(
    val values: List<Float>? = null,
    val inherited: Boolean = false,
    val branchSeed: BranchSeed? = null,
)

@Serializable
internal data class ConfigPreset(val mask: Int, val values: List<Float>) {
    fun saved() = SavedCamera(mask, values.toFloatArray())
}

@Serializable
internal data class ConfigStamp(val version: String, val owner: String)

@Serializable
internal data class CameraConfiguration(
    val epoch: String,
    val revision: Long = 0,
    val slots: List<ConfigSlot> = List(PROFILE_COUNT) { ConfigSlot() },
    val presets: Map<String, ConfigPreset> = emptyMap(),
    val enabled: Boolean = false,
    val stamps: Map<String, ConfigStamp> = emptyMap(),
) {
    fun version(key: String): String = stamps[key]?.version
        ?: stamps[PRESET_FLOOR]?.version.orEmpty().takeIf { key.startsWith("preset/") }.orEmpty()
    fun owner(key: String) = stamps[key]?.owner.orEmpty()

    fun effective(mode: Int, aspect: Double? = null): FloatArray =
        (slots[mode].values ?: slots[viewOf(mode)].values)?.toFloatArray() ?: defaults(mode, aspect)

    fun backup() = CameraBackup(
        slots.indices.associateWith { CameraProfile(slots[it].values != null, effective(it)) },
        presets.mapValues { it.value.saved() },
    )
}

@Serializable
internal sealed interface ConfigChange {
    @Serializable
    @SerialName("profile")
    data class Profile(val mode: Int, val mask: Int, val values: List<Float> = emptyList(), val aspect: Double? = null) : ConfigChange

    @Serializable
    @SerialName("preset")
    data class Preset(val name: String, val value: ConfigPreset?) : ConfigChange

    @Serializable
    @SerialName("enabled")
    data class Enabled(val value: Boolean) : ConfigChange
}

@Serializable
internal data class ConfigAction(
    val changes: List<ConfigChange> = emptyList(),
    val scope: String,
    val historyTarget: String? = null,
    val redo: Boolean = false,
)

@Serializable
internal data class ConfigCommand(
    val epoch: String,
    val origin: String,
    val sequence: Long,
    val id: String,
    val action: ConfigAction,
    val basis: Map<String, String> = emptyMap(),
    val dependencyVersion: Int = 0,
    val dependencies: List<ConfigDependency>? = null,
)

@Serializable
internal data class ConfigHistoryEntry(
    val id: String,
    val scope: String,
    val before: List<ConfigChange>,
    val after: List<ConfigChange>,
    val oldOwners: Map<String, String>,
    val firstPatch: ConfigChange.Profile? = null,
)

@Serializable
internal data class ConfigHistory(
    val undo: List<ConfigHistoryEntry> = emptyList(),
    val redo: List<ConfigHistoryEntry> = emptyList(),
) {
    fun entry(scope: String, redo: Boolean) = (if (redo) this.redo else undo).lastOrNull { it.scope == scope }
}

@Serializable
internal data class ConfigSnapshot(
    val state: CameraConfiguration,
    val history: ConfigHistory = ConfigHistory(),
    val settled: Long = 0,
    val legacyDecision: LegacyConfigDecision? = null,
    val blockedOrigin: String? = null,
)

internal enum class ConfigResult { APPLIED, CONFLICT, FULL, INVALID, RETIRED, OUT_OF_ORDER, WRONG_EPOCH, ORIGIN_CHANGED, UPGRADE_UNKNOWN }

internal data class ConfigReduction(val code: ConfigResult, val snapshot: ConfigSnapshot, val dependency: Int? = null)
internal data class ConfigPlan(val dependencies: List<ConfigDependency>, val reduction: ConfigReduction)

internal fun profileScope(mode: Int) = "profile:$mode"
internal const val PRESET_SCOPE = "presets"
internal const val IMPORT_SCOPE = "import"
internal const val ENABLED_SCOPE = "enabled"
private const val MAX_HISTORY = 24
private const val MAX_HISTORY_CHANGES = 100
private const val PRESET_FLOOR = "presetFloor"
private const val MAX_PRESET_TOMBSTONES = 128

internal object CameraConfigurationReducer {
    fun plan(snapshot: ConfigSnapshot, action: ConfigAction, id: String): ConfigPlan {
        val reads = ArrayList<ConfigDependency>()
        return ConfigPlan(reads, execute(snapshot, action, id, null, reads))
    }

    private fun observe(state: CameraConfiguration, change: ConfigChange): ConfigDependency = when (change) {
        is ConfigChange.Profile -> {
            val mode = change.mode
            val target = state.slots[mode]
            val values = target.values
            if (change.mask == ALL_FIELDS || change.mask == INHERIT_PROFILE) {
                ConfigDependency.StoredSlot(state.version(slot(mode)), target.sourceType,
                    values?.let { packedCameraValues(ALL_FIELDS, it::get) })
            } else {
                val versions = fields(mode, change.mask).map(state::version)
                if (values == null) ConfigDependency.Branch(state.version(source(mode)), versions, branchSeed(state, change, target.inherited))
                else ConfigDependency.Fields(state.stamps[source(mode)], versions, packedCameraValues(change.mask, values::get))
            }
        }
        is ConfigChange.Preset -> {
            val record = state.presets[change.name]
            ConfigDependency.Name(state.version(presetKey(change.name)), record?.mask ?: 0,
                record?.let { packedCameraValues(it.mask, it.values::get) })
        }
        is ConfigChange.Enabled -> ConfigDependency.Enabled(state.version(ENABLED_SCOPE), state.enabled)
    }

    private fun seed(state: CameraConfiguration, change: ConfigChange.Profile): List<Float> {
        val parent = viewOf(change.mode)
        return state.slots[parent].values.takeIf { parent != change.mode }
            ?: defaults(change.mode, change.aspect).toList()
    }

    private fun branchSeed(state: CameraConfiguration, change: ConfigChange.Profile, inherited: Boolean): BranchSeed {
        val parent = viewOf(change.mode).takeIf { it != change.mode }
        return BranchSeed(inherited, parent?.let { state.version(slot(it)) }.orEmpty(),
            parent?.let { state.slots[it].sourceType } ?: -1, packedCameraValues(ALL_FIELDS, seed(state, change)::get))
    }

    private fun matches(state: CameraConfiguration, change: ConfigChange, frozen: ConfigDependency): Boolean {
        val current = observe(state, change)
        if (frozen == current) return true
        if (frozen !is ConfigDependency.Branch || current !is ConfigDependency.Fields || change !is ConfigChange.Profile) return false
        val mode = change.mode
        val branch = state.slots[mode]
        return branch.branchSeed == frozen.seed && state.version(source(mode)) == frozen.source &&
            current.versions == frozen.versions && branchSeed(state, change, frozen.seed.inherited) == frozen.seed &&
            current.vector == packedCameraValues(change.mask, seed(state, change)::get)
    }

    /** Structural wire validation is done once on arrival. Equality to live evidence is transactional. */
    fun validWire(command: ConfigCommand): Boolean {
        val deps = command.dependencies ?: return false
        if (command.dependencyVersion != DEPENDENCY_VERSION || command.basis.isNotEmpty() || !valid(command.action)) return false
        if (command.action.historyTarget != null) {
            val history = deps.singleOrNull() as? ConfigDependency.History ?: return false
            return history.versions.size <= PROFILE_COUNT * (CameraField.entries.size + 1) + 2 * MAX_PRESETS &&
                history.effects?.let { it.isNotEmpty() && it.size <= PROFILE_COUNT + 2 * MAX_PRESETS && it.all(::validEffect) } != false
        }
        return deps.size == command.action.changes.size && command.action.changes.zip(deps).all { (change, read) ->
            when (change) {
                is ConfigChange.Profile -> if (change.mask == ALL_FIELDS || change.mask == INHERIT_PROFILE) {
                    read is ConfigDependency.StoredSlot && read.source in 0..2 &&
                        if (read.source == 2) read.vector?.let { validCameraVector(ALL_FIELDS, it) } == true else read.vector == null
                } else when (read) {
                    is ConfigDependency.Fields -> read.versions.size == Integer.bitCount(change.mask) && validCameraVector(change.mask, read.vector)
                    is ConfigDependency.Branch -> read.versions.size == Integer.bitCount(change.mask) &&
                        (if (change.mode == viewOf(change.mode)) read.seed.parentSource == -1 && read.seed.parentVersion.isEmpty()
                        else read.seed.parentSource in 0..2) && validCameraVector(ALL_FIELDS, read.seed.vector)
                    else -> false
                }
                is ConfigChange.Preset -> read is ConfigDependency.Name &&
                    if (read.mask == 0) read.vector == null
                    else validMask(read.mask) && read.vector?.let { validCameraVector(read.mask, it) } == true
                is ConfigChange.Enabled -> read is ConfigDependency.Enabled
            }
        }
    }

    private fun validEffect(effect: HistoryEffect): Boolean =
        if (effect.profile != null) effect.profile in 0 until PROFILE_COUNT && effect.name == null &&
            if (effect.mask == INHERIT_PROFILE) effect.vector == null
            else validMask(effect.mask) && effect.vector?.let { validCameraVector(effect.mask, it) } == true
        else effect.name?.let(::validPresetName) == true && if (effect.mask == 0) effect.vector == null
        else validMask(effect.mask) && effect.vector?.let { validCameraVector(effect.mask, it) } == true

    private fun bounded(entries: List<ConfigHistoryEntry>): List<ConfigHistoryEntry> {
        var budget = MAX_HISTORY_CHANGES
        return entries.takeLast(MAX_HISTORY).takeLastWhile {
            budget -= it.before.size
            budget >= 0
        }
    }

    fun apply(snapshot: ConfigSnapshot, command: ConfigCommand): ConfigReduction {
        if (command.dependencyVersion != DEPENDENCY_VERSION || command.dependencies == null ||
            !valid(command.action)) return ConfigReduction(ConfigResult.INVALID, snapshot)
        if (snapshot.state.epoch != command.epoch) return ConfigReduction(ConfigResult.CONFLICT, snapshot)
        return execute(snapshot, command.action, command.id, command.dependencies, null)
    }

    private fun execute(
        snapshot: ConfigSnapshot,
        action: ConfigAction,
        id: String,
        frozen: List<ConfigDependency>?,
        reads: MutableList<ConfigDependency>?,
    ): ConfigReduction {
        if (frozen == null && !valid(action)) return ConfigReduction(ConfigResult.INVALID, snapshot)
        if (action.historyTarget != null) return compensate(snapshot, action, id, frozen, reads)
        if (frozen != null && frozen.size != action.changes.size) return ConfigReduction(ConfigResult.INVALID, snapshot)
        val before = ArrayList<ConfigChange>()
        val normalized = ArrayList<ConfigChange>()
        var firstPatch: ConfigChange.Profile? = null
        var failedAt: Int? = null
        val after = applyChanges(snapshot.state, action.changes, id, before = { index, state, change ->
            if (frozen != null && !matches(state, change, frozen[index])) {
                failedAt = index
                false
            } else {
                reads?.add(observe(state, change))
                val inverse = previous(state, change)
                before.add(inverse)
                if (action.changes.size == 1 && inverse is ConfigChange.Profile && inverse.mask == INHERIT_PROFILE &&
                    change is ConfigChange.Profile && validMask(change.mask) && change.mask != ALL_FIELDS) {
                    firstPatch = change.copy(values = seed(state, change))
                }
                true
            }
        }, after = { index, state, change ->
            val inverse = before[index]
            normalized.add(previous(state, if (inverse is ConfigChange.Profile && inverse.mask == INHERIT_PROFILE) {
                (change as ConfigChange.Profile).copy(mask = ALL_FIELDS)
            } else change))
        }) ?: return ConfigReduction(if (failedAt != null) ConfigResult.CONFLICT else ConfigResult.FULL, snapshot, failedAt)
        val history = if (action.scope == ENABLED_SCOPE) snapshot.history else {
            val keys = before.zip(action.changes).flatMap { (inverse, original) ->
                owned(if (inverse is ConfigChange.Profile && inverse.mask == INHERIT_PROFILE) inverse else original)
            }.toSet()
            val entry = ConfigHistoryEntry(
                id, action.scope, before, normalized, keys.associateWith(snapshot.state::owner), firstPatch,
            )
            ConfigHistory(bounded(snapshot.history.undo + entry), snapshot.history.redo.filterNot { it.scope == entry.scope })
        }
        return applied(snapshot, after, history)
    }

    private fun compensationEntry(original: ConfigHistoryEntry, state: CameraConfiguration, redo: Boolean): ConfigHistoryEntry? {
        if (original.oldOwners.all { (key, owner) -> state.owner(key) == if (redo) owner else original.id }) return original
        val patch = original.firstPatch ?: return null
        val keys = fields(patch.mode, patch.mask)
        if (redo || state.slots[patch.mode].values == null || state.owner(source(patch.mode)) != original.id ||
            keys.any { state.owner(it) != original.id }) return null
        return original.copy(
            before = listOf(patch),
            after = listOf((original.after.single() as ConfigChange.Profile).copy(mask = patch.mask)),
            oldOwners = original.oldOwners.filterKeys { it in keys },
            firstPatch = null,
        )
    }

    private fun effect(change: ConfigChange): HistoryEffect = when (change) {
        is ConfigChange.Profile -> HistoryEffect(profile = change.mode, mask = change.mask,
            vector = if (change.mask == INHERIT_PROFILE) null else packedCameraValues(change.mask, change.values::get))
        is ConfigChange.Preset -> HistoryEffect(name = change.name, mask = change.value?.mask ?: 0,
            vector = change.value?.let { packedCameraValues(it.mask, it.values::get) })
        is ConfigChange.Enabled -> error("Enabled changes have no compensation history")
    }

    private fun compensate(
        snapshot: ConfigSnapshot,
        action: ConfigAction,
        id: String,
        frozen: List<ConfigDependency>?,
        reads: MutableList<ConfigDependency>?,
    ): ConfigReduction {
        val state = snapshot.state
        val original = snapshot.history.entry(action.scope, action.redo)?.takeIf { it.id == action.historyTarget }
        val entry = original?.let { compensationEntry(it, state, action.redo) }
        val changes = entry?.let { if (action.redo) it.after else it.before }
        val dependency = ConfigDependency.History(entry?.oldOwners?.keys?.sorted()?.associateWith(state::version).orEmpty(),
            changes?.map(::effect))
        reads?.add(dependency)
        if (entry == null || changes == null || (frozen != null && frozen.singleOrNull() != dependency)) {
            return ConfigReduction(ConfigResult.CONFLICT, snapshot, 0)
        }
        val changed = applyChanges(state, changes, id) ?: return ConfigReduction(ConfigResult.FULL, snapshot)
        // An unowned FOV partner can change, but compensation still has to produce the selected value exactly.
        for (change in changes.filterIsInstance<ConfigChange.Profile>()) {
            if (validMask(change.mask) && selected(changed.effective(change.mode).toList(), change.mask) !=
                selected(change.values, change.mask)) {
                if (reads != null) reads[0] = dependency.copy(effects = null)
                return ConfigReduction(ConfigResult.CONFLICT, snapshot, 0)
            }
        }
        val stamps = changed.stamps.toMutableMap()
        for ((key, owner) in entry.oldOwners) stamps[key] = ConfigStamp(id, if (action.redo) entry.id else owner)
        val history = if (action.redo) {
            ConfigHistory(bounded(snapshot.history.undo + entry), snapshot.history.redo - entry)
        } else {
            ConfigHistory(snapshot.history.undo - original, bounded(snapshot.history.redo + entry))
        }
        return applied(snapshot, changed.copy(stamps = stamps), history)
    }

    private fun applied(snapshot: ConfigSnapshot, state: CameraConfiguration, history: ConfigHistory) =
        ConfigReduction(ConfigResult.APPLIED, snapshot.copy(state = state.copy(revision = state.revision + 1), history = history))

    private fun applyChanges(
        state: CameraConfiguration,
        changes: List<ConfigChange>,
        id: String,
        before: ((Int, CameraConfiguration, ConfigChange) -> Boolean)? = null,
        after: ((Int, CameraConfiguration, ConfigChange) -> Unit)? = null,
    ): CameraConfiguration? {
        val slots = state.slots.toMutableList()
        val presets = state.presets.toMutableMap()
        val stamps = state.stamps.toMutableMap()
        var enabled = state.enabled
        fun working() = state.copy(slots = slots, presets = presets, stamps = stamps, enabled = enabled)
        for ((index, change) in changes.withIndex()) {
            val current = if (index == 0) state else working()
            if (before?.invoke(index, current, change) == false) return null
            val owns = owned(change)
            when (change) {
                is ConfigChange.Profile -> {
                    val mode = change.mode
                    val custom = slots[mode].values?.toFloatArray()
                    val parent = if (mode == viewOf(mode)) null else slots[viewOf(mode)].values?.toFloatArray()
                    val result = if (change.mask == INHERIT_PROFILE) null else {
                        CameraProfileEdit(change.mask, change.values.toFloatArray(), change.aspect).apply(mode, custom, parent)
                    }
                    val partial = change.mask != ALL_FIELDS && change.mask != INHERIT_PROFILE
                    val proof = if (!partial) null else if (custom == null) branchSeed(current, change, slots[mode].inherited)
                    else slots[mode].branchSeed
                    slots[mode] = ConfigSlot(result?.toList(), inherited = result == null, branchSeed = proof)
                    if (custom == null && partial) {
                        for (key in fullProfile(mode)) {
                            stamps[key] = ConfigStamp(current.version(key), id)
                        }
                    }
                    stamps[slot(mode)] = ConfigStamp(id, id)
                }
                is ConfigChange.Preset -> {
                    if (change.value == null) presets.remove(change.name)
                    else presets[change.name] = change.value.copy(
                        values = change.value.values.mapIndexed { index, value -> CameraField.entries[index].normalize(value) },
                    )
                }
                is ConfigChange.Enabled -> enabled = change.value
            }
            for (key in owns) stamps[key] = ConfigStamp(id, id)
            after?.invoke(index, working(), change)
        }
        if (presets.size > MAX_PRESETS) return null
        val tombstones = stamps.keys.filter { it.startsWith("preset/") && it.removePrefix("preset/") !in presets }
        if (tombstones.size > MAX_PRESET_TOMBSTONES) {
            for (key in tombstones) stamps.remove(key)
            stamps[PRESET_FLOOR] = ConfigStamp(id, id)
        }
        return state.copy(slots = slots, presets = presets, stamps = stamps, enabled = enabled)
    }

    private fun previous(state: CameraConfiguration, change: ConfigChange): ConfigChange = when (change) {
        is ConfigChange.Profile -> {
            val values = state.slots[change.mode].values
            if (values == null) ConfigChange.Profile(change.mode, INHERIT_PROFILE)
            else ConfigChange.Profile(change.mode,
                if (change.mask == INHERIT_PROFILE) ALL_FIELDS else change.mask, values)
        }
        is ConfigChange.Preset -> ConfigChange.Preset(change.name, state.presets[change.name])
        is ConfigChange.Enabled -> ConfigChange.Enabled(state.enabled)
    }


    private fun owned(change: ConfigChange): List<String> = when (change) {
        is ConfigChange.Profile ->
            if (change.mask == ALL_FIELDS || change.mask == INHERIT_PROFILE) fullProfile(change.mode)
            else fields(change.mode, change.mask)
        is ConfigChange.Preset -> listOf(presetKey(change.name))
        is ConfigChange.Enabled -> listOf(ENABLED_SCOPE)
    }

    private fun fullProfile(mode: Int) = listOf(source(mode)) + fields(mode, ALL_FIELDS)
    private fun source(mode: Int) = "source/$mode"
    private fun slot(mode: Int) = "slot/$mode"
    fun presetKey(name: String) = "preset/$name"
    private fun fields(mode: Int, mask: Int) =
        CameraField.entries.indices.filter { mask and (1 shl it) != 0 }.map { "field/$mode/$it" }
    private fun selected(values: List<Float>, mask: Int) = values.filterIndexed { i, _ -> mask and (1 shl i) != 0 }

    private fun valid(action: ConfigAction): Boolean {
        if (action.historyTarget != null) return action.changes.isEmpty() && validVersion(action.historyTarget)
        val changes = action.changes
        if (changes.isEmpty() || changes.size > PROFILE_COUNT + 2 * MAX_PRESETS) return false
        val scoped = when (action.scope) {
            IMPORT_SCOPE -> changes.none { it is ConfigChange.Enabled }
            PRESET_SCOPE -> changes.singleOrNull() is ConfigChange.Preset
            ENABLED_SCOPE -> changes.singleOrNull() is ConfigChange.Enabled
            else -> (changes.singleOrNull() as? ConfigChange.Profile)?.let { profileScope(it.mode) == action.scope } == true
        }
        if (!scoped || changes.flatMap(::owned).let { it.toSet().size != it.size }) return false
        // An atomic import may include each profile or name at most once.
        val profiles = changes.filterIsInstance<ConfigChange.Profile>()
        if (profiles.map { it.mode }.distinct().size != profiles.size) return false
        return changes.all { change ->
            when (change) {
                is ConfigChange.Profile -> change.mode in 0 until PROFILE_COUNT &&
                    (change.aspect == null || change.aspect.isFinite() && change.aspect > 0.0) &&
                    if (change.mask == INHERIT_PROFILE) change.values.isEmpty()
                    else validMask(change.mask) && validValues(change.values.toFloatArray())
                is ConfigChange.Preset -> validPresetName(change.name) &&
                    (change.value == null || validMask(change.value.mask) && validValues(change.value.values.toFloatArray()))
                is ConfigChange.Enabled -> true
            }
        }
    }
}
