package com.melltok.controller

import com.melltok.service.AuthService
import com.melltok.service.PersonalLibrary
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.*

data class CollectionInput(val name: String, val videoId: Long? = null)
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
                      @RequestParam(required = false) before: Long?) = library.page(viewer(request), id, before)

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

    @PutMapping("/interests")
    fun setInterests(request: HttpServletRequest, @RequestBody body: InterestInput) =
        library.interests(viewer(request), body.interests)
}
