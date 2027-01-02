package com.kbrianps.busones

import com.kbrianps.busones.core.model.Resting
import com.kbrianps.busones.core.data.whyEmpty
import com.kbrianps.busones.core.data.serviceDay
import com.kbrianps.busones.core.data.glide
import com.kbrianps.busones.core.data.estimatePosition
import com.kbrianps.busones.core.data.Spot
import com.kbrianps.busones.core.data.stopGroups
import com.kbrianps.busones.core.data.mergeSameName
import com.kbrianps.busones.core.model.StopNearby
import com.kbrianps.busones.core.data.matchStops
import com.kbrianps.busones.core.data.linesPreview
import com.kbrianps.busones.core.data.LiveLine
import com.kbrianps.busones.core.data.PinnedBus
import com.kbrianps.busones.core.data.RawFix
import com.kbrianps.busones.core.data.assignColors
import com.kbrianps.busones.core.data.cleanBuses
import com.kbrianps.busones.core.data.destinations
import com.kbrianps.busones.core.data.goesTo
import com.kbrianps.busones.core.data.isSilent
import com.kbrianps.busones.core.data.mergeBuses
import com.kbrianps.busones.core.data.overviewBuses
import com.kbrianps.busones.core.data.parseIsoMs
import com.kbrianps.busones.core.data.parseItsPage
import com.kbrianps.busones.core.data.serviceCodeCandidates
import com.kbrianps.busones.core.data.togglePinnedBus
import com.kbrianps.busones.core.data.watchedLines
import com.kbrianps.busones.core.geo.buildGeometry
import com.kbrianps.busones.core.geo.decodePolyline
import com.kbrianps.busones.core.geo.haversineM
import com.kbrianps.busones.core.geo.headingAlong
import com.kbrianps.busones.core.geo.lineDirForBus
import com.kbrianps.busones.core.geo.matchLines
import com.kbrianps.busones.core.geo.nextStopAlong
import com.kbrianps.busones.core.geo.project
import com.kbrianps.busones.core.geo.stopsAway
import com.kbrianps.busones.core.model.Bus
import com.kbrianps.busones.core.model.LineDetail
import com.kbrianps.busones.core.model.LineDir
import com.kbrianps.busones.core.model.LineSummary
import com.kbrianps.busones.core.model.Pt
import com.kbrianps.busones.core.model.StopItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLogicTest {
    @Test
    fun decodesGooglePolyline() {
        val pts = decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(3, pts.size)
        assertEquals(38.5, pts[0].lat, 1e-4)
        assertEquals(-120.2, pts[0].lon, 1e-4)
        assertEquals(43.252, pts[2].lat, 1e-4)
        assertEquals(-126.453, pts[2].lon, 1e-4)
    }

    @Test
    fun projectionFindsAlongAndOffset() {
        val geom = buildGeometry(listOf(Pt(-22.90, -43.20), Pt(-22.90, -43.19)))
        val on = geom.project(-22.90, -43.195)
        assertNotNull(on)
        assertEquals(geom.totalM / 2, on!!.alongM, 20.0)
        assertEquals(0.0, on.distanceM, 5.0)

        val off = geom.project(-22.901, -43.195)!!
        assertTrue(off.distanceM > 100.0)
        assertTrue(off.alongM in 0.0..geom.totalM)
    }

    @Test
    fun nextStopCountsFromCurrentPosition() {
        val stops = listOf(
            StopItem("a", 0.0, 0.0, "A", 0.0, ""),
            StopItem("b", 0.0, 0.0, "B", 500.0, ""),
            StopItem("c", 0.0, 0.0, "C", 900.0, ""),
        )
        val (next, count) = nextStopAlong(stops, 100.0)!!
        assertEquals("b", next.id)
        assertEquals(1, count)
        // Para a parada C, o ônibus em 100 m ainda tem B e C pela frente.
        assertEquals(2, stopsAway(stops, 2, 100.0))
        // Já passou de C: null
        assertNull(stopsAway(stops, 2, 950.0))
    }

    private fun line(): LineDetail {
        val dirs = listOf(
            LineDir(
                index = 0, dirId = 0, circular = false, headsign = "Castelo", lengthM = 1000.0,
                shapeId = "shp0", plannedKmh = 8.0,
                geometry = buildGeometry(listOf(Pt(-22.90, -43.20), Pt(-22.90, -43.19))),
                stops = listOf(
                    StopItem("s1", -22.90, -43.20, "Início", 0.0, ""),
                    StopItem("s2", -22.90, -43.195, "Meio", 520.0, ""),
                ),
            ),
            LineDir(
                index = 1, dirId = 1, circular = false, headsign = "Bairro", lengthM = 1000.0,
                shapeId = "shp1", plannedKmh = 8.0,
                geometry = buildGeometry(listOf(Pt(-22.90, -43.19), Pt(-22.90, -43.20))),
                stops = listOf(StopItem("s3", -22.90, -43.19, "Outro", 0.0, "")),
            ),
        )
        return LineDetail("474", "Teste", 700, 0xFF1DA527.toInt(), 0xFFFFFFFF.toInt(), dirs)
    }

    @Test
    fun directionComesFromShapeThenDirectionThenSentido() {
        val l = line()
        assertEquals(0, lineDirForBus(l, "shp0", null, ""))
        assertEquals(1, lineDirForBus(l, "shp1", null, ""))
        assertEquals(1, lineDirForBus(l, "", 1, ""))
        assertEquals(1, lineDirForBus(l, "", null, "volta"))
        assertEquals(0, lineDirForBus(l, "", null, "ida"))
        // Caso real da 312: shape_id contraditório de outro fornecedor não
        // troca o sentido — o sentido do feed manda.
        assertEquals(1, lineDirForBus(l, "shp0", null, "volta"))
        assertEquals(0, lineDirForBus(l, "shp1", null, "ida"))
    }

    @Test
    fun serviceCodeFallbackNeverStealsAnotherCatalogLine() {
        val catalog = setOf("010", "10", "007", "474")
        // "010" é uma linha; não pode cair em "10" (BRT), que também existe.
        assertEquals(listOf("010"), serviceCodeCandidates("010", catalog))
        // "10" também não deve virar "010".
        assertEquals(listOf("10"), serviceCodeCandidates("10", catalog))
        // "7" pode tentar "007" só se "007" não for consultado como outra linha?
        // "007" existe no catálogo, então "7" sozinho.
        assertEquals(listOf("7"), serviceCodeCandidates("7", catalog))
        // "007" pode tentar "7" porque "7" não é uma linha do catálogo.
        assertEquals(listOf("007", "7"), serviceCodeCandidates("007", catalog))
    }

    @Test
    fun variantWithoutShapeChoosesClosestGeometry() {
        val dirA = LineDir(
            index = 0, dirId = 0, circular = false, headsign = "A", lengthM = 1000.0,
            shapeId = "shpA", plannedKmh = 8.0,
            geometry = buildGeometry(listOf(Pt(-22.90, -43.20), Pt(-22.90, -43.19))),
            stops = emptyList(),
        )
        val dirB = dirA.copy(
            index = 1,
            shapeId = "shpB",
            geometry = buildGeometry(listOf(Pt(-22.91, -43.20), Pt(-22.91, -43.19))),
        )
        val l = LineDetail("11", "Variante", 700, 0, 0, listOf(dirA, dirB))
        // Perto da variante B, sem shape_id: escolhe B.
        assertEquals(1, lineDirForBus(l, "", 0, "ida", -22.91, -43.195))
        // Perto da variante A: escolhe A.
        assertEquals(0, lineDirForBus(l, "", 0, "ida", -22.90, -43.195))
        // Com shape_id, o shape manda.
        assertEquals(1, lineDirForBus(l, "shpB", 0, "ida", -22.90, -43.195))
    }

    @Test
    fun hygieneDeduplicatesByVehicleDropsStaleAndResolvesStops() {
        val l = line()
        val now = parseIsoMs("2026-12-30T12:00:00Z")!!
        val fresh = now - 20_000
        val old = now - 11 * 60_000
        val rows = listOf(
            RawFix("v1", "zirix", "onibus", "474", "ida", -22.90, -43.1955, 12.0, 90.0, "shp0", 0, fresh - 10_000, "NOMINAL"),
            RawFix("v1", "conecta", "onibus", "474", "ida", -22.90, -43.1955, 14.0, 90.0, "shp0", 0, fresh, "NOMINAL"),
            RawFix("v2", "zirix", "onibus", "474", "volta", -22.90, -43.195, 0.0, 270.0, "shp1", 1, old, "NOMINAL"),
            RawFix("v3", "zirix", "vlt", "474", "ida", -22.90, -43.195, 0.0, 0.0, "shp0", 0, fresh, "NOMINAL"),
        )
        val buses = cleanBuses(l, setOf("474"), rows, now)
        assertEquals(1, buses.size)
        val bus = buses[0]
        assertEquals("v1", bus.id)
        assertEquals(fresh, bus.fixAtMs)
        assertEquals("conecta", bus.vendor)
        assertEquals(0, bus.dirIndex)
        assertTrue(bus.alongM!! > 200.0)
        assertEquals("s2", bus.nextStop!!.id)
        assertNotNull(bus.distanceToNextStopM)
    }

    private fun bus(id: String, fixAt: Long, along: Double = 0.0) = Bus(
        id = id, lineCode = "474", vendor = "zirix", mode = "onibus", sentido = "ida",
        lat = -22.90, lon = -43.195, speedKmh = 10.0, bearingDeg = 90.0, shapeId = "shp0",
        directionId = 0, fixAtMs = fixAt, dirIndex = 0, alongM = along, nextStop = null,
        distanceToNextStopM = null, stopsToNext = null,
    )

    @Test
    fun mergeKeepsLastFixDuringStubAndDropsOnlyByAge() {
        val now = parseIsoMs("2026-12-30T12:00:00Z")!!
        val old = bus("v1", now - 20_000, along = 100.0)
        // Stub do minuto aberto: leitura vazia não apaga o ônibus visto há 20 s.
        val kept = mergeBuses(listOf(old), emptyList(), now)
        assertEquals(1, kept.size)
        assertEquals("v1", kept[0].id)
        // Passados mais de 10 min sem fix, some.
        assertTrue(mergeBuses(listOf(old), emptyList(), now + 11 * 60_000).isEmpty())
        // Fix novo do mesmo veículo substitui o antigo.
        val newer = bus("v1", now - 5_000, along = 300.0)
        val merged = mergeBuses(listOf(old), listOf(newer), now)
        assertEquals(1, merged.size)
        assertEquals(300.0, merged[0].alongM)
    }

    @Test
    fun parsesItsPageAndIgnoresInvalidRows() {
        val body = """
            {"minuto_utc":"2026-12-30T12:00:00Z","next_cursor":null,
             "providers_status":{"zirix":"ok"},
             "data":[
               {"id_veiculo":"v1","fornecedor":"zirix","modo":"onibus","servico":"474","sentido":"ida",
                "latitude":-22.9,"longitude":-43.2,"velocidade":10.5,"direcao":90.0,"shape_id":"shp0",
                "direction_id":0,"datetime":"2026-12-30T12:00:00Z","qualidade_sinal":"NOMINAL"},
               {"id_veiculo":"bad","latitude":"x","longitude":-43.2,"datetime":"2026-12-30T12:00:00Z"}
             ]}
        """.trimIndent()
        val page = parseItsPage(body, serverOffsetMs = 0)
        assertEquals(1, page.rows.size)
        assertEquals("474", page.rows[0].service)
        assertEquals("shp0", page.rows[0].shapeId)
        assertEquals("ok", page.providers["zirix"])
        assertTrue(page.rows[0].speedKmh == 10.5)
    }

    @Test
    fun searchIsAccentInsensitiveAndPrioritizesCode() {
        val lines = listOf(
            LineSummary("2334", "Campo Grande - Castelo", 200, 0, 0),
            LineSummary("474", "Jacaré - Copacabana", 700, 0, 0),
            LineSummary("010", "Bairro de Fátima - Central", 700, 0, 0),
            LineSummary("LECD133", "Executivo Centro", 200, 0, 0),
        )
        assertEquals("474", matchLines(lines, "jaca").first().code)
        assertEquals("010", matchLines(lines, "fatima").first().code)
        assertEquals("2334", matchLines(lines, "2334").first().code)
        assertEquals("LECD133", matchLines(lines, "lecd").first().code)
        assertEquals(1, matchLines(lines, "copacabana").size)
    }

    @Test
    fun haversineIsSaneInRio() {
        val d = haversineM(Pt(-22.9068, -43.1729), Pt(-22.9068, -43.1729))
        assertEquals(0.0, d, 1e-6)
        val oneKm = haversineM(Pt(-22.9068, -43.1729), Pt(-22.9068, -43.1639))
        assertTrue(oneKm in 850.0..950.0)
    }

    @Test
    fun pinningBusesTogglesAndRespectsLimit() {
        val one = togglePinnedBus(emptyList(), "474", "A1")
        assertEquals(listOf(PinnedBus("474", "A1")), one)
        assertEquals(emptyList<PinnedBus>(), togglePinnedBus(one!!, "474", "A1"))
        val full = listOf(PinnedBus("474", "A1"), PinnedBus("312", "B1"), PinnedBus("908", "C1"))
        assertNull(togglePinnedBus(full, "410", "D1"))
        assertEquals(listOf("312", "474"), watchedLines(listOf("312"), one))
    }

    @Test
    fun overviewShowsWholePinnedLinesAndOnlyPinnedBusesOfOthers() {
        val now = 1_000_000_000L
        fun line(code: String) = LineDetail(code, code, 700, 0, 0, emptyList())
        fun bus(id: String, code: String, fixAt: Long) = Bus(
            id, code, "", "onibus", "", -22.9, -43.2, null, null, "", null, fixAt, null, null, null, null, null,
        )
        val live = mapOf(
            "474" to LiveLine(line("474"), listOf(bus("A1", "474", now), bus("A2", "474", now))),
            "312" to LiveLine(line("312"), listOf(bus("B1", "312", now), bus("B2", "312", now - 11 * 60_000L))),
        )
        val shown = overviewBuses(live, listOf("312"), listOf(PinnedBus("474", "A1")), emptyMap(), now)
        assertEquals(listOf("B1" to false, "A1" to true), shown.map { it.bus.id to it.pinned })
    }

    @Test
    fun overviewRespectsDirectionChoiceButKeepsPinnedBus() {
        val now = 1_000_000_000L
        fun bus(id: String, dir: Int) = Bus(
            id, "474", "", "onibus", "", -22.9, -43.2, null, null, "", null, now, dir, null, null, null, null,
        )
        val live = mapOf("474" to LiveLine(LineDetail("474", "474", 700, 0, 0, listOf(end(0, "Centro"), end(1, "Bairro"))), listOf(bus("A1", 0), bus("A2", 1), bus("A3", 0))))
        val shown = overviewBuses(live, listOf("474"), listOf(PinnedBus("474", "A1")), mapOf("474" to 1), now)
        assertEquals(listOf("A1", "A2"), shown.map { it.bus.id })
    }

    @Test
    fun headingFollowsRouteAndColorsStayUnique() {
        val geom = buildGeometry(listOf(Pt(-22.90, -43.20), Pt(-22.90, -43.19), Pt(-22.89, -43.19)))
        assertEquals(90.0, headingAlong(geom, 300.0)!!, 1.0)
        assertTrue(headingAlong(geom, geom.totalM)!! < 1.0)
        val colors = assignColors(emptyMap(), listOf("474", "312", "908"))
        assertEquals(mapOf("312" to 1, "908" to 2, "410" to 0), assignColors(colors, listOf("312", "908", "410")))
    }

    @Test
    fun busIsSilentAfterTwoMinutesWithoutGps() {
        val bus = Bus("A1", "474", "", "onibus", "", -22.9, -43.2, null, null, "", null, 0L, 0, null, null, null, null)
        assertTrue(!bus.isSilent(119_000L))
        assertTrue(bus.isSilent(121_000L))
    }

    private fun end(index: Int, headsign: String) =
        LineDir(index, index % 2, false, headsign, 0.0, "s$index", null, buildGeometry(emptyList()), emptyList())

    @Test
    fun destinationsMergeVariantsWithTheSameName() {
        val names = listOf("Terminal Gentileza", "Penha", "Penha", "Terminal Gentileza")
        val brt = LineDetail("80", "80", 702, 0, 0, names.mapIndexed(::end))
        assertEquals(listOf("Term. Gentileza", "Penha"), brt.destinations().map { it.name })
        assertEquals(listOf(false, true, true, false), (0..3).map { brt.goesTo(it, 1) })
        assertTrue(brt.goesTo(0, null))
        assertTrue(brt.goesTo(null, 1))
    }

    @Test
    fun stopSearchMergesNeighboursAndRanksByName() {
        fun stop(id: String, lat: Double, name: String) = StopItem(id, lat, -43.2, name, 0.0, "")
        val groups = stopGroups(
            listOf(
                stop("a", -22.9, "Praça da Bandeira"), stop("b", -22.901, "Praça da Bandeira"),
                stop("c", -22.8, "Praça da Bandeira"), stop("d", -22.9, "Bandeira"), stop("e", -22.9, "Sem linha"),
            ),
            mapOf("a" to listOf("1", "2"), "b" to listOf("2", "3"), "c" to listOf("9"), "d" to listOf("4")),
        )
        assertEquals(listOf("1", "2", "3"), groups.first().lines)
        assertEquals(listOf("d", "a", "c"), matchStops(groups, "BANDEIRA").map { it.id })
        assertTrue(matchStops(groups, "ba").isEmpty())
        val near = listOf("Central" to listOf("1"), "Sé" to listOf("3"), "CENTRAL" to listOf("1", "2"))
            .mapIndexed { i, (name, lines) -> StopNearby("$i", name, 0.0, 0.0, i.toDouble(), lines) }
        assertEquals(listOf("0" to listOf("1", "2"), "1" to listOf("3")), mergeSameName(near).map { it.id to it.lines })
        assertEquals("Passa 1", linesPreview(listOf("1")))
        assertEquals("Passam 1, 2, 3, 4 e mais 2", linesPreview(listOf("1", "2", "3", "4", "5", "6")))
    }

    private val road = LineDetail("11", "R", 700, 0, 0, listOf(
        LineDir(0, 0, false, "Centro", 0.0, "s", null, buildGeometry(listOf(Pt(-22.90, -43.20), Pt(-22.90, -43.10))), emptyList(), listOf(listOf(0, 5, 23, 15), listOf(1, 6, 22, 30))),
    ))
    private val at = 1_800_000_000_000L

    private fun seen(lat: Double, lon: Double, speed: Double, secondsAgo: Int = 10, previous: List<Bus> = emptyList()): Bus =
        cleanBuses(road, setOf("11"), listOf(RawFix("x", "", "onibus", "11", "ida", lat, lon, speed, null, "", 0, at - secondsAgo * 1000L, "")), at, previousBuses = previous).single()

    @Test
    fun hidesGarageAndStrayBuses() {
        assertEquals(null, seen(-22.90, -43.15, 0.0).idle)
        assertEquals(Resting.AWAY, seen(-22.904, -43.15, 0.0).idle)
        assertEquals(null, seen(-22.904, -43.15, 30.0).idle)
        assertEquals(null, seen(-22.904, -43.15, 30.0).alongM)
        assertEquals(Resting.AWAY, seen(-22.95, -43.15, 30.0).idle)
        assertEquals(null, seen(-22.902, -43.20, 0.0).idle)
        assertEquals(null, seen(-22.904, -43.15, 0.0, 10, listOf(seen(-22.904, -43.15, 30.0, 100))).idle)
        assertEquals(Resting.AWAY, seen(-22.904, -43.15, 0.0, 10, listOf(seen(-22.904, -43.15, 30.0, 300))).idle)
        assertEquals(Resting.GARAGE, seen(-22.952, -43.349, 0.0).idle)
    }

    @Test
    fun movesTheBusAlongTheRouteBetweenReadings() {
        val rolling = seen(-22.90, -43.15, 36.0, 20)
        assertEquals(rolling.alongM!! + 180, estimatePosition(road, rolling, at).alongM!!, 1.0)
        assertEquals(rolling.alongM!! + 810, estimatePosition(road, rolling, at + 3_600_000).alongM!!, 1.0)
        assertEquals(road.dirs[0].geometry.totalM, estimatePosition(road, seen(-22.90, -43.10, 60.0), at).alongM!!, 0.001)
        val behind = Spot(Pt(-22.90, -43.15), 100.0, null, 0)
        val ahead = Spot(Pt(-22.90, -43.1496), 141.0, null, 0)
        assertEquals(ahead, glide(ahead, behind))
        assertEquals(110.25, glide(behind, ahead).alongM!!, 0.001)
        assertEquals(ahead, glide(null, ahead))
    }

    @Test
    fun explainsWhyThereIsNoBus() {
        fun why(local: String, resting: Int = 0, offline: Boolean = false, failed: Boolean = false, dirs: List<LineDir> = road.dirs) =
            whyEmpty("11", dirs, "desta linha", resting, java.time.Instant.parse("$local:00-03:00").toEpochMilli(), offline, failed)
        assertEquals(listOf(0, 1, 2, 2, 2, 2, 2), listOf("2027-01-04", "2027-01-02", "2027-01-03", "2027-01-01", "2027-02-09", "2027-03-26", "2027-05-27").map { serviceDay(java.time.LocalDate.parse(it)) })
        assertTrue("Volta às 5h" in why("2027-01-04T04:10"))
        assertTrue("Volta amanhã às 5h" in why("2027-01-04T23:10"))
        assertTrue("Volta segunda às 5h" in why("2027-01-02T23:10"))
        assertTrue("um a cada 15 min" in why("2027-01-04T12:00"))
        assertTrue("Um está na garagem" in why("2027-01-04T12:00", resting = 1))
        assertTrue(why("2027-01-04T12:00", offline = true, failed = true).startsWith("Sem internet"))
        assertTrue("Prefeitura não respondeu" in why("2027-01-04T12:00", failed = true))
        assertEquals("Nenhum ônibus desta linha está transmitindo agora.", why("2027-01-04T12:00", dirs = emptyList()))
    }
}
