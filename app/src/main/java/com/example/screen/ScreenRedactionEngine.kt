package com.example.screen

data class RedactionResult(
    val sanitizedText: String,
    val redactedItemsCount: Int,
    val detectedSensitiveHints: List<String>
)

class ScreenRedactionEngine {
    private val sensitivePackages = setOf(
        "com.android.settings.password",
        "com.google.android.apps.walletnfcrel",
        "com.paypal.android.p2pmobile",
        "com.bkash.customerapp",
        "com.konasl.nagad",
        "com.dbbl.nexus.pay"
    )

    private val otpLineRegex = Regex("""(?i)\b(otp|verification\s*code|passcode|pin|secret|cvv|cvc|ওটিপি|পিন|পাসওয়ার্ড|কোড)\b[^\n\r]{0,28}\b(\d{4,8})\b""")
    private val passwordFieldRegex = Regex("""(?i)(password|passphrase|secret\s*key|api\s*key|পাসওয়ার্ড)\s*[:=]\s*\S+""")
    private val cardNumberRegex = Regex("""\b(?:\d[ -]*?){13,19}\b""")
    private val geminiKeyRegex = Regex("""AIza[0-9A-Za-z\-_]{12,}""")

    fun isSensitivePackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val low = packageName.lowercase()
        return sensitivePackages.contains(low) ||
            low.contains("authenticator") ||
            low.contains("keyguard") ||
            low.contains("1password") ||
            low.contains("bitwarden")
    }

    fun redact(rawText: String, enabled: Boolean = true): RedactionResult {
        if (!enabled || rawText.isBlank()) {
            return RedactionResult(rawText, 0, emptyList())
        }
        var count = 0
        val hints = mutableListOf<String>()
        var output = rawText

        output = geminiKeyRegex.replace(output) {
            count++
            hints.add("API Key")
            "[REDACTED_API_KEY]"
        }
        output = passwordFieldRegex.replace(output) { mr ->
            count++
            hints.add("Password/Secret")
            "${mr.groupValues[1]}: [REDACTED]"
        }
        output = otpLineRegex.replace(output) { mr ->
            count++
            hints.add("OTP/PIN")
            mr.value.replace(mr.groupValues[2], "[REDACTED_CODE]")
        }
        output = cardNumberRegex.replace(output) { mr ->
            val digitsOnly = mr.value.filter { it.isDigit() }
            if (digitsOnly.length in 13..19) {
                count++
                hints.add("Card Number")
                "[REDACTED_CARD_${digitsOnly.takeLast(4)}]"
            } else {
                mr.value
            }
        }

        return RedactionResult(
            sanitizedText = output,
            redactedItemsCount = count,
            detectedSensitiveHints = hints.distinct()
        )
    }

    fun isSensitiveActionText(label: String): Boolean {
        val low = label.lowercase()
        val blockedKeywords = listOf(
            "pay now", "confirm payment", "send money", "transfer", "checkout",
            "place order", "delete account", "erase all", "submit password",
            "পেমেন্ট", "টাকা পাঠান", "পাসওয়ার্ড"
        )
        return blockedKeywords.any { low.contains(it) }
    }
}
