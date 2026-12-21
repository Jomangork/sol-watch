package local.solwatch.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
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
fun ChatLogo(alertTitle: String, size: androidx.compose.ui.unit.Dp = 36.dp) {
    val name = GameLogo.chatCompany(alertTitle) ?: return
    val codes by Graph.otherLogos
    val colours by Graph.otherColors
    // d39: the who badge: logo if the game gave one, else a circle in the company colour, else a question mark
    WhoBadge(name, colours[name], codes[name]?.takeIf { it.isNotEmpty() }, size)
}

/**
 * d40: the badge for any alert: the company or faction it names (its `who`), else, for a chat line, the sender.
 * Draws nothing for an alert that names no one.
 */
@Composable
fun AlertBadge(alert: local.solwatch.app.watch.Alert, size: androidx.compose.ui.unit.Dp = 36.dp) {
    val refs = local.solwatch.app.watch.Who.parseAll(alert.who)
    when {
        refs.isEmpty() -> ChatLogo(alert.title, size)
        refs.size == 1 -> OneBadge(refs[0], size)
        else -> {
            // d41: a fight shows both sides, the first (attacker) top left and the second (defender) bottom right, overlapping a little
            val part = size * 0.68f
            androidx.compose.foundation.layout.Box(Modifier.size(size)) {
                androidx.compose.foundation.layout.Box(Modifier.align(Alignment.TopStart)) { OneBadge(refs[0], part) }
                androidx.compose.foundation.layout.Box(Modifier.align(Alignment.BottomEnd)) { OneBadge(refs[1], part) }
            }
        }
    }
}

@Composable
internal fun OneBadge(ref: local.solwatch.app.watch.Who.Ref, size: androidx.compose.ui.unit.Dp) {
    when (ref) {
        // d44: the UEG Navy is the UEG faction's own fleet: it wears the faction icon (player navies wear their alliance logo, saved under "[TAG] Navy")
        is local.solwatch.app.watch.Who.Ref.Company -> if (EMBLEMS[ref.name] != null) EmblemBadge(EMBLEMS.getValue(ref.name), ref.name, size) else if (ref.name in Graph.pirates.value) SkullBadge(Graph.otherColors.value[ref.name], ref.name, size) else if (FACTION_NAVIES[ref.name] != null) FactionBadge(FACTION_NAVIES.getValue(ref.name), FACTION_NAVIES.getValue(ref.name).take(3).uppercase(), size) else {
            val codes by Graph.otherLogos
            val colours by Graph.otherColors
            WhoBadge(ref.name, colours[ref.name], codes[ref.name]?.takeIf { it.isNotEmpty() }, size)
        }
        is local.solwatch.app.watch.Who.Ref.Faction -> FactionBadge(ref.id, ref.id.take(3).uppercase(), size)
    }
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

/** d47: companies the game draws with a full emblem of its own (the client's FactionBadge script). Only The Ashen Fleet is a company in the API; the other six emblems (see [EMBLEM_ICONS]) belong to hidden groups. */
private val EMBLEMS = local.solwatch.app.watch.BandBadge.DRAWN

/** d47: the seven full emblems taken from the game client (design/faction-emblems/), as vector icons. */
val EMBLEM_ICONS = mapOf(
    "ashen" to local.solwatch.app.R.drawable.ic_emblem_ashen, "undertow" to local.solwatch.app.R.drawable.ic_emblem_undertow,
    "velvet" to local.solwatch.app.R.drawable.ic_emblem_velvet, "halberd" to local.solwatch.app.R.drawable.ic_emblem_halberd,
    "ostrander" to local.solwatch.app.R.drawable.ic_emblem_ostrander, "commons" to local.solwatch.app.R.drawable.ic_emblem_commons,
    "haulers" to local.solwatch.app.R.drawable.ic_emblem_haulers,
)

/** d54: a pirate band with no drawn badge of its own: the game client's skull and crossbones, its ring in the band's colour. */
@Composable
fun SkullBadge(colorHex: String?, description: String, size: androidx.compose.ui.unit.Dp) {
    val ring = androidx.compose.ui.graphics.Color(local.solwatch.app.watch.WhoBadgeRules.parseColor(colorHex) ?: 0xFFFF6B6B.toInt())
    androidx.compose.foundation.layout.Box(
        Modifier.size(size).background(androidx.compose.ui.graphics.Color(0xFF1B0B0E), androidx.compose.foundation.shape.CircleShape)
            .border(size * 1.6f / 24f, ring, androidx.compose.foundation.shape.CircleShape),
    ) {
        Image(androidx.compose.ui.res.painterResource(local.solwatch.app.R.drawable.ic_skull), contentDescription = description, modifier = Modifier.size(size))
    }
}

/** The emblem drawn as it is (it has its own shape and colours, so no disc or tint). */
@Composable
fun EmblemBadge(id: String, description: String, size: androidx.compose.ui.unit.Dp) {
    val res = EMBLEM_ICONS[id] ?: return
    Image(androidx.compose.ui.res.painterResource(res), contentDescription = description, modifier = Modifier.size(size))
}

/** d44: the navies that belong to a game faction (not a player alliance) wear that faction's in-app icon. */
private val FACTION_NAVIES = mapOf("UEG Navy" to "ueg", "Morningstar Navy" to "morningstar", "WSA Navy" to "wsa", "UBN Navy" to "belt_compact")
