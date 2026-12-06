/* noVNC error fallback; RR VNC recovery changes, distributed under MPL-2.0.
 * Original Copyright (C) 2019 The noVNC authors. */
function handleError(event, error) {
    const message = (event && event.message) || (error && error.message) || String(error || 'Viewer error');
    if (message.includes('ResizeObserver loop')) return;
    if (event && event.preventDefault) event.preventDefault();
    if (/fullscreen.*(not supported|unavailable)/i.test(message)) {
        if (window.RRNativeBridge) window.RRNativeBridge.toggleFullscreen();
        return;
    }
    const panel = document.getElementById('noVNC_fallback_error');
    const text = document.getElementById('noVNC_fallback_errormsg');
    if (!panel || !text) return;
    text.textContent = message;
    if (!document.getElementById('rr_error_actions')) {
        const controls = document.createElement('div'); controls.id = 'rr_error_actions'; controls.style.padding = '16px';
        const close = document.createElement('button'); close.textContent = 'Dismiss';
        close.onclick = () => { panel.classList.remove('noVNC_open'); text.textContent = ''; };
        const reconnect = document.createElement('button'); reconnect.textContent = 'Reconnect'; reconnect.style.marginLeft = '12px';
        reconnect.onclick = () => { if (window.RRNativeBridge) window.RRNativeBridge.reconnect(); else window.location.reload(); };
        controls.append(close, reconnect); panel.firstElementChild.appendChild(controls);
    }
    panel.classList.add('noVNC_open');
    // Error controls remain focusable so the viewer can always recover.
}
window.addEventListener('error', event => handleError(event, event.error));
window.addEventListener('unhandledrejection', event => handleError(event, event.reason));
