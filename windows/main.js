/* ZORIVA AI for Windows. Shows the ZORIVA app from zorivaai.com (in a Microsoft Edge app window when Edge is installed, so Zoriva can use
   Edge's free natural voices for Urdu, Arabic and Bengali; otherwise in its own window) and adds: tray, shortcut, start with Windows,
   speech recognition, and PC control (a fixed list of actions, run by helper.ps1 in the background). */
const { app, BrowserWindow, Tray, Menu, globalShortcut, shell, session, dialog, nativeImage, ipcMain } = require('electron');
const path = require('path'), fs = require('fs'), os = require('os'), { spawn } = require('child_process');
const SITE = !app.isPackaged && process.env.ZV_SITE || 'https://zorivaai.com', HOST = new URL(SITE).host;
const ICON = path.join(__dirname, 'icon.png'), KEY = 'Control+Shift+Space';
let win, tray, quitting = false, helper = null, pairing = false, linking = false;
app.setAppUserModelId('com.zorivaai.desktop');
app.commandLine.appendSwitch('autoplay-policy', 'no-user-gesture-required'); // Zoriva may say hello by herself
if (!app.requestSingleInstanceLock()) app.quit(); else app.on('second-instance', show);

const cfgFile = () => path.join(app.getPath('userData'), 'settings.json');
const cfg = () => { try { return JSON.parse(fs.readFileSync(cfgFile(), 'utf8')); } catch (e) { return {}; } };
const setCfg = x => fs.writeFileSync(cfgFile(), JSON.stringify({ ...cfg(), ...x }));
const ours = u => { try { const x = new URL(u); return x.origin === new URL(SITE).origin; } catch (e) { return false; } };
function outside(u) { try { if (['https:', 'http:', 'whatsapp:', 'mailto:', 'tel:'].includes(new URL(u).protocol)) shell.openExternal(u); } catch (e) {} }

/* ---------- Microsoft Edge app window ---------- */
function findEdge() {
  if (!app.isPackaged && process.env.ZV_EDGE) return process.env.ZV_EDGE; // tests only
  if (process.platform !== 'win32') return '';
  for (const b of [process.env['ProgramFiles(x86)'], process.env.ProgramFiles, process.env.LOCALAPPDATA]) {
    if (!b) continue; const p = path.join(b, 'Microsoft', 'Edge', 'Application', 'msedge.exe'); if (fs.existsSync(p)) return p;
  }
  return '';
}
const EDGE = findEdge(), useEdge = () => !!EDGE && cfg().edge !== false;
let edge = null;
function openEdge() {
  stopWake();
  if (edge) { if (process.platform === 'win32') spawn('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', `(New-Object -ComObject WScript.Shell).AppActivate(${edge.pid}) | Out-Null`], { windowsHide: true, stdio: 'ignore' }); return; }
  const dir = path.join(app.getPath('userData'), 'edge'); // ZORIVA's own Edge profile: separate from the person's normal browsing
  const e = edge = spawn(EDGE, ['--app=' + SITE + '/app/', '--user-data-dir=' + dir, '--no-first-run', '--no-default-browser-check', '--autoplay-policy=no-user-gesture-required', '--window-size=1280,860'], { stdio: 'ignore', detached: false });
  e.on('error', () => { if (edge === e) edge = null; setCfg({ edge: false }); if (!win) create(); showWin(); menu(); }); // Edge would not start: use ZORIVA's own window
  e.on('exit', () => { if (edge !== e) return; edge = null; menu(); startWake(); }); // the window was closed: the page and its microphone are gone
  menu();
}
function showWin() { if (!win) return; if (win.isMinimized()) win.restore(); win.show(); win.focus(); }
/* ---------- Lock: Windows Hello (face, fingerprint or PIN) before ZORIVA opens; off until switched on ---------- */
let unlockedAt = 0, unlocking = false;
function show() { stopWake(); if (cfg().lock && Date.now() - unlockedAt > 10 * 60000) return unlock(); if (useEdge()) openEdge(); else showWin(); }
function unlock() {
  if (unlocking) return; unlocking = true;
  if (process.platform !== 'win32' && !process.env.ZV_PWSH) { unlocking = false; return; }
  const script = app.isPackaged ? path.join(process.resourcesPath, 'hello.ps1') : path.join(__dirname, 'hello.ps1');
  const h = spawn(process.env.ZV_PWSH && !app.isPackaged ? process.env.ZV_PWSH : 'powershell.exe', ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', script], { windowsHide: true, stdio: ['ignore', 'pipe', 'ignore'] });
  let out = '', done = false; h.stdout.on('data', d => { out += d; });
  const end = () => {
    if (done) return; done = true; unlocking = false;
    if (/^OK/m.test(out)) { unlockedAt = Date.now(); show(); }
    else if (/NOHELLO/.test(out)) { setCfg({ lock: false }); menu(); dialog.showMessageBox({ type: 'info', title: 'ZORIVA AI', message: 'Windows Hello is not set up on this PC.', detail: 'The lock is now off. Set up Windows Hello in Settings, Accounts, Sign-in options, then switch the lock on again.' }); show(); }
    else startWake(); // not verified: ZORIVA stays closed
  };
  h.on('exit', end); h.on('error', end);
}
const awareFile = () => path.join(helperDir(), 'awareness.json');
function writeAware() { try { fs.mkdirSync(helperDir(), { recursive: true }); fs.writeFileSync(awareFile(), JSON.stringify({ on: !!cfg().aware })); } catch (e) {} }
const winOpen = () => !!win && win.isVisible() && !win.isMinimized();
const open = () => useEdge() ? !!edge : winOpen();
const away = () => { if (win) win.webContents.send('zv:away', !winOpen()); };
function create() {
  win = new BrowserWindow({ width: 1280, height: 860, minWidth: 420, minHeight: 600, backgroundColor: '#05060d', icon: ICON, title: 'ZORIVA AI', autoHideMenuBar: true, show: !useEdge() && !cfg().lock && !process.argv.includes('--hidden'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, sandbox: true, nodeIntegration: false } });
  const s = win.webContents.session, ok = (wc, p) => ours(wc ? wc.getURL() : '') && ['media', 'notifications', 'speaker-selection'].includes(p) && (p !== 'media' || winOpen()); // no microphone or camera while the window is closed
  s.setPermissionRequestHandler((wc, p, cb) => cb(ok(wc, p))); s.setPermissionCheckHandler((wc, p, origin) => ['media', 'notifications'].includes(p) && ours(origin));
  const guard = (e, u) => { if (!ours(u)) { e.preventDefault(); outside(u); } };
  win.webContents.on('will-navigate', e => guard(e, e.url)); win.webContents.on('will-redirect', e => { if (e.isMainFrame) guard(e, e.url); });
  win.webContents.setWindowOpenHandler(({ url }) => { if (ours(url) && /zv_helper=1/.test(url)) return { action: 'deny' }; ours(url) ? win.loadURL(url) : outside(url); return { action: 'deny' }; });
  win.webContents.on('did-fail-load', (e, code, d, u, main) => { if (main && code !== -3) { win.loadURL('data:text/html;charset=utf-8,' + encodeURIComponent('<body style="background:#05060d;color:#e6f1f5;font:18px Segoe UI;display:grid;place-items:center;height:100vh;margin:0;text-align:center"><p>ZORIVA needs the internet.<br>Trying again in a few seconds.</p>')); setTimeout(() => win && win.loadURL(SITE + '/app/'), 6000); } });
  win.on('minimize', () => { away(); startWake(); }); win.on('hide', away); for (const e of ['restore', 'show']) win.on(e, () => { stopWake(); away(); });
  win.on('close', e => { if (quitting) return; e.preventDefault(); win.hide(); linking = false; if (useEdge()) return; startWake(); if (!cfg().trayTold) { setCfg({ trayTold: true }); if (process.platform === 'win32') tray.displayBalloon({ iconType: 'info', title: 'ZORIVA is still here', content: (cfg().wake ? 'Say Hey Zoriva or press' : 'The microphone is off while this window is closed. Press') + ' Ctrl+Shift+Space to talk. Right-click this icon for more.' }); } });
  win.on('closed', () => { win = null; if (!quitting) create(); });
  if (!useEdge()) win.loadURL(SITE + '/app/'); // with Edge, this window is only used once, to link the PC to the account
}
function linkPc() { // Edge keeps its own sign-in, so linking the PC asks the person to sign in once in this small window
  if (!win) create(); linking = true; win.loadURL(SITE + '/app/'); showWin();
}

/* ---------- PC control ---------- */
const helperDir = () => path.join(app.getPath('appData'), 'ZORIVA'), tokenFile = () => path.join(helperDir(), 'helper.json');
const hasToken = () => { try { return !!JSON.parse(fs.readFileSync(tokenFile(), 'utf8').replace(/^\uFEFF/, '')).token; } catch (e) { return false; } };
async function call(p, body, nonce) {
  if (!win) create();
  const r = await win.webContents.session.fetch(SITE + p, { method: body ? 'POST' : 'GET', credentials: 'include', headers: { 'Content-Type': 'application/json', ...(nonce ? { 'X-WP-Nonce': nonce } : {}) }, ...(body ? { body: JSON.stringify(body) } : {}) });
  const d = await r.json().catch(() => ({})); if (!r.ok) throw new Error(d.message || 'Error ' + r.status); return d;
}
async function pcOn(ask) { // links this PC to the signed-in account, once, after the owner says yes
  if (pairing || helper) return; pairing = true;
  try {
    if (!hasToken()) {
      const ses = await call('/wp-admin/admin-ajax.php?action=zv_session&_=' + Date.now()); if (!ses.user || !ses.user.licensed) return;
      if (ask) {
        if (cfg().pcAsked && !linking) return; setCfg({ pcAsked: true });
        const a = !app.isPackaged && process.env.ZV_YES ? { response: 0 } : await dialog.showMessageBox(winOpen() ? win : undefined, { type: 'question', buttons: ['Yes, let Zoriva help', 'Not now'], defaultId: 0, cancelId: 1, title: 'ZORIVA AI', message: 'Let Zoriva help on this PC?', detail: 'She can open, close and switch apps, find files, create folders, play music and check your PC, only when you ask. She never deletes files, and asks you before moving a file, closing a browser or looking at your screen. You can turn this off in the tray menu.' });
        if (a.response !== 0) return;
      }
      const c = await call('/wp-json/zoriva/v1/me/pc/pair', {}, ses.nonce), t = await call('/wp-json/zoriva/v1/pc/claim', { code: c.code, name: os.hostname() });
      fs.mkdirSync(helperDir(), { recursive: true }); fs.writeFileSync(tokenFile(), JSON.stringify({ token: t.token }));
    }
    setCfg({ pc: true }); startHelper();
    if (linking && useEdge() && win) { linking = false; win.hide(); win.loadURL('about:blank'); dialog.showMessageBox({ type: 'info', title: 'ZORIVA AI', message: 'This PC is linked.', detail: 'Zoriva can now help on this PC when you ask her.' }); }
  } catch (e) { if (!ask) dialog.showMessageBox(winOpen() ? win : undefined, { type: 'info', title: 'ZORIVA AI', message: 'PC control could not start.', detail: e.message }); } finally { pairing = false; menu(); }
}
function startHelper() {
  if (helper || (process.platform !== 'win32' && !process.env.ZV_PWSH)) return;
  const script = app.isPackaged ? path.join(process.resourcesPath, 'helper.ps1') : path.join(__dirname, 'helper.ps1');
  helper = spawn(process.env.ZV_PWSH && !app.isPackaged ? process.env.ZV_PWSH : 'powershell.exe', ['-NoProfile', '-NonInteractive', '-STA', '-ExecutionPolicy', 'Bypass', '-File', script, '-ParentId', String(process.pid)].filter(x => process.platform === 'win32' || x !== '-STA'), { windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] });
  const log = fs.createWriteStream(path.join(app.getPath('userData'), 'pc-control.log')); helper.stdout.pipe(log); helper.stderr.pipe(log);
  helper.on('error', () => { helper = null; menu(); });
  helper.on('exit', code => { helper = null; menu(); if (!quitting && cfg().pc && code !== 41 && hasToken()) setTimeout(() => cfg().pc && startHelper(), 10000); }); // 41: disconnected from the account
  menu();
}
function pcOff() { setCfg({ pc: false, pcAsked: true }); if (helper) helper.kill(); menu(); }

/* ---------- "Hey Zoriva": off until switched on; only while the window is closed or minimised ---------- */
let wake = null, wakeGen = 0;
function startWake() {
  if (wake || quitting || !cfg().wake || !win || open() || (process.platform !== 'win32' && !process.env.ZV_PWSH)) return;
  const gen = ++wakeGen, script = app.isPackaged ? path.join(process.resourcesPath, 'wake.ps1') : path.join(__dirname, 'wake.ps1');
  const w = wake = spawn(process.env.ZV_PWSH && !app.isPackaged ? process.env.ZV_PWSH : 'powershell.exe', ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', script, '-ParentId', String(process.pid)], { windowsHide: true, stdio: ['ignore', 'pipe', 'ignore'] });
  let out = ''; w.stdout.on('data', d => { out += d; if (gen === wakeGen && /WAKE/.test(out)) show(); });
  const end = () => { if (gen !== wakeGen) return; wake = null; const why = /NOSPEECH/.test(out) ? 'Windows has no English speech recognition installed. Add it in Settings, Time & language, Speech.' : /NOMIC/.test(out) ? 'No microphone could be used.' : ''; if (why) { setCfg({ wake: false }); if (process.platform === 'win32') tray.displayBalloon({ iconType: 'warning', title: 'Hey Zoriva is off', content: why }); } else if (!/WAKE/.test(out)) setTimeout(startWake, 15000); menu(); };
  w.on('error', end); w.on('exit', end); menu();
}
function stopWake() { wakeGen++; const w = wake; wake = null; if (w) w.kill(); menu(); }

function menu() {
  if (!tray) return; const login = app.getLoginItemSettings({ args: ['--hidden'] }).openAtLogin;
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Open ZORIVA', click: show }, { type: 'separator' },
    { label: 'PC control', type: 'checkbox', checked: !!helper, click: () => helper ? pcOff() : useEdge() && !hasToken() ? linkPc() : pcOn(false) },
    { label: 'Listen for "Hey Zoriva" when closed', type: 'checkbox', checked: !!cfg().wake, click: i => { setCfg({ wake: i.checked }); i.checked ? startWake() : stopWake(); } },
    ...(EDGE ? [{ label: 'Use Microsoft Edge voices (Urdu, Arabic, Bengali)', type: 'checkbox', checked: useEdge(), click: i => { setCfg({ edge: i.checked }); if (!i.checked && edge) { const e = edge; edge = null; e.kill(); } if (i.checked) { if (win) { win.hide(); win.loadURL('about:blank'); } } else { if (!win) create(); win.loadURL(SITE + '/app/'); } show(); } }] : []),
    { label: 'Awareness: tell Zoriva which app I am using', type: 'checkbox', checked: !!cfg().aware, click: i => { setCfg({ aware: i.checked }); writeAware(); if (i.checked && !helper && process.platform === 'win32') tray.displayBalloon({ iconType: 'info', title: 'Awareness is on', content: 'It works while PC control is on. Only the title of the window in front is shared, never your screen. Private browsing and password managers are never shared.' }); } },
    { label: 'Lock ZORIVA with Windows Hello', type: 'checkbox', checked: !!cfg().lock, click: i => { setCfg({ lock: i.checked }); if (i.checked) unlockedAt = Date.now(); menu(); } },
    { label: 'Start with Windows', type: 'checkbox', checked: login, click: i => { app.setLoginItemSettings({ openAtLogin: i.checked, args: ['--hidden'] }); menu(); } },
    { type: 'separator' }, { label: 'Quit', click: () => { quitting = true; app.quit(); } } ]));
}
ipcMain.handle('zv:info', e => ours(e.senderFrame.url) ? { version: app.getVersion(), pc: !!helper } : null);
ipcMain.on('zv:ready', e => { if (ours(e.senderFrame.url)) pcOn(true); }); // the signed-in app is on screen

app.whenReady().then(() => {
  Menu.setApplicationMenu(null); create();
  tray = new Tray(nativeImage.createFromPath(ICON).resize({ width: 16, height: 16 })); tray.setToolTip('ZORIVA AI'); tray.on('click', show); menu();
  globalShortcut.register(KEY, show);
  if (!app.isPackaged && process.env.ZV_YES) process.on('SIGUSR2', () => win.close()); // tests only
  if (!app.isPackaged && process.env.ZV_LINKTEST) setTimeout(linkPc, 3000); // tests only
  if (cfg().pc && hasToken()) startHelper();
  writeAware();
  if (!process.argv.includes('--hidden') && (useEdge() || cfg().lock)) show(); else startWake();
  if (useEdge() && !cfg().edgeTold) { setCfg({ edgeTold: true }); setTimeout(() => { if (process.platform === 'win32' && tray) tray.displayBalloon({ iconType: 'info', title: 'ZORIVA opens in Microsoft Edge', content: 'So Zoriva can speak Urdu, Arabic and Bengali for free. Sign in there once. To let her help on this PC, right-click this icon and tick PC control.' }); }, 4000); }
});
app.on('before-quit', () => { quitting = true; if (helper) helper.kill(); stopWake(); if (edge) { const e = edge; edge = null; e.kill(); } });
app.on('window-all-closed', () => {});
