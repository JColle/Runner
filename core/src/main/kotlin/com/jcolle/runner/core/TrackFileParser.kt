package com.jcolle.runner.core

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import javax.xml.parsers.DocumentBuilderFactory

class TrackFileException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Reads the GPX and TCX files that Huawei Health and most other running apps export. */
object TrackFileParser {
    fun parse(xml: String): List<TrackPoint> {
        // Track files never need a DOCTYPE, and refusing it rules out XML entity attacks.
        if (xml.contains("<!DOCTYPE", ignoreCase = true)) throw TrackFileException("This file isn't a plain GPX or TCX file.")
        val root = try {
            val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml.trimStart('\uFEFF').trim()))).documentElement
        } catch (e: Exception) {
            throw TrackFileException("This file couldn't be read as GPX or TCX.", e)
        }
        val points = when (root.name()) {
            "gpx" -> root.descendants("trkseg").flatMapIndexed { i, seg -> seg.descendants("trkpt").mapNotNull { gpxPoint(it, i) } }
            "TrainingCenterDatabase" -> root.descendants("Track").flatMapIndexed { i, track -> track.descendants("Trackpoint").mapNotNull { tcxPoint(it, i) } }
            else -> throw TrackFileException("Only GPX and TCX files can be imported.")
        }
        if (points.size < 2) throw TrackFileException("This file has no recorded route with times in it.")
        return points
    }

    private fun gpxPoint(node: Element, segment: Int): TrackPoint? {
        return TrackPoint(
            lat = node.getAttribute("lat").toDoubleOrNull() ?: return null,
            lon = node.getAttribute("lon").toDoubleOrNull() ?: return null,
            timeMs = node.childText("time")?.let(::parseTime) ?: return null,
            ele = node.childText("ele")?.toDoubleOrNull(),
            segment = segment,
            heartRate = node.descendants("hr").firstOrNull()?.textContent?.trim()?.toDoubleOrNull()?.toInt(),
        )
    }

    private fun tcxPoint(node: Element, segment: Int): TrackPoint? {
        val position = node.descendants("Position").firstOrNull() ?: return null
        return TrackPoint(
            lat = position.childText("LatitudeDegrees")?.toDoubleOrNull() ?: return null,
            lon = position.childText("LongitudeDegrees")?.toDoubleOrNull() ?: return null,
            timeMs = node.childText("Time")?.let(::parseTime) ?: return null,
            ele = node.childText("AltitudeMeters")?.toDoubleOrNull(),
            segment = segment,
            heartRate = node.descendants("HeartRateBpm").firstOrNull()?.childText("Value")?.toDoubleOrNull()?.toInt(),
        )
    }

    /** Both formats say times are UTC, so a time without a zone is read as UTC. */
    private fun parseTime(text: String): Long? =
        runCatching { Instant.parse(text) }
            .recoverCatching { OffsetDateTime.parse(text).toInstant() }
            .recoverCatching { LocalDateTime.parse(text).toInstant(ZoneOffset.UTC) }
            .getOrNull()?.toEpochMilli()

    private fun Node.name(): String = localName ?: nodeName.substringAfter(':')

    private fun Element.descendants(name: String): List<Element> {
        val found = mutableListOf<Element>()
        fun visit(node: Node) {
            var child = node.firstChild
            while (child != null) {
                if (child is Element) {
                    if (child.name() == name) found += child
                    visit(child)
                }
                child = child.nextSibling
            }
        }
        visit(this)
        return found
    }

    private fun Element.childText(name: String): String? {
        var child = firstChild
        while (child != null) {
            if (child is Element && child.name() == name) return child.textContent.trim()
            child = child.nextSibling
        }
        return null
    }
}
