package dev.cardsigner.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Line icons from mocks/phase1.html, drawn as strokes so Icon(tint) colours them. */
object PIcons {
    private fun stroke(name: String, vararg paths: Pair<String, Float>, box: Float = 24f) =
        ImageVector.Builder(name, box.dp, box.dp, box, box).apply {
            paths.forEach { (d, w) ->
                addPath(
                    pathData = addPathNodes(d),
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = w,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    val Feather = stroke("feather",
        "M20 4c-6 0-11 4-12.5 10.5L6 20" to 1.8f,
        "M20 4c.5 6-3.5 11.5-11 12" to 1.8f,
        "M11 13l4-4M10.5 16.5l3-1" to 1.5f)
    val Back = stroke("back", "M14.5 5.5L8 12l6.5 6.5" to 2f)
    val Next = stroke("next", "M9.5 5.5L16 12l-6.5 6.5" to 2f)
    val Menu = stroke("menu", "M4 7h16M4 12h16M4 17h16" to 1.8f)
    val Plus = stroke("plus", "M12 5v14M5 12h14" to 2f)
    val Check = stroke("check", "M5 12.5l4.5 4.5L19 7.5" to 2.2f)
    val DeleteKey = stroke("delete",
        "M9 6h10.5a1.5 1.5 0 0 1 1.5 1.5v9a1.5 1.5 0 0 1 -1.5 1.5H9l-5 -6z" to 1.8f,
        "M12 10l4 4M16 10l-4 4" to 1.8f)
    val Alert = stroke("alert", "M12 3.5l9.5 16.5h-19z" to 1.8f, "M12 10v4.5M12 17.2v.3" to 1.9f)
    val Info = stroke("info", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0" to 1.8f, "M12 11v5.5M12 7.7v.3" to 1.9f)
    val Shield = stroke("shield",
        "M12 3l7.5 3v5.5c0 4.5 -3.2 8.2 -7.5 9.5c-4.3 -1.3 -7.5 -5 -7.5 -9.5V6z" to 1.8f,
        "M8.5 12l2.5 2.5l4.5 -5" to 1.8f)
    val Phone = stroke("phone",
        "M9.5 2.5h5a2.5 2.5 0 0 1 2.5 2.5v14a2.5 2.5 0 0 1 -2.5 2.5h-5a2.5 2.5 0 0 1 -2.5 -2.5V5a2.5 2.5 0 0 1 2.5 -2.5z" to 1.7f,
        "M11 18.5h2" to 1.7f)
    val Choose = stroke("choose", "M5 12.5l3.5 3.5L19 5.5" to 1.9f, "M4 20h16" to 1.7f)
    val Clock = stroke("clock", "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0 -17 0" to 1.8f, "M12 7.5V12l3 2" to 1.8f)
    val Nfc = stroke("nfc",
        "M5.5 6h13a2 2 0 0 1 2 2v8a2 2 0 0 1 -2 2h-13a2 2 0 0 1 -2 -2V8a2 2 0 0 1 2 -2z" to 1.8f,
        "M9 10.2c.9 .9 .9 2.7 0 3.6M11.8 9c1.6 1.6 1.6 4.4 0 6M14.6 7.8c2.3 2.3 2.3 6.1 0 8.4" to 1.5f)
    val Qr = stroke("qr",
        "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4z" to 1.7f,
        "M14 14h2.5M18.5 14H20v2.5M14 17v3h3M20 19.5V20h-.5M17 17h.01" to 1.7f)
    val List = stroke("list", "M9 7h11M9 12h11M9 17h11M4.5 7h.01M4.5 12h.01M4.5 17h.01" to 1.9f)
    val Light = stroke("light", "M13 3L5.5 13.5h5.5L10 21l8 -11h-5.5z" to 1.8f)
    val Link = stroke("link",
        "M10 14a4.5 4.5 0 0 0 6.4 0l3 -3a4.5 4.5 0 0 0 -6.4 -6.4l-1.2 1.2" to 1.8f,
        "M14 10a4.5 4.5 0 0 0 -6.4 0l-3 3a4.5 4.5 0 0 0 6.4 6.4l1.2 -1.2" to 1.8f)
    val Refresh = stroke("refresh",
        "M20 11a8 8 0 0 0 -14.5 -4.5L4 8" to 1.9f, "M4 4v4h4" to 1.9f,
        "M4 13a8 8 0 0 0 14.5 4.5L20 16" to 1.9f, "M20 20v-4h-4" to 1.9f)
    val Scan = stroke("scan",
        "M4 8.5V5.5A1.5 1.5 0 0 1 5.5 4h3M15.5 4h3A1.5 1.5 0 0 1 20 5.5v3M20 15.5v3a1.5 1.5 0 0 1 -1.5 1.5h-3M8.5 20h-3A1.5 1.5 0 0 1 4 18.5v-3M7.5 12h9" to 1.9f)
    val Globe = stroke("globe",
        "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0 -17 0" to 1.8f,
        "M3.5 12h17M12 3.5c2.5 2.5 3.5 5.5 3.5 8.5s-1 6 -3.5 8.5c-2.5 -2.5 -3.5 -5.5 -3.5 -8.5s1 -6 3.5 -8.5z" to 1.8f)
    val Cross = stroke("cross", "M6 6l12 12M18 6L6 18" to 2f)
    val Mail = stroke("mail", "M5.5 5.5h13a2 2 0 0 1 2 2v9a2 2 0 0 1 -2 2h-13a2 2 0 0 1 -2 -2v-9a2 2 0 0 1 2 -2z" to 1.8f, "M4 7l8 6 8-6" to 1.8f)
    val Call = stroke("call", "M6.5 4h3l1.5 4-2 1.5a10 10 0 0 0 5.5 5.5L16 13l4 1.5v3A2 2 0 0 1 18 19.5C10.5 19 5 13.5 4.5 6A2 2 0 0 1 6.5 4z" to 1.8f)
    val Sign = stroke("sign", "M4 19.5h16" to 1.8f, "M14.5 4.5l3 3L8 17H5v-3z" to 1.8f)
    val Lock = stroke("lock", "M5 10.5h14v10H5z" to 1.8f, "M8.5 10.5V8a3.5 3.5 0 0 1 7 0v2.5" to 1.8f)
    val Place = stroke("place", "M12 21s-6.5-6-6.5-11a6.5 6.5 0 0 1 13 0c0 5-6.5 11-6.5 11z" to 1.8f, "M9.7 10a2.3 2.3 0 1 0 4.6 0a2.3 2.3 0 1 0 -4.6 0" to 1.8f)
    val Flag = stroke("flag", "M5.5 21V4M5.5 4.5h11l-2 4 2 4h-11" to 1.8f)
    val Erase = stroke("erase", "M4 7h16M9 7V4.5h6V7M6.5 7l1 13h9l1 -13" to 1.8f, "M10 11v5M14 11v5" to 1.8f)
    val Trash = stroke("trash", "M4 7h16M9 7V4.5h6V7M6.5 7l1 13h9l1 -13" to 1.8f)
    val Share = stroke("share", "M4 12v7h16v-7" to 1.8f, "M12 15V4M7.5 8.5L12 4l4.5 4.5" to 1.8f)
    val Bluetooth = stroke("bluetooth", "M7 7.5l10 9-5 4.5V3l5 4.5-10 9" to 1.8f)
    val Offline = stroke("offline", "M3 9.5a13 13 0 0 1 18 0M6.5 13a8 8 0 0 1 11 0M10 16.5a3 3 0 0 1 4 0" to 1.8f, "M4 4l16 16" to 1.8f)
    val People = stroke("people",
        "M9 11a3.2 3.2 0 1 0 0 -6.4a3.2 3.2 0 1 0 0 6.4z" to 1.8f,
        "M3.5 19.5c.5 -3.2 2.7 -5.2 5.5 -5.2s5 2 5.5 5.2" to 1.8f,
        "M15.5 5a3 3 0 0 1 0 5.8M17 14.5c1.9 .6 3.2 2.3 3.5 5" to 1.8f)
    val EyeOff = stroke("eye-off",
        "M3 12c2 -3.8 5.2 -6 9 -6s7 2.2 9 6c-2 3.8 -5.2 6 -9 6s-7 -2.2 -9 -6z" to 1.8f,
        "M12 14.6a2.6 2.6 0 1 0 0 -5.2a2.6 2.6 0 1 0 0 5.2z" to 1.8f,
        "M4 4l16 16" to 1.8f)
    val Bell = stroke("bell", "M6 16V11a6 6 0 0 1 12 0v5l1.5 2h-15z" to 1.8f, "M10 20.5a2 2 0 0 0 4 0" to 1.8f)
    // A gear: 8 teeth, tips at radius 9.4, roots at 7, around the hub.
    val Settings = stroke("settings",
        "M10.13 5.25L10.29 2.76A9.4 9.4 0 0 1 13.71 2.76L13.87 5.25A7 7 0 0 1 15.45 5.91L17.32 4.25A9.4 9.4 0 0 1 19.75 6.68L18.09 8.55A7 7 0 0 1 18.75 10.13L21.24 10.29A9.4 9.4 0 0 1 21.24 13.71L18.75 13.87A7 7 0 0 1 18.09 15.45L19.75 17.32A9.4 9.4 0 0 1 17.32 19.75L15.45 18.09A7 7 0 0 1 13.87 18.75L13.71 21.24A9.4 9.4 0 0 1 10.29 21.24L10.13 18.75A7 7 0 0 1 8.55 18.09L6.68 19.75A9.4 9.4 0 0 1 4.25 17.32L5.91 15.45A7 7 0 0 1 5.25 13.87L2.76 13.71A9.4 9.4 0 0 1 2.76 10.29L5.25 10.13A7 7 0 0 1 5.91 8.55L4.25 6.68A9.4 9.4 0 0 1 6.68 4.25L8.55 5.91A7 7 0 0 1 10.13 5.25Z" to 1.8f,
        "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0" to 1.8f)

    val Fingerprint = stroke("fingerprint",
        "M14 13.5A15 15 0 0 1 39 20" to 2.4f,
        "M9.5 21a15 15 0 0 1 5.5 -8" to 2.4f,
        "M14 34c-1.5 -3 -2 -6 -1.5 -9a11.5 11.5 0 0 1 22.6 1c.4 3 .3 6 -.6 9" to 2.4f,
        "M19.5 39c-2 -3.5 -2.8 -7.5 -2.3 -11.5a7 7 0 0 1 13.8 .5c.4 3.3 -.2 7.3 -1.6 10.5" to 2.4f,
        "M24 28c.4 4.5 -.6 9 -3 13" to 2.4f,
        "M40.5 27c.2 2.5 0 5 -.6 7.5" to 2.4f,
        box = 48f)
    // Phase 9c (passkeys, mocks/phase9c.html).
    val Key = stroke("key", "M4.5 12a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0" to 1.8f, "M11.5 12H20M17 12v3M20 12v2" to 1.8f)
    val Pen = stroke("pen", "M4 20h4L19 9l-4-4L4 16z" to 1.8f, "M13.5 6.5l4 4" to 1.8f)
    val Laptop = stroke("laptop", "M5.5 5h13a1.5 1.5 0 0 1 1.5 1.5v8a1.5 1.5 0 0 1 -1.5 1.5h-13a1.5 1.5 0 0 1 -1.5 -1.5v-8a1.5 1.5 0 0 1 1.5 -1.5z" to 1.8f, "M2.5 19h19" to 1.8f)
    val Unlink = stroke("unlink", "M9.5 14.5l-2 2a3 3 0 0 1 -4.2 -4.2l2 -2M14.5 9.5l2 -2a3 3 0 0 1 4.2 4.2l-2 2M4 4l16 16" to 1.8f)
}
