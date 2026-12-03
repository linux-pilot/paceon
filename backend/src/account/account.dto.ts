import { ApiProperty } from '@nestjs/swagger';
import { IsEnum, IsInt, IsNumber, IsOptional, IsString, Matches, Max, MaxLength, Min } from 'class-validator';
import { PASSWORD_LENGTH, USERNAME, Visibility } from '../domain.js';

/** Profile photos are re-encoded by the app to 512 px JPEGs, far below this. */
export const MAX_PHOTO_BYTES = 1024 * 1024;

export class PasswordRequest {
  @IsString() @MaxLength(PASSWORD_LENGTH.max) password: string;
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
