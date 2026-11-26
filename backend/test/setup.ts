// @nestjs/throttler is CommonJS and require()s the ESM-only @nestjs/common and @nestjs/core; Jest
// rejects that while they are still linking, so evaluate them first.
import '@nestjs/common';
import '@nestjs/core';
