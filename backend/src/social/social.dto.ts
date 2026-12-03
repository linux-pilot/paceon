import { ApiProperty } from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import { IsString, Length } from 'class-validator';
import type { ActivityDto } from '../activities/activities.dto.js';
import { FollowStatus, NotificationType } from '../domain.js';

/** `displayName` is "" and `hasPhoto` false when the profile is not visible to the caller. */
export class UserSummary {
  id: string;
  username: string;
  displayName: string;
  hasPhoto: boolean;
}

/** The optional fields only when `restricted` is false. */
export class PublicUserDto {
  id: string;
  username: string;
  restricted: boolean;
  /** The caller's follow of this user; NONE for the caller themself. */
  @ApiProperty({ enum: FollowStatus }) followStatus: FollowStatus;
  followsYou: boolean;
  displayName?: string;
  bio?: string;
  hasPhoto?: boolean;
  followerCount?: number;
  followingCount?: number;
}

/** User search: the trimmed query; its maximum is the longest username. */
export const SEARCH_QUERY_LENGTH = { min: 2, max: 30 } as const;

export class UserSummaryList {
  items: UserSummary[];
}

export class UserSummaryPage {
  items: UserSummary[];
  nextCursor: string | null;
}

export class FollowResult {
  @ApiProperty({ enum: FollowStatus }) status: FollowStatus;
}

export class FeedItem {
  activity: ActivityDto;
  owner: UserSummary;
  hasTrack: boolean;
  kudosCount: number;
  commentCount: number;
  kudoed: boolean;
}

export class FeedPage {
  items: FeedItem[];
  nextCursor: string | null;
}

export class NewComment {
  @Transform(({ value }) => (typeof value === 'string' ? value.trim() : value))
  @IsString()
  @Length(1, 1000)
  text: string;
}

export class CommentDto {
  id: string;
  activityId: string;
  author: UserSummary;
  text: string;
  createdAt: number;
  /** The caller wrote the comment or owns the activity. */
  canDelete: boolean;
}

export class CommentPage {
  items: CommentDto[];
  nextCursor: string | null;
}

export class NotificationDto {
  id: string;
  @ApiProperty({ enum: NotificationType }) type: NotificationType;
  actor: UserSummary;
  /** KUDOS and COMMENT only. */
  activityId: string | null;
  createdAt: number;
  read: boolean;
}

export class NotificationPage {
  items: NotificationDto[];
  nextCursor: string | null;
}

export class UnreadCount {
  count: number;
}
