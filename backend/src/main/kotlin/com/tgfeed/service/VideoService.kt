package com.tgfeed.service

import com.tgfeed.dto.*
import com.tgfeed.exception.ConflictException
import com.tgfeed.exception.ExternalServiceException
import com.tgfeed.exception.NotFoundException
import com.tgfeed.exception.ValidationException
import com.tgfeed.model.*
import com.tgfeed.repository.*
import io.micrometer.core.instrument.MeterRegistry
import jakarta.persistence.criteria.Predicate
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.data.jpa.domain.Specification
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.client.RestTemplate
import org.springframework.web.multipart.MultipartFile
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.TimeUnit

@Service
class VideoService(
    private val videos: VideoRepository,
    private val likes: VideoLikeRepository,
    private val views: VideoViewRepository,
    private val viewEvents: VideoViewEventRepository,
    private val progress: VideoProgressRepository,
    private val favorites: VideoFavoriteRepository,
    private val reports: VideoReportRepository,
    private val hidden: HiddenVideoRepository,
    private val impressions: VideoImpressionRepository,
    private val searchEvents: SearchQueryEventRepository,
    private val mapper: VideoMapperService,
    private val preferences: PreferenceService,
    private val quality: VideoQualityService,
    private val abuse: AbuseProtectionService,
    private val files: VideoFileService,
    private val restTemplate: RestTemplate,
    private val registry: MeterRegistry,
    @Value("\${importer.url:http://telegram-importer:8090}") private val importerUrl: String,
    @Value("\${importer.token:}") private val importToken: String,
    @Value("\${app.quarantine-report-threshold:5}") private val quarantineReportThreshold: Long
) {
    fun search(
        query: String,
        category: String?,
        tag: String?,
        sort: String,
        page: Int,
        size: Int,
        user: User?
    ): VideoPageDto {
        val cleanQuery = query.trim().lowercase().replace(Regex("\\s+"), " ")
        val safePage = page.coerceAtLeast(0)
        val safeSize = size.coerceIn(1, 50)
        val specification = publicSpecification(cleanQuery, category, tag).and(searchVisibilityAndRating(user, sort))
        val pageable = PageRequest.of(safePage, safeSize, if (sort.equals("rating", true)) Sort.unsorted() else searchSort(sort))
        val result = videos.findAll(specification, pageable)
        val visible = result.content
        val dtos = mapper.toDtos(visible, user)
        searchEvents.save(
            SearchQueryEvent(
                userId = user?.id,
                query = cleanQuery.take(255),
                category = category?.trim()?.take(50),
                tag = tag?.trim()?.take(50),
                resultCount = dtos.size
            )
        )
        recordImpressions(visible, user, "search")
        return VideoPageDto(dtos, safePage, safeSize, result.totalElements, result.hasNext())
    }

    fun getById(videoId: Long, user: User?): VideoDto = mapper.toDto(requireActiveVideo(videoId), user)

    fun getAdminVideoById(videoId: Long, user: User): VideoDto = mapper.toDto(requireAdminMedia(videoId), user)

    fun feed(limit: Int, user: User?): List<VideoDto> {
        val selected = filterVisible(videos.randomVideos(safeLimit(limit, 50) * 3), user).take(safeLimit(limit, 50))
        recordImpressions(selected, user, "feed")
        return mapper.toDtos(selected, user)
    }

    fun latest(limit: Int, user: User?, afterId: Long? = null): List<VideoDto> {
        val safe = safeLimit(limit, 50)
        val candidates = if (afterId == null) videos.latestVideos(safe * 3) else videos.latestVideosAfter(afterId, safe * 3)
        val selected = filterVisible(candidates, user).take(safe)
        recordImpressions(selected, user, "latest")
        return mapper.toDtos(selected, user)
    }

    fun popular(limit: Int, user: User?): List<VideoDto> {
        val safe = safeLimit(limit, 50)
        val selected = filterVisible(videos.popularVideos(safe * 3), user).take(safe)
        recordImpressions(selected, user, "popular")
        return mapper.toDtos(selected, user)
    }

    fun byCategory(category: String, limit: Int, user: User?): List<VideoDto> {
        val safe = safeLimit(limit, 50)
        val selected = filterVisible(videos.videosByCategory(category.trim(), safe * 3), user).take(safe)
        recordImpressions(selected, user, "category")
        return mapper.toDtos(selected, user)
    }

    fun byTag(tag: String, limit: Int, user: User?): List<VideoDto> {
        val safe = safeLimit(limit, 50)
        val selected = filterVisible(videos.videosByTag(tag.trim(), safe * 3), user).take(safe)
        recordImpressions(selected, user, "tag")
        return mapper.toDtos(selected, user)
    }

    fun favorites(limit: Int, user: User): List<VideoDto> {
        val ids = favorites.findAllByUserIdOrderByCreatedAtDesc(user.id).map { it.videoId }.take(safeLimit(limit, 100))
        if (ids.isEmpty()) return emptyList()
        val byId = videos.videosByIds(ids, ids.size).associateBy { it.id }
        return mapper.toDtos(ids.mapNotNull(byId::get).filter { it.status != VideoStatus.DELETED }, user)
    }

    fun history(limit: Int, user: User): List<VideoDto> = orderedUserVideos(
        views.historyVideoIds(user.id).distinct(), limit, user
    )

    fun continueWatching(limit: Int, user: User): List<VideoDto> = orderedUserVideos(
        progress.continueWatchingVideoIds(user.id).distinct(), limit, user
    )

    fun recommended(limit: Int, user: User, excludeIds: Set<Long> = emptySet()): List<VideoDto> {
        val started = System.nanoTime()
        val safe = safeLimit(limit, 50)
        val candidateLimit = (safe * 4).coerceAtMost(200)
        val preferredCategories = preferences.positive(user.id, PreferenceType.CATEGORY, 5)
        val preferredTags = preferences.positive(user.id, PreferenceType.TAG, 6)
        val personalized = buildList {
            preferredCategories.forEach { addAll(videos.popularVideosByCategories(listOf(it.lowercase()), candidateLimit)) }
            preferredTags.forEach { addAll(videos.videosByTag(it, candidateLimit)) }
        }
        val popular = videos.popularVideos(candidateLimit)
        val exploration = videos.latestVideos(candidateLimit / 2) + videos.randomVideos(candidateLimit / 2)

        val viewed = views.viewedVideoIds(user.id).toSet()
        val hiddenIds = hidden.findAllByUserId(user.id).map { it.videoId }.toSet()
        val reportedIds = reports.findAllByUserIdAndStatus(user.id, VideoReportStatus.OPEN).map { it.videoId }.toSet()
        val blocked = viewed + hiddenIds + reportedIds + excludeIds
        val negative = preferences.negative(user.id)
        val blockedCategories = negative.filter { it.type == PreferenceType.CATEGORY }.map { it.value.lowercase() }.toSet()
        val blockedTags = negative.filter { it.type == PreferenceType.TAG }.map { it.value.lowercase() }.toSet()

        fun eligible(source: List<Video>) = source.asSequence()
            .distinctBy { it.id }
            .filter { requireNotNull(it.id) !in blocked }
            .filter { it.status == VideoStatus.ACTIVE && it.processingStatus == VideoProcessingStatus.READY }
            .filter { it.category?.trim()?.lowercase() !in blockedCategories }
            .filter { video -> videoTags(video).none { it in blockedTags } }
            .toList()

        fun qualitySorted(source: List<Video>): List<Video> {
            val scores = quality.scores(source).mapValues { it.value.qualityScore }
            return source.sortedWith(
                compareByDescending<Video> { scores[it.id] ?: 0.0 }
                    .thenByDescending { it.views + it.likes * 3 }
                    .thenByDescending { it.createdAt }
            )
        }

        val personalPool = qualitySorted(eligible(personalized))
        val popularPool = qualitySorted(eligible(popular))
        val explorationPool = eligible(exploration)
        val selected = mutableListOf<Video>()
        fun takeUnique(pool: List<Video>, count: Int) {
            pool.asSequence().filter { candidate -> selected.none { it.id == candidate.id } }
                .take(count.coerceAtLeast(0)).forEach(selected::add)
        }
        val personalCount = kotlin.math.round(safe * 0.7).toInt()
        val popularCount = kotlin.math.round(safe * 0.2).toInt()
        val explorationCount = (safe - personalCount - popularCount).coerceAtLeast(1)
        takeUnique(personalPool, personalCount)
        val missingPersonal = personalCount - selected.size
        takeUnique(popularPool, popularCount + missingPersonal.coerceAtLeast(0))
        takeUnique(explorationPool, explorationCount)
        takeUnique(personalPool + popularPool + explorationPool, safe - selected.size)

        val diversified = diversify(selected, safe)
        recordImpressions(diversified, user, "recommended")
        return mapper.toDtos(diversified, user).also {
            registry.timer("recommendation_generation_seconds")
                .record(System.nanoTime() - started, TimeUnit.NANOSECONDS)
        }
    }

    @Transactional
    fun updateMeta(videoId: Long, request: UpdateVideoMetaRequest, user: User): VideoDto {
        val video = requireVideo(videoId)
        if (request.caption != null) video.caption = MetadataNormalizer.caption(request.caption)
        if (request.category != null) {
            video.category = MetadataNormalizer.category(request.category, strict = true)
            video.categorySource = MetadataSource.MANUAL
        }
        if (request.tags != null) {
            video.tags = MetadataNormalizer.tags(request.tags)
            video.tagsSource = MetadataSource.MANUAL
        }
        video.updatedAt = Instant.now()
        return mapper.toDto(videos.save(video), user)
    }

    @Transactional
    fun updateStatus(videoId: Long, statusName: String, user: User): VideoDto {
        val video = requireVideo(videoId)
        val status = parseStatus(statusName)
        if (status == VideoStatus.DELETED) throw ValidationException("Use the delete endpoint for permanent deletion")
        video.status = status
        video.updatedAt = Instant.now()
        return mapper.toDto(videos.save(video), user)
    }

    fun adminVideos(status: String?, issue: String?, page: Int, size: Int, user: User): VideoPageDto {
        val safePage = page.coerceAtLeast(0)
        val safeSize = size.coerceIn(1, 100)
        val spec = adminSpecification(status, issue)
        val result = videos.findAll(spec, PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt")))
        return VideoPageDto(mapper.toDtos(result.content, user), safePage, safeSize, result.totalElements, result.hasNext())
    }

    @Transactional
    fun bulkUpdateMeta(
        videoIds: List<Long>,
        category: String?,
        tagToAdd: String?,
        tagToRemove: String? = null,
        status: String? = null
    ): Int {
        val nextStatus = status?.takeIf { it.isNotBlank() }?.let(::parseStatus)
        if (nextStatus == VideoStatus.DELETED) {
            throw ValidationException("Use the delete endpoint for permanent deletion")
        }
        val rows = videos.findAllById(videoIds.distinct().take(100))
        rows.forEach { video ->
            if (!category.isNullOrBlank()) {
                video.category = MetadataNormalizer.category(category, strict = true)
                video.categorySource = MetadataSource.MANUAL
            }
            val tags = videoTags(video).toMutableList()
            MetadataNormalizer.tags(tagToAdd)?.split(", ")?.forEach { if (it !in tags) tags += it }
            if (!tagToRemove.isNullOrBlank()) tags.removeAll { it.equals(tagToRemove.trim(), true) }
            if (!tagToAdd.isNullOrBlank() || !tagToRemove.isNullOrBlank()) {
                video.tags = tags.take(8).joinToString(", ").ifBlank { null }
                video.tagsSource = MetadataSource.MANUAL
            }
            if (nextStatus != null) video.status = nextStatus
            video.updatedAt = Instant.now()
        }
        videos.saveAll(rows)
        return rows.size
    }

    @Transactional
    fun importVideo(request: ImportVideoRequest): Pair<Boolean, VideoDto> {
        request.telegramMessageId?.let { id ->
            videos.findByTelegramMessageId(id)?.let { return false to mapper.toDto(it, null) }
        }
        val path = files.resolveExisting(request.storedFileName)
        val actualHash = files.sha256(path)
        if (request.fileHash != null && !request.fileHash.equals(actualHash, true)) {
            throw ValidationException("File hash does not match stored media")
        }
        videos.findByFileHash(actualHash)?.let { return false to mapper.toDto(it, null) }

        val confidence = request.aiConfidence?.coerceIn(0.0, 1.0)
        val source = if (confidence != null) MetadataSource.AI else MetadataSource.IMPORT
        val video = videos.save(
            Video(
                telegramMessageId = request.telegramMessageId,
                storedFileName = request.storedFileName,
                previewFileName = request.previewFileName?.also(files::resolveExisting),
                thumbnailSheetFileName = request.thumbnailSheetFileName?.also(files::resolveExisting),
                originalFileName = request.originalFileName,
                sourceChatId = request.sourceChatId,
                sourceMessageUrl = request.sourceMessageUrl,
                sizeBytes = Files.size(path),
                durationSec = request.durationSec,
                fileHash = actualHash,
                caption = MetadataNormalizer.caption(request.caption),
                category = MetadataNormalizer.category(request.category, confidence),
                tags = MetadataNormalizer.tags(request.tags),
                categorySource = source,
                tagsSource = source,
                aiConfidence = confidence,
                processingStatus = VideoProcessingStatus.READY
            )
        )
        return true to mapper.toDto(video, null)
    }

    @Transactional
    fun upload(file: MultipartFile, caption: String?, category: String?, tags: String?, user: User): VideoDto {
        val cleanCaption = MetadataNormalizer.caption(caption)
        val cleanCategory = MetadataNormalizer.category(category, strict = !category.isNullOrBlank())
        val cleanTags = MetadataNormalizer.tags(tags)
        val (fileName, path) = files.store(file)
        try {
            // Also covers commit-time failures, which occur after this method returns.
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
                    override fun afterCompletion(status: Int) {
                        if (status == TransactionSynchronization.STATUS_ROLLED_BACK) Files.deleteIfExists(path)
                    }
                })
            }
            val hash = files.sha256(path)
            videos.findByFileHash(hash)?.let {
                Files.deleteIfExists(path)
                throw ConflictException("This video file already exists")
            }
            val video = videos.save(
                Video(
                    storedFileName = fileName,
                    originalFileName = file.originalFilename?.take(255),
                    sizeBytes = Files.size(path),
                    fileHash = hash,
                    caption = cleanCaption,
                    category = cleanCategory,
                    tags = cleanTags,
                    categorySource = MetadataSource.MANUAL,
                    tagsSource = MetadataSource.MANUAL,
                    processingStatus = VideoProcessingStatus.READY
                )
            )
            return mapper.toDto(video, user)
        } catch (error: Exception) {
            try {
                Files.deleteIfExists(path)
            } catch (cleanupError: Exception) {
                error.addSuppressed(cleanupError)
            }
            throw error
        }
    }

    @Transactional
    fun like(videoId: Long, user: User): VideoDto {
        abuse.requireAllowed(user.id, "like")
        val video = requireActiveVideo(videoId)
        val id = requireNotNull(video.id)
        val added = !likes.existsByUserIdAndVideoId(user.id, id)
        if (added) {
            likes.save(VideoLike(userId = user.id, videoId = id))
            video.likes += 1
        } else {
            likes.deleteByUserIdAndVideoId(user.id, id)
            video.likes = (video.likes - 1).coerceAtLeast(0)
        }
        preferences.like(user, video, added)
        return mapper.toDto(videos.save(video), user)
    }

    @Transactional
    fun favorite(videoId: Long, user: User): VideoDto {
        abuse.requireAllowed(user.id, "favorite")
        val video = requireActiveVideo(videoId)
        val id = requireNotNull(video.id)
        val added = !favorites.existsByUserIdAndVideoId(user.id, id)
        if (added) {
            favorites.save(VideoFavorite(userId = user.id, videoId = id))
            hidden.deleteByUserIdAndVideoId(user.id, id)
        } else {
            favorites.deleteByUserIdAndVideoId(user.id, id)
        }
        preferences.favorite(user, video, added)
        return mapper.toDto(video, user)
    }

    @Transactional
    fun notInterested(videoId: Long, user: User): Map<String, Any> {
        abuse.requireAllowed(user.id, "hide")
        val video = requireActiveVideo(videoId)
        val id = requireNotNull(video.id)
        if (!hidden.existsByUserIdAndVideoId(user.id, id)) {
            hidden.save(HiddenVideo(userId = user.id, videoId = id))
            preferences.notInterested(user, video)
        }
        return mapOf("status" to "hidden", "videoId" to id)
    }

    @Transactional
    fun undoNotInterested(videoId: Long, user: User): Map<String, Any> {
        hidden.deleteByUserIdAndVideoId(user.id, videoId)
        return mapOf("status" to "visible", "videoId" to videoId)
    }

    @Transactional
    fun removeFromHistory(videoId: Long, user: User): Map<String, Any> {
        views.deleteByUserIdAndVideoId(user.id, videoId)
        viewEvents.deleteAllByUserIdAndVideoId(user.id, videoId)
        progress.deleteByUserIdAndVideoId(user.id, videoId)
        return mapOf("status" to "removed", "videoId" to videoId)
    }

    @Transactional
    fun report(videoId: Long, user: User, reason: String): Map<String, Any> {
        abuse.requireAllowed(user.id, "report")
        val video = requireActiveVideo(videoId)
        val id = requireNotNull(video.id)
        if (reports.existsByUserIdAndVideoIdAndStatus(user.id, id, VideoReportStatus.OPEN)) {
            throw ConflictException("An open report for this video already exists")
        }
        val cleanReason = reason.trim().take(200)
        reports.save(VideoReport(userId = user.id, videoId = id, reason = cleanReason))
        preferences.report(user, video, cleanReason)
        val openReports = reports.countByVideoIdAndStatus(id, VideoReportStatus.OPEN)
        if (openReports >= quarantineReportThreshold && video.status == VideoStatus.ACTIVE) {
            video.status = VideoStatus.QUARANTINED
            video.updatedAt = Instant.now()
            videos.save(video)
        }
        return mapOf("status" to "reported", "openReports" to openReports, "videoStatus" to video.status.name)
    }

    @Transactional
    fun saveProgress(videoId: Long, user: User, request: VideoProgressRequest): VideoDto {
        abuse.requireAllowed(user.id, "progress")
        val video = requireActiveVideo(videoId)
        val id = requireNotNull(video.id)
        val duration = video.durationSec?.takeIf { it > 0 } ?: request.durationSec?.takeIf { it > 0 }
        if (duration != null && request.positionSec > duration + 2) {
            throw ValidationException("positionSec cannot exceed durationSec")
        }
        val position = request.positionSec.coerceAtLeast(0).let { duration?.let(it::coerceAtMost) ?: it }
        val now = Instant.now()
        val row = progress.findByUserIdAndVideoId(user.id, id)
            ?: VideoProgress(userId = user.id, videoId = id, startedAt = now)
        row.positionSec = position
        row.durationSec = duration
        row.maxPositionSec = maxOf(row.maxPositionSec, position)
        if (request.watchedSec != null) {
            row.watchedSec = maxOf(row.watchedSec ?: 0.0, request.watchedSec).coerceAtMost(86_400.0)
        }
        row.lastOpenedAt = now
        row.updatedAt = now
        val completedNow = VideoScoring.isCompletedPlayback(row.maxPositionSec, row.watchedSec, duration)
        if (completedNow && !row.completed) row.completedAt = now
        row.completed = row.completed || completedNow
        val positionPercent = VideoScoring.progressPercent(row.maxPositionSec, duration) ?: 0
        val engagementPercent = VideoScoring.watchedPercent(row.watchedSec, duration)?.coerceAtMost(positionPercent)
            ?: positionPercent
        preferences.rewardProgress(user, video, row, engagementPercent)
        progress.save(row)

        recordInitialViewIfEligible(video, user, row, duration)

        if (video.durationSec == null && duration != null) {
            video.durationSec = duration
            video.updatedAt = now
            videos.save(video)
        }
        return mapper.toDto(video, user)
    }

    private fun recordInitialViewIfEligible(video: Video, user: User, row: VideoProgress, durationSec: Int?) {
        val watchedSec = row.watchedSec ?: return
        val videoId = requireNotNull(video.id)
        if (!VideoScoring.hasMinimumWatch(watchedSec, durationSec)) return
        if (views.existsByUserIdAndVideoId(user.id, videoId)) return

        val decision = abuse.classifyView(user.id, videoId, durationSec, row)
        viewEvents.save(VideoViewEvent(userId = user.id, videoId = videoId, suspicious = decision.suspicious))
        if (decision.suspicious) return

        views.save(VideoView(userId = user.id, videoId = videoId))
        video.views += 1
        preferences.view(user, video, false)
        videos.save(video)
    }

    @Transactional
    fun view(videoId: Long, user: User): VideoDto {
        val video = requireActiveVideo(videoId)
        val id = requireNotNull(video.id)
        val row = progress.findByUserIdAndVideoId(user.id, id)
        val decision = abuse.classifyView(user.id, id, video.durationSec, row)
        viewEvents.save(VideoViewEvent(userId = user.id, videoId = id, suspicious = decision.suspicious))
        if (decision.suspicious) return mapper.toDto(video, user)

        val existing = views.findByUserIdAndVideoId(user.id, id)
        val repeat = existing != null
        if (existing == null) {
            views.save(VideoView(userId = user.id, videoId = id))
            video.views += 1
        } else {
            existing.createdAt = Instant.now()
            views.save(existing)
        }
        preferences.view(user, video, repeat)
        return mapper.toDto(videos.save(video), user)
    }

    @Transactional
    fun analyzeVideos(videoIds: List<Long>, user: User, reprocess: Boolean = false): Map<String, Any> {
        val rows = videos.findAllById(videoIds.distinct().take(100))
        if (rows.isEmpty()) return mapOf("status" to "empty", "updated" to 0, "videos" to emptyList<VideoDto>())
        rows.forEach { it.processingStatus = VideoProcessingStatus.PROCESSING; it.lastProcessingError = null }
        videos.saveAll(rows)

        return try {
            val endpoint = if (reprocess) "/reprocess-existing" else "/analyze-existing"
            val analysisStarted = System.nanoTime()
            val response = try {
                restTemplate.postForObject(
                    "${importerUrl.trimEnd('/')}$endpoint",
                    HttpEntity(mapOf("videos" to rows.map(::analysisPayload)), importHeaders()),
                    Map::class.java
                ) ?: emptyMap<Any, Any>()
            } finally {
                registry.timer("ai_analysis_seconds", "endpoint", endpoint.removePrefix("/"))
                    .record(System.nanoTime() - analysisStarted, TimeUnit.NANOSECONDS)
            }
            val items = (response["videos"] as? List<*>).orEmpty()
            val byId = rows.associateBy { it.id }
            items.forEach { raw ->
                val item = raw as? Map<*, *> ?: return@forEach
                val id = (item["id"] as? Number)?.toLong() ?: return@forEach
                val video = byId[id] ?: return@forEach
                val confidence = (item["confidence"] as? Number)?.toDouble()?.coerceIn(0.0, 1.0)
                if (video.categorySource != MetadataSource.MANUAL) {
                    video.category = MetadataNormalizer.category(item["category"]?.toString(), confidence)
                    video.categorySource = MetadataSource.AI
                }
                if (video.tagsSource != MetadataSource.MANUAL) {
                    video.tags = MetadataNormalizer.tags(item["tags"]?.toString())
                    video.tagsSource = MetadataSource.AI
                }
                (item["previewFileName"]?.toString())?.takeIf { it.isNotBlank() }?.let { preview ->
                    files.resolveExisting(preview)
                    video.previewFileName = preview
                }
                (item["thumbnailSheetFileName"]?.toString())?.takeIf { it.isNotBlank() }?.let { sheet ->
                    files.resolveExisting(sheet)
                    video.thumbnailSheetFileName = sheet
                }
                (item["durationSec"] as? Number)?.toInt()?.takeIf { it > 0 }?.let { video.durationSec = it }
                video.aiConfidence = confidence
                video.processingStatus = VideoProcessingStatus.READY
                video.lastProcessingError = null
                video.updatedAt = Instant.now()
            }
            val receivedIds = items.mapNotNull { ((it as? Map<*, *>)?.get("id") as? Number)?.toLong() }.toSet()
            rows.filter { it.id !in receivedIds }.forEach {
                it.processingStatus = VideoProcessingStatus.FAILED
                it.lastProcessingError = "Importer returned no result"
            }
            videos.saveAll(rows)
            mapOf("status" to "analyzed", "updated" to receivedIds.size, "videos" to mapper.toDtos(rows, user))
        } catch (e: Exception) {
            rows.forEach {
                it.processingStatus = VideoProcessingStatus.FAILED
                it.lastProcessingError = (e.message ?: e.javaClass.simpleName).take(2000)
            }
            videos.saveAll(rows)
            throw ExternalServiceException("AI processing failed")
        }
    }

    fun reprocess(videoId: Long, user: User): Map<String, Any> = analyzeVideos(listOf(videoId), user, true)

    @Transactional
    fun deleteVideo(videoId: Long) {
        val video = requireVideo(videoId)
        val id = requireNotNull(video.id)
        val staged = files.stageDelete(listOf(video.storedFileName, video.previewFileName, video.thumbnailSheetFileName))
        registerFileFinalization(staged)
        video.status = VideoStatus.DELETED
        videos.save(video)
        likes.deleteAllByVideoId(id)
        views.deleteAllByVideoId(id)
        viewEvents.deleteAllByVideoId(id)
        favorites.deleteAllByVideoId(id)
        reports.deleteAllByVideoId(id)
        progress.deleteAllByVideoId(id)
        hidden.deleteAllByVideoId(id)
        impressions.deleteAllByVideoId(id)
        videos.delete(video)
    }

    @Transactional
    fun deleteVideos(videoIds: List<Long>): Int {
        var deleted = 0
        videoIds.distinct().take(100).forEach { id ->
            if (videos.existsById(id)) {
                deleteVideo(id)
                deleted++
            }
        }
        return deleted
    }

    fun file(videoId: Long): Path = files.resolveExisting(requirePublicMedia(videoId).storedFileName)

    fun preview(videoId: Long): Path {
        val name = requirePublicMedia(videoId).previewFileName ?: throw NotFoundException("Preview not found")
        return files.resolveExisting(name)
    }

    fun thumbnailSheet(videoId: Long): Path {
        val name = requirePublicMedia(videoId).thumbnailSheetFileName ?: throw NotFoundException("Thumbnail sheet not found")
        return files.resolveExisting(name)
    }

    fun adminFile(videoId: Long): Path = files.resolveExisting(requireAdminMedia(videoId).storedFileName)

    fun adminPreview(videoId: Long): Path {
        val name = requireAdminMedia(videoId).previewFileName ?: throw NotFoundException("Preview not found")
        return files.resolveExisting(name)
    }

    fun adminThumbnailSheet(videoId: Long): Path {
        val name = requireAdminMedia(videoId).thumbnailSheetFileName ?: throw NotFoundException("Thumbnail sheet not found")
        return files.resolveExisting(name)
    }

    fun reportReasonCounts(videoId: Long): List<AdminStatItemDto> =
        reports.reasonCounts(videoId, VideoReportStatus.OPEN).map { AdminStatItemDto(it.name, it.total) }

    private fun orderedUserVideos(ids: List<Long>, limit: Int, user: User): List<VideoDto> {
        val selected = ids.take(safeLimit(limit, 100))
        if (selected.isEmpty()) return emptyList()
        val byId = videos.videosByIds(selected, selected.size).associateBy { it.id }
        return mapper.toDtos(filterVisible(selected.mapNotNull(byId::get), user), user)
    }

    private fun filterVisible(rows: List<Video>, user: User?): List<Video> {
        val active = rows.filter { it.status == VideoStatus.ACTIVE && it.processingStatus == VideoProcessingStatus.READY }
        if (user == null) return active
        val excluded = hidden.findAllByUserId(user.id).map { it.videoId }.toSet() +
            reports.findAllByUserIdAndStatus(user.id, VideoReportStatus.OPEN).map { it.videoId }
        return active.filter { it.id !in excluded }
    }

    private fun diversify(candidates: List<Video>, limit: Int): List<Video> {
        val selected = mutableListOf<Video>()
        val deferred = mutableListOf<Video>()
        var lastCategory: String? = null
        var categoryStreak = 0
        var lastTag: String? = null
        var tagStreak = 0

        candidates.forEach { video ->
            if (selected.size >= limit) return@forEach
            val category = video.category?.lowercase()
            val tag = videoTags(video).firstOrNull()
            val allowed = !(category == lastCategory && categoryStreak >= 3) && !(tag != null && tag == lastTag && tagStreak >= 2)
            if (!allowed) {
                deferred += video
                return@forEach
            }
            selected += video
            categoryStreak = if (category == lastCategory) categoryStreak + 1 else 1
            tagStreak = if (tag != null && tag == lastTag) tagStreak + 1 else 1
            lastCategory = category
            lastTag = tag
        }
        deferred.asSequence().filter { it !in selected }.take(limit - selected.size).forEach(selected::add)
        return selected
    }

    private fun publicSpecification(query: String, category: String?, tag: String?): Specification<Video> =
        Specification { root, _, cb ->
            val predicates = mutableListOf<Predicate>(
                cb.equal(root.get<VideoStatus>("status"), VideoStatus.ACTIVE),
                cb.equal(root.get<VideoProcessingStatus>("processingStatus"), VideoProcessingStatus.READY)
            )
            if (query.isNotBlank()) {
                val pattern = "%$query%"
                predicates += cb.or(
                    cb.like(cb.lower(root.get("caption")), pattern),
                    cb.like(cb.lower(root.get("category")), pattern),
                    cb.like(cb.lower(root.get("tags")), pattern)
                )
            }
            category?.trim()?.takeIf { it.isNotBlank() }?.let {
                predicates += cb.equal(cb.lower(root.get("category")), it.lowercase())
            }
            tag?.trim()?.takeIf { it.isNotBlank() }?.let {
                predicates += cb.like(cb.lower(root.get("tags")), "%${it.lowercase()}%")
            }
            cb.and(*predicates.toTypedArray())
        }

    private fun adminSpecification(status: String?, issue: String?): Specification<Video> = Specification { root, _, cb ->
        val predicates = mutableListOf<Predicate>(cb.notEqual(root.get<VideoStatus>("status"), VideoStatus.DELETED))
        status?.takeIf { it.isNotBlank() }?.let { predicates += cb.equal(root.get<VideoStatus>("status"), parseStatus(it)) }
        when (issue?.lowercase()) {
            "no_category" -> predicates += cb.or(cb.isNull(root.get<String>("category")), cb.equal(cb.trim(root.get("category")), ""))
            "no_tags" -> predicates += cb.or(cb.isNull(root.get<String>("tags")), cb.equal(cb.trim(root.get("tags")), ""))
            "no_preview" -> predicates += cb.isNull(root.get<String>("previewFileName"))
            "no_duration" -> predicates += cb.isNull(root.get<Int>("durationSec"))
            "ai_review" -> predicates += cb.or(cb.isNull(root.get<Double>("aiConfidence")), cb.lessThan(root.get("aiConfidence"), 0.45))
            "failed" -> predicates += cb.equal(root.get<VideoProcessingStatus>("processingStatus"), VideoProcessingStatus.FAILED)
            "quarantined" -> predicates += cb.equal(root.get<VideoStatus>("status"), VideoStatus.QUARANTINED)
        }
        cb.and(*predicates.toTypedArray())
    }

    private fun searchVisibilityAndRating(user: User?, sort: String): Specification<Video> = Specification { root, query, cb ->
        requireNotNull(query) { "Search requires a select query" }
        val predicates = mutableListOf<Predicate>()
        if (user != null) {
            val hiddenQuery = query.subquery(Long::class.javaObjectType)
            val hiddenRow = hiddenQuery.from(HiddenVideo::class.java)
            hiddenQuery.select(hiddenRow.get("id")).where(
                cb.equal(hiddenRow.get<Long>("videoId"), root.get<Long>("id")),
                cb.equal(hiddenRow.get<Long>("userId"), user.id)
            )
            val reportQuery = query.subquery(Long::class.javaObjectType)
            val reportRow = reportQuery.from(VideoReport::class.java)
            reportQuery.select(reportRow.get("id")).where(
                cb.equal(reportRow.get<Long>("videoId"), root.get<Long>("id")),
                cb.equal(reportRow.get<Long>("userId"), user.id),
                cb.equal(reportRow.get<VideoReportStatus>("status"), VideoReportStatus.OPEN)
            )
            predicates += cb.not(cb.exists(hiddenQuery))
            predicates += cb.not(cb.exists(reportQuery))
        }
        // Count queries need the same visibility predicates, but no ordering.
        if (sort.equals("rating", true) && query.resultType != Long::class.javaObjectType && query.resultType != Long::class.javaPrimitiveType) {
            val favoriteCount = query.subquery(Long::class.javaObjectType)
            val favorite = favoriteCount.from(VideoFavorite::class.java)
            favoriteCount.select(cb.count(favorite)).where(cb.equal(favorite.get<Long>("videoId"), root.get<Long>("id")))
            val reportCount = query.subquery(Long::class.javaObjectType)
            val report = reportCount.from(VideoReport::class.java)
            reportCount.select(cb.count(report)).where(
                cb.equal(report.get<Long>("videoId"), root.get<Long>("id")),
                cb.equal(report.get<VideoReportStatus>("status"), VideoReportStatus.OPEN)
            )
            // Keep the database ordering consistent with VideoScoring.rating.
            val rating = cb.diff(
                cb.sum(cb.sum(root.get<Long>("views"), cb.prod(root.get<Long>("likes"), 3L)), cb.prod(favoriteCount, 5L)),
                cb.prod(reportCount, 10L)
            )
            query.orderBy(cb.desc(rating), cb.desc(root.get<Instant>("createdAt")), cb.desc(root.get<Long>("id")))
        }
        cb.and(*predicates.toTypedArray())
    }

    private fun searchSort(value: String): Sort = (when (value.lowercase()) {
        "views" -> Sort.by(Sort.Direction.DESC, "views")
        "likes" -> Sort.by(Sort.Direction.DESC, "likes")
        "oldest" -> Sort.by(Sort.Direction.ASC, "createdAt")
        else -> Sort.by(Sort.Direction.DESC, "createdAt")
    }).and(Sort.by(Sort.Direction.DESC, "id"))

    private fun analysisPayload(video: Video): Map<String, Any?> = mapOf(
        "id" to video.id,
        "telegramMessageId" to video.telegramMessageId,
        "storedFileName" to video.storedFileName,
        "previewFileName" to video.previewFileName,
        "thumbnailSheetFileName" to video.thumbnailSheetFileName
    )

    private fun importHeaders() = HttpHeaders().apply {
        contentType = MediaType.APPLICATION_JSON
        set("X-Import-Token", importToken)
    }

    private fun registerFileFinalization(staged: StagedFiles) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            files.commit(staged)
            return
        }
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCompletion(status: Int) {
                if (status == TransactionSynchronization.STATUS_COMMITTED) files.commit(staged) else files.restore(staged)
            }
        })
    }

    private fun requireVideo(id: Long): Video = videos.findById(id).orElseThrow { NotFoundException("Video not found") }

    private fun requireActiveVideo(id: Long): Video = requireVideo(id).also {
        if (it.status != VideoStatus.ACTIVE || it.processingStatus != VideoProcessingStatus.READY) {
            throw NotFoundException("Video is not available")
        }
    }

    private fun requirePublicMedia(id: Long): Video = requireVideo(id).also {
        if (it.status != VideoStatus.ACTIVE || it.processingStatus != VideoProcessingStatus.READY) {
            throw NotFoundException("Video not found")
        }
    }

    private fun requireAdminMedia(id: Long): Video = requireVideo(id).also {
        if (it.status == VideoStatus.DELETED) throw NotFoundException("Video not found")
    }

    private fun parseStatus(value: String): VideoStatus = runCatching { VideoStatus.valueOf(value.uppercase()) }
        .getOrElse { throw ValidationException("Unknown video status") }

    private fun videoTags(video: Video): List<String> = video.tags.orEmpty().split(',')
        .map { it.trim().lowercase() }.filter { it.isNotBlank() }

    private fun safeLimit(limit: Int, max: Int): Int = limit.coerceIn(1, max)

    private fun recordImpressions(rows: List<Video>, user: User?, surface: String) {
        if (rows.isEmpty()) return
        impressions.saveAll(rows.mapNotNull { video ->
            val id = video.id ?: return@mapNotNull null
            VideoImpression(userId = user?.id, videoId = id, surface = surface.take(40))
        })
    }
}
