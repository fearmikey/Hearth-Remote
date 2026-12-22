package com.fearmikey.hearthremote.core.nowplaying

import com.fearmikey.hearthremote.core.api.VolumeCapabilities
import com.fearmikey.hearthremote.core.mrp.Mrp
import com.fearmikey.hearthremote.core.mrp.MrpMessage
import com.fearmikey.hearthremote.core.mrp.ProtoMessage
import com.fearmikey.hearthremote.core.mrp.ProtoWriter
import com.fearmikey.hearthremote.core.mrp.deviceUidFromDeviceInfo
import com.fearmikey.hearthremote.core.mrp.volumeCapabilitiesFrom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** MRP volume capabilities (VolumeControlAvailability / VolumeControlCapabilitiesDidChange). */
class VolumeCapabilitiesTest {
    private fun availability(available: Boolean?, caps: Int?): ByteArray {
        val inner = ProtoWriter()
        if (available != null) inner.bool(1, available)
        if (caps != null) inner.int(2, caps)
        return Mrp.envelope(Mrp.VOLUME_CONTROL_AVAILABILITY, Mrp.EXT_VOLUME_CONTROL_AVAILABILITY, inner, null, "UID-1")
    }

    private fun changed(caps: Int, output: String?): ByteArray {
        val inner = ProtoWriter().message(1) { bool(1, true); int(2, caps) }
        if (output != null) inner.string(4, output)
        return Mrp.envelope(
            Mrp.VOLUME_CONTROL_CAPABILITIES_DID_CHANGE,
            Mrp.EXT_VOLUME_CONTROL_CAPABILITIES_DID_CHANGE,
            inner,
            null,
            "UID-1",
        )
    }

    @Test fun decodesPyatvAvailabilityMessage() {
        val msg = MrpMessage(Golden.hex("pb_volume_availability_relative"))
        assertEquals(Mrp.VOLUME_CONTROL_AVAILABILITY, msg.type)
        assertEquals(VolumeCapabilities.RELATIVE, volumeCapabilitiesFrom(msg, "DEV-UID"))
        assertEquals(VolumeCapabilities.RELATIVE, volumeCapabilitiesFrom(msg, null))
    }

    @Test fun decodesPyatvCapabilitiesChangedForThisTvOnly() {
        val msg = MrpMessage(Golden.hex("pb_volume_capabilities_changed_absolute"))
        assertEquals(Mrp.VOLUME_CONTROL_CAPABILITIES_DID_CHANGE, msg.type)
        assertEquals(VolumeCapabilities.ABSOLUTE, volumeCapabilitiesFrom(msg, "OUT-1"))
        // Another output device (e.g. a HomePod in a group) changed: not ours.
        assertNull(volumeCapabilitiesFrom(msg, "DEV-UID"))
        // TV's id unknown: take it.
        assertEquals(VolumeCapabilities.ABSOLUTE, volumeCapabilitiesFrom(msg, null))
    }

    @Test fun unavailableVolumeControlIsNone() {
        val msg = MrpMessage(Golden.hex("pb_volume_availability_unavailable"))
        assertEquals(VolumeCapabilities.NONE, volumeCapabilitiesFrom(msg, null))
        assertEquals(VolumeCapabilities.NONE, volumeCapabilitiesFrom(MrpMessage(availability(false, 3)), null))
    }

    @Test fun everyEnumValue() {
        val expected = listOf(VolumeCapabilities.NONE, VolumeCapabilities.RELATIVE, VolumeCapabilities.ABSOLUTE, VolumeCapabilities.BOTH)
        for ((raw, caps) in expected.withIndex()) {
            assertEquals(caps, volumeCapabilitiesFrom(MrpMessage(availability(true, raw)), null))
            assertEquals(caps, volumeCapabilitiesFrom(MrpMessage(changed(raw, "TV")), "TV"))
        }
        // proto2 default for a missing enum: None.
        assertEquals(VolumeCapabilities.NONE, volumeCapabilitiesFrom(MrpMessage(availability(true, null)), null))
        // A value newer than the proto: unknown, not a guess.
        assertNull(volumeCapabilitiesFrom(MrpMessage(availability(true, 7)), null))
    }

    @Test fun changedWithoutOutputIdIsTaken() {
        assertEquals(VolumeCapabilities.BOTH, volumeCapabilitiesFrom(MrpMessage(changed(3, null)), "TV"))
    }

    @Test fun otherMessagesCarryNoCapabilities() {
        assertNull(volumeCapabilitiesFrom(MrpMessage(Golden.hex("pb_set_state")), null))
        assertNull(volumeCapabilitiesFrom(MrpMessage(Mrp.setConnectionState("UID-1")), null))
        // Envelope of the right type without the inner message.
        assertNull(volumeCapabilitiesFrom(MrpMessage(Mrp.envelope(Mrp.VOLUME_CONTROL_AVAILABILITY, null, null)), null))
    }

    @Test fun deviceUidPrefersClusterId() {
        val msg = MrpMessage(Golden.hex("pb_device_info_reply_cluster"))
        assertEquals(Mrp.DEVICE_INFO, msg.type)
        assertEquals("CLUSTER-1", deviceUidFromDeviceInfo(msg.inner(Mrp.EXT_DEVICE_INFO)))
        assertEquals("DEV-UID", deviceUidFromDeviceInfo(ProtoMessage.parse(ProtoWriter().string(19, "DEV-UID").toByteArray())))
        assertNull(deviceUidFromDeviceInfo(ProtoMessage.parse(ProtoWriter().string(2, "name").toByteArray())))
        assertNull(deviceUidFromDeviceInfo(null))
    }
}
