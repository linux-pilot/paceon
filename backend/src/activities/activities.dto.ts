import { ApiProperty } from '@nestjs/swagger';
import { Type } from 'class-transformer';
import { ArrayMaxSize, IsArray, IsEnum, IsInt, IsNumber, IsOptional, IsString, IsUUID, Max, MaxLength, Min, ValidateNested } from 'class-validator';
import { ActivitySource, ActivityType, Visibility } from '../domain.js';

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

/** A point of another user's track: no time, accuracy or speed (docs/API.md, privacy). */
export class PublicTrackPointDto {
  lat: number;
  lon: number;
  alt?: number | null;
  segment: number;
}

/** Body limit of an activity upload. */
export const MAX_UPLOAD_BYTES = 50 * 1024 * 1024;

/** Fits `MAX_UPLOAD_BYTES` (~150 bytes of JSON per point); matches Android's MAX_TRACK_POINTS. */
const MAX_POINTS = 300_000;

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
