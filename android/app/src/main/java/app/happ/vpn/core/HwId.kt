package app.happ.vpn.core

import android.content.Context
import android.os.Build

/**
 * HWID sent in Remnawave/Happ/INCY subscription requests (`x-hwid`).
 *
 * Panels that enforce per-device limits answer HTTP 200 with a single "App
 * not supported" VLESS stub at 0.0.0.0:1 when this header is missing, even
 * though subscription-userinfo (traffic/expiry) loads normally.
 *
 * The value is a build-time constant shared by every install: Remnawave
 * counts devices by this header, so a random per-install HWID made every
 * client burn a device slot ("device limit reached"). With one shared HWID
 * all installs of this APK present as a single device, exactly like the
 * legacy `device_name`/`device_id` handling in [DeviceId].
 *
 * 32 lowercase hex chars, matching what real Happ / v2RayTun / INCY Android
 * clients send.
 */
object HwId {
    const val APP_VERSION = "3.13.0"

    /** The one shared HWID for every install of this app (32 lowercase hex chars). */
    const val SHARED_HWID: String = "c0ffee00000000000000000000c0ffee"

    @JvmStatic
    fun hwId(context: Context): String = SHARED_HWID

    @JvmStatic fun deviceOs(): String = "Android"
    @JvmStatic fun osVersion(): String = Build.VERSION.RELEASE ?: ""
    @JvmStatic fun deviceModel(): String = Build.MODEL ?: "Android"
    @JvmStatic fun deviceLocale(): String = java.util.Locale.getDefault().toLanguageTag()
}
