package com.gomusicdl.android.ui.components

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import com.gomusicdl.android.model.WaveformStyle
import com.gomusicdl.android.player.RippleField
import com.gomusicdl.android.player.WaveformFrame

internal data class WaterColors(val surface: Color, val depth: Color, val crest: Color, val accent: Color)

internal fun waterColors(style: WaveformStyle, dark: Boolean): WaterColors = when (style) {
    WaveformStyle.BLUE_WHITE -> if (dark) WaterColors(Color(0xff143d86), Color(0xff06122f), Color(0xffe6fbff), Color(0xff46bbff))
        else WaterColors(Color(0xffacd9ff), Color(0xff0945b9), Color.White, Color(0xff4da4ff))
    WaveformStyle.COLORFUL -> WaterColors(Color(0xff9e91f7), Color(0xff373088), Color(0xfffff1ec), Color(0xffff7bb1))
    WaveformStyle.FRESH -> WaterColors(Color(0xffa7f1e2), Color(0xff087680), Color.White, Color(0xff55c9ee))
    WaveformStyle.MINIMAL -> if (dark) WaterColors(Color(0xff313845), Color(0xff0d121e), Color.White, Color(0xff657791))
        else WaterColors(Color(0xffe3e7ee), Color(0xff485569), Color.White, Color(0xffb2bdcd))
    WaveformStyle.NATURE -> WaterColors(Color(0xff75bf9f), Color(0xff064d50), Color(0xfffffdd7), Color(0xffdce993))
    WaveformStyle.TECH -> WaterColors(Color(0xff101e4c), Color(0xff030626), Color(0xff73f9ff), Color(0xff7359ee))
}

@Composable
internal fun RipplePlot(style: WaveformStyle, frame: WaveformFrame, modifier: Modifier, swatch: Boolean = false) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .4f
    val colors = remember(style, dark) { waterColors(style, dark) }
    val field = remember { RippleField() }
    val painter = remember(swatch) {
        if (!swatch && Build.VERSION.SDK_INT >= 33) runCatching { WaterShader() }.getOrNull() else null
    }
    Canvas(modifier.clip(RoundedCornerShape(if (swatch) 12.dp else 22.dp))) {
        if (size.minDimension < 2f) return@Canvas
        field.update(frame)
        if (Build.VERSION.SDK_INT >= 33 && painter != null && drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
            painter.draw(this, field, colors)
        } else {
            drawWaveFronts(field, colors)
        }
    }
}

// Same acoustic wave fronts on older devices, software canvases and the small style swatches.
private fun DrawScope.drawWaveFronts(field: RippleField, colors: WaterColors) {
    val unit = size.minDimension * .5f
    val glint = Offset(size.width * .28f, size.height * .18f)
    drawRect(Brush.radialGradient(
        listOf(lerp(colors.surface, colors.crest, .35f), colors.surface, lerp(colors.surface, colors.depth, .38f)),
        glint, size.maxDimension,
    ))
    val light = Brush.sweepGradient(listOf(colors.depth, colors.crest, colors.accent, colors.crest, colors.depth), center)
    for (i in field.radii.indices) {
        val power = field.forces[i]
        if (power <= 0f) continue
        val radius = field.radii[i] * unit
        val band = unit * (.022f + power * .034f)
        for (j in 0..1) {
            val r = radius - j * unit * .12f
            if (r <= band) continue
            val alpha = minOf(1f, power * 1.6f) * (if (j == 0) 1f else .42f)
            drawCircle(colors.depth, r, alpha = alpha * .28f, style = Stroke(band * 2.8f))
            drawCircle(colors.depth, r - band * .56f, alpha = alpha * .6f, style = Stroke(band * .85f))
            drawCircle(light, r, alpha = alpha, style = Stroke(band))
            drawCircle(colors.crest, r + band * .46f, alpha = alpha, style = Stroke(band * .4f))
        }
    }
    if (field.impact > 0) {
        val r = unit * (.026f + field.impact * .089f)
        drawCircle(Brush.radialGradient(listOf(colors.crest, colors.accent, colors.depth), center - Offset(r * .2f, r * .2f), r),
            r, alpha = (field.impact * 2f).coerceAtMost(1f))
    }
}

/** A height-field viewed from directly above. Lighting comes from the slope of the
 * superposed wave fronts, with no independent timer driving the water. */
@RequiresApi(33)
private class WaterShader {
    private val shader = RuntimeShader(SHADER)
    private val paint = android.graphics.Paint().apply { this.shader = this@WaterShader.shader }
    private fun color(key: String, c: Color) = shader.setFloatUniform(key, c.red, c.green, c.blue)
    private fun waves(key: String, v: FloatArray, i: Int) = shader.setFloatUniform(key, v[i], v[i+1], v[i+2], v[i+3])

    fun draw(scope: DrawScope, field: RippleField, colors: WaterColors) {
        val size = scope.size
        shader.setFloatUniform("resolution", size.width, size.height)
        shader.setFloatUniform("impact", field.impact)
        color("surface", colors.surface)
        color("deep", colors.depth)
        color("crest", colors.crest)
        color("accent", colors.accent)
        waves("radius0", field.radii, 0)
        waves("radius1", field.radii, 4)
        waves("energy0", field.forces, 0)
        waves("energy1", field.forces, 4)
        scope.drawContext.canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint)
    }

    companion object {
        private const val SHADER = """
            uniform float2 resolution;
            uniform float4 radius0, radius1, energy0, energy1;
            uniform float3 surface, deep, crest, accent;
            uniform float impact;

            // Signed derivative of a crest with a shallower trailing trough.
            float slope(float r, float4 radii, float4 amplitudes) {
                float4 d = (r - radii) * 28.0;
                float4 w = 1.0 / (1.0 + d*d);
                float4 trail = d + 2.8;
                float4 t = 1.0 / (1.0 + trail*trail);
                return dot(amplitudes, (d*w*w - 0.48*trail*t*t)*4.35);
            }

            half4 main(float2 p) {
                float2 uv = p / resolution;
                float2 q = (p * 2.0 - resolution) / min(resolution.x, resolution.y);
                float r = length(q);
                float2 dir = q / max(r, 0.001);
                float distortion = 0.009*sin(q.x*10.0 + q.y*3.0) * sin(q.y*12.0-q.x*2.0);
                float dist = r + distortion * min(r, 1.0);
                float s = slope(dist, radius0, energy0) + slope(dist, radius1, energy1);
                float dip = r / (0.035 + 0.10*impact);
                s = s * smoothstep(0.0, 0.06, r) - 3.0 * impact * dip / (1.0+dip*dip*dip*dip);
                float3 n = normalize(float3(dir*s, 1.0));
                float2 refracted = uv + n.xy*0.19;
                float sun = clamp(1.04 - dot(refracted,float2(0.32,0.78)),0.0,1.0);
                float hue = smoothstep(0.14,1.12,refracted.x + 0.35*refracted.y);
                float3 water = mix(surface,accent,0.44*hue);
                water = mix(water,deep,clamp(0.10 + 0.32*refracted.y - sun*0.30,0.0,0.70));
                // Soft skylight reflected in the water, displaced only by passing ripples.
                float sky = refracted.x + 0.58 * refracted.y;
                float band = (sky - 0.42) * 7.0;
                water = mix(water,crest,0.26*sun*sun + 0.15/(1.0+band*band));
                float a = dot(n.xy,float2(-0.48,-0.88));
                float v = length(n.xy);
                water = mix(water,deep,clamp(0.57*v - a*0.49,0.0,0.84));
                float rim = smoothstep(0.25,0.97,v + a*0.53);
                float glint = pow(max(0.0,dot(n,float3(-0.19,-0.34,0.921))),68.0);
                float reflected = pow(max(0.0,dot(n,float3(0.37,0.29,0.882))),56.0);
                water = mix(water,crest,clamp(rim*0.64 + glint*0.68 + reflected*0.60,0.0,1.0));
                return half4(water,1.0);
            }
        """
    }
}
