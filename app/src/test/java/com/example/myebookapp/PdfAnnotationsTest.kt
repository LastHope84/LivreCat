package com.example.myebookapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfAnnotationsTest {
    @Test fun codecRoundTripsStrokesShapesAndText() {
        val strokes = PdfAnnotationEntity(
            bookId = 7, pageIndex = 2, kind = "INK", color = 0xE53935,
            opacity = 1f, width = 0.006f,
            dataJson = PdfAnnotationCodec.encode(
                PdfAnnotationPayload.Strokes(listOf(listOf(PdfPoint(0.1f, 0.2f), PdfPoint(0.3f, 0.4f))))
            )
        )
        val decodedStrokes = PdfAnnotationCodec.decode(strokes)
        assertNotNull(decodedStrokes)
        val paths = (decodedStrokes!!.payload as PdfAnnotationPayload.Strokes).paths
        assertEquals(1, paths.size)
        assertEquals(0.1f, paths[0][0].x, 0.001f)
        assertEquals(0.4f, paths[0][1].y, 0.001f)

        val shape = PdfAnnotationEntity(
            bookId = 7, pageIndex = 2, kind = "ARROW", color = 0x1E88E5,
            opacity = 0.8f, width = 0.01f,
            dataJson = PdfAnnotationCodec.encode(PdfAnnotationPayload.Shape(0.2f, 0.3f, 0.7f, 0.8f))
        )
        val decodedShape = PdfAnnotationCodec.decode(shape)
        val box = decodedShape!!.payload as PdfAnnotationPayload.Shape
        assertEquals(0.7f, box.x2, 0.001f)
        assertEquals(0x1E88E5, decodedShape.color)

        val text = PdfAnnotationEntity(
            bookId = 7, pageIndex = 2, kind = "TEXT", color = 0x212121,
            opacity = 1f, width = 0.026f,
            dataJson = PdfAnnotationCodec.encode(PdfAnnotationPayload.TextBox(0.15f, 0.25f, "Ciao\nmondo", 3))
        )
        val decodedText = PdfAnnotationCodec.decode(text)
        val textBox = decodedText!!.payload as PdfAnnotationPayload.TextBox
        assertEquals("Ciao\nmondo", textBox.text)
        assertEquals(3, textBox.rotation)
        assertEquals(0xFF212121.toInt(), decodedText.toEntity().color or (0xFF shl 24))
    }

    @Test fun baseAndDisplayCoordinatesAreInverseForAllQuarterTurns() {
        val base = PdfPoint(0.23f, 0.71f)
        for (turns in 0..3) {
            val display = PdfAnnotationGeometry.toDisplay(base, turns)
            val back = PdfAnnotationGeometry.toBase(display, turns)
            assertEquals(base.x, back.x, 0.0001f)
            assertEquals(base.y, back.y, 0.0001f)
            assertTrue(display.x in 0f..1f && display.y in 0f..1f)
        }
    }

    @Test fun hitTestingFindsStrokesShapesAndTextBoxes() {
        val stroke = PdfAnnotation(
            id = 1, bookId = 1, pageIndex = 0, kind = PdfAnnotationKind.INK,
            color = 0x212121, opacity = 1f, width = 0.006f,
            payload = PdfAnnotationPayload.Strokes(listOf(listOf(PdfPoint(0.2f, 0.2f), PdfPoint(0.8f, 0.2f)))),
            createdAt = 1
        )
        assertTrue(PdfAnnotationGeometry.hitTest(stroke, PdfPoint(0.5f, 0.21f), 600f, 800f))
        assertFalse(PdfAnnotationGeometry.hitTest(stroke, PdfPoint(0.5f, 0.6f), 600f, 800f))

        val rect = stroke.copy(
            kind = PdfAnnotationKind.RECT,
            width = 0.01f,
            payload = PdfAnnotationPayload.Shape(0.2f, 0.3f, 0.6f, 0.5f)
        )
        assertTrue(PdfAnnotationGeometry.hitTest(rect, PdfPoint(0.4f, 0.4f), 600f, 800f))
        assertFalse(PdfAnnotationGeometry.hitTest(rect, PdfPoint(0.8f, 0.4f), 600f, 800f))

        val text = stroke.copy(
            kind = PdfAnnotationKind.TEXT,
            width = 0.03f,
            payload = PdfAnnotationPayload.TextBox(0.1f, 0.1f, "Note", 0)
        )
        assertTrue(PdfAnnotationGeometry.hitTest(text, PdfPoint(0.14f, 0.115f), 600f, 800f))
        assertFalse(PdfAnnotationGeometry.hitTest(text, PdfPoint(0.7f, 0.7f), 600f, 800f))
    }

    @Test fun movingTextBoxChangesOnlyPositionAndStaysOnThePage() {
        val text = PdfAnnotation(
            id = 3, bookId = 1, pageIndex = 0, kind = PdfAnnotationKind.TEXT,
            color = 0x212121, opacity = 1f, width = 0.03f,
            payload = PdfAnnotationPayload.TextBox(0.1f, 0.2f, "Note", 1),
            createdAt = 1
        )
        val moved = PdfAnnotationGeometry.moveTextBox(text, 0.45f, 0.6f)
        assertNotNull(moved)
        val box = moved!!.payload as PdfAnnotationPayload.TextBox
        assertEquals(0.45f, box.x, 0.0001f)
        assertEquals(0.6f, box.y, 0.0001f)
        assertEquals("Note", box.text)
        assertEquals(1, box.rotation)
        assertEquals(3L, moved.id)

        val clamped = PdfAnnotationGeometry.moveTextBox(text, 2f, -1f)!!
        val cbox = clamped.payload as PdfAnnotationPayload.TextBox
        assertEquals(1f, cbox.x, 0.0001f)
        assertEquals(0f, cbox.y, 0.0001f)

        val shape = text.copy(kind = PdfAnnotationKind.RECT, payload = PdfAnnotationPayload.Shape(0f, 0f, 1f, 1f))
        assertNull(PdfAnnotationGeometry.moveTextBox(shape, 0.2f, 0.2f))
    }
}
