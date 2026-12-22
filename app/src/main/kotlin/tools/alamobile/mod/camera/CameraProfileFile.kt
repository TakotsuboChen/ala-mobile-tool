// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

internal object CameraProfileFile {
    private const val FORMAT = "ala-mobile-view"
    private const val LEGACY_VIEW_COUNT = 4
    private const val MAX_BYTES = 128 * 1024
    private const val SNAPSHOT_VERSION = 3
    private const val MERGE_VERSION = 4

    fun encode(backup: CameraBackup): String {
        val version = if (backup.profilePatches.isEmpty() && backup.removedPresets.isEmpty()) SNAPSHOT_VERSION else MERGE_VERSION
        val profiles = JSONArray()
        for ((mode, profile) in backup.profiles.toSortedMap()) {
            profiles.put(profileRecord(mode).put("custom", profile.custom).apply {
                if (profile.custom || version == SNAPSHOT_VERSION) put("fields", encodeFields(profile.values))
            })
        }
        for ((mode, patch) in backup.profilePatches.toSortedMap()) {
            profiles.put(profileRecord(mode).put("custom", true).put("fields", encodeFields(patch.values, patch.mask)))
        }

        val presets = JSONArray()
        for ((name, preset) in backup.presets.orEmpty().toSortedMap()) {
            presets.put(JSONObject().put("name", name).put("mask", preset.mask)
                .put("fields", encodeFields(preset.values)))
        }

        return JSONObject().put("format", FORMAT).put("version", version).put("profiles", profiles).apply {
            if (backup.presets != null) put("presets", presets)
            if (backup.removedPresets.isNotEmpty()) put("removePresets", JSONArray(backup.removedPresets.sorted()))
        }.toString(2)
    }

    fun decode(input: InputStream): CameraBackup {
        val data = ByteArray(MAX_BYTES + 1)
        var size = 0
        while (size < data.size) {
            val count = input.read(data, size, data.size - size)
            if (count == -1) break
            require(count > 0)
            size += count
        }
        require(size in 1..MAX_BYTES)
        val root = JSONObject(String(data, 0, size, Charsets.UTF_8))
        val version = root.get("version") as? Int ?: error("Invalid backup version")
        require(root.getString("format") == FORMAT && version in 1..MERGE_VERSION)

        val legacy = version == 1
        val viewCount = if (legacy) LEGACY_VIEW_COUNT else VIEW_COUNT
        val fieldCount = if (legacy) LEGACY_FIELD_COUNT else CameraField.entries.size
        val records = if (version == MERGE_VERSION && !root.has("profiles")) JSONArray() else root.getJSONArray("profiles")
        require(records.length() in (if (version >= SNAPSHOT_VERSION) 0 else 1)..(viewCount * CAR_NAMES.size))
        val profiles = linkedMapOf<Int, CameraProfile>()
        val patches = linkedMapOf<Int, SavedCamera>()
        for (i in 0 until records.length()) {
            val record = records.getJSONObject(i)
            val car = CAR_NAMES.indexOf(record.getString("car"))
            val view = record.get("view") as? Int ?: error("Invalid camera profile")
            require(car >= 0 && view in 0 until viewCount)
            val mode = profileOf(car, view)
            require(mode !in profiles && mode !in patches)
            val custom = version < SNAPSHOT_VERSION || (record.get("custom") as? Boolean ?: error("Invalid profile status"))
            if (version == MERGE_VERSION && !custom) {
                require(!record.has("fields"))
                profiles[mode] = CameraProfile(false, defaults(mode))
                continue
            }
            val fields = record.getJSONObject("fields")
            if (version == MERGE_VERSION && fields.length() < fieldCount) {
                val mask = fields.keys().asSequence().fold(0) { mask, name ->
                    mask or (1 shl CameraField.valueOf(name).ordinal)
                }
                require(validMask(mask))
                patches[mode] = SavedCamera(mask, decodeFields(fields, mode, fieldCount, mask))
                continue
            }
            val values = decodeFields(fields, mode, fieldCount)
            if (legacy) values[CameraField.FOV_END.ordinal] = 315f
            constrainSpeedRange(values)
            profiles[mode] = CameraProfile(custom, values)
        }

        val presets = if (version >= SNAPSHOT_VERSION && root.has("presets")) decodePresets(root.getJSONArray("presets")) else null
        val removed = linkedSetOf<String>()
        if (version == MERGE_VERSION && root.has("removePresets")) {
            val names = root.getJSONArray("removePresets")
            require(names.length() <= MAX_PRESETS)
            for (i in 0 until names.length()) {
                val name = names.get(i) as? String ?: error("Invalid deleted preset")
                require(validPresetName(name) && name !in presets.orEmpty() && removed.add(name))
            }
        }
        require(profiles.isNotEmpty() || patches.isNotEmpty() || !presets.isNullOrEmpty() || removed.isNotEmpty())
        return CameraBackup(profiles, presets, patches, removed)
    }

    private fun profileRecord(mode: Int) = JSONObject().put("car", CAR_NAMES[carOf(mode)]).put("view", viewOf(mode))

    private fun encodeFields(values: FloatArray, mask: Int = ALL_FIELDS): JSONObject = JSONObject().apply {
        for (field in CameraField.entries) {
            if (mask and (1 shl field.ordinal) != 0) put(field.name, values[field.ordinal].toDouble())
        }
    }

    private fun decodeFields(fields: JSONObject, mode: Int, count: Int, mask: Int = (1 shl count) - 1): FloatArray {
        require(fields.length() == Integer.bitCount(mask))
        val values = defaults(mode)
        for (field in CameraField.entries.take(count)) {
            if (mask and (1 shl field.ordinal) == 0) continue
            val raw = fields.get(field.name) as? Number ?: error("Invalid camera value")
            val value = raw.toFloat()
            val useGame = value == 0f && (field == CameraField.FOV || field == CameraField.NEAR)
            require(value.isFinite() && (useGame || value in field.min..field.max))
            values[field.ordinal] = field.normalize(value)
        }
        return values
    }

    private fun decodePresets(records: JSONArray): Map<String, SavedCamera> {
        require(records.length() <= MAX_PRESETS)
        val presets = linkedMapOf<String, SavedCamera>()
        for (i in 0 until records.length()) {
            val record = records.getJSONObject(i)
            val name = record.get("name") as? String ?: error("Invalid preset name")
            val mask = record.get("mask") as? Int ?: error("Invalid preset mask")
            require(validPresetName(name) && name !in presets && validMask(mask))
            val values = decodeFields(record.getJSONObject("fields"), COCKPIT, CameraField.entries.size)
            presets[name] = SavedCamera(mask, values)
        }
        return presets
    }
}
