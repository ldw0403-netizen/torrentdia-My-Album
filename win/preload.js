// My Album v2.0.1 — Windows preload bridge (window.MA_ELECTRON)
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('MA_ELECTRON', {
  pickFiles: (kind) => ipcRenderer.invoke('ma:pickFiles', kind),
  pickFolder: (kind) => ipcRenderer.invoke('ma:pickFolder', kind),
  onMassProgress: (cb) => ipcRenderer.on('ma:massProgress', (_e, p) => { try { cb(p); } catch {} }),
  onFilesSaved: (cb) => ipcRenderer.on('ma:filesSaved', (_e, p) => { try { cb(p); } catch {} }),
  deleteFile: (saved) => ipcRenderer.invoke('ma:deleteFile', saved),
  keepScreenOn: (on) => ipcRenderer.send('ma:keepScreenOn', !!on),
  openExternal: (url) => ipcRenderer.send('ma:openExternal', String(url)),
  isFullscreen: () => ipcRenderer.invoke('ma:isFullscreen'),
  toggleFullscreen: () => ipcRenderer.invoke('ma:toggleFullscreen'),
  setFullscreen: (v) => ipcRenderer.invoke('ma:setFullscreen', !!v),
  onFullscreenChanged: (cb) => ipcRenderer.on('ma:fullscreenChanged', (_e, on) => { try { cb(!!on); } catch {} }),
  isInstalled: () => ipcRenderer.invoke('ma:isInstalled'),
  downloadAndRunSetup: (url, name) => ipcRenderer.invoke('ma:downloadAndRunSetup', String(url), String(name || '')),
  downloadPortable: (url, name) => ipcRenderer.invoke('ma:downloadPortable', String(url), String(name || '')),
  onUpdateProgress: (cb) => ipcRenderer.on('ma:updateProgress', (_e, p) => { try { cb(p); } catch {} }),
});
