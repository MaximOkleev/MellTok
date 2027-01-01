export function factorUri(username: string, secret: string): string {
  const account = encodeURIComponent(username)
  return `otpauth://totp/MellTok:${account}?secret=${encodeURIComponent(secret)}&issuer=MellTok&algorithm=SHA1&digits=6&period=30`
}
