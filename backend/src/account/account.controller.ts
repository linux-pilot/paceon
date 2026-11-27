import { Body, Controller, Delete, Get, Header, HttpCode, Param, Patch, Post, Put, Query, Res, StreamableFile, UseGuards } from '@nestjs/common';
import { ApiBearerAuth, ApiBody, ApiConsumes, ApiProduces, ApiQuery, ApiTags } from '@nestjs/swagger';
import { ThrottlerGuard } from '@nestjs/throttler';
import type { Response } from 'express';
import { AuthGuard, parseLimit, UserId, UuidParam } from '../common.js';
import { FeedPage, MeDto, NewPrivacyZone, PasswordRequest, PrivacyZoneDto, PublicUserDto, UpdateMeRequest } from '../dto.js';
import { FeedService } from '../social/feed.service.js';
import { SocialService } from '../social/social.service.js';
import { AccountService } from './account.service.js';

@ApiTags('account')
@ApiBearerAuth()
@UseGuards(AuthGuard)
@Controller('me')
export class MeController {
  constructor(private readonly account: AccountService) {}

  @Get()
  me(@UserId() userId: string): Promise<MeDto> {
    return this.account.me(userId);
  }

  @Patch()
  update(@UserId() userId: string, @Body() body: UpdateMeRequest): Promise<MeDto> {
    return this.account.update(userId, body);
  }

  @Put('photo')
  @HttpCode(204)
  @ApiConsumes('image/jpeg')
  @ApiBody({ schema: { type: 'string', format: 'binary' } })
  setPhoto(@UserId() userId: string, @Body() body: Buffer): Promise<void> {
    return this.account.setPhoto(userId, body);
  }

  @Delete('photo')
  @HttpCode(204)
  deletePhoto(@UserId() userId: string): Promise<void> {
    return this.account.deletePhoto(userId);
  }

  /** Throttled like /auth/*: it checks a password with argon2. */
  @Delete()
  @UseGuards(ThrottlerGuard)
  @HttpCode(204)
  deleteAccount(@UserId() userId: string, @Body() body: PasswordRequest): Promise<void> {
    return this.account.deleteAccount(userId, body.password);
  }

  @Get('export')
  @ApiProduces('application/zip')
  async export(@UserId() userId: string, @Res() res: Response): Promise<void> {
    res.set({ 'Content-Type': 'application/zip', 'Content-Disposition': 'attachment; filename="paceon-export.zip"', 'Cache-Control': 'no-store' });
    try {
      await this.account.export(userId, res);
    } catch (e) {
      // Part of the zip is already out: Nest would end the response cleanly and the client would keep a truncated
      // zip that looks complete. Break the connection instead so the download fails.
      if (res.headersSent) res.destroy();
      throw e;
    }
  }

  @Get('privacy-zones')
  zones(@UserId() userId: string): Promise<PrivacyZoneDto[]> {
    return this.account.listZones(userId);
  }

  @Post('privacy-zones')
  addZone(@UserId() userId: string, @Body() body: NewPrivacyZone): Promise<PrivacyZoneDto> {
    return this.account.addZone(userId, body);
  }

  @Delete('privacy-zones/:id')
  @HttpCode(204)
  deleteZone(@UserId() userId: string, @Param('id', UuidParam) id: string): Promise<void> {
    return this.account.deleteZone(userId, id);
  }
}

@ApiTags('users')
@ApiBearerAuth()
@UseGuards(AuthGuard)
@Controller('users/:userId')
export class UsersController {
  constructor(
    private readonly account: AccountService,
    private readonly social: SocialService,
    private readonly feed: FeedService,
  ) {}

  @Get()
  user(@UserId() viewerId: string, @Param('userId', UuidParam) userId: string): Promise<PublicUserDto> {
    return this.social.publicUser(viewerId, userId);
  }

  @Get('photo')
  @ApiProduces('image/jpeg')
  @Header('Content-Type', 'image/jpeg')
  @Header('Cache-Control', 'private, no-cache')
  async photo(@UserId() viewerId: string, @Param('userId', UuidParam) userId: string): Promise<StreamableFile> {
    return new StreamableFile(await this.account.photo(viewerId, userId));
  }

  @Get('activities')
  @ApiQuery({ name: 'cursor', required: false })
  @ApiQuery({ name: 'limit', required: false, description: '1–100, default 20' })
  list(
    @UserId() viewerId: string,
    @Param('userId', UuidParam) userId: string,
    @Query('cursor') cursor?: string,
    @Query('limit') limit?: string,
  ): Promise<FeedPage> {
    return this.feed.userActivities(viewerId, userId, cursor, parseLimit(limit, 20, 100));
  }
}
