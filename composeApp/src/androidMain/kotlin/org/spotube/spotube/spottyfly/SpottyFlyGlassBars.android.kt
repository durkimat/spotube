/*
 * SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.
 */

package org.spotube.spotube.spottyfly

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

@Composable
internal actual fun Modifier.glassBars(
    levels: FloatArray,
    peaks: FloatArray,
    tick: () -> Long,
    accent: Color,
    bend: Float,
): Modifier? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    return glassBarsLayer(levels, peaks, tick, accent, bend)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Modifier.glassBarsLayer(
    levels: FloatArray,
    peaks: FloatArray,
    tick: () -> Long,
    accent: Color,
    bend: Float,
): Modifier {
    val shader = remember { RuntimeShader(SHADER) }
    return graphicsLayer {
        tick() // A new effect each frame, or the changed values aren't drawn.
        if (size.width <= 0f || size.height <= 0f) return@graphicsLayer
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("levels", levels)
        shader.setFloatUniform("peaks", peaks)
        shader.setFloatUniform("accent", accent.red, accent.green, accent.blue)
        shader.setFloatUniform("bend", bend)
        shader.setFloatUniform("dp", 1.dp.toPx())
        renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "picture").asComposeRenderEffect()
        clip = true
    }
}

// The number of bars is written into the shader, as its arrays and loop need a fixed length.
private val SHADER = """
uniform shader picture;
uniform float2 size;
uniform float levels[${SpottyFlySpectrum.BARS}];
uniform float peaks[${SpottyFlySpectrum.BARS}];
uniform float3 accent;
uniform float bend;
uniform float dp;

// Distance to the edge of a rounded box: negative inside.
float box(float2 p, float2 half_, float r) {
    float2 q = abs(p) - half_ + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

half4 look(float2 at) {
    return picture.eval(clamp(at, float2(0.5), size - 0.5));
}

half4 main(float2 at) {
    float slot = size.x / ${SpottyFlySpectrum.BARS}.0;
    float width = slot * 0.74;
    float radius = width * 0.5;
    float which = floor(at.x / slot);
    float level = 0.0;
    float peak = 0.0;
    for (int i = 0; i < ${SpottyFlySpectrum.BARS}; i++) {
        if (float(i) == which) {
            level = levels[i];
            peak = peaks[i];
        }
    }
    float inset = 10.0 * dp;
    float room = size.y - 2.0 * inset;
    float height = max(width, level * room);
    float2 half_ = float2(radius, height * 0.5);
    float2 p = at - float2((which + 0.5) * slot, size.y - inset - half_.y);
    float d = box(p, half_, radius);

    // Outside the glass the picture is dimmed, and darker again close to a bar: its shadow.
    half4 here = look(at);
    half3 colour = here.rgb * 0.55;
    colour *= 1.0 - 0.3 * (1.0 - smoothstep(0.0, 6.0 * dp, box(p - float2(2.0, 3.0) * dp, half_, radius)));

    float inside = clamp(0.5 - d, 0.0, 1.0);
    if (inside > 0.0) {
        float2 e = float2(1.0, 0.0);
        float2 out_ = float2(
            box(p + e.xy, half_, radius) - box(p - e.xy, half_, radius),
            box(p + e.yx, half_, radius) - box(p - e.yx, half_, radius));
        out_ /= max(length(out_), 0.001);
        // 1 at the rim, 0 along the middle: the rim bends most, like the side of a rod.
        float rim = 1.0 - clamp(-d / radius, 0.0, 1.0);
        float2 shift = -out_ * rim * rim * width * (0.4 + 1.8 * bend);
        // The middle magnifies a little, and the colours part slightly, as they do through glass.
        float2 from = at + shift - float2(p.x * 0.3 * bend, 0.0);
        float2 split = shift * 0.12 * bend;
        half3 glass = half3(look(from + split).r, look(from).g, look(from - split).b);
        glass = mix(glass * 1.04, half3(accent), 0.2 + 0.16 * rim);
        float facing = dot(out_, normalize(float2(-0.8, -0.6)));
        float edge = smoothstep(0.74, 1.0, rim);
        glass += edge * (0.6 * max(facing, 0.0) + 0.3 * max(-facing, 0.0) + 0.06);
        // A streak of light down the left of the rod.
        glass += 0.18 * (1.0 - smoothstep(0.0, 0.12, abs(p.x / radius + 0.45)))
            * (1.0 - smoothstep(half_.y - radius, half_.y, abs(p.y)));
        colour = mix(colour, glass, inside);
    }

    // The falling cap above each bar.
    float top = size.y - inset - max(width, peak * room) - 5.0 * dp;
    float cap = box(at - float2((which + 0.5) * slot, top), float2(radius, 1.5 * dp), 1.5 * dp);
    colour = mix(colour, mix(half3(accent), half3(1.0), 0.35), clamp(0.5 - cap, 0.0, 1.0) * 0.9);
    // Nothing is painted outside the picture's own rounded corners.
    return half4(colour * here.a, here.a);
}
"""
