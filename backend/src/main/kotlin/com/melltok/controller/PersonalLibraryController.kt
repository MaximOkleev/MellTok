package com.melltok.controller

import com.melltok.service.AuthService
import com.melltok.service.PersonalLibrary
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.*

data class CollectionInput(val name: String, val videoId: Long? = null)
data class CollectionOrderInput(val direction: String)
data class CollectionMoveInput(val targetCollectionId: Long)
data class InterestInput(val interests: List<String>)

@RestController
@RequestMapping("/api/me")
class PersonalLibraryController(private val auth: AuthService, private val library: PersonalLibrary) {
    private fun viewer(request: HttpServletRequest) = auth.requireUser(request.getHeader("Authorization"))

    @GetMapping("/collections")
    fun listCollections(request: HttpServletRequest, @RequestParam(required = false) videoId: Long?) =
        library.list(viewer(request), videoId)

    @PostMapping("/collections")
    fun createCollection(request: HttpServletRequest, @RequestBody body: CollectionInput) =
        library.save(viewer(request), null, body.name, body.videoId)

    @PutMapping("/collections/{id}")
    fun renameCollection(request: HttpServletRequest, @PathVariable id: Long, @RequestBody body: CollectionInput) =
        library.save(viewer(request), id, body.name, null)

    @DeleteMapping("/collections/{id}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun deleteCollection(request: HttpServletRequest, @PathVariable id: Long) =
        library.remove(viewer(request), id)

    @GetMapping("/collections/{id}")
    fun getCollection(request: HttpServletRequest, @PathVariable id: Long,
                      @RequestParam(required = false) before: Long?,
                      @RequestParam(defaultValue = "false") resume: Boolean) =
        library.page(viewer(request), id, before, resume)

    @PutMapping("/collections/watch-later/videos/{videoId}")
    fun watchLater(request: HttpServletRequest, @PathVariable videoId: Long) =
        library.watchLater(viewer(request), videoId)

    @PutMapping("/collections/{id}/videos/{videoId}/order")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun reorderVideo(request: HttpServletRequest, @PathVariable id: Long, @PathVariable videoId: Long,
                     @RequestBody body: CollectionOrderInput) =
        library.reorder(viewer(request), id, videoId, body.direction)

    @PostMapping("/collections/{id}/videos/{videoId}/move")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun moveVideo(request: HttpServletRequest, @PathVariable id: Long, @PathVariable videoId: Long,
                  @RequestBody body: CollectionMoveInput) =
        library.move(viewer(request), id, videoId, body.targetCollectionId)

    @PutMapping("/collections/{id}/videos/{videoId}/resume")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun resumeCollection(request: HttpServletRequest, @PathVariable id: Long, @PathVariable videoId: Long) =
        library.resume(viewer(request), id, videoId)

    @PutMapping("/collections/{id}/videos/{videoId}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun addToCollection(request: HttpServletRequest, @PathVariable id: Long, @PathVariable videoId: Long) =
        library.membership(viewer(request), id, videoId, true)

    @DeleteMapping("/collections/{id}/videos/{videoId}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    fun removeFromCollection(request: HttpServletRequest, @PathVariable id: Long, @PathVariable videoId: Long) =
        library.membership(viewer(request), id, videoId, false)

    @GetMapping("/interests")
    fun getInterests(request: HttpServletRequest) = library.interests(viewer(request))

    @GetMapping("/interests/learned")
    fun learned(request: HttpServletRequest) = library.learned(viewer(request))

    @PutMapping("/interests")
    fun setInterests(request: HttpServletRequest, @RequestBody body: InterestInput) =
        library.interests(viewer(request), body.interests)

    @PostMapping("/interests/reset-learned")
    fun resetLearnedInterests(request: HttpServletRequest) = library.resetLearnedInterests(viewer(request))
}
