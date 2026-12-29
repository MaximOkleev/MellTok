package com.melltok.service

fun interface VideoAiExecutor {
    fun analyzeTargets(targets: List<VideoAiTarget>, reprocess: Boolean): List<VideoAiResult>
}
