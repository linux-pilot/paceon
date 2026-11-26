import type { RefreshToken } from '../entities.js';

export const ACCESS_TTL_S = 15 * 60;
export const REFRESH_TTL_MS = 30 * 24 * 3600 * 1000;
export const VERIFY_TTL_MS = 24 * 3600 * 1000;
export const RESET_TTL_MS = 3600 * 1000;

/**
 * A rotated token presented again this soon is a client retrying a refresh whose answer was lost
 * (a dropped mobile connection), not a leak. It must outlast the Android client's 60 s timeout.
 */
export const REUSE_GRACE_MS = 2 * 60 * 1000;

/**
 * What presenting a refresh token means: `rotate` issues a new pair in the same family, `reuse` (a
 * token already rotated away was presented again after the grace period, i.e. it leaked) revokes
 * the whole family.
 */
export function refreshDecision(token: Pick<RefreshToken, 'usedAt' | 'revokedAt' | 'expiresAt'> | null, now: Date): 'rotate' | 'reuse' | 'invalid' {
  if (!token || token.revokedAt || token.expiresAt <= now) return 'invalid';
  return token.usedAt && now.getTime() - token.usedAt.getTime() >= REUSE_GRACE_MS ? 'reuse' : 'rotate';
}
