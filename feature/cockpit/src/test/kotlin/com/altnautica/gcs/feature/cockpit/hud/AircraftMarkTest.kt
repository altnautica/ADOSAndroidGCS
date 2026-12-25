package com.altnautica.gcs.feature.cockpit.hud

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.altnautica.gcs.core.designsystem.tokens.AdosCockpitColors
import com.altnautica.gcs.core.model.MoverKind
import com.altnautica.gcs.core.model.MoverSource
import com.altnautica.gcs.core.model.TrackedMover
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A swarm aircraft's mark on the minimap: a diamond in the swarm hue. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class AircraftMarkTest {
    @Test
    fun `an aircraft is a diamond in the swarm hue`() {
        val image = ImageBitmap(200, 200)
        val painter = MoverPainter()
        // Marker half-width 40 px at this density; the diamond reaches 48 px along each axis.
        CanvasDrawScope().draw(Density(10f), LayoutDirection.Ltr, Canvas(image), Size(200f, 200f)) {
            with(painter) { mover(TrackedMover(1, MoverKind.Aircraft, MoverSource.Swarm, 0f, 0f, 0f, 0f, 0.1f, 0), Offset(100f, 100f), 10f) }
        }
        val swarm = AdosCockpitColors.StateSwarm.toArgb()
        val px = image.asAndroidBitmap()
        assertEquals(swarm, px.getPixel(100, 100))
        for ((x, y) in listOf(100 to 60, 140 to 100, 100 to 140, 60 to 100)) assertEquals("point $x,$y", swarm, px.getPixel(x, y))
        // The corners a square or a disc would fill stay clear.
        for ((x, y) in listOf(135 to 135, 65 to 65, 135 to 65, 65 to 135)) assertNotEquals("corner $x,$y", swarm, px.getPixel(x, y))
    }
}
