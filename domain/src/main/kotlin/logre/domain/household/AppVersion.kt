package logre.domain.household

/**
 * The first `logre.version` that works out the same food as this one. Raise it to the new version when any dog would get
 * another amount than before, also when such a change is taken back. The same number stands in `firestore.rules`.
 */
const val SAME_FOOD_SINCE = 1L

/** Another phone in the household works out the food in a newer way, so this one would show other amounts. */
fun isTooOld(
    version: Long,
    minAppVersion: Long,
) = version < minAppVersion

/** What a household that asks for [minAppVersion] should ask for instead, or null when it is right as it is. */
fun newMinAppVersion(
    minAppVersion: Long,
    sameFoodSince: Long = SAME_FOOD_SINCE,
): Long? = sameFoodSince.takeIf { it > minAppVersion }
