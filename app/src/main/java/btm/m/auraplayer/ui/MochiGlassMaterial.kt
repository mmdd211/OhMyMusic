// SPDX-License-Identifier: AGPL-3.0-or-later
@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package btm.m.auraplayer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.RoundedRectangularShape
import top.yukonga.miuix.kmp.blur.Backdrop as MiuixBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.theme.MiuixTheme
import ui.feice.mochi.effect.glass.engine.LiquidFrame
import ui.feice.mochi.effect.glass.engine.LiquidLook
import ui.feice.mochi.effect.glass.engine.LiquidShape
import ui.feice.mochi.effect.glass.engine.liquidNode
import ui.feice.mochi.effect.glass.engine.liquidRecipe
import ui.feice.mochi.theme.MochiGlassStyle
import kotlin.math.ceil

@Composable
internal fun NavigationBlurredBackdrop(
    backdrop: Backdrop,
    blurPercent: Int,
    width: Dp,
    height: Dp,
    modifier: Modifier,
): Backdrop {
    if (blurPercent <= 0) return backdrop
    val blurredPage = rememberLayerBackdrop()
    // Leave space for the V27 lens to sample beyond the surface bounds.
    val samplePadding = height + 8.dp
    Box(
        modifier.size(width, height)
            .wrapContentSize(unbounded = true)
            .requiredSize(width + samplePadding * 2, height + samplePadding * 2)
            .alpha(0f)
            .layerBackdrop(blurredPage)
            .textureBlur(
                backdrop = rememberMiuixBackdropSource(backdrop),
                shape = RectangleShape,
                blurRadius = 4.2f * blurPercent / 100f,
                noiseCoefficient = 0f,
            ),
    )
    return blurredPage
}

@Composable
internal fun Modifier.drawLiquidGlassBackdrop(
    backdrop: Backdrop,
    shape: () -> Shape,
    effects: BackdropEffectScope.() -> Unit,
    highlight: (() -> Highlight?)? = { Highlight.Default },
    shadow: (() -> Shadow?)? = { Shadow.Default },
    innerShadow: (() -> InnerShadow?)? = null,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
    exportedBackdrop: LayerBackdrop? = null,
    exportedMochiLayer: GraphicsLayer? = null,
    onDrawSurface: (DrawScope.() -> Unit)? = null,
    foregroundBackdrop: Backdrop? = null,
    useMochi: Boolean = true,
    thick: Boolean = false,
    glassAlpha: Float = 1f,
    followAppGlassMaterial: Boolean = true,
): Modifier {
    if (followAppGlassMaterial && usesSoftGlass()) {
        return softGlassSurface(
            backdrop, shape(), thick = thick, alpha = glassAlpha, highlight = highlight != null,
            shadow = shadow, layerBlock = layerBlock, onDrawSurface = onDrawSurface,
        )
    }
    if (useMochi && usesMochiGlass(followAppGlassMaterial)) {
        return mochiGlassBackdrop(
            backdrop, shape(), thick = thick, alpha = glassAlpha,
            shadowAlpha = { shadow?.invoke()?.alpha ?: 0f },
            layerBlock = layerBlock, onDrawSurface = onDrawSurface,
            exportedBackdrop = exportedBackdrop, exportedLayer = exportedMochiLayer,
            foregroundBackdrop = foregroundBackdrop,
        )
    }
    return drawBackdrop(
        backdrop = backdrop, shape = shape, effects = effects, highlight = highlight, shadow = shadow,
        innerShadow = innerShadow, layerBlock = layerBlock, exportedBackdrop = exportedBackdrop,
        onDrawSurface = onDrawSurface,
    )
}

/** Mochi 0.3.0 exposes its renderer through Box-based components. Its draw node also
 * accepts Aura's existing backdrop sources, so the same shader can render inside a modifier.
 */
@Composable
internal fun Modifier.mochiGlassBackdrop(
    backdrop: Backdrop,
    shape: Shape,
    thick: Boolean = false,
    alpha: Float = 1f,
    tint: Color? = null,
    dark: Boolean = MiuixTheme.colorScheme.surface.luminance() < .5f,
    shadowAlpha: () -> Float = { 0f },
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
    onDrawSurface: (DrawScope.() -> Unit)? = null,
    exportedBackdrop: LayerBackdrop? = null,
    exportedLayer: GraphicsLayer? = null,
    foregroundBackdrop: Backdrop? = null,
): Modifier {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val style = if (thick) MochiGlassStyle.Thick else MochiGlassStyle.Regular
    val look = remember(thick, dark, tint) {
        LiquidLook(style, dark, tint, adaptive = false)
    }
    val foreground = rememberGraphicsLayer()
    val foregroundCoordinates = if (foregroundBackdrop != null) {
        remember { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }
    } else null
    val source = remember(backdrop, layerBlock) {
        if (layerBlock == null) backdrop else object : Backdrop {
            private val surfaceTransform = layerBlock

            override val isCoordinatesDependent: Boolean get() = backdrop.isCoordinatesDependent

            override fun DrawScope.drawBackdrop(
                density: Density,
                coordinates: LayoutCoordinates?,
                layerBlock: (GraphicsLayerScope.() -> Unit)?,
            ) {
                with(backdrop) { drawBackdrop(density, coordinates, layerBlock ?: surfaceTransform) }
            }
        }
    }

    val capture = if (exportedBackdrop != null && exportedLayer != null) Modifier.layerBackdrop(exportedBackdrop) else Modifier
    return this
        .then(if (layerBlock == null) Modifier else Modifier.graphicsLayer(layerBlock))
        .then(capture)
        .then(if (foregroundCoordinates != null) {
            Modifier.onGloballyPositioned { foregroundCoordinates.value = it }
        } else Modifier)
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val clipGlass = when (outline) {
                is Outline.Rectangle -> false
                is Outline.Rounded -> with(outline.roundRect) {
                    topLeftCornerRadius != topRightCornerRadius ||
                        topLeftCornerRadius != bottomLeftCornerRadius ||
                        topLeftCornerRadius != bottomRightCornerRadius
                }
                is Outline.Generic -> shape !is RoundedRectangularShape
            }
            val surfacePath = when (outline) {
                is Outline.Rectangle -> Path().apply { addRect(outline.rect) }
                is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
                is Outline.Generic -> outline.path
            }
            val shadowInset = if (exportedLayer == null) 0 else {
                val recipe = liquidRecipe(style, dark, (size.minDimension / density.density).coerceAtLeast(1f))
                ceil(recipe.reach * density.density).toInt()
            }
            onDrawWithContent {
                // Mochi draws after drawContent. Its child records only the foreground.
                val drawGlass: DrawScope.() -> Unit = {
                    if (clipGlass) clipPath(surfacePath) { this@onDrawWithContent.drawContent() }
                    else this@onDrawWithContent.drawContent()
                    if (onDrawSurface != null) clipPath(surfacePath) { onDrawSurface() }
                }
                if (exportedLayer != null) {
                    // Rasterize the bar once for both the screen and the selector's backdrop.
                    // The extra space keeps Mochi's shadow outside the bar bounds.
                    exportedLayer.compositingStrategy = CompositingStrategy.Offscreen
                    exportedLayer.topLeft = IntOffset(-shadowInset, -shadowInset)
                    val layerSize = IntSize(
                        size.width.toInt() + 2 * shadowInset,
                        size.height.toInt() + 2 * shadowInset,
                    )
                    exportedLayer.record(size = layerSize) {
                        translate(shadowInset.toFloat(), shadowInset.toFloat()) {
                            this@onDrawWithContent.drawGlass()
                        }
                    }
                    drawLayer(exportedLayer)
                } else drawGlass()
                if (size.width >= 1f && size.height >= 1f) clipPath(surfacePath) { drawLayer(foreground) }
                val coordinates = foregroundCoordinates?.value
                if (foregroundBackdrop != null && coordinates?.isAttached == true) {
                    clipPath(surfacePath) {
                        with(foregroundBackdrop) { drawBackdrop(this@onDrawWithContent, coordinates, layerBlock) }
                    }
                }
            }
        }
        .liquidNode(source, source, frame = { size, scale ->
            val radius = if (shape is RoundedRectangularShape) {
                val corners = shape.corners(size, direction, density)
                minOf(corners.topLeft, corners.topRight, corners.bottomLeft, corners.bottomRight)
            } else (shape.createOutline(size, direction, density) as? Outline.Rounded)?.roundRect?.let { rect ->
                minOf(rect.topLeftCornerRadius.x, rect.topRightCornerRadius.x,
                    rect.bottomLeftCornerRadius.x, rect.bottomRightCornerRadius.x)
            } ?: 0f
            val halfWidth = size.width / scale / 2f
            val halfHeight = size.height / scale / 2f
            LiquidFrame(
                look = look,
                shapes = listOf(
                    LiquidShape(
                        cx = halfWidth, cy = halfHeight, hw = halfWidth, hh = halfHeight,
                        r = (radius / scale).coerceIn(0f, minOf(halfWidth, halfHeight)),
                        k = 0f, w0 = halfWidth * 2f, h0 = halfHeight * 2f,
                    ),
                ),
                press = null,
                alpha = alpha,
                shadow = shadowAlpha(),
            )
        }, onAdapt = {})
        .drawWithContent {
            if (size.width >= 1f && size.height >= 1f) foreground.record { this@drawWithContent.drawContent() }
        }
}

@Composable
internal fun rememberKyantBackdropFromMiuix(backdrop: MiuixBackdrop): Backdrop = remember(backdrop) {
    object : Backdrop {
        override val isCoordinatesDependent: Boolean get() = backdrop.isCoordinatesDependent

        override fun DrawScope.drawBackdrop(
            density: Density,
            coordinates: LayoutCoordinates?,
            layerBlock: (GraphicsLayerScope.() -> Unit)?,
        ) {
            with(backdrop) { drawBackdrop(density, coordinates, layerBlock, downscaleFactor = 1f) }
        }
    }
}
