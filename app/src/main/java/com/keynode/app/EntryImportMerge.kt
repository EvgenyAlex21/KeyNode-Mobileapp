package com.keynode.app

import java.util.Locale

object EntryImportMerge {
    fun preserveTwoFactor(imported: List<Entry>, existing: List<Entry>): List<Entry> {
        val existingLogins = existing
            .filter { it.type == EntryType.LOGIN && it.totpSecret.isNotBlank() }
            .associateBy(::identityKey)

        val merged = imported.map { incoming ->
            if (incoming.type != EntryType.LOGIN || incoming.totpSecret.isNotBlank()) {
                incoming
            } else {
                val previous = existingLogins[identityKey(incoming)]
                if (previous != null) incoming.copy(totpSecret = previous.totpSecret) else incoming
            }
        }.toMutableList()

        val importedAuthenticatorKeys = imported
            .filter { it.type == EntryType.AUTHENTICATOR }
            .mapTo(HashSet(), ::identityKey)

        existing.asSequence()
            .filter { it.type == EntryType.AUTHENTICATOR }
            .forEach { previous ->
                if (importedAuthenticatorKeys.add(identityKey(previous))) merged += previous
            }

        return merged
    }

    fun identityKey(entry: Entry): String {
        fun norm(value: String) = value.trim().lowercase(Locale.ROOT)
        val title = norm(entry.title)
        val site = norm(entry.site)
        val username = norm(entry.username)
        val (kind, identity) = when (entry.type) {
            EntryType.LOGIN -> {
                val account = when {
                    site.isNotBlank() -> site
                    title.isNotBlank() -> title
                    else -> ""
                }
                "LOGIN" to "$account\u0000$username\u0000${norm(entry.password)}"
            }
            EntryType.AUTHENTICATOR -> "AUTHENTICATOR" to when {
                site.isNotBlank() && username.isNotBlank() -> "$site\u0000$username"
                site.isNotBlank() -> "$site\u0000$title"
                username.isNotBlank() -> "$username\u0000$title"
                else -> title
            }
            EntryType.SECURE_NOTE -> "SECURE_NOTE" to title
        }
        return "$kind\u0000$identity"
    }
}
