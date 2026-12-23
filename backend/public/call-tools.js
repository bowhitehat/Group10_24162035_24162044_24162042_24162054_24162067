const moreDialog=find('moreDialog');
for(const node of [find('inviteBtn'),find('flipCameraBtn'),find('videoFilter').closest('label')]) find('moreActions').append(node);
find('moreCall').onclick=()=>moreDialog.showModal();
find('closeMore').onclick=()=>moreDialog.close();
find('inviteBtn').addEventListener('click',()=>moreDialog.close());
find('minimizeCall').onclick=async()=>{
  if(window.AndroidBridge?.minimizeCall) window.AndroidBridge.minimizeCall();
  else {
    const video=[...peers.values()].find(p=>p.remoteVideo?.readyState>=2)?.remoteVideo;
    try {if(video?.requestPictureInPicture) await video.requestPictureInPicture(); else throw new Error();}
    catch {find('moreStatus').textContent='Thiết bị chưa hỗ trợ thu nhỏ video';moreDialog.showModal();}
  }
};
window.setCallPip=enabled=>{
  document.body.classList.toggle('call-pip',enabled);
  const viewport=document.querySelector('meta[name="viewport"]');
  if(viewport) viewport.content='width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no, viewport-fit=cover';
  requestAnimationFrame(()=>{ window.dispatchEvent(new Event('resize')); if(stream && !closed) updateParticipants(); });
  if(enabled) {moreDialog.close();find('inviteDialog').close();}
};
let pinnedPeer=null;
window.decorateCallTiles=()=>{
  if(pinnedPeer!==null && !peers.has(pinnedPeer)) pinnedPeer=null;
  for(const [id,peer] of peers) {
    const tile=peer.tile;if(!tile) continue;
    let pin=tile.querySelector('.pin-peer');
    if(!pin) {
      pin=document.createElement('button');pin.type='button';pin.className='pin-peer';
      pin.onclick=()=>{pinnedPeer=pinnedPeer===id?null:id;updateParticipants();};
      tile.append(pin);
    }
    pin.textContent=pinnedPeer===id?'Bỏ ghim':'Ghim';
    pin.setAttribute('aria-pressed',String(pinnedPeer===id));
    tile.classList.toggle('pinned',pinnedPeer===id);
    tile.classList.toggle('screen-locked',Boolean(peer.screenLocked));
    if(peer.screenLocked) tile.hidden=false;
  }
  tiles.classList.toggle('has-pin',pinnedPeer!==null);
};
socket.on('call:signal',({callId,senderId,signal})=>{
  if(Number(callId)!==Number(call?.id)) return;
  const peer=peers.get(Number(senderId));if(!peer) return;
  if(signal.type==='screen-locked') {
    peer.screenLocked=Boolean(signal.locked);
    if(peer.tile) peer.tile.hidden=false;
    updateParticipants();
  }
});
let phoneLocked=false, resumeCameraAfterUnlock=false;
window.currentOutgoingVideo=()=>stream?.getVideoTracks()[0] || null;
async function applyOutgoingVideo() {
  await Promise.all([...peers].map(async ([id,peer])=>{
    try {
      if(peer.video) await peer.video.sender.replaceTrack(window.currentOutgoingVideo());
      send(id,{type:'camera-state',enabled:Boolean(window.currentOutgoingVideo())});
    } catch(error) {showPeerError(error);}
  }));
}
window.setPhoneLocked=async locked=>{
  if(phoneLocked===locked)return;
  phoneLocked=locked;
  if(locked) {
    const tracks=stream?.getVideoTracks() || [];
    resumeCameraAfterUnlock=tracks.length>0;
    for(const track of tracks){stream.removeTrack(track);track.stop();}
    await applyOutgoingVideo();
  } else if(resumeCameraAfterUnlock && !closed) {
    resumeCameraAfterUnlock=false;
    try {
      const track=await acquireVideoTrack(cameraFacingMode);
      if(closed || phoneLocked){track.stop();return;}
      stream.addTrack(track);
      await applyOutgoingVideo();
    } catch(e) {showPeerError(e);}
  }
  for(const id of peers.keys()) send(id,{type:'screen-locked',locked});
  if(stream && !closed) updateCameraButton();
};
const lastStats=new Map();
let checkingStats=false, weakTicks=0, goodTicks=0;
const qualityTimer=setInterval(async()=>{
  if(closed){clearInterval(qualityTimer);return;}
  if(checkingStats || !accepted) return;
  checkingStats=true;
  let weak=!socket.connected || !navigator.onLine;
  try {
    for(const [id,peer] of peers) {
      if(['disconnected','failed'].includes(peer.connection.connectionState)) weak=true;
      const reports=await peer.connection.getStats();
      reports.forEach(report=>{
        if(report.type==='candidate-pair' && report.state==='succeeded' && report.currentRoundTripTime>.8) weak=true;
        if(report.type==='inbound-rtp') {
          const key=id+':'+report.id, old=lastStats.get(key);
          if(old) {
            const received=report.packetsReceived-old.received,lost=Math.max(0,report.packetsLost-old.lost);
            if(received+lost>20 && lost/(received+lost)>.08) weak=true;
          }
          if(report.jitter>.12) weak=true;
          lastStats.set(key,{received:report.packetsReceived,lost:report.packetsLost});
        }
      });
    }
    weakTicks=weak?weakTicks+1:0;goodTicks=weak?0:goodTicks+1;
    if(weakTicks>=2) find('networkWarning').hidden=false;
    if(goodTicks>=2) find('networkWarning').hidden=true;
    for(const key of lastStats.keys()) if(!peers.has(Number(key.split(':')[0]))) lastStats.delete(key);
  } catch(e) {showPeerError(e);} finally {checkingStats=false;}
},2500);
window.cleanupCallTools=()=>{clearInterval(qualityTimer);moreDialog.close();};
