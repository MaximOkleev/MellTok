package com.melltok.service

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import java.util.function.Supplier

class VideoAiWorkerModeTest {
    private val context = ApplicationContextRunner()
        .withBean(VideoAiJobService::class.java, Supplier { mock<VideoAiJobService>() })
        .withBean(VideoAiService::class.java, Supplier { mock<VideoAiService>() })
        .withUserConfiguration(VideoAiJobWorker::class.java)

    @Test
    fun `local mode retains worker by default`() {
        context.run { assertTrue(it.containsBean("videoAiJobWorker")) }
    }

    @Test
    fun `cloud mode keeps job service but does not schedule local processing`() {
        context.withPropertyValues("ai.jobs.local-enabled=false").run {
            assertFalse(it.containsBean("videoAiJobWorker"))
            assertTrue(it.getBeansOfType(VideoAiJobService::class.java).isNotEmpty())
        }
    }
}
