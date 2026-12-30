package com.melltok.service

import com.melltok.dto.*
import com.melltok.exception.ConflictException
import com.melltok.exception.NotFoundException
import com.melltok.exception.ValidationException
import com.melltok.model.*
import com.melltok.repository.*
import jakarta.persistence.criteria.Predicate
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.data.jpa.domain.Specification
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.multipart.MultipartFile
import java.nio.file.Files
import java.time.Instant

@Service
class VideoManagementService(
    private val videos: VideoRepository,
    private val likes: VideoLikeRepository,
    private val views: VideoViewRepository,
    private val viewEvents: VideoViewEventRepository,
    private val progress: VideoProgressRepository,
    private val favorites: VideoFavoriteRepository,
    private val reports: VideoReportRepository,
    private val hidden: HiddenVideoRepository,
    private val impressions: VideoImpressionRepository,
    private val mapper: VideoMapperService,
    private val files: VideoFileService,
    @org.springframework.beans.factory.annotation.Value("\${app.quarantine-uploads:false}")
    private val quarantineUploads: Boolean = false,
    private val entityManager: jakarta.persistence.EntityManager? = null,
    private val aiJobs: VideoAiJobService? = null,
    @org.springframework.beans.factory.annotation.Value("\${importer.strict-media:false}")
    private val strictMedia: Boolean = false
) {
    private fun record(actor: Long, video: Video, action: AccountAction) {
        entityManager?.persist(AccountAudit(actorId = actor, targetId = requireNotNull(video.id), action = action))
    }

    @Transactional
    fun updateMeta(videoId: Long, request: UpdateVideoMetaRequest, user: User): VideoDto {
        val video = videos.lockAllByIdIn(listOf(videoId)).singleOrNull() ?: throw NotFoundException("Video not found")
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
        record(user.id, video, AccountAction.VIDEO_EDIT)
        return mapper.toDto(videos.save(video), user)
    }

    @Transactional
    fun updateStatus(videoId: Long, statusName: String, user: User): VideoDto {
        val video = videos.lockAllByIdIn(listOf(videoId)).singleOrNull() ?: throw NotFoundException("Video not found")
        val status = parseStatus(statusName)
        if (status == VideoStatus.DELETED) throw ValidationException("Use the delete endpoint for permanent deletion")
        if (status == VideoStatus.ACTIVE) {
            video.requireUploadApproval()
            files.requirePublicationIntegrity(video)
        }
        video.status = status
        record(user.id, video, AccountAction.valueOf("VIDEO_" + status.name))
        video.updatedAt = Instant.now()
        return mapper.toDto(videos.save(video), user)
    }

    fun adminVideos(status: String?, issue: String?, page: Int, size: Int, user: User): VideoPageDto {
        val safePage = page.coerceAtLeast(0)
        val safeSize = size.coerceIn(1, 100)
        require(safePage.toLong() * safeSize <= Int.MAX_VALUE) { "Pagination offset exceeds the JPA limit" }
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
        status: String? = null,
        actor: Long? = null
    ): Int {
        val nextStatus = status?.takeIf { it.isNotBlank() }?.let(::parseStatus)
        if (nextStatus == VideoStatus.DELETED) {
            throw ValidationException("Use the delete endpoint for permanent deletion")
        }
        val rows = videos.lockAllByIdIn(videoIds.distinct().take(100))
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
            if (nextStatus == VideoStatus.ACTIVE) {
                video.requireUploadApproval()
                files.requirePublicationIntegrity(video)
            }
            if (nextStatus != null) video.status = nextStatus
            if (actor != null) record(actor, video, nextStatus?.let { AccountAction.valueOf("VIDEO_" + it.name) }
                ?: AccountAction.VIDEO_EDIT)
            video.updatedAt = Instant.now()
        }
        videos.saveAll(rows)
        return rows.size
    }

    @Transactional
    fun importVideo(request: ImportVideoRequest): ImportVideoResponse {
        if (strictMedia) {
            val id = request.telegramMessageId
            if (id == null || id <= 0 || request.sourceChatId.isNullOrBlank() ||
                !request.storedFileName.matches(Regex("tg_" + id + "\\.(mp4|mov|mkv|webm|avi|m4v)")) ||
                request.fileHash == null || request.sizeBytes == null ||
                request.previewFileName != null || request.thumbnailSheetFileName != null)
                throw ValidationException("Cloud import requires source, exact file identity and server-generated previews")
        } else request.telegramMessageId?.let { id ->
            videos.findByTelegramMessageId(id)?.let { return ImportVideoResponse(false, mapper.toDto(it, null)) }
        }
        val path = files.resolveExisting(request.storedFileName)
        if (strictMedia && (request.sizeBytes != Files.size(path) || Files.size(path) !in 1..(500L * 1024 * 1024)))
            throw ValidationException("File size does not match stored media")
        val actualHash = files.sha256(path)
        if (request.fileHash != null && !request.fileHash.equals(actualHash, true)) {
            throw ValidationException("File hash does not match stored media")
        }
        if (strictMedia) request.telegramMessageId?.let { id ->
            videos.findByTelegramMessageId(id)?.let { existing ->
                if (existing.sourceChatId != request.sourceChatId || existing.fileHash != actualHash)
                    throw ConflictException("Telegram message is already registered with different source or media")
                val original = files.resolveExisting(existing.storedFileName)
                if (files.sha256(original) != actualHash) throw ConflictException("Registered media has changed")
            }
        }
        videos.findByFileHash(actualHash)?.let { found ->
            // Serialize receipt creation with permanent deletion of the canonical video.
            val existing = if (entityManager != null) {
                val locked = videos.lockAllByIdIn(listOf(requireNotNull(found.id))).singleOrNull()
                    ?: throw ConflictException("Registered media was removed")
                if (locked.fileHash != actualHash) throw ConflictException("Registered media has changed")
                locked
            } else found
            // A retry or a stale DB hash alone must never authorize cleanup.
            val incoming = listOfNotNull(request.storedFileName, request.previewFileName, request.thumbnailSheetFileName)
            val original = files.resolveOptional(existing.storedFileName)
            if (strictMedia && (original == null || files.sha256(original) != actualHash))
                throw ConflictException("Registered media is missing or has changed")
            val verified = original != null && !Files.isSameFile(path, original) &&
                videos.countMediaReferences(incoming) == 0L && files.sha256(original) == actualHash
            val messageId = request.telegramMessageId
            val size = existing.sizeBytes
            if (verified && entityManager != null && messageId != null) {
                if (size == null || size <= 0 || Files.size(requireNotNull(original)) != size || Files.size(path) != size)
                    throw ConflictException("Cannot verify duplicate receipt size")
                val vid = requireNotNull(existing.id)
                val receipts = entityManager.createQuery(
                    "select r from TelegramMediaReceipt r where r.videoId = :video and r.messageId = :message",
                    TelegramMediaReceipt::class.java
                ).setParameter("video", vid).setParameter("message", messageId).resultList
                val prior = receipts.singleOrNull()
                if (prior == null) {
                    entityManager.persist(TelegramMediaReceipt(videoId = vid, messageId = messageId,
                        sourceChatId = request.sourceChatId, fileName = existing.storedFileName,
                        fileHash = actualHash, sizeBytes = size))
                } else if (prior.fileName != existing.storedFileName || prior.fileHash != actualHash ||
                    prior.sizeBytes != size || prior.deletedAt != null || prior.sourceChatId != request.sourceChatId) {
                    throw ConflictException("Telegram duplicate receipt conflicts with previous identity")
                }
            }
            return ImportVideoResponse(false, mapper.toDto(existing, null), existing.storedFileName.takeIf { verified })
        }

        val scanned = if (strictMedia) files.inspectImported(path, actualHash) else null
        if (scanned != null && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
                override fun afterCompletion(status: Int) {
                    if (status == TransactionSynchronization.STATUS_ROLLED_BACK)
                        files.cleanupImportedImages(listOf(scanned.preview, scanned.thumbnailSheet))
                }
            })
        }
        val confidence = request.aiConfidence?.coerceIn(0.0, 1.0).takeUnless { strictMedia }
        val category = MetadataNormalizer.category(request.category.takeUnless { strictMedia }, confidence)
        val analysis = if (strictMedia || (request.aiStatus == null && confidence == null && request.aiError == null))
            VideoAiStatus.PENDING else analysisStatus(request.aiStatus, request.aiError, category)
        val source = if (confidence != null) MetadataSource.AI else MetadataSource.IMPORT
        val video = videos.save(
            Video(
                telegramMessageId = request.telegramMessageId,
                storedFileName = request.storedFileName,
                previewFileName = scanned?.preview ?: request.previewFileName?.also(files::resolveExisting),
                thumbnailSheetFileName = scanned?.thumbnailSheet ?: request.thumbnailSheetFileName?.also(files::resolveExisting),
                originalFileName = request.originalFileName,
                sourceChatId = request.sourceChatId,
                sourceMessageUrl = request.sourceMessageUrl,
                sourceAuthor = request.sourceAuthor?.trim()?.take(255)?.ifBlank { null },
                sizeBytes = Files.size(path),
                durationSec = scanned?.inspection?.seconds ?: request.durationSec,
                status = if (scanned != null) VideoStatus.QUARANTINED else VideoStatus.ACTIVE,
                publicationRights = scanned?.let { "UNKNOWN" },
                uploadReview = scanned?.let { "PENDING" },
                visualSignature = scanned?.inspection?.signature,
                similarVideoId = scanned?.inspection?.let { scan ->
                    videos.visualCandidates(scan.seconds).firstOrNull { scan.similar(it.visualSignature) }?.id
                },
                uploadWidth = scanned?.inspection?.width,
                uploadHeight = scanned?.inspection?.height,
                fileHash = actualHash,
                caption = MetadataNormalizer.caption(request.caption),
                category = category,
                tags = MetadataNormalizer.tags(request.tags.takeUnless { strictMedia }),
                categorySource = source,
                tagsSource = source,
                aiConfidence = confidence,
                aiStatus = analysis,
                aiError = analysisError(analysis, request.aiError.takeUnless { strictMedia }),
                processingStatus = VideoProcessingStatus.READY
            )
        )
        if (strictMedia) requireNotNull(aiJobs).enqueueImported(requireNotNull(video.id))
        return ImportVideoResponse(true, mapper.toDto(video, null))
    }

    @Transactional
    fun upload(file: MultipartFile, caption: String?, category: String?, tags: String?, user: User): VideoDto {
        val cleanCaption = MetadataNormalizer.caption(caption)
        val cleanCategory = MetadataNormalizer.category(category, strict = !category.isNullOrBlank())
        val cleanTags = MetadataNormalizer.tags(tags)
        validateVideoUpload(file)
        val (fileName, path, inspection) = files.store(file)
        try {
            // Also covers commit-time failures, which occur after this method returns.
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
                    override fun afterCompletion(status: Int) {
                        if (status == TransactionSynchronization.STATUS_ROLLED_BACK) Files.deleteIfExists(path)
                    }
                })
            }
            return registerUpload(StoredUpload(fileName, path, inspection), file.originalFilename,
                cleanCaption, cleanCategory, cleanTags, user)
        } catch (error: Exception) {
            try {
                Files.deleteIfExists(path)
            } catch (cleanupError: Exception) {
                error.addSuppressed(cleanupError)
            }
            throw error
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun registerUpload(
        upload: StoredUpload, originalName: String?, cleanCaption: String?,
        cleanCategory: String?, cleanTags: String?, user: User
    ): VideoDto {
        val (fileName, path, inspection) = upload
        val hash = files.sha256(path)
        if (inspection != null && hash != inspection.hash) throw UploadRejected("SCAN_FAILED")
        val similarId = inspection?.let { scan ->
            videos.visualCandidates(scan.seconds).firstOrNull { scan.similar(it.visualSignature) }?.id
        }
        videos.findByFileHash(hash)?.let {
            throw ConflictException("This video file already exists")
        }
        val video = videos.save(
            Video(
                storedFileName = fileName,
                originalFileName = originalName?.take(255),
                status = if (quarantineUploads || inspection != null) VideoStatus.QUARANTINED else VideoStatus.ACTIVE,
                uploadReview = inspection?.let { "PENDING" },
                publicationRights = inspection?.let { "UNKNOWN" },
                visualSignature = inspection?.signature,
                similarVideoId = similarId,
                uploadWidth = inspection?.width,
                uploadHeight = inspection?.height,
                durationSec = inspection?.seconds,
                sizeBytes = Files.size(path),
                fileHash = hash,
                caption = cleanCaption,
                category = cleanCategory,
                tags = cleanTags,
                categorySource = if (cleanCategory == null) MetadataSource.IMPORT else MetadataSource.MANUAL,
                tagsSource = if (cleanTags == null) MetadataSource.IMPORT else MetadataSource.MANUAL,
                processingStatus = VideoProcessingStatus.READY
            )
        )
        record(user.id, video, AccountAction.VIDEO_UPLOAD)
        if (inspection != null) aiJobs?.enqueue(listOf(requireNotNull(video.id)), false, user)
        return mapper.toDto(video, user)
    }

    @Transactional
    fun approveUpload(videoId: Long, request: ApproveUploadRequest, user: User): VideoDto {
        if (!request.reviewed) throw ValidationException("Manual review confirmation required")
        val video = videos.lockAllByIdIn(listOf(videoId)).singleOrNull() ?: throw NotFoundException("Video not found")
        if (video.status != VideoStatus.QUARANTINED || video.uploadReview == null ||
            video.visualSignature == null || video.processingStatus != VideoProcessingStatus.READY)
            throw ConflictException("Video is not awaiting manual upload review")
        if ((video.uploadReview != "CLEAR" || video.similarVideoId != null) && !request.acceptWarnings)
            throw ConflictException("Review warnings must be acknowledged")
        if (video.publicationRights != null && !request.publicationAuthorized)
            throw ConflictException("Confirm that this video may be published")
        val path = files.resolveExisting(video.storedFileName)
        if (files.sha256(path) != video.fileHash) throw UploadRejected("SCAN_FAILED")
        files.requirePublicationIntegrity(video)
        if (video.publicationRights != null) video.publicationRights = "AUTHORIZED"
        request.sourceAuthor?.trim()?.take(255)?.ifBlank { null }?.let { video.sourceAuthor = it }
        if (video.uploadReview == "PENDING") video.uploadReview = "UNCERTAIN"
        video.uploadApprovedAt = Instant.now()
        video.status = VideoStatus.ACTIVE
        video.updatedAt = Instant.now()
        record(user.id, video, AccountAction.VIDEO_ACTIVE)
        return mapper.toDto(videos.save(video), user)
    }

    @Transactional
    fun deleteVideo(videoId: Long, actor: Long? = null) {
        val video = videos.lockAllByIdIn(listOf(videoId)).singleOrNull() ?: throw NotFoundException("Video not found")
        val id = requireNotNull(video.id)
        val names = listOfNotNull(video.storedFileName, video.previewFileName, video.thumbnailSheetFileName).distinct()
            .filter { videos.countOtherMediaReferences(id, it) == 0L }
        val staged = files.stageDelete(names)
        registerFileFinalization(staged)
        video.status = VideoStatus.DELETED
        if (actor != null) record(actor, video, AccountAction.VIDEO_DELETE)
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
    fun deleteVideos(videoIds: List<Long>, actor: Long? = null): Int {
        var deleted = 0
        videoIds.distinct().take(100).sorted().forEach { id ->
            if (videos.existsById(id)) {
                deleteVideo(id, actor)
                deleted++
            }
        }
        return deleted
    }

    fun reportReasonCounts(videoId: Long): List<AdminStatItemDto> =
        reports.reasonCounts(videoId, VideoReportStatus.OPEN).map { AdminStatItemDto(it.name, it.total) }

    private fun adminSpecification(status: String?, issue: String?): Specification<Video> = Specification { root, _, cb ->
        val predicates = mutableListOf<Predicate>(cb.notEqual(root.get<VideoStatus>("status"), VideoStatus.DELETED))
        status?.takeIf { it.isNotBlank() }?.let { predicates += cb.equal(root.get<VideoStatus>("status"), parseStatus(it)) }
        when (issue?.lowercase()) {
            "no_category" -> predicates += cb.or(cb.isNull(root.get<String>("category")), cb.equal(cb.trim(root.get("category")), ""))
            "no_tags" -> predicates += cb.or(cb.isNull(root.get<String>("tags")), cb.equal(cb.trim(root.get("tags")), ""))
            "no_preview" -> predicates += cb.isNull(root.get<String>("previewFileName"))
            "no_duration" -> predicates += cb.isNull(root.get<Int>("durationSec"))
            "ai_review" -> predicates += cb.or(cb.isNull(root.get<Double>("aiConfidence")),
                cb.lessThan(root.get("aiConfidence"), 0.45),
                root.get<VideoAiStatus>("aiStatus").`in`(VideoAiStatus.UNKNOWN, VideoAiStatus.FAILED))
            "failed" -> predicates += cb.equal(root.get<VideoProcessingStatus>("processingStatus"), VideoProcessingStatus.FAILED)
            "quarantined" -> predicates += cb.equal(root.get<VideoStatus>("status"), VideoStatus.QUARANTINED)
        }
        cb.and(*predicates.toTypedArray())
    }

    private fun registerFileFinalization(staged: StagedFiles) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            files.commit(staged)
            return
        }
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCompletion(status: Int) {
                when (status) {
                    TransactionSynchronization.STATUS_COMMITTED -> files.commit(staged)
                    TransactionSynchronization.STATUS_ROLLED_BACK -> files.restore(staged)
                    // An uncertain commit leaves the durable trash journal for reconciliation.
                    else -> Unit
                }
            }
        })
    }

    private fun parseStatus(value: String): VideoStatus = runCatching { VideoStatus.valueOf(value.uppercase()) }
        .getOrElse { throw ValidationException("Unknown video status") }
}
