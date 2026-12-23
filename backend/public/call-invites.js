const inviteDialog=find('inviteDialog');
let inviteUsers=[];
find('closeInvite').onclick=()=>inviteDialog.close();
find('inviteSearch').oninput=renderInviteUsers;
find('inviteBtn').onclick=()=>{
  if(!call || closed || !socket.connected) return;
  inviteUsers=[];
  find('inviteHint').textContent='Mời thành viên vào cuộc gọi nhóm.';
  find('inviteStatus').textContent='Đang tải danh sách…';
  find('inviteSearch').value='';
  renderInviteUsers();
  inviteDialog.showModal();
  socket.timeout(8000).emit('call:candidates',{callId:call.id},(error,result)=>{
    if(error || !result?.success) find('inviteStatus').textContent=result?.error?.message || 'Không tải được danh sách.';
  });
};
socket.on('call:candidates',data=>{
  if(Number(data.callId)!==Number(call?.id) || !inviteDialog.open) return;
  inviteUsers=data.users || [];
  find('inviteStatus').textContent=inviteUsers.length?'':'Không còn thành viên có thể mời.';
  renderInviteUsers();
});
function renderInviteUsers() {
  const list=find('inviteList');
  list.replaceChildren();
  const query=find('inviteSearch').value.trim().toLocaleLowerCase();
  for(const user of inviteUsers.filter(u=>(u.displayName||'').toLocaleLowerCase().includes(query))) {
    const row=document.createElement('div');
    row.className='invite-row';
    const name=document.createElement('span');
    name.textContent=user.displayName;
    const button=document.createElement('button');
    button.type='button';button.textContent=user.invited?'Đã mời':'Mời';button.disabled=Boolean(user.invited);
    button.onclick=()=>{
      button.disabled=true;button.textContent='Đang mời…';
      socket.timeout(8000).emit('call:invite',{callId:call.id,targetUserId:user.id},(error,result)=>{
        if(error || !result?.success) {
          button.disabled=false;button.textContent='Thử lại';
          find('inviteStatus').textContent=result?.error?.message || 'Mất kết nối.';
        } else {
          user.invited=true;button.textContent='Đã mời';
          find('inviteStatus').textContent='Đã gửi lời mời cho '+user.displayName;
        }
      });
    };
    row.append(name,button);list.append(row);
  }
}
socket.on('call:updated',data=>{
  if(Number(data.call.id)!==Number(call?.id)) return;
  call=data.call;updateParticipants();
});
socket.on('disconnect',()=>{find('inviteBtn').disabled=true;inviteDialog.close();});
socket.on('call:ended',()=>inviteDialog.close());
find('endCallBtn').addEventListener('click',()=>inviteDialog.close());

function arrangeCallTiles() {
  const group=Boolean(call?.isGroup || peers.size>1);
  const stage=find('stage');
  stage.classList.toggle('group-call',group);
  const self=find('selfPreview');
  if(group) {
    if(self.parentNode!==tiles) tiles.prepend(self);
    self.hidden=false;
    self.classList.toggle('camera-off',!stream?.getVideoTracks().some(t=>t.enabled && t.readyState==='live'));
    for(const [id,peer] of peers) {
      if(!peer.tile) {
        peer.tile=document.createElement('figure');peer.tile.className='tile';
        const caption=document.createElement('figcaption');
        caption.textContent=call.participants?.find(p=>Number(p.userId)===id)?.displayName || 'Thành viên';
        peer.tile.append(caption);tiles.append(peer.tile);
      }
      const noCamera=!peer.remoteVideo || peer.cameraEnabled===false || peer.remoteVideo.readyState<2 || peer.remoteVideo.srcObject?.getVideoTracks()[0]?.muted;
      peer.tile.hidden=false;peer.tile.classList.toggle('camera-off',noCamera);
    }
    const count=peers.size+1;
    const columns=count<=2 ? (stage.clientWidth>stage.clientHeight?2:1) : count<=4?2:stage.clientWidth>stage.clientHeight?3:2;
    tiles.style.gridTemplateColumns='repeat('+columns+', minmax(0, 1fr))';
    tiles.style.gridTemplateRows='repeat('+Math.ceil(count/columns)+', minmax(0, 1fr))';
  } else {
    if(self.parentNode===tiles) stage.append(self);
    tiles.style.gridTemplateColumns='';tiles.style.gridTemplateRows='';
  }
  window.decorateCallTiles?.();
}
new ResizeObserver(()=>{if(call && !closed) updateParticipants();}).observe(find('stage'));
