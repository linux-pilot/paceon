// Writes the OpenAPI document to the path in argv[2] (`npm run openapi` → docs/openapi.json). Needs no database.
import 'reflect-metadata';
import { writeFileSync } from 'node:fs';
import { NestFactory } from '@nestjs/core';
import type { NestExpressApplication } from '@nestjs/platform-express';
import { AppModule } from './app.module.js';
import { API_PREFIX } from './common.js';
import { openApiDocument } from './setup.js';

const app = await NestFactory.create<NestExpressApplication>(AppModule, { preview: true, logger: false });
app.setGlobalPrefix(API_PREFIX);
writeFileSync(process.argv[2], JSON.stringify(openApiDocument(app), null, 2) + '\n');
await app.close();
