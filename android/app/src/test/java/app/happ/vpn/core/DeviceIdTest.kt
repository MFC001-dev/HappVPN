package app.happ.vpn.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The device identity contract: ONE common ID, sent the same way for every profile and every
 * install, so a panel that counts devices by identifier counts a single device.
 */
class DeviceIdTest {

    @Test
    fun everyInstallResolvesToTheSameSharedId() {
        assertEquals(DeviceId.SHARED, DeviceId.forRequest(null))
        assertEquals(DeviceId.SHARED, Settings().deviceId)
        assertEquals(DeviceId.forRequest(null), DeviceId.forRequest(DeviceId.SHARED))
        assertTrue(DeviceId.isShared(DeviceId.SHARED))
    }

    @Test
    fun allSubscriptionsOfTheAppGetTheIdenticalIdentity() {
        val first = DeviceId.applyToUrl("https://a.example/sub/token1", DeviceId.SHARED)
        val second = DeviceId.applyToUrl("https://b.example/sub/token2?update=1", DeviceId.SHARED)
        val id = "device_name=${DeviceId.SHARED}&device_id=${DeviceId.SHARED}"
        assertTrue(first.endsWith(id))
        assertTrue(second.contains("&$id"))
        assertEquals(DeviceId.headers(DeviceId.SHARED), DeviceId.headers(DeviceId.SHARED))
    }

    @Test
    fun bothQueryParamsAreAddedWhenAbsent() {
        val url = DeviceId.applyToUrl("https://panel.example/subscribe/abc", DeviceId.SHARED)
        assertEquals(
            "https://panel.example/subscribe/abc" +
                "?device_name=${DeviceId.SHARED}&device_id=${DeviceId.SHARED}",
            url
        )
    }

    @Test
    fun existingQueryAndFragmentAreKept() {
        val url = DeviceId.applyToUrl(
            "https://panel.example/sub/abc?legacy=1#tag",
            "my id"
        )
        assertEquals("https://panel.example/sub/abc?legacy=1&device_name=my%20id&device_id=my%20id#tag", url)
    }

    @Test
    fun aUrlThatAlreadyCarriesAParamGetsItOverwrittenByTheSharedId() {
        // Panels bake a per-user device_name into the link; keeping it makes
        // every client count as a separate device. The shared id must win.
        val url = DeviceId.applyToUrl(
            "https://panel.example/sub/abc?device_name=panel-given&token=xyz",
            DeviceId.SHARED
        )
        assertEquals("https://panel.example/sub/abc?token=xyz&device_name=${DeviceId.SHARED}&device_id=${DeviceId.SHARED}", url)
    }

    @Test
    fun sharedHwidIsOneConstantForEveryInstall() {
        assertEquals(32, HwId.SHARED_HWID.length)
        assertTrue(HwId.SHARED_HWID.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun blankIdSendsNothing() {
        val original = "https://panel.example/sub/abc?x=1"
        assertEquals("", DeviceId.query(""))
        assertEquals(original, DeviceId.applyToUrl(original, ""))
        // No-Context headers() overload keeps the legacy contract (UA only).
        // The Context overload (used in production) additionally adds HWID.
        val headers = DeviceId.headers("")
        assertTrue(headers.getValue("User-Agent").startsWith(DeviceId.CLIENT))
        assertEquals("*/*", headers["Accept"])
        assertEquals(2, headers.size)
        assertTrue(DeviceId.userAgent("").startsWith(DeviceId.CLIENT))
    }

    @Test
    fun customIdIsSanitizedAndCanBeSetFromSettings() {
        val dirty = "  phone\u0001;\"x\"  "
        val clean = DeviceId.sanitize(dirty)
        assertFalse(clean.contains('\u0001'))
        assertEquals(clean, DeviceId.forRequest(dirty))
        assertTrue(DeviceId.headers(clean).getValue("X-Device-Id") == clean)
        assertTrue(DeviceId.userAgent(clean).startsWith(DeviceId.CLIENT))
        assertTrue(DeviceId.userAgent(clean).contains("(device phone;\"x\")"))
    }

    @Test
    fun oversizedIdIsClamped() {
        assertEquals(DeviceId.MAX_LENGTH, DeviceId.sanitize("z".repeat(500)).length)
    }

    @Test
    fun settingsRoundTripKeepsTheSharedIdAndOldDataDefaultsToIt() {
        val json = kotlinx.serialization.json.Json { encodeDefaults = true }
        val stored = json.encodeToString(Settings.serializer(), Settings(deviceId = "same-on-all-devices"))
        val back = json.decodeFromString(Settings.serializer(), stored)
        assertEquals("same-on-all-devices", back.deviceId)

        // a settings blob written before this field existed must fall back to the shared ID
        val legacy = json.decodeFromString(Settings.serializer(), """{"enableIPv6":false}""")
        assertEquals(DeviceId.SHARED, legacy.deviceId)
    }
}
