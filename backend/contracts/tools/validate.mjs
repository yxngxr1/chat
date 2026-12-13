import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { Parser } from '@asyncapi/parser';
import Ajv from 'ajv';
import Ajv2020 from 'ajv/dist/2020.js';
import addFormats from 'ajv-formats';
import { parse } from 'yaml';
import { checkRecovery } from './recovery.mjs';

const root = resolve(import.meta.dirname, '..');
const read = file => readFileSync(resolve(root, file), 'utf8');
const json = file => JSON.parse(read(file));
const current = json('openapi.json');
const planned = parse(read('planned/openapi.yaml'));
const asyncSource = read('asyncapi.yaml');
const events = parse(asyncSource);
const invalid = json('examples/invalid.json');
const frames = json('examples/events.json');
const liveCalls = json('examples/current.json');
const calls = json('examples/planned.json');

const { document, diagnostics } = await new Parser().parse(asyncSource);
const errors = diagnostics.filter(d => d.severity === 0);
assert.ok(document && !errors.length, errors.map(d => d.message).join('\n') || 'Invalid AsyncAPI');

// Use separate registries for OpenAPI 3.1 (2020-12) and AsyncAPI Schema Object (draft 7).
// Document URLs are identifiers only. All references resolve locally.
const http = addFormats(new Ajv2020({ strict: false, allErrors: true }));
http.addFormat('int64', true);
const ws = addFormats(new Ajv({ strict: false, allErrors: true }));
const liveId = 'https://contracts.test/openapi.json';
const planId = 'https://contracts.test/planned/openapi.yaml';
const wsId = 'https://contracts.test/asyncapi.yaml';
http.addSchema(current, liveId).addSchema(planned, planId);
ws.addSchema(events, wsId);

let positive = 0;
let negative = 0;

function verify(label, validate, data, valid = true) {
  assert.ok(validate, 'Missing schema for ' + label);
  const accepted = validate(data);
  if (valid) positive++;
  else negative++;
  assert.equal(accepted, valid, label + (valid
    ? ' — ' + JSON.stringify(validate.errors)
    : ' — invalid example was accepted'));
}

// Planned responses and WSS examples contain only required fields. Test each omission
// independently of the schema's required list, including items inside a page.
function omitEach(label, validate, value, keys) {
  const copy = structuredClone(value);
  function visit(node, path, selected) {
    if (node === null || typeof node !== 'object') return;
    if (Array.isArray(node)) {
      node.forEach((item, index) => visit(item, path + index + '.'));
      return;
    }
    for (const key of selected ?? Object.keys(node)) {
      const field = node[key];
      delete node[key];
      verify(label + ' without ' + path + key, validate, copy, false);
      node[key] = field;
      visit(field, path + key + '.');
    }
  }
  visit(copy, '', keys);
}

function checkHttp(spec, id, fixtures, rejected, observed = {}) {
  const validators = new Map();
  const operationIds = new Set();
  let statuses = 0;
  const schema = node => {
    if (!validators.has(node)) {
      // Keep relative references inside inline operation schemas anchored to their document.
      validators.set(node, http.compile({ $id: id + '?schema=' + validators.size,
        components: spec.components, ...node }));
    }
    return validators.get(node);
  };
  const lookup = node => node.$ref
    ? node.$ref.slice(2).split('/').reduce((value, key) => value[key], spec)
    : node;

  for (const name of Object.keys(spec.components.schemas)) {
    const validate = http.getSchema(id + '#/components/schemas/' + name);
    assert.ok(validate, 'Unresolved ' + name);
  }
  for (const [name, cases] of Object.entries(rejected)) {
    const validate = http.getSchema(id + '#/components/schemas/' + name);
    for (const data of cases) verify(name, validate, data, false);
  }

  for (const [path, resource] of Object.entries(spec.paths)) {
    for (const [method, op] of Object.entries(resource)) {
      if (method === 'parameters') continue;
      const name = op.operationId;
      assert.ok(name && !operationIds.has(name), 'Missing or duplicate operationId at ' + path);
      operationIds.add(name);
      const cases = fixtures[name];
      assert.ok(cases?.length, 'Missing examples for ' + name);
      const params = [...(resource.parameters ?? []), ...(op.parameters ?? [])].map(lookup);
      const expected = new Set(Object.keys(op.responses));
      statuses += expected.size;

      function response(status, data) {
        const label = name + ' HTTP ' + status;
        assert.ok(Object.hasOwn(op.responses, status), 'Unexpected ' + label);
        const { content } = lookup(op.responses[status]);
        if (!content) assert.equal(data, null, label + ' must have no body');
        else {
          const validate = schema(content['application/json'].schema);
          verify(label, validate, data);
          if (id === planId) omitEach(label, validate, data);
        }
        expected.delete(status);
      }

      for (const { params: values = {}, body, responses } of cases) {
        for (const key of Object.keys(values)) {
          assert.ok(params.some(p => p.name === key), name + ' unknown parameter ' + key);
        }
        for (const p of params) {
          if (p.required || Object.hasOwn(values, p.name)) {
            verify(name + ' ' + p.name, schema(p.schema), values[p.name]);
          }
        }
        if (op.requestBody) {
          const request = op.requestBody.content['application/json'].schema;
          const validate = schema(request);
          verify(name + ' request', validate, body);
          if (id === planId && name === 'sendMessage') {
            // Omitting the key switches to the legacy operation. Check each branch separately.
            const keyed = Object.hasOwn(body, 'clientMessageId');
            const send = http.getSchema(planId + '#/components/schemas/' + (keyed ? 'Send' : 'LegacySend'));
            verify(name, send, body);
            omitEach(name, send, body);
            assert.equal(Object.hasOwn(responses[200], 'clientMessageId'), keyed, 'Wrong send response');
          } else {
            omitEach(name, validate, body, id === liveId ? lookup(request).required ?? [] : undefined);
          }
        } else assert.equal(body, undefined, name + ' has no request body');
        for (const [status, data] of Object.entries(responses)) response(status, data);
      }
      assert.equal(expected.size, 0, name + ' missing examples for ' + [...expected]);
      if (Object.hasOwn(observed, name)) response('200', observed[name]);
    }
  }
  assert.deepEqual(new Set(Object.keys(fixtures)), operationIds, 'HTTP fixtures do not match operations');
  for (const name of Object.keys(observed)) assert.ok(operationIds.has(name), 'Unknown sample ' + name);
  console.log(`${spec.info.title}: ${operationIds.size} operations, ${statuses} response variants`);
}

checkHttp(current, liveId, liveCalls, invalid.current,
  process.argv[2] ? json(process.argv[2]) : {});
checkHttp(planned, planId, calls, invalid.planned);

const channel = events.channels.events;
assert.equal(channel.address, '/ws/events');
assert.equal(events.operations.authenticate.action, 'receive');
assert.equal(events.operations.notify.action, 'send');
assert.deepEqual(new Set(Object.keys(frames)), new Set(Object.keys(channel.messages)));
for (const [name, message] of Object.entries(channel.messages)) {
  const operation = name === 'auth' ? 'authenticate' : 'notify';
  assert.ok(events.operations[operation].messages.some(m => m.$ref === '#/channels/events/messages/' + name),
    'Unexpected direction for ' + name);
  const validate = ws.getSchema(wsId + message.payload.$ref);
  assert.ok(frames[name].length, 'Missing WSS frames for ' + name);
  for (const frame of frames[name]) {
    verify(name, validate, frame);
    omitEach(name, validate, frame);
    if (name !== 'auth') {
      verify(name + ' with token', validate, { ...frame, token: 'test' }, false);
      verify(name + ' with text', validate, { ...frame, content: 'text' }, false);
    }
  }
  for (const data of invalid.events[name] ?? []) verify(name, validate, data, false);
}
checkRecovery(calls, frames, liveCalls.updateMessage[0].responses[200]);
console.log(`AsyncAPI ${document.version()}: ${Object.values(frames).flat().length} frames. Recovery OK.`);
console.log(`Schema assertions: ${positive} positive, ${negative} negative`);
