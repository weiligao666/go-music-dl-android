package com.gomusicdl.android.ui.components

import android.Manifest
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

enum class StartupPermissionStep {
    RUNTIME_PERMISSIONS,
    BATTERY_OPTIMIZATION,
    OVERLAY_PERMISSION,
    COMPLETED,
}

data class StartupPermissionStatus(
    val missingRuntimePermissions: List<String>,
    val ignoringBatteryOptimizations: Boolean,
    val overlayAllowed: Boolean,
)

object StartupPermissionPlanner {

    fun requiredRuntimePermissions(sdkInt: Int): List<String> = buildList {
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
            add(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
            if (sdkInt <= Build.VERSION_CODES.Q) {
                add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    fun missingRuntimePermissions(
        sdkInt: Int,
        isGranted: (String) -> Boolean,
    ): List<String> = requiredRuntimePermissions(sdkInt).filterNot(isGranted)

    fun nextStep(
        after: StartupPermissionStep?,
        status: StartupPermissionStatus,
    ): StartupPermissionStep = when (after) {
        null -> when {
            status.missingRuntimePermissions.isNotEmpty() -> StartupPermissionStep.RUNTIME_PERMISSIONS
            !status.ignoringBatteryOptimizations -> StartupPermissionStep.BATTERY_OPTIMIZATION
            !status.overlayAllowed -> StartupPermissionStep.OVERLAY_PERMISSION
            else -> StartupPermissionStep.COMPLETED
        }
        StartupPermissionStep.RUNTIME_PERMISSIONS -> when {
            !status.ignoringBatteryOptimizations -> StartupPermissionStep.BATTERY_OPTIMIZATION
            !status.overlayAllowed -> StartupPermissionStep.OVERLAY_PERMISSION
            else -> StartupPermissionStep.COMPLETED
        }
        StartupPermissionStep.BATTERY_OPTIMIZATION -> when {
            !status.overlayAllowed -> StartupPermissionStep.OVERLAY_PERMISSION
            else -> StartupPermissionStep.COMPLETED
        }
        StartupPermissionStep.OVERLAY_PERMISSION,
        StartupPermissionStep.COMPLETED -> StartupPermissionStep.COMPLETED
    }
}

/**
 * HyperOS-inspired bottom floating permission card for overlay (SYSTEM_ALERT_WINDOW),
 * which Android requires the user to toggle inside system settings.
 */
@Composable
fun OverlayPermissionBottomCard(
    appName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val cardBg = if (isDark) Color(0xFF1F2128) else Color(0xFFFFFFFF)
    val iconBoxBg = if (isDark) Color(0xFF2D303A) else Color(0xFFF0F1F4)
    val iconTint = if (isDark) Color(0xFFE5E7EB) else Color(0xFF1F2329)
    val titleColor = if (isDark) Color(0xFFF3F4F6) else Color(0xFF111827)
    val bodyColor = if (isDark) Color(0xFFA1A7B5) else Color(0xFF4B5563)
    val cancelBg = if (isDark) Color(0xFF2C2F38) else Color(0xFFF2F3F5)
    val cancelText = if (isDark) Color(0xFFE5E7EB) else Color(0xFF1F2329)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = cardBg,
                tonalElevation = 0.dp,
                shadowElevation = 18.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 14.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .background(iconBoxBg, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Layers,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(24.dp),
                        )
                    }

                    Spacer(Modifier.height(18.dp))

                    Text(
                        text = "允许“$appName”显示悬浮窗？",
                        fontSize = 20.sp,
                        lineHeight = 27.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = titleColor,
                        textAlign = TextAlign.Center,
                    )

                    Spacer(Modifier.height(12.dp))

                    Text(
                        text = "开启悬浮窗权限后，可在其他应用上方实时显示桌面歌词。点击「去开启」将直达系统悬浮窗开关。",
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                        color = bodyColor,
                        textAlign = TextAlign.Center,
                    )

                    Spacer(Modifier.height(24.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Button(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cancelBg,
                                contentColor = cancelText,
                            ),
                            elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp),
                        ) {
                            Text(
                                text = "暂不开启",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }

                        Button(
                            onClick = onConfirm,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp),
                        ) {
                            Text(
                                text = "去开启",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }
    }
}
