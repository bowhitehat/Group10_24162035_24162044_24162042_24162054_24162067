import { setupSpaceSocket } from './space-socket.js';
import { createServer as createHttpServer } from 'node:http';
import { createServer as createHttpsServer } from 'node:https';
import { readFileSync, existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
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
async function sweepUploads() {
  try { await container.mediaService.sweep(); }
  catch (error) { console.error('Upload cleanup failed', error.code); }
  setTimeout(sweepUploads, 15 * 60_000).unref();
}
void sweepUploads();
async function sweepFriendBirthdays() {
  try { await container.notificationService.notifyFriendsWithBirthday(); }
  catch (error) { console.error('Birthday notification sweep failed', error.code ?? error.message); }
}
void sweepFriendBirthdays();
const birthdaySweepInterval = setInterval(sweepFriendBirthdays, 24 * 60 * 60_000);
birthdaySweepInterval.unref();
const httpServer = createHttpServer(app);

// Use a certificate and private key provisioned for this deployment.
const localTls = config.env === 'development' && !process.env.ZOLO_TLS_CERT && !process.env.ZOLO_TLS_KEY;
const certPath = localTls ? fileURLToPath(new URL('../certs/local/server.pem', import.meta.url)) : process.env.ZOLO_TLS_CERT;
const keyPath = localTls ? fileURLToPath(new URL('../certs/local/server-key.pem', import.meta.url)) : process.env.ZOLO_TLS_KEY;
let httpsServer = null;

if (certPath && keyPath && existsSync(certPath) && existsSync(keyPath)) {
  try {
    httpsServer = createHttpsServer({
      cert: readFileSync(certPath),
      key: readFileSync(keyPath),
    }, app);
  } catch (err) {
    console.warn('Could not initialize HTTPS server:', err.message);
  }
}

if (container.spaceService || container.chatService || container.callService) {
  const io = new SocketIO(httpServer, { cors: { origin: '*' } });
  setupChatSocket(io, container);
  setupSpaceSocket(io, container);
  if (config.collaboration.realtimeEnabled && container.collaboration) {
    setupCollaborationSocket(io, container);
  }

  if (httpsServer) {
    io.attach(httpsServer);
  }
}

httpServer.listen(config.port, config.host, () => {
  console.info(`Zolo HTTP API listening on http://${config.host}:${config.port}`);
  console.info(`Zolo HTTP Web Client on http://${config.host}:${config.port}/web`);
  console.info(`Database mode: ${config.db.mode}`);
});

if (httpsServer) {
  const httpsPort = 3443;
  httpsServer.listen(httpsPort, config.host, () => {
    console.info(`Zolo HTTPS Web Client on https://${config.host}:${httpsPort}/web (Dành cho điện thoại cấp quyền Camera/Micro WebRTC)`);
  });
}

async function shutdown(signal) {
  console.info(`${signal} received, shutting down...`);
  httpServer.close(async () => {
    if (httpsServer) httpsServer.close();
    await container.repository.close();
    process.exit(0);
  });
  setTimeout(() => process.exit(1), 10_000).unref();
}

process.on('SIGINT', () => shutdown('SIGINT'));
process.on('SIGTERM', () => shutdown('SIGTERM'));
