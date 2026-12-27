package zrx.zeroxware.island

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import java.lang.reflect.Method

/** The rear torch through Camera2: which camera has it, how many brightness levels it really has, switching it. */
internal class Torch(context: Context) {
    private val cameras = context.getSystemService(CameraManager::class.java)

    /**
     * vivo's stepless torch, from 17.1.13.26: hidden `CameraManager` calls take a brightness of
     * 1–100 and the HAL makes the current. vivo's own flashlight panel goes that way when the
     * phone offers its seek bar and the Google interface (`VivoFlashlightControllerImpl.setTorchGear`);
     * the calls are hidden API, open to SystemUI and vivo's island process, where the island
     * cards run. Null without them.
     */
    private val brightness: Pair<Method, Method>? = if (!prop(SEEKBAR) || !prop(GOOGLE_INTERFACE)) null else runCatching {
        CameraManager::class.java.getMethod("turnOnTorchWithBrightnessLevel", String::class.java, Int::class.javaPrimitiveType) to
            CameraManager::class.java.getMethod("getTorchBrightnessLevel", String::class.java)
    }.getOrNull()

    /** The torch's brightness is 1–100 and goes on without steps. */
    val stepless = brightness != null

    /** The back camera that has a flash unit, or null. */
    val id: String? = runCatching {
        cameras.cameraIdList.firstOrNull { camera ->
            val info = cameras.getCameraCharacteristics(camera)
            info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                info.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }
    }.getOrNull()

    /**
     * Brightness levels worth offering. The X300's HAL reports six, but only 1–4 are torch
     * currents (60, 111, 156, 195 mA per LED in the aw36515 kernel log): 5 stays at 195 mA and
     * 6 drops to 130 mA. vivo's own flashlight panel offers the same four gears
     * (`MoveGearLevel.GEAR_ONE`..`GEAR_MAX`) whenever `persist.vendor.camera.vivo_torch` is set,
     * so levels above that are dropped there. A [stepless] torch has 100.
     */
    val levels: Int = run {
        val camera = id ?: return@run 1
        if (stepless) return@run BRIGHTNESS_MAX
        val reported = runCatching {
            cameras.getCameraCharacteristics(camera).get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL)
        }.getOrNull() ?: 1
        (if (prop(VIVO_TORCH)) minOf(reported, VIVO_GEARS) else reported).coerceAtLeast(1)
    }

    /**
     * Where the level the island cards set is kept: a stepless brightness of 1–100 in a setting
     * of its own, so a gear of 1–4 kept before the update is not read as a brightness of 1–4.
     */
    val levelSetting: String = if (stepless) SETTING_BRIGHTNESS else SETTING_GEAR

    /** The level the torch burns at now, or [fallback]. */
    fun level(fallback: Int): Int = id?.let { camera ->
        runCatching {
            brightness?.let { (_, read) -> read.invoke(cameras, camera) as Int } ?: cameras.getTorchStrengthLevel(camera)
        }.getOrNull()?.takeIf { it >= 1 }?.coerceAtMost(levels)
    } ?: fallback

    /** Turns the torch off, or on at [level] when it has levels. */
    fun set(on: Boolean, level: Int) {
        val camera = id ?: return
        val turnOn = brightness?.first
        when {
            !on -> cameras.setTorchMode(camera, false)
            turnOn != null -> turnOn.invoke(cameras, camera, level.coerceIn(1, levels))
            levels > 1 -> cameras.turnOnTorchWithStrengthLevel(camera, level.coerceIn(1, levels))
            else -> cameras.setTorchMode(camera, true)
        }
    }

    fun listen(callback: CameraManager.TorchCallback, handler: Handler) = cameras.registerTorchCallback(callback, handler)

    fun stopListening(callback: CameraManager.TorchCallback) = cameras.unregisterTorchCallback(callback)

    companion object {
        /** The island cards' gear of 1–[levels] on a torch with steps. */
        const val SETTING_GEAR = "zeroxware_torch_level"
        /** The island cards' brightness of 1–100 on a stepless torch. */
        const val SETTING_BRIGHTNESS = "zeroxware_torch_brightness"

        private const val VIVO_GEARS = 4
        /** `CameraManager.TORCH_BRIGHTNESS_MAX_LEVEL`. */
        private const val BRIGHTNESS_MAX = 100
        private const val VIVO_TORCH = "persist.vendor.camera.vivo_torch"
        private const val SEEKBAR = "persist.vendor.camera.vivo_flashlight_seekbar_support"
        private const val GOOGLE_INTERFACE = "persist.vendor.camera.vivo_torch.use_google_interface"

        private fun prop(name: String): Boolean = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("getInt", String::class.java, Int::class.javaPrimitiveType)
                .invoke(null, name, 0) as Int > 0
        }.getOrDefault(false)
    }
}
