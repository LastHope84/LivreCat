"""An interrupted scan must still show how far it got, even after the app restarts."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCANNER = (ROOT / 'app/src/main/java/com/example/myebookapp/LibraryScanner.kt').read_text()


class ScanProgressPersistenceTest(unittest.TestCase):
    def test_counters_are_saved_in_the_scan_checkpoint(self):
        for key in ('progress_found', 'progress_processed', 'progress_left'):
            self.assertGreaterEqual(SCANNER.count('"%s"' % key), 3, key)
        self.assertIn('private fun savedProgress(', SCANNER)
        self.assertIn('private fun saveProgress(', SCANNER)
        self.assertIn('private fun clearProgress(', SCANNER)

    def test_restore_shows_the_saved_counters(self):
        start = SCANNER.index('fun restore(context: Context)')
        body = SCANNER[start:SCANNER.index('fun scanFolders(', start)]
        self.assertIn('val (found, processed, left) = savedProgress(context)', body)
        for field in ('filesFoundInPass = found', 'metadataProcessed = processed', 'metadataLeft = left'):
            self.assertIn(field, body)

    def test_worker_starts_from_the_saved_counters(self):
        start = SCANNER.index('fun startWorker(')
        body = SCANNER[start:SCANNER.index('fun interrupt(', start)]
        self.assertIn('val (found, processed, left) = savedProgress(context)', body)
        for field in ('filesFoundInPass = found', 'metadataProcessed = processed', 'metadataLeft = left'):
            self.assertIn(field, body)

    def test_progress_is_written_whenever_a_counter_changes(self):
        self.assertGreaterEqual(SCANNER.count('saveProgress(context)'), 4)
        save = SCANNER.index('private fun saveProgress(')
        body = SCANNER[save:SCANNER.index('private fun clearProgress(', save)]
        for field in ('current.filesFoundInPass', 'current.metadataProcessed', 'current.metadataLeft'):
            self.assertIn(field, body)

    def test_a_fresh_scan_starts_from_zero(self):
        start = SCANNER.index('fun scanFolders(')
        body = SCANNER[start:SCANNER.index('fun pauseScan(', start)]
        self.assertIn('val fresh = old == STOPPED', body)
        self.assertIn('if (fresh) clearProgress(app)', body)
        self.assertIn('filesFoundInPass = if (fresh) 0 else it.filesFoundInPass', body)
        self.assertIn('metadataProcessed = if (fresh) 0 else it.metadataProcessed', body)
        self.assertIn('metadataLeft = if (fresh) 0 else it.metadataLeft', body)

    def test_old_checkpoints_get_their_counters_from_the_library(self):
        start = SCANNER.index('fun restore(context: Context)')
        body = SCANNER[start:SCANNER.index('fun scanFolders(', start)]
        self.assertIn('val hasSavedProgress = prefs(context).contains("progress_found")', body)
        self.assertIn('if (!hasSavedProgress)', body)
        self.assertIn('dao.countAllBooks()', body)
        self.assertIn('dao.countPendingMetadata()', body)
        self.assertIn('filesFoundInPass = totals.first', body)
        self.assertIn('metadataLeft = totals.third', body)
        db = (ROOT / 'app/src/main/java/com/example/myebookapp/BookDatabase.kt').read_text()
        self.assertIn('@Query("SELECT COUNT(*) FROM books WHERE books.journalOnly = 0") suspend fun countAllBooks(): Int', db)

    def test_stop_and_complete_clear_the_saved_counters(self):
        stop = SCANNER.index('fun stopScan(')
        self.assertIn('clearProgress(app)', SCANNER[stop:SCANNER.index('suspend fun removeFolder(', stop)])
        complete = SCANNER.index('phaseLabel = "Scan complete"')
        self.assertIn('clearProgress(context)', SCANNER[max(0, complete - 400):complete])


if __name__ == '__main__':
    unittest.main()
