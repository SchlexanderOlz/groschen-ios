package org.groschen.app.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Size of a Material icon in dp and in the viewport. */
internal const val MATERIAL_ICON_SIZE = 24f

/** Builds a Material icon: 24 dp, 24 x 24 viewport, black fill (the tint comes from the `Icon`). */
internal fun materialIcon(
    name: String,
    autoMirror: Boolean = false,
    block: ImageVector.Builder.() -> Unit,
): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = MATERIAL_ICON_SIZE.dp,
    defaultHeight = MATERIAL_ICON_SIZE.dp,
    viewportWidth = MATERIAL_ICON_SIZE,
    viewportHeight = MATERIAL_ICON_SIZE,
    autoMirror = autoMirror,
).apply(block).build()

/** One filled path of a Material icon. */
internal inline fun ImageVector.Builder.materialPath(
    fillAlpha: Float = 1f,
    strokeAlpha: Float = 1f,
    pathFillType: PathFillType = PathFillType.NonZero,
    pathBuilder: PathBuilder.() -> Unit,
): ImageVector.Builder = path(
    fill = SolidColor(Color.Black),
    fillAlpha = fillAlpha,
    stroke = null,
    strokeAlpha = strokeAlpha,
    strokeLineWidth = 1f,
    pathFillType = pathFillType,
    pathBuilder = pathBuilder,
)
