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

/** At most one mail per account and purpose this often, so register/resend/reset cannot mail-bomb an address. */
export const MAIL_INTERVAL_MS = 5 * 60 * 1000;

/**
 * Remembers which keys got a mail within the last MAIL_INTERVAL_MS.
 * shortcut: in memory, so per API process and forgotten on restart; move to a table if the API ever runs as several processes.
 */
export class MailLimiter {
  private readonly sentAt = new Map<string, number>(); // insertion order = time order

  /** True (and remembered) when `key` may get a mail now. */
  allow(key: string, now = Date.now()): boolean {
    for (const [k, t] of this.sentAt) {
      if (now - t < MAIL_INTERVAL_MS) break;
      this.sentAt.delete(k);
    }
    if (this.sentAt.has(key)) return false;
    this.sentAt.set(key, now);
    return true;
  }
}

/**
 * What presenting a refresh token means: `rotate` issues a new pair in the same family. A token already
 * rotated away and presented again after the grace period is either:
 * - `retry`: no token issued after it was ever used, so its answer never arrived (the phone lost signal
 *   mid-refresh and stayed offline). The unused later tokens are revoked and a new pair is issued.
 * - `reuse`: a later token was used, so the client moved on and this one leaked: the whole family is revoked.
 * A revoked token that was never used is `reuse` too. Only `retry` leaves such a token with live siblings, and the
 * client whose answer was lost never had it: if it shows up, the "retry" was a thief with an old token, and the real
 * client presenting its successor ends that session. Revoking an already revoked family (logout, reset) changes nothing.
 */
export function refreshDecision(
  token: Pick<RefreshToken, 'usedAt' | 'revokedAt' | 'expiresAt'> | null,
  now: Date,
  laterTokenUsed: boolean,
): 'rotate' | 'retry' | 'reuse' | 'invalid' {
  if (!token) return 'invalid';
  if (token.revokedAt) return token.usedAt ? 'invalid' : 'reuse';
  if (token.expiresAt <= now) return 'invalid';
  if (!token.usedAt || now.getTime() - token.usedAt.getTime() < REUSE_GRACE_MS) return 'rotate';
  return laterTokenUsed ? 'reuse' : 'retry';
}
