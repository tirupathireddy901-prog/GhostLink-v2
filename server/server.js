// GhostLink signaling server - no dependencies (Node 18+).
// It only passes small setup messages (WebRTC offer / answer / ICE) between the two phones.
// The screen video itself goes phone-to-phone (or through your TURN relay), never through this server.
const http = require('http');
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');

const PORT = process.env.PORT || 8080;
const ROOM_TTL_MS = 30 * 60 * 1000;
const ALPH = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';           // 32 symbols, no 0/O/1/I
const rooms = new Map();                                    // code -> room
const devices = new Map();                                  // installationId -> registered device
let nextDeviceNumber = 1;
const DEVICE_OFFLINE_MS = 75 * 1000;
const fails = new Map();                                    // ip -> [timestamps of wrong codes]
const PUBLIC_DIR = path.join(__dirname, 'public');
const STATIC = { '/': ['index.html', 'text/html; charset=utf-8'], '/index.html': ['index.html', 'text/html; charset=utf-8'], '/app.js': ['app.js', 'text/javascript; charset=utf-8'], '/style.css': ['style.css', 'text/css; charset=utf-8'] };

const rnd = (n) => Array.from(crypto.randomBytes(n), (b) => ALPH[b % 32]).join('');
const tokenEq = (a, b) => { const x = Buffer.from(String(a)), y = Buffer.from(String(b)); return x.length === y.length && crypto.timingSafeEqual(x, y); };

function newSide() { return { token: crypto.randomBytes(16).toString('hex'), q: [], waiter: null }; }
function flush(side) {
  if (side.waiter && side.q.length) {
    const { res, timer } = side.waiter; clearTimeout(timer); side.waiter = null;
    const msgs = side.q.splice(0); send(res, 200, { msgs });
  }
}
function push(side, msg) { if (side.q.length < 200) side.q.push(msg); flush(side); }
function send(res, status, obj) { res.writeHead(status, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(obj)); }
function ip(req) { return (req.headers['x-forwarded-for'] || req.socket.remoteAddress || '').split(',')[0].trim(); }
function readBody(req) {
  return new Promise((resolve, reject) => {
    let size = 0; const chunks = [];
    req.on('data', (c) => { size += c.length; if (size > 65536) { reject(new Error('too big')); req.destroy(); } else chunks.push(c); });
    req.on('end', () => { try { const t = Buffer.concat(chunks).toString() || '{}'; resolve(JSON.parse(t)); } catch (e) { reject(e); } });
  });
}
function iceServers() {
  const list = [{ urls: (process.env.STUN_URLS || 'stun:stun.l.google.com:19302').split(',') }];
  const turn = (process.env.TURN_URLS || '').split(',').filter(Boolean);
  if (turn.length && process.env.TURN_SECRET) {            // coturn "use-auth-secret": short-lived credentials
    const username = `${Math.floor(Date.now() / 1000) + 86400}:ghostlink`;
    const credential = crypto.createHmac('sha1', process.env.TURN_SECRET).update(username).digest('base64');
    list.push({ urls: turn, username, credential });
  } else if (turn.length && process.env.TURN_USER) {
    list.push({ urls: turn, username: process.env.TURN_USER, credential: process.env.TURN_PASS || '' });
  }
  return list;
}
function who(room, token) {
  if (room.host && tokenEq(room.host.token, token)) return 'host';
  if (room.viewer && tokenEq(room.viewer.token, token)) return 'viewer';
  return null;
}

const server = http.createServer(async (req, res) => {
  try {
    const url = new URL(req.url, 'http://x');
    const parts = url.pathname.split('/').filter(Boolean);                 // e.g. ['room', CODE, 'poll']
    if (req.method === 'GET' && STATIC[url.pathname]) {
      const [file, type] = STATIC[url.pathname];
      const body = fs.readFileSync(path.join(PUBLIC_DIR, file));
      res.writeHead(200, { 'Content-Type': type, 'Cache-Control': 'no-cache', 'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'no-referrer', 'Content-Security-Policy': "default-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self'; media-src 'self' blob:; object-src 'none'; base-uri 'none'; frame-ancestors 'none'" });
      return res.end(body);
    }
    if (req.method === 'GET' && url.pathname === '/health') return send(res, 200, { ok: true, rooms: rooms.size, devices: devices.size });

    // Device directory: registration/heartbeat only. It does not grant screen or control access.
    if (req.method === 'GET' && url.pathname === '/api/devices') {
      const now = Date.now();
      const list = [...devices.values()].sort((a, b) => a.number - b.number).map(d => ({
        name: d.name, online: now - d.lastSeen <= DEVICE_OFFLINE_MS,
        lastSeen: d.lastSeen
      }));
      return send(res, 200, { devices: list });
    }
    if (req.method === 'POST' && url.pathname === '/api/devices/register') {
      const body = await readBody(req);
      const id = String(body.installationId || '').trim();
      if (!/^[a-f0-9-]{16,64}$/i.test(id)) return send(res, 400, { error: 'invalid installation id' });
      let d = devices.get(id);
      const supplied = req.headers['x-device-token'] || '';
      if (d && !tokenEq(d.token, supplied)) return send(res, 403, { error: 'device registration token required' });
      if (!d) {
        d = { id, number: nextDeviceNumber++, name: `Device ${nextDeviceNumber - 1}`, token: crypto.randomBytes(24).toString('hex'), lastSeen: Date.now() };
        devices.set(id, d);
      }
      d.lastSeen = Date.now();
      return send(res, 200, { id: d.id, name: d.name, token: d.token, online: true });
    }
    const heartbeatMatch = url.pathname.match(/^\/api\/devices\/([a-f0-9-]{16,64})\/heartbeat$/i);
    if (req.method === 'POST' && heartbeatMatch) {
      const d = devices.get(heartbeatMatch[1]);
      if (!d || !tokenEq(d.token, req.headers['x-device-token'] || '')) return send(res, 403, { error: 'device authorization failed' });
      d.lastSeen = Date.now();
      return send(res, 200, { ok: true, online: true });
    }
    if (req.method === 'GET' && url.pathname === '/ice') return send(res, 200, { iceServers: iceServers() });

    if (req.method === 'POST' && url.pathname === '/room') {
      let code; do { code = rnd(9); } while (rooms.has(code));
      const room = { host: newSide(), viewer: null, last: Date.now() };
      rooms.set(code, room);
      return send(res, 200, { code, token: room.host.token });
    }
    if (parts[0] !== 'room' || parts.length < 2) return send(res, 404, { error: 'not found' });
    const code = parts[1].toUpperCase();

    if (req.method === 'POST' && parts[2] === 'join') {
      const addr = ip(req), now = Date.now();
      const recent = (fails.get(addr) || []).filter((t) => now - t < 10 * 60 * 1000);
      if (recent.length >= 20) return send(res, 429, { error: 'too many wrong codes, wait a few minutes' });
      const room = rooms.get(code);
      if (!room) { recent.push(now); fails.set(addr, recent); return send(res, 404, { error: 'unknown code' }); }
      if (room.viewer && now - (room.viewer.lastSeen || room.last) <= 45 * 1000) return send(res, 409, { error: 'someone is already viewing' });
      if (room.viewer) room.viewer = null;
      room.viewer = newSide(); room.viewer.lastSeen = now; room.last = now;
      push(room.host, { type: 'peer-joined' });
      return send(res, 200, { token: room.viewer.token });
    }

    const room = rooms.get(code);
    const token = req.headers['x-token'] || '';
    const me = room && who(room, token);
    if (!room || !me) return send(res, 403, { error: 'forbidden' });
    room.last = Date.now();
    room[me].lastSeen = room.last;
    const other = me === 'host' ? room.viewer : room.host;

    if (req.method === 'POST' && parts[2] === 'send') {
      const msg = await readBody(req);
      if (other) push(other, msg);
      return send(res, 200, { ok: true });
    }
    if (req.method === 'GET' && parts[2] === 'poll') {
      const side = room[me];
      const wait = Math.min(25, Math.max(1, Number(url.searchParams.get('wait')) || 20)) * 1000;
      if (side.q.length) return send(res, 200, { msgs: side.q.splice(0) });
      if (side.waiter) { clearTimeout(side.waiter.timer); send(side.waiter.res, 200, { msgs: [] }); }
      const timer = setTimeout(() => { side.waiter = null; send(res, 200, { msgs: [] }); }, wait);
      side.waiter = { res, timer };
      req.on('close', () => { if (side.waiter && side.waiter.res === res) { clearTimeout(timer); side.waiter = null; } });
      return;
    }
    if (req.method === 'DELETE') {
      if (me === 'host') { if (room.viewer) push(room.viewer, { type: 'bye' }); rooms.delete(code); }
      else { push(room.host, { type: 'bye' }); room.viewer = null; }
      return send(res, 200, { ok: true });
    }
    return send(res, 404, { error: 'not found' });
  } catch (e) {
    return send(res, 400, { error: String(e.message || e) });
  }
});

setInterval(() => {
  const now = Date.now();
  for (const [code, room] of rooms) if (now - room.last > ROOM_TTL_MS) rooms.delete(code);
  for (const [addr, list] of fails) { const keep = list.filter((t) => now - t < 600000); keep.length ? fails.set(addr, keep) : fails.delete(addr); }
}, 60000).unref();

if (require.main === module) server.listen(PORT, () => console.log(`GhostLink signaling on :${PORT}`));
module.exports = server;
