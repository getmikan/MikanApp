package com.github.kr328.clash.common.util

/**
 * What the app tells a mikan panel on every request to a subscription's host, the download
 * included (mikan #303): which app it is, and the panel extensions it shows. A panel that does
 * not know these headers ignores them; a mikan panel serves an app that names itself the profile
 * of a Citrus core, and sends an extension only to an app that lists it.
 */
object MikanRequestHeaders {
    /** "mikan/<version>": the app by its catalog id, as the panel's `apps.ParseOwn` reads it. */
    const val APP = "x-mikan-app"

    /** The extensions the app shows, comma-separated. */
    const val FEATURES = "x-mikan-features"

    /** Server groups with traffic of their own: the answer carries `X-Mikan-Groups` ([MikanGroups]). */
    const val FEATURE_GROUPS = "groups"

    /** The connections' version: the answer carries `X-Mikan-Conn`, which `GET app/changes` compares. */
    const val FEATURE_CONN = "conn"

    /** Server sections: the answer carries `X-Mikan-Sections` ([MikanSections]). */
    const val FEATURE_SECTIONS = "sections"

    const val APP_ID = "mikan"

    private const val MAX_VERSION = 32
    private const val UNKNOWN_VERSION = "0"

    fun map(versionName: String): Map<String, String> = linkedMapOf(
        APP to appValue(versionName),
        FEATURES to "$FEATURE_GROUPS, $FEATURE_CONN, $FEATURE_SECTIONS",
    )

    /**
     * The panel takes a version that starts with a digit and holds at most 32 of lowercase
     * letters, digits, ".", "+" and "-" (`[0-9][0-9a-z.+-]{0,31}`); anything else would make it
     * ignore the header, so the name is cut at the first other character.
     */
    fun appValue(versionName: String): String {
        val version = versionName.trim().lowercase()
            .takeWhile { it in '0'..'9' || it in 'a'..'z' || it == '.' || it == '+' || it == '-' }
            .take(MAX_VERSION)
        return "$APP_ID/" + if (version.firstOrNull()?.isDigit() == true) version else UNKNOWN_VERSION
    }
}
