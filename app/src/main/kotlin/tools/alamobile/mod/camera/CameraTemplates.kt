// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import tools.alamobile.mod.camera.CameraField.*

internal fun focusPreset(view: Int): CameraPreset? = when (view) {
    COCKPIT -> CameraPreset.REAL_COCKPIT
    T_CAM, T_CAM_ALT -> CameraPreset.COMPETITION
    else -> null
}

internal fun framedFov(reference: Float, viewportAspect: Double?): Float {
    val ratio = viewportAspect?.takeIf { it.isFinite() && it > 0.0 }?.coerceIn(1.65, 2.60) ?: 2.2
    val horizontal = convertFov(reference, 2.2)
    val matched = convertFov(horizontal, 1.0 / ratio)
    // Keep vertical room for the steering wheel while moderating wide-screen stretch.
    return (reference + (matched - reference) * .35f).coerceIn(reference - 3f, reference + 3f)
}

internal fun cameraPreset(profile: Int, preset: CameraPreset, viewportAspect: Double? = null): FloatArray {
    val view = viewOf(profile)
    val cockpit = view == COCKPIT
    val chase = view == CHASE
    val inside = !chase && view != OTHER
    val car = carOf(profile)
    val values = FloatArray(CameraField.entries.size)
    fun set(field: CameraField, value: Number) {
        values[field.ordinal] = field.normalize(value.toFloat())
    }

    set(ENABLED, if (preset == CameraPreset.STOCK || view == OTHER) 0 else 1)
    set(STRENGTH, 100)
    set(SPEED_FOV, if (chase) 3 else 0)
    set(FOV_START, if (chase) 105 else 140)
    set(FOV_END, if (chase) 270 else 300)
    set(HORIZON, if (cockpit) 24 else if (chase) 45 else 68)
    set(LOOK_AHEAD, if (cockpit) 43 else if (chase) 40 else 25)
    set(LOOK_LIMIT, if (cockpit || chase) 7 else 4)
    set(LOOK_RESPONSE, if (chase) 180 else 120)
    set(INERTIA, if (cockpit) 46 else if (chase) 44 else 14)
    set(BRAKE, if (cockpit) 49 else if (chase) 38 else 16)
    set(THROTTLE, if (cockpit) 45 else if (chase) 48 else 9)
    set(ROAD_MOTION, if (cockpit) 40 else if (chase) 24 else 8)
    set(LANDING, if (cockpit || chase) 35 else 12)
    set(VIBRATION, if (cockpit) 13 else 0)
    set(RETURN, if (cockpit) 350 else if (chase) 430 else 290)

    if (view == OTHER) return values
    when (preset) {
        CameraPreset.STOCK, CameraPreset.BALANCED -> Unit
        CameraPreset.STABLE -> {
            set(STRENGTH, 68)
            set(HORIZON, if (chase) 85 else 76)
            set(LOOK_AHEAD, 19)
            set(LOOK_LIMIT, 4)
            set(LOOK_RESPONSE, 160)
            set(INERTIA, 14)
            set(BRAKE, 16)
            set(THROTTLE, 13)
            set(ROAD_MOTION, 9)
            set(LANDING, 12)
            set(VIBRATION, 0)
            set(SPEED_FOV, 0)
            set(RETURN, 300)
        }
        CameraPreset.IMMERSIVE -> {
            val activeAero = car == 2
            set(Y, if (cockpit) .027 else if (chase) .12 else .055)
            set(Z, if (cockpit) -.045 else if (chase) -.46 else -.070)
            set(PITCH, if (inside && activeAero) -1.1 else if (inside) -1.5 else -2)
            set(STRENGTH, if (cockpit || chase) 125 else 105)
            set(HORIZON, if (cockpit) 18 else 40)
            set(LOOK_AHEAD, if (cockpit) 74 else if (chase) 62 else 41)
            set(LOOK_LIMIT, if (cockpit) 12 else if (chase) 10 else 7)
            set(LOOK_RESPONSE, if (chase) 200 else 110)
            set(INERTIA, if (cockpit || chase) 72 else 42)
            set(BRAKE, if (cockpit) 76 else if (chase) 60 else 40)
            set(THROTTLE, if (cockpit) 75 else if (chase) 70 else 40)
            set(ROAD_MOTION, if (cockpit) 73 else if (chase) 54 else 36)
            set(LANDING, if (cockpit || chase) 68 else 40)
            set(VIBRATION, if (cockpit) 56 else 0)
            set(SPEED_FOV, if (chase) 5 else if (cockpit) 3 else 2)
            set(FOV_START, if (chase) 90 else 115)
            set(FOV_END, if (chase) 245 else 285)
            set(RETURN, if (chase) 490 else 390)
        }
        CameraPreset.REAL_COCKPIT -> if (cockpit) {
            set(FOV, framedFov(if (car == 2) 50.5f else 51.5f, viewportAspect))
            set(Y, if (car == 2) .012 else .016)
            set(Z, if (car == 2) -.035 else -.040)
            set(PITCH, if (car == 2) -1.4 else -1.6)
            set(STRENGTH, 100)
            set(SPEED_FOV, 5.5)
            set(FOV_START, 95)
            set(FOV_END, 300)
            set(HORIZON, 30)
            set(LOOK_AHEAD, 49)
            set(LOOK_LIMIT, 7)
            set(LOOK_RESPONSE, 150)
            set(INERTIA, 68)
            set(BRAKE, 88)
            set(THROTTLE, 87)
            set(ROAD_MOTION, 66)
            set(LANDING, 52)
            set(VIBRATION, 26)
            set(RETURN, 340)
        }
        CameraPreset.COMPETITION -> if (view == T_CAM || view == T_CAM_ALT) {
            val alternate = view == T_CAM_ALT
            set(FOV, framedFov(if (alternate) 57.5f else 54.5f, viewportAspect))
            set(Y, if (alternate) .062 else if (car == 2) .071 else .083)
            set(Z, if (alternate) -.064 else -.048)
            set(PITCH, if (alternate) -1.7 else if (car == 2) -1.8 else -2.2)
            set(STRENGTH, 100)
            set(SPEED_FOV, 1.5)
            set(FOV_START, 150)
            set(FOV_END, 310)
            set(HORIZON, if (alternate) 76 else 78)
            set(LOOK_AHEAD, 28)
            set(LOOK_LIMIT, if (alternate) 3.4 else 3.8)
            set(LOOK_RESPONSE, 110)
            set(INERTIA, 29)
            set(BRAKE, 34)
            set(THROTTLE, 28)
            set(ROAD_MOTION, 23)
            set(LANDING, 14)
            set(RETURN, 270)
        }
    }
    return values
}
