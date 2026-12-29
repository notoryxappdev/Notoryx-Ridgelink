package app.ridgelink.core

import app.ridgelink.core.map.DenseMeshSample
import app.ridgelink.core.map.HeardWindow
import app.ridgelink.core.map.MapFilter
import app.ridgelink.core.map.MapGlyph
import app.ridgelink.core.map.MapPresentation
import app.ridgelink.core.map.NetworkFilter
import app.ridgelink.core.model.NodeKind
import app.ridgelink.core.model.nodeKindFromMeshCore
import app.ridgelink.core.model.nodeKindFromMeshtasticRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MapPresentationTest {
    private val now = 1_735_430_000L

    @Test
    fun denseSampleHasAboutAHundredPositionedNodes() {
        val nodes = DenseMeshSample.nodes(now)
        val positioned = nodes.count { it.position != null }
        assertTrue(positioned in 95..105)
        assertTrue(nodes.any { it.isLocal })
        assertTrue(nodes.any { it.kind == NodeKind.REPEATER })
        assertTrue(nodes.any { it.kind == NodeKind.ROOM })
        assertTrue(nodes.any { it.kind == NodeKind.SENSOR })
    }

    @Test
    fun lowZoomClustersDenseConnecticutNodes() {
        val markers = MapPresentation.markers(DenseMeshSample.nodes(now), MapFilter(), now)
        val glyphs = MapPresentation.glyphs(markers, zoom = 10.0)
        val clusters = glyphs.filterIsInstance<MapGlyph.Cluster>()
        assertTrue(clusters.isNotEmpty())
        assertTrue(clusters.sumOf { it.count } + glyphs.count { it is MapGlyph.Pin } == markers.size)
        val zoomed = MapPresentation.glyphs(markers, zoom = 15.0)
        assertTrue(zoomed.all { it is MapGlyph.Pin })
        assertEquals(markers.size, zoomed.size)
    }

    @Test
    fun filtersNetworkKindAndHeardWindow() {
        val nodes = DenseMeshSample.nodes(now)
        val meshCore = MapPresentation.markers(nodes, MapFilter(network = NetworkFilter.MESHCORE), now)
        assertTrue(meshCore.isNotEmpty())
        assertTrue(meshCore.all { it.node.protocol.name == "MESHCORE" })

        val repeaters = MapPresentation.markers(nodes, MapFilter(kinds = setOf(NodeKind.REPEATER)), now)
        assertTrue(repeaters.isNotEmpty())
        assertTrue(repeaters.all { it.node.kind == NodeKind.REPEATER })

        val hour = MapPresentation.markers(nodes, MapFilter(heard = HeardWindow.HOUR), now)
        val day = MapPresentation.markers(nodes, MapFilter(heard = HeardWindow.DAY), now)
        assertTrue(hour.size < day.size)
        assertTrue(day.size < MapPresentation.markers(nodes, MapFilter(), now).size)
    }

    @Test
    fun staleNodesFadeAndLocalNodeStaysBright() {
        assertEquals(1f, MapPresentation.opacity(now - 60, now, local = false))
        assertTrue(MapPresentation.opacity(now - 20 * 3_600, now, local = false) < 0.5f)
        assertEquals(1f, MapPresentation.opacity(now - 40 * 3_600, now, local = true))
    }

    @Test
    fun nodeKindsFollowPublicRoleBytes() {
        assertEquals(NodeKind.COMPANION, nodeKindFromMeshCore(1))
        assertEquals(NodeKind.REPEATER, nodeKindFromMeshCore(2))
        assertEquals(NodeKind.ROOM, nodeKindFromMeshCore(3))
        assertEquals(NodeKind.SENSOR, nodeKindFromMeshCore(4))
        assertEquals(NodeKind.REPEATER, nodeKindFromMeshtasticRole("ROUTER"))
        assertEquals(NodeKind.SENSOR, nodeKindFromMeshtasticRole("SENSOR"))
        assertEquals(NodeKind.COMPANION, nodeKindFromMeshtasticRole("CLIENT"))
    }
}
