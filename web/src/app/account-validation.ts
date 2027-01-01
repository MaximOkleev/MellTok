import { getUserErrorMessage, isApiError } from '../api/errors'

export type Field = 'username' | 'password' | 'confirmation' | 'invitation' | 'oldPassword' | 'newPassword'
export type FieldErrors = Partial<Record<Field, string>>

export const usernameHint = 'От 3 до 50 символов: буквы, цифры, точка, дефис или подчёркивание.'
export const passwordHint = 'Минимум 8 символов, не более 72 байт UTF-8. Лучше 12–16 и больше: уникальный пароль или парольная фраза.'

export function validateUsername(value: string): string | undefined {
  if (!value) return 'Введите логин.'
  if (value.length < 3 || value.length > 50 || !/^[\p{L}\p{N}_.-]+$/u.test(value)) return usernameHint
}

export function validatePassword(value: string): string | undefined {
  if (!value.trim() || value.length < 8) return 'Пароль должен содержать минимум 8 символов.'
  if (new TextEncoder().encode(value).length > 72) return 'Пароль слишком длинный: максимум 72 байта UTF-8 (кириллица и эмодзи занимают больше одного байта).'
}

export function passwordRecommendation(value: string): string {
  if (!value) return passwordHint
  if (validatePassword(value)) return validatePassword(value)!
  if (value.length < 12) return 'Допустимый пароль. Рекомендуем увеличить длину до 12–16 символов.'
  return 'Длина хорошая. Используйте уникальный пароль и не включайте личные данные.'
}

export function validateRegistration(username: string, password: string, confirmation: string, invitation: string, closed: boolean): FieldErrors {
  const errors: FieldErrors = {}
  const nameError = validateUsername(username)
  const passwordError = validatePassword(password)
  if (nameError) errors.username = nameError
  if (passwordError) errors.password = passwordError
  if (!confirmation || confirmation !== password) errors.confirmation = 'Пароли не совпадают.'
  if (closed && !/^[A-Za-z0-9_-]{43}$/.test(invitation)) errors.invitation = 'Введите действующий код приглашения от администратора.'
  return errors
}

export function validatePasswordChange(oldPassword: string, newPassword: string, confirmation: string): FieldErrors {
  const errors: FieldErrors = {}
  if (!oldPassword) errors.oldPassword = 'Введите текущий пароль.'
  const error = validatePassword(newPassword)
  if (error) errors.newPassword = error
  else if (oldPassword === newPassword) errors.newPassword = 'Новый пароль должен отличаться от текущего.'
  if (!confirmation || confirmation !== newPassword) errors.confirmation = 'Пароли не совпадают.'
  return errors
}

export function accountError(error: unknown, flow: 'register' | 'login' | 'password'): { fields: FieldErrors; message: string } {
  if (!isApiError(error)) return {fields: {}, message: getUserErrorMessage(error, 'Не удалось выполнить действие.')}
  const fields: FieldErrors = {}
  if (flow === 'login' && error.status === 401)
    return { fields, message: 'Проверьте логин, пароль и код второго фактора, если он подключён.' }
  if (flow === 'register') {
    // Older servers return generic CONFLICT/FORBIDDEN for these registration failures.
    if (error.code === 'USERNAME_TAKEN' || error.status === 409) fields.username = 'Этот логин уже занят. Выберите другой.'
    if (error.code === 'INVITATION_INVALID' || error.status === 403 && error.message === 'A valid invitation is required')
      fields.invitation = 'Код приглашения недействителен, просрочен или уже использован.'
    if (error.code === 'PASSWORD_TOO_LONG' || error.message === 'Password must not exceed 72 UTF-8 bytes')
      fields.password = 'Пароль не должен превышать 72 байта UTF-8.'
    if (error.details?.username) fields.username = usernameHint
    if (error.details?.password) fields.password = passwordHint
    if (error.details?.invitation) fields.invitation = 'Проверьте код приглашения.'
  }
  if (flow === 'password') {
    if (error.code === 'OLD_PASSWORD_INVALID' || error.message === 'Old password is incorrect') fields.oldPassword = 'Текущий пароль неверен.'
    if (error.code === 'PASSWORD_UNCHANGED' || error.message === 'New password must differ from the old password')
      fields.newPassword = 'Новый пароль должен отличаться от текущего.'
    if (error.code === 'PASSWORD_TOO_LONG' || error.message === 'Password must not exceed 72 UTF-8 bytes')
      fields.newPassword = 'Пароль не должен превышать 72 байта UTF-8.'
    if (error.details?.oldPassword) fields.oldPassword = 'Проверьте текущий пароль.'
    if (error.details?.newPassword) fields.newPassword = passwordHint
  }
  return {fields, message: Object.keys(fields).length ? 'Проверьте отмеченные поля.' : getUserErrorMessage(error, 'Не удалось выполнить действие.')}
}
