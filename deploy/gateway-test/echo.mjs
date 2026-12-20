import { WebSocketServer } from 'ws';

// Only for the test chart. Keep frames opaque and never log their contents.
const server = new WebSocketServer({
  port: 8080,
  path: '/ws/events',
  maxPayload: 4096,
  perMessageDeflate: false,
});
server.on('connection', socket => {
  socket.on('error', () => socket.terminate());
  socket.on('message', (frame, binary) => socket.send(frame, { binary }));
});
