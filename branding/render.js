// Renders every SVG in this folder to PNG at the sizes each platform wants.
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');
const dir = __dirname;
const out = path.join(dir, 'png');
fs.mkdirSync(out, { recursive: true });
const jobs = [
  ['icon-client.svg', [128, 512, 1024]],
  ['icon-discord-server.svg', [512, 1024]],
  ['icon-discord-bot.svg', [512, 1024]],
  ['mark.svg', [512]],
  ['wordmark.svg', [1600]],
  ['wordmark-transparent.svg', [1600]],
];
(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage();
  for (const [file, sizes] of jobs) {
    const svg = fs.readFileSync(path.join(dir, file), 'utf8');
    const m = svg.match(/viewBox="0 0 (\d+) (\d+)"/);
    const [w, h] = [+m[1], +m[2]];
    for (const size of sizes) {
      const scale = size / w;
      await page.setViewportSize({ width: Math.round(w * scale), height: Math.round(h * scale) });
      await page.setContent(`<html><body style="margin:0;background:transparent">
        <img src="data:image/svg+xml;base64,${Buffer.from(svg).toString('base64')}"
             style="width:${w * scale}px;height:${h * scale}px;display:block"></body></html>`);
      const name = file.replace('.svg', '') + `-${Math.round(w * scale)}.png`;
      await page.screenshot({ path: path.join(out, name), omitBackground: true });
    }
  }
  // contact sheet for review
  const imgs = ['icon-client-512.png','icon-discord-server-512.png','icon-discord-bot-512.png'];
  await page.setViewportSize({ width: 1700, height: 1200 });
  const b64 = f => 'data:image/png;base64,' + fs.readFileSync(path.join(out, f)).toString('base64');
  await page.setContent(`<html><body style="margin:0;padding:40px;background:#2b2d31;font-family:sans-serif;color:#ccc">
    <div style="display:flex;gap:40px;align-items:center">
      <img src="${b64(imgs[0])}" width="300">
      <img src="${b64(imgs[1])}" width="300" style="border-radius:50%">
      <img src="${b64(imgs[2])}" width="300" style="border-radius:50%">
      <div style="display:flex;flex-direction:column;gap:16px">
        <img src="${b64(imgs[1])}" width="48" style="border-radius:50%">
        <img src="${b64(imgs[2])}" width="32" style="border-radius:50%">
        <img src="${b64('icon-client-128.png')}" width="32">
      </div>
    </div>
    <img src="${b64('wordmark-1600.png')}" width="1200" style="margin-top:40px;display:block">
  </body></html>`);
  await page.screenshot({ path: path.join(out, 'contact-sheet.png') });
  await browser.close();
})();
