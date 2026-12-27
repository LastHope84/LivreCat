package com.example.myebookapp

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** What a PDF annotation is. All coordinates are normalized to the page's base display box. */
internal enum class PdfAnnotationKind { INK, HIGHLIGHT, TEXT, RECT, ELLIPSE, ARROW }

/** The tools offered while annotating a PDF. */
internal enum class PdfAnnotationTool(val label: String) {
    PEN("Pen"),
    HIGHLIGHTER("Marker"),
    TEXT("Text"),
    RECT("Box"),
    ELLIPSE("Oval"),
    ARROW("Arrow"),
    ERASER("Eraser")
}

/** A point in normalized page space: x and y in 0..1, top-left origin. */
internal data class PdfPoint(val x: Float, val y: Float)

internal sealed interface PdfAnnotationPayload {
    data class Strokes(val paths: List<List<PdfPoint>>) : PdfAnnotationPayload
    data class TextBox(
        val x: Float,
        val y: Float,
        val text: String,
        /** Clockwise quarter turns relative to the page's base display orientation. */
        val rotation: Int = 0
    ) : PdfAnnotationPayload
    data class Shape(val x1: Float, val y1: Float, val x2: Float, val y2: Float) : PdfAnnotationPayload
}

internal data class PdfAnnotation(
    val id: Long,
    val bookId: Long,
    val pageIndex: Int,
    val kind: PdfAnnotationKind,
    /** RGB colour without alpha; opacity is kept separately. */
    val color: Int,
    val opacity: Float,
    /** Stroke width or font size, as a fraction of the page's shorter side. */
    val width: Float,
    val payload: PdfAnnotationPayload,
    val createdAt: Long
)

internal data class PdfAnnotationDraft(
    val pageIndex: Int,
    val kind: PdfAnnotationKind,
    val color: Int,
    val opacity: Float,
    val width: Float,
    val payload: PdfAnnotationPayload
)

internal data class PdfTextBounds(val width: Float, val height: Float, val angleDegrees: Float)

/** Encoding between the Room row and the typed payload. */
internal object PdfAnnotationCodec {
    fun encode(payload: PdfAnnotationPayload): String = when (payload) {
        is PdfAnnotationPayload.Strokes -> JSONObject().apply {
            put("paths", JSONArray().apply {
                payload.paths.forEach { path ->
                    put(JSONArray().apply {
                        path.forEach { point ->
                            put(round(point.x)); put(round(point.y))
                        }
                    })
                }
            })
        }.toString()

        is PdfAnnotationPayload.TextBox -> JSONObject().apply {
            put("x", round(payload.x))
            put("y", round(payload.y))
            put("text", payload.text)
            put("rot", payload.rotation)
        }.toString()

        is PdfAnnotationPayload.Shape -> JSONObject().apply {
            put("x1", round(payload.x1)); put("y1", round(payload.y1))
            put("x2", round(payload.x2)); put("y2", round(payload.y2))
        }.toString()
    }

    fun decode(entity: PdfAnnotationEntity): PdfAnnotation? {
        val kind = runCatching { PdfAnnotationKind.valueOf(entity.kind.uppercase()) }.getOrNull() ?: return null
        val payload: PdfAnnotationPayload? = runCatching {
            val json = JSONObject(entity.dataJson)
            when (kind) {
                PdfAnnotationKind.INK, PdfAnnotationKind.HIGHLIGHT -> {
                    val paths = json.optJSONArray("paths") ?: return@runCatching null
                    val decoded = ArrayList<List<PdfPoint>>()
                    for (i in 0 until paths.length()) {
                        val path = paths.optJSONArray(i) ?: continue
                        val points = ArrayList<PdfPoint>()
                        var j = 0
                        while (j + 1 < path.length()) {
                            points.add(PdfPoint(path.optDouble(j).toFloat(), path.optDouble(j + 1).toFloat()))
                            j += 2
                        }
                        if (points.isNotEmpty()) decoded.add(points)
                    }
                    if (decoded.isEmpty()) null else PdfAnnotationPayload.Strokes(decoded)
                }
                PdfAnnotationKind.TEXT -> {
                    val text = json.optString("text", "").ifBlank { null } ?: return@runCatching null
                    PdfAnnotationPayload.TextBox(
                        x = json.optDouble("x", 0.0).toFloat(),
                        y = json.optDouble("y", 0.0).toFloat(),
                        text = text,
                        rotation = Math.floorMod(json.optInt("rot", 0), 4)
                    )
                }
                PdfAnnotationKind.RECT, PdfAnnotationKind.ELLIPSE, PdfAnnotationKind.ARROW ->
                    PdfAnnotationPayload.Shape(
                        x1 = json.optDouble("x1", 0.0).toFloat(),
                        y1 = json.optDouble("y1", 0.0).toFloat(),
                        x2 = json.optDouble("x2", 0.0).toFloat(),
                        y2 = json.optDouble("y2", 0.0).toFloat()
                    )
            }
        }.getOrNull()
        if (payload == null) return null
        return PdfAnnotation(
            id = entity.id,
            bookId = entity.bookId,
            pageIndex = entity.pageIndex,
            kind = kind,
            color = entity.color and 0xFFFFFF,
            opacity = entity.opacity.coerceIn(0f, 1f),
            width = entity.width.coerceAtLeast(0.001f),
            payload = payload,
            createdAt = entity.createdAt
        )
    }

    private fun round(value: Float): Double = (value * 10000.0).toInt() / 10000.0
}

internal fun PdfAnnotation.toEntity(): PdfAnnotationEntity = PdfAnnotationEntity(
    id = id,
    bookId = bookId,
    pageIndex = pageIndex,
    kind = kind.name,
    color = color and 0xFFFFFF,
    opacity = opacity.coerceIn(0f, 1f),
    width = width,
    dataJson = PdfAnnotationCodec.encode(payload),
    createdAt = createdAt
)

internal fun PdfAnnotationDraft.toEntity(bookId: Long, now: Long = System.currentTimeMillis()): PdfAnnotationEntity =
    PdfAnnotationEntity(
        bookId = bookId,
        pageIndex = pageIndex,
        kind = kind.name,
        color = color and 0xFFFFFF,
        opacity = opacity.coerceIn(0f, 1f),
        width = width,
        dataJson = PdfAnnotationCodec.encode(payload),
        createdAt = now
    )

/** Coordinate and hit-testing rules shared by the reader screen and the PDF exporter. */
internal object PdfAnnotationGeometry {
    fun toDisplay(p: PdfPoint, quarterTurns: Int): PdfPoint = when (Math.floorMod(quarterTurns, 4)) {
        1 -> PdfPoint(1f - p.y, p.x)
        2 -> PdfPoint(1f - p.x, 1f - p.y)
        3 -> PdfPoint(p.y, 1f - p.x)
        else -> p
    }

    fun toBase(p: PdfPoint, quarterTurns: Int): PdfPoint = when (Math.floorMod(quarterTurns, 4)) {
        1 -> PdfPoint(p.y, 1f - p.x)
        2 -> PdfPoint(1f - p.x, 1f - p.y)
        3 -> PdfPoint(1f - p.y, p.x)
        else -> p
    }

    /** Rotation of a vector by [degrees] clockwise on screen (y grows downwards). */
    fun rotateClockwise(dx: Float, dy: Float, degrees: Float): PdfPoint {
        val rad = Math.toRadians(degrees.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return PdfPoint(dx * c - dy * s, dx * s + dy * c)
    }

    /** Returns a copy of a text annotation moved to [x], [y] on its page, clamped to the page. */
    fun moveTextBox(annotation: PdfAnnotation, x: Float, y: Float): PdfAnnotation? {
        if (annotation.kind != PdfAnnotationKind.TEXT) return null
        val box = annotation.payload as? PdfAnnotationPayload.TextBox ?: return null
        return annotation.copy(
            payload = box.copy(
                x = x.coerceIn(0f, 1f),
                y = y.coerceIn(0f, 1f)
            )
        )
    }

    fun textBounds(annotation: PdfAnnotation, baseWidth: Float, baseHeight: Float): PdfTextBounds {
        val box = annotation.payload as? PdfAnnotationPayload.TextBox ?: return PdfTextBounds(0f, 0f, 0f)
        val unit = min(baseWidth, baseHeight).coerceAtLeast(1f)
        val font = annotation.width * unit
        val lines = box.text.split('\n')
        val longest = lines.maxOfOrNull { it.length }?.coerceAtLeast(1) ?: 1
        val width = font * 0.56f * longest
        val height = font * 1.25f * lines.size.coerceAtLeast(1)
        return PdfTextBounds(width, height, box.rotation * 90f)
    }

    fun hitTest(
        annotation: PdfAnnotation,
        basePoint: PdfPoint,
        baseWidth: Float,
        baseHeight: Float
    ): Boolean {
        val w = baseWidth.coerceAtLeast(1f)
        val h = baseHeight.coerceAtLeast(1f)
        val unit = min(w, h)
        val px = basePoint.x * w
        val py = basePoint.y * h
        return when (val payload = annotation.payload) {
            is PdfAnnotationPayload.Strokes -> {
                val tolerance = max(annotation.width * unit * 0.65f, unit * 0.014f)
                payload.paths.any { path ->
                    if (path.isEmpty()) return@any false
                    if (path.size == 1) {
                        hypot(px - path[0].x * w, py - path[0].y * h) <= tolerance
                    } else {
                        path.zipWithNext().any { (a, b) ->
                            distanceToSegment(px, py, a.x * w, a.y * h, b.x * w, b.y * h) <= tolerance
                        }
                    }
                }
            }
            is PdfAnnotationPayload.Shape -> when (annotation.kind) {
                PdfAnnotationKind.RECT -> {
                    val left = min(payload.x1, payload.x2) * w
                    val right = max(payload.x1, payload.x2) * w
                    val top = min(payload.y1, payload.y2) * h
                    val bottom = max(payload.y1, payload.y2) * h
                    val tolerance = max(annotation.width * unit * 0.65f, unit * 0.014f)
                    px in (left - tolerance)..(right + tolerance) &&
                        py in (top - tolerance)..(bottom + tolerance)
                }
                PdfAnnotationKind.ELLIPSE -> {
                    val cx = (payload.x1 + payload.x2) * 0.5f * w
                    val cy = (payload.y1 + payload.y2) * 0.5f * h
                    val rx = abs(payload.x2 - payload.x1) * 0.5f * w
                    val ry = abs(payload.y2 - payload.y1) * 0.5f * h
                    if (rx < 0.5f || ry < 0.5f) false
                    else {
                        val nx = (px - cx) / rx
                        val ny = (py - cy) / ry
                        nx * nx + ny * ny <= 1.08f
                    }
                }
                PdfAnnotationKind.ARROW -> {
                    val tolerance = max(annotation.width * unit * 0.65f, unit * 0.014f)
                    val x1 = payload.x1 * w; val y1 = payload.y1 * h
                    val x2 = payload.x2 * w; val y2 = payload.y2 * h
                    val length = hypot(x2 - x1, y2 - y1)
                    if (length < 0.5f) hypot(px - x1, py - y1) <= tolerance
                    else {
                        val head = min(length * 0.22f, max(unit * 0.035f, annotation.width * unit * 3.5f))
                        val left = rotateClockwise(-(x2 - x1) / length * head, -(y2 - y1) / length * head, -30f)
                        val right = rotateClockwise(-(x2 - x1) / length * head, -(y2 - y1) / length * head, 30f)
                        distanceToSegment(px, py, x1, y1, x2, y2) <= tolerance ||
                            distanceToSegment(px, py, x2, y2, x2 + left.x, y2 + left.y) <= tolerance ||
                            distanceToSegment(px, py, x2, y2, x2 + right.x, y2 + right.y) <= tolerance
                    }
                }
                else -> false
            }
            is PdfAnnotationPayload.TextBox -> {
                val bounds = textBounds(annotation, w, h)
                val ax = payload.x * w
                val ay = payload.y * h
                val dx = px - ax
                val dy = py - ay
                val rad = Math.toRadians(bounds.angleDegrees.toDouble())
                val c = cos(rad).toFloat()
                val s = sin(rad).toFloat()
                val localX = dx * c + dy * s
                val localY = -dx * s + dy * c
                val tolerance = max(annotation.width * unit * 0.45f, unit * 0.012f)
                localX in (-tolerance)..(bounds.width + tolerance) &&
                    localY in (-tolerance)..(bounds.height + tolerance)
            }
        }
    }

    private fun distanceToSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val lengthSq = dx * dx + dy * dy
        if (lengthSq <= 0.0001f) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / lengthSq).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }
}
