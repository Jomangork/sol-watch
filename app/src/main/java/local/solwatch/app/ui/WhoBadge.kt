package local.solwatch.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import local.solwatch.app.watch.GameLogo
import local.solwatch.app.watch.WhoBadgeRules

private val LOGO_DISC = Color(0xFF0B0F1A)

/**
 * d38: who a line is about. A company shows its logo (the game's pixel art, kept sharp, not in a circle);
 * with no logo, a plain circle in its colour; with neither, a grey circle with a question mark. A colour too close to the page
 * (white on the light theme, near-black on the dark one) gets a thin outline so it never disappears.
 * [colorHex] is the game's "#rrggbb"; [logoCode] a saved logo string ("GAME:..."); both may be null.
 */
@Composable
fun WhoBadge(name: String, colorHex: String?, logoCode: String?, size: Dp = 28.dp) {
    val page = MaterialTheme.colorScheme.background.luminance().toDouble()
    val colour = WhoBadgeRules.parseColor(colorHex)
    val c = colour?.let { Color(it) }
    val ring = colour != null && WhoBadgeRules.needsRing(colour, page)
    val edge = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
    val bitmap = remember(logoCode) {
        GameLogo.decode(logoCode)?.let { Bitmap.createBitmap(it.pixels(), it.size, it.size, Bitmap.Config.ARGB_8888) }
    }
    val base = Modifier.size(size).clip(CircleShape)
    when {
        // the owner (d40): a logo is drawn as it is, square, with no circle or ring. The game draws logos for a dark background (white
        // letters on transparent), so on the light theme only, a small dark tile sits behind it so the letters do not vanish.
        bitmap != null -> {
            val light = page >= 0.5
            Box(
                Modifier.size(size).let { if (light) it.background(LOGO_DISC) else it }, // square corners: rounding hides pixels of the logo
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = bitmap.asImageBitmap(), contentDescription = name, filterQuality = FilterQuality.None, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        c != null -> Box(base.background(c).let { if (ring) it.border(1.dp, edge, CircleShape) else it }) {}
        else -> Box(base.background(MaterialTheme.colorScheme.surfaceVariant).border(1.dp, edge, CircleShape), contentAlignment = Alignment.Center) {
            Text(WhoBadgeRules.UNKNOWN, fontSize = (size.value * 0.5f).sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
