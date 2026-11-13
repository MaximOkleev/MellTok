package com.melltok.model

import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/** Singleton row used to serialize role changes and user deletion across instances. */
@Entity
@Table(name = "admin_guard")
class AdminGuard(@Id var id: Long = 1)
