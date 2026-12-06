// Run: node test.js   (starts the server on a random port and walks through a full pairing)
const server = require('./server');
const assert = require('assert');
server.listen(0, async () => {
  const base = `http://127.0.0.1:${server.address().port}`;
  const j = async (method, path, body, token) => {
    const r = await fetch(base + path, { method, headers: { 'Content-Type': 'application/json', ...(token ? { 'X-Token': token } : {}) }, body: body ? JSON.stringify(body) : undefined });
    return { status: r.status, body: await r.json() };
  };
  try {
    const page = await fetch(base + '/'); assert.equal(page.status, 200); assert((await page.text()).includes('GhostLink'));
    const script = await fetch(base + '/app.js'); assert.equal(script.status, 200); assert((await script.text()).includes('RTCPeerConnection'));
    const health = await j('GET', '/health'); assert.equal(health.body.ok, true);
    const installId = '12345678-1234-1234-1234-123456789abc';
    const registered = await j('POST', '/api/devices/register', { installationId: installId });
    assert.equal(registered.status, 200); assert.equal(registered.body.name, 'Device 1');
    const listed = await j('GET', '/api/devices'); assert.equal(listed.body.devices.length, 1); assert.equal(listed.body.devices[0].online, true);
    const hb = await fetch(base + `/api/devices/${installId}/heartbeat`, { method: 'POST', headers: { 'X-Device-Token': registered.body.token } });
    assert.equal(hb.status, 200);
    const ice = await j('GET', '/ice'); assert(ice.body.iceServers[0].urls.length);
    const host = (await j('POST', '/room', {})).body; assert.equal(host.code.length, 9);
    assert.equal((await j('POST', '/room/WRONG1234/join', {})).status, 404);
    const viewer = (await j('POST', `/room/${host.code.toLowerCase()}/join`, {})).body; assert(viewer.token);
    assert.equal((await j('POST', `/room/${host.code}/join`, {})).status, 409);
    // host receives peer-joined (poll started before and after join both work)
    assert.deepEqual((await j('GET', `/room/${host.code}/poll?wait=2`, null, host.token)).body.msgs, [{ type: 'peer-joined' }]);
    // long poll wakes up when a message arrives
    const pending = j('GET', `/room/${host.code}/poll?wait=10`, null, viewer.token);
    setTimeout(() => j('POST', `/room/${host.code}/send`, { type: 'offer', sdp: 'v=0' }, host.token), 200);
    assert.deepEqual((await pending).body.msgs, [{ type: 'offer', sdp: 'v=0' }]);
    await j('POST', `/room/${host.code}/send`, { type: 'answer', sdp: 'v=0' }, viewer.token);
    await j('POST', `/room/${host.code}/send`, { type: 'ice', candidate: 'c1' }, viewer.token);
    assert.equal((await j('GET', `/room/${host.code}/poll?wait=2`, null, host.token)).body.msgs.length, 2);
    assert.equal((await j('GET', `/room/${host.code}/poll?wait=1`, null, 'bad')).status, 403);
    assert.equal((await j('GET', `/room/${host.code}/poll?wait=1`, null, host.token)).body.msgs.length, 0);   // empty long poll times out
    await j('DELETE', `/room/${host.code}`, null, host.token);
    assert.deepEqual((await j('GET', `/room/${host.code}/poll?wait=1`, null, viewer.token)).status, 403);
    console.log('ALL SERVER TESTS PASSED');
  } catch (e) { console.error('TEST FAILED', e); process.exitCode = 1; }
  server.close(); setTimeout(() => process.exit(), 100);
});
