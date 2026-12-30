// My Album v2.0.1 — Windows (Electron) main process
// Windows 가져오기 방식은 기존 그대로: 파일 선택 후 원본을 앱 폴더로 복사해 참조를 영구 저장.
const { app, BrowserWindow, dialog, ipcMain, shell, powerSaveBlocker } = require('electron');
const path = require('path');
const fs = require('fs');
const https = require('https');
const { spawn } = require('child_process');

let mainWindow = null;
let blockerId = null;

function createWindow() {
  mainWindow = new BrowserWindow({
    width: 1280,
    height: 800,
    minWidth: 480,
    minHeight: 360,
    backgroundColor: '#000000',
    autoHideMenuBar: true,
    // packaged: icon.ico sits in resources/ (extraResources); dev: next to main.js
    icon: app.isPackaged
      ? path.join(process.resourcesPath, 'icon.ico')
      : path.join(__dirname, 'icon.ico'),
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
    },
  });
  mainWindow.loadFile(path.join(__dirname, 'www', 'index.html'));
  // v2.0.1: 전체화면 상태 변경(Esc 포함)을 렌더러 버튼 아이콘과 동기화
  const sendFs = (on) => { try { mainWindow.webContents.send('ma:fullscreenChanged', !!on); } catch {} };
  mainWindow.on('enter-full-screen', () => sendFs(true));
  mainWindow.on('leave-full-screen', () => sendFs(false));
  // v2.0.1: F11/ESC는 은니버스와 동일하게 렌더러 keydown에서 IPC로 처리(이중 토글 방지)
  mainWindow.on('closed', () => { mainWindow = null; });
}

app.whenReady().then(createWindow);
app.on('window-all-closed', () => app.quit());
app.on('activate', () => {
  if (BrowserWindow.getAllWindows().length === 0) createWindow();
});

// 파일 선택 + 원본 복사 (사진/음악 공통, 기존 방식 유지)
ipcMain.handle('ma:pickFiles', async (_event, kind) => {
  const isAudio = kind === 'audio';
  const result = await dialog.showOpenDialog(mainWindow, {
    title: isAudio ? '음악 파일 선택' : '사진 선택',
    properties: ['openFile', 'multiSelections'],
    filters: isAudio
      ? [{ name: '음악', extensions: ['mp3', 'm4a', 'm4b', 'aac', 'ogg', 'oga', 'opus', 'wav', 'flac', 'wma', 'aiff', 'aif', 'ape', 'mka', 'mp2', 'mp1', 'dsf', 'dff', 'dts', 'ac3', 'caf', 'au', 'mid', 'midi', 'amr', 'mkv', 'webm'] },
         { name: '모든 파일', extensions: ['*'] }]
      : [{ name: '사진', extensions: ['jpg', 'jpeg', 'png', 'gif', 'webp', 'bmp', 'avif', 'heic', 'heif'] },
         { name: '모든 파일', extensions: ['*'] }],
  });
  if (result.canceled || !result.filePaths.length) return { cancelled: true, items: [] };
  const dir = path.join(app.getPath('userData'), isAudio ? 'audio' : 'photos');
  fs.mkdirSync(dir, { recursive: true });
  const stamp = Date.now();
  const items = [];
  for (let i = 0; i < result.filePaths.length; i++) {
    const src = result.filePaths[i];
    const name = path.basename(src);
    const safe = name.replace(/[^A-Za-z0-9._-]/g, '_');
    const dest = path.join(dir, `ma_${isAudio ? 'a' : 'p'}_${stamp}_${i}_${safe}`);
    try {
      fs.copyFileSync(src, dest);
      items.push({ saved: 'file:///' + dest.replace(/\\/g, '/'), name });
    } catch (e) {
      console.warn('copy failed', src, e.message);
    }
  }
  return { cancelled: false, items };
});

// 앱 폴더 안 파일만 삭제 허용 (초기화용)
ipcMain.handle('ma:deleteFile', async (_event, saved) => {
  try {
    const p = decodeURIComponent(String(saved).replace(/^file:\/\//, '').replace(/^\/(?=[A-Za-z]:)/, ''));
    const base = app.getPath('userData');
    if (!path.resolve(p).startsWith(path.resolve(base))) return false;
    fs.unlinkSync(p);
    return true;
  } catch {
    return false;
  }
});

ipcMain.on('ma:keepScreenOn', (_event, on) => {
  try {
    if (on && blockerId === null) blockerId = powerSaveBlocker.start('prevent-display-sleep');
    else if (!on && blockerId !== null) { powerSaveBlocker.stop(blockerId); blockerId = null; }
  } catch (e) {
    console.warn('keepScreenOn failed', e.message);
  }
});

ipcMain.on('ma:openExternal', (_event, url) => {
  if (/^(https?|mailto|tg):/i.test(String(url))) shell.openExternal(String(url));
});

// v2.0.1: 전체화면 토글 (홈 우측 상단 버튼 / F11 / ESC 해제) — 은니버스 방식 참고
function fsState() { return !!(mainWindow && !mainWindow.isDestroyed() && mainWindow.isFullScreen()); }
ipcMain.handle('ma:isFullscreen', () => fsState());
ipcMain.handle('ma:toggleFullscreen', () => {
  if (!mainWindow || mainWindow.isDestroyed()) return false;
  const next = !mainWindow.isFullScreen();
  try { mainWindow.setFullScreen(next); } catch (e) { console.warn('setFullScreen failed', e.message); }
  return next;
});
ipcMain.handle('ma:setFullscreen', (_e, v) => {
  if (mainWindow && !mainWindow.isDestroyed()) {
    try { mainWindow.setFullScreen(!!v); } catch (e) { console.warn('setFullScreen failed', e.message); }
  }
  return !!v;
});

// v2.0.1: 폴더 단위 가져오기 (APK 폴더 방식과 동일 기준)
// 폴더 하나를 골라 재귀 열거(깊이 8, 최대 20,000개)하고, 기존 Windows 방식대로
// 원본을 앱 폴더(userData/photos·audio)로 복사하되 25개 청크 단위로 진행을
// 렌더러에 알려 UI가 멈추지 않게 한다. 진행/결과는 APK와 같은 콜백 형태
// (ma:massProgress / ma:filesSaved)로 보낸다.
const PHOTO_EXT = new Set(['jpg', 'jpeg', 'png', 'gif', 'webp', 'bmp', 'avif', 'heic', 'heif']);
const AUDIO_EXT = new Set(['mp3', 'm4a', 'm4b', 'aac', 'ogg', 'oga', 'opus', 'wav', 'flac', 'wma', 'aiff', 'aif', 'ape', 'mka', 'mp2', 'mp1', 'dsf', 'dff', 'dts', 'ac3', 'caf', 'au', 'mid', 'midi', 'amr', 'mkv', 'webm']);
let folderImportRunning = false;

function sendToRenderer(channel, payload) {
  try {
    if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send(channel, payload);
  } catch (e) { console.warn('send failed', channel, e.message); }
}

async function enumerateFolder(root, kind) {
  const exts = kind === 'audio' ? AUDIO_EXT : PHOTO_EXT;
  const out = [];
  const stack = [[root, 0]];
  while (stack.length && out.length < 20000) {
    const [dir, depth] = stack.pop();
    let entries;
    try {
      entries = await fs.promises.readdir(dir, { withFileTypes: true });
    } catch (e) {
      console.warn('readdir failed', dir, e.message);
      continue;
    }
    for (const ent of entries) {
      if (out.length >= 20000) break;
      const full = path.join(dir, ent.name);
      try {
        if (ent.isDirectory()) {
          if (depth < 8) stack.push([full, depth + 1]);
        } else if (ent.isFile()) {
          const ext = path.extname(ent.name).slice(1).toLowerCase();
          if (exts.has(ext)) out.push(full);
        }
      } catch (e) { /* 항목 단위 실패는 건너뜀 */ }
    }
  }
  return out;
}

ipcMain.handle('ma:pickFolder', async (_event, kind) => {
  const isAudio = kind === 'audio';
  if (folderImportRunning) return { started: false, busy: true };
  const result = await dialog.showOpenDialog(mainWindow, {
    title: isAudio ? '음악 폴더 선택' : '사진 폴더 선택',
    properties: ['openDirectory'],
  });
  if (result.canceled || !result.filePaths.length) return { cancelled: true };
  const root = result.filePaths[0];
  folderImportRunning = true;
  // 열거·복사는 백그라운드에서 진행하고, 렌더러에는 청크 단위로 알린다.
  (async () => {
    try {
      const files = await enumerateFolder(root, kind);
      const total = files.length;
      if (!total) {
        sendToRenderer('ma:massProgress', { stage: 'error', total: 0, done: 0, ok: 0, kind, reason: 'empty' });
        return;
      }
      const dir = path.join(app.getPath('userData'), isAudio ? 'audio' : 'photos');
      fs.mkdirSync(dir, { recursive: true });
      const stamp = Date.now();
      let ok = 0;
      sendToRenderer('ma:massProgress', { stage: 'start', total, done: 0, ok: 0, kind });
      for (let i = 0; i < total; i += 25) {
        const chunk = [];
        const slice = files.slice(i, i + 25);
        for (let j = 0; j < slice.length; j++) {
          const src = slice[j];
          const name = path.basename(src);
          const safe = name.replace(/[^A-Za-z0-9._-]/g, '_');
          const dest = path.join(dir, `ma_${isAudio ? 'a' : 'p'}_${stamp}_${i + j}_${safe}`);
          try {
            await fs.promises.copyFile(src, dest);
            chunk.push({ saved: 'file:///' + dest.replace(/\\/g, '/'), name });
            ok++;
          } catch (e) {
            console.warn('copy failed', src, e.message);
          }
        }
        if (chunk.length) {
          sendToRenderer('ma:filesSaved', isAudio ? { audio: chunk } : { photos: chunk });
        }
        sendToRenderer('ma:massProgress', {
          stage: 'progress', total, done: Math.min(total, i + 25), ok, kind,
        });
        await new Promise((r) => setImmediate(r)); // UI 숨 돌리기
      }
      sendToRenderer('ma:massProgress', { stage: 'done', total, done: total, ok, kind });
    } catch (e) {
      console.warn('folder import failed', e.message);
      sendToRenderer('ma:massProgress', { stage: 'error', total: 0, done: 0, ok: 0, kind, reason: String(e.message || 'error') });
    } finally {
      folderImportRunning = false;
    }
  })();
  return { started: true, kind };
});


// v2.0.4: 설치형(NSIS) 자동업데이트 — 포터블은 PORTABLE_EXECUTABLE_DIR 환경변수로 구분
function isInstalledBuild() {
  return !!(app.isPackaged && !process.env.PORTABLE_EXECUTABLE_DIR);
}
ipcMain.handle('ma:isInstalled', () => isInstalledBuild());

let setupDownloadRunning = false;
function downloadFileFollow(url, dest, redirectsLeft, onProgress) {
  return new Promise((resolve, reject) => {
    let u;
    try { u = new URL(url); } catch (e) { reject(e); return; }
    const hostOk = u.protocol === 'https:' &&
      (u.hostname === 'github.com' || u.hostname.endsWith('.githubusercontent.com'));
    if (!hostOk) { reject(new Error('bad host')); return; }
    const req = https.get(u, { headers: { 'User-Agent': 'MyAlbum-Updater' } }, (res) => {
      if ([301, 302, 303, 307, 308].includes(res.statusCode) && res.headers.location) {
        res.resume();
        if (redirectsLeft <= 0) { reject(new Error('too many redirects')); return; }
        downloadFileFollow(new URL(res.headers.location, u).toString(), dest, redirectsLeft - 1, onProgress)
          .then(resolve, reject);
        return;
      }
      if (res.statusCode !== 200) {
        res.resume();
        reject(new Error('HTTP ' + res.statusCode));
        return;
      }
      const total = parseInt(res.headers['content-length'] || '0', 10) || 0;
      let received = 0;
      let lastSent = 0;
      const out = fs.createWriteStream(dest);
      res.on('data', (chunk) => {
        received += chunk.length;
        const now = Date.now();
        if (now - lastSent > 300) {
          lastSent = now;
          try { onProgress(received, total); } catch {}
        }
      });
      res.pipe(out);
      out.on('finish', () => out.close(() => {
        try { onProgress(received, total); } catch {}
        if (total && received !== total) reject(new Error('size mismatch'));
        else resolve(received);
      }));
      out.on('error', reject);
      res.on('error', reject);
    });
    req.setTimeout(60000, () => req.destroy(new Error('timeout')));
    req.on('error', reject);
  });
}

ipcMain.handle('ma:downloadAndRunSetup', async (_event, url, name) => {
  if (!isInstalledBuild()) return { ok: false, error: 'not-installed' };
  if (setupDownloadRunning) return { ok: false, error: 'busy' };
  const safeName = String(name || 'MyAlbum_Setup.exe').replace(/[^A-Za-z0-9._-]/g, '_');
  if (!/_Windows_Setup\.exe$/i.test(safeName)) return { ok: false, error: 'bad-name' };
  setupDownloadRunning = true;
  const dest = path.join(app.getPath('temp'), safeName);
  try {
    await downloadFileFollow(String(url), dest, 5, (received, total) => {
      sendToRenderer('ma:updateProgress', {
        received, total,
        percent: total ? Math.min(100, Math.round(received * 100 / total)) : null,
      });
    });
    const child = spawn(dest, [], { detached: true, stdio: 'ignore' });
    child.unref();
    setTimeout(() => app.quit(), 800);
    return { ok: true };
  } catch (e) {
    console.warn('setup download failed', e.message);
    try { fs.unlinkSync(dest); } catch {}
    return { ok: false, error: String(e.message || 'error') };
  } finally {
    setupDownloadRunning = false;
  }
});

// v2.0.6: 포터블 자동 다운로드 — 새 포터블 exe를 다운로드 폴더로 받고 폴더를 연다.
// 실행 중인 파일 교체는 하지 않는다 (사용자가 새 파일을 직접 실행).
ipcMain.handle('ma:downloadPortable', async (_event, url, name) => {
  if (isInstalledBuild()) return { ok: false, error: 'installed' };
  if (setupDownloadRunning) return { ok: false, error: 'busy' };
  const safeName = String(name || 'MyAlbum_Windows.exe').replace(/[^A-Za-z0-9._-]/g, '_');
  if (!/_Windows\.exe$/i.test(safeName) || /_Windows_Setup\.exe$/i.test(safeName)) {
    return { ok: false, error: 'bad-name' };
  }
  setupDownloadRunning = true;
  const dir = app.getPath('downloads');
  let dest = path.join(dir, safeName);
  // 같은 이름이 있으면 덮어쓰지 않고 (1), (2)… 를 붙인다
  if (fs.existsSync(dest)) {
    const ext = path.extname(safeName);
    const base = safeName.slice(0, -ext.length);
    for (let i = 1; i < 100; i++) {
      const cand = path.join(dir, `${base} (${i})${ext}`);
      if (!fs.existsSync(cand)) { dest = cand; break; }
    }
  }
  const part = dest + '.part';
  try {
    await downloadFileFollow(String(url), part, 5, (received, total) => {
      sendToRenderer('ma:updateProgress', {
        received, total,
        percent: total ? Math.min(100, Math.round(received * 100 / total)) : null,
      });
    });
    fs.renameSync(part, dest);
    shell.showItemInFolder(dest);
    return { ok: true, path: dest, name: path.basename(dest) };
  } catch (e) {
    console.warn('portable download failed', e.message);
    try { fs.unlinkSync(part); } catch {}
    return { ok: false, error: String(e.message || 'error') };
  } finally {
    setupDownloadRunning = false;
  }
});
