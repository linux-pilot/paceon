import { STATUS_CODES } from 'node:http';
import { ValidationError, ValidationPipe } from '@nestjs/common';
import type { NestExpressApplication } from '@nestjs/platform-express';
import { DocumentBuilder, OpenAPIObject, SwaggerModule } from '@nestjs/swagger';
import { JwtService } from '@nestjs/jwt';
import express, { NextFunction, Request, Response } from 'express';
import { MAX_PHOTO_BYTES } from './account/account.dto.js';
import { MAX_UPLOAD_BYTES } from './activities/activities.dto.js';
import { API_PREFIX, apiError, bearerSubject, sendError, unauthorized } from './common.js';
import { config } from './config.js';

/** Everything main.ts and the e2e tests share. Create the app with `{ bodyParser: false }`. */
export function configureApp(app: NestExpressApplication): void {
  app.set('trust proxy', config().trustProxy);
  app.disable('x-powered-by');
  // Body limits per route; the first parser that reads the body wins, the others skip it.
  // Only authenticated activity PUTs reach the 50 MB parser, never inflated (a small gzip body could
  // otherwise expand to 50 MB of JSON before the auth guard runs). Everything else gets 100 kB.
  const jwt = app.get(JwtService);
  const uploadJson = express.json({ limit: MAX_UPLOAD_BYTES, inflate: false });
  app.use(`/${API_PREFIX}/activities`, (req: Request, res: Response, next: NextFunction) => {
    // PUT /activities/:id only: other PUTs below it (kudos) have no body worth 50 MB.
    if (req.method !== 'PUT' || !/^\/[^/]+$/.test(req.path)) return next();
    if (bearerSubject(jwt, req.headers.authorization)) return uploadJson(req, res, next);
    // 401 before the body is read, so an expired token triggers the client's refresh instead of a 413.
    sendError(res, unauthorized());
  });
  app.use(`/${API_PREFIX}/me/photo`, express.raw({ type: 'image/jpeg', limit: MAX_PHOTO_BYTES }));
  app.use(express.json({ limit: '100kb' }));
  app.use(express.urlencoded({ extended: false, limit: '10kb' }));
  app.use(bodyParserErrors);
  app.setGlobalPrefix(API_PREFIX);
  app.useGlobalPipes(
    new ValidationPipe({
      whitelist: true,
      forbidNonWhitelisted: true,
      transform: true,
      exceptionFactory: (errors) => apiError(400, 'VALIDATION_FAILED', flatten(errors).join('; ')),
    }),
  );
  app.enableShutdownHooks();
  SwaggerModule.setup('api/docs', app, openApiDocument(app));
}

export function openApiDocument(app: NestExpressApplication): OpenAPIObject {
  const options = new DocumentBuilder()
    .setTitle('Paceon API')
    .setDescription('Self-hostable Paceon backend. See docs/API.md for the rules behind each endpoint.')
    .setVersion('1')
    .addBearerAuth()
    .build();
  return SwaggerModule.createDocument(app, options);
}

/** Malformed or oversized bodies answer in the API's error shape instead of Express' HTML page. */
function bodyParserErrors(err: { status?: number; message?: string }, _req: Request, res: Response, next: NextFunction): void {
  const status = err.status ?? 500;
  if (status >= 500) return next(err);
  sendError(res, apiError(status, 'VALIDATION_FAILED', err.message ?? STATUS_CODES[status] ?? 'Invalid body'));
}

function flatten(errors: ValidationError[], path = ''): string[] {
  return errors.flatMap((e) => {
    const name = path + e.property;
    return [...Object.values(e.constraints ?? {}).map((m) => (m.startsWith(e.property) ? path + m : `${name}: ${m}`)), ...flatten(e.children ?? [], `${name}.`)];
  });
}
