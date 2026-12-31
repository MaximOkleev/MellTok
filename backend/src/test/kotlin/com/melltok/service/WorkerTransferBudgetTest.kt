package com.melltok.worker

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class WorkerTransferBudgetTest {
    @Test
    fun `transfer budget scales within the media size limit`() {
        val mib = 1024L * 1024
        assertEquals(120L, workerTransferSeconds(1))
        assertEquals(158L, workerTransferSeconds(64 * mib))
        assertEquals(1030L, workerTransferSeconds(MAX_MEDIA))
        assertThrows(IllegalArgumentException::class.java) { workerTransferSeconds(0) }
        assertThrows(IllegalArgumentException::class.java) { workerTransferSeconds(MAX_MEDIA + 1) }
    }
}
