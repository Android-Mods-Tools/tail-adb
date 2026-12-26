package net.ryuya_dev.tailadb

internal const val MAX_ALLOWED_HOSTS = 32

internal data class AuthorizedHosts(val shell: Set<String>, val root: Set<String>) {
    val addresses = (shell + root).toSortedSet()

    // root の追加時は shell の枠も確認し、両方をまとめて更新する。
    fun change(host: String, rootAccess: Boolean, grant: Boolean): AuthorizedHosts? {
        if (grant && !isTailnetAddress(host)) return null
        if (grant && host !in addresses && addresses.size >= MAX_ALLOWED_HOSTS) return null
        val nextShell = when {
            grant -> shell + host
            !rootAccess -> shell - host
            else -> shell
        }
        val nextRoot = when {
            !grant -> root - host
            rootAccess -> root + host
            else -> root
        }
        // 旧版で上限を超えた場合も、権限の取り消しは可能にする。
        if (grant && (nextShell.size > MAX_ALLOWED_HOSTS || nextRoot.size > MAX_ALLOWED_HOSTS)) return null
        return AuthorizedHosts(nextShell.toSortedSet(), nextRoot.toSortedSet())
    }

    companion object {
        fun parse(shell: String, root: String): AuthorizedHosts {
            fun hosts(value: String) = value.split(',').filterNot(TextCompatibility::isBlank).toSortedSet()
            return AuthorizedHosts(hosts(shell), hosts(root))
        }
    }
}
