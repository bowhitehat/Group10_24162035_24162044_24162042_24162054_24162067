import { isIPv4 } from 'node:net';
const { createServer } = await import('../../.local-runtime/zolo-turn/node_modules/turn-server/index.js');

const host = process.env.ZOLO_LAN_RELAY_IP;
const secret = process.env.ZOLO_TURN_SECRET;
if (!isIPv4(host) || !secret || secret.length < 32) throw Error('Missing local relay configuration');
const from = 49220;
const to = 49279;
const relay = createServer({
  auth: { mechanism: 'long-term', realm: 'zolo-lan-demo', secret },
  relay: { ip: host, externalIp: host, portRange: [from, to] },
  maxConnections: 48,
  totalQuota: 24,
  userQuota: 12,
});
const ownPeer = peer => Boolean(peer && peer.ip === host && peer.port >= from && peer.port <= to);
// Limit this temporary LAN relay to traffic between its own allocations.
relay.on('beforePermission', ({peer}, done) => done(Boolean(peer && peer.ip === host)));
relay.on('beforeChannelBind', ({peer}, done) => done(ownPeer(peer)));
relay.on('beforeRelay', ({peer}, done) => done(ownPeer(peer)));
relay.on('beforeConnect', (_info, done) => done(false));
relay.on('error', error => { console.error('Local TURN failed:', error.code || error.message); process.exit(1); });
const listening = new Promise(resolve => relay.on('listening', resolve));
relay.listen([{ transport: 'tcp', address: '0.0.0.0', port: 3478 }]);
await listening;
console.log('Zolo local TURN listener ready on TCP 3478');
