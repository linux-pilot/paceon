import { applyDecorators, Body, Controller, Delete, Get, HttpCode, Injectable, Param, Post, Put, Query, UseGuards } from '@nestjs/common';
import { ApiBearerAuth, ApiQuery, ApiTags, ApiTooManyRequestsResponse } from '@nestjs/swagger';
import { Throttle, ThrottlerGuard } from '@nestjs/throttler';
import { AuthGuard, LimitQuery, PageSize, parseLimit, UserId, UuidParam } from '../common.js';
import {
  CommentDto,
  CommentPage,
  FeedItem,
  FeedPage,
  FollowResult,
  NewComment,
  NotificationPage,
  PublicUserDto,
  SEARCH_QUERY_LENGTH,
  UnreadCount,
  UserSummaryList,
  UserSummaryPage,
} from './social.dto.js';
import { FeedService } from './feed.service.js';
import { SocialService } from './social.service.js';

const cursorQuery = ApiQuery({ name: 'cursor', required: false });
const USERS_PAGE: PageSize = { fallback: 20, max: 50 };
const LONG_PAGE: PageSize = { fallback: 50, max: 100 };
const USER_ACTIVITIES_PAGE: PageSize = { fallback: 20, max: 100 };
const userLimit = LimitQuery(USERS_PAGE);
const longLimit = LimitQuery(LONG_PAGE);

/**
 * Rate limit per signed-in user, not per IP: phones sharing an address (club Wi-Fi, carrier NAT) keep separate
 * counters. Use it on a method of an `AuthGuard` controller, whose guard runs first and sets `userId`.
 * Kept out of common.ts, which nearly every file imports: @nestjs/throttler cannot load in the plain unit tests.
 */
@Injectable()
class UserThrottlerGuard extends ThrottlerGuard {
  protected override async getTracker(req: Record<string, unknown>): Promise<string> {
    return req.userId as string;
  }
}

/** Writes that notify someone else: one account must not flood another's notifications. Per user, 30 a minute. */
const NotifyingWrite = () =>
  applyDecorators(
    Throttle({ default: { limit: 30, ttl: 60_000 } }),
    UseGuards(UserThrottlerGuard),
    ApiTooManyRequestsResponse({ description: 'More than 30 of these requests in a minute' }),
  );

@ApiTags('social')
@ApiBearerAuth()
@UseGuards(AuthGuard)
@Controller()
export class SocialController {
  constructor(
    private readonly social: SocialService,
    private readonly feed: FeedService,
  ) {}

  @Get('users')
  @ApiQuery({ name: 'query', description: `${SEARCH_QUERY_LENGTH.min}–${SEARCH_QUERY_LENGTH.max} characters after trimming` })
  @userLimit
  search(@UserId() viewerId: string, @Query('query') query?: string, @Query('limit') limit?: string): Promise<UserSummaryList> {
    return this.social.search(viewerId, query, parseLimit(limit, USERS_PAGE));
  }

  @Get('users/:userId')
  user(@UserId() viewerId: string, @Param('userId', UuidParam) userId: string): Promise<PublicUserDto> {
    return this.social.publicUser(viewerId, userId);
  }

  @Get('users/:userId/activities')
  @cursorQuery
  @LimitQuery(USER_ACTIVITIES_PAGE)
  userActivities(
    @UserId() viewerId: string,
    @Param('userId', UuidParam) userId: string,
    @Query('cursor') cursor?: string,
    @Query('limit') limit?: string,
  ): Promise<FeedPage> {
    return this.feed.userActivities(viewerId, userId, cursor, parseLimit(limit, USER_ACTIVITIES_PAGE));
  }

  @Put('users/:userId/follow')
  @NotifyingWrite()
  follow(@UserId() viewerId: string, @Param('userId', UuidParam) userId: string): Promise<FollowResult> {
    return this.social.follow(viewerId, userId);
  }

  @Delete('users/:userId/follow')
  @HttpCode(204)
  unfollow(@UserId() viewerId: string, @Param('userId', UuidParam) userId: string): Promise<void> {
    return this.social.unfollow(viewerId, userId);
  }

  @Get('users/:userId/followers')
  @cursorQuery
  @userLimit
  followers(@UserId() viewerId: string, @Param('userId', UuidParam) userId: string, @Query('cursor') cursor?: string, @Query('limit') limit?: string): Promise<UserSummaryPage> {
    return this.social.followers(viewerId, userId, cursor, parseLimit(limit, USERS_PAGE));
  }

  @Get('users/:userId/following')
  @cursorQuery
  @userLimit
  following(@UserId() viewerId: string, @Param('userId', UuidParam) userId: string, @Query('cursor') cursor?: string, @Query('limit') limit?: string): Promise<UserSummaryPage> {
    return this.social.following(viewerId, userId, cursor, parseLimit(limit, USERS_PAGE));
  }

  @Get('me/follow-requests')
  @cursorQuery
  @userLimit
  requests(@UserId() viewerId: string, @Query('cursor') cursor?: string, @Query('limit') limit?: string): Promise<UserSummaryPage> {
    return this.social.requests(viewerId, cursor, parseLimit(limit, USERS_PAGE));
  }

  @Post('me/follow-requests/:userId/accept')
  @HttpCode(204)
  accept(@UserId() viewerId: string, @Param('userId', UuidParam) userId: string): Promise<void> {
    return this.social.accept(viewerId, userId);
  }

  @Delete('me/follow-requests/:userId')
  @HttpCode(204)
  decline(@UserId() viewerId: string, @Param('userId', UuidParam) userId: string): Promise<void> {
    return this.social.decline(viewerId, userId);
  }

  @Delete('me/followers/:userId')
  @HttpCode(204)
  removeFollower(@UserId() viewerId: string, @Param('userId', UuidParam) userId: string): Promise<void> {
    return this.social.removeFollower(viewerId, userId);
  }

  @Get('notifications')
  @cursorQuery
  @longLimit
  notifications(@UserId() viewerId: string, @Query('cursor') cursor?: string, @Query('limit') limit?: string): Promise<NotificationPage> {
    return this.social.notifications(viewerId, cursor, parseLimit(limit, LONG_PAGE));
  }

  @Get('notifications/unread-count')
  unreadCount(@UserId() viewerId: string): Promise<UnreadCount> {
    return this.social.unreadCount(viewerId);
  }

  @Post('notifications/read')
  @HttpCode(204)
  markAllRead(@UserId() viewerId: string): Promise<void> {
    return this.social.markAllRead(viewerId);
  }
}

@ApiTags('social')
@ApiBearerAuth()
@UseGuards(AuthGuard)
@Controller()
export class FeedController {
  constructor(private readonly feed: FeedService) {}

  @Get('feed')
  @cursorQuery
  @userLimit
  list(@UserId() viewerId: string, @Query('cursor') cursor?: string, @Query('limit') limit?: string): Promise<FeedPage> {
    return this.feed.feed(viewerId, cursor, parseLimit(limit, USERS_PAGE));
  }

  @Get('feed/:activityId')
  item(@UserId() viewerId: string, @Param('activityId', UuidParam) activityId: string): Promise<FeedItem> {
    return this.feed.item(viewerId, activityId);
  }

  @Put('activities/:id/kudos')
  @HttpCode(204)
  giveKudos(@UserId() viewerId: string, @Param('id', UuidParam) id: string): Promise<void> {
    return this.feed.giveKudos(viewerId, id);
  }

  @Delete('activities/:id/kudos')
  @HttpCode(204)
  removeKudos(@UserId() viewerId: string, @Param('id', UuidParam) id: string): Promise<void> {
    return this.feed.removeKudos(viewerId, id);
  }

  @Get('activities/:id/kudos')
  @cursorQuery
  @userLimit
  kudos(@UserId() viewerId: string, @Param('id', UuidParam) id: string, @Query('cursor') cursor?: string, @Query('limit') limit?: string): Promise<UserSummaryPage> {
    return this.feed.kudos(viewerId, id, cursor, parseLimit(limit, USERS_PAGE));
  }

  @Get('activities/:id/comments')
  @cursorQuery
  @longLimit
  comments(@UserId() viewerId: string, @Param('id', UuidParam) id: string, @Query('cursor') cursor?: string, @Query('limit') limit?: string): Promise<CommentPage> {
    return this.feed.comments(viewerId, id, cursor, parseLimit(limit, LONG_PAGE));
  }

  @Post('activities/:id/comments')
  @NotifyingWrite()
  addComment(@UserId() viewerId: string, @Param('id', UuidParam) id: string, @Body() body: NewComment): Promise<CommentDto> {
    return this.feed.addComment(viewerId, id, body.text);
  }

  @Delete('activities/:id/comments/:commentId')
  @HttpCode(204)
  deleteComment(@UserId() viewerId: string, @Param('id', UuidParam) id: string, @Param('commentId', UuidParam) commentId: string): Promise<void> {
    return this.feed.deleteComment(viewerId, id, commentId);
  }
}
