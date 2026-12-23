const params = new URLSearchParams(location.search);
const videoCall = params.get('type') === 'VIDEO';
const incoming = params.get('isIncoming') === 'true';
const peerName = params.get('peerName') || 'Bạn bè';
const find = id => document.getElementById(id);
const status = find('callStatusText');
const tiles = find('tiles');
const peers = new Map();
const socket = io({ autoConnect: false });

let call = params.get('callId') ? { id: Number(params.get('callId')) } : null;
let stream;
let starting = false;
let closed = false;
let accepted = false;
let timer;
let callStartedAt = 0;
let callSummarySent = false;
let authToken = '';
let cameraFacingMode = 'user';
let videoFilter = 'none';
let changingCamera = false;
let turnServers = [];
let transportPolicy = 'all';
const stunServers = [{ urls: ['stun:stun.l.google.com:19302', 'stun:stun1.l.google.com:19302'] }];
let announcedName = peerName;

find('peerName').textContent = peerName;
const filterPicker = find('videoFilter');
const allowedFilters = new Set([...filterPicker.options].map(option => option.value));
const sanitizeFilter = value => (allowedFilters.has(value) ? value : 'none');

function syncLocalFilter() {
  find('localVideo').style.filter = videoFilter;
}

function sendFilterToPeer(id) {
  if (peers.has(Number(id))) {
    send(id, { type: 'video-filter', filter: videoFilter });
  }
}

filterPicker.onchange = () => {
  videoFilter = sanitizeFilter(filterPicker.value);
  syncLocalFilter();
  for (const id of peers.keys()) {
    sendFilterToPeer(id);
  }
};
find('peerAvatar').textContent = initials(peerName);
find('incomingControls').hidden = !incoming;
find('activeControls').hidden = incoming;

function initials(name) {
  return [...name.trim()][0]?.toLocaleUpperCase() || '?';
}

function connect(token) {
  if (!token) {
    status.textContent = 'Hãy đăng nhập để gọi';
    return;
  }
  authToken = token;
  socket.auth = { token };
  socket.connect();
}
if (window.AndroidBridge) {
  window.startAndroidCall = token => {
    delete window.startAndroidCall;
    connect(token);
  };
} else {
  connect(localStorage.getItem('zolo_web_token'));
}

socket.on('connect', async () => {
  if (closed) return;
  if (call && accepted) {
    socket.emit('call:accept', { callId: call.id });
  } else if (incoming) {
    status.textContent = 'Cuộc gọi đến';
    find('waitingText').textContent = 'Mời bạn tham gia';
    socket.emit('call:ringing', { callId: call.id });
  } else if (!starting) {
    starting = true;
    try {
      if (!await openMedia()) return;
      if (!socket.connected) throw new Error('Mất kết nối với máy chủ');
    socket.emit(params.get('room')==='true' ? 'call:room-join' : 'call:initiate', {
        conversationId: Number(params.get('convId')) || null,
        targetUserId: Number(params.get('targetUserId')) || null,
        type: videoCall ? 'VIDEO' : 'AUDIO',
      });
      status.textContent = 'Đang gọi…';
    } catch (error) { showError(error); }
  }
});

socket.on('disconnect', () => {
  if (closed) return;
  for (const id of peers.keys()) dropPeer(id);
  status.textContent = 'Đang kết nối lại…';
});
socket.on('connect_error', () => {
  status.textContent = 'Không thể kết nối với máy chủ cuộc gọi';
});
socket.on('call:error', error => showError(error));
socket.on('call:ringing', ({ callId }) => {
  if (Number(call?.id) === Number(callId) && !peers.size && !timer && call.status !== 'ACTIVE') {
    status.textContent = 'Đang đổ chuông…';
    find('waitingText').textContent = 'Đang chờ người nhận';
  }
});
socket.on('call:ready', ({ call: active, iceServers = [], iceTransportPolicy }) => {
  turnServers = iceServers;
  transportPolicy = turnServers.length && iceTransportPolicy === 'relay' ? 'relay' : 'all';
  call = active;
  accepted = true;
  window.AndroidBridge?.callStarted?.();
  find("inviteBtn").disabled = !call.isGroup;
  if (call.status === 'ACTIVE' && !timer) showConnectingMedia();
  if (call.isGroup) {
    announcedName = call.groupName || (params.get('room') === 'true' ? peerName : 'Cuộc gọi nhóm') || 'Cuộc gọi nhóm';
    find('peerName').textContent = announcedName;
    find('peerAvatar').textContent = initials(announcedName);
    find('waitingText').textContent = 'Đang chờ thành viên tham gia';
  }
  updateParticipants();
});
socket.on('call:peer-joined', async ({ call: active, userId }) => {
  if (call?.id !== active.id || !stream || closed) return;
  call = active;
  if (!timer) showConnectingMedia();
  const peer = getPeer(userId);
  peer.offerer = true;
  await sendOffer(userId, peer);
});

async function sendOffer(userId, peer, restart = false) {
  const connection = peer.connection;
  if (connection.signalingState !== 'stable' || peer.makingOffer) return false;
  peer.makingOffer = true;
  try {
    peer.video ??= connection.addTransceiver(window.currentOutgoingVideo?.() ?? stream.getVideoTracks()[0] ?? 'video', { direction: 'sendrecv' });
    await connection.setLocalDescription(await connection.createOffer({ iceRestart: restart }));
    send(userId, connection.localDescription);
    sendFilterToPeer(userId);
    return true;
  } catch (error) {
    showPeerError(error);
    return false;
  } finally {
    peer.makingOffer = false;
  }
}

let wasDeclined = false;
socket.on('call:peer-left', ({ userId }) => dropPeer(userId));
socket.on('call:declined', ({ callId }) => {
  if (call?.id === Number(callId)) {
    wasDeclined = true;
    finish('Cuộc gọi đã bị từ chối');
  }
});
socket.on('call:ended', ({ call: ended }) => {
  if (call?.id === ended?.id) finish('Cuộc gọi đã kết thúc');
});

socket.on('call:signal', ({ callId, senderId, signal }) => {
  if (call?.id !== callId || !stream || closed) return;
  const peer = getPeer(senderId);
  peer.signals = peer.signals.then(async () => {
    const connection = peer.connection;
    if (connection.signalingState === 'closed') return;
    if (signal.type === 'camera-state' && typeof signal.enabled === 'boolean') {
      peer.cameraEnabled = signal.enabled;
      if (peer.tile) {
        const video = peer.remoteVideo;
        peer.tile.hidden = !signal.enabled || !video || video.srcObject.getVideoTracks()[0]?.muted
          || video?.readyState < HTMLMediaElement.HAVE_CURRENT_DATA;
        updateParticipants();
      }
      return;
    }
    if (signal.type === 'video-filter') {
      peer.videoFilter = sanitizeFilter(signal.filter);
      if (peer.remoteVideo) {
        peer.remoteVideo.style.filter = peer.videoFilter;
      }
      return;
    }
    if (signal.type === 'ice-restart-request' && peer.offerer) {
      retryIce(senderId, peer);
      return;
    }
    if (signal.type === 'candidate' && signal.candidate) {
      if (matchesRemoteIce(connection, signal.candidate)) await addCandidate(connection, signal.candidate);
      else if (peer.candidates.length < 128) peer.candidates.push(signal.candidate);
      return;
    }
    if (!['offer', 'answer'].includes(signal.type)) return;
    await connection.setRemoteDescription(signal);
    for (const candidate of peer.candidates.splice(0)) {
      if (matchesRemoteIce(connection, candidate)) await addCandidate(connection, candidate);
    }
    if (signal.type === 'offer') {
      // Use the transceiver associated with the remote offer when answering.
      peer.video = connection.getTransceivers().find(item => item.mid !== null && item.receiver.track.kind === 'video');
      if (peer.video) {
        peer.video.direction = 'sendrecv';
        await peer.video.sender.replaceTrack(window.currentOutgoingVideo?.() ?? stream.getVideoTracks()[0] ?? null);
      }
      await connection.setLocalDescription(await connection.createAnswer());
      send(senderId, connection.localDescription);
      sendFilterToPeer(senderId);
    }
  }).catch(showPeerError);
});

function matchesRemoteIce(connection, candidate) {
  const description = connection.remoteDescription;
  if (!description) return false;
  const fragment = candidate.usernameFragment;
  return !fragment || description.sdp.split(/\r?\n/).includes('a=ice-ufrag:' + fragment);
}

async function addCandidate(connection, candidate) {
  try { await connection.addIceCandidate(candidate); }
  catch (error) {
    // A stale or unsupported candidate must not prevent answering an SDP offer.
    console.warn('WebRTC candidate skipped:', error.name);
  }
}

function retryIce(id, peer) {
  if (peer.retryWatchdog || closed) return;
  status.textContent = 'Đang thử lại đường truyền âm thanh và video…';
  peer.retryWatchdog = setTimeout(() => {
    peer.retryWatchdog = null;
    if (peer.connection.connectionState === 'connected') return;
    dropPeer(id);
    if (peers.size) return;
    stopTimer();
    status.textContent = 'Không thiết lập được đường truyền âm thanh hoặc video';
    find('waitingText').textContent = 'Đã thử kết nối lại nhưng chưa nhận được luồng từ bên kia';
  }, 24000);
  if (!peer.offerer) {
    send(id, { type: 'ice-restart-request' });
    return;
  }
  sendOffer(id, peer, true);
}

function send(userId, signal) {
  if (call && socket.connected && !closed) {
    socket.emit('call:signal', { callId: call.id, signalingRoomId: call.signalingRoomId, targetUserId: userId, signal });
  }
}

async function openMedia() {
  if (!navigator.mediaDevices?.getUserMedia) throw new Error('Camera và micro cần kết nối HTTPS');
  const captured = await navigator.mediaDevices.getUserMedia({
    audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true },
    video: videoCall ? { facingMode: 'user', width: { ideal: 640 }, height: { ideal: 480 } } : false,
  });
  if (!captured.getAudioTracks().some(track => track.readyState === 'live')) {
    captured.getTracks().forEach(track => track.stop());
    throw new Error('Micro không cung cấp âm thanh cho cuộc gọi');
  }
  if (closed) {
    captured.getTracks().forEach(track => track.stop());
    return false;
  }
  stream = captured;
  cameraFacingMode = 'user';
  updateCameraButton();
  find('toggleCamBtn').disabled = false;
  find('flipCameraBtn').disabled = !stream.getVideoTracks().length;
  find('toggleMicBtn').disabled = false;
  return true;
}

function getPeer(id) {
  id = Number(id);
  if (peers.has(id)) return peers.get(id);
  const connection = new RTCPeerConnection({
    iceServers: transportPolicy === 'relay' ? turnServers : [...stunServers, ...turnServers],
    iceTransportPolicy: transportPolicy,
  });
  const microphone = stream.getAudioTracks()[0];
  connection.addTrack(microphone, stream);
  const peer = { connection, candidates: [], signals: Promise.resolve() };
  peers.set(id, peer);
  connection.onicecandidate = ({ candidate }) => { if (candidate) send(id, { type: 'candidate', candidate }); };
  connection.onconnectionstatechange = () => {
    if (connection.connectionState === 'connected') {
      clearTimeout(peer.retryWatchdog);
      peer.retryWatchdog = null;
      sendFilterToPeer(id);
      updateParticipants();
      if (peer.audio && !peer.audio.paused) startTimer();
    }
    if (connection.connectionState === 'disconnected' && ![...peers.values()].some(item =>
      item.connection.connectionState === 'connected')) {
      stopTimer();
      status.textContent = 'Đang kết nối lại âm thanh và video…';
    }
    if (connection.connectionState === 'failed') retryIce(id, peer);
  };
  connection.ontrack = ({ track }) => {
    if (track.kind === 'audio' && peer.audio?.srcObject?.getAudioTracks()[0] === track) return;
    if (track.kind === 'audio') removePeerAudio(peer);
    const media = document.createElement(track.kind === 'video' ? 'video' : 'audio');
    media.autoplay = true;
    media.playsInline = true;
    if (track.kind === 'video') {
      media.style.filter = peer.videoFilter || 'none';
    }
    media.srcObject = new MediaStream([track]);
    if (track.kind === 'audio') {
      media.muted = false;
      media.volume = 1;
      peer.audio = media;
      document.body.append(media);
      media.onplaying = () => {
        delete media.dataset.needsTap;
        updateSoundButton();
        startTimer();
      };
      playAudio(media);
      return;
    }

    peer.remoteVideo = media;
    media.muted = true;
    peer.tile?.remove();
    const tile = document.createElement('figure');
    tile.className = 'tile';
    tile.hidden = true;
    const label = document.createElement('figcaption');
    label.textContent = call.participants?.find(p => Number(p.userId) === id)?.displayName || announcedName;
    tile.append(media, label);
    tiles.append(tile);
    peer.tile = tile;
    media.onplaying = () => {
      tile.hidden = track.muted || peer.cameraEnabled === false;
      updateParticipants();
      if (!tile.hidden) startTimer();
    };
    track.onmute = () => {
      tile.hidden = true;
      updateParticipants();
    };
    track.onunmute = () => {
      if (peer.cameraEnabled !== false && media.readyState >= HTMLMediaElement.HAVE_CURRENT_DATA) {
        tile.hidden = false;
        updateParticipants();
      }
      media.play().catch(showPeerError);
    };
    media.play().catch(showPeerError);
  };
  return peer;
}

function dropPeer(id) {
  const peer = peers.get(Number(id));
  if (!peer) return;
  peers.delete(Number(id));
  clearTimeout(peer.retryWatchdog);
  peer.connection.onconnectionstatechange = null;
  peer.connection.close();
  removePeerAudio(peer);
  peer.tile?.remove();
  updateSoundButton();
  updateParticipants();
  if (!peers.size) stopTimer();
}

function removePeerAudio(peer) {
  if (!peer.audio) return;
  peer.audio.pause();
  peer.audio.srcObject = null;
  peer.audio.remove();
  peer.audio = null;
}

function updateParticipants() {
  if(typeof arrangeCallTiles === 'function') arrangeCallTiles();
  const visible = tiles.querySelectorAll(".tile:not([hidden]), .self-preview:not([hidden])").length;
  tiles.hidden = !visible;
  find('waiting').hidden = Boolean(visible);
  const connected = [...peers.values()].filter(peer => peer.connection.connectionState === 'connected').length;
  if (call?.isGroup) status.textContent = connected ? `${connected + 1} người trong cuộc gọi` : 'Đang chờ thành viên…';
  else if (connected) status.textContent = 'Đã kết nối';
  if (connected) find('waitingText').textContent = 'Camera bên kia chưa bật hoặc chưa có hình';
}

function showConnectingMedia() {
  status.textContent = 'Đang kết nối âm thanh và video…';
  find('waitingText').textContent = 'Người kia đã tham gia';
}

function startTimer() {
  if (timer) return;
  if (!callStartedAt) callStartedAt = Date.now();
  updateParticipants();
  const clock = find('timer');
  clock.hidden = false;
  timer = setInterval(() => {
    const seconds = Math.floor((Date.now() - callStartedAt) / 1000);
    clock.textContent = `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
  }, 1000);
  clock.textContent = '0:00';
}

function showError(error) {
  status.textContent = error?.message || 'Không thể thực hiện cuộc gọi';
  find('incomingControls').hidden = true;
  find('activeControls').hidden = false;
}
function showPeerError(error) { console.warn('WebRTC:', error); }

async function leave(decline) {
  if (closed) return;
  if (decline) wasDeclined = true;
  if (call && socket.connected) {
    await new Promise(resolve => socket.timeout(1500).emit(decline ? 'call:decline' : 'call:end', { callId: call.id }, resolve));
  }
  finish('Bạn đã rời cuộc gọi');
}

function formatCallDuration(milliseconds) {
  const seconds = Math.max(0, Math.floor(milliseconds / 1000));
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
}

function sendCallSummary() {
  // The initiator writes one summary message; it is then delivered to both
  // participants through the normal chat stream, avoiding duplicate entries.
  if (callSummarySent || incoming || !authToken) return Promise.resolve();
  const conversationId = Number(params.get('convId'));
  if (!conversationId) return Promise.resolve();
  callSummarySent = true;
  const started = new Date(callStartedAt || Date.now());
  const type = videoCall ? 'video' : 'thoại';
  const startedText = started.toLocaleString('vi-VN', {
    day: '2-digit', month: '2-digit', year: 'numeric',
    hour: '2-digit', minute: '2-digit'
  });
  const outcome = callStartedAt
    ? `Thời lượng ${formatCallDuration(Date.now() - callStartedAt)}`
    : (wasDeclined ? 'Đã bị từ chối' : 'Không có phản hồi');
  const content = `Cuộc gọi ${type} · Bắt đầu ${startedText} · ${outcome}`;
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 2500);
  return fetch(`/api/v1/conversations/${conversationId}/messages`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${authToken}` },
    body: JSON.stringify({
      content,
      type: 'TEXT',
      clientMessageId: `call-summary-${call?.id || Date.now()}-${Math.random().toString(36).slice(2)}`
    }),
    signal: controller.signal,
    credentials: 'same-origin'
  }).catch(error => console.warn('Không lưu được tóm tắt cuộc gọi:', error))
    .finally(() => clearTimeout(timeout));
}

function finish(message) {
  if (closed) return;
  closed = true;
  window.cleanupCallTools?.();
  const summary = sendCallSummary();
  clearInterval(timer);
  stream?.getTracks().forEach(track => track.stop());
  for (const id of peers.keys()) dropPeer(id);
  socket.disconnect();
  status.textContent = message;
  summary.finally(() => {
    if (window.AndroidBridge) window.AndroidBridge.finishCall();
    else if (window.opener) window.close();
    else location.assign('/web/');
  });
}

function toggle(track, button) {
  if (!track) return;
  track.enabled = !track.enabled;
  button.setAttribute('aria-pressed', String(!track.enabled));
}

find('acceptCallBtn').onclick = async () => {
  find('incomingControls').hidden = true;
  find('activeControls').hidden = false;
  status.textContent = 'Đang tham gia…';
  try {
    if (!await openMedia()) return;
    if (!socket.connected) throw new Error('Mất kết nối với máy chủ');
    socket.emit('call:accept', { callId: call.id });
  } catch (error) { showError(error); }
};
find('declineCallBtn').onclick = () => leave(true);
find('endCallBtn').onclick = () => leave(incoming && !accepted);
find('toggleMicBtn').onclick = event => toggle(stream?.getAudioTracks()[0], event.currentTarget);
function updateCameraButton() {
  const enabled = Boolean(stream?.getVideoTracks()[0]);
  const localVideo = find('localVideo');
  find('toggleCamBtn').setAttribute('aria-pressed', String(enabled));
  find('cameraLabel').textContent = enabled ? 'Tắt camera' : 'Bật video';
  localVideo.srcObject = enabled ? stream : null;
  localVideo.classList.toggle('back-camera', enabled && cameraFacingMode === 'environment');
  syncLocalFilter();
  find('selfPreview').hidden = !enabled;
  find('flipCameraBtn').disabled = !enabled;
  if(call && !closed) updateParticipants();
}

const waitMs = ms => new Promise(resolve => setTimeout(resolve, ms));

function pickTargetVideoDevice(devices, targetFacing, excludeDeviceId) {
  const cameras = devices.filter(device => device.kind === 'videoinput');
  const others = cameras.filter(device => !excludeDeviceId || device.deviceId !== excludeDeviceId);
  if (!others.length) return null;

  const isBackLabel = label => /\b(back|rear|environment|camera\s*0|camera2\s*0)\b/i.test(label);
  const isFrontLabel = label => /\b(front|user|selfie|camera\s*1|camera2\s*1)\b/i.test(label);
  const isSecondaryLens = label => /\b(wide|ultra|macro|tele|depth|ir|bokeh)\b/i.test(label);

  if (targetFacing === 'environment') {
    return others.find(d => isBackLabel(d.label) && !isSecondaryLens(d.label))
      || others.find(d => isBackLabel(d.label))
      || others.find(d => !isFrontLabel(d.label) && !isSecondaryLens(d.label))
      || others[0];
  }
  return others.find(d => isFrontLabel(d.label) && !isSecondaryLens(d.label))
    || others.find(d => isFrontLabel(d.label))
    || others.find(d => !isBackLabel(d.label))
    || others[0];
}

let cameraPermissionResolve;
window.onCallCameraPermission = granted => {
  if (cameraPermissionResolve) {
    cameraPermissionResolve(granted);
    cameraPermissionResolve = null;
  }
};
async function ensureCallCameraPermission() {
  if (!window.AndroidBridge?.requestCallCamera) return;
  const granted = await new Promise(resolve => {
    const timeout = setTimeout(()=>{cameraPermissionResolve=null;resolve(false);}, 90000);
    cameraPermissionResolve = value => {clearTimeout(timeout);resolve(value);};
    window.AndroidBridge.requestCallCamera();
  });
  if (!granted) throw new DOMException('Chưa cấp quyền camera trên thiết bị','NotAllowedError');
}

async function acquireVideoTrack(facingMode, targetDeviceId = null) {
  const attempts = [];
  if (targetDeviceId) {
    attempts.push({ deviceId: { exact: targetDeviceId }, width: { ideal: 640 }, height: { ideal: 480 } });
    attempts.push({ deviceId: { exact: targetDeviceId } });
  }
  attempts.push({ facingMode: { exact: facingMode }, width: { ideal: 640 }, height: { ideal: 480 } });
  attempts.push({ facingMode: { ideal: facingMode }, width: { ideal: 640 }, height: { ideal: 480 } });
  attempts.push({ facingMode: { ideal: facingMode } });

  let lastError;
  for (const video of attempts) {
    try {
      const capture = await navigator.mediaDevices.getUserMedia({ video });
      const track = capture.getVideoTracks()[0];
      if (track) return track;
    } catch (error) {
      lastError = error;
      if (error.name === 'NotAllowedError') throw error;
      if (error.name === 'NotReadableError' || error.name === 'AbortError') {
        await waitMs(220);
      }
    }
  }
  throw lastError || new Error('Không tìm thấy camera');
}

function updateSoundButton() {
  find('enableSound').hidden = ![...peers.values()].some(peer => peer.audio?.dataset.needsTap);
}

function playAudio(media) {
  media.play().catch(() => {
    if (!media.isConnected) return;
    media.dataset.needsTap = 'true';
    updateSoundButton();
  });
}

function stopTimer() {
  clearInterval(timer);
  timer = undefined;
  find('timer').hidden = true;
  find('timer').textContent = '00:00';
}

find('enableSound').onclick = () => {
  for (const peer of peers.values()) if (peer.audio) playAudio(peer.audio);
};
find('toggleCamBtn').onclick = async () => {
  if (!stream || changingCamera || closed) return;
  changingCamera = true;
  const button = find('toggleCamBtn');
  button.disabled = true;
  let track = stream.getVideoTracks()[0];
  const enabling = !track;
  try {
    if (enabling) {
      await ensureCallCameraPermission();
      if (closed) return;
      track = await acquireVideoTrack(cameraFacingMode);
      if (closed) {
        track?.stop();
        return;
      }
      stream.addTrack(track);
    } else {
      stream.removeTrack(track);
      track.stop();
    }
    await Promise.all([...peers].map(async ([id, peer]) => {
      // A peer can leave while a camera permission dialog is open.
      try {
        peer.video ??= peer.connection.getTransceivers().find(item =>
          item.receiver.track.kind === 'video' && item.direction !== 'stopped');
        if (!peer.video && enabling) {
          peer.video = peer.connection.addTransceiver(track, {direction:'sendrecv'});
          if (peer.offerer) await sendOffer(id, peer);
          else send(id, {type:'ice-restart-request'});
        } else if (peer.video) {
          await peer.video.sender.replaceTrack(enabling ? track : null);
        }
        send(id, { type: 'camera-state', enabled: enabling });
      } catch (error) {
        if (peers.has(id)) showPeerError(error);
      }
    }));
    if (enabling) updateParticipants();
  } catch (error) {
    const cameraProblem = {
      NotAllowedError: 'Chưa cấp quyền camera trên thiết bị',
      NotReadableError: 'Camera đang bận hoặc không truy cập được',
      NotFoundError: 'Không tìm thấy camera',
    };
    status.textContent = cameraProblem[error.name] || error.message;
  } finally {
    changingCamera = false;
    button.disabled = false;
    updateCameraButton();
  }
};
find('flipCameraBtn').onclick = async () => {
  if (!stream || changingCamera || closed || !stream.getVideoTracks().length) return;
  changingCamera = true;
  const button = find('flipCameraBtn');
  button.disabled = true;
  const previous = stream.getVideoTracks()[0];
  const previousDeviceId = previous.getSettings?.().deviceId || null;
  const nextFacingMode = cameraFacingMode === 'environment' ? 'user' : 'environment';
  let stoppedPrevious = false;
  try {
    const devices = navigator.mediaDevices.enumerateDevices
      ? await navigator.mediaDevices.enumerateDevices() : [];
    const videoInputs = devices.filter(device => device.kind === 'videoinput');
    if (videoInputs.length === 1) {
      status.textContent = 'Thiết bị chỉ có 1 camera';
      return;
    }
    const targetDevice = pickTargetVideoDevice(devices, nextFacingMode, previousDeviceId);
    // Stop the active camera track first so Android Camera2 HAL devices that
    // cannot hold two open camera streams simultaneously allow switching.
    stream.removeTrack(previous);
    previous.stop();
    stoppedPrevious = true;
    await waitMs(120);

    const next = await acquireVideoTrack(nextFacingMode, targetDevice?.deviceId);
    if (closed) {
      next.stop();
      return;
    }
    stream.addTrack(next);
    const reportedFacing = next.getSettings?.().facingMode;
    cameraFacingMode = (reportedFacing === 'user' || reportedFacing === 'environment')
      ? reportedFacing : nextFacingMode;
    await Promise.all([...peers].map(async ([id, peer]) => {
      try {
        if (peer.video) await peer.video.sender.replaceTrack(next);
      } catch (error) {
        if (peers.has(id)) showPeerError(error);
      }
    }));
    updateParticipants();
  } catch (error) {
    if (stoppedPrevious && !closed) {
      try {
        const restored = await acquireVideoTrack(cameraFacingMode, previousDeviceId);
        if (!closed) {
          stream.addTrack(restored);
          await Promise.all([...peers].map(async ([id, peer]) => {
            try { if (peer.video) await peer.video.sender.replaceTrack(restored); }
            catch (e) { if (peers.has(id)) showPeerError(e); }
          }));
        } else {
          restored.stop();
        }
      } catch (_) {}
    }
    status.textContent = error.name === 'NotAllowedError'
      ? 'Chưa cấp quyền camera trên thiết bị' : (error.message || 'Không thể đổi camera');
  } finally {
    changingCamera = false;
    button.disabled = false;
    updateCameraButton();
  }
};
window.addEventListener('pagehide', () => {
  if (!closed && call && socket.connected) socket.emit('call:end', { callId: call.id });
});
window.endAndroidCall = () => leave(incoming && !accepted);
