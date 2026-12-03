import { IsEmail, IsString, Length, Matches, MaxLength } from 'class-validator';
import { MAX_EMAIL_LENGTH, PASSWORD_LENGTH, USERNAME } from '../domain.js';

export class RegisterRequest {
  @IsEmail() @MaxLength(MAX_EMAIL_LENGTH) email: string;
  @Matches(USERNAME) username: string;
  @IsString() @Length(PASSWORD_LENGTH.min, PASSWORD_LENGTH.max) password: string;
}

export class LoginRequest {
  @IsString() @MaxLength(MAX_EMAIL_LENGTH) email: string;
  @IsString() @MaxLength(PASSWORD_LENGTH.max) password: string;
}

export class RefreshRequest {
  @IsString() @MaxLength(100) refreshToken: string;
}

export class EmailRequest {
  @IsString() @MaxLength(MAX_EMAIL_LENGTH) email: string;
}

export class TokenPair {
  accessToken: string;
  refreshToken: string;
  /** Epoch ms. */
  accessExpiresAt: number;
}
