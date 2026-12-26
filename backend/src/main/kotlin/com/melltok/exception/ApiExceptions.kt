package com.melltok.exception

open class ApiException(message: String) : RuntimeException(message)
class UnauthorizedException(message: String) : ApiException(message)
class ForbiddenException(message: String) : ApiException(message)
class NotFoundException(message: String) : ApiException(message)
class ConflictException(message: String) : ApiException(message)
class TooManyRequestsException(message: String) : ApiException(message)
open class ValidationException(message: String) : ApiException(message)
class StorageCapacityException(val reason: String) : ValidationException(
    if (reason == "quota") "Недостаточно места в пределах квоты видео" else "Сохранён резерв свободного места на диске"
)
class ExternalServiceException(message: String) : ApiException(message)
