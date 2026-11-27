import { createHash, randomBytes } from 'node:crypto';
import { STATUS_CODES } from 'node:http';
import {
  CanActivate,
  createParamDecorator,
  ExecutionContext,
  HttpException,
  HttpStatus,
  Injectable,
  ParseUUIDPipe,
  UnauthorizedException,
} from '@nestjs/common';
import { isUUID } from 'class-validator';
import { JwtService } from '@nestjs/jwt';
import { DataSource, EntityManager } from 'typeorm';

export type ErrorCode =
  | 'USERNAME_TAKEN'
  | 'REGISTRATION_CLOSED'
  | 'INVALID_CREDENTIALS'
  | 'EMAIL_NOT_VERIFIED'
  | 'INVALID_TOKEN'
  | 'VERSION_CONFLICT'
  | 'ACTIVITY_DELETED'
  | 'VALIDATION_FAILED';

/** Nest's error shape plus the machine-readable `code` of docs/API.md. */
export function apiError(status: number, code: ErrorCode, message: string, extra: object = {}): HttpException {
  return new HttpException({ statusCode: status, error: STATUS_CODES[status], message, code, ...extra }, status);
}

export const notFound = () => new HttpException({ statusCode: 404, error: 'Not Found', message: 'Not found' }, 404);

/** Malformed ids answer 404 like missing ones. */
export const UuidParam = new ParseUUIDPipe({ errorHttpStatusCode: HttpStatus.NOT_FOUND });

export const sha256 = (value: string) => createHash('sha256').update(value).digest('hex');
export const randomToken = () => randomBytes(32).toString('base64url');

/**
 * Holds a Postgres advisory lock on `key` until the transaction ends. A user id serializes that user's
 * activity writes (change_seq order = commit order); a refresh-token family id serializes its rotation and revocation.
 */
export async function advisoryLock(m: EntityManager, key: string): Promise<void> {
  await m.query('SELECT pg_advisory_xact_lock(hashtextextended($1, 0))', [key]);
}

/** Postgres unique_violation, optionally on a specific constraint. */
export function isUniqueViolation(e: unknown, constraint?: string): boolean {
  const err = e as { code?: string; constraint?: string; driverError?: { code?: string; constraint?: string } };
  const d = err.driverError ?? err;
  return d.code === '23505' && (!constraint || d.constraint === constraint);
}

export function parseLimit(raw: string | undefined, fallback: number, max: number): number {
  if (raw === undefined || raw === '') return fallback;
  const n = Number(raw);
  if (!Number.isInteger(n) || n < 1 || n > max) throw apiError(400, 'VALIDATION_FAILED', `limit must be an integer between 1 and ${max}`);
  return n;
}

/** A query parameter repeated in the URL arrives as an array; reject it instead of crashing. */
export function singleQuery(raw: unknown, name: string): string | undefined {
  if (raw === undefined || typeof raw === 'string') return raw;
  throw apiError(400, 'VALIDATION_FAILED', `${name} must be a single string`);
}

/** Opaque cursor of lists ordered by (`n`, `id`), e.g. start time or epoch ms of creation. */
export const encodeCursor = (n: number, id: string) => Buffer.from(JSON.stringify([n, id])).toString('base64url');

export function decodeCursor(cursor: string): [number, string] {
  try {
    const [n, id] = JSON.parse(Buffer.from(cursor, 'base64url').toString()) as unknown[];
    if (Number.isSafeInteger(n) && typeof id === 'string' && isUUID(id)) return [n as number, id];
  } catch {
    // fall through
  }
  throw apiError(400, 'VALIDATION_FAILED', 'Invalid cursor');
}

/** The cursor after a page queried with `limit + 1` rows; null on the last page. */
export function nextCursor<R>(rows: R[], limit: number, key: (row: R) => [number, string]): string | null {
  return rows.length > limit ? encodeCursor(...key(rows[limit - 1])) : null;
}

/** Exact epoch microseconds of a timestamptz column, for cursors (ms would tie requests within one millisecond). */
export const epochUsSql = (column: string) => `(extract(epoch FROM ${column}) * 1000000)::bigint`;

/** Epoch ms of an `epochUsSql` value as pg returns it (int8 as string). */
export const usToMs = (us: string) => Math.floor(Number(us) / 1000);

/**
 * `AND (column, id) <op> cursor` for a keyset page, appending its two parameters; '' without a cursor.
 * `column` is a bigint, or with `time` a timestamptz whose cursor value came from `epochUsSql`.
 */
export function keysetSql(cursor: string | undefined, params: unknown[], column: string, id: string, op: '<' | '>', time = true): string {
  if (!cursor) return '';
  params.push(...decodeCursor(cursor));
  const value = time ? `timestamptz 'epoch' + $${params.length - 1}::bigint * interval '1 microsecond'` : `$${params.length - 1}::bigint`;
  return `AND (${column}, ${id}) ${op} (${value}, $${params.length}::uuid)`;
}

/** The user id of a valid `Bearer` access token, else null. Shared by `AuthGuard` and the upload body parser. */
export function bearerSubject(jwt: JwtService, authorization: string | undefined): string | null {
  const [scheme, token] = (authorization ?? '').split(' ');
  if (scheme !== 'Bearer' || !token) return null;
  try {
    return jwt.verify<{ sub: string }>(token).sub ?? null;
  } catch {
    return null;
  }
}

@Injectable()
export class AuthGuard implements CanActivate {
  constructor(
    private readonly jwt: JwtService,
    private readonly ds: DataSource,
  ) {}

  async canActivate(ctx: ExecutionContext): Promise<boolean> {
    const req = ctx.switchToHttp().getRequest<{ headers: Record<string, string | undefined>; userId?: string }>();
    const sub = bearerSubject(this.jwt, req.headers.authorization);
    if (!sub) throw new UnauthorizedException();
    // Access tokens outlive a deleted account by up to 15 min.
    const rows: unknown[] = await this.ds.query('SELECT 1 FROM users WHERE id = $1', [sub]);
    if (!rows.length) throw new UnauthorizedException();
    req.userId = sub;
    return true;
  }
}

/** The authenticated user's id (requires `AuthGuard`). */
export const UserId = createParamDecorator((_: unknown, ctx: ExecutionContext) => ctx.switchToHttp().getRequest<{ userId: string }>().userId);
