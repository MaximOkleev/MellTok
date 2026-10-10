package com.tgfeed.service

import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service

@Service
class VideoAiJobWorker(
    private val jobs: VideoAiJobService,
    private val ai: VideoAiService
) {
    @Scheduled(
        fixedDelayString = "\${ai.jobs.poll-delay-ms:1000}",
        initialDelayString = "\${ai.jobs.initial-delay-ms:2000}"
    )
    fun runNext() {
        val job = jobs.claimNext() ?: return
        try {
            val completion = ai.process(job.videoIds, job.reprocess)
            jobs.complete(job.id, completion.updated)
        } catch (e: Exception) {
            logger.error("AI job {} failed", job.id, e)
            jobs.fail(job.id, e.message ?: e.javaClass.simpleName)
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(VideoAiJobWorker::class.java)
    }
}
