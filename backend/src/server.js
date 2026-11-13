import { createServer } from 'node:http';
import { Server as SocketIO } from 'socket.io';
import { loadConfig } from './config.js';
import { createContainer } from './container.js';
import { createApp } from './app.js';
import { seedDemo } from './services/demo-seed.js';
import { setupChatSocket } from './chat-socket.js';
import { setupCollaborationSocket } from './collaboration-socket.js';

const config = loadConfig();
const container = createContainer(config);
if (config.env === 'development' && config.db.mode === 'memory'
    && process.env.ZOLO_SEED_MEMORY === 'true') {
  await seedDemo(container.repository);
}
const app = createApp(container);
const server = createServer(app);

if (container.chatService) {
  const io = new SocketIO(server, { cors: { origin: '*' } });
  setupChatSocket(io, container);
  if (config.collaboration.realtimeEnabled) setupCollaborationSocket(io, container);
}

server.listen(config.port, config.host, () => {
  console.info(`Zolo API listening on http://${config.host}:${config.port}`);
  console.info(`Database mode: ${config.db.mode}`);
});

async function shutdown(signal) {
  console.info(`${signal} received, shutting down...`);
  server.close(async () => {
    await container.repository.close();
    process.exit(0);
  });
  setTimeout(() => process.exit(1), 10_000).unref();
}

process.on('SIGINT', () => shutdown('SIGINT'));
process.on('SIGTERM', () => shutdown('SIGTERM'));
