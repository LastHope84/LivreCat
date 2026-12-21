"""The A-Z rail follows the scroll position and jumps through Paging placeholders."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/myebookapp'
MAIN = (SRC / 'MainActivity.kt').read_text()
RAIL = (SRC / 'AlphabetIndexRail.kt').read_text()
INDEX = (SRC / 'AlphabetIndex.kt').read_text()


class AlphabetRailTest(unittest.TestCase):
    def test_rail_is_told_the_current_section(self):
        self.assertIn('fun AlphabetIndexRailHost(', RAIL)
        self.assertIn('listState.firstVisibleItemIndex', RAIL)
        self.assertIn('gridState.firstVisibleItemIndex', RAIL)
        self.assertIn('index.letterAt(position, reversed)', RAIL)
        self.assertIn('currentLetter: Char? = null', RAIL)
        self.assertIn('AlphabetIndexRailHost(idx, listState, gridState, listMode, sortReversed', MAIN)

    def test_bubble_shows_only_while_touching_but_current_letter_stays_highlighted(self):
        self.assertIn('val focused = active ?: currentLetter', RAIL)
        self.assertIn('active?.let { letter ->', RAIL)
        self.assertIn('letter == focused -> MaterialTheme.colorScheme.primary', RAIL)
        self.assertNotIn('focused?.let { letter ->\n                val centerY', RAIL)

    def test_index_maps_positions_to_letters(self):
        self.assertIn('fun letterAt(position: Int, reversed: Boolean): Char?', INDEX)
        self.assertIn('return AlphabetIndex(total, asc, desc, present, counts, entries)', INDEX)

    def test_jump_scrolls_through_paging(self):
        start = MAIN.index('fun jumpTo(letter: Char)')
        body = MAIN[start:MAIN.index('ModalNavigationDrawer', start)]
        self.assertIn('listState.scrollToItem(target)', body)
        self.assertIn('gridState.scrollToItem(target)', body)
        self.assertNotIn('requestScrollToItem(target)', body)
        self.assertIn('if (listMode) listState.scrollToItem(target) else gridState.scrollToItem(target)', MAIN)

    def test_list_margin_matches_grid_for_the_bubble(self):
        self.assertIn('end = if (railSpace) 44.dp else 0.dp', MAIN)
        self.assertIn('end = if (railSpace) 44.dp else 12.dp', MAIN)


if __name__ == '__main__':
    unittest.main()
