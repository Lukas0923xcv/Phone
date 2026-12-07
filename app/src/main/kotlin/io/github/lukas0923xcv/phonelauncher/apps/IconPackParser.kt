package io.github.lukas0923xcv.phonelauncher.apps

import org.xmlpull.v1.XmlPullParser

/** What an icon pack's appfilter.xml says: which drawable belongs to which app, and how to dress the rest. */
class IconPackMap(
    /** "package/class" to drawable name. */
    val drawables: Map<String, String>,
    val backs: List<String>,
    val mask: String?,
    val upon: String?,
    val scale: Float,
)

/**
 * Reads the appfilter.xml format that icon packs for Android launchers share.
 * Packs in the wild contain broken entries and sometimes broken XML, so the
 * parser keeps whatever it could read up to the first hard error.
 */
object IconPackParser {

    fun parse(parser: XmlPullParser): IconPackMap {
        val drawables = HashMap<String, String>()
        val backs = ArrayList<String>()
        var mask: String? = null
        var upon: String? = null
        var scale = 1f
        try {
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "item" -> {
                            val key = componentKey(parser.getAttributeValue(null, "component"))
                            val drawable = parser.getAttributeValue(null, "drawable")
                            if (key != null && !drawable.isNullOrEmpty() && key !in drawables) drawables[key] = drawable
                        }
                        "iconback" -> for (i in 0 until parser.attributeCount) {
                            if (parser.getAttributeName(i).startsWith("img")) backs.add(parser.getAttributeValue(i))
                        }
                        "iconmask" -> mask = parser.getAttributeValue(null, "img1") ?: mask
                        "iconupon" -> upon = parser.getAttributeValue(null, "img1") ?: upon
                        "scale" -> scale = parser.getAttributeValue(null, "factor")?.toFloatOrNull()
                            ?.takeIf { it > 0.1f && it <= 2f } ?: scale
                    }
                }
                event = parser.next()
            }
        } catch (e: Exception) {
            // Keep what was read before the damaged part.
        }
        return IconPackMap(drawables, backs, mask, upon, scale)
    }

    /** Turns "ComponentInfo{com.example/com.example.Main}" into "com.example/com.example.Main". */
    fun componentKey(raw: String?): String? {
        if (raw == null) return null
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val inner = raw.substring(start + 1, end).trim()
        val slash = inner.indexOf('/')
        if (slash <= 0 || slash == inner.length - 1) return null
        val pkg = inner.substring(0, slash)
        var cls = inner.substring(slash + 1)
        if (cls.startsWith(".")) cls = pkg + cls
        return "$pkg/$cls"
    }
}
