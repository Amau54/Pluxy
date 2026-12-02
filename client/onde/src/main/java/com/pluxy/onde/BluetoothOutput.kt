package com.pluxy.onde

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

internal fun AudioManager.bluetoothMediaOutputs(): List<AudioDeviceInfo> {
    val outputs = if (Build.VERSION.SDK_INT >= 33) {
        runCatching { getAudioDevicesForAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()) }
            .getOrDefault(emptyList())
    } else {
        @Suppress("DEPRECATION")
        if (isBluetoothA2dpOn) getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() else emptyList()
    }
    return outputs.filter {
        it.type in setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_BLE_BROADCAST, AudioDeviceInfo.TYPE_HEARING_AID)
    }
}
