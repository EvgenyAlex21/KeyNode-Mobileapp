package com.keynode.app

import java.security.SecureRandom

/** Cryptographically secure local password generator; generated values never leave the process. */
object PasswordGenerator {
    private val random = SecureRandom()
    private const val LOWER = "abcdefghjkmnpqrstuvwxyz"
    private const val UPPER = "ABCDEFGHJKMNPQRSTUVWXYZ"
    private const val DIGITS = "23456789"
    private const val SYMBOLS = "!@#%&*+-_=.?"

    fun generate(
        length: Int = 20,
        useLower: Boolean = true,
        useUpper: Boolean = true,
        useDigits: Boolean = true,
        useSymbols: Boolean = true
    ): String {
        require(length in 12..64) { "Password length must be 12–64" }
        val pools = buildList {
            if (useLower) add(LOWER)
            if (useUpper) add(UPPER)
            if (useDigits) add(DIGITS)
            if (useSymbols) add(SYMBOLS)
        }
        require(pools.isNotEmpty()) { "At least one character group must be selected" }
        require(length >= pools.size) { "Password is too short for the selected character groups" }
        val all = pools.joinToString("")
        val chars = ArrayList<Char>(length)
        pools.forEach { pool -> chars += pool[random.nextInt(pool.length)] }
        while (chars.size < length) chars += all[random.nextInt(all.length)]
        // Fisher–Yates using SecureRandom; do not use kotlin.random's default PRNG.
        for (i in chars.lastIndex downTo 1) {
            val j = random.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }
        return chars.joinToString("")
    }
}

data class PasswordFinding(
    val entryId: Long,
    val title: String,
    val reasons: Set<PasswordFindingReason>
)

enum class PasswordFindingReason { SHORT, LOW_DIVERSITY, COMMON_PATTERN, REUSED }

data class PasswordHealthReport(
    val totalEntries: Int,
    val weakCount: Int,
    val reusedCount: Int,
    val findings: List<PasswordFinding>
)

/** Offline-only password audit. It never sends passwords or hashes to a remote service. */
object PasswordAuditor {
    private val commonValues = setOf(
        "password", "password1", "123456", "12345678", "123456789", "qwerty", "qwerty123",
        "letmein", "admin", "welcome", "iloveyou", "111111", "000000", "abc123"
    )

    fun audit(entries: List<Entry>): PasswordHealthReport {
        val credentials = entries.filter { it.type == EntryType.LOGIN }
        val reasonsById = credentials.associate { it.id to linkedSetOf<PasswordFindingReason>() }.toMutableMap()
        val duplicateGroups = credentials.filter { it.password.isNotEmpty() }
            .groupBy { it.password }
            .values
            .filter { it.size > 1 }
        duplicateGroups.flatten().forEach { reasonsById[it.id]?.add(PasswordFindingReason.REUSED) }

        credentials.forEach { entry ->
            val password = entry.password
            if (password.length < 12) reasonsById[entry.id]?.add(PasswordFindingReason.SHORT)
            val classes = listOf(
                password.any(Char::isLowerCase),
                password.any(Char::isUpperCase),
                password.any(Char::isDigit),
                password.any { !it.isLetterOrDigit() }
            ).count { it }
            if (classes < 3 || password.toSet().size <= 4) reasonsById[entry.id]?.add(PasswordFindingReason.LOW_DIVERSITY)
            if (password.lowercase() in commonValues || Regex("^(.)\\1{7,}$").matches(password)) {
                reasonsById[entry.id]?.add(PasswordFindingReason.COMMON_PATTERN)
            }
        }
        val findings = credentials.mapNotNull { entry ->
            reasonsById[entry.id]?.takeIf { it.isNotEmpty() }?.let {
                PasswordFinding(entry.id, entry.title, it.toSet())
            }
        }
        return PasswordHealthReport(
            totalEntries = credentials.size,
            weakCount = findings.count { it.reasons.any { reason -> reason != PasswordFindingReason.REUSED } },
            reusedCount = duplicateGroups.sumOf { it.size },
            findings = findings
        )
    }
}
