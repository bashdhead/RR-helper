/* RR VNC Android integration. Source distributed with the APK, MPL-2.0. */
import UI from './app/ui.js';
import KeyTable from './core/input/keysym.js';

let width = 0, height = 0, touchpad = true, active = null, cursorX = 0, cursorY = 0;
let overlay = null, cursor = null;
const bridge = window.RRNativeBridge;

window.rrNativeViewport = (w, h) => {
    width = w; height = h;
    if (UI.rfb) { UI.rfb.rrNativeViewport(w, h); UI.rfb.scaleViewport = true; UI.rfb.resizeSession = true; }
};
window.rrTouchpad = enabled => {
    touchpad = !!enabled;
    if (overlay) overlay.style.display = touchpad ? 'block' : 'none';
    if (cursor) cursor.style.display = touchpad ? 'block' : 'none';
    if (UI.rfb) UI.rfb.rrPointer(cursorX, cursorY, 0);
};
window.rrClick = mask => { if (UI.rfb) { UI.rfb.rrPointer(cursorX, cursorY, mask); UI.rfb.rrPointer(cursorX, cursorY, 0); } };
window.rrKeyboard = () => UI.toggleVirtualKeyboard();
window.rrArrow = direction => {
    if (!UI.rfb) return;
    const keys = {up:[KeyTable.XK_Up,'ArrowUp'],down:[KeyTable.XK_Down,'ArrowDown'],left:[KeyTable.XK_Left,'ArrowLeft'],right:[KeyTable.XK_Right,'ArrowRight']};
    const key = keys[direction]; if (!key) return;
    UI.sendKey(key[0],key[1],true); UI.sendKey(key[0],key[1],false);
};
window.rrShortcut = letter => {
    if (!UI.rfb || !['c','v','x'].includes(letter)) return;
    const key = letter === 'c' ? KeyTable.XK_c : letter === 'v' ? KeyTable.XK_v : KeyTable.XK_x;
    UI.sendKey(KeyTable.XK_Control_L,'ControlLeft',true);
    UI.sendKey(key,'Key'+letter.toUpperCase(),true); UI.sendKey(key,'Key'+letter.toUpperCase(),false);
    UI.sendKey(KeyTable.XK_Control_L,'ControlLeft',false);
};
window.rrDismissError = () => {
    const panel = document.getElementById('noVNC_fallback_error');
    const message = document.getElementById('noVNC_fallback_errormsg');
    if (panel) panel.classList.remove('noVNC_open');
    if (message) message.textContent = '';
};
function pad(rfb) {
    if (overlay) overlay.remove(); if (cursor) cursor.remove();
    const parent = document.getElementById('noVNC_container');
    overlay = document.createElement('div');overlay.id = 'rr_touchpad';
    Object.assign(overlay.style,{position:'absolute',inset:'0',zIndex:'2',touchAction:'none',display:touchpad?'block':'none'});
    cursor = document.createElement('div');
    cursor.innerHTML = '<svg width="20" height="27" viewBox="0 0 20 27"><path d="M2 2L2 21L7 16L11 25L15 23L11 15L19 15Z" fill="white" stroke="black" stroke-width="1.5"/></svg>';
    Object.assign(cursor.style,{position:'absolute',pointerEvents:'none',zIndex:'3',display:touchpad?'block':'none'});
    parent.append(overlay,cursor);
    cursorX = rfb._fbWidth/2;cursorY = rfb._fbHeight/2;
    const points = new Map();let start = 0,moved = 0,two = false,lastY = 0,wheel = 0,drag = false,timer = null,lastTap = 0;
    function draw() {
        const canvas = rfb._canvas.getBoundingClientRect(), root = parent.getBoundingClientRect();
        cursor.style.left = `${canvas.left-root.left+cursorX/Math.max(1,rfb._fbWidth)*canvas.width}px`;
        cursor.style.top = `${canvas.top-root.top+cursorY/Math.max(1,rfb._fbHeight)*canvas.height}px`;
    }
    function send(mask) { rfb.rrPointer(cursorX,cursorY,mask);draw(); }
    overlay.addEventListener('pointerdown',event=>{
        event.preventDefault();event.stopPropagation();overlay.setPointerCapture(event.pointerId);points.set(event.pointerId,{x:event.clientX,y:event.clientY});
        if(points.size===1){start=Date.now();moved=0;two=false;drag=false;
            if(Date.now()-lastTap<300){drag=true;send(1);}
            timer=setTimeout(()=>{if(points.size===1&&moved<8){drag=true;send(1);}},450);
        }else{two=true;clearTimeout(timer);if(drag){drag=false;send(0);}lastY=[...points.values()].reduce((s,p)=>s+p.y,0)/points.size;}
    });
    overlay.addEventListener('pointermove',event=>{
        if(!points.has(event.pointerId))return;event.preventDefault();event.stopPropagation();
        const old=points.get(event.pointerId),dx=event.clientX-old.x,dy=event.clientY-old.y;points.set(event.pointerId,{x:event.clientX,y:event.clientY});moved+=Math.abs(dx)+Math.abs(dy);
        if(points.size===1&&!two){const rect=rfb._canvas.getBoundingClientRect(),gain=Math.max(1,rfb._fbWidth/Math.max(1,rect.width));cursorX=Math.max(0,Math.min(rfb._fbWidth-1,cursorX+dx*gain));cursorY=Math.max(0,Math.min(rfb._fbHeight-1,cursorY+dy*gain));send(drag?1:0);}
        else if(points.size>=2){const y=[...points.values()].reduce((s,p)=>s+p.y,0)/points.size;wheel+=y-lastY;lastY=y;while(Math.abs(wheel)>18){const mask=wheel<0?8:16;send(mask);send(0);wheel+=wheel<0?18:-18;}}
    });
    function release(event){
        if(!points.has(event.pointerId))return;event.preventDefault();event.stopPropagation();points.delete(event.pointerId);clearTimeout(timer);
        if(points.size===0){if(drag)send(0);else if(moved<12&&Date.now()-start<400){window.rrClick(two?4:1);lastTap=two?0:Date.now();}drag=false;two=false;wheel=0;}
    }
    overlay.addEventListener('pointerup',release);overlay.addEventListener('pointercancel',event=>{points.clear();clearTimeout(timer);drag=false;send(0);});
    overlay.addEventListener('contextmenu',event=>event.preventDefault());draw();
}
const check = setInterval(()=>{
    if (!UI.rfb || UI.rfb===active) return;
    active=UI.rfb;active.scaleViewport=true;active.resizeSession=true;active.compressionLevel=2;
    if (bridge) { width=bridge.nativeWidth();height=bridge.nativeHeight();touchpad=bridge.touchpadEnabled(); }
    if (width && height) active.rrNativeViewport(width,height);
    const current=active;
    const connected=()=>{if(current!==active)return;pad(current);if(bridge)bridge.connected();};
    current.addEventListener('connect',connected);
    current.addEventListener('disconnect',()=>{if(current===active&&bridge)bridge.disconnected();});
    if(current._rfbConnectionState==='connected')connected();
},150);
window.addEventListener('beforeunload',()=>clearInterval(check));
