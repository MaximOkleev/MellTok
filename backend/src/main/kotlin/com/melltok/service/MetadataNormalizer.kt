package com.melltok.service

import com.melltok.exception.ValidationException

object MetadataNormalizer {
    val categories = listOf(
        "Мемы", "Люди", "Места", "Быт", "Еда", "Игры",
        "Животные", "Транспорт", "Спорт", "Музыка", "Другое"
    )

    fun caption(value: String?): String? = value?.trim()?.takeIf { it.isNotBlank() }?.take(2000)

    // Older onboarding screens offered a separate travel option and the fallback category.
    // Preserve custom keys from existing profiles, but don't learn from placeholder labels.
    fun interestKey(value: String?): String? = when (val key = value?.trim()?.lowercase()) {
        null, "", "другое", "видео" -> null
        "путешествия" -> "места"
        else -> key
    }

    fun category(value: String?, confidence: Double? = null, strict: Boolean = false): String? {
        val clean = value?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (confidence != null && confidence < 0.45) return "Другое"
        if (clean.equals("Путешествия", ignoreCase = true)) return "Места"
        val normalized = categories.firstOrNull { it.equals(clean, ignoreCase = true) }
        if (normalized != null) return normalized
        if (strict) throw ValidationException("Unknown category")
        return "Другое"
    }

    fun tags(value: String?): String? {
        val normalized = value
            ?.replace(';', ',')
            ?.split(',')
            ?.asSequence()
            ?.map { it.trim().removePrefix("#").lowercase().replace(Regex("\\s+"), " ") }
            ?.filter { it.isNotBlank() }
            ?.map { it.take(30) }
            ?.distinct()
            ?.take(8)
            ?.toList()
            .orEmpty()
        return normalized.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }
}
