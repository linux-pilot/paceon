import { Body, Controller, Delete, Get, HttpCode, Param, Put, Query, UseGuards } from '@nestjs/common';
import { ApiBearerAuth, ApiExtraModels, ApiOkResponse, ApiQuery, ApiTags, getSchemaPath } from '@nestjs/swagger';
import { AuthGuard, LimitQuery, PageSize, parseLimit, UserId, UuidParam } from '../common.js';
import { ActivityDto, ChangesPage, PublicTrackPointDto, PutActivityRequest, SyncResult, TrackPointDto } from './activities.dto.js';
import { ActivitiesService } from './activities.service.js';

/** Android asks for the default (core/network PaceonApi.changes). */
const CHANGES_PAGE: PageSize = { fallback: 200, max: 500 };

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
  @ApiExtraModels(PublicTrackPointDto)
  @ApiOkResponse({
    description: 'The raw track for the owner; for others the filtered track without time, accuracy or speed',
    schema: { type: 'array', items: { oneOf: [{ $ref: getSchemaPath(TrackPointDto) }, { $ref: getSchemaPath(PublicTrackPointDto) }] } },
  })
  track(@UserId() userId: string, @Param('id', UuidParam) id: string): Promise<TrackPointDto[] | PublicTrackPointDto[]> {
    return this.activities.track(userId, id);
  }

  @Get('sync/changes')
  @ApiQuery({ name: 'cursor', required: false })
  @LimitQuery(CHANGES_PAGE)
  changes(@UserId() userId: string, @Query('cursor') cursor?: string, @Query('limit') limit?: string): Promise<ChangesPage> {
    return this.activities.changes(userId, cursor, parseLimit(limit, CHANGES_PAGE));
  }
}
