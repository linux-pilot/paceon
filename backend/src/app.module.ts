import { Module } from '@nestjs/common';
import { JwtModule } from '@nestjs/jwt';
import { ThrottlerModule } from '@nestjs/throttler';
import { TypeOrmModule } from '@nestjs/typeorm';
import { MeController, UsersController } from './account/account.controller.js';
import { AccountService } from './account/account.service.js';
import { ActivitiesController } from './activities/activities.controller.js';
import { ActivitiesService } from './activities/activities.service.js';
import { AuthController } from './auth/auth.controller.js';
import { AuthService } from './auth/auth.service.js';
import { AuthGuard } from './common.js';
import { config } from './config.js';
import { PrivacyZone } from './account/account.entities.js';
import { User } from './users.js';
import { Activity, GymSet } from './activities/activities.entities.js';
import { EmailToken, RefreshToken } from './auth/auth.entities.js';
import { MailService } from './mail.service.js';
import { Init1764000000000 } from './migrations/1764000000000-init.js';
import { Social1765000000000 } from './migrations/1765000000000-social.js';
import { PrivacyOffset1766000000000 } from './migrations/1766000000000-privacy-offset.js';
import { FeedService } from './social/feed.service.js';
import { FeedController, SocialController } from './social/social.controller.js';
import { SocialService } from './social/social.service.js';

@Module({
  imports: [
    TypeOrmModule.forRootAsync({
      useFactory: () => ({
        type: 'postgres',
        url: config().databaseUrl,
        entities: [User, RefreshToken, EmailToken, PrivacyZone, Activity, GymSet],
        migrations: [Init1764000000000, Social1765000000000, PrivacyOffset1766000000000],
        migrationsRun: true,
        synchronize: false,
      }),
    }),
    JwtModule.registerAsync({
      useFactory: () => ({ secret: config().jwtSecret, verifyOptions: { algorithms: ['HS256'] }, signOptions: { algorithm: 'HS256' } }),
    }),
    ThrottlerModule.forRoot([{ ttl: 60_000, limit: 10 }]),
  ],
  controllers: [AuthController, MeController, UsersController, ActivitiesController, SocialController, FeedController],
  providers: [AuthService, AccountService, ActivitiesService, SocialService, FeedService, MailService, AuthGuard],
})
export class AppModule {}
