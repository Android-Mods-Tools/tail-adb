package net.ryuya_dev.tailadb

import java.util.Collections

internal class LicenseCatalog {
    private var cached: List<LicenseEntry>? = null

    @Synchronized
    fun load(app: String, read: (String) -> String): List<LicenseEntry> {
        cached?.let { return it }
        return Collections.unmodifiableList(parseLicenses(app, read)).also { cached = it }
    }
}

internal data class LicenseEntry(
    val id: String,
    val title: String,
    val license: String,
    val body: String,
    val version: String = "",
    val notice: String = "",
) {
    val isApp get() = id == "project"

    private val searchTitle = title.lowercase()
    private val searchId = id.lowercase()
    private val searchLicense = license.lowercase()
    private val searchVersion = version.lowercase()

    fun matches(query: String) = matchesNormalized(query.trim().lowercase())

    internal fun matchesNormalized(query: String) =
        query in searchTitle || query in searchId || query in searchLicense || query in searchVersion
}

internal fun List<LicenseEntry>.search(query: String): List<LicenseEntry> {
    val normalized = query.trim().lowercase()
    return if (normalized.isEmpty()) this else filter { it.matchesNormalized(normalized) }
}

private val heading = Regex("""(?m)^===== ([^\r\n]+\.txt) =====\n\n""")

// Gradle が付けた区切りだけを除き、本文中の空行や末尾の改行は保持する。
internal fun parseLicenses(app: String, read: (String) -> String): List<LicenseEntry> {
    val source = read("LICENSES.txt").replace("\r\n", "\n")
    val headings = heading.findAll(source).toList()
    require(headings.isNotEmpty())
    val texts = headings.mapIndexed { index, match ->
        val end = headings.getOrNull(index + 1)?.range?.first?.minus(1) ?: source.length
        match.groupValues[1] to source.substring(match.range.last + 1, end)
    }.toMap()
    val index = source.substring(0, headings.first().range.first).trimEnd()
    val separator = "\n\nThird-party runtime dependencies, including transitive dependencies\n\n"
    require(separator in index)
    val rows = index.substringAfter(separator).split("\n\n")
    val result = mutableListOf(LicenseEntry("project", app, "MIT", index.substringBefore(separator)))
    for (row in rows) {
        val fields = row.lines()
        val coordinate = fields.first()
        val id = coordinate.substringBeforeLast(':')
        val version = coordinate.substringAfterLast(':')
        require(fields.size >= 3 && id.contains(':') && version.isNotBlank())
        val artifact = id.substringAfter(':')
        result += LicenseEntry(
            id, artifact, fields[1], texts.getValue(fields[2]), version,
            notice = row,
        )
    }
    require(result.size > 1)
    return result
}
