package com.altnautica.gcs.core.skills.spec

import com.altnautica.gcs.core.skills.input.rc.RcConditioning
import com.altnautica.gcs.core.skills.input.rc.RcSettings
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** `rc-transmitter.json`: an EdgeTX/OpenTX radio in USB Joystick mode as a controller. */
@Serializable
data class RcSpec(
    val v: Int,
    val identity: RcIdentitySpec,
    val channels: RcChannelsSpec,
    val conditioning: RcConditioning,
    @SerialName("switch_channel_min") val switchChannelMin: Int,
    @SerialName("switch_channel_max") val switchChannelMax: Int,
    val defaults: RcSettings,
)

@Serializable
data class RcIdentitySpec(
    @SerialName("usb_vendor") val usbVendor: Int,
    @SerialName("usb_product") val usbProduct: Int,
    @SerialName("web_id_pattern") val webIdPattern: String,
    @SerialName("name_pattern") val namePattern: String,
)

/** Where each channel arrives per platform; only the Android names are read here. */
@Serializable
data class RcChannelsSpec(val android: RcAndroidChannelsSpec)

/** Android `MotionEvent` axis names for CH1..CH8 and `KeyEvent` key names for CH9 onward. */
@Serializable
data class RcAndroidChannelsSpec(val axes: List<String>, val buttons: List<String>)
