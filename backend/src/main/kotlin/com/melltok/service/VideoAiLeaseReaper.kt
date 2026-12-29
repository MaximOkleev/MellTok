package com.melltok.service

import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service

@Service
class VideoAiLeaseReaper(private val jobs: VideoAiJobService) {
    @Scheduled(fixedDelayString = "\${ai.jobs.reap-delay-ms:15000}",
        initialDelayString = "\${ai.jobs.reap-initial-delay-ms:15000}")
    fun releaseExpired() {
        jobs.requeueExpired()
    }
}
