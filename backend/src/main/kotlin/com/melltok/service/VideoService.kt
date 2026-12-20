package com.melltok.service

import com.melltok.dto.*
import com.melltok.exception.ConflictException
import com.melltok.exception.NotFoundException
import com.melltok.exception.ValidationException
import com.melltok.model.*
import com.melltok.repository.*
import io.micrometer.core.instrument.MeterRegistry
import jakarta.persistence.criteria.Predicate
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.data.jpa.domain.Specification
import org.springframework.stereotype.Service
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.multipart.MultipartFile
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import java.time.temporal.ChronoUnit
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
    private val deliveries: RecommendationDeliveryRepository,
    private val searchEvents: SearchQueryEventRepository,
    private val mapper: VideoMapperService,
    private val preferences: PreferenceService,
    private val quality: VideoQualityService,
    private val abuse: AbuseProtectionService,
    private val files: VideoFileService,
    private val ai: VideoAiService,
    private val registry: MeterRegistry,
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
        return VideoPageDto(dtos, safePage, safeSize, result.totalElements, result.hasNext())
    }

    fun getById(videoId: Long, user: User?): VideoDto = mapper.toDto(requireActiveVideo(videoId), user)

    fun getAdminVideoById(videoId: Long, user: User): VideoDto = mapper.toDto(requireAdminMedia(videoId), user)

    fun feed(limit: Int, user: User?): List<VideoDto> {
        val selected = filterVisible(videos.randomVideos(safeLimit(limit, 50) * 3), user).take(safeLimit(limit, 50))
        return mapper.toDtos(selected, user)
    }

    fun latest(limit: Int, user: User?, afterId: Long? = null): List<VideoDto> {
        val safe = safeLimit(limit, 50)
        val visible = publicSpecification("", null, null).and(searchVisibilityAndRating(user, "latest"))
        val candidates = if (afterId == null) visible else visible.and { root, _, cb ->
            cb.lessThan(root.get<Long>("id"), afterId)
        }
        val selected = videos.findBy<Video, List<Video>>(candidates) { it.sortBy(Sort.by(Sort.Direction.DESC, "id")).limit(safe).all() }
        return mapper.toDtos(selected, user)
    }

    fun popular(limit: Int, user: User?): List<VideoDto> {
        val safe = safeLimit(limit, 50)
        val selected = filterVisible(videos.popularVideos(safe * 3), user).take(safe)
        return mapper.toDtos(selected, user)
    }

    fun byCategory(category: String, limit: Int, user: User?): List<VideoDto> {
        val safe = safeLimit(limit, 50)
        val selected = filterVisible(videos.videosByCategory(category.trim(), safe * 3), user).take(safe)
        return mapper.toDtos(selected, user)
    }

    fun byTag(tag: String, limit: Int, user: User?): List<VideoDto> {
        val safe = safeLimit(limit, 50)
        val selected = filterVisible(videos.videosByTag(tag.trim(), safe * 3), user).take(safe)
        return mapper.toDtos(selected, user)
    }

    fun favorites(limit: Int, user: User): List<VideoDto> = orderedUserVideos(
        favorites.findAllByUserIdOrderByCreatedAtDesc(user.id).map { it.videoId }, limit, user
    )

    fun history(limit: Int, user: User): List<VideoDto> = orderedUserVideos(
        views.historyVideoIds(user.id).distinct(), limit, user
    )

    fun continueWatching(limit: Int, user: User): List<VideoDto> = orderedUserVideos(
        progress.continueWatchingVideoIds(user.id).distinct(), limit, user
    )

    // The original endpoint remains available to clients using a short exclusion list.
    fun recommended(limit: Int, user: User, excludeIds: Set<Long> = emptySet()): List<VideoDto> =
        mapper.toDtos(rankRecommendations(user, safeLimit(limit, 50), null, excludeIds).first, user)

    @Transactional
    fun recommendationPage(user: User, sessionId: UUID?, page: Int): RecommendationPageDto {
        if (page < 0 || (sessionId == null) != (page == 0)) throw ValidationException("Invalid recommendation cursor")
        val session = sessionId ?: UUID.randomUUID()
        val limit = 20
        if (page > 0) {
            // A response may be lost after commit. Replaying a page must not consume the next one.
            val issued = deliveries.findByUserIdAndSessionIdAndPageNumberOrderById(user.id, session, page)
            if (issued.isNotEmpty()) {
                val items = orderedUserVideos(issued.map { it.videoId }, limit, user)
                return RecommendationPageDto(items, session, page, issued.first().hasMore)
            }
        }
        val (selected, more) = rankRecommendations(user, limit, session, emptySet())
        deliveries.saveAll(selected.map { RecommendationDelivery(
            userId = user.id, sessionId = session, pageNumber = page, videoId = requireNotNull(it.id), hasMore = more
        ) })
        return RecommendationPageDto(mapper.toDtos(selected, user), session, page, more)
    }

    @Scheduled(fixedDelay = 3_600_000)
    @Transactional
    fun expireRecommendationDeliveries() {
        deliveries.expire(Instant.now().minus(1, ChronoUnit.DAYS))
    }

    private fun rankRecommendations(user: User, limit: Int, session: UUID?, excludeIds: Set<Long>): Pair<List<Video>, Boolean> {
        val started = System.nanoTime()
        val weights = preferences.recommendationWeights(user.id, hidden.findAllByUserId(user.id))
        fun interests(type: PreferenceType, count: Int) = weights.entries
            .filter { it.key.first == type && it.value > 0.25 }.sortedByDescending { it.value }
            .take(count).map { it.key.second }
        val categories = interests(PreferenceType.CATEGORY, 5)
        val tags = interests(PreferenceType.TAG, 6)

        // Apply exclusions before limiting every candidate pool, including the long tail.
        val eligible = publicSpecification("", null, null).and(searchVisibilityAndRating(user, "latest"))
            .and { root, query, cb ->
                requireNotNull(query)
                val id = root.get<Long>("id")
                val predicates = mutableListOf<Predicate>()
                val watched = query.subquery(Long::class.javaObjectType)
                val view = watched.from(VideoView::class.java)
                watched.select(view.get("id")).where(cb.equal(view.get<Long>("userId"), user.id), cb.equal(view.get<Long>("videoId"), id))
                predicates += cb.not(cb.exists(watched))
                if (session != null) {
                    val sent = query.subquery(Long::class.javaObjectType)
                    val row = sent.from(RecommendationDelivery::class.java)
                    sent.select(row.get("id")).where(cb.equal(row.get<Long>("userId"), user.id),
                        cb.equal(row.get<UUID>("sessionId"), session), cb.equal(row.get<Long>("videoId"), id))
                    predicates += cb.not(cb.exists(sent))
                }
                if (excludeIds.isNotEmpty()) predicates += cb.not(id.`in`(excludeIds))
                weights.filterValues { it < -1.0 }.keys.forEach { (type, value) ->
                    predicates += cb.not(matchesInterest(root, cb, type, value))
                }
                cb.and(*predicates.toTypedArray())
            }
        val preferred = Specification<Video> { root, _, cb ->
            val matches = categories.map { matchesInterest(root, cb, PreferenceType.CATEGORY, it) } +
                tags.map { matchesInterest(root, cb, PreferenceType.TAG, it) }
            cb.or(*matches.toTypedArray())
        }
        val poolSize = limit * 4
        fun pool(spec: Specification<Video>, size: Int) = videos.findBy<Video, List<Video>>(spec) { it.limit(size).all() }
        val byRating = searchVisibilityAndRating(null, "rating")
        val popular = pool(eligible.and(byRating), poolSize)
        val personal = if (tags.isEmpty() && categories.isEmpty()) emptyList()
            else pool(eligible.and(preferred).and(byRating), poolSize)
        val recent = videos.findBy<Video, List<Video>>(eligible) { it.sortBy(Sort.by(Sort.Direction.DESC, "id")).limit(poolSize / 2).all() }
        val random = pool(eligible.and { _, query, cb ->
            query?.orderBy(cb.asc(cb.function("random", Double::class.javaObjectType)))
            cb.conjunction()
        }, poolSize / 2)
        val scores = quality.scores((personal + popular).distinctBy { it.id })
        val byQuality = compareByDescending<Video> { scores[it.id]?.qualityScore ?: 0.0 }
            .thenByDescending { it.views + it.likes * 3 }.thenByDescending { it.createdAt }
        val selected = linkedMapOf<Long, Video>()
        fun fill(pool: List<Video>, target: Int) {
            for (video in pool) {
                if (selected.size >= target) break
                selected.putIfAbsent(requireNotNull(video.id), video)
            }
        }
        fill(personal.sortedWith(byQuality), kotlin.math.round(limit * 0.7).toInt())
        fill(popular.sortedWith(byQuality), kotlin.math.round(limit * 0.9).toInt())
        fill(recent, selected.size + (limit - selected.size) / 2)
        fill(random, limit)
        fill(popular, limit)
        registry.timer("recommendation_generation_seconds").record(System.nanoTime() - started, TimeUnit.NANOSECONDS)
        return diversify(selected.values.toList(), limit) to (popular.size > limit)
    }

    private fun matchesInterest(
        root: jakarta.persistence.criteria.Root<Video>, cb: jakarta.persistence.criteria.CriteriaBuilder,
        type: PreferenceType, value: String
    ): Predicate {
        if (type == PreferenceType.CATEGORY) return cb.equal(cb.lower(cb.trim(cb.coalesce(root.get("category"), ""))), value)
        // Stored tags are comma-separated. Delimit both ends to avoid matching substrings.
        val tags = cb.lower(cb.coalesce(root.get("tags"), ""))
        val normalized = cb.function("replace", String::class.java, tags, cb.literal(", "), cb.literal(","))
        return cb.gt(cb.locate(cb.concat(cb.concat(",", normalized), ","), ",$value,"), 0)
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
        val result = videos.findAll(spec, PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt", "id")))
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
    fun importVideo(request: ImportVideoRequest): ImportVideoResponse {
        request.telegramMessageId?.let { id ->
            videos.findByTelegramMessageId(id)?.let { return ImportVideoResponse(false, mapper.toDto(it, null)) }
        }
        val path = files.resolveExisting(request.storedFileName)
        val actualHash = files.sha256(path)
        if (request.fileHash != null && !request.fileHash.equals(actualHash, true)) {
            throw ValidationException("File hash does not match stored media")
        }
        videos.findByFileHash(actualHash)?.let { existing ->
            // A retry or a stale DB hash alone must never authorize cleanup.
            val incoming = listOfNotNull(request.storedFileName, request.previewFileName, request.thumbnailSheetFileName)
            val original = files.resolveOptional(existing.storedFileName)
            val verified = original != null && !Files.isSameFile(path, original) &&
                videos.countMediaReferences(incoming) == 0L && files.sha256(original) == actualHash
            return ImportVideoResponse(false, mapper.toDto(existing, null), existing.storedFileName.takeIf { verified })
        }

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
        return ImportVideoResponse(true, mapper.toDto(video, null))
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
            hidden.save(HiddenVideo(userId = user.id, videoId = id, hiddenCategory = video.category, hiddenTags = video.tags))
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

    fun analyzeVideos(videoIds: List<Long>, user: User, reprocess: Boolean = false): Map<String, Any> =
        ai.analyzeVideos(videoIds, user, reprocess)

    fun reprocess(videoId: Long, user: User): Map<String, Any> = ai.reprocess(videoId, user)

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
        val safe = safeLimit(limit, 100)
        val visible = publicSpecification("", null, null).and(searchVisibilityAndRating(user, "latest"))
        val selected = ids.asSequence().chunked(100).flatMap { batch ->
            val byId = videos.findAll(visible.and { root, _, _ -> root.get<Long>("id").`in`(batch) }).associateBy { it.id }
            batch.mapNotNull(byId::get)
        }.take(safe).toList()
        return mapper.toDtos(selected, user)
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

    fun recordImpression(videoId: Long, user: User?, surface: String) {
        if (surface !in setOf("feed", "recommended", "search", "latest", "popular", "favorites", "history", "continue")) {
            throw ValidationException("Unknown surface")
        }
        requireActiveVideo(videoId)
        impressions.save(VideoImpression(userId = user?.id, videoId = videoId, surface = surface))
    }
}
