package com.airscroll.app.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.airscroll.app.service.AirScrollAccessibilityService

data class PermissionState(
    val hasCamera: Boolean = false,
    val hasAccessibility: Boolean = false,
    val hasOverlay: Boolean = false,
    val hasMicrophone: Boolean = false
) {
    val allGranted: Boolean
        get() = hasCamera && hasAccessibility && hasOverlay

    val canStartService: Boolean
        get() = hasCamera && hasAccessibility

    val canStartVoiceService: Boolean
        get() = hasMicrophone
}

object PermissionHelper {

    fun checkAll(context: Context): PermissionState = PermissionState(
        hasCamera = hasCameraPermission(context),
        hasAccessibility = isAccessibilityServiceEnabled(context),
        hasOverlay = hasOverlayPermission(context),
        hasMicrophone = hasMicrophonePermission(context)
    )

    fun hasCameraPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

    fun hasMicrophonePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getInt(
            context.contentResolver,
            Settings.Secure.ACCESSIBILITY_ENABLED,
            0
        ) == 1
        if (!enabled) return false

        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()

        val expectedComponent = ComponentName(context, AirScrollAccessibilityService::class.java)
        return enabledServices
            .split(':')
            .asSequence()
            .mapNotNull { ComponentName.unflattenFromString(it) }
            .any { it == expectedComponent }
    }

    fun hasOverlayPermission(context: Context): Boolean =
        Settings.canDrawOverlays(context)

    fun openAppSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun openOverlaySettings(context: Context) {
        val overlayIntent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        runCatching { context.startActivity(overlayIntent) }
            .onFailure { openAppSettings(context) }
    }
}
