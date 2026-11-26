import { Body, Controller, Delete, Get, HttpCode, Param, Post, Put, Query, UseGuards } from '@nestjs/common';
import { ApiBearerAuth, ApiQuery, ApiTags } from '@nestjs/swagger';
import { AuthGuard, parseLimit, UserId, UuidParam } from '../common.js';
import {
  CommentDto,
  CommentPage,
  FeedItem,
  FeedPage,
  FollowResult,
  NewComment,
  NotificationPage,
  UnreadCount,
  UserSummaryList,
  UserSummaryPage,
} from '../dto.js';
import { FeedService } from './feed.service.js';
import { SocialService } from './social.service.js';

const cursorQuery = ApiQuery({ name: 'cursor', required: false });
const userLimit = ApiQuery({ name: 'limit', required: false, description: '1–50, default 20' });
const longLimit = ApiQuery({ name: 'limit', required: false, description: '1–100, default 50' });

@ApiTags('social')
@ApiBearerAuth()
@UseGuards(AuthGuard)
@Controller()
export class SocialController {
  constructor(private readonly social: SocialService) {}

  @Get('users')
  @ApiQuery({ name: 'query', description: '2–30 characters after trimming' })
  @userLimit
  search(@UserId() viewerId: string, @Query('query') query?: string, @Query('limit') limit?: string): Promise<UserSummaryList> {
    return this.social.search(viewerId, query, parseLimit(limit, 20, 50));
  }

  @Put('users/:userId/follow')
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
    return this.social.followers(viewerId, userId, cursor, parseLimit(limit, 20, 50));
  }

  @Get('users/:userId/following')
  @cursorQuery
  @userLimit
  following(@UserId() viewerId: string, @Param('userId', UuidParam) userId: string, @Query('cursor') cursor?: string, @Query('limit') limit?: string): Promise<UserSummaryPage> {
    return this.social.following(viewerId, userId, cursor, parseLimit(limit, 20, 50));
  }

  @Get('me/follow-requests')
  @cursorQuery
  @userLimit
  requests(@UserId() viewerId: string, @Query('cursor') cursor?: string, @Query('limit') limit?: string): Promise<UserSummaryPage> {
    return this.social.requests(viewerId, cursor, parseLimit(limit, 20, 50));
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
    return this.social.notifications(viewerId, cursor, parseLimit(limit, 50, 100));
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
    return this.feed.feed(viewerId, cursor, parseLimit(limit, 20, 50));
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
    return this.feed.kudos(viewerId, id, cursor, parseLimit(limit, 20, 50));
  }

  @Get('activities/:id/comments')
  @cursorQuery
  @longLimit
  comments(@UserId() viewerId: string, @Param('id', UuidParam) id: string, @Query('cursor') cursor?: string, @Query('limit') limit?: string): Promise<CommentPage> {
    return this.feed.comments(viewerId, id, cursor, parseLimit(limit, 50, 100));
  }

  @Post('activities/:id/comments')
  addComment(@UserId() viewerId: string, @Param('id', UuidParam) id: string, @Body() body: NewComment): Promise<CommentDto> {
    return this.feed.addComment(viewerId, id, body.text);
  }

  @Delete('activities/:id/comments/:commentId')
  @HttpCode(204)
  deleteComment(@UserId() viewerId: string, @Param('id', UuidParam) id: string, @Param('commentId', UuidParam) commentId: string): Promise<void> {
    return this.feed.deleteComment(viewerId, id, commentId);
  }
}
