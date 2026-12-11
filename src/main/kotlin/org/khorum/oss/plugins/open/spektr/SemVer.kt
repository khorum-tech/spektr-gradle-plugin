package org.khorum.oss.plugins.open.spektr

import java.math.BigInteger

/**
 * A `MAJOR.MINOR.PATCH` version with an optional pre-release (`-SNAPSHOT`, `-rc.1`) and build
 * (`+build.5`) suffix, as read from a module's version file.
 */
internal data class SemVer(
    val major: BigInteger,
    val minor: BigInteger,
    val patch: BigInteger,
    val suffix: String,
) {
    /** The next patch version. A pre-release or build suffix is kept: `1.2.3-SNAPSHOT` -> `1.2.4-SNAPSHOT`. */
    fun nextPatch(): SemVer = copy(patch = patch + BigInteger.ONE)

    override fun toString(): String = "$major.$minor.$patch$suffix"

    companion object {
        private const val IDENTIFIERS = """[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*"""
        private val PATTERN = Regex(
            """(?<major>\d+)\.(?<minor>\d+)\.(?<patch>\d+)(?<suffix>(?:-$IDENTIFIERS)?(?:\+$IDENTIFIERS)?)""",
        )

        fun parse(text: String): SemVer {
            val trimmed = text.trim()
            val match = requireNotNull(PATTERN.matchEntire(trimmed)) {
                "'$trimmed' is not a MAJOR.MINOR.PATCH version (a suffix such as -SNAPSHOT is allowed)"
            }
            fun group(name: String) = match.groups[name]?.value.orEmpty()
            fun number(name: String) = BigInteger(group(name))
            return SemVer(number("major"), number("minor"), number("patch"), group("suffix"))
        }
    }
}
