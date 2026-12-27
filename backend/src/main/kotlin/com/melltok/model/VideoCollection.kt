package com.melltok.model

import jakarta.persistence.*
import org.hibernate.annotations.OnDelete
import org.hibernate.annotations.OnDeleteAction

@Entity
@Table(name = "video_collections", uniqueConstraints = [UniqueConstraint(columnNames = ["user_id", "name_key"])])
class VideoCollection(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long = 0,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    var account: User,
    @Column(nullable = false, length = 80) var name: String,
    @Column(name = "name_key", nullable = false, length = 240) var nameKey: String
)

@Entity
@Table(name = "collection_items", uniqueConstraints = [UniqueConstraint(columnNames = ["collection_id", "video_id"])])
class CollectionItem(
    @Id @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "collectionItemId")
    @SequenceGenerator(name = "collectionItemId", sequenceName = "collection_items_id_seq", allocationSize = 1)
    var id: Long = 0,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "collection_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    var collection: VideoCollection,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "video_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    var video: Video,
    @Column(name = "sort_position", nullable = false) var sortPosition: Long = 0,
    @Column(name = "resume_point", nullable = false) var resumePoint: Boolean = false
) {
    // Sequence IDs are allocated before insertion. New items start in insertion order.
    @PrePersist
    fun initialPosition() {
        sortPosition = id
    }
}
