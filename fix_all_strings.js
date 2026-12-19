const fs = require('fs');
const files = {
  'values-tr': '%1$s yüklendi 🚀',
  'values-de': '%1$s hochgeladen 🚀',
  'values-es': '%1$s subido 🚀',
  'values-fr': '%1$s téléchargé 🚀',
  'values-ko': '%1$s 업로드됨 🚀'
};
for (const [dir, str] of Object.entries(files)) {
  const p = require('node:path').join(__dirname, 'app/src/main/res', dir, 'strings.xml');
  let fd;
  try {
    fd = fs.openSync(p, fs.constants.O_RDWR | fs.constants.O_NOFOLLOW);
  } catch (err) {
    if (err.code === 'ENOENT') continue;
    throw err;
  }
  try {
    if (!fs.fstatSync(fd).isFile()) throw new Error('Expected a regular resource file');
    const content = fs.readFileSync(fd, 'utf8');
    if (/\bname\s*=\s*["']msg_file_uploaded["']/.test(content)) continue;
    const end = content.lastIndexOf('</resources>');
    if (end < 0) throw new Error('Missing closing resources tag');
    const offset = Buffer.byteLength(content.slice(0, end));
    const tail = Buffer.from(`    <string name="msg_file_uploaded">${str}</string>\n${content.slice(end)}`);
    for (let pos = 0; pos < tail.length;) {
      const written = fs.writeSync(fd, tail, pos, tail.length - pos, offset + pos);
      if (!written) throw new Error('Incomplete resource write');
      pos += written;
    }
  } finally {
    fs.closeSync(fd);
  }
}
console.log('Done');
