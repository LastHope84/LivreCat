package com.example.myebookapp
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.paging.PagingSource
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "books", indices = [Index("uriString", unique = true), Index("title"), Index("series"), Index("lastOpenedAt"), Index("format"), Index("metadataExtracted"), Index("scanRootUri"), Index("scanParentId")])
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uriString: String, val fileName: String, val format: String,
    val fileSize: Long, val lastModified: Long, val title: String,
    val author: String, val publishingDate: String, val publisher: String,
    val language: String, val coverPath: String?, val lastLocatorJson: String?,
    val progressPercent: Double, val lastOpenedAt: Long, val metadataExtracted: Boolean,
    val series: String? = null, val seriesIndex: Double? = null, val tags: String? = null,
    // Set when the user saved corrections in the app; sharing then exports a rewritten EPUB.
    val metadataEdited: Boolean = false,
    // Full-size copy of a replacement cover, kept only for exported copies.
    val exportCoverPath: String? = null,
    val isFavorite: Boolean = false,
    val readingStatus: String = "NEW",
    // Filled by the scanner so a subfolder can be removed without guessing from its name.
    val scanRootUri: String? = null,
    val scanParentId: String? = null,
    // The original format of a file that was converted to EPUB on import
    // (TXT, HTML, FB2, DOC, DOCX, RTF, ODT), or "CREATED" for books written
    // with Create a new EPUB; null for ordinary books.
    val sourceFormat: String? = null,
    // True for files received with Receive via LocalSend, so the automatic shelf can find them.
    val receivedViaLocalSend: Boolean = false,
    // Personal reading journal: 0 means not rated yet, 1..5 stars once rated.
    val rating: Int = 0,
    val journalNotes: String? = null,
    // Personal thoughts and opinions about the book, separate from its notes.
    val journalOpinion: String? = null,
    // Whether this book has been added to the curated reading journal shelf.
    val inJournal: Boolean = false,
    // True once the book has left the library; only its independent reading
    // journal page (cover, rating, notes, thoughts, opinions, quotes) remains.
    val journalOnly: Boolean = false
)

@Fts4(contentEntity = BookEntity::class)
@Entity(tableName = "books_fts")
data class BookFtsEntity(
    val author: String,
    val publisher: String,
    val series: String?,
    val tags: String?,
    val title: String
)

@Entity(tableName = "custom_shelves", indices = [Index(value = ["name"], unique = true)])
data class CustomShelf(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String
)

@Entity(
    tableName = "custom_shelf_books", primaryKeys = ["shelfId", "bookId"],
    foreignKeys = [
        ForeignKey(entity = CustomShelf::class, parentColumns = ["id"], childColumns = ["shelfId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["bookId"], onDelete = ForeignKey.CASCADE)
    ], indices = [Index("bookId")]
)
data class CustomShelfBook(val shelfId: Long, val bookId: Long)
data class CustomShelfWithCount(val id: Long, val name: String, val bookCount: Int)
data class InitialCount(val initial: String, val bookCount: Int)
data class SourceFormatCount(val sourceFormat: String, val bookCount: Int)
data class NameCount(val name: String, val bookCount: Int)
data class BookmarkWithBook(
    val bookmarkId: Long,
    val bookId: Long,
    val bookTitle: String,
    val locatorJson: String?,
    val pageIndex: Int?,
    val label: String?,
    val createdAt: Long
)

// Both endpoints are real book IDs; deleting either endpoint deletes only this link.
@Entity(tableName = "conversion_links", foreignKeys = [
    ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["sourceBookId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["outputBookId"], onDelete = ForeignKey.CASCADE)
], indices = [Index("outputBookId")])
data class ConversionLink(@PrimaryKey val sourceBookId: Long, val outputBookId: Long)

// Saved passages. locatorJson reopens an EPUB quote; pageIndex reopens a PDF one.
@Entity(
    tableName = "quotes",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["bookId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("bookId")]
)
data class QuoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val text: String,
    val locatorJson: String? = null,
    val pageIndex: Int? = null,
    val label: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    /** A thought of your own attached to the passage; null when there is none. */
    val note: String? = null,
    /** Highlight colour name; null means the default yellow. */
    val highlightColor: String? = null
)

// A plain "come back to this" marker, independent of quotes: no text, just a
// position. locatorJson reopens an EPUB bookmark, pageIndex a PDF or comic one.
@Entity(
    tableName = "bookmarks",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["bookId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("bookId")]
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val locatorJson: String? = null,
    val pageIndex: Int? = null,
    val label: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

// Handwriting, shapes and text placed on a PDF page in the in-app annotator.
@Entity(
    tableName = "pdf_annotations",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["bookId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("bookId"), Index(value = ["bookId", "pageIndex"])]
)
data class PdfAnnotationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val pageIndex: Int,
    val kind: String,
    val color: Int,
    val opacity: Float,
    val width: Float,
    val dataJson: String,
    val createdAt: Long = System.currentTimeMillis()
)

// One sitting with a book. Written when the reader is opened and closed, and
// never sent anywhere: reading statistics stay on the device.
@Entity(
    tableName = "reading_sessions",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["bookId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("bookId"), Index("startedAt")]
)
data class ReadingSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val startedAt: Long,
    val endedAt: Long
)

data class ReadingTotal(val bookId: Long, val title: String, val author: String, val millis: Long)

// A library entry the user removed. Folder scans skip it until it is restored
// or added again, so "Remove from Library" stays removed.
@Entity(tableName = "removed_books", indices = [Index("identity")])
data class RemovedBook(
    @PrimaryKey val uriString: String,
    val identity: String,
    val fileName: String,
    val removedAt: Long
)

// A document ID identifies the file even when it is reachable through another root.
fun bookIdentity(uriString: String): String = runCatching {
    val uri = Uri.parse(uriString)
    val authority = uri.authority ?: return@runCatching uriString
    "$authority|${DocumentsContract.getDocumentId(uri)}"
}.getOrDefault(uriString)

data class ExtractedBookMeta(val id: Long, val title: String, val author: String, val publishingDate: String, val publisher: String, val language: String, val coverPath: String?, val series: String?, val seriesIndex: Double?, val tags: String?)
data class BookDuplicateRow(val id: Long, val uriString: String, val fileName: String, val fileSize: Long, val lastOpenedAt: Long, val progressPercent: Double, val hasCover: Boolean)

// Leaves room for other query parameters on SQLite builds with a 999-variable limit.
private const val BULK_ID_CHUNK_SIZE = 500

@Dao
interface BookDao {
    @Query("SELECT * FROM books WHERE id = :id LIMIT 1") suspend fun getByIdOnce(id: Long): BookEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putConversionLink(link: ConversionLink)
    @Query("DELETE FROM conversion_links WHERE sourceBookId = :sourceBookId") suspend fun removeConversionLink(sourceBookId: Long): Int

    // Call only after successful output writing and indexing, with the exact IDs.
    @Transaction suspend fun recordSuccessfulConversion(sourceBookId: Long, outputBookId: Long) {
        require(sourceBookId != outputBookId) { "Source and output must be different books." }
        val source = requireNotNull(getByIdOnce(sourceBookId)) { "Source book is missing." }
        val output = requireNotNull(getByIdOnce(outputBookId)) { "Output book is missing." }
        require(source.format.uppercase() in setOf("MOBI", "AZW3")) { "Source must be MOBI or AZW3." }
        require(output.format.uppercase() == "EPUB") { "Output must be EPUB." }
        putConversionLink(ConversionLink(sourceBookId, outputBookId))
    }
    @Query("INSERT OR IGNORE INTO custom_shelf_books (shelfId, bookId) SELECT shelfId, :outputBookId FROM custom_shelf_books WHERE bookId = :sourceBookId")
    suspend fun copyCustomShelfMemberships(sourceBookId: Long, outputBookId: Long)

    // Index, copy shelf state only for a newly inserted output, and link as one transaction.
    // An existing output may have user-edited state: never replace or merge it.
    @Transaction suspend fun indexConvertedOutput(sourceBookId: Long, sourceUri: String, entry: BookEntity): BookEntity {
        val source = requireNotNull(getByIdOnce(sourceBookId)) { "Source book is missing." }
        require(source.uriString == sourceUri) { "Source no longer matches the library entry." }
        require(sourceUri != entry.uriString) { "Converted output has the same URI as the source." }
        require(entry.format.uppercase() == "EPUB") { "Output must be EPUB." }
        val insertedId = insertIgnore(entry.copy(isFavorite = source.isFavorite, readingStatus = source.readingStatus))
        val output = requireNotNull(getByUri(entry.uriString)) { "Could not add the converted book to the library." }
        require(output.format.uppercase() == "EPUB") { "Output entry is not EPUB." }
        if (insertedId != -1L) {
            check(output.id == insertedId) { "Output no longer matches the inserted entry." }
            copyCustomShelfMemberships(source.id, output.id)
        }
        if (source.format.uppercase() in setOf("MOBI", "AZW3")) {
            recordSuccessfulConversion(source.id, output.id)
        }
        return output
    }
    @Query("SELECT * FROM custom_shelves ORDER BY name COLLATE NOCASE, id") fun observeCustomShelves(): Flow<List<CustomShelf>>
    @Query("SELECT s.id, s.name, COUNT(CASE WHEN sb.bookId IS NOT NULL AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = sb.bookId)) THEN 1 END) AS bookCount FROM custom_shelves s LEFT JOIN custom_shelf_books sb ON s.id = sb.shelfId GROUP BY s.id, s.name ORDER BY s.name COLLATE NOCASE, s.id") fun observeCustomShelvesWithCounts(showConvertedOriginals: Boolean = false): Flow<List<CustomShelfWithCount>>
    @Query("SELECT shelfId FROM custom_shelf_books WHERE bookId = :bookId") fun observeShelfIdsForBook(bookId: Long): Flow<List<Long>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun createCustomShelf(shelf: CustomShelf): Long
    @Query("DELETE FROM custom_shelves WHERE id = :shelfId") suspend fun deleteCustomShelf(shelfId: Long): Int
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addBookToCustomShelf(membership: CustomShelfBook): Long
    @Query("DELETE FROM custom_shelf_books WHERE shelfId = :shelfId AND bookId = :bookId") suspend fun removeBookFromCustomShelf(shelfId: Long, bookId: Long): Int
    @Query("SELECT books.* FROM books JOIN custom_shelf_books ON books.id = custom_shelf_books.bookId WHERE books.journalOnly = 0 AND custom_shelf_books.shelfId = :shelfId AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun customShelfPaged(shelfId: Long, showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT books.* FROM books JOIN custom_shelf_books ON books.id = custom_shelf_books.bookId JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND custom_shelf_books.shelfId = :shelfId AND books_fts MATCH :q AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun searchCustomShelfPaged(shelfId: Long, q: String, showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertIgnoreBatch(books: List<BookEntity>): List<Long>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertIgnore(book: BookEntity): Long
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  uriString = :u LIMIT 1") suspend fun getByUri(u: String): BookEntity?

    // Backup/restore: read every row, then replace the library in one transaction.
    @Query("SELECT * FROM books ORDER BY id") suspend fun getAllBooksOnce(): List<BookEntity>
    @Query("SELECT * FROM custom_shelves ORDER BY id") suspend fun getAllCustomShelvesOnce(): List<CustomShelf>
    @Query("SELECT * FROM custom_shelf_books") suspend fun getAllShelfBooksOnce(): List<CustomShelfBook>
    @Query("SELECT * FROM conversion_links") suspend fun getAllConversionLinksOnce(): List<ConversionLink>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun restoreBooks(books: List<BookEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun restoreCustomShelves(shelves: List<CustomShelf>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun restoreShelfBooks(rows: List<CustomShelfBook>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun restoreConversionLinks(links: List<ConversionLink>)
    @Query("DELETE FROM conversion_links") suspend fun deleteAllConversionLinks()
    @Query("DELETE FROM custom_shelf_books") suspend fun deleteAllShelfBooks()
    @Query("DELETE FROM custom_shelves") suspend fun deleteAllCustomShelves()
    @Query("DELETE FROM books") suspend fun deleteAllBooks()

    // FTS4 merges its index segments; prefix searches get faster after scans.
    @Query("INSERT INTO books_fts(books_fts) VALUES('optimize')") suspend fun optimizeSearchIndex()
    @Query("SELECT * FROM books WHERE id = :id LIMIT 1") fun observeById(id: Long): Flow<BookEntity?>
    @Query("UPDATE books SET isFavorite = :favorite WHERE id = :id") suspend fun setFavorite(id: Long, favorite: Boolean): Int
    @Query("UPDATE books SET isFavorite = :favorite WHERE id IN (:ids)") suspend fun setFavoriteForIdsChunk(ids: List<Long>, favorite: Boolean): Int
    @Transaction suspend fun setFavoriteForIds(ids: List<Long>, favorite: Boolean): Int {
        val unique = ids.distinct()
        var count = 0
        for (chunk in unique.chunked(BULK_ID_CHUNK_SIZE)) count += setFavoriteForIdsChunk(chunk, favorite)
        check(count == unique.size) { "Some selected books are no longer in the library." }
        return count
    }
    @Query("UPDATE books SET readingStatus = :status WHERE id = :id AND :status IN ('NEW', 'TBR', 'READING', 'FINISHED')") suspend fun setReadingStatus(id: Long, status: String): Int
    @Query("UPDATE books SET rating = :rating WHERE id = :id AND :rating BETWEEN 0 AND 5") suspend fun setJournalRating(id: Long, rating: Int): Int
    @Query("UPDATE books SET journalNotes = :notes WHERE id = :id") suspend fun setJournalNotes(id: Long, notes: String?): Int
    @Query("UPDATE books SET journalOpinion = :opinion WHERE id = :id") suspend fun setJournalOpinion(id: Long, opinion: String?): Int
    @Query("UPDATE books SET inJournal = :inJournal WHERE id = :id") suspend fun setInJournal(id: Long, inJournal: Boolean): Int
    @Query("UPDATE books SET inJournal = :inJournal WHERE id IN (:ids)") suspend fun setInJournalForIdsChunk(ids: List<Long>, inJournal: Boolean): Int
    @Transaction suspend fun setInJournalForIds(ids: List<Long>, inJournal: Boolean): Int {
        val unique = ids.distinct()
        var count = 0
        for (chunk in unique.chunked(BULK_ID_CHUNK_SIZE)) count += setInJournalForIdsChunk(chunk, inJournal)
        check(count == unique.size) { "Some selected books are no longer in the library." }
        return count
    }
    @Query("SELECT id FROM books WHERE id IN (:ids) AND inJournal = 1") suspend fun getInJournalIdsChunk(ids: List<Long>): List<Long>
    @Transaction suspend fun getInJournalIds(ids: List<Long>): Set<Long> {
        val out = HashSet<Long>()
        for (chunk in ids.distinct().chunked(BULK_ID_CHUNK_SIZE)) out += getInJournalIdsChunk(chunk)
        return out
    }
    @Query("SELECT inJournal FROM books WHERE id = :id LIMIT 1") suspend fun isInJournal(id: Long): Boolean?
    @Query("DELETE FROM custom_shelf_books WHERE bookId = :bookId") suspend fun clearBookCustomShelves(bookId: Long)
    @Query("DELETE FROM bookmarks WHERE bookId = :bookId") suspend fun deleteBookmarksForBook(bookId: Long)
    @Query("DELETE FROM pdf_annotations WHERE bookId = :bookId") suspend fun deletePdfAnnotationsForBook(bookId: Long)
    @Query("DELETE FROM reading_sessions WHERE bookId = :bookId") suspend fun deleteReadingSessionsForBook(bookId: Long)
    @Query("DELETE FROM conversion_links WHERE sourceBookId = :bookId OR outputBookId = :bookId") suspend fun deleteConversionLinksForBook(bookId: Long)
    @Query("UPDATE books SET journalOnly = 1, uriString = 'journal://entry/' || id, exportCoverPath = NULL, lastLocatorJson = NULL, scanRootUri = NULL, scanParentId = NULL, metadataEdited = 0, isFavorite = 0, lastOpenedAt = 0 WHERE id = :id AND inJournal = 1") suspend fun detachJournalBookRow(id: Long): Int
    // A deleted book that is in the reading journal keeps its page (cover,
    // rating, notes, thoughts, opinions and quotes) as a journal-only entry.
    // Everything else about it leaves the library.
    @Transaction suspend fun detachJournalBooks(ids: List<Long>) {
        for (id in ids.distinct()) {
            if (isInJournal(id) != true) continue
            clearBookCustomShelves(id)
            deleteBookmarksForBook(id)
            deletePdfAnnotationsForBook(id)
            deleteReadingSessionsForBook(id)
            deleteConversionLinksForBook(id)
            detachJournalBookRow(id)
        }
    }
    @Transaction suspend fun deleteOrDetachBook(id: Long) {
        if (isInJournal(id) == true) detachJournalBooks(listOf(id)) else deleteById(id)
    }
    @Query("SELECT * FROM books WHERE uriString IN (:uris)") suspend fun getByUrisChunk(uris: List<String>): List<BookEntity>
    @Query("SELECT * FROM books WHERE books.inJournal = 1 AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY title COLLATE NOCASE, id") fun observeJournalBooks(showConvertedOriginals: Boolean = false): Flow<List<BookEntity>>
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY title COLLATE NOCASE, id") fun observeLibraryBooks(showConvertedOriginals: Boolean = false): Flow<List<BookEntity>>
    @Query("SELECT COUNT(*) FROM books WHERE inJournal = 1") fun observeJournalledCount(): Flow<Int>

    // Automatic transitions change only the shelf, never the ebook or other metadata.
    @Query("UPDATE books SET readingStatus = 'READING' WHERE uriString = :uri AND readingStatus IN ('NEW', 'TBR')")
    suspend fun markStarted(uri: String): Int

    // Do not overwrite a manual NEW/TBR/FINISHED selection when an async event arrives.
    @Query("UPDATE books SET readingStatus = 'FINISHED' WHERE uriString = :uri AND readingStatus = 'READING'")
    suspend fun markFinished(uri: String): Int

    @Query("SELECT * FROM books WHERE id IN (:ids)") suspend fun getByIdsChunk(ids: List<Long>): List<BookEntity>
    @Transaction suspend fun getByIds(ids: List<Long>): List<BookEntity> {
        val books = mutableListOf<BookEntity>()
        for (chunk in ids.distinct().chunked(BULK_ID_CHUNK_SIZE)) books.addAll(getByIdsChunk(chunk))
        return books
    }
    @Query("SELECT id FROM books WHERE books.journalOnly = 0 AND  (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun getAllIds(showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT uriString FROM books WHERE journalOnly = 0") suspend fun getAllUris(): List<String>
    @Query("UPDATE books SET scanRootUri=:root, scanParentId=:parent WHERE uriString=:uri AND (scanRootUri IS NULL OR scanParentId IS NULL)")
    suspend fun updateScanProvenance(uri: String, root: String, parent: String): Int
    @Transaction suspend fun updateScanProvenanceBatch(items: List<BookEntity>) {
        for (book in items) {
            val root = book.scanRootUri ?: continue
            val parent = book.scanParentId ?: continue
            updateScanProvenance(book.uriString, root, parent)
        }
    }
    @Query("SELECT COUNT(*) FROM books WHERE books.journalOnly = 0 AND  substr(uriString, 1, length(:prefix)) = :prefix") suspend fun countByUriPrefix(prefix: String): Int
    @Query("DELETE FROM books WHERE substr(uriString, 1, length(:prefix)) = :prefix") suspend fun deleteByUriPrefix(prefix: String): Int
    @Query("SELECT COUNT(*) FROM books WHERE books.journalOnly = 0 AND  scanRootUri = :root AND scanParentId IN (:parentIds)") suspend fun countByScanFolders(root: String, parentIds: List<String>): Int
    @Query("DELETE FROM books WHERE scanRootUri = :root AND scanParentId IN (:parentIds)") suspend fun deleteByScanFolders(root: String, parentIds: List<String>): Int
    @Query("DELETE FROM books WHERE uriString IN (:uris)") suspend fun deleteByUrisChunk(uris: List<String>): Int
    @Transaction suspend fun deleteByUris(uris: List<String>): Int {
        var total = 0
        for (chunk in uris.distinct().chunked(400)) {
            val rows = getByUrisChunk(chunk)
            val journalIds = rows.filter { it.inJournal }.map { it.id }
            val plainUris = rows.filterNot { it.inJournal }.map { it.uriString }
            if (journalIds.isNotEmpty()) {
                detachJournalBooks(journalIds)
                total += journalIds.size
            }
            if (plainUris.isNotEmpty()) total += deleteByUrisChunk(plainUris)
        }
        return total
    }
    @Query("SELECT id FROM books WHERE books.journalOnly = 0 AND  isFavorite = 1 AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun getFavoriteIds(showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT id FROM books WHERE books.journalOnly = 0 AND  readingStatus = :status AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun getStatusIds(status: String, showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT books.id FROM books JOIN custom_shelf_books ON books.id = custom_shelf_books.bookId WHERE books.journalOnly = 0 AND custom_shelf_books.shelfId = :shelfId AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun getCustomShelfBookIds(shelfId: Long, showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT id, uriString, fileName, fileSize, lastOpenedAt, progressPercent, (coverPath IS NOT NULL) AS hasCover FROM books WHERE books.journalOnly = 0 AND  fileSize > 0") suspend fun getDuplicateCandidates(): List<BookDuplicateRow>
    @Query("SELECT LOWER(fileName) || '|' || fileSize FROM books WHERE books.journalOnly = 0 AND  fileSize > 0") suspend fun getAllNameSizeKeys(): List<String>
    @Query("SELECT COUNT(*) FROM books WHERE books.journalOnly = 0 AND  format IN ('EPUB', 'CBZ', 'CBR', 'PDF') AND metadataExtracted = 0") suspend fun countPendingMetadata(): Int
    @Query("SELECT COUNT(*) FROM books WHERE books.journalOnly = 0") suspend fun countAllBooks(): Int
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  format IN ('EPUB', 'CBZ', 'CBR', 'PDF') AND metadataExtracted = 0 AND id > :afterId ORDER BY id ASC LIMIT :limit") suspend fun getPendingMetadataAfter(afterId: Long, limit: Int): List<BookEntity>
    @Query("UPDATE books SET metadataExtracted = 1 WHERE id = :id AND metadataExtracted = 0") suspend fun markMetadataFailed(id: Long): Int
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  lastOpenedAt > 0 AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY lastOpenedAt DESC LIMIT 1") suspend fun getLastOpenedOnce(showConvertedOriginals: Boolean = false): BookEntity?
    @Query("SELECT COUNT(*) FROM books WHERE books.journalOnly = 0 AND  (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") fun observeTotalCount(showConvertedOriginals: Boolean = false): Flow<Int>
    @Query("SELECT COUNT(*) FROM books WHERE books.journalOnly = 0 AND  format IN ('EPUB', 'CBZ', 'CBR', 'PDF') AND metadataExtracted = 0 AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") fun observePendingMetadataCount(showConvertedOriginals: Boolean = false): Flow<Int>
    @Query("SELECT COUNT(*) FROM books WHERE books.journalOnly = 0 AND  format NOT IN ('EPUB', 'CBZ', 'CBR', 'PDF') AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") fun observeToConvertCount(showConvertedOriginals: Boolean = false): Flow<Int>
    @Query("SELECT COUNT(*) FROM books WHERE books.journalOnly = 0 AND  isFavorite = 1 AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") fun observeFavoriteCount(showConvertedOriginals: Boolean = false): Flow<Int>
    @Query("SELECT COUNT(*) FROM books WHERE books.journalOnly = 0 AND  readingStatus = :status AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") fun observeStatusCount(status: String, showConvertedOriginals: Boolean = false): Flow<Int>
    @Query("SELECT COUNT(*) FROM books WHERE books.journalOnly = 0 AND  (lastOpenedAt > 0 OR id IN (SELECT outputBookId FROM conversion_links)) AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") fun observeRecentCount(showConvertedOriginals: Boolean = false): Flow<Int>

    // Built-in shelves: format collections and books outside every custom shelf.
    @Query("SELECT COUNT(*) FROM books WHERE books.journalOnly = 0 AND  format IN (:formats) AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") fun observeFormatCount(formats: List<String>, showConvertedOriginals: Boolean = false): Flow<Int>
    @Query("SELECT COUNT(*) FROM books WHERE books.journalOnly = 0 AND  NOT EXISTS (SELECT 1 FROM custom_shelf_books sb WHERE sb.bookId = books.id) AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") fun observeUnshelvedCount(showConvertedOriginals: Boolean = false): Flow<Int>
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  format IN (:formats) AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun formatPaged(formats: List<String>, showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT books.* FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books_fts MATCH :q AND books.format IN (:formats) AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun searchFormatPaged(q: String, formats: List<String>, showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT id FROM books WHERE books.journalOnly = 0 AND  format IN (:formats) AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun getFormatIds(formats: List<String>, showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT books.id FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books_fts MATCH :q AND books.format IN (:formats) AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun searchFormatIds(q: String, formats: List<String>, showConvertedOriginals: Boolean = false): List<Long>
    // Format shelves for files converted on import: the original format is kept
    // beside the EPUB so these shelves can find them again.
    @Query("SELECT sourceFormat, COUNT(*) AS bookCount FROM books WHERE books.journalOnly = 0 AND  sourceFormat IS NOT NULL AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) GROUP BY sourceFormat") fun observeSourceFormatCounts(showConvertedOriginals: Boolean = false): Flow<List<SourceFormatCount>>
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  sourceFormat = :sourceFormat AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun sourceFormatPaged(sourceFormat: String, showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT books.* FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books_fts MATCH :q AND books.sourceFormat = :sourceFormat AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun searchSourceFormatPaged(q: String, sourceFormat: String, showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT id FROM books WHERE books.journalOnly = 0 AND  sourceFormat = :sourceFormat AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun getSourceFormatIds(sourceFormat: String, showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT books.id FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books_fts MATCH :q AND books.sourceFormat = :sourceFormat AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun searchSourceFormatIds(q: String, sourceFormat: String, showConvertedOriginals: Boolean = false): List<Long>
    // Automatic shelf for files received with Receive via LocalSend.
    @Query("SELECT COUNT(*) FROM books WHERE books.journalOnly = 0 AND  receivedViaLocalSend = 1 AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") fun observeReceivedViaLocalSendCount(showConvertedOriginals: Boolean = false): Flow<Int>
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  receivedViaLocalSend = 1 AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun receivedViaLocalSendPaged(showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT books.* FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books_fts MATCH :q AND books.receivedViaLocalSend = 1 AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun searchReceivedViaLocalSendPaged(q: String, showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT id FROM books WHERE books.journalOnly = 0 AND  receivedViaLocalSend = 1 AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun getReceivedViaLocalSendIds(showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT books.id FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books_fts MATCH :q AND books.receivedViaLocalSend = 1 AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun searchReceivedViaLocalSendIds(q: String, showConvertedOriginals: Boolean = false): List<Long>
    @Query("UPDATE books SET receivedViaLocalSend = 1 WHERE id = :id") suspend fun markReceivedViaLocalSend(id: Long): Int
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  NOT EXISTS (SELECT 1 FROM custom_shelf_books sb WHERE sb.bookId = books.id) AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun unshelvedPaged(showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT books.* FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books_fts MATCH :q AND NOT EXISTS (SELECT 1 FROM custom_shelf_books sb WHERE sb.bookId = books.id) AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun searchUnshelvedPaged(q: String, showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT id FROM books WHERE books.journalOnly = 0 AND  NOT EXISTS (SELECT 1 FROM custom_shelf_books sb WHERE sb.bookId = books.id) AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun getUnshelvedIds(showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT books.id FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books_fts MATCH :q AND NOT EXISTS (SELECT 1 FROM custom_shelf_books sb WHERE sb.bookId = books.id) AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun searchUnshelvedIds(q: String, showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY id DESC LIMIT 50") fun recentlyAddedPaged(showConvertedOriginals: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT books.* FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books.id IN (SELECT id FROM books WHERE books.journalOnly = 0 AND  (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY id DESC LIMIT 50) AND books_fts MATCH :q ORDER BY books.id DESC") fun searchRecentlyAddedPaged(q: String, showConvertedOriginals: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT id FROM books WHERE books.journalOnly = 0 AND  (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY id DESC LIMIT 50") suspend fun getRecentlyAddedIds(showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT books.id FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books.id IN (SELECT id FROM books WHERE books.journalOnly = 0 AND  (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY id DESC LIMIT 50) AND books_fts MATCH :q ORDER BY books.id DESC") suspend fun searchRecentlyAddedIds(q: String, showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  lastOpenedAt > 0 AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY lastOpenedAt DESC LIMIT 1") fun observeLastOpened(showConvertedOriginals: Boolean = false): Flow<BookEntity?>
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun allPaged(showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT books.* FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books_fts MATCH :q AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun searchAllPaged(q: String, showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  isFavorite = 1 AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun favoritePaged(showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT books.* FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books.isFavorite = 1 AND books_fts MATCH :q AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun searchFavoritePaged(q: String, showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  readingStatus = :status AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun statusPaged(status: String, showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT books.* FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books.readingStatus = :status AND books_fts MATCH :q AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun searchStatusPaged(status: String, q: String, showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  (lastOpenedAt > 0 OR id IN (SELECT outputBookId FROM conversion_links)) AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :reverse = 1 THEN CASE WHEN lastOpenedAt > 0 THEN lastOpenedAt ELSE lastModified END END ASC, CASE WHEN :reverse = 0 THEN CASE WHEN lastOpenedAt > 0 THEN lastOpenedAt ELSE lastModified END END DESC") fun recentPaged(showConvertedOriginals: Boolean = false, reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT books.* FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND (books.lastOpenedAt > 0 OR books.id IN (SELECT outputBookId FROM conversion_links)) AND books_fts MATCH :q AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :reverse = 1 THEN CASE WHEN books.lastOpenedAt > 0 THEN books.lastOpenedAt ELSE books.lastModified END END ASC, CASE WHEN :reverse = 0 THEN CASE WHEN books.lastOpenedAt > 0 THEN books.lastOpenedAt ELSE books.lastModified END END DESC") fun searchRecentPaged(q: String, showConvertedOriginals: Boolean = false, reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  format NOT IN ('EPUB', 'CBZ', 'CBR', 'PDF') AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun toConvertPaged(showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT books.* FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books.format NOT IN ('EPUB', 'CBZ', 'CBR', 'PDF') AND books_fts MATCH :q AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun searchToConvertPaged(q: String, showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT id FROM books WHERE books.journalOnly = 0 AND  lastOpenedAt > 0 AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun getRecentIds(showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT id FROM books WHERE books.journalOnly = 0 AND  format NOT IN ('EPUB', 'CBZ', 'CBR', 'PDF') AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun getToConvertIds(showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT books.id FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books_fts MATCH :q AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun searchAllIds(q: String, showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT books.id FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books.lastOpenedAt > 0 AND books_fts MATCH :q AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun searchRecentIds(q: String, showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT books.id FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books.format NOT IN ('EPUB', 'CBZ', 'CBR', 'PDF') AND books_fts MATCH :q AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun searchToConvertIds(q: String, showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT books.id FROM books JOIN custom_shelf_books ON books.id = custom_shelf_books.bookId JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND custom_shelf_books.shelfId = :shelfId AND books_fts MATCH :q AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun searchCustomShelfIds(shelfId: Long, q: String, showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT books.id FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books.isFavorite = 1 AND books_fts MATCH :q AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun searchFavoriteIds(q: String, showConvertedOriginals: Boolean = false): List<Long>
    @Query("SELECT books.id FROM books JOIN books_fts ON books.id = books_fts.rowid WHERE books.journalOnly = 0 AND books.readingStatus = :status AND books_fts MATCH :q AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id))") suspend fun searchStatusIds(status: String, q: String, showConvertedOriginals: Boolean = false): List<Long>

    // Alphabet rail: one row per first letter, ordered exactly like the paged shelf queries above.
    @Query("SELECT COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE AS initial, COUNT(*) AS bookCount FROM books WHERE books.journalOnly = 0 AND  (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) GROUP BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ORDER BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ASC") suspend fun initialCountsAll(byAuthor: Boolean, showConvertedOriginals: Boolean = false): List<InitialCount>
    @Query("SELECT COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE AS initial, COUNT(*) AS bookCount FROM books WHERE books.journalOnly = 0 AND  books.isFavorite = 1 AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) GROUP BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ORDER BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ASC") suspend fun initialCountsFavorite(byAuthor: Boolean, showConvertedOriginals: Boolean = false): List<InitialCount>
    @Query("SELECT COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE AS initial, COUNT(*) AS bookCount FROM books WHERE books.journalOnly = 0 AND  books.readingStatus = :status AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) GROUP BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ORDER BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ASC") suspend fun initialCountsStatus(status: String, byAuthor: Boolean, showConvertedOriginals: Boolean = false): List<InitialCount>
    @Query("SELECT COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE AS initial, COUNT(*) AS bookCount FROM books WHERE books.journalOnly = 0 AND  books.format IN (:formats) AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) GROUP BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ORDER BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ASC") suspend fun initialCountsFormat(formats: List<String>, byAuthor: Boolean, showConvertedOriginals: Boolean = false): List<InitialCount>
    @Query("SELECT COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE AS initial, COUNT(*) AS bookCount FROM books WHERE books.journalOnly = 0 AND  books.sourceFormat = :sourceFormat AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) GROUP BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ORDER BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ASC") suspend fun initialCountsSourceFormat(sourceFormat: String, byAuthor: Boolean, showConvertedOriginals: Boolean = false): List<InitialCount>
    @Query("SELECT COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE AS initial, COUNT(*) AS bookCount FROM books WHERE books.journalOnly = 0 AND  receivedViaLocalSend = 1 AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) GROUP BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ORDER BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ASC") suspend fun initialCountsReceivedViaLocalSend(byAuthor: Boolean, showConvertedOriginals: Boolean = false): List<InitialCount>
    @Query("SELECT COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE AS initial, COUNT(*) AS bookCount FROM books JOIN custom_shelf_books ON books.id = custom_shelf_books.bookId WHERE books.journalOnly = 0 AND custom_shelf_books.shelfId = :shelfId AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) GROUP BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ORDER BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ASC") suspend fun initialCountsCustomShelf(shelfId: Long, byAuthor: Boolean, showConvertedOriginals: Boolean = false): List<InitialCount>
    @Query("SELECT COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE AS initial, COUNT(*) AS bookCount FROM books WHERE books.journalOnly = 0 AND  NOT EXISTS (SELECT 1 FROM custom_shelf_books sb WHERE sb.bookId = books.id) AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) GROUP BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ORDER BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ASC") suspend fun initialCountsUnshelved(byAuthor: Boolean, showConvertedOriginals: Boolean = false): List<InitialCount>
    @Query("SELECT COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE AS initial, COUNT(*) AS bookCount FROM books WHERE books.journalOnly = 0 AND  books.format NOT IN ('EPUB', 'CBZ', 'CBR', 'PDF') AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) GROUP BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ORDER BY COALESCE(SUBSTR(CASE WHEN :byAuthor = 1 THEN books.author ELSE books.title END, 1, 1), '') COLLATE NOCASE ASC") suspend fun initialCountsToConvert(byAuthor: Boolean, showConvertedOriginals: Boolean = false): List<InitialCount>
    @Query("UPDATE books SET title=:t, author=:a, publishingDate=:d, publisher=:p, language=:l, coverPath=COALESCE(:c, coverPath), series=:s, seriesIndex=:si, tags=:tags, metadataExtracted=1 WHERE id=:id")
    suspend fun updateExtractedMetadata(id: Long, t: String, a: String, d: String, p: String, l: String, c: String?, s: String?, si: Double?, tags: String?)
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  format = 'PDF' ORDER BY id ASC") suspend fun getPdfBooksOnce(): List<BookEntity>
    @Query("UPDATE books SET title = :title WHERE id = :id AND metadataEdited = 0") suspend fun setPdfTitle(id: Long, title: String): Int
    @Query("UPDATE books SET author = :author WHERE id = :id AND metadataEdited = 0") suspend fun setPdfAuthor(id: Long, author: String): Int

    @Query("UPDATE books SET title=:t, author=:a, publishingDate=:d, publisher=:p, language=:l, coverPath=COALESCE(:c, coverPath), series=:s, seriesIndex=:si, tags=:tags, metadataExtracted=1 WHERE id=:id AND metadataExtracted=0")
    suspend fun updatePendingMetadata(id: Long, t: String, a: String, d: String, p: String, l: String, c: String?, s: String?, si: Double?, tags: String?): Int
    @Transaction suspend fun updateExtractedMetadataBatch(items: List<ExtractedBookMeta>) { for (i in items) updatePendingMetadata(i.id, i.title, i.author, i.publishingDate, i.publisher, i.language, i.coverPath, i.series, i.seriesIndex, i.tags) }
    @Query("UPDATE books SET title=:t, author=:a, publishingDate=:d, publisher=:p, language=:l, coverPath=CASE WHEN :changeCover THEN :c ELSE coverPath END, exportCoverPath=CASE WHEN :changeCover THEN :exportCover ELSE exportCoverPath END, series=:s, seriesIndex=:si, tags=:tags, metadataExtracted=1, metadataEdited=1 WHERE id=:id")
    suspend fun saveEditedMetadata(id: Long, t: String, a: String, d: String, p: String, l: String, changeCover: Boolean, c: String?, exportCover: String?, s: String?, si: Double?, tags: String?): Int
    @Query("UPDATE books SET lastLocatorJson=:l, progressPercent=:p, lastOpenedAt=:o WHERE uriString=:u") suspend fun updateReadingPosition(u: String, l: String, p: Double, o: Long)
    @Query("UPDATE books SET lastOpenedAt=:o WHERE uriString=:u") suspend fun touchOpened(u: String, o: Long)
    @Query("UPDATE books SET coverPath=NULL WHERE id=:id") suspend fun clearCover(id: Long)
    @Query("UPDATE books SET coverPath=:cover WHERE id=:id") suspend fun setCoverPath(id: Long, cover: String?): Int
    @Query("SELECT COUNT(*) FROM books WHERE coverPath = :path") suspend fun countCoverReferences(path: String): Int
    @Query("DELETE FROM books WHERE id IN (:ids)") suspend fun deleteByIdsChunk(ids: List<Long>)
    @Transaction suspend fun deleteByIds(ids: List<Long>) {
        for (chunk in ids.distinct().chunked(BULK_ID_CHUNK_SIZE)) deleteByIdsChunk(chunk)
    }
    @Query("UPDATE books SET readingStatus = :status WHERE id IN (:ids) AND :status IN ('NEW', 'TBR', 'READING', 'FINISHED')") suspend fun setReadingStatusForIdsChunk(ids: List<Long>, status: String): Int
    @Transaction suspend fun setReadingStatusForIds(ids: List<Long>, status: String): Int {
        require(status in setOf("NEW", "TBR", "READING", "FINISHED"))
        val unique = ids.distinct()
        var count = 0
        for (chunk in unique.chunked(BULK_ID_CHUNK_SIZE)) count += setReadingStatusForIdsChunk(chunk, status)
        check(count == unique.size) { "Some selected books are no longer in the library." }
        return count
    }
    @Transaction suspend fun addBooksToCustomShelf(shelfId: Long, ids: List<Long>) {
        for (id in ids.distinct()) addBookToCustomShelf(CustomShelfBook(shelfId, id))
    }
    @Query("DELETE FROM custom_shelf_books WHERE shelfId = :shelfId AND bookId IN (:ids)") suspend fun removeBooksFromCustomShelfChunk(shelfId: Long, ids: List<Long>): Int
    @Transaction suspend fun removeBooksFromCustomShelf(shelfId: Long, ids: List<Long>) {
        for (chunk in ids.distinct().chunked(BULK_ID_CHUNK_SIZE)) removeBooksFromCustomShelfChunk(shelfId, chunk)
    }
    @Query("DELETE FROM custom_shelf_books WHERE bookId IN (:bookIds)") suspend fun removeBooksFromAllCustomShelvesChunk(bookIds: List<Long>): Int
    @Transaction suspend fun removeBooksFromAllCustomShelves(bookIds: List<Long>): Int {
        var count = 0
        for (chunk in bookIds.distinct().chunked(BULK_ID_CHUNK_SIZE)) count += removeBooksFromAllCustomShelvesChunk(chunk)
        return count
    }
    @Query("DELETE FROM books WHERE id = :id") suspend fun deleteById(id: Long)

    // Quotes belong to a library entry and are removed with it.
    @Insert suspend fun insertQuote(quote: QuoteEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertQuotes(quotes: List<QuoteEntity>)
    @Query("SELECT * FROM quotes WHERE bookId = :bookId ORDER BY createdAt DESC, id DESC") fun observeQuotes(bookId: Long): Flow<List<QuoteEntity>>
    @Query("SELECT COUNT(*) FROM quotes WHERE bookId = :bookId") fun observeQuoteCount(bookId: Long): Flow<Int>
    @Query("DELETE FROM quotes WHERE id = :id") suspend fun deleteQuote(id: Long): Int
    // The locator is exact: the same passage keeps the same one, so this finds a repeat.
    @Query("SELECT * FROM quotes WHERE bookId = :bookId AND locatorJson = :locator LIMIT 1")
    suspend fun findQuoteByLocator(bookId: Long, locator: String): QuoteEntity?
    @Query("UPDATE quotes SET note = :note WHERE id = :id") suspend fun setQuoteNote(id: Long, note: String?): Int
    @Query("UPDATE quotes SET highlightColor = :color WHERE id = :id") suspend fun setQuoteColor(id: Long, color: String?): Int
    @Query("SELECT * FROM quotes ORDER BY id") suspend fun getAllQuotesOnce(): List<QuoteEntity>
    @Query("SELECT * FROM quotes WHERE bookId = :bookId ORDER BY createdAt DESC, id DESC") suspend fun getQuotesForBookOnce(bookId: Long): List<QuoteEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun restoreQuotes(quotes: List<QuoteEntity>)
    @Query("DELETE FROM quotes") suspend fun deleteAllQuotes()

    // Browsing by series, publisher and tag: the library as a collection rather
    // than a flat shelf.
    @Query("SELECT series AS name, COUNT(*) AS bookCount FROM books WHERE books.journalOnly = 0 AND  series IS NOT NULL AND TRIM(series) != '' AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) GROUP BY series ORDER BY series COLLATE NOCASE, series") suspend fun seriesCounts(showConvertedOriginals: Boolean = false): List<NameCount>
    @Query("SELECT publisher AS name, COUNT(*) AS bookCount FROM books WHERE books.journalOnly = 0 AND  publisher IS NOT NULL AND TRIM(publisher) != '' AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) GROUP BY publisher ORDER BY publisher COLLATE NOCASE, publisher") suspend fun publisherCounts(showConvertedOriginals: Boolean = false): List<NameCount>
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  series = :series AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN seriesIndex IS NULL THEN 1 ELSE 0 END, seriesIndex ASC, title COLLATE NOCASE, id") suspend fun booksInSeries(series: String, showConvertedOriginals: Boolean = false): List<BookEntity>
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  publisher = :publisher AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY title COLLATE NOCASE, id") suspend fun booksByPublisher(publisher: String, showConvertedOriginals: Boolean = false): List<BookEntity>
    // Tags are a stored string, so exact membership is decided in Kotlin rather
    // than with a LIKE that would match substrings.
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  tags IS NOT NULL AND TRIM(tags) != '' AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY title COLLATE NOCASE, id") suspend fun booksWithTags(showConvertedOriginals: Boolean = false): List<BookEntity>
    @Query("SELECT author AS name, COUNT(*) AS bookCount FROM books WHERE books.journalOnly = 0 AND  author IS NOT NULL AND TRIM(author) != '' AND LOWER(TRIM(author)) != 'unknown' AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) GROUP BY author ORDER BY author COLLATE NOCASE, author") suspend fun authorCounts(showConvertedOriginals: Boolean = false): List<NameCount>
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  author = :author AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN series IS NULL OR TRIM(series) = '' THEN 1 ELSE 0 END, series COLLATE NOCASE, CASE WHEN seriesIndex IS NULL THEN 1 ELSE 0 END, seriesIndex ASC, title COLLATE NOCASE, id") suspend fun booksByAuthor(author: String, showConvertedOriginals: Boolean = false): List<BookEntity>

    // A smart shelf is a saved combination of filters, paged like any other shelf.
    @Query("SELECT * FROM books WHERE books.journalOnly = 0 AND  (:status IS NULL OR books.readingStatus = :status) AND (:format IS NULL OR books.format = :format) AND (:series IS NULL OR (books.series IS NOT NULL AND books.series = :series COLLATE NOCASE)) AND (:tag IS NULL OR LOWER(COALESCE(books.tags, '')) LIKE '%' || LOWER(:tag) || '%') AND (:q = '' OR books.title LIKE '%' || :q || '%' OR books.author LIKE '%' || :q || '%') AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY CASE WHEN :sort = 'author' AND :reverse = 0 THEN books.author END COLLATE NOCASE ASC, CASE WHEN :sort = 'author' AND :reverse = 1 THEN books.author END COLLATE NOCASE DESC, CASE WHEN :sort = 'title' AND :reverse = 0 THEN books.title END COLLATE NOCASE ASC, CASE WHEN :sort = 'title' AND :reverse = 1 THEN books.title END COLLATE NOCASE DESC, CASE WHEN :sort = 'recent' AND :reverse = 0 THEN books.lastOpenedAt END DESC, CASE WHEN :sort = 'recent' AND :reverse = 1 THEN books.lastOpenedAt END ASC, books.title COLLATE NOCASE ASC, books.id ASC") fun smartPaged(status: String?, format: String?, series: String?, tag: String?, q: String, showConvertedOriginals: Boolean = false, sort: String = "title", reverse: Boolean = false): PagingSource<Int, BookEntity>
    @Query("SELECT id FROM books WHERE books.journalOnly = 0 AND  (:status IS NULL OR books.readingStatus = :status) AND (:format IS NULL OR books.format = :format) AND (:series IS NULL OR (books.series IS NOT NULL AND books.series = :series COLLATE NOCASE)) AND (:tag IS NULL OR LOWER(COALESCE(books.tags, '')) LIKE '%' || LOWER(:tag) || '%') AND (:q = '' OR books.title LIKE '%' || :q || '%' OR books.author LIKE '%' || :q || '%') AND (:showConvertedOriginals OR NOT EXISTS (SELECT 1 FROM conversion_links cl WHERE cl.sourceBookId = books.id)) ORDER BY books.title COLLATE NOCASE ASC, books.id ASC") suspend fun getSmartIds(status: String?, format: String?, series: String?, tag: String?, q: String, showConvertedOriginals: Boolean = false): List<Long>

    // Bookmarks belong to a library entry and are removed with it.
    @Insert suspend fun insertBookmark(bookmark: BookmarkEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertBookmarks(bookmarks: List<BookmarkEntity>)
    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY createdAt DESC, id DESC") fun observeBookmarks(bookId: Long): Flow<List<BookmarkEntity>>
    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY id") suspend fun getBookmarksForBookOnce(bookId: Long): List<BookmarkEntity>
    @Query("SELECT b.id AS bookmarkId, b.bookId AS bookId, books.title AS bookTitle, b.locatorJson AS locatorJson, b.pageIndex AS pageIndex, b.label AS label, b.createdAt AS createdAt FROM bookmarks b JOIN books ON books.id = b.bookId ORDER BY b.createdAt DESC, b.id DESC") fun observeAllBookmarks(): Flow<List<BookmarkWithBook>>
    @Query("SELECT COUNT(*) FROM bookmarks WHERE bookId = :bookId") fun observeBookmarkCount(bookId: Long): Flow<Int>
    @Query("DELETE FROM bookmarks WHERE id = :id") suspend fun deleteBookmark(id: Long): Int
    @Query("SELECT * FROM bookmarks ORDER BY id") suspend fun getAllBookmarksOnce(): List<BookmarkEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun restoreBookmarks(bookmarks: List<BookmarkEntity>)
    @Query("DELETE FROM bookmarks") suspend fun deleteAllBookmarks()

    // PDF annotations belong to a library entry and are removed with it.
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertPdfAnnotation(annotation: PdfAnnotationEntity): Long
    @Query("SELECT * FROM pdf_annotations WHERE bookId = :bookId ORDER BY pageIndex, createdAt, id") fun observePdfAnnotations(bookId: Long): Flow<List<PdfAnnotationEntity>>
    @Query("SELECT * FROM pdf_annotations WHERE bookId = :bookId ORDER BY pageIndex, createdAt, id") suspend fun getPdfAnnotationsForBookOnce(bookId: Long): List<PdfAnnotationEntity>
    @Query("DELETE FROM pdf_annotations WHERE id = :id") suspend fun deletePdfAnnotation(id: Long): Int
    @Query("SELECT * FROM pdf_annotations ORDER BY id") suspend fun getAllPdfAnnotationsOnce(): List<PdfAnnotationEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun restorePdfAnnotations(annotations: List<PdfAnnotationEntity>)
    @Query("DELETE FROM pdf_annotations") suspend fun deleteAllPdfAnnotations()

    // Reading statistics. A session is closed by its own id so a second reader
    // instance cannot end the wrong one.
    @Insert suspend fun insertReadingSession(session: ReadingSessionEntity): Long
    @Query("UPDATE reading_sessions SET endedAt = :endedAt WHERE id = :id AND endedAt <= :startedAt") suspend fun closeReadingSession(id: Long, startedAt: Long, endedAt: Long): Int
    @Query("SELECT COALESCE(SUM(endedAt - startedAt), 0) FROM reading_sessions WHERE endedAt > startedAt") fun observeTotalReadingMillis(): Flow<Long>
    @Query("SELECT COALESCE(SUM(endedAt - startedAt), 0) FROM reading_sessions WHERE endedAt > startedAt AND startedAt >= :since") fun observeReadingMillisSince(since: Long): Flow<Long>
    @Query("SELECT COALESCE(SUM(endedAt - startedAt), 0) FROM reading_sessions WHERE endedAt > startedAt AND bookId = :bookId") fun observeBookReadingMillis(bookId: Long): Flow<Long>
    @Query("SELECT COUNT(DISTINCT bookId) FROM reading_sessions WHERE endedAt > startedAt") fun observeBooksReadCount(): Flow<Int>
    @Query("SELECT s.bookId AS bookId, b.title AS title, b.author AS author, SUM(s.endedAt - s.startedAt) AS millis FROM reading_sessions s JOIN books b ON b.id = s.bookId WHERE s.endedAt > s.startedAt GROUP BY s.bookId, b.title, b.author ORDER BY millis DESC LIMIT :limit") fun observeTopBooks(limit: Int = 5): Flow<List<ReadingTotal>>
    @Query("DELETE FROM reading_sessions WHERE id = :id") suspend fun deleteReadingSession(id: Long): Int
    @Query("SELECT * FROM reading_sessions ORDER BY id") suspend fun getAllReadingSessionsOnce(): List<ReadingSessionEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun restoreReadingSessions(sessions: List<ReadingSessionEntity>)
    @Query("DELETE FROM reading_sessions") suspend fun deleteAllReadingSessions()

    // Removed books: tombstones keep folder scans from re-adding them.
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun markRemoved(entries: List<RemovedBook>)
    @Query("SELECT identity FROM removed_books") suspend fun getRemovedIdentities(): List<String>
    @Query("SELECT * FROM removed_books ORDER BY removedAt DESC") suspend fun getRemovedBooks(): List<RemovedBook>
    @Query("DELETE FROM removed_books WHERE uriString = :uriString") suspend fun clearRemoved(uriString: String): Int
    @Query("DELETE FROM removed_books") suspend fun clearAllRemoved(): Int
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun restoreRemoved(entries: List<RemovedBook>)
    @Transaction suspend fun removeBooks(entries: List<RemovedBook>, ids: List<Long>) {
        if (ids.isEmpty()) return
        markRemoved(entries)
        val journalIds = getInJournalIds(ids)
        val normalIds = ids.distinct().filterNot { it in journalIds }
        if (normalIds.isNotEmpty()) deleteByIds(normalIds)
        if (journalIds.isNotEmpty()) detachJournalBooks(journalIds.toList())
    }
}

@Database(entities = [BookEntity::class, BookFtsEntity::class, CustomShelf::class, CustomShelfBook::class, ConversionLink::class, QuoteEntity::class, BookmarkEntity::class, PdfAnnotationEntity::class, ReadingSessionEntity::class, RemovedBook::class], version = 22, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null
        private val M12 = object : Migration(1, 2) { override fun migrate(db: SupportSQLiteDatabase) { db.execSQL("CREATE INDEX IF NOT EXISTS `index_books_title` ON `books` (`title`)") } }
        private val M23 = object : Migration(2, 3) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE books ADD COLUMN series TEXT")
            db.execSQL("ALTER TABLE books ADD COLUMN seriesIndex REAL")
            db.execSQL("ALTER TABLE books ADD COLUMN tags TEXT")
            db.execSQL("ALTER TABLE books ADD COLUMN isFavorite INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE books ADD COLUMN readingStatus TEXT NOT NULL DEFAULT 'NEW'")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_books_series` ON `books` (`series`)")
            db.execSQL("DROP TABLE IF EXISTS books_fts")
            db.execSQL("CREATE VIRTUAL TABLE books_fts USING fts4(content=`books`, author, publisher, series, tags, title)")
        } }
        internal val M34 = object : Migration(3, 4) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `custom_shelves` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT COLLATE NOCASE NOT NULL)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_custom_shelves_name` ON `custom_shelves` (`name`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `custom_shelf_books` (`shelfId` INTEGER NOT NULL, `bookId` INTEGER NOT NULL, PRIMARY KEY(`shelfId`, `bookId`), FOREIGN KEY(`shelfId`) REFERENCES `custom_shelves`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_custom_shelf_books_bookId` ON `custom_shelf_books` (`bookId`)")
        } }
        internal val M45 = object : Migration(4, 5) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `conversion_links` (`sourceBookId` INTEGER NOT NULL, `outputBookId` INTEGER NOT NULL, PRIMARY KEY(`sourceBookId`), FOREIGN KEY(`sourceBookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`outputBookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_conversion_links_outputBookId` ON `conversion_links` (`outputBookId`)")
        } }
        internal val M56 = object : Migration(5, 6) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE books ADD COLUMN scanRootUri TEXT")
            db.execSQL("ALTER TABLE books ADD COLUMN scanParentId TEXT")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_books_scanRootUri` ON `books` (`scanRootUri`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_books_scanParentId` ON `books` (`scanParentId`)")
        } }
        internal val M67 = object : Migration(6, 7) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE books ADD COLUMN metadataEdited INTEGER NOT NULL DEFAULT 0")
        } }
        internal val M78 = object : Migration(7, 8) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE books ADD COLUMN exportCoverPath TEXT")
        } }
        internal val M89 = object : Migration(8, 9) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `quotes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `bookId` INTEGER NOT NULL, `text` TEXT NOT NULL, `locatorJson` TEXT, `pageIndex` INTEGER, `label` TEXT, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_quotes_bookId` ON `quotes` (`bookId`)")
        } }
        internal val M910 = object : Migration(9, 10) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `removed_books` (`uriString` TEXT NOT NULL, `identity` TEXT NOT NULL, `fileName` TEXT NOT NULL, `removedAt` INTEGER NOT NULL, PRIMARY KEY(`uriString`))")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_removed_books_identity` ON `removed_books` (`identity`)")
        } }
        internal val M1011 = object : Migration(10, 11) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `bookId` INTEGER NOT NULL, `locatorJson` TEXT, `pageIndex` INTEGER, `label` TEXT, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_bookId` ON `bookmarks` (`bookId`)")
        } }
        internal val M1112 = object : Migration(11, 12) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `reading_sessions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `bookId` INTEGER NOT NULL, `startedAt` INTEGER NOT NULL, `endedAt` INTEGER NOT NULL, FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_sessions_bookId` ON `reading_sessions` (`bookId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_sessions_startedAt` ON `reading_sessions` (`startedAt`)")
        } }
        internal val M1213 = object : Migration(12, 13) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE quotes ADD COLUMN note TEXT")
        } }
        internal val M1314 = object : Migration(13, 14) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE quotes ADD COLUMN highlightColor TEXT")
        } }
        internal val M1415 = object : Migration(14, 15) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE books ADD COLUMN sourceFormat TEXT")
        } }
        internal val M1516 = object : Migration(15, 16) { override fun migrate(db: SupportSQLiteDatabase) {
            // Books made before the Created shelf existed still live in created_epubs.
            db.execSQL("UPDATE books SET sourceFormat = 'CREATED' WHERE sourceFormat IS NULL AND uriString LIKE '%/created_epubs/%'")
        } }
        internal val M1617 = object : Migration(16, 17) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `pdf_annotations` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `bookId` INTEGER NOT NULL, `pageIndex` INTEGER NOT NULL, `kind` TEXT NOT NULL, `color` INTEGER NOT NULL, `opacity` REAL NOT NULL, `width` REAL NOT NULL, `dataJson` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_pdf_annotations_bookId` ON `pdf_annotations` (`bookId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_pdf_annotations_bookId_pageIndex` ON `pdf_annotations` (`bookId`, `pageIndex`)")
        } }
        internal val M1718 = object : Migration(17, 18) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE books ADD COLUMN receivedViaLocalSend INTEGER NOT NULL DEFAULT 0")
        } }
        internal val M1819 = object : Migration(18, 19) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE books ADD COLUMN rating INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE books ADD COLUMN journalNotes TEXT")
        } }
        internal val M1920 = object : Migration(19, 20) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE books ADD COLUMN inJournal INTEGER NOT NULL DEFAULT 0")
            // Books that already carry journal data (a rating, notes or saved quotes)
            // stay in the journal when it becomes a curated shelf.
            db.execSQL("UPDATE books SET inJournal = 1 WHERE rating > 0 OR (journalNotes IS NOT NULL AND trim(journalNotes) != '') OR EXISTS (SELECT 1 FROM quotes WHERE quotes.bookId = books.id)")
        } }
        internal val M2021 = object : Migration(20, 21) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE books ADD COLUMN journalOpinion TEXT")
        } }
        internal val M2122 = object : Migration(21, 22) { override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE books ADD COLUMN journalOnly INTEGER NOT NULL DEFAULT 0")
        } }
        fun getInstance(context: Context): AppDatabase = INSTANCE ?: synchronized(this) { INSTANCE ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "my_ebook_library.db").addMigrations(M12, M23, M34, M45, M56, M67, M78, M89, M910, M1011, M1112, M1213, M1314, M1415, M1516, M1617, M1718, M1819, M1920, M2021, M2122).build().also { INSTANCE = it } }
    }
}
fun toFtsQuery(raw: String): String? {
    val tokens = raw.trim().split(Regex("[^\\p{L}\\p{Nd}]+")).filter { it.isNotBlank() }
    return if (tokens.isEmpty()) null else tokens.joinToString(" ") { "$it*" }
}
suspend fun removeDuplicateBooks(dao: BookDao): Int {
    val rows = dao.getDuplicateCandidates(); val grouped = rows.groupBy { it.fileName.lowercase() to it.fileSize }
    val toDelete = mutableListOf<BookDuplicateRow>()
    for ((_, g) in grouped) { if (g.size <= 1) continue; val s = g.sortedWith(compareByDescending<BookDuplicateRow> { it.lastOpenedAt }.thenByDescending { it.progressPercent }.thenByDescending { it.hasCover }.thenBy { it.id })
        for (i in 1 until s.size) toDelete.add(s[i]) }
    val now = System.currentTimeMillis()
    dao.removeBooks(
        toDelete.map { RemovedBook(it.uriString, bookIdentity(it.uriString), it.fileName, now) },
        toDelete.map { it.id }
    )
    return toDelete.size
}
