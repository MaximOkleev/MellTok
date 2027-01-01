package com.melltok.exception

open class ApiException(message: String) : RuntimeException(message)
class UnauthorizedException(message: String) : ApiException(message)
open class ForbiddenException(message: String) : ApiException(message)
class NotFoundException(message: String) : ApiException(message)
open class ConflictException(message: String) : ApiException(message)
class TooManyRequestsException(message: String) : ApiException(message)
open class ValidationException(message: String) : ApiException(message)
class StorageCapacityException(val reason: String) : ValidationException(
    if (reason == "quota") "Недостаточно места в пределах квоты видео" else "Сохранён резерв свободного места на диске"
)
class ExternalServiceException(message: String) : ApiException(message)
class UsernameTakenException : ConflictException("Username already exists")
class InvitationInvalidException : ForbiddenException("A valid invitation is required")
class AccountInputException(val reason: String, message: String) : ValidationException(message)
