import { Body, Controller, Delete, Get, HttpCode, Param, Put, Query, UseGuards } from '@nestjs/common';
import { ApiBearerAuth, ApiQuery, ApiTags } from '@nestjs/swagger';
import { AuthGuard, parseLimit, UserId, UuidParam } from '../common.js';
import { ActivityDto, ChangesPage, PutActivityRequest, SyncResult, TrackPointDto } from '../dto.js';
import { ActivitiesService } from './activities.service.js';

@ApiTags('activities')
@ApiBearerAuth()
@UseGuards(AuthGuard)
@Controller()
export class ActivitiesController {
  constructor(private readonly activities: ActivitiesService) {}

  @Put('activities/:id')
  put(@UserId() userId: string, @Param('id', UuidParam) id: string, @Body() body: PutActivityRequest): Promise<SyncResult> {
    return this.activities.put(userId, id, body);
  }

  @Delete('activities/:id')
  @HttpCode(204)
  delete(@UserId() userId: string, @Param('id', UuidParam) id: string): Promise<void> {
    return this.activities.delete(userId, id);
  }

  @Get('activities/:id')
  get(@UserId() userId: string, @Param('id', UuidParam) id: string): Promise<ActivityDto> {
    return this.activities.get(userId, id);
  }

  @Get('activities/:id/track')
  track(@UserId() userId: string, @Param('id', UuidParam) id: string): Promise<TrackPointDto[]> {
    return this.activities.track(userId, id);
  }

  @Get('sync/changes')
  @ApiQuery({ name: 'cursor', required: false })
  @ApiQuery({ name: 'limit', required: false, description: '1–500, default 200' })
  changes(@UserId() userId: string, @Query('cursor') cursor?: string, @Query('limit') limit?: string): Promise<ChangesPage> {
    return this.activities.changes(userId, cursor, parseLimit(limit, 200, 500));
  }
}
