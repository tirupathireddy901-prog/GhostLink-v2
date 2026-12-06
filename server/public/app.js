(() => {
  const $ = (id) => document.getElementById(id);
  const codeEl = $('code'), connectBtn = $('connect'), message = $('message');
  const state = $('state'), joinPanel = $('joinPanel'), viewerPanel = $('viewerPanel');
  const video = $('screen'), overlay = $('overlay');
  const deviceList = $('deviceList'), deviceMessage = $('deviceMessage');
  async function refreshDevices() {
    try {
      const r = await fetch('/api/devices', { cache: 'no-store' });
      if (!r.ok) throw new Error(`Server error ${r.status}`);
      const data = await r.json();
      deviceList.replaceChildren();
      const devices = data.devices || [];
      if (!devices.length) { deviceMessage.textContent = 'No phones registered yet. Open GhostLink on a phone and start the app.'; return; }
      deviceMessage.textContent = `${devices.length} registered device${devices.length === 1 ? '' : 's'}`;
      for (const d of devices) {
        const item = document.createElement('div'); item.className = 'device-item';
        const info = document.createElement('div');
        const name = document.createElement('strong'); name.textContent = d.name;
        const meta = document.createElement('small'); meta.textContent = d.online ? 'Online' : 'Offline';
        const dot = document.createElement('span'); dot.className = `device-dot ${d.online ? 'online' : 'offline'}`;
        info.append(name, meta); item.append(dot, info); deviceList.append(item);
      }
    } catch (e) { deviceMessage.textContent = `Could not load devices: ${e.message}`; }
  }
  $('refreshDevices').addEventListener('click', refreshDevices);
  refreshDevices(); setInterval(refreshDevices, 15000);
  let room = '', token = '', pc = null, dc = null, polling = false, closed = false;
  let pendingIce = [], remoteReady = false, pointer = null, downAt = 0;

  const setState = (s) => { state.textContent = s; };
  const api = async (path, method = 'GET', body = null) => {
    const res = await fetch(path, { method, headers: { ...(token ? {'X-Token': token} : {}), ...(body ? {'Content-Type':'application/json'} : {}) }, body: body ? JSON.stringify(body) : undefined });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || `Server error ${res.status}`);
    return data;
  };
  const sendSignal = (msg) => api(`/room/${room}/send`, 'POST', msg).catch((e) => { message.textContent = e.message; });
  const sendControl = (msg) => { if (dc && dc.readyState === 'open') dc.send(JSON.stringify(msg)); };

  async function addIce(candidate) {
    if (!pc || !candidate) return;
    if (remoteReady) await pc.addIceCandidate(candidate);
    else pendingIce.push(candidate);
  }
  async function flushIce() {
    remoteReady = true;
    for (const c of pendingIce) { try { await pc.addIceCandidate(c); } catch (_) {} }
    pendingIce = [];
  }
  async function handleSignal(m) {
    if (m.type === 'offer') {
      await pc.setRemoteDescription({type:'offer', sdp:m.sdp});
      await flushIce();
      const answer = await pc.createAnswer();
      await pc.setLocalDescription(answer);
      await sendSignal({type:'answer', sdp:answer.sdp});
      overlay.textContent = 'Connecting video…';
    } else if (m.type === 'ice') {
      await addIce({candidate:m.candidate, sdpMid:m.sdpMid, sdpMLineIndex:m.sdpMLineIndex});
    } else if (m.type === 'bye') {
      overlay.textContent = 'The phone stopped sharing.';
      cleanup(false);
    }
  }
  async function pollLoop() {
    polling = true;
    while (polling && !closed) {
      try {
        const data = await api(`/room/${room}/poll?wait=20`);
        for (const m of data.msgs || []) await handleSignal(m);
      } catch (e) {
        if (!polling) break;
        message.textContent = `Connection interrupted: ${e.message}`;
        await new Promise(r => setTimeout(r, 1200));
      }
    }
  }
  async function connect() {
    const c = codeEl.value.replace(/\s/g,'').toUpperCase();
    if (c.length !== 9) { message.textContent = 'Enter all 9 characters from the target phone.'; return; }
    connectBtn.disabled = true; message.textContent = 'Pairing…'; closed = false; room = c;
    try {
      const joined = await api(`/room/${room}/join`, 'POST', {});
      token = joined.token;
      const ice = await api('/ice');
      pc = new RTCPeerConnection({iceServers:ice.iceServers || []});
      pc.ontrack = (ev) => { video.srcObject = ev.streams[0]; overlay.classList.add('hidden'); };
      pc.onicecandidate = (ev) => { if (ev.candidate) sendSignal({type:'ice', candidate:ev.candidate.candidate, sdpMid:ev.candidate.sdpMid, sdpMLineIndex:ev.candidate.sdpMLineIndex}); };
      pc.oniceconnectionstatechange = () => {
        setState(pc.iceConnectionState);
        if (['failed','disconnected'].includes(pc.iceConnectionState)) overlay.classList.remove('hidden');
      };
      pc.ondatachannel = (ev) => { dc = ev.channel; dc.onopen = () => setState('Connected'); dc.onclose = () => setState('Control channel closed'); };
      joinPanel.classList.add('hidden'); viewerPanel.classList.remove('hidden');
      setState('Waiting for host'); message.textContent = 'Connected to the pairing server. Waiting for the target phone…';
      pollLoop();
    } catch (e) {
      message.textContent = e.message; cleanup(false);
    } finally { connectBtn.disabled = false; }
  }
  async function cleanup(notify = true) {
    polling = false; closed = true;
    if (notify && room && token) { try { await api(`/room/${room}`, 'DELETE'); } catch (_) {} }
    try { if (dc) dc.close(); } catch (_) {}
    try { if (pc) pc.close(); } catch (_) {}
    video.srcObject = null; pc = null; dc = null; token = ''; room = ''; pendingIce = []; remoteReady = false;
    viewerPanel.classList.add('hidden'); joinPanel.classList.remove('hidden'); overlay.classList.remove('hidden');
    overlay.textContent = 'Waiting for the phone\'s screen…'; setState('Not connected');
  }

  function pointNorm(ev) {
    const r = video.getBoundingClientRect();
    const vw = video.videoWidth, vh = video.videoHeight;
    if (!vw || !vh || !r.width || !r.height) return null;
    const scale = Math.min(r.width / vw, r.height / vh);
    const dw = vw * scale, dh = vh * scale;
    const x = (ev.clientX - r.left - (r.width - dw)/2) / dw;
    const y = (ev.clientY - r.top - (r.height - dh)/2) / dh;
    if (x < 0 || x > 1 || y < 0 || y > 1) return null;
    return {x,y};
  }
  video.addEventListener('pointerdown', (ev) => { const p = pointNorm(ev); if (!p) return; pointer = {p, x:ev.clientX, y:ev.clientY}; downAt = Date.now(); video.setPointerCapture(ev.pointerId); });
  video.addEventListener('pointerup', (ev) => {
    if (!pointer) return;
    const end = pointNorm(ev), start = pointer.p, dist = Math.hypot(ev.clientX-pointer.x, ev.clientY-pointer.y), dt = Date.now()-downAt;
    if (end) {
      if (dist < 12) sendControl({t:dt > 550 ? 'long' : 'tap', x:start.x, y:start.y});
      else sendControl({t:'swipe', x1:start.x, y1:start.y, x2:end.x, y2:end.y, ms:Math.max(80,Math.min(1500,dt))});
    }
    pointer = null;
  });
  video.addEventListener('pointercancel', () => pointer = null);
  document.querySelectorAll('[data-command]').forEach(b => b.addEventListener('click', () => sendControl({t:b.dataset.command})));
  connectBtn.addEventListener('click', connect);
  codeEl.addEventListener('input', () => { codeEl.value = codeEl.value.toUpperCase().replace(/[^A-HJ-NP-Z2-9]/g,'').slice(0,9); });
  $('disconnect').addEventListener('click', () => cleanup(true));
  window.addEventListener('beforeunload', () => {
    polling = false;
    if (room && token) { try { fetch(`/room/${room}`, { method: 'DELETE', headers: { 'X-Token': token }, keepalive: true }); } catch (_) {} }
    if (pc) pc.close();
  });
})();
