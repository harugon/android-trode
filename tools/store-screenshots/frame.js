// アプリの画面に見出しと端末の枠を付けて、1080x1920（透過なしの PNG）にする
//   node frame.js <画面の画像のフォルダ> <出力先のフォルダ> <ja-JP か en-US>（出力先の中に、その言語のフォルダを作る）
// ブラウザは入っている Chrome を使う。別の場所のものは CHROME_PATH で渡す
const fs = require('fs')
const path = require('path')
const { pathToFileURL } = require('url')
const { chromium } = require('playwright-core')

const THEMES = {
  tape: { bg: '#FF5E94', fg: '#241C20', sub: '#241C20', edge: '#241C20' },
  paper: { bg: '#F3ECEE', fg: '#241C20', sub: '#5b4d53', edge: '#241C20' },
  soil: { bg: '#241C20', fg: '#F6EDF0', sub: '#d9c8ce', edge: '#54444b' }
}
const LANGUAGES = ['ja-JP', 'en-US']
const url = (...parts) => pathToFileURL(path.resolve(...parts)).href
const headingFont = url(__dirname, '../../app/src/main/res/font/google_sans_flex.ttf')
const japaneseFont = url(__dirname, 'node_modules/@fontsource-variable/noto-sans-jp/index.css')

// 画面と同じ座標（幅1080）で描くステータスバー。撮るときに消してあるので、時刻も並びも毎回同じになる
const STATUS_BAR = `<svg viewBox="0 0 1080 140" fill="#636063">
<text x="82" y="78" font-size="37" font-family="Heading" font-weight="450">10:00</text>
<path d="M949.5 80 930 56.5a31 31 0 0 1 39 0z"/><path d="M990 47h10v4h2a3 3 0 0 1 3 3v24a3 3 0 0 1-3 3h-14a3 3 0 0 1-3-3V54a3 3 0 0 1 3-3h2z"/></svg>`

function page(shot, language, image) {
  const theme = THEMES[shot.theme]
  const [title, subtitle] = shot[language]
  const radius = Math.round(shot.width * 0.155)
  // 地図を写したものには、地図のデータの出典を入れる（市区町村の図は、画面の中に出典がある）
  const credit = shot.map ? '<small>© OpenMapTiles © OpenStreetMap contributors</small>' : ''
  return `<!doctype html><html lang="${language}"><meta charset="utf-8"><link rel="stylesheet" href="${japaneseFont}"><style>
@font-face { font-family: Heading; src: url(${headingFont}); font-weight: 100 1000 }
* { margin: 0; box-sizing: border-box }
body { width: 1080px; height: 1920px; overflow: hidden; text-align: center; background: ${theme.bg}; font-family: Heading, 'Noto Sans JP Variable' }
h1 { margin-top: 88px; font-size: 76px; font-weight: 800; line-height: 1.2; letter-spacing: -.01em; white-space: nowrap; color: ${theme.fg} }
p { margin-top: 20px; font-size: 38px; font-weight: 500; line-height: 1.4; color: ${theme.sub} }
small { position: absolute; top: 276px; left: 0; width: 100%; font-size: 19px; opacity: .75; color: ${theme.sub} }
div { position: relative; width: ${shot.width + 28}px; margin: 56px auto 0; padding: 14px; background: ${theme.edge}; border-radius: ${radius + 14}px }
svg { position: absolute; top: 14px; left: 14px; width: ${shot.width}px }
img { display: block; width: ${shot.width}px; border-radius: ${radius}px }
</style><h1><span>${title}</span></h1><p><span>${subtitle}</span></p>${credit}<div><img src="${url(image)}">${STATUS_BAR}</div></html>`
}

async function main([input, output, language]) {
  if (!input || !output || !LANGUAGES.includes(language)) throw new Error(`使い方: node frame.js <画面の画像のフォルダ> <出力先のフォルダ> <${LANGUAGES.join(' か ')}>`)
  const shots = JSON.parse(fs.readFileSync(path.join(__dirname, 'shots.json'), 'utf8'))
  const browser = await chromium.launch(process.env.CHROME_PATH ? { executablePath: process.env.CHROME_PATH } : { channel: 'chrome' })
  const temporary = path.join(__dirname, '.frame.html')
  try {
    const tab = await browser.newPage({ viewport: { width: 1080, height: 1920 } })
    const folder = path.join(output, language)
    fs.rmSync(folder, { recursive: true, force: true })
    fs.mkdirSync(folder, { recursive: true })
    for (const shot of shots) {
      const image = path.join(input, `${shot.name}.png`)
      if (!fs.existsSync(image)) throw new Error(`${image} がありません`)
      fs.writeFileSync(temporary, page(shot, language, image))
      await tab.goto(url(temporary))
      await tab.evaluate(() => document.fonts.ready)
      const widest = await tab.evaluate(() => Math.max(...[...document.querySelectorAll('span')].map(e => e.getBoundingClientRect().width)))
      if (widest > 1020) throw new Error(`${language} ${shot.name}: 見出しが画像の幅に収まりません（${Math.round(widest)}px）`)
      await tab.screenshot({ path: path.join(folder, `${shot.name}.png`) })
      console.log(`${language}/${shot.name}`)
    }
  } finally {
    fs.rmSync(temporary, { force: true })
    await browser.close()
  }
}

main(process.argv.slice(2)).catch(e => { console.error(e.message); process.exit(1) })
