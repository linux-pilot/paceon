import { createHash, randomBytes } from 'node:crypto';
import { STATUS_CODES } from 'node:http';
import {
  CanActivate,
  createParamDecorator,
  ExecutionContext,
  HttpException,
  Injectable,
  ParseUUIDPipe,
} from '@nestjs/common';
import { isUUID } from 'class-validator';
import { JwtService } from '@nestjs/jwt';
import { ApiQuery } from '@nestjs/swagger';
import { ThrottlerGuard } from '@nestjs/throttler';
import type { Response } from 'express';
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

export const API_PREFIX = 'api/v1';

export const notFound = () => new HttpException({ statusCode: 404, error: 'Not Found', message: 'Not found' }, 404);

export const unauthorized = () => new HttpException({ statusCode: 401, error: 'Unauthorized', message: 'Unauthorized' }, 401);

/** Writes `e` from Express middleware, which runs outside Nest's exception filter. */
export function sendError(res: Response, e: HttpException): void {
  res.status(e.getStatus()).json(e.getResponse());
}

const MARKUP_ESCAPES: Record<string, string> = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };
/** Text for HTML or XML: markup characters escaped, and the control characters XML 1.0 forbids even escaped removed. */
export const escapeMarkup = (s: string) =>
  s.replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F]/g, '').replace(/[&<>"']/g, (c) => MARKUP_ESCAPES[c]);

/** Malformed ids answer exactly like missing ones. */
export const UuidParam = new ParseUUIDPipe({ exceptionFactory: notFound });

export const sha256 = (value: string) => createHash('sha256').update(value).digest('hex');
export const randomToken = () => randomBytes(32).toString('base64url');

/**
 * Holds a Postgres advisory lock on `key` until the transaction ends. A user id serializes that user's
 * activity writes (change_seq order = commit order); a refresh-token family id serializes its rotation and revocation.
 */
export async function advisoryLock(m: EntityManager, key: string): Promise<void> {
  await m.query('SELECT pg_advisory_xact_lock(hashtextextended($1, 0))', [key]);
}

/** Postgres unique_violation on `constraint`. */
export function isUniqueViolation(e: unknown, constraint: string): boolean {
  const err = e as { code?: string; constraint?: string; driverError?: { code?: string; constraint?: string } };
  const d = err.driverError ?? err;
  return d.code === '23505' && d.constraint === constraint;
}

/** Page size of a list endpoint: the default and the largest a client may ask for. */
export interface PageSize {
  fallback: number;
  max: number;
}

/** Documents `limit` with the numbers `parseLimit` enforces. */
export const LimitQuery = (size: PageSize) =>
  ApiQuery({ name: 'limit', required: false, description: `1–${size.max}, default ${size.fallback}` });

export function parseLimit(raw: string | undefined, size: PageSize): number {
  if (raw === undefined || raw === '') return size.fallback;
  const n = Number(raw);
  if (!Number.isInteger(n) || n < 1 || n > size.max) throw apiError(400, 'VALIDATION_FAILED', `limit must be an integer between 1 and ${size.max}`);
  return n;
}

/** A query parameter repeated in the URL arrives as an array; reject it instead of crashing. */
export function singleQuery(raw: unknown, name: string): string | undefined {
  if (raw === undefined || typeof raw === 'string') return raw;
  throw apiError(400, 'VALIDATION_FAILED', `${name} must be a single string`);
}

/** Opaque cursor of lists ordered by (`n`, `id`), e.g. start time or epoch µs of creation. */
const encodeCursor = (n: number, id: string) => Buffer.from(JSON.stringify([n, id])).toString('base64url');

function decodeCursor(cursor: string): [number, string] {
  let parsed: unknown = null;
  try {
    parsed = JSON.parse(Buffer.from(cursor, 'base64url').toString());
  } catch {
    // not JSON: rejected below like any other malformed cursor
  }
  const [n, id] = Array.isArray(parsed) ? parsed : [];
  if (Number.isSafeInteger(n) && typeof id === 'string' && isUUID(id)) return [n as number, id];
  throw apiError(400, 'VALIDATION_FAILED', 'Invalid cursor');
}

/** Exact epoch microseconds of a timestamptz column, for cursors (ms would tie requests within one millisecond). */
export const epochUsSql = (column: string) => `(extract(epoch FROM ${column}) * 1000000)::bigint`;

/** Epoch ms of an `epochUsSql` value as pg returns it (int8 as string). */
export const usToMs = (us: string) => Math.floor(Number(us) / 1000);

/**
 * How a keyset list is ordered: by `column` then `id`, newest first (`desc`) or oldest first. `column` is a
 * timestamptz (cursor values in epoch µs, see `epochUsSql`) or, with `bigint`, a bigint column.
 */
interface KeysetOrder {
  column: string;
  id: string;
  desc: boolean;
  bigint?: boolean;
}

/**
 * One page of a keyset list. `sql` is a SELECT ending in its WHERE conditions, with `params`; the cursor condition,
 * ORDER BY and LIMIT are appended. `key` gives a row's cursor value (as selected) and id.
 */
export async function keysetPage<R>(
  db: DataSource | EntityManager,
  sql: string,
  params: unknown[],
  order: KeysetOrder,
  cursor: string | undefined,
  limit: number,
  key: (row: R) => [number, string],
): Promise<{ rows: R[]; nextCursor: string | null }> {
  const all = [...params];
  let after = '';
  if (cursor) {
    all.push(...decodeCursor(cursor));
    const value = order.bigint ? `$${all.length - 1}::bigint` : `timestamptz 'epoch' + $${all.length - 1}::bigint * interval '1 microsecond'`;
    after = `AND (${order.column}, ${order.id}) ${order.desc ? '<' : '>'} (${value}, $${all.length}::uuid)`;
  }
  all.push(limit + 1);
  const direction = order.desc ? ' DESC' : '';
  const rows: R[] = await db.query(`${sql} ${after} ORDER BY ${order.column}${direction}, ${order.id}${direction} LIMIT $${all.length}`, all);
  return { rows: rows.slice(0, limit), nextCursor: rows.length > limit ? encodeCursor(...key(rows[limit - 1])) : null };
}

/** The user id of a valid `Bearer` access token, else null. */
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
    if (!sub) throw unauthorized();
    // Access tokens outlive a deleted account by up to 15 min.
    const rows: unknown[] = await this.ds.query('SELECT 1 FROM users WHERE id = $1', [sub]);
    if (!rows.length) throw unauthorized();
    req.userId = sub;
    return true;
  }
}

/**
 * Rate limit per signed-in user, not per IP: phones sharing an address (club Wi-Fi, carrier NAT) keep separate
 * counters. Use it on a method of an `AuthGuard` controller, whose guard runs first and sets `userId`.
 */
@Injectable()
export class UserThrottlerGuard extends ThrottlerGuard {
  protected override async getTracker(req: Record<string, unknown>): Promise<string> {
    return req.userId as string;
  }
}

/** The authenticated user's id (requires `AuthGuard`). */
export const UserId = createParamDecorator((_: unknown, ctx: ExecutionContext) => ctx.switchToHttp().getRequest<{ userId: string }>().userId);
