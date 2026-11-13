package com.melltok.service

import com.melltok.exception.ValidationException
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MetadataNormalizerTest {
    @Test
    fun `tags are lowercase unique bounded and hashless`() {
        val tags = MetadataNormalizer.tags(" #Мемы; люди, мемы, ${"x".repeat(50)}")
        assertEquals("мемы, люди, ${"x".repeat(30)}", tags)
    }

    @Test
    fun `low confidence and invented categories become other`() {
        assertEquals("Другое", MetadataNormalizer.category("Музыка", confidence = 0.2))
        assertEquals("Другое", MetadataNormalizer.category("Экзистенциальный быт"))
        assertThrows(ValidationException::class.java) {
            MetadataNormalizer.category("Экзистенциальный быт", strict = true)
        }
    }
}
