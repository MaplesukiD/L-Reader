package com.github.maplesukid.lreader.feature.reader.background

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale


/**
 * 阅读背景统一层（三层正交）：
 * 1) 底色；2) 自定义背景图 + 透明度；3) 纸质纹理 + 独立透明度。
 */
@Composable
fun ReaderBackgroundSurface(
    bgColor: Color,
    bgTexture: Int,
    textureAlpha: Float,
    bgBitmap: ImageBitmap?,
    bgAlpha: Float,
    isNight: Boolean,
    modifier: Modifier = Modifier,
) {
    val paperGrainTile = remember(bgTexture, isNight) {
        if (bgTexture != 2) {
            null
        } else {
            val size = 128
            val pixels = IntArray(size * size)
            var seed = if (isNight) 0x5A17C931 else 0x3B91E4A7
            val inkRgb = if (isNight) 0x00FFFFFF else 0x00524330
            for (i in pixels.indices) {
                seed = seed * 1664525 + 1013904223
                val rnd = (seed ushr 24) and 0xFF
                val a = when {
                    rnd < 22 -> (22 - rnd)
                    rnd > 236 -> (rnd - 236)
                    else -> 0
                }
                pixels[i] = (a shl 24) or inkRgb
            }
            android.graphics.Bitmap
                .createBitmap(pixels, size, size, android.graphics.Bitmap.Config.ARGB_8888)
                .asImageBitmap()
        }
    }

    Box(modifier.fillMaxSize().background(bgColor)) {
        if (bgBitmap != null) {
            Image(
                bitmap = bgBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = bgAlpha.coerceIn(0.05f, 0.95f),
                modifier = Modifier.fillMaxSize(),
            )
            val veilAlpha = ((1f - bgAlpha) * 0.45f).coerceIn(0.08f, 0.55f)
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        if (isNight) Color.Black.copy(alpha = (veilAlpha + 0.25f).coerceAtMost(0.72f))
                        else bgColor.copy(alpha = veilAlpha),
                    ),
            )
        }
        if (bgTexture > 0) {
            val strength = textureAlpha.coerceIn(0.05f, 1f)
            if (paperGrainTile != null) {
                val brush = remember(paperGrainTile) {
                    ShaderBrush(ImageShader(paperGrainTile, TileMode.Repeated, TileMode.Repeated))
                }
                Box(Modifier.fillMaxSize().background(brush, alpha = strength))
            }
            Canvas(Modifier.fillMaxSize()) {
                val centerHighlight = if (isNight) Color.White.copy(alpha = 0.04f * strength)
                else Color.White.copy(alpha = 0.28f * strength)
                val edgeShade = if (isNight) Color.Black.copy(alpha = 0.28f * strength)
                else Color(0xFF4A3D2C).copy(alpha = 0.11f * strength)
                drawRect(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to centerHighlight,
                            0.58f to Color.Transparent,
                            1.0f to edgeShade,
                        ),
                        center = Offset(size.width * 0.5f, size.height * 0.46f),
                        radius = maxOf(size.width, size.height) * 0.78f,
                    ),
                )
            }
        }
    }
}
