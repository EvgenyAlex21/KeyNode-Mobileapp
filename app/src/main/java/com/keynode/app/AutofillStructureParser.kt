package com.keynode.app

import android.app.assist.AssistStructure
import android.text.InputType
import android.view.autofill.AutofillId
import java.util.Locale

internal data class AutofillFormFields(
    val packageName: String,
    val webDomain: String?,
    val usernameId: AutofillId?,
    val passwordId: AutofillId?
) {
    fun ids(): Array<AutofillId> = listOfNotNull(usernameId, passwordId).distinct().toTypedArray()
}

/** Best-effort, fail-closed parser: only a single unambiguous password field is accepted. */
internal object AutofillStructureParser {
    private data class Candidate(
        val id: AutofillId,
        val hints: Set<String>,
        val isPassword: Boolean,
        val isUsername: Boolean,
        val isText: Boolean,
        val focused: Boolean,
        val order: Int
    )

    fun parse(structure: AssistStructure): AutofillFormFields? {
        val packageName = structure.activityComponent?.packageName?.takeIf { it.isNotBlank() } ?: return null
        val candidates = mutableListOf<Candidate>()
        val domains = linkedSetOf<String>()
        var order = 0

        fun visit(node: AssistStructure.ViewNode) {
            node.webDomain?.takeIf { it.isNotBlank() }?.let(domains::add)
            val id = node.autofillId
            if (id != null && node.isEnabled) {
                val hints = node.autofillHints.orEmpty().map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()
                val inputClass = node.inputType and InputType.TYPE_MASK_CLASS
                val variation = node.inputType and InputType.TYPE_MASK_VARIATION
                val passwordVariation = inputClass == InputType.TYPE_CLASS_TEXT && variation in setOf(
                    InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                    InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                ) || inputClass == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
                val isPassword = hints.any { it.contains("password") } || passwordVariation
                val isUsername = hints.any { it in setOf("username", "emailaddress", "email", "user") }
                val isText = inputClass == InputType.TYPE_CLASS_TEXT || isUsername
                if (isPassword || isText) {
                    candidates += Candidate(id, hints, isPassword, isUsername, isText, node.isFocused, order++)
                }
            }
            for (index in 0 until node.childCount) visit(node.getChildAt(index))
        }

        for (windowIndex in 0 until structure.windowNodeCount) {
            visit(structure.getWindowNodeAt(windowIndex).rootViewNode)
        }

        val passwordFields = candidates.filter { it.isPassword }.distinctBy { it.id }
        if (passwordFields.isEmpty()) return null
        // Prefer focused password field; otherwise the last password-like field on the page.
        val password = passwordFields.firstOrNull { it.focused }
            ?: if (passwordFields.size == 1) passwordFields.single()
            else passwordFields.maxByOrNull { it.order }
            ?: return null

        val textFields = candidates.filter { it.isText && !it.isPassword }.distinctBy { it.id }
        val username = textFields.firstOrNull { it.isUsername }
            ?: textFields.filter { it.order < password.order }.maxByOrNull { it.order }
            ?: textFields.firstOrNull { it.focused }
            ?: textFields.lastOrNull()

        val rawDomain = when {
            domains.isEmpty() -> null
            domains.size == 1 -> domains.first()
            else -> domains.last() // browser pages may expose multiple; prefer the deepest
        }
        val domain = rawDomain?.let { CredentialMatcher.hostOf(it) }
        // If a web domain was present but could not be normalized, still allow package matching.
        return AutofillFormFields(
            packageName = packageName,
            webDomain = domain,
            usernameId = username?.id,
            passwordId = password.id
        )
    }

    data class CapturedValues(val username: String, val password: String)

    /** Read only text values attached to the IDs selected by parse(). */
    fun readValues(structure: AssistStructure, fields: AutofillFormFields): CapturedValues? {
        // Some apps expose a password field without a separately identifiable username field.
        // A blank username is valid in KeyNode; rejecting it here prevented the save prompt.
        val usernameId = fields.usernameId
        val passwordId = fields.passwordId ?: return null
        var username: String? = null
        var password: String? = null

        fun visit(node: AssistStructure.ViewNode) {
            val id = node.autofillId
            val value = node.autofillValue?.takeIf { it.isText }?.textValue?.toString()
            if (usernameId != null && id == usernameId && value != null) username = value
            if (id == passwordId && value != null) password = value
            for (index in 0 until node.childCount) visit(node.getChildAt(index))
        }
        for (windowIndex in 0 until structure.windowNodeCount) {
            visit(structure.getWindowNodeAt(windowIndex).rootViewNode)
        }
        val user = username?.trim().orEmpty()
        val pass = password.orEmpty()
        if (pass.isEmpty() || pass.length > 32_767 || user.length > 32_767) return null
        return CapturedValues(user, pass)
    }
}
