import { describe, expect, it } from '@jest/globals';
import { MAIL_INTERVAL_MS, MailLimiter, refreshDecision, REUSE_GRACE_MS } from './tokens.js';

const now = new Date('2026-01-01T00:00:00Z');
const later = new Date('2026-01-02T00:00:00Z');
const earlier = new Date('2025-12-31T00:00:00Z');

describe('refresh token rotation', () => {
  it('rotates a fresh token', () => {
    expect(refreshDecision({ usedAt: null, revokedAt: null, expiresAt: later }, now, false)).toBe('rotate');
  });

  it('treats a rotated token presented again after the grace period as reuse once a later token was used', () => {
    expect(refreshDecision({ usedAt: earlier, revokedAt: null, expiresAt: later }, now, true)).toBe('reuse');
    expect(refreshDecision({ usedAt: new Date(now.getTime() - REUSE_GRACE_MS), revokedAt: null, expiresAt: later }, now, true)).toBe('reuse');
  });

  it('treats it as a retry whose answer was lost while no later token was used', () => {
    expect(refreshDecision({ usedAt: earlier, revokedAt: null, expiresAt: later }, now, false)).toBe('retry');
  });

  it('rotates again within the grace period (a retry whose answer was lost)', () => {
    expect(refreshDecision({ usedAt: new Date(now.getTime() - REUSE_GRACE_MS + 1), revokedAt: null, expiresAt: later }, now, true)).toBe('rotate');
  });

  it('treats a revoked token that was never used as reuse (a successor a retry revoked: the retry was a thief)', () => {
    expect(refreshDecision({ usedAt: null, revokedAt: earlier, expiresAt: later }, now, false)).toBe('reuse');
    expect(refreshDecision({ usedAt: null, revokedAt: earlier, expiresAt: earlier }, now, false)).toBe('reuse');
  });

  it('rejects unknown, used revoked and expired tokens', () => {
    expect(refreshDecision(null, now, false)).toBe('invalid');
    expect(refreshDecision({ usedAt: earlier, revokedAt: earlier, expiresAt: later }, now, false)).toBe('invalid');
    expect(refreshDecision({ usedAt: null, revokedAt: null, expiresAt: now }, now, false)).toBe('invalid');
  });
});

describe('mail limiter', () => {
  it('allows one mail per key per interval, independently per key', () => {
    const limiter = new MailLimiter();
    expect(limiter.allow('RESET:a', 0)).toBe(true);
    expect(limiter.allow('RESET:a', MAIL_INTERVAL_MS - 1)).toBe(false);
    expect(limiter.allow('VERIFY:a', MAIL_INTERVAL_MS - 1)).toBe(true);
    expect(limiter.allow('RESET:a', MAIL_INTERVAL_MS)).toBe(true);
    expect(limiter.allow('VERIFY:a', MAIL_INTERVAL_MS)).toBe(false);
  });
});
