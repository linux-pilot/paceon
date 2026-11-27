import { Body, Controller, Get, HttpCode, Post, Query, Res, UseGuards } from '@nestjs/common';
import { ApiBody, ApiConsumes, ApiProduces, ApiQuery, ApiTags } from '@nestjs/swagger';
import { ThrottlerGuard } from '@nestjs/throttler';
import type { Response } from 'express';
import { apiError, singleQuery } from '../common.js';
import { EmailRequest, LoginRequest, RefreshRequest, RegisterRequest, TokenPair } from '../dto.js';
import { AuthService } from './auth.service.js';
import { page, PAGE_HEADERS } from './pages.js';

const EXPIRED = 'This link is invalid or has expired. Request a new one in the Paceon app.';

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

  @Post('refresh')
  @HttpCode(200)
  refresh(@Body() body: RefreshRequest): Promise<TokenPair> {
    return this.auth.refresh(body.refreshToken);
  }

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
    res.send(ok ? page('New password', 'Choose a new password for your Paceon account.', {}) : page('Link expired', EXPIRED));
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
      if (typeof email !== 'string' || email.length > 254 || Object.keys(rest).length) throw apiError(400, 'VALIDATION_FAILED', 'Body must be {email}');
      await this.auth.requestPasswordReset(email);
      res.status(202).end();
      return;
    }
    const password = body?.password;
    res.set(PAGE_HEADERS);
    if (typeof password !== 'string' || password.length < 10 || password.length > 128) {
      res.status(400).send(page('New password', 'Choose a new password for your Paceon account.', { error: 'The password must have 10 to 128 characters.' }));
      return;
    }
    const ok = await this.auth.resetPassword(token, password);
    res.status(ok ? 200 : 400).send(ok ? page('Password changed', 'Sign in with your new password. All devices were signed out.') : page('Link expired', EXPIRED));
  }
}
