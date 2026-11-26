import { randomUUID } from 'node:crypto';
import { Injectable } from '@nestjs/common';
import { JwtService } from '@nestjs/jwt';
import argon2 from 'argon2';
import { DataSource, IsNull, MoreThan } from 'typeorm';
import { apiError, isUniqueViolation, randomToken, sha256 } from '../common.js';
import { config } from '../config.js';
import { TokenPair } from '../dto.js';
import { EmailToken, EmailTokenPurpose, RefreshToken, User } from '../entities.js';
import { MailService } from '../mail.service.js';
import { ACCESS_TTL_S, REFRESH_TTL_MS, refreshDecision, RESET_TTL_MS, VERIFY_TTL_MS } from './tokens.js';

export const hashPassword = (password: string) => argon2.hash(password, { type: argon2.argon2id });

@Injectable()
export class AuthService {
  // Verified against when the email is unknown so both paths cost the same.
  private readonly dummyHash = hashPassword(randomToken());

  constructor(
    private readonly ds: DataSource,
    private readonly jwt: JwtService,
    private readonly mail: MailService,
  ) {}

  private get users() {
    return this.ds.getRepository(User);
  }

  private get refreshTokens() {
    return this.ds.getRepository(RefreshToken);
  }

  async register(email: string, username: string, password: string): Promise<void> {
    email = normalizeEmail(email);
    if (await this.users.existsBy({ email })) throw apiError(409, 'EMAIL_TAKEN', 'Email already registered');
    if (await this.users.existsBy({ username })) throw apiError(409, 'USERNAME_TAKEN', 'Username already taken');
    let user: User;
    try {
      user = await this.users.save(this.users.create({ email, username, passwordHash: await hashPassword(password) }));
    } catch (e) {
      if (isUniqueViolation(e, 'users_email_key')) throw apiError(409, 'EMAIL_TAKEN', 'Email already registered');
      if (isUniqueViolation(e, 'users_username_key')) throw apiError(409, 'USERNAME_TAKEN', 'Username already taken');
      throw e;
    }
    await this.sendVerification(user);
  }

  async resendVerification(email: string): Promise<void> {
    const user = await this.users.findOneBy({ email: normalizeEmail(email) });
    if (user && !user.emailVerifiedAt) await this.sendVerification(user);
  }

  private async sendVerification(user: User): Promise<void> {
    const token = await this.createEmailToken(user.id, 'VERIFY', VERIFY_TTL_MS);
    const link = `${config().publicBaseUrl}/api/v1/auth/verify-email?token=${token}`;
    await this.mail.send({
      to: user.email,
      subject: 'Confirm your Paceon account',
      text: `Hello ${user.username},\n\nconfirm your email address by opening this link (valid for 24 hours):\n${link}\n\nIf you did not sign up for Paceon, ignore this mail.`,
    });
  }

  /** True when the token was valid; the account is then verified. */
  async verifyEmail(token: string): Promise<boolean> {
    const userId = await this.consumeEmailToken(token, 'VERIFY');
    if (!userId) return false;
    await this.users.update({ id: userId, emailVerifiedAt: IsNull() }, { emailVerifiedAt: new Date() });
    return true;
  }

  async login(email: string, password: string): Promise<TokenPair> {
    const user = await this.users.findOneBy({ email: normalizeEmail(email) });
    const ok = await argon2.verify(user?.passwordHash ?? (await this.dummyHash), password);
    if (!user || !ok) throw apiError(401, 'INVALID_CREDENTIALS', 'Wrong email or password');
    if (!user.emailVerifiedAt) throw apiError(403, 'EMAIL_NOT_VERIFIED', 'Confirm your email address first');
    return this.issue(user.id, randomUUID());
  }

  async refresh(refreshToken: string): Promise<TokenPair> {
    const token = await this.refreshTokens.findOneBy({ tokenHash: sha256(refreshToken) });
    const decision = refreshDecision(token, new Date());
    if (decision === 'rotate') {
      // Claim atomically: of two concurrent uses only one rotates, the other counts as reuse.
      const claimed = await this.refreshTokens.update({ id: token!.id, usedAt: IsNull() }, { usedAt: new Date() });
      if (claimed.affected) return this.issue(token!.userId, token!.familyId);
    }
    if (decision !== 'invalid') await this.revokeFamily(token!.familyId);
    throw apiError(401, 'INVALID_TOKEN', 'Invalid or expired refresh token');
  }

  async logout(refreshToken: string): Promise<void> {
    const token = await this.refreshTokens.findOneBy({ tokenHash: sha256(refreshToken) });
    if (token) await this.revokeFamily(token.familyId);
  }

  async requestPasswordReset(email: string): Promise<void> {
    const user = await this.users.findOneBy({ email: normalizeEmail(email) });
    if (!user) return;
    const token = await this.createEmailToken(user.id, 'RESET', RESET_TTL_MS);
    const link = `${config().publicBaseUrl}/api/v1/auth/password-reset?token=${token}`;
    await this.mail.send({
      to: user.email,
      subject: 'Reset your Paceon password',
      text: `Hello ${user.username},\n\nset a new password by opening this link (valid for 1 hour):\n${link}\n\nIf you did not ask for this, ignore this mail; your password stays unchanged.`,
    });
  }

  async isResetTokenValid(token: string): Promise<boolean> {
    return this.ds.getRepository(EmailToken).existsBy({ tokenHash: sha256(token), purpose: 'RESET', usedAt: IsNull(), expiresAt: MoreThan(new Date()) });
  }

  /** False when the token is invalid. A reset signs out every session. */
  async resetPassword(token: string, password: string): Promise<boolean> {
    const passwordHash = await hashPassword(password);
    return this.ds.transaction(async (m) => {
      const userId = await this.consumeEmailToken(token, 'RESET', m);
      if (!userId) return false;
      await m.update(User, userId, { passwordHash });
      await m.update(RefreshToken, { userId, revokedAt: IsNull() }, { revokedAt: new Date() });
      return true;
    });
  }

  private async issue(userId: string, familyId: string): Promise<TokenPair> {
    const exp = Math.floor(Date.now() / 1000) + ACCESS_TTL_S;
    const accessToken = await this.jwt.signAsync({ sub: userId, exp });
    const refreshToken = randomToken();
    await this.refreshTokens.insert({ userId, familyId, tokenHash: sha256(refreshToken), expiresAt: new Date(Date.now() + REFRESH_TTL_MS) });
    return { accessToken, refreshToken, accessExpiresAt: exp * 1000 };
  }

  private async revokeFamily(familyId: string): Promise<void> {
    await this.refreshTokens.update({ familyId, revokedAt: IsNull() }, { revokedAt: new Date() });
  }

  /** A new link replaces older unused ones of the same purpose. */
  private async createEmailToken(userId: string, purpose: EmailTokenPurpose, ttlMs: number): Promise<string> {
    const repo = this.ds.getRepository(EmailToken);
    const token = randomToken();
    await repo.delete({ userId, purpose });
    await repo.insert({ userId, purpose, tokenHash: sha256(token), expiresAt: new Date(Date.now() + ttlMs) });
    return token;
  }

  private async consumeEmailToken(token: string, purpose: EmailTokenPurpose, m = this.ds.manager): Promise<string | null> {
    // TypeORM answers UPDATE … RETURNING with [rows, rowCount].
    const [rows]: [{ user_id: string }[], number] = await m.query(
      `UPDATE email_tokens SET used_at = now()
       WHERE token_hash = $1 AND purpose = $2 AND used_at IS NULL AND expires_at > now()
       RETURNING user_id`,
      [sha256(token), purpose],
    );
    return rows[0]?.user_id ?? null;
  }
}

export const normalizeEmail = (email: string) => email.trim().toLowerCase();
