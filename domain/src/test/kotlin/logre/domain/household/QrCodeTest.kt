package logre.domain.household

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class QrCodeTest {
    private fun drawn(text: String) =
        qrCode(text).joinToString("\n") { row -> row.joinToString("") { if (it) "#" else "." } }

    /** Made with `qrencode -v 1 -l Q`, for a code where it chooses mask 0 too. */
    @Test
    fun `it is the same as another encoder makes`() {
        val expected =
            """
            #######.##.##.#######
            #.....#.#..#..#.....#
            #.###.#.####..#.###.#
            #.###.#.#...#.#.###.#
            #.###.#.#####.#.###.#
            #.....#..#.#..#.....#
            #######.#.#.#.#######
            ........#............
            .##.#.##...#..#.#####
            ....##..###.#....#...
            .#..#.#...##......#..
            .#..##.##..#####.####
            ###.#.#.##.#..######.
            ........#.#..####.###
            #######.#..#...####.#
            #.....#..##.#.#...#.#
            #.###.#.##..##...####
            #.###.#..###.###.#.#.
            #.###.#.##.#..#..##.#
            #.....#.#..###.#.#.##
            #######..###..###.#.#
            """.trimIndent()
        assertEquals(expected, drawn("GP1X-F3A7-QYFR"))
    }

    @Test
    fun `different texts give different codes`() {
        val codes = List(50) { drawn(InviteCode.new().grouped) }
        assertEquals(codes.size, codes.toSet().size)
    }

    @Test
    fun `a text that doesn't fit is refused`() {
        for (text in listOf("0123-ABCD-XYZ9-01", "abcd")) assertFailsWith<IllegalArgumentException> { qrCode(text) }
    }
}
