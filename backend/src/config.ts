// Read on demand (not at import time) so tests and the OpenAPI script can set or skip the environment.
export function config() {
  const env = process.env;
  const jwtSecret = required('JWT_SECRET');
  if (jwtSecret.length < 32) throw new Error('JWT_SECRET must be at least 32 characters');
  if (jwtSecret.includes('change-me')) throw new Error('JWT_SECRET still holds the .env.example placeholder; generate one with `openssl rand -base64 48`');
  return {
    port: Number(env.PORT ?? 3000),
    databaseUrl: required('DATABASE_URL'),
    jwtSecret,
    publicBaseUrl: required('PUBLIC_BASE_URL').replace(/\/+$/, ''),
    trustProxy: parseTrustProxy(env.TRUST_PROXY),
    /** REGISTRATION_OPEN=false closes sign-ups, e.g. once everyone on a private instance has an account. */
    registrationOpen: env.REGISTRATION_OPEN !== 'false',
    smtp: {
      host: env.SMTP_HOST ?? '',
      port: Number(env.SMTP_PORT || 587),
      secure: env.SMTP_SECURE === 'true',
      user: env.SMTP_USER ?? '',
      password: env.SMTP_PASSWORD ?? '',
    },
    mailFrom: env.MAIL_FROM || 'Paceon <no-reply@localhost>',
  };
}

function required(name: string): string {
  const value = process.env[name];
  if (!value) throw new Error(`Environment variable ${name} is required`);
  return value;
}

/** Express `trust proxy`: a hop count, true/false, or a list of addresses/subnets. */
function parseTrustProxy(value: string | undefined): boolean | number | string {
  if (!value || value === 'false') return false;
  if (value === 'true') return true;
  return /^\d+$/.test(value) ? Number(value) : value;
}
