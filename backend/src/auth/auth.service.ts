import { randomUUID } from 'node:crypto';
import { Injectable } from '@nestjs/common';
import { JwtService } from '@nestjs/jwt';
import argon2 from 'argon2';
import { DataSource, IsNull, MoreThan } from 'typeorm';
import { advisoryLock, apiError, isUniqueViolation, randomToken, sha256 } from '../common.js';
import { config } from '../config.js';
import { TokenPair } from '../dto.js';
import { EmailToken, EmailTokenPurpose, RefreshToken, User } from '../entities.js';
import { MailService } from '../mail.service.js';
import { ACCESS_TTL_S, MailLimiter, REFRESH_TTL_MS, refreshDecision, RESET_TTL_MS, VERIFY_TTL_MS } from './tokens.js';

export const hashPassword = (password: string) => argon2.hash(password, { type: argon2.argon2id });

@Injectable()
export class AuthService {
  // Verified against when the email is unknown so both paths cost the same.
  private readonly dummyHash = hashPassword(randomToken());
  // Checked before a new token replaces the old one, so a suppressed mail leaves the previous link working.
  private readonly mailLimiter = new MailLimiter();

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

  /** A taken email answers like a new sign-up (no account enumeration); its owner gets a notice instead. */
  async register(email: string, username: string, password: string): Promise<void> {
    if (!config().registrationOpen) throw apiError(403, 'REGISTRATION_CLOSED', 'This server does not accept new accounts');
    email = normalizeEmail(email);
    // Hashed before any check, so a taken email costs about as long as a new one.
    const passwordHash = await hashPassword(password);
    // An unconfirmed sign-up whose link expired must not hold the email or username forever; FKs cascade.
    await this.ds.query(
      `DELETE FROM users WHERE email_verified_at IS NULL AND (email = $1 OR username = $2) AND created_at < now() - $3 * interval '1 millisecond'`,
      [email, username, VERIFY_TTL_MS],
    );
    const existing = await this.users.findOneBy({ email });
    if (existing) return this.sendAccountExists(existing);
    if (await this.users.existsBy({ username })) throw apiError(409, 'USERNAME_TAKEN', 'Username already taken');
    let user: User;
    try {
      user = await this.users.save(this.users.create({ email, username, passwordHash }));
    } catch (e) {
      if (isUniqueViolation(e, 'users_email_key')) return; // a concurrent sign-up took the email meanwhile
      if (isUniqueViolation(e, 'users_username_key')) throw apiError(409, 'USERNAME_TAKEN', 'Username already taken');
      throw e;
    }
    await this.sendVerification(user);
  }

  /** A password reset also verifies the email, so it recovers verified and unverified accounts alike. */
  private sendAccountExists(user: User): void {
    if (!this.mailLimiter.allow(`EXISTS:${user.id}`)) return;
    void this.mail.send({
      to: user.email,
      subject: 'Your Paceon account',
      text: `Hello ${user.username},\n\nsomeone tried to create a Paceon account with this email address, which already has one. If it was you, sign in, or choose a new password with "Forgot password?" in the Paceon app.\n\nIf it was not you, ignore this mail; nothing changed.`,
    });
  }

  async resendVerification(email: string): Promise<void> {
    const user = await this.users.findOneBy({ email: normalizeEmail(email) });
    if (user && !user.emailVerifiedAt) await this.sendVerification(user);
  }

  private async sendVerification(user: User): Promise<void> {
    if (!this.mailLimiter.allow(`VERIFY:${user.id}`)) return;
    const token = await this.createEmailToken(user.id, 'VERIFY', VERIFY_TTL_MS);
    const link = `${config().publicBaseUrl}/api/v1/auth/verify-email?token=${token}`;
    void this.mail.send({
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
    const found = await this.refreshTokens.findOneBy({ tokenHash: sha256(refreshToken) });
    const pair =
      found &&
      (await this.ds.transaction(async (m) => {
        // Claim and successor insert under the family lock: a concurrent revocation sees both or neither.
        await advisoryLock(m, found.familyId);
        const token = await m.findOneBy(RefreshToken, { id: found.id });
        // Tokens of the family issued after this one (its successors, and siblings from retries).
        const later = `family_id = $1 AND created_at > (SELECT created_at FROM refresh_tokens WHERE id = $2)`;
        const laterTokenUsed =
          !!token?.usedAt && (await m.query(`SELECT 1 FROM refresh_tokens WHERE ${later} AND used_at IS NOT NULL LIMIT 1`, [found.familyId, found.id])).length > 0;
        const decision = refreshDecision(token, new Date(), laterTokenUsed);
        if (decision === 'retry') await m.query(`UPDATE refresh_tokens SET revoked_at = now() WHERE ${later} AND revoked_at IS NULL`, [found.familyId, found.id]);
        if (decision === 'rotate' || decision === 'retry') {
          // Keeps the first use, so retries cannot stretch the grace period.
          await m.update(RefreshToken, { id: found.id, usedAt: IsNull() }, { usedAt: new Date() });
          return this.issue(found.userId, found.familyId, m);
        }
        // A rotated token presented again leaked (or a successor a retry revoked showed up): revoke the whole family.
        if (decision === 'reuse') await m.update(RefreshToken, { familyId: found.familyId, revokedAt: IsNull() }, { revokedAt: new Date() });
        return null;
      }));
    if (!pair) throw apiError(401, 'INVALID_TOKEN', 'Invalid or expired refresh token');
    return pair;
  }

  async logout(refreshToken: string): Promise<void> {
    const token = await this.refreshTokens.findOneBy({ tokenHash: sha256(refreshToken) });
    if (!token) return;
    await this.ds.transaction(async (m) => {
      await advisoryLock(m, token.familyId);
      await m.update(RefreshToken, { familyId: token.familyId, revokedAt: IsNull() }, { revokedAt: new Date() });
    });
  }

  async requestPasswordReset(email: string): Promise<void> {
    const user = await this.users.findOneBy({ email: normalizeEmail(email) });
    if (!user) return;
    if (!this.mailLimiter.allow(`RESET:${user.id}`)) return;
    const token = await this.createEmailToken(user.id, 'RESET', RESET_TTL_MS);
    const link = `${config().publicBaseUrl}/api/v1/auth/password-reset?token=${token}`;
    void this.mail.send({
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
      // Wait for refreshes in flight so their successor tokens are revoked too; sorted to avoid deadlocks.
      const families: { family_id: string }[] = await m.query(
        'SELECT DISTINCT family_id FROM refresh_tokens WHERE user_id = $1 AND revoked_at IS NULL ORDER BY family_id',
        [userId],
      );
      for (const { family_id } of families) await advisoryLock(m, family_id);
      await m.update(User, userId, { passwordHash });
      // The reset link proves ownership of the email.
      await m.update(User, { id: userId, emailVerifiedAt: IsNull() }, { emailVerifiedAt: new Date() });
      await m.update(RefreshToken, { userId, revokedAt: IsNull() }, { revokedAt: new Date() });
      return true;
    });
  }

  private async issue(userId: string, familyId: string, m = this.ds.manager): Promise<TokenPair> {
    const exp = Math.floor(Date.now() / 1000) + ACCESS_TTL_S;
    const accessToken = await this.jwt.signAsync({ sub: userId, exp });
    const refreshToken = randomToken();
    await m.insert(RefreshToken, { userId, familyId, tokenHash: sha256(refreshToken), expiresAt: new Date(Date.now() + REFRESH_TTL_MS) });
    await m.query('DELETE FROM refresh_tokens WHERE user_id = $1 AND expires_at < now()', [userId]);
    return { accessToken, refreshToken, accessExpiresAt: exp * 1000 };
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
