package com.yantja.app.feature.map

import android.content.res.Resources
import android.graphics.PointF
import android.graphics.RectF
import com.yantja.app.core.model.EntryPoint
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/**
 * Entry pins on the map, clustered by MapLibre's GeoJSON source (docs/ARCHITECTURE.md, "Maps and location").
 * Each feature carries only the entry ID.
 */
internal object EntryMapLayers {
    private const val SOURCE = "yantja-entries"
    private const val CLUSTERS = "yantja-clusters"
    private const val CLUSTER_COUNT = "yantja-cluster-count"
    private const val PINS = "yantja-pins"
    private const val ID = "id"

    /** Past this zoom pins are drawn singly; pins that still overlap are listed together when tapped. */
    private const val CLUSTER_MAX_ZOOM = 16

    fun features(points: List<EntryPoint>): FeatureCollection = FeatureCollection.fromFeatures(
        points.map { point ->
            Feature.fromGeometry(
                Point.fromLngLat(point.longitude, point.latitude),
            ).apply { addStringProperty(ID, point.id) }
        },
    )

    /** Adds the source and layers to [style], replacing any from an earlier load, and returns the source. */
    fun install(style: Style, points: List<EntryPoint>, pin: Int, label: Int, outline: Int): GeoJsonSource {
        listOf(CLUSTER_COUNT, CLUSTERS, PINS).forEach { style.removeLayer(it) }
        style.removeSource(SOURCE)
        val source = GeoJsonSource(
            SOURCE,
            features(points),
            GeoJsonOptions()
                .withCluster(true)
                .withClusterRadius(48)
                .withClusterMaxZoom(CLUSTER_MAX_ZOOM),

        )
        style.addSource(source)

        val isCluster = Expression.has("point_count")
        style.addLayer(
            CircleLayer(CLUSTERS, SOURCE).withFilter(isCluster).withProperties(
                PropertyFactory.circleColor(pin),
                PropertyFactory.circleStrokeColor(outline),
                PropertyFactory.circleStrokeWidth(2f),
                PropertyFactory.circleRadius(
                    Expression.step(
                        Expression.get("point_count"),
                        Expression.literal(16),
                        Expression.stop(10, 20),
                        Expression.stop(100, 26),
                        Expression.stop(1000, 32),
                    ),
                ),
            ),
        )
        style.addLayer(
            SymbolLayer(CLUSTER_COUNT, SOURCE).withFilter(isCluster).withProperties(
                PropertyFactory.textField(Expression.toString(Expression.get("point_count_abbreviated"))),
                PropertyFactory.textFont(fontStack(style)),
                PropertyFactory.textSize(13f),
                PropertyFactory.textColor(label),
                PropertyFactory.textAllowOverlap(true),
                PropertyFactory.textIgnorePlacement(true),
            ),
        )
        style.addLayer(
            CircleLayer(PINS, SOURCE).withFilter(Expression.not(isCluster)).withProperties(
                PropertyFactory.circleColor(pin),
                PropertyFactory.circleRadius(8f),
                PropertyFactory.circleStrokeColor(outline),
                PropertyFactory.circleStrokeWidth(2f),
            ),
        )
        return source
    }

    /**
     * Entry IDs under a tap at [screen], with a finger-sized margin: every member of a tapped cluster, or every pin
     * in reach (entries written at the same spot overlap even at full zoom). Empty when nothing is there.
     */
    fun idsAt(map: MapLibreMap, source: GeoJsonSource, screen: PointF): List<String> {
        val slop = 24f * density()
        val box = RectF(screen.x - slop, screen.y - slop, screen.x + slop, screen.y + slop)
        map.queryRenderedFeatures(box, CLUSTERS).firstOrNull()?.let { cluster ->
            return source.getClusterLeaves(cluster, Long.MAX_VALUE, 0L).features()
                .orEmpty()
                .mapNotNull { it.getStringProperty(ID) }
        }
        return map.queryRenderedFeatures(box, PINS).mapNotNull { it.getStringProperty(ID) }.distinct()
    }

    /**
     * A font stack the style's own labels use. A glyph server serves only the fonts its style names, and a label in a
     * font it lacks stalls the whole source, so the cluster counts borrow one rather than use MapLibre's default.
     */
    private fun fontStack(style: Style): Array<String> = style.layers
        .asSequence()
        .filterIsInstance<SymbolLayer>()
        .mapNotNull { layer -> runCatching { layer.textFont.value }.getOrNull()?.takeIf { it.isNotEmpty() } }
        .firstOrNull()
        ?: arrayOf("Noto Sans Regular")

    /** Moves the camera to show every point. */
    fun fit(map: MapLibreMap, points: List<EntryPoint>) {
        if (points.size == 1) {
            val only = points.single()
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(only.latitude, only.longitude), 12.0))
            return
        }
        val bounds = LatLngBounds.Builder().includes(points.map { LatLng(it.latitude, it.longitude) }).build()
        if (bounds.latitudeSpan == 0.0 && bounds.longitudeSpan == 0.0) {
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(bounds.center, 12.0))
        } else {
            map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, (48 * density()).toInt()))
        }
    }

    private fun density(): Float = Resources.getSystem().displayMetrics.density
}
