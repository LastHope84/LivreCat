"""PDF pen, highlighter, text and shape annotations."""
import re
import sqlite3
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
DB = (SRC / 'BookDatabase.kt').read_text()
ANNOT = (SRC / 'PdfAnnotations.kt').read_text()
EXPORT = (SRC / 'PdfAnnotationExport.kt').read_text()
PAGE = (SRC / 'PageReaderActivity.kt').read_text()
FILEOPENER = (SRC / 'FileOpener.kt').read_text()
BACKUP = (SRC / 'BackupRestore.kt').read_text()
MAIN = (SRC / 'MainActivity.kt').read_text()
GUIDE = (SRC / 'UserGuideScreen.kt').read_text()
DOC = (ROOT / 'docs/USER_GUIDE.md').read_text()
README = (ROOT / 'README.md').read_text()
CHANGELOG = (ROOT / 'CHANGELOG.md').read_text()
ROADMAP = (ROOT / 'docs/ROADMAP.md').read_text()
JVM = (ROOT / 'app/src/test/java/com/example/myebookapp/PdfAnnotationsTest.kt').read_text()

VERSION = int(re.search(r'version = (\d+)', DB).group(1))


class PdfAnnotationSchemaTest(unittest.TestCase):
    def test_migration_creates_the_annotations_table(self):
        self.assertEqual(VERSION, 18)
        self.assertIn('data class PdfAnnotationEntity(', DB)
        self.assertIn('tableName = "pdf_annotations"', DB)
        self.assertIn('Migration(16, 17)', DB)
        self.assertIn('M1617', DB)
        self.assertIn('CREATE TABLE IF NOT EXISTS `pdf_annotations`', DB)
        self.assertIn('FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE', DB)
        self.assertIn('CREATE INDEX IF NOT EXISTS `index_pdf_annotations_bookId` ON `pdf_annotations` (`bookId`)', DB)
        self.assertIn('CREATE INDEX IF NOT EXISTS `index_pdf_annotations_bookId_pageIndex`', DB)
        create = re.search(r'(CREATE TABLE IF NOT EXISTS `pdf_annotations`.*?CASCADE\))', DB, re.S)
        old = sqlite3.connect(':memory:')
        old.execute('PRAGMA foreign_keys = ON')
        old.execute('CREATE TABLE books (id INTEGER PRIMARY KEY)')
        old.execute('INSERT INTO books(id) VALUES (1)')
        old.execute(create.group(1))
        old.execute("INSERT INTO pdf_annotations(bookId, pageIndex, kind, color, opacity, width, dataJson, createdAt) VALUES (1, 0, 'INK', 0, 1.0, 0.006, '{}', 1)")
        self.assertEqual(1, old.execute('SELECT COUNT(*) FROM pdf_annotations').fetchone()[0])
        old.execute('DELETE FROM books WHERE id = 1')
        self.assertEqual(0, old.execute('SELECT COUNT(*) FROM pdf_annotations').fetchone()[0])
        old.close()

    def test_dao_and_entity_fields_cover_all_annotation_tools(self):
        for token in (
            '@Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertPdfAnnotation',
            'fun observePdfAnnotations(bookId: Long)',
            'suspend fun getPdfAnnotationsForBookOnce(bookId: Long)',
            'suspend fun deletePdfAnnotation(id: Long)',
            'suspend fun getAllPdfAnnotationsOnce()',
            'suspend fun restorePdfAnnotations(',
            'suspend fun deleteAllPdfAnnotations()',
        ):
            self.assertIn(token, DB)
        for kind in ('INK', 'HIGHLIGHT', 'TEXT', 'RECT', 'ELLIPSE', 'ARROW'):
            self.assertIn(kind, ANNOT)
        for tool in ('PEN(', 'HIGHLIGHTER(', 'TEXT(', 'RECT(', 'ELLIPSE(', 'ARROW(', 'ERASER('):
            self.assertIn(tool, ANNOT)

    def test_annotation_codec_geometry_and_hit_testing_exist(self):
        for token in (
            'object PdfAnnotationCodec', 'fun encode(payload: PdfAnnotationPayload): String',
            'fun decode(entity: PdfAnnotationEntity): PdfAnnotation?',
            'fun toDisplay(p: PdfPoint, quarterTurns: Int)',
            'fun toBase(p: PdfPoint, quarterTurns: Int)',
            'fun moveTextBox(annotation: PdfAnnotation, x: Float, y: Float): PdfAnnotation?',
            'fun hitTest(',
            'data class TextBox(', 'data class Shape(', 'data class Strokes(',
        ):
            self.assertIn(token, ANNOT)
        for name in (
            'codecRoundTripsStrokesShapesAndText',
            'baseAndDisplayCoordinatesAreInverseForAllQuarterTurns',
            'hitTestingFindsStrokesShapesAndTextBoxes',
            'movingTextBoxChangesOnlyPositionAndStaysOnThePage',
        ):
            self.assertIn(name, JVM)


class PdfAnnotationWiringTest(unittest.TestCase):
    def test_reader_has_toolbar_dialog_and_gestures(self):
        for token in (
            'R.drawable.ic_pdf_annotate',
            'annotationTool', 'PdfAnnotationTool',
            'PdfAnnotationBar(', 'PdfAnnotationTextDialog(',
            'undoPdfAnnotation()', 'addPdfAnnotation(', 'deletePdfAnnotation(',
            'editPdfText(', 'movePdfText(', 'beginAnnotationText(', 'editAnnotationText(',
            'BackHandler(enabled = annotationTool != null)',
            'userScrollEnabled = !zoomed && annotationTool == null',
            'val pinching = pressed > 1',
            'val oneFingerPan = !annotating && scale > 1f',
            'val palmBlocked = annotating',
            'PointerType.Stylus', 'PointerType.Eraser',
            'isStylusPointer(', 'awaitAnnotationDown(',
            'stylusBlocksTouch()', 'stylusPressed', 'stylusHovering', 'lastStylusAt',
            'SystemClock.uptimeMillis()', 'PointerEventPass.Initial', 'change.isConsumed',
            'contentPoint(position)',
            'PdfTextMove(',
            'onAddAnnotation = { addPdfAnnotation(it) }',
            'onDeleteAnnotation = { deletePdfAnnotation(it) }',
            'onRequestText = { point -> beginAnnotationText(index, point) }',
            'onEditText = { editAnnotationText(it) }',
            'onMoveText = { annotation, point -> movePdfText(annotation, point.x, point.y) }',
            'drawPdfStrokes(', 'drawPdfShape(', 'drawPdfText(',
            'PdfAnnotationGeometry.hitTest(',
            'annotationTint(annotation.color, 1f)',
            'PdfAnnotationGeometry.toDisplay(point, quarterTurns)',
            'PdfAnnotationGeometry.toBase(PdfPoint(nx, ny), quarterTurns)',
        ):
            self.assertIn(token, PAGE)
        self.assertIn('annotationMode = annotationTool != null', PAGE)
        self.assertIn('onToggleAnnotation = if (book != null) ({ toggleAnnotationMode() }) else null', PAGE)

    def test_toolbar_offers_pen_marker_text_shapes_eraser_colour_size_undo_and_done(self):
        start = PAGE.index('private fun PdfAnnotationBar(')
        body = PAGE[start:start + 5000]
        for label in ('PdfAnnotationTool.entries', 'PDF_ANNOTATION_COLORS', 'listOf("S", "M", "L")',
                      'onUndo', 'onPrev', 'onNext', '"Done"', '"Undo"'):
            self.assertIn(label, body)
        self.assertIn('Tap the page to place text', body)
        self.assertIn('drag it to move', body)
        self.assertIn('Pinch to zoom', body)
        self.assertIn('a stylus ignores your palm', body)
        self.assertIn('Tap an annotation to remove it', body)

    def test_share_exports_annotated_pdf_copy_and_keeps_original(self):
        for token in (
            'PdfAnnotationExport.export(context, source, annotations, dest)',
            'dao.getPdfAnnotationsForBookOnce(book.id)',
            'PdfAnnotationCodec.decode(it)',
            'PdfTextSource.textFile(context, book.uriString, book.fileSize, book.lastModified)',
            'suspend fun prepareShareIntent', 'suspend fun prepareKindleEmailIntent',
            'suspend fun prepareLocalSendFile',
            'PdfAnnotationExport.export(context, source, annotations, pdfDest)',
        ):
            self.assertIn(token, FILEOPENER)
        for token in (
            'PDFBoxResourceLoader.init(context.applicationContext)',
            'PDDocument.load(', 'PDPageContentStream.AppendMode.APPEND',
            'PDExtendedGraphicsState()', 'setStrokingAlphaConstant(',
            'setLineJoinStyle(1)', 'setLineCapStyle(1)',
            'PDType0Font.load(document', 'PDType1Font.HELVETICA',
            'Matrix.getRotateInstance(theta, lineX, lineY)',
            'drawStrokes(', 'drawShape(', 'drawText(',
            'closeAndStroke()', 'setStrokingColor(r, g, b)',
        ):
            self.assertIn(token, EXPORT)
        self.assertIn('if (annotations.isEmpty())', EXPORT)
        self.assertIn('source.copyTo(destination, overwrite = true)', EXPORT)
        self.assertIn('original file is never changed', EXPORT)
        self.assertIn('withContext(Dispatchers.IO) { FileOpener.prepareShareIntent(ctx, listOf(b)) }', MAIN)

    def test_backup_keeps_annotations(self):
        for token in (
            'dao.getAllPdfAnnotationsOnce()',
            'put("pdfAnnotations"',
            'library.optJSONArray("pdfAnnotations")',
            'private fun PdfAnnotationEntity.toJson()',
            'private fun JSONObject.toPdfAnnotation()',
            'dao.deleteAllPdfAnnotations()',
            'dao.restorePdfAnnotations(pdfAnnotations)',
        ):
            self.assertIn(token, BACKUP)

    def test_guides_and_readme_describe_pdf_annotations(self):
        for text in (GUIDE, DOC):
            self.assertIn('Annotate a PDF', text)
            self.assertIn('Pen draws freehand', text)
            self.assertIn('Marker draws a broad translucent highlight', text)
            self.assertIn('Text places a text box', text)
            self.assertIn('Pinch with two fingers to zoom while annotating', text)
            self.assertIn('dragging a text box moves it', text)
            self.assertIn('resting fingers and your palm are ignored', text)
            self.assertIn('Box, Oval and Arrow', text)
            self.assertIn('Eraser removes', text)
            self.assertIn('travel in backups', text)
            self.assertIn('annotated copy', text)
            self.assertIn('LocalSend', text)
        self.assertIn('PDF annotations', README)
        self.assertIn('PDF annotations', CHANGELOG)
        self.assertIn('v2.3.0', ROADMAP)


if __name__ == '__main__':
    unittest.main()
