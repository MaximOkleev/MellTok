package com.melltok.model

import jakarta.persistence.*

@Entity
@Table(name = "video_collections", uniqueConstraints = [UniqueConstraint(columnNames = ["user_id", "name_key"])])
class VideoCollection(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long = 0,
    @Column(name = "user_id", nullable = false) var userId: Long,
    @Column(nullable = false, length = 80) var name: String,
    @Column(name = "name_key", nullable = false, length = 240) var nameKey: String
)

@Entity
@Table(name = "collection_items", uniqueConstraints = [UniqueConstraint(columnNames = ["collection_id", "video_id"])])
class CollectionItem(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long = 0,
    @Column(name = "collection_id", nullable = false) var collectionId: Long,
    @Column(name = "video_id", nullable = false) var videoId: Long
)
