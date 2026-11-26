import { describe, expect, it } from '@jest/globals';
import { refreshDecision } from './tokens.js';

const now = new Date('2026-01-01T00:00:00Z');
const later = new Date('2026-01-02T00:00:00Z');
const earlier = new Date('2025-12-31T00:00:00Z');

describe('refresh token rotation', () => {
  it('rotates a fresh token', () => {
    expect(refreshDecision({ usedAt: null, revokedAt: null, expiresAt: later }, now)).toBe('rotate');
  });

  it('treats a rotated token presented again as reuse', () => {
    expect(refreshDecision({ usedAt: earlier, revokedAt: null, expiresAt: later }, now)).toBe('reuse');
  });

  it('rejects unknown, revoked and expired tokens', () => {
    expect(refreshDecision(null, now)).toBe('invalid');
    expect(refreshDecision({ usedAt: null, revokedAt: earlier, expiresAt: later }, now)).toBe('invalid');
    expect(refreshDecision({ usedAt: earlier, revokedAt: earlier, expiresAt: later }, now)).toBe('invalid');
    expect(refreshDecision({ usedAt: null, revokedAt: null, expiresAt: now }, now)).toBe('invalid');
  });
});
