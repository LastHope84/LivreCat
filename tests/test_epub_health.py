"""Checking a book without changing it, and the one safe repair.

The checks live in EpubHealth.kt and the report in EpubHealthCheckDialog.kt.
This test keeps the contract honest: the scan reads only, the report names the
common faults, the safe fix is limited to dead spine references, and the
engineer keeps it behind the experimental Book editor switch like the rest.
"""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
HEALTH = (SRC / 'EpubHealth.kt').read_text()
DIALOG = (SRC / 'EpubHealthCheckDialog.kt').read_text()
READER = (SRC / 'ReaderActivity.kt').read_text()
OVERLAYS = (SRC / 'ReaderOverlays.kt').read_text()
ARCHIVE = (SRC / 'EpubArchive.kt').read_text()


class HealthCheckContractTest(unittest.TestCase):
    def test_scan_only_reads_the_file(self):
        scan = HEALTH[HEALTH.index('private fun inspect('):HEALTH.index('fun removeDeadSpineRefs(')]
        self.assertNotIn('writeBack', scan)
        self.assertNotIn('repack', scan)
        self.assertNotIn('removeChild', scan)

    def test_it_looks_for_the_common_faults(self):
        for code in (
            'missing-mimetype', 'no-container', 'no-opf', 'bad-opf',
            'missing-title', 'missing-author', 'missing-language',
            'missing-resource', 'missing-cover', 'spine-dead-ref',
            'empty-spine', 'broken-links', 'orphan-files',
        ):
            self.assertIn(code, HEALTH)

    def test_it_does_not_trust_an_unreadable_file(self):
        self.assertIn('The book could not be opened', HEALTH)
        self.assertIn('The book could not be checked', HEALTH)

    def test_the_only_automatic_fix_is_dead_spine_links(self):
        repair = HEALTH[HEALTH.index('fun removeDeadSpineRefs('):]
        self.assertIn('if (idref !in manifestIds) dead += child', repair)
        self.assertIn('spine.removeChild(node)', repair)
        self.assertIn('EpubArchive.repack', repair)
        self.assertIn('EpubArchive.writeBack', repair)
        self.assertIn('ReadOnlyFallback', repair)
        self.assertNotIn('orphan', repair.lower())

    def test_the_report_is_ordered_errors_first(self):
        self.assertIn('sortedBy { it.severity.ordinal }', HEALTH)
        self.assertLess(HEALTH.index('enum class Severity { ERROR, WARNING, NOTE }'),
                        HEALTH.index('sortedBy { it.severity.ordinal }'))


class HealthCheckWiringTest(unittest.TestCase):
    def test_it_is_offered_only_for_epubs_behind_the_editor_switch(self):
        self.assertIn('onCheckBook = if (bookEntity?.format == "EPUB" && advancedEditing)', READER)
        self.assertIn('Check book…', OVERLAYS)

    def test_the_dialog_opens_from_the_reader_for_the_open_file(self):
        self.assertIn('if (showHealthCheck && readerFileUri != null)', READER)
        self.assertIn('EpubHealthCheckDialog(', READER)
        self.assertIn('uri = readerFileUri!!', READER)

    def test_the_fix_button_only_appears_when_there_is_something_to_fix(self):
        self.assertIn('current.deadSpineRefs > 0', DIALOG)
        self.assertIn('Fix ${current.deadSpineRefs} dead spine links', DIALOG)

    def test_checking_explains_that_it_reads_only(self):
        self.assertIn('Checking only reads the file', DIALOG)
        self.assertIn('Nothing is changed unless you press Fix', DIALOG)
        self.assertIn('No automatic fix is needed for these notes.', DIALOG)

    def test_a_successful_fix_offers_to_reopen_the_book(self):
        self.assertIn('Reopen the book', DIALOG)
        self.assertIn('reopenAfterEdit()', READER)
        self.assertIn('TextIndex.invalidate(this@ReaderActivity, fixBook.id)', READER)


if __name__ == '__main__':
    unittest.main()
