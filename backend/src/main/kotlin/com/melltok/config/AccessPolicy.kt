package com.melltok.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

@Component
class AccessPolicy(@Value("\${app.closed-access:false}") val closed: Boolean)
