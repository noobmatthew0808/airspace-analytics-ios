package se.andynet.skyapp.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.cos
import kotlin.math.sin
import androidx.core.content.ContextCompat
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.concat
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.product
import org.maplibre.android.style.expressions.Expression.switchCase
import androidx.annotation.DrawableRes
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconColor
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconOpacity
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textOpacity
import org.maplibre.android.style.layers.PropertyFactory.textIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.textJustify
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import se.andynet.skyapp.data.AppSettings
import se.andynet.skyapp.data.OLD_ICON_SCALE_FACTOR
import se.andynet.skyapp.data.adsb.TrailPoint

object MapIds {
    const val SRC_AIRCRAFT = "aircraft"
    const val SRC_TRAILS = "trails"
    const val SRC_SELECTED_TRAIL = "selected-trail"
    const val SRC_HEADING = "heading-line"
    const val SRC_TRAIL_GAPS = "trail-gaps"
    const val SRC_HEADING_TICKS = "heading-ticks"
    const val LYR_AIRCRAFT = "aircraft-icons"
    const val LYR_LABELS = "aircraft-labels"
    const val LYR_TRAILS = "trails"
    const val LYR_SELECTED_TRAIL = "selected-trail"
    const val LYR_HEADING = "heading-line"
    const val LYR_TRAIL_GAPS = "trail-gaps"
    const val LYR_HEADING_TICKS = "heading-ticks"
    const val LYR_SELECTED_OUTLINE = "selected-outline"
    const val LYR_AIRCRAFT_BORDER = "aircraft-border"

    /** Labels show from this zoom up, so a zoomed-out map isn't covered in text. */
    const val LABEL_MIN_ZOOM = 5f
    /** Labels (and the openAIP layer) fade out over this many zoom steps, gone at [LABEL_MIN_ZOOM]. */
    const val LABEL_FADE_ZOOMS = 0.5f

    /** [opacity] from [LABEL_MIN_ZOOM] + [LABEL_FADE_ZOOMS] in, fading to nothing at [LABEL_MIN_ZOOM]. */
    fun labelFade(opacity: Float): Expression = Expression.interpolate(
        Expression.linear(), Expression.zoom(),
        Expression.stop(LABEL_MIN_ZOOM, 0f),
        Expression.stop(LABEL_MIN_ZOOM + LABEL_FADE_ZOOMS, opacity),
    )
}

/** Adds sources, layers and the plane icon to a freshly loaded style. */
fun setupStyle(context: Context, style: Style, dark: Boolean, settings: AppSettings) {
    // Per icon class: the plane, its thin border and its selection outline (SDF: tinted on the map).
    for (cls in IconClass.entries) {
        val plane = planeBitmap(context, cls.drawable)
        style.addImage(iconId(cls), plane, true)
        style.addImage(iconId(cls) + BORDER_SUFFIX, outlineBitmap(context, plane, BORDER_DP), true)
        style.addImage(iconId(cls) + SELECTED_BORDER_SUFFIX, outlineBitmap(context, plane, SELECTED_BORDER_DP), true)
    }

    style.addSource(GeoJsonSource(MapIds.SRC_TRAILS))
    style.addSource(GeoJsonSource(MapIds.SRC_SELECTED_TRAIL))
    style.addSource(GeoJsonSource(MapIds.SRC_HEADING))
    style.addSource(GeoJsonSource(MapIds.SRC_TRAIL_GAPS))
    style.addSource(GeoJsonSource(MapIds.SRC_HEADING_TICKS))
    style.addSource(GeoJsonSource(MapIds.SRC_AIRCRAFT))

    style.addLayer(
        LineLayer(MapIds.LYR_TRAILS, MapIds.SRC_TRAILS).withProperties(
            lineColor(toColor(get("color"))), lineWidth(1.6f), lineOpacity(0.8f),
            lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        )
    )
    style.addLayer(
        LineLayer(MapIds.LYR_SELECTED_TRAIL, MapIds.SRC_SELECTED_TRAIL).withProperties(
            lineColor(toColor(get("color"))), lineWidth(3f),
            lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        )
    )
    // Gaps in a trail (no data for a while): round dots in the trail's colour.
    style.addLayer(
        LineLayer(MapIds.LYR_TRAIL_GAPS, MapIds.SRC_TRAIL_GAPS).withProperties(
            lineColor(toColor(get("color"))), lineWidth(2.5f), lineOpacity(0.85f),
            lineDasharray(arrayOf(0.1f, 2.5f)), lineCap(Property.LINE_CAP_ROUND),
        )
    )
    // Heading line: dashed, in the plane's altitude colour, with a tick every 10 minutes.
    style.addLayer(
        LineLayer(MapIds.LYR_HEADING, MapIds.SRC_HEADING).withProperties(
            lineColor(toColor(get("color"))), lineWidth(2f), lineOpacity(0.9f),
            lineDasharray(arrayOf(2f, 2f)), lineCap(Property.LINE_CAP_BUTT),
        )
    )
    style.addLayer(
        CircleLayer(MapIds.LYR_HEADING_TICKS, MapIds.SRC_HEADING_TICKS).withProperties(
            circleRadius(3f),
            circleColor(toColor(get("color"))),
            circleStrokeColor(if (dark) "#0F1117" else "#FFFFFF"),
            circleStrokeWidth(1f),
        )
    )
    // Glow under the selected aircraft, in its own colour. Its image is drawn
    // for the one selected plane by [setSelectionGlow], so it can be a real soft blur.
    style.addLayer(
        SymbolLayer(MapIds.LYR_SELECTED_OUTLINE, MapIds.SRC_AIRCRAFT).withProperties(
            iconImage(SELECTION_GLOW),
            iconRotate(get("track")),
            iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
            iconSize(iconSizeExpr(settings.iconScale)),
            iconOpacity(GLOW_OPACITY),
        ).withFilter(eq(get("selected"), literal(true)))
    )
    // Thin dark border around every plane, so light colours (yellow, cyan) stay visible on the
    // light map. Same fattened-plane trick as the selection outline, just thinner.
    style.addLayer(
        SymbolLayer(MapIds.LYR_AIRCRAFT_BORDER, MapIds.SRC_AIRCRAFT).withProperties(
            // The selected plane gets a bolder border, so it stands out against its glow.
            iconImage(
                switchCase(
                    isSelected(), concat(get("icon"), literal(SELECTED_BORDER_SUFFIX)),
                    concat(get("icon"), literal(BORDER_SUFFIX)),
                )
            ),
            iconRotate(get("track")),
            iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
            iconSize(iconSizeExpr(settings.iconScale)),
            iconColor(if (dark) "rgba(0,0,0,0.9)" else "rgba(22,26,34,0.85)"),
            iconOpacity(get("opacity")),
        )
    )
    style.addLayer(
        SymbolLayer(MapIds.LYR_AIRCRAFT, MapIds.SRC_AIRCRAFT).withProperties(
            iconImage(get("icon")),
            iconRotate(get("track")),
            iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
            iconSize(iconSizeExpr(settings.iconScale)),
            iconColor(toColor(get("color"))),
            iconOpacity(get("opacity")),
        )
    )
    style.addLayer(
        SymbolLayer(MapIds.LYR_LABELS, MapIds.SRC_AIRCRAFT).withProperties(
            textField(get("label")),
            textFont(arrayOf("Noto Sans Regular")),
            textSize(11f),
            textColor(if (dark) "#F0F0F0" else "#111111"),
            textHaloColor(if (dark) "#000000" else "#FFFFFF"),
            textHaloWidth(1.5f),
            // To the right of the icon, vertically centred on it.
            textAnchor(Property.TEXT_ANCHOR_LEFT),
            textJustify(Property.TEXT_JUSTIFY_LEFT),
            textOffset(labelOffset(settings.iconScale)),
            // Always draw every label. With collision detection on, labels were hidden and shown
            // again on every once-a-second update, which looked like blinking.
            textAllowOverlap(true),
            textIgnorePlacement(true),
            textOpacity(MapIds.labelFade(1f)),
        ).also { it.minZoom = MapIds.LABEL_MIN_ZOOM }
    )
}

/** Applies settings that can change without reloading the style. */
fun applySettings(style: Style, settings: AppSettings) {
    style.getLayer(MapIds.LYR_AIRCRAFT)?.setProperties(iconSize(iconSizeExpr(settings.iconScale)))
    style.getLayer(MapIds.LYR_SELECTED_OUTLINE)?.setProperties(iconSize(iconSizeExpr(settings.iconScale)))
    style.getLayer(MapIds.LYR_AIRCRAFT_BORDER)?.setProperties(iconSize(iconSizeExpr(settings.iconScale)))
    style.getLayer(MapIds.LYR_LABELS)?.setProperties(textOffset(labelOffset(settings.iconScale)))
}

/** Aircraft outside the filter when dimming: grey, faint, no label, no trail. */
const val DIM_COLOR = "#8A909C"
const val DIM_OPACITY = 0.45f

// The bitmap is 2x for sharpness (0.5); 100 % is what used to be 120 %.
private const val BASE_ICON_SIZE = 0.5f * OLD_ICON_SCALE_FACTOR
private const val BORDER_SUFFIX = "-border"
private const val SELECTED_BORDER_SUFFIX = "-border-selected"
private const val SELECTION_GLOW = "selection-glow"
/** The selection glow: its strength, and how far it spreads around the plane (dp on screen). */
private const val GLOW_OPACITY = 0.9f
private const val GLOW_SPREAD_DP = 7f
private const val GLOW_LAYERS = 3

/** Map image id of an icon class; features carry it in their "icon" property. */
fun iconId(cls: IconClass) = "ac-" + cls.id

/** Icon size: the user's scale times the class scale (feature property "size"). */
private fun iconSizeExpr(userScale: Float) = product(literal(userScale * BASE_ICON_SIZE), get("size"))

private fun isSelected() = eq(get("selected"), literal(true))

/** Label offset in ems: clear of the icon's right edge (the icon is ~29 dp at 100 %). */
private fun labelOffset(iconScale: Float) = arrayOf(1.6f * OLD_ICON_SCALE_FACTOR * iconScale + 0.3f, 0f)

private fun planeBitmap(context: Context, @DrawableRes res: Int): Bitmap {
    val d = ContextCompat.getDrawable(context, res)!!
    val px = (context.resources.displayMetrics.density * 24 * 2).toInt()
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    d.setBounds(0, 0, px, px)
    d.draw(Canvas(bmp))
    return bmp
}

/**
 * The plane grown by a few pixels in every direction (drawn 16 times around a circle).
 * The bitmap is shown at half size, so [widthDp] * 2 here gives widthDp on screen.
 */
private fun outlineBitmap(context: Context, plane: Bitmap, widthDp: Float): Bitmap {
    val out = Bitmap.createBitmap(plane.width, plane.height, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    val r = context.resources.displayMetrics.density * widthDp * 2
    for (i in 0 until 16) {
        val a = 2 * Math.PI * i / 16
        c.drawBitmap(plane, (cos(a) * r).toFloat(), (sin(a) * r).toFloat(), null)
    }
    return out
}

/**
 * Draws the selected plane's glow: its [cls] shape blurred by [GLOW_SPREAD_DP], in [color]
 * ("#RRGGBB"). Called when the selection or its colour changes; the glow layer shows it.
 */
fun setSelectionGlow(context: Context, style: Style, cls: IconClass, color: String) {
    val plane = planeBitmap(context, cls.drawable)
    val spread = context.resources.displayMetrics.density * GLOW_SPREAD_DP * 2
    val pad = (spread * 1.5f).toInt()
    val out = Bitmap.createBitmap(plane.width + 2 * pad, plane.height + 2 * pad, Bitmap.Config.ARGB_8888)
    // extractAlpha with a blur gives a bigger mask and its offset back to the plane.
    val offset = IntArray(2)
    val mask = plane.extractAlpha(Paint().apply { maskFilter = BlurMaskFilter(spread, BlurMaskFilter.Blur.NORMAL) }, offset)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = android.graphics.Color.parseColor(color) }
    // A few times over, so it's strong near the plane and still fades out softly.
    repeat(GLOW_LAYERS) { Canvas(out).drawBitmap(mask, (pad + offset[0]).toFloat(), (pad + offset[1]).toFloat(), paint) }
    mask.recycle()
    plane.recycle()
    style.addImage(SELECTION_GLOW, out)
}

/** The thin border on every plane. */
private const val BORDER_DP = 0.6f
/** The selected plane's border. */
private const val SELECTED_BORDER_DP = 1.1f

/** A gap longer than this between two points is drawn dotted ("no data here"). */
private const val DOTTED_GAP_S = 60.0
/** A gap longer than this, or a new leg, ends the line: what came before is another flight. */
private const val BREAK_GAP_S = 600.0

/** The points after the last break (long gap or new leg), i.e. the current flight. */
fun currentLeg(points: List<TrailPoint>): List<TrailPoint> {
    for (i in points.indices.reversed()) {
        if (i == 0) break
        if (points[i].newLeg || points[i].t - points[i - 1].t > BREAK_GAP_S) return points.subList(i, points.size)
    }
    return points
}

/**
 * Trail lines coloured by altitude (bucketed to 500 ft so a climb gives a handful of features
 * instead of one per point). The trail is cut at the last break ([currentLeg]). Gaps over
 * [DOTTED_GAP_S] go to [gaps] as straight connectors, drawn dotted.
 */
fun trailFeatures(points: List<TrailPoint>, out: MutableList<Feature>, gaps: MutableList<Feature>? = null) {
    val leg = currentLeg(points)
    if (leg.size < 2) return
    fun colorOf(p: TrailPoint) = AltitudeColors.hex(p.alt?.let { it / 500 * 500 }, p.onGround)
    fun emit(run: List<Point>, color: String) {
        if (run.size >= 2) out += Feature.fromGeometry(LineString.fromLngLats(run)).apply { addStringProperty("color", color) }
    }
    var run = mutableListOf(leg[0].toPoint())
    var color = colorOf(leg[0])
    for (i in 1 until leg.size) {
        val prev = leg[i - 1]
        val p = leg[i]
        val pt = p.toPoint()
        if (p.t - prev.t > DOTTED_GAP_S) {
            emit(run, color)
            gaps?.add(Feature.fromGeometry(LineString.fromLngLats(listOf(prev.toPoint(), pt))).apply { addStringProperty("color", color) })
            run = mutableListOf(pt)
            color = colorOf(p)
            continue
        }
        val c = colorOf(p)
        run.add(pt)
        if (c != color) {
            emit(run, color)
            run = mutableListOf(pt)
            color = c
        }
    }
    emit(run, color)
}

private fun TrailPoint.toPoint() = Point.fromLngLat(lon, lat)

fun featureCollection(list: List<Feature>): FeatureCollection = FeatureCollection.fromFeatures(list)

/**
 * Where a plane gets along its current track at its current ground speed, as a great-circle
 * line sampled every minute, plus ticks along it.
 */
fun headingFeatures(
    lat: Double, lon: Double, trackDeg: Double, gsKt: Double, minutes: Int, color: String,
    lines: MutableList<Feature>, ticks: MutableList<Feature>,
) {
    if (minutes <= 0 || gsKt < 30) return
    val metresPerMin = gsKt * 1852.0 / 60.0
    val pts = (0..minutes).map { m -> destination(lat, lon, trackDeg, metresPerMin * m) }
    lines += Feature.fromGeometry(LineString.fromLngLats(pts)).apply { addStringProperty("color", color) }
    // Ticks every minute on short lines, every 5 min up to 15 min, else every 10 min; and one at the end.
    val step = when { minutes <= 5 -> 1; minutes <= 15 -> 5; else -> 10 }
    val at = ((step..minutes step step) + minutes).toSortedSet()
    for (m in at) ticks += Feature.fromGeometry(pts[m]).apply { addStringProperty("color", color) }
}

/** Great-circle destination from a start point, bearing (degrees) and distance (metres). */
private fun destination(lat: Double, lon: Double, bearingDeg: Double, metres: Double): Point {
    val r = 6_371_000.0
    val d = metres / r
    val b = Math.toRadians(bearingDeg)
    val p1 = Math.toRadians(lat)
    val l1 = Math.toRadians(lon)
    val p2 = Math.asin(Math.sin(p1) * Math.cos(d) + Math.cos(p1) * Math.sin(d) * Math.cos(b))
    val l2 = l1 + Math.atan2(Math.sin(b) * Math.sin(d) * Math.cos(p1), Math.cos(d) - Math.sin(p1) * Math.sin(p2))
    return Point.fromLngLat(Math.toDegrees(l2), Math.toDegrees(p2))
}
