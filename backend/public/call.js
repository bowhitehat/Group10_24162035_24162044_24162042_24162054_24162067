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
filterPicker.onchange = () => {
  videoFilter = filterPicker.value;
  document.querySelectorAll('video').forEach(video => { video.style.filter = videoFilter; });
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
      socket.emit('call:initiate', {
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
  if (call.status === 'ACTIVE' && !timer) showConnectingMedia();
  if (call.isGroup) {
    announcedName = incoming ? 'Video nhóm UniSpace' : peerName;
    find('peerName').textContent = announcedName;
    find('waitingText').textContent = 'Đang chờ thành viên tham gia';
  }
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
    peer.video ??= connection.addTransceiver(stream.getVideoTracks()[0] ?? 'video', { direction: 'sendrecv' });
    await connection.setLocalDescription(await connection.createOffer({ iceRestart: restart }));
    send(userId, connection.localDescription);
    return true;
  } catch (error) {
    showPeerError(error);
    return false;
  } finally {
    peer.makingOffer = false;
  }
}

socket.on('call:peer-left', ({ userId }) => dropPeer(userId));
socket.on('call:declined', ({ callId }) => {
  if (call?.id === Number(callId)) finish('Cuộc gọi đã bị từ chối');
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
        peer.tile.hidden = !signal.enabled || video.srcObject.getVideoTracks()[0].muted
          || video.readyState < HTMLMediaElement.HAVE_CURRENT_DATA;
        updateParticipants();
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
        await peer.video.sender.replaceTrack(stream.getVideoTracks()[0] ?? null);
      }
      await connection.setLocalDescription(await connection.createAnswer());
      send(senderId, connection.localDescription);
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
    media.style.filter = videoFilter;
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
  const visible = tiles.querySelectorAll(".tile:not([hidden])").length;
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
  if (callSummarySent || incoming || !callStartedAt || !authToken) return Promise.resolve();
  const conversationId = Number(params.get('convId'));
  if (!conversationId) return Promise.resolve();
  callSummarySent = true;
  const started = new Date(callStartedAt);
  const type = videoCall ? 'video' : 'thoại';
  const startedText = started.toLocaleString('vi-VN', {
    day: '2-digit', month: '2-digit', year: 'numeric',
    hour: '2-digit', minute: '2-digit'
  });
  const content = `Cuộc gọi ${type} · Bắt đầu ${startedText} · Thời lượng ${formatCallDuration(Date.now() - callStartedAt)}`;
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
  find('toggleCamBtn').setAttribute('aria-pressed', String(enabled));
  find('cameraLabel').textContent = enabled ? 'Tắt camera' : 'Bật video';
  find('localVideo').srcObject = enabled ? stream : null;
  find('selfPreview').hidden = !enabled;
  find('flipCameraBtn').disabled = !enabled;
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
      const capture = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: 'user', width: { ideal: 640 }, height: { ideal: 480 } },
      });
      track = capture.getVideoTracks()[0];
      if (closed) {
        track?.stop();
        return;
      }
      if (!track) throw new Error('Không tìm thấy camera');
      stream.addTrack(track);
    } else {
      stream.removeTrack(track);
      track.stop();
    }
    await Promise.all([...peers].map(async ([id, peer]) => {
      // A peer can leave while a camera permission dialog is open.
      try {
        if (!peer.video) return;
        await peer.video.sender.replaceTrack(enabling ? track : null);
        send(id, { type: 'camera-state', enabled: enabling });
      } catch (error) {
        if (peers.has(id)) showPeerError(error);
      }
    }));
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
  const nextFacingMode = cameraFacingMode === 'environment' ? 'user' : 'environment';
  try {
    const capture = await navigator.mediaDevices.getUserMedia({
      video: { facingMode: { ideal: nextFacingMode }, width: { ideal: 640 }, height: { ideal: 480 } },
    });
    const next = capture.getVideoTracks()[0];
    if (!next) throw new Error('Không tìm thấy camera');
    stream.removeTrack(previous);
    previous.stop();
    stream.addTrack(next);
    cameraFacingMode = nextFacingMode;
    await Promise.all([...peers].map(async ([id, peer]) => {
      try {
        if (peer.video) await peer.video.sender.replaceTrack(next);
      } catch (error) {
        if (peers.has(id)) showPeerError(error);
      }
    }));
    updateCameraButton();
  } catch (error) {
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
