package logre.domain.household

import kotlin.math.abs

private const val SIZE = 21
private const val DATA_BYTES = 13
private const val CORRECTION_BYTES = 13
private const val LONGEST = 16
private const val FINDER = 7
private const val TIMING = 6
private const val CHARACTERS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"

/** Error correction level Q with mask 0, protected and masked as the standard prescribes. */
private const val FORMAT = 0b011010101011111

/**
 * The smallest QR code, version 1 with error correction level Q (ISO/IEC 18004). It holds at most 16 capital letters,
 * digits and some signs. Mask 0 is always used, which every reader accepts. True is dark, as `[row][column]`.
 */
fun qrCode(text: String): List<List<Boolean>> {
    require(text.length <= LONGEST && text.all { it in CHARACTERS }) { "The text doesn't fit in this QR code" }
    val data = dataBytes(text)
    val bits = (data + correction(data)).flatMap { bitsOf(it, 8) }
    val modules = List(SIZE) { arrayOfNulls<Boolean>(SIZE) }
    placePatterns(modules)
    placeFormat(modules)
    var next = 0
    for ((row, column) in dataPath()) {
        if (modules[row][column] == null) modules[row][column] = bits[next++] != ((row + column) % 2 == 0)
    }
    return modules.map { row -> row.map { it == true } }
}

private fun bitsOf(
    value: Int,
    count: Int,
) = List(count) { (value shr (count - 1 - it)) and 1 == 1 }

private fun dataBytes(text: String): List<Int> {
    val bits = (bitsOf(0b0010, 4) + bitsOf(text.length, 9)).toMutableList()
    for (pair in text.chunked(2)) {
        val values = pair.map { CHARACTERS.indexOf(it) }
        bits += if (values.size == 2) bitsOf(values[0] * CHARACTERS.length + values[1], 11) else bitsOf(values[0], 6)
    }
    repeat(minOf(4, DATA_BYTES * 8 - bits.size)) { bits += false }
    while (bits.size % 8 != 0) bits += false
    val bytes = bits.chunked(8) { byte -> byte.fold(0) { sum, bit -> sum * 2 + if (bit) 1 else 0 } }
    return bytes + List(DATA_BYTES - bytes.size) { if (it % 2 == 0) 0xEC else 0x11 }
}

private fun multiply(
    a: Int,
    b: Int,
): Int {
    var product = 0
    for (bit in 7 downTo 0) {
        product = (product shl 1) xor (if (product and 0x80 != 0) 0x11D else 0)
        if ((b shr bit) and 1 == 1) product = product xor a
    }
    return product
}

/** Reed-Solomon. */
private fun correction(data: List<Int>): List<Int> {
    var generator = listOf(1)
    var root = 1
    repeat(CORRECTION_BYTES) {
        val shifted = generator + 0
        generator = shifted.mapIndexed { i, value -> value xor if (i == 0) 0 else multiply(generator[i - 1], root) }
        root = multiply(root, 2)
    }
    val rest = (data + List(CORRECTION_BYTES) { 0 }).toMutableList()
    for (i in data.indices) {
        val factor = rest[i]
        generator.forEachIndexed { j, value -> rest[i + j] = rest[i + j] xor multiply(value, factor) }
    }
    return rest.drop(data.size)
}

private fun placePatterns(modules: List<Array<Boolean?>>) {
    for ((top, left) in listOf(0 to 0, 0 to SIZE - FINDER, SIZE - FINDER to 0)) {
        for (row in -1..FINDER) {
            for (column in -1..FINDER) {
                if (top + row !in 0..<SIZE || left + column !in 0..<SIZE) continue
                val ring = maxOf(abs(row - 3), abs(column - 3))
                modules[top + row][left + column] = ring != 2 && ring != 4
            }
        }
    }
    for (i in FINDER + 1..<SIZE - FINDER - 1) {
        modules[TIMING][i] = i % 2 == 0
        modules[i][TIMING] = i % 2 == 0
    }
    modules[SIZE - 8][8] = true
}

private fun placeFormat(modules: List<Array<Boolean?>>) {
    val firstColumns = listOf(0, 1, 2, 3, 4, 5, 7)
    val lastRows = listOf(8, 7, 5, 4, 3, 2, 1, 0)
    bitsOf(FORMAT, 15).forEachIndexed { i, bit ->
        if (i < 7) {
            modules[8][firstColumns[i]] = bit
            modules[SIZE - 1 - i][8] = bit
        } else {
            modules[8][SIZE - 15 + i] = bit
            modules[lastRows[i - 7]][8] = bit
        }
    }
}

/** Two columns at a time from the right, up and down in turn, past the column with the timing pattern. */
private fun dataPath(): List<Pair<Int, Int>> =
    (SIZE - 1 downTo 1 step 2).flatMapIndexed { index, right ->
        val column = if (right <= TIMING) right - 1 else right
        val rows = if (index % 2 == 0) SIZE - 1 downTo 0 else 0..<SIZE
        rows.flatMap { listOf(it to column, it to column - 1) }
    }
