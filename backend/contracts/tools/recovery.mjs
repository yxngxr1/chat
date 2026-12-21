import assert from 'node:assert/strict';

// Replay the linked HTTP and WSS examples. This checks the contract, not the live UI.
export function checkRecovery(calls, frames, lateEdit, liveCalls) {
  const [send, retry] = calls.sendMessage;
  const receipt = send.responses[200];
  const [snapshot, first, late, resynced] = calls.history;
  const [delivery] = calls.delivered;
  const current = new Map();
  let cursor = snapshot.responses[200].changesCursor;
  let position = 0;
  let readPosition = 0;

  // Keep the version of a tombstone even though its text has gone away.
  function apply(id, version, message) {
    if (version === undefined) return; // A legacy PUT only acknowledges the edit.
    if ((current.get(id)?.version ?? 0) < version) current.set(id, { version, message });
  }

  const notifications = new Map(frames.messageChanged.map(frame => [frame.eventId, frame]));
  assert.equal(notifications.size, frames.messageChanged.length);
  for (const { params, responses } of calls.changes) {
    assert.equal(params.after, cursor, 'Only HTTP advances the changes cursor');
    const page = responses[200];
    if (!page.items.length) assert.equal(page.nextCursor, cursor);
    for (const { message, ...event } of page.items) {
      assert.deepEqual(notifications.get(event.eventId), event, 'HTTP and WSS metadata must agree');
      notifications.delete(event.eventId);
      assert.equal(event.chatId, params.chatId);
      assert.ok(event.position > position);
      position = event.position;
      if (message) {
        assert.equal(message.id, event.messageId);
        assert.equal(message.chatId, event.chatId);
        assert.equal(message.version, event.version);
        if (event.type === 'message.created') {
          assert.equal(message.createdPosition, position);
          if (message.id === receipt.messageId) {
            assert.equal(message.chatId, receipt.chatId);
            assert.equal(message.version, receipt.version);
            assert.equal(message.content, send.body.content);
          }
        }
        if (event.type === 'message.updated') {
          const { version, ...edited } = message;
          const { createdPosition } = message;
          assert.deepEqual(edited, lateEdit, 'The delayed PUT must acknowledge this edit');
          assert.equal(createdPosition, current.get(message.id).message.createdPosition);
          assert.ok(version > current.get(message.id).version);
          assert.equal(liveCalls.markRead[0].body.messageId, message.id);
          readPosition = Math.max(readPosition, message.createdPosition);
          assert.ok(readPosition < position, 'An edit must not advance read position');
        }
      }
      apply(event.messageId, event.version, message);
    }
    cursor = page.nextCursor;
  }
  assert.equal(notifications.size, 0, 'Unmatched WSS event');
  assert.equal(frames.read[0].readPosition, readPosition);
  assert.equal(liveCalls.receipts[0].responses[200].readPosition, readPosition);
  assert.equal(frames.delivered[0].messageId, delivery.body.messageId);

  assert.equal(late.params.before, first.responses[200].nextBefore);
  for (const item of late.responses[200].items) apply(item.id, item.version, item);
  assert.ok(current.get(receipt.messageId).version > receipt.version);
  assert.equal(current.get(receipt.messageId).message, undefined, 'Late history resurrected a deletion');
  apply(lateEdit.id, lateEdit.version, lateEdit);
  assert.equal(current.get(lateEdit.id).message, undefined, 'Late PUT resurrected a deletion');

  // A stale cursor forces a new snapshot. The lost POST response is only a receipt.
  assert.equal(calls.changes[0].responses[410].code, 'resync_required');
  assert.equal(resynced.responses[200].changesCursor, cursor);
  assert.ok(!resynced.responses[200].items.some(item => item.id === receipt.messageId));
  assert.deepEqual(retry.body, send.body);
  assert.equal(receipt.clientMessageId, send.body.clientMessageId);
  assert.deepEqual(retry.responses[200], receipt);
  assert.ok(!('content' in receipt));
}
