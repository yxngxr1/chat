// Run from the repository root after installing backend/contracts dependencies.
import { execFileSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { isDeepStrictEqual } from 'node:util';
import { createRequire } from 'node:module';

const { parse } = createRequire(new URL('../backend/contracts/package.json', import.meta.url))('yaml');
const base = process.argv[2];
if (!base) throw new Error('Expected base revision');
const previous = path => execFileSync('git', ['show', base + ':' + path], {encoding: 'utf8'});
const dir = mkdtempSync(join(tmpdir(), 'ci-contracts-'));

function breaking(path) {
  const before = join(dir, path);
  const result = JSON.parse(execFileSync('oasdiff', ['breaking', '-f', 'json', before, path]));
  if (!Array.isArray(result) || result.some(item => typeof item.id !== 'string' || !item.id)) {
    throw new Error('Invalid oasdiff report');
  }
  // Omit example values, free-form descriptions, and local paths.
  return result.map(({id, operation, path, operationId}) => ({id, operation, path, operationId}));
}

function changedKeys(a = {}, b = {}) {
  return [...new Set([...Object.keys(a), ...Object.keys(b)])]
    .filter(key => !isDeepStrictEqual(a[key], b[key]));
}

function wss(path) {
  const before = previous(path);
  const after = readFileSync(path, 'utf8');
  if (before === after) return [];
  const a = parse(before);
  const b = parse(after);
  const messages = doc => Object.entries(doc.channels).flatMap(([channel, value]) =>
    Object.entries(value.messages ?? {}).map(([key, msg]) => [channel + '/' + key, msg]));
  return [{
    review: 'AsyncAPI changed',
    sections: changedKeys(a, b),
    operations: changedKeys(a.operations, b.operations),
    channels: changedKeys(a.channels, b.channels),
    messages: changedKeys(Object.fromEntries(messages(a)), Object.fromEntries(messages(b))),
    componentMessages: changedKeys(a.components?.messages, b.components?.messages),
    schemas: changedKeys(a.components?.schemas, b.components?.schemas)
  }];
}

try {
  const current = 'backend/contracts/openapi.json';
  const planned = 'backend/contracts/planned/openapi.yaml';
  // Keep the relative reference from planned/openapi.yaml to ../openapi.json.
  for (const path of [current, planned]) {
    const target = join(dir, path);
    mkdirSync(dirname(target), {recursive: true});
    writeFileSync(target, previous(path));
  }
  const report = {
    http: breaking(current),
    plannedHttp: breaking(planned),
    plannedWss: wss('backend/contracts/asyncapi.yaml')
  };
  console.log(JSON.stringify(report, null, 2));
} finally {
  rmSync(dir, {recursive: true, force: true});
}
