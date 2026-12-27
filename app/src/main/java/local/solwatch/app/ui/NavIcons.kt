package local.solwatch.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** The icons of the bottom bar and the More page, simple 24 x 24 outlines drawn from path data (no icon library needed). */
object NavIcons {
    private fun icon(name: String, path: String): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(pathData = PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.Black))
            .build()

    /** Several shapes in one icon; a path whose name starts with "eo:" is filled even-odd (rings, holes). */
    private fun icons(name: String, vararg paths: String): ImageVector {
        val bld = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        paths.forEach { p ->
            val eo = p.startsWith("eo:")
            bld.addPath(
                pathData = PathParser().parsePathString(p.removePrefix("eo:")).toNodes(),
                pathFillType = if (eo) androidx.compose.ui.graphics.PathFillType.EvenOdd else androidx.compose.ui.graphics.PathFillType.NonZero,
                fill = SolidColor(Color.Black),
            )
        }
        return bld.build()
    }

    /** A bell: the Alerts tab. */
    val Bell: ImageVector by lazy {
        icon("bell", "M12,22c1.1,0 2,-0.9 2,-2h-4c0,1.1 0.89,2 2,2zM18,16v-5c0,-3.07 -1.64,-5.64 -4.5,-6.32V4c0,-0.83 -0.67,-1.5 -1.5,-1.5s-1.5,0.67 -1.5,1.5v0.68C7.63,5.36 6,7.92 6,11v5l-2,2v1h16v-1l-2,-2z")
    }

    /** Intel option 1: a magnifying glass with a dot (a contact) inside the lens. */
    val IntelMagnifier: ImageVector by lazy {
        icons("intel_magnifier",
            "eo:M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14zM9.5,8a1.5,1.5 0 1,0 0.01,0z")
    }

    /** Intel option 2: a radar, two rings, a sweep line, a centre dot and three contacts standing clear in the gap between the rings. */
    val IntelRadar: ImageVector by lazy {
        icons("intel_radar",
            "eo:M12,2a10,10 0 1,0 0.01,0zM12,3.6a8.4,8.4 0 1,1 -0.01,0zM12,7a5,5 0 1,0 0.01,0zM12,8.6a3.4,3.4 0 1,1 -0.01,0z",
            "M11.43,11.43L18.43,4.43L19.57,5.57L12.57,12.57z",
            "M12,10.9a1.1,1.1 0 1,0 0.01,0z",
            "M18.3,13.4a0.9,0.9 0 1,0 0.01,0zM5.7,13.4a0.9,0.9 0 1,0 0.01,0zM7.3,6.4a0.9,0.9 0 1,0 0.01,0z")
    }

    /** Intel option 3: a telescope on a tripod. */
    val IntelTelescope: ImageVector by lazy {
        icons("intel_telescope",
            "M3,12L18,5.5L19.4,8.7L4.4,15.2z",
            "M17,4.2L20.4,3.6L21.4,6.9L18.2,7.8z",
            "M9.2,14L10.8,14L13.6,21L12,21z",
            "M9.2,14L10.8,14L8,21L6.4,21z")
    }

    /** Intel option 4: a hat and dark glasses, a spy. */
    val IntelSpy: ImageVector by lazy {
        icons("intel_spy",
            "M7,11L8,5.6Q12,4 16,5.6L17,11z",
            "M2.5,11H21.5V13H2.5z",
            "M4,15H10.5V17A3.25,3.25 0 0 1 4,17z",
            "M13.5,15H20V17A3.25,3.25 0 0 1 13.5,17z",
            "M10.5,15H13.5V16.3H10.5z")
    }

    /** An eye: the watcher. */
    val Watch: ImageVector by lazy {
        icon("watch", "M12,4.5C7,4.5 2.73,7.61 1,12c1.73,4.39 6,7.5 11,7.5s9.27,-3.11 11,-7.5c-1.73,-4.39 -6,-7.5 -11,-7.5zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5zM12,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3 3,-1.34 3,-3 -1.34,-3 -3,-3z")
    }

    /** Four tiles: the dashboard. */
    val Dashboard: ImageVector by lazy {
        icon("dashboard", "M3,3h8v10H3V3zM13,3h8v6h-8V3zM3,15h8v6H3v-6zM13,11h8v10h-8V11z")
    }

    /** A calendar page. */
    val Calendar: ImageVector by lazy {
        icon("calendar", "M19,4h-1V2h-2v2H8V2H6v2H5C3.89,4 3,4.9 3,6v14c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2zM19,20H5V10h14V20zM19,8H5V6h14V8z")
    }

    /** A flag on a pole: a plot to plan. */
    val Plans: ImageVector by lazy {
        icon("plans", "M14.4,6L14,4H5v17h2v-7h5.6l0.4,2h7V6z")
    }

    /** A clock with a turning-back arrow: the history. */
    val History: ImageVector by lazy {
        icon("history", "M13,3c-4.97,0 -9,4.03 -9,9H1l3.89,3.89 0.07,0.14L9,12H6c0,-3.87 3.13,-7 7,-7s7,3.13 7,7 -3.13,7 -7,7c-1.93,0 -3.68,-0.79 -4.94,-2.06l-1.42,1.42C8.27,19.99 10.51,21 13,21c4.97,0 9,-4.03 9,-9s-4.03,-9 -9,-9zM12,8v5l4.28,2.54 0.72,-1.21 -3.5,-2.08V8H12z")
    }

    /** A rocket: the Kit planner. */
    val Kit: ImageVector by lazy {
        icons("kit",
            "eo:M12,2C15,4.5 16,8 16,11L18.5,14V18L15,16.5H9L5.5,18V14L8,11C8,8 9,4.5 12,2zM12,7.5a1.8,1.8 0 1,0 0.01,0z",
            "M10,18H14L12,22z")
    }

    /** A shield with a star: the Emblem builder. */
    val Emblem: ImageVector by lazy {
        icons("emblem", "eo:M12,1L3,5v6c0,5.5 3.8,10.7 9,12 5.2,-1.3 9,-6.5 9,-12V5L12,1zM12,6l1.5,3.6 3.9,0.3 -3,2.5 0.9,3.8L12,14.2l-3.3,2 0.9,-3.8 -3,-2.5 3.9,-0.3z")
    }

    /** Three dots: the More page. */
    val More: ImageVector by lazy {
        icon("more", "M3,12a2,2 0 1,0 4,0a2,2 0 1,0 -4,0zM10,12a2,2 0 1,0 4,0a2,2 0 1,0 -4,0zM17,12a2,2 0 1,0 4,0a2,2 0 1,0 -4,0z")
    }

    /** A folded map: the live map (dev build). */
    val Map: ImageVector by lazy {
        icon("map", "M20.5,3l-0.16,0.03L15,5.1 9,3 3.36,4.9c-0.21,0.07 -0.36,0.25 -0.36,0.48V20.5c0,0.28 0.22,0.5 0.5,0.5l0.16,-0.03L9,18.9l6,2.1 5.64,-1.9c0.21,-0.07 0.36,-0.25 0.36,-0.48V3.5c0,-0.28 -0.22,-0.5 -0.5,-0.5zM15,19l-6,-2.11V5l6,2.11V19z")
    }

    /** Sliders: the settings. */
    val Settings: ImageVector by lazy {
        icon("settings", "M3,17v2h6v-2H3zM3,5v2h10V5H3zM13,21v-2h8v-2h-8v-2h-2v6h2zM7,9v2H3v2h4v2h2V9H7zM21,13v-2H11v2h10zM15,9h2V7h4V5h-4V3h-2v6z")
    }
}
