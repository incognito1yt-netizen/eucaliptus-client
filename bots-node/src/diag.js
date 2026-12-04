'use strict'

const { decodePatch, binarize, segment, similarity, ascii } = require('./captcha')
const { looksLikeCaptcha, looksLikeVerification, splitAddress } = require('./bot')

let passed = 0
let failed = 0

function check (name, condition, detail) {
  if (condition) {
    passed++
    console.log(`PASS ${name}`)
  } else {
    failed++
    console.log(`FAIL ${name}${detail ? ': ' + detail : ''}`)
  }
}

function syntheticMap () {
  const colors = new Uint8Array(128 * 128)
  colors.fill(1)
  for (let y = 40; y < 60; y++) {
    for (let x = 20; x < 29; x++) colors[y * 128 + x] = 5
    for (let x = 40; x < 49; x++) colors[y * 128 + x] = 5
  }
  return colors
}

function main () {
  console.log('== bots-node diagnostics ==')

  // 1. Raw map patch (1.20+ format): width * height bytes, row-major.
  const width = 8
  const height = 4
  const data = Buffer.alloc(width * height)
  for (let i = 0; i < data.length; i++) data[i] = i % 7
  const canvas = decodePatch({ columns: width, rows: height, x: 10, y: 20, data })
  check('map: raw patch offset', canvas[20 * 128 + 10] === 0 && canvas[21 * 128 + 11] === 2)
  check('map: raw patch row-major', canvas[23 * 128 + 17] === 3 && canvas[20 * 128 + 17] === 0)

  // 2. Binarize + segment on a synthetic captcha.
  const colors = syntheticMap()
  const ink = binarize(colors)
  check('ocr: binarize', ink !== null && ink[50 * 128 + 22] === 1 && ink[10 * 128 + 10] === 0)
  const glyphs = segment(ink)
  check('ocr: two glyphs', glyphs.length === 2, `got ${glyphs.length}`)
  if (glyphs.length === 2) {
    check('ocr: identical glyphs match', similarity(glyphs[0], glyphs[1]) > 0.99)
  }
  check('ascii: renders', ascii(colors, 16).split('\n').length === 8)

  // 3. Prompt detection: CraftCube sends ANTIBOT - WERYFIKACJA in the action bar.
  check('prompt: verification detected', looksLikeVerification('redANTIBOT - WERYFIKACJA'))
  check('prompt: verification is not a captcha', !looksLikeCaptcha('ANTIBOT - WERYFIKACJA', false))
  check('prompt: captcha in chat', looksLikeCaptcha('CAPTCHA: wpisz kod z mapy', true))
  check('prompt: type-the-word', looksLikeCaptcha('Type the word you see on the map.', false))
  check('prompt: plain chat ignored', !looksLikeCaptcha('ktoś napisał antibot na czacie', true))

  // 4. Address parsing: a missing port must stay unset so SRV works.
  const [host, port] = splitAddress('craftcube.pl')
  check('address: srv host', host === 'craftcube.pl' && port === null)
  const [host2, port2] = splitAddress('127.0.0.1:25566')
  check('address: explicit port', host2 === '127.0.0.1' && port2 === 25566)

  console.log(`== ${passed} passed, ${failed} failed ==`)
  process.exitCode = failed === 0 ? 0 : 1
}

main()