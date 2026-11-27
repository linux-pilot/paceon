// Wire types of docs/API.md (mirrored by core/network Dtos.kt on Android).
import { ApiProperty } from '@nestjs/swagger';
import { Transform, Type } from 'class-transformer';
import {
  ArrayMaxSize,
  IsArray,
  IsEmail,
  IsEnum,
  IsInt,
  IsNumber,
  IsOptional,
  IsString,
  IsUUID,
  Length,
  Matches,
  Max,
  MaxLength,
  Min,
  ValidateNested,
} from 'class-validator';
import { ActivitySource, ActivityType, Visibility } from './entities.js';

export const USERNAME = /^[a-z0-9_]{3,30}$/;

export class RegisterRequest {
  @IsEmail() @MaxLength(254) email: string;
  @Matches(USERNAME) username: string;
  @IsString() @Length(10, 128) password: string;
}

export class LoginRequest {
  @IsString() @MaxLength(254) email: string;
  @IsString() @MaxLength(128) password: string;
}

export class RefreshRequest {
  @IsString() @MaxLength(100) refreshToken: string;
}

export class EmailRequest {
  @IsString() @MaxLength(254) email: string;
}

export class PasswordRequest {
  @IsString() @MaxLength(128) password: string;
}

export class TokenPair {
  accessToken: string;
  refreshToken: string;
  /** Epoch ms. */
  accessExpiresAt: number;
}

export class MeDto {
  id: string;
  email: string;
  username: string;
  displayName: string;
  bio: string;
  hasPhoto: boolean;
  @ApiProperty({ enum: Visibility }) profileVisibility: Visibility;
  @ApiProperty({ enum: Visibility }) defaultActivityVisibility: Visibility;
  hideStartFinishM: number;
  createdAt: number;
}

/** Only given fields change. */
export class UpdateMeRequest {
  @IsOptional() @Matches(USERNAME) username?: string;
  @IsOptional() @IsString() @MaxLength(50) displayName?: string;
  @IsOptional() @IsString() @MaxLength(300) bio?: string;
  @IsOptional() @IsEnum(Visibility) profileVisibility?: Visibility;
  @IsOptional() @IsEnum(Visibility) defaultActivityVisibility?: Visibility;
  @IsOptional() @IsInt() @Min(0) @Max(1000) hideStartFinishM?: number;
}

export class NewPrivacyZone {
  @IsNumber() @Min(-90) @Max(90) lat: number;
  @IsNumber() @Min(-180) @Max(180) lon: number;
  @IsInt() @Min(100) @Max(2000) radiusM: number;
}

export class PrivacyZoneDto {
  id: string;
  lat: number;
  lon: number;
  radiusM: number;
}

export enum FollowStatus { NONE = 'NONE', PENDING = 'PENDING', ACCEPTED = 'ACCEPTED' }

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
  /** This user is a follower of the caller. */
  followsYou: boolean;
  displayName?: string;
  bio?: string;
  hasPhoto?: boolean;
  followerCount?: number;
  followingCount?: number;
}

/** Largest epoch ms a JavaScript `Date` represents. */
export const MAX_TIME = 8.64e15;
/** Postgres `integer`. */
export const MAX_INT = 2_147_483_647;

export class GymSetDto {
  @IsInt() @Min(0) @Max(MAX_INT) setIndex: number;
  @IsString() @MaxLength(200) exercise: string;
  @IsInt() @Min(0) @Max(MAX_INT) reps: number;
  @IsOptional() @IsNumber() @Min(0) weightKg?: number | null;
}

export class ActivityDto {
  @IsUUID('all') id: string;
  @IsEnum(ActivityType) @ApiProperty({ enum: ActivityType }) type: ActivityType;
  @IsString() @MaxLength(1000) title: string;
  @IsString() @MaxLength(50000) description: string;
  @IsInt() @Min(0) @Max(MAX_TIME) startTime: number;
  @IsString() @MaxLength(64) zoneId: string;
  @IsOptional() @IsNumber() @Min(0) distanceM?: number | null;
  @IsInt() @Min(0) @Max(Number.MAX_SAFE_INTEGER) movingTimeS: number;
  @IsInt() @Min(0) @Max(Number.MAX_SAFE_INTEGER) elapsedTimeS: number;
  @IsOptional() @IsNumber() @Min(0) elevGainM?: number | null;
  @IsOptional() @IsNumber() @Min(0) elevLossM?: number | null;
  @IsOptional() @IsNumber() @Min(0) maxSpeedMps?: number | null;
  @IsEnum(Visibility) @ApiProperty({ enum: Visibility }) visibility: Visibility;
  @IsEnum(ActivitySource) @ApiProperty({ enum: ActivitySource }) source: ActivitySource;
  @IsOptional() @IsArray() @ArrayMaxSize(1000) @ValidateNested({ each: true }) @Type(() => GymSetDto) gymSets?: GymSetDto[] | null;
  @IsInt() @Min(0) @Max(MAX_TIME) updatedAt: number;
}

export class TrackPointDto {
  time: number;
  lat: number;
  lon: number;
  alt?: number | null;
  hAccuracy?: number | null;
  vAccuracy?: number | null;
  speed?: number | null;
  segment: number;
}

/** Fits the 50 MB upload body (~150 bytes of JSON per point); matches Android's MAX_TRACK_POINTS. */
export const MAX_POINTS = 300_000;

export class PutActivityRequest {
  @ValidateNested() @Type(() => ActivityDto) activity: ActivityDto;
  @IsOptional() @IsInt() @Min(1) @Max(MAX_INT) baseVersion?: number | null;
  /** Checked by `checkTrack` (class-validator is too slow for 300 000 nested objects). */
  @IsOptional() @IsArray() @ArrayMaxSize(MAX_POINTS) @ApiProperty({ type: [TrackPointDto], required: false })
  points?: TrackPointDto[] | null;
}

export class SyncResult {
  id: string;
  version: number;
}

export class RemoteActivity {
  id: string;
  version: number;
  deleted: boolean;
  hasTrack: boolean;
  activity: ActivityDto | null;
}

export class ChangesPage {
  items: RemoteActivity[];
  nextCursor: string | null;
  hasMore: boolean;
}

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
  /** The caller gave kudos. */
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

export enum NotificationType { FOLLOW = 'FOLLOW', FOLLOW_REQUEST = 'FOLLOW_REQUEST', FOLLOW_ACCEPTED = 'FOLLOW_ACCEPTED', KUDOS = 'KUDOS', COMMENT = 'COMMENT' }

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
