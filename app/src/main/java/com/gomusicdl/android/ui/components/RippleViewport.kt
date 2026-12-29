package com.gomusicdl.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.gomusicdl.android.model.WaveformStyle
import com.gomusicdl.android.player.WaveformFrame
import java.util.Locale
import kotlin.math.roundToInt

private val cameraSaver = listSaver<RippleCamera, Float>(
    save = { listOf(it.azimuth, it.elevation, it.zoom) },
    restore = { RippleCamera(it[0], it[1], it[2]) },
)

private val glass = Color(0xA6102144)

@Composable
internal fun RippleViewport(style: WaveformStyle, frame: WaveformFrame, expanded: Boolean) {
    var camera by rememberSaveable(stateSaver = cameraSaver) { mutableStateOf(RippleCamera()) }
    var fallback by remember { mutableStateOf(false) }
    val dark = MaterialTheme.colorScheme.surface.luminance() < .4f
    val colors = remember(style, dark) { waterColors(style, dark) }
    Box(Modifier.fillMaxSize().background(colors.surface)) {
        if (fallback) {
            RipplePlot(style, frame, Modifier.fillMaxSize())
        } else {
            AndroidView(
                factory = { context -> RippleTextureView(context) { fallback = true } },
                onReset = null,
                onRelease = { it.release() },
                update = { it.submit(RippleScene(frame, camera, colors)) },
                modifier = Modifier.fillMaxSize(),
            )
            // Share one surface and camera across both sizes. A tap still toggles
            // the parent; dragging or pinching consumes the gesture instead.
            Box(Modifier.matchParentSize().pointerInput(Unit) {
                detectTransformGestures { _, pan, scale, rotation ->
                    val tiltSpan = maxOf(size.height.toFloat(), size.width * .55f)
                    camera = camera.move(pan.x / size.width, pan.y / tiltSpan, scale, rotation)
                }
            }.semantics {
                customActions = listOf(
                    CustomAccessibilityAction("向左旋转") { camera = camera.move(-.15f, 0f, 1f); true },
                    CustomAccessibilityAction("向右旋转") { camera = camera.move(.15f, 0f, 1f); true },
                    CustomAccessibilityAction("抬高视角") { camera = camera.move(0f, .12f, 1f); true },
                    CustomAccessibilityAction("降低视角") { camera = camera.move(0f, -.12f, 1f); true },
                    CustomAccessibilityAction("放大水面") { camera = camera.move(0f, 0f, 1.25f); true },
                    CustomAccessibilityAction("缩小水面") { camera = camera.move(0f, 0f, .8f); true },
                )
            })
        }
        if (!expanded) {
            Text(if (fallback) "兼容模式" else "3D", color = Color.White,
                style = MaterialTheme.typography.labelSmall, maxLines = 1,
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                    .background(glass, CircleShape).padding(horizontal = 8.dp, vertical = 3.dp))
            Icon(Icons.Default.OpenInFull, null, tint = Color.White,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                    .background(glass, CircleShape).padding(5.dp).size(14.dp))
            return@Box
        }
        val info = remember(camera, fallback) {
            when {
                fallback -> "俯视 · 兼容模式"
                camera == RippleCamera() -> "3D  ·  拖动旋转  双指缩放"
                else -> String.format(Locale.ROOT, "3D  ·  %d° / %d°  ·  %.1f×",
                    camera.azimuth.roundToInt() % 360, camera.elevation.roundToInt(), camera.zoom)
            }
        }
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(info, color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                modifier = Modifier.weight(1f, fill = false).background(glass, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .semantics { stateDescription = info })
            Icon(Icons.Default.CloseFullscreen, null,
                Modifier.background(glass, CircleShape).padding(8.dp).size(16.dp), tint = Color.White)
        }
        if (!fallback) {
            Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val overhead = camera.elevation >= 89.5f
                ViewButton(if (overhead) "斜视" else "俯视", Icons.Default.Visibility) {
                    camera = camera.copy(elevation = if (overhead) RippleCamera().elevation else 90f)
                }
                ViewButton("复位", Icons.Default.RestartAlt) { camera = RippleCamera() }
            }
        }
    }
}

@Composable
private fun ViewButton(label: String, icon: ImageVector, action: () -> Unit) {
    Row(
        Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = action)
            .padding(vertical = 7.dp).background(glass, CircleShape)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = Color.White)
        Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}
