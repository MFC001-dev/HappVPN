// Native JS resource editing: no Wine, no signing certificate required.
const fs = require('node:fs');
const path = require('node:path');
const R = require('resedit');
module.exports = async function(context) {
  if (context.electronPlatformName !== 'win32') return;
  const target = path.join(context.appOutDir, `${context.packager.appInfo.productFilename}.exe`);
  const exe = R.NtExecutable.from(fs.readFileSync(target), {ignoreCert: true});
  const resources = R.NtExecutableResource.from(exe);
  const ico = R.Data.IconFile.from(fs.readFileSync(path.join(context.packager.projectDir, 'packaging/icon.ico')));
  const groups = resources.entries.filter(e => e.type === 14).map(e => ({id:e.id, lang:e.lang}));
  if (!groups.length) groups.push({id:1, lang:1033});
  for (const group of groups) R.Resource.IconGroupEntry.replaceIconsForResource(resources.entries, group.id, group.lang, ico.icons.map(i => i.data));
  for (const vi of R.Resource.VersionInfo.fromEntries(resources.entries)) {
    vi.setFileVersion(1, 0, 43, 0, 1033);
    vi.setProductVersion(1, 0, 43, 0, 1033);
    vi.setStringValues({lang:1033, codepage:1200}, {ProductName:'HappVPN', FileDescription:'HappVPN', OriginalFilename:'HappVPN.exe', InternalName:'HappVPN'});
    vi.outputToResourceEntries(resources.entries);
  }
  resources.outputResource(exe);
  fs.writeFileSync(target, Buffer.from(exe.generate()));
  console.log('HappVPN icon and metadata embedded (native resource editor).');
};
