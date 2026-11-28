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

/**
 * Reads only field metadata from the platform AssistStructure. It deliberately never reads
 * field values while preparing suggestions; values are read only for an accepted SaveRequest.
 */
internal object AutofillStructureParser {
    private data class Candidate(
        val id: AutofillId,
        val tokens: Set<String>,
        val isPassword: Boolean,
        val isUsername: Boolean,
        val isText: Boolean,
        val focused: Boolean,
        val order: Int,
        val webDomain: String?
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
                val hints = node.autofillHints.orEmpty()
                    .map { it.trim().lowercase(Locale.ROOT) }
                    .filter { it.isNotEmpty() }
                    .toSet()
                val htmlInfo = node.htmlInfo
                // HtmlInfo.attributes uses android.util.Pair (Java), not Kotlin Pair.
                val htmlAttributes = htmlInfo?.attributes.orEmpty().associate { attribute ->
                    attribute.first.trim().lowercase(Locale.ROOT) to attribute.second.trim().lowercase(Locale.ROOT)
                }
                val htmlType = htmlAttributes["type"].orEmpty()
                val autocompleteTokens = htmlAttributes["autocomplete"].orEmpty()
                    .split(Regex("\\s+"))
                    .filter { it.isNotBlank() }
                val metadataTokens = buildSet {
                    addAll(hints)
                    autocompleteTokens.forEach { add(it) }
                    node.idEntry?.lowercase(Locale.ROOT)?.let(::add)
                    node.hint?.toString()?.lowercase(Locale.ROOT)?.let(::add)
                    node.contentDescription?.toString()?.lowercase(Locale.ROOT)?.let(::add)
                    htmlInfo?.tag?.lowercase(Locale.ROOT)?.let(::add)
                    // Exclude the HTML `value` attribute: it may contain user-entered data.
                    listOf("type", "name", "id", "autocomplete", "placeholder", "aria-label", "title")
                        .forEach { key -> htmlAttributes[key]?.takeIf { it.isNotBlank() }?.let(::add) }
                }

                val inputClass = node.inputType and InputType.TYPE_MASK_CLASS
                val variation = node.inputType and InputType.TYPE_MASK_VARIATION
                val passwordVariation =
                    (inputClass == InputType.TYPE_CLASS_TEXT && variation in setOf(
                        InputType.TYPE_TEXT_VARIATION_PASSWORD,
                        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                        InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                    )) ||
                    (inputClass == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
                val passwordSemantic = metadataTokens.any { token ->
                    token.contains("password") || token.contains("passwd") || token == "pass"
                }
                val isPassword = passwordSemantic || passwordVariation || htmlType == "password"

                val usernameSemantic = metadataTokens.any { token ->
                    token in setOf(
                        "username", "user-name", "user_name", "emailaddress", "email-address",
                        "email", "login", "user", "identifier", "account"
                    ) || token.contains("username") || token.contains("email") ||
                        token.contains("login") || token.contains("user_name")
                }
                val isUsername = usernameSemantic && !isPassword

                val excludedHtmlTypes = setOf(
                    "password", "hidden", "submit", "button", "reset", "checkbox", "radio",
                    "file", "image", "color", "range", "date", "datetime-local", "month", "week", "time"
                )
                val htmlTextInput = htmlType in setOf("", "text", "email", "tel", "url", "search", "number") &&
                    htmlType !in excludedHtmlTypes && (htmlInfo?.tag.equals("input", ignoreCase = true) || htmlType.isNotBlank())
                val editTextClass = node.className?.endsWith("EditText", ignoreCase = true) == true
                val isText = !isPassword && (
                    (inputClass == InputType.TYPE_CLASS_TEXT && !passwordVariation) ||
                        isUsername || htmlTextInput || editTextClass
                    )

                if (isPassword || isText) {
                    candidates += Candidate(
                        id = id,
                        tokens = metadataTokens,
                        isPassword = isPassword,
                        isUsername = isUsername,
                        isText = isText,
                        focused = node.isFocused,
                        order = order++,
                        webDomain = node.webDomain?.let(CredentialMatcher::hostOf)
                    )
                }
            }
            for (index in 0 until node.childCount) visit(node.getChildAt(index))
        }

        for (windowIndex in 0 until structure.windowNodeCount) {
            visit(structure.getWindowNodeAt(windowIndex).rootViewNode)
        }

        val passwordFields = candidates.filter { it.isPassword }.distinctBy { it.id }
        val password = passwordFields.firstOrNull { it.focused }
            ?: passwordFields.firstOrNull { candidate ->
                candidate.tokens.any { it == "current-password" || it == "current_password" }
            }
            ?: passwordFields.firstOrNull()

        val textFields = candidates.filter { it.isText && !it.isPassword }.distinctBy { it.id }
        val username = textFields.firstOrNull { it.focused && it.isUsername }
            ?: textFields.firstOrNull { it.isUsername }
            ?: password?.let { passwordCandidate -> textFields.lastOrNull { it.order < passwordCandidate.order } }

        // Support username-first sites that split sign-in over two pages. In that case Android
        // can fill the username now; the password field triggers a second request on the next page.
        if (username == null && password == null) return null

        val fieldDomain = password?.takeIf { it.focused }?.webDomain
            ?: username?.takeIf { it.focused }?.webDomain
            ?: password?.webDomain
            ?: username?.webDomain
        val rawDomain = fieldDomain ?: domains.firstOrNull()
        val domain = rawDomain?.let(CredentialMatcher::hostOf)

        return AutofillFormFields(
            packageName = packageName,
            webDomain = domain,
            usernameId = username?.id,
            passwordId = password?.id
        )
    }

    data class CapturedValues(val username: String, val password: String)

    fun readValues(structure: AssistStructure, fields: AutofillFormFields): CapturedValues? {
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
