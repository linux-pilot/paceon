import { Body, Controller, Get, HttpCode, Post, Query, Res, UseGuards } from '@nestjs/common';
import { ApiBody, ApiConsumes, ApiProduces, ApiQuery, ApiTags } from '@nestjs/swagger';
import { SkipThrottle, ThrottlerGuard } from '@nestjs/throttler';
import type { Response } from 'express';
import { apiError, singleQuery } from '../common.js';
import { MAX_EMAIL_LENGTH, PASSWORD_LENGTH } from '../domain.js';
import { EmailRequest, LoginRequest, RefreshRequest, RegisterRequest, TokenPair } from './auth.dto.js';
import { AuthService } from './auth.service.js';
import { page, PAGE_HEADERS, PASSWORD_RULE } from './pages.js';

const EXPIRED = 'This link is invalid or has expired. Request a new one in the Paceon app.';
const NEW_PASSWORD = ['New password', 'Choose a new password for your Paceon account.'] as const;

@ApiTags('auth')
@UseGuards(ThrottlerGuard)
@Controller('auth')
export class AuthController {
  constructor(private readonly auth: AuthService) {}

  @Post('register')
  async register(@Body() body: RegisterRequest): Promise<object> {
    await this.auth.register(body.email, body.username, body.password);
    return {};
  }

  @Get('verify-email')
  @ApiProduces('text/html')
  async verifyEmail(@Query('token') rawToken: string | undefined, @Res() res: Response): Promise<void> {
    const token = singleQuery(rawToken, 'token');
    const ok = !!token && (await this.auth.verifyEmail(token));
    res.status(ok ? 200 : 400).set(PAGE_HEADERS);
    res.send(ok ? page('Email confirmed', 'Your Paceon account is ready. Sign in from the app.') : page('Link expired', EXPIRED));
  }

  @Post('verify-email/resend')
  @HttpCode(202)
  async resend(@Body() body: EmailRequest): Promise<void> {
    await this.auth.resendVerification(body.email);
  }

  @Post('login')
  @HttpCode(200)
  login(@Body() body: LoginRequest): Promise<TokenPair> {
    return this.auth.login(body.email, body.password);
  }

  // Refresh and logout take a 256-bit random token, which no rate limit makes harder to guess. Throttled with login,
  // phones sharing an IP (club Wi-Fi, carrier NAT) would fail to refresh or revoke a session.
  @SkipThrottle()
  @Post('refresh')
  @HttpCode(200)
  refresh(@Body() body: RefreshRequest): Promise<TokenPair> {
    return this.auth.refresh(body.refreshToken);
  }

  @SkipThrottle()
  @Post('logout')
  @HttpCode(204)
  async logout(@Body() body: RefreshRequest): Promise<void> {
    await this.auth.logout(body.refreshToken);
  }

  @Get('password-reset')
  @ApiProduces('text/html')
  async resetForm(@Query('token') rawToken: string | undefined, @Res() res: Response): Promise<void> {
    const token = singleQuery(rawToken, 'token');
    const ok = !!token && (await this.auth.isResetTokenValid(token));
    res.status(ok ? 200 : 400).set(PAGE_HEADERS);
    res.send(ok ? page(...NEW_PASSWORD, {}) : page('Link expired', EXPIRED));
  }

  /** Without `token`: JSON `{email}`, mails a reset link (202). With `token`: the HTML form post. */
  @Post('password-reset')
  @ApiQuery({ name: 'token', required: false })
  @ApiConsumes('application/json', 'application/x-www-form-urlencoded')
  @ApiBody({ schema: { oneOf: [{ $ref: '#/components/schemas/EmailRequest' }, { type: 'object', properties: { password: { type: 'string' } } }] } })
  async passwordReset(@Query('token') rawToken: string | undefined, @Body() body: Record<string, unknown>, @Res() res: Response): Promise<void> {
    const token = singleQuery(rawToken, 'token');
    if (token === undefined) {
      const { email, ...rest } = body ?? {};
      if (typeof email !== 'string' || email.length > MAX_EMAIL_LENGTH || Object.keys(rest).length) throw apiError(400, 'VALIDATION_FAILED', 'Body must be {email}');
      await this.auth.requestPasswordReset(email);
      res.status(202).end();
      return;
    }
    const password = body?.password;
    res.set(PAGE_HEADERS);
    if (typeof password !== 'string' || password.length < PASSWORD_LENGTH.min || password.length > PASSWORD_LENGTH.max) {
      res.status(400).send(page(...NEW_PASSWORD, { error: PASSWORD_RULE }));
      return;
    }
    const ok = await this.auth.resetPassword(token, password);
    res.status(ok ? 200 : 400).send(ok ? page('Password changed', 'Sign in with your new password. All devices were signed out.') : page('Link expired', EXPIRED));
  }
}
