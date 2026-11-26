package local.solwatch.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import local.solwatch.app.service.Graph
import local.solwatch.app.watch.GameLogo
import local.solwatch.app.watch.Logo

/**
 * The sender's logo before a chat line, when the game's feed gave one for that company (the app reads the company list once,
 * when someone it has not seen talks). Draws nothing for any other alert, or for a company without a logo.
 */
@Composable
fun ChatLogo(alertTitle: String) {
    val name = GameLogo.chatCompany(alertTitle) ?: return
    val codes by Graph.otherLogos
    val code = codes[name]?.takeIf { it.isNotEmpty() } ?: return
    val bitmap = remember(code) { bitmapOf(code) } ?: return
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = "$name logo",
        filterQuality = FilterQuality.None,
        contentScale = ContentScale.Fit,
        modifier = Modifier.size(36.dp).clip(RoundedCornerShape(6.dp)),
    )
}

/** True for an alliance chat alert (its title starts "Alliance chat: "). */
internal fun isAllianceChatTitle(title: String): Boolean = title.startsWith("Alliance chat: ")

/**
 * For the Watch page: the sender's logo and, for alliance chat, our alliance's logo next to it, so an alliance message is not
 * mistaken for global chat. Draws nothing for any other alert.
 */
@Composable
fun ChatLogos(alertTitle: String) {
    ChatLogo(alertTitle)
    if (isAllianceChatTitle(alertTitle)) LogoImage(local.solwatch.app.service.Logos.ALLIANCE, 36.dp)
}

/** A saved game logo as a bitmap, enlarged by a whole number so the pixel art stays sharp. */
private fun bitmapOf(code: String): Bitmap? {
    val logo = Logo.decode(code) ?: return null
    val b = Bitmap.createBitmap(logo.pixels(), logo.size, logo.size, Bitmap.Config.ARGB_8888)
    val factor = if (logo.size in 1..63) 64 / logo.size else 1
    return if (factor > 1) Bitmap.createScaledBitmap(b, b.width * factor, b.height * factor, false) else b
}
