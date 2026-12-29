package com.melltok.service

import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service

@Service
@ConditionalOnProperty(name = ["ai.jobs.local-enabled"], havingValue = "true", matchIfMissing = true)
class VideoAiJobWorker(
    private val jobs: VideoAiJobService,
    private val ai: VideoAiExecutor
) {
    @Scheduled(
        fixedDelayString = "\${ai.jobs.poll-delay-ms:1000}",
        initialDelayString = "\${ai.jobs.initial-delay-ms:2000}"
    )
    fun runNext() {
        val job = jobs.claimNext() ?: return
        try {
            val targets = jobs.start(job) ?: return
            jobs.complete(job, ai.analyzeTargets(targets, job.reprocess))
        } catch (e: Exception) {
            logger.error("AI job {} failed ({})", job.id, e.javaClass.simpleName)
            jobs.fail(job, "analysis_failed")
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(VideoAiJobWorker::class.java)
    }
}
