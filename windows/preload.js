/* Runs before the page, on zorivaai.com only. The page gets speech recognition and nothing else from the computer. */
const { contextBridge, ipcRenderer } = require('electron');
contextBridge.exposeInMainWorld('ZVDesktop', { info: () => ipcRenderer.invoke('zv:info') });
ipcRenderer.on('zv:away', (e, on) => window.dispatchEvent(new Event(on ? 'zv-away' : 'zv-back')));
contextBridge.executeInMainWorld({ func: () => {
  /* Speech recognition for the Windows app, with the browser's own interface: listens for one thing said, sends that sound to ZORIVA's server to become text. */
  const RATE = 16000;
  let now = null, gone = false;
  addEventListener('zv-away', () => { gone = true; if (now) now.fail('not-allowed'); }); // the window was closed: microphone off at once
  addEventListener('zv-back', () => { gone = false; document.dispatchEvent(new Event('visibilitychange')); });
  class Rec {
    start() { if (this.on) throw new Error('already started'); this.on = true; now = this; if (gone) { setTimeout(() => this.fail('not-allowed'), 0); return; } this.run = this.go().catch(e => this.fail(e.name === 'NotFoundError' || e.name === 'NotReadableError' ? 'audio-capture' : e.name === 'NotAllowedError' ? 'not-allowed' : 'network')); }
    async go() {
      const s = this.s = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true } });
      if (!this.on) { this.close(); return; }
      s.getAudioTracks()[0].onended = () => this.fail('audio-capture');
      const c = this.c = new AudioContext({ sampleRate: RATE }), p = this.p = c.createScriptProcessor(1024, 1, 1), src = c.createMediaStreamSource(s);
      this.buf = []; this.pre = []; this.floor = .004; this.loud = 0; this.quiet = 0; this.n = 0; this.talk = false;
      p.onaudioprocess = e => {
        if (!this.on) return; const x = new Float32Array(e.inputBuffer.getChannelData(0)); let q = 0; for (const v of x) q += v * v; const r = Math.sqrt(q / x.length), ms = x.length / RATE * 1000, hot = r > Math.max(.01, this.floor * 3);
        this.n += ms; if (!hot) this.floor = this.floor * .95 + r * .05;
        if (!this.talk) { this.pre.push(x); if (this.pre.length > 8) this.pre.shift(); this.loud = hot ? this.loud + ms : Math.max(0, this.loud - ms); if (this.loud > 190) { this.talk = true; this.buf = this.pre.slice(); this.n = 0; } else if (this.n > 12000) this.fail('no-speech'); return; }
        this.buf.push(x); this.quiet = hot ? 0 : this.quiet + ms; if (this.quiet > 1100 || this.n > 28000) this.finish(); // a short breath does not cut people off
      };
      src.connect(p); p.connect(c.destination);
    }
    close() { if (this.p) { this.p.onaudioprocess = null; this.p.disconnect(); } if (this.s) this.s.getTracks().forEach(t => { t.onended = null; t.stop(); }); if (this.c) this.c.close().catch(() => {}); this.p = this.s = this.c = null; }
    fail(err) { if (!this.on) return; this.on = false; this.close(); if (this.onerror) this.onerror({ error: err }); if (this.onend) this.onend(); }
    abort() { this.dead = true; this.fail('aborted'); }
    stop() { if (this.on) this.talk ? this.finish() : this.fail('no-speech'); }
    async finish() {
      if (!this.on) return; this.on = false; this.close(); const len = this.buf.reduce((a, x) => a + x.length, 0), b = new DataView(new ArrayBuffer(44 + len * 2)), w = (o, t) => [...t].forEach((c, i) => b.setUint8(o + i, c.charCodeAt(0)));
      w(0, 'RIFF'); b.setUint32(4, 36 + len * 2, true); w(8, 'WAVEfmt '); b.setUint32(16, 16, true); b.setUint16(20, 1, true); b.setUint16(22, 1, true); b.setUint32(24, RATE, true); b.setUint32(28, RATE * 2, true); b.setUint16(32, 2, true); b.setUint16(34, 16, true); w(36, 'data'); b.setUint32(40, len * 2, true);
      let o = 44; for (const x of this.buf) for (const v of x) { b.setInt16(o, Math.max(-1, Math.min(1, v)) * 32767, true); o += 2; } this.buf = [];
      let err = '', text = '';
      try {
        const u8 = new Uint8Array(b.buffer); let bin = ''; for (let i = 0; i < u8.length; i += 32768) bin += String.fromCharCode(...u8.subarray(i, i + 32768));
        const r = await fetch('/wp-json/zoriva/v1/me/hear', { method: 'POST', credentials: 'same-origin', headers: { 'Content-Type': 'application/json', 'X-WP-Nonce': window.ZVApp.S.nonce }, body: JSON.stringify({ audio: btoa(bin), lang: String(this.lang || 'en').slice(0, 2) }) }), d = await r.json();
        if (r.ok) text = d.text || ''; else { err = 'network'; if (!window.zvHearTold) { window.zvHearTold = 1; window.ZVApp.note(d.message || 'Speech recognition is not available.'); } }
      } catch (e) { err = 'network'; }
      if (this.dead) return;
      if (text && this.onresult) this.onresult({ results: [Object.assign([{ transcript: text }], { isFinal: true })] }); else if (this.onerror) this.onerror({ error: err || 'no-speech' });
      if (this.onend) this.onend();
    }
  }
  window.SpeechRecognition = window.webkitSpeechRecognition = Rec;
} });
if (location.pathname.startsWith('/app')) { const t = setInterval(() => { const d = document.querySelector('#apDock'); if (d && !d.hidden) { clearInterval(t); setTimeout(() => ipcRenderer.send('zv:ready'), 4000); } }, 1000); }
