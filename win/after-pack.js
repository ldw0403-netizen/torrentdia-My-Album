// electron-builder afterPack hook.
// signAndEditExecutable=false (no wine/rcedit on Linux) leaves the stock
// Electron icon in the packaged exe, so shortcuts/taskbar showed the atom
// icon. Replace the exe icon resource with the brand icon via resedit
// (pure JS, already in node_modules as an app-builder-lib dependency).
const fs = require('fs');
const path = require('path');
const { NtExecutable, NtExecutableResource, Resource, Data } = require('resedit');

exports.default = async function afterPack(context) {
  if (context.electronPlatformName !== 'win32') return;
  const exePath = path.join(context.appOutDir, `${context.packager.appInfo.productFilename}.exe`);
  const icoPath = path.join(__dirname, 'icon.ico');
  const exe = NtExecutable.from(fs.readFileSync(exePath));
  const res = NtExecutableResource.from(exe);
  const iconFile = Data.IconFile.from(fs.readFileSync(icoPath));
  Resource.IconGroupEntry.replaceIconsForResource(
    res.entries, 1, 1033, iconFile.icons.map((i) => i.data));
  res.outputResource(exe);
  fs.writeFileSync(exePath, Buffer.from(exe.generate()));
  console.log(`  • afterPack: brand icon embedded into ${path.basename(exePath)}`);
};
