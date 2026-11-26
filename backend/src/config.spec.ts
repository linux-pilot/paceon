import { afterEach, describe, expect, it } from '@jest/globals';
import { config } from './config.js';

const saved = { ...process.env };

describe('config', () => {
  afterEach(() => {
    process.env = { ...saved };
  });

  it('refuses short secrets and the .env.example placeholder', () => {
    Object.assign(process.env, { DATABASE_URL: 'postgres://x', PUBLIC_BASE_URL: 'https://example.org/' });
    process.env.JWT_SECRET = 'too-short';
    expect(() => config()).toThrow(/32 characters/);
    process.env.JWT_SECRET = 'change-me-to-a-long-random-secret-of-at-least-32-chars';
    expect(() => config()).toThrow(/placeholder/);
    process.env.JWT_SECRET = 'x'.repeat(48);
    expect(config().publicBaseUrl).toBe('https://example.org');
  });
});
