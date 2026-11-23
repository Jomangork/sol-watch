package local.solwatch.app.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import local.solwatch.app.watch.Logo
import local.solwatch.app.watch.LogoSize
import local.solwatch.app.watch.LogoSizePlan
import java.io.File

/**
 * Company and alliance logos. A slot is filled either by pasting the game's share code (drawn exactly from the colours in
 * the code) or by choosing an image, for example a screenshot of an alliance logo you can only look at in the game.
 * Choosing one clears the other. Everything stays on this phone.
 */
object Logos {
    const val COMPANY = "company"
    const val ALLIANCE = "alliance"

    private fun file(context: Context, which: String) = File(context.filesDir, "logo_$which.png")

    fun hasImage(context: Context, which: String) = file(context, which).exists()

    /** The logo to show for a slot, or null. A pasted code wins if both somehow exist. Tiny pixel art is enlarged by a whole number so it stays sharp. */
    fun bitmap(context: Context, which: String): Bitmap? {
        val logo = Logo.decode(Graph.logoCodes[which])
        if (logo != null) return crisp(Bitmap.createBitmap(logo.pixels(), logo.size, logo.size, Bitmap.Config.ARGB_8888))
        val f = file(context, which)
        return if (f.exists()) runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull() else null
    }

    /** Whole-number enlargement without smoothing for tiny pictures (the game's 16 px logos); other sizes are left alone. */
    private fun crisp(b: Bitmap): Bitmap {
        val plan = LogoSize.plan(b.width, b.height)
        return if (plan is LogoSizePlan.Enlarge && plan.factor > 1) Bitmap.createScaledBitmap(b, b.width * plan.factor, b.height * plan.factor, false) else b
    }

    fun setCode(context: Context, which: String, code: String) {
        file(context, which).delete()
        Graph.setLogoCode(context, which, code)
    }

    enum class PickResult { SAVED, TOO_BIG, UNREADABLE }

    /**
     * Saves a chosen picture in the app's private folder. A picture much larger than a logo is refused (see [LogoSize]);
     * a large one is shrunk smoothly; a tiny pixel-art one is enlarged by a whole number without smoothing so it stays sharp.
     */
    fun setImage(context: Context, which: String, uri: Uri): PickResult {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return PickResult.UNREADABLE
        val plan = LogoSize.plan(bounds.outWidth, bounds.outHeight)
        if (plan is LogoSizePlan.Reject) return PickResult.TOO_BIG
        val picked = runCatching { context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } }.getOrNull()
            ?: return PickResult.UNREADABLE
        val image = when (plan) {
            is LogoSizePlan.Shrink -> Bitmap.createScaledBitmap(picked, plan.width, plan.height, true)
            is LogoSizePlan.Enlarge -> if (plan.factor > 1) Bitmap.createScaledBitmap(picked, picked.width * plan.factor, picked.height * plan.factor, false) else picked
            else -> picked
        }
        val ok = runCatching { file(context, which).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) } }.getOrDefault(false)
        if (!ok) return PickResult.UNREADABLE
        Graph.setLogoCode(context, which, null)
        return PickResult.SAVED
    }

    /** The chosen picture's file contents for a backup, or null. */
    fun imageBytes(context: Context, which: String): ByteArray? = file(context, which).takeIf { it.exists() }?.let { runCatching { it.readBytes() }.getOrNull() }

    fun writeImageBytes(context: Context, which: String, bytes: ByteArray) {
        if (which != COMPANY && which != ALLIANCE) return
        file(context, which).writeBytes(bytes)
    }

    /** Removes both chosen pictures (a restore replaces them with the backup's). */
    fun clearImages(context: Context) {
        listOf(COMPANY, ALLIANCE).forEach { file(context, it).delete() }
    }

    fun clear(context: Context, which: String) {
        file(context, which).delete()
        Graph.setLogoCode(context, which, null)
    }
}
