package se.andynet.skyapp.ui.map

import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textOpacity
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.TileSet
import org.maplibre.android.style.sources.VectorSource
import se.andynet.skyapp.data.AipCategory
import se.andynet.skyapp.data.AipSettings
import se.andynet.skyapp.data.OpenAipKey

/**
 * openAIP's vector tiles drawn over the base map, under trails and aircraft.
 * One fill + line layer per airspace group, one dot + label layer per point type, so each
 * group can be shown or hidden on its own.
 */
object AipMapLayers {
    private const val SRC = "openaip"
    private const val MAX_TILE_ZOOM = 14f

    /** Shows the layers as [aip] says: adds or removes them, then sets each group's visibility and the opacity. */
    fun apply(style: Style, key: String?, aip: AipSettings, dark: Boolean) {
        if (!aip.enabled || key == null) {
            remove(style)
            return
        }
        if (style.getSource(SRC) == null) add(style, key, dark)
        for (c in AipCategory.entries) {
            val on = c in aip.categories
            for (l in layersOf(style, c)) l.setProperties(visibility(if (on) Property.VISIBLE else Property.NONE))
            if (c.isAirspace) {
                style.getLayer(fillId(c))?.setProperties(fillOpacity(fade(aip.opacity * FILL_SHARE)))
                style.getLayer(lineId(c))?.setProperties(lineOpacity(fade(aip.opacity)))
            } else {
                style.getLayer(dotId(c))?.setProperties(circleOpacity(fade(aip.opacity)), circleStrokeOpacity(fade(aip.opacity)))
                style.getLayer(labelId(c))?.setProperties(textOpacity(aip.opacity))
            }
        }
    }

    private fun add(style: Style, key: String, dark: Boolean) {
        val tiles = TileSet("2.2.0", OpenAipKey.tileUrl(key)).apply {
            maxZoom = MAX_TILE_ZOOM
            attribution = "© openAIP.net"
        }
        style.addSource(VectorSource(SRC, tiles))
        // Each layer goes just under the trails, so later ones end up above earlier ones:
        // fills, then outlines, then dots, then labels.
        // Gone when zoomed out, together with the aircraft labels: both fade out over the
        // same half zoom step (MapIds.labelFade) and aren't drawn below it.
        fun below(l: Layer) {
            if (l.minZoom < MapIds.LABEL_MIN_ZOOM) l.minZoom = MapIds.LABEL_MIN_ZOOM
            style.addLayerBelow(l, MapIds.LYR_TRAILS)
        }
        val airspaces = AipCategory.entries.filter { it.isAirspace }
        for (c in airspaces) below(
            FillLayer(fillId(c), SRC).withSourceLayer("airspaces").withFilter(typeFilter(c))
                .withProperties(fillColor(c.color))
        )
        for (c in airspaces) below(
            LineLayer(lineId(c), SRC).withSourceLayer("airspaces").withFilter(typeFilter(c))
                .withProperties(lineColor(c.color), lineWidth(if (c == AipCategory.TMA || c == AipCategory.OTHER) 1f else 1.4f))
        )
        val points = AipCategory.entries.filter { !it.isAirspace }
        for (c in points) below(
            CircleLayer(dotId(c), SRC).withSourceLayer(c.pointLayer!!).withProperties(
                circleRadius(3.5f), circleColor(c.color),
                circleStrokeColor(if (dark) "#000000" else "#FFFFFF"), circleStrokeWidth(1f),
            )
        )
        for (c in points) {
            val minZoom = LABEL_MIN_ZOOM[c] ?: continue
            below(
                SymbolLayer(labelId(c), SRC).withSourceLayer(c.pointLayer!!).withProperties(
                    textField(labelOf(c)),
                    textFont(arrayOf("Noto Sans Regular")),
                    textSize(10f),
                    textAnchor(Property.TEXT_ANCHOR_TOP),
                    textOffset(arrayOf(0f, 0.6f)),
                    // Plain map text colour: the group colours are too dark to read on the dark map.
                    textColor(if (dark) "#D8DCE2" else "#1E2228"),
                    textHaloColor(if (dark) "#000000" else "#FFFFFF"),
                    textHaloWidth(1.2f),
                ).also { it.minZoom = minZoom }
            )
        }
    }

    private fun remove(style: Style) {
        for (c in AipCategory.entries) for (l in layersOf(style, c)) style.removeLayer(l)
        style.getSource(SRC)?.let { style.removeSource(it) }
    }

    private fun layersOf(style: Style, c: AipCategory): List<Layer> =
        listOf(fillId(c), lineId(c), dotId(c), labelId(c)).mapNotNull { style.getLayer(it) }

    /** Airspaces of this group: by `type`, or every type no group names for "other". */
    private fun typeFilter(c: AipCategory): Expression {
        val named = c.airspaceTypes ?: AipCategory.NAMED_TYPES
        val inList = Expression.raw(
            """["match", ["get", "type"], [${named.joinToString(",") { "\"$it\"" }}], true, false]"""
        )
        return if (c.airspaceTypes != null) inList else Expression.not(inList)
    }

    /** Short labels: an airport's ICAO code, a navaid's identifier, else the name. */
    private fun labelOf(c: AipCategory): Expression = when (c) {
        AipCategory.AIRPORTS -> Expression.coalesce(get("icao_code"), get("name"))
        AipCategory.NAVAIDS -> Expression.coalesce(get("identifier"), get("name"))
        else -> Expression.coalesce(get("name"), literal(""))
    }

    /** Labels show from these zooms (as tar1090's fork); obstacles get none. */
    private val LABEL_MIN_ZOOM = mapOf(
        AipCategory.AIRPORTS to 8f,
        AipCategory.NAVAIDS to 7f,
        AipCategory.REPORTING to 9f,
        AipCategory.HOTSPOTS to 9f,
    )

    private fun fade(opacity: Float) = MapIds.labelFade(opacity)

    /** Fills are this share of the chosen opacity, so the map underneath stays readable. */
    private const val FILL_SHARE = 0.04f

    private fun fillId(c: AipCategory) = "aip-fill-" + c.id
    private fun lineId(c: AipCategory) = "aip-line-" + c.id
    private fun dotId(c: AipCategory) = "aip-dot-" + c.id
    private fun labelId(c: AipCategory) = "aip-label-" + c.id
}
