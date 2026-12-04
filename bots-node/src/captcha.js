'use strict'

const fs = require('fs')
const path = require('path')
const { PNG } = require('pngjs')

const MAP = 128
const GLYPH_W = 16
const GLYPH_H = 24
const MATCH_THRESHOLD = 0.70
const MIN_GLYPH_COLUMNS = 2
const MIN_GLYPH_INK = 6

// Base map colours from MapColor.java (1.16+). The low two bits are the shade.
const BASE_COLORS = [
  [0, 0, 0], [127, 178, 56], [247, 233, 163], [199, 199, 199], [255, 0, 0],
  [160, 160, 255], [167, 167, 167], [0, 124, 0], [255, 255, 255], [164, 168, 184],
  [151, 109, 77], [112, 112, 112], [64, 64, 255], [143, 119, 72], [255, 252, 245],
  [216, 127, 51], [178, 76, 216], [102, 153, 216], [229, 229, 51], [127, 204, 25],
  [242, 127, 165], [76, 76, 76], [153, 153, 153], [76, 127, 153], [127, 63, 178],
  [51, 76, 178], [102, 76, 51], [102, 127, 51], [153, 51, 51], [25, 25, 25],
  [250, 238, 77], [92, 219, 213], [74, 128, 255], [0, 217, 58], [129, 86, 49],
  [112, 2, 0], [209, 177, 161], [159, 82, 36], [149, 87, 108], [112, 108, 138],
  [186, 133, 36], [103, 117, 53], [160, 77, 78], [57, 41, 35], [135, 107, 98],
  [87, 92, 92], [122, 73, 88], [76, 62, 92], [76, 50, 35], [76, 82, 42],
  [142, 60, 46], [37, 22, 16], [189, 48, 49], [148, 63, 97], [92, 25, 29],
  [22, 126, 134], [58, 142, 140], [86, 44, 62], [100, 100, 100], [216, 175, 147],
  [127, 167, 150]
]
const SHADES = [180, 220, 255, 135]

function mapColorRgb (id) {
  if (!id) return [0, 0, 0]
  const base = BASE_COLORS[(id >> 2) & 0x3F] || [0, 0, 0]
  const shade = SHADES[id & 3] / 255
  return base.map(c => Math.max(0, Math.min(255, Math.round(c * shade))))
}

/**
 * Decodes the Map Data packet into a 128x128 palette-index canvas.
 *
 * 1.20+ sends the patch as raw bytes (width * height, row-major) - see
 * MapState.UpdateData#setColorsTo. A few old/plugin servers still send a
 * run-length variant, so a mismatched length falls back to (colour,count)
 * runs where count 0 means 128.
 */
function decodePatch (packet) {
  const canvas = new Uint8Array(MAP * MAP)
  if (!packet || !packet.columns) return canvas
  const width = packet.columns
  const height = packet.rows
  const ox = packet.x
  const oy = packet.y
  const data = packet.data || Buffer.alloc(0)
  const expected = width * height
  let pixels
  if (data.length >= expected) {
    pixels = data
  } else {
    pixels = Buffer.alloc(expected)
    let i = 0
    let out = 0
    while (i < data.length && out < expected) {
      const color = data[i++]
      let run = 1
      if (i < data.length) {
        const count = data[i]
        // raw rows never reach this branch, so a plausible run byte is safe
        if (i + 1 < data.length && count === 0x7F) {
          i++
          run = data[i++] || 128
        } else if (i + 1 < data.length && count > 0) {
          i++
          run = count
        }
      }
      for (let k = 0; k < run && out < expected; k++, out++) pixels[out] = color
    }
  }
  for (let row = 0; row < height; row++) {
    const y = oy + row
    if (y < 0 || y >= MAP) continue
    for (let col = 0; col < width; col++) {
      const x = ox + col
      if (x < 0 || x >= MAP) continue
      canvas[y * MAP + x] = pixels[row * width + col]
    }
  }
  return canvas
}

/** Most frequent non-zero colour is the background; everything else is ink. */
function binarize (colors) {
  if (!colors || colors.length < MAP * MAP) return null
  const histogram = new Uint32Array(256)
  for (let i = 0; i < MAP * MAP; i++) histogram[colors[i]]++
  let background = 0
  let best = -1
  for (let c = 1; c < 256; c++) {
    if (histogram[c] > best) {
      best = histogram[c]
      background = c
    }
  }
  const ink = new Uint8Array(MAP * MAP)
  for (let i = 0; i < MAP * MAP; i++) {
    const c = colors[i]
    ink[i] = c !== 0 && c !== background ? 1 : 0
  }
  return ink
}

function segment (ink) {
  const column = new Uint8Array(MAP)
  for (let x = 0; x < MAP; x++) {
    for (let y = 0; y < MAP; y++) {
      if (ink[y * MAP + x]) { column[x] = 1; break }
    }
  }
  const runs = []
  let start = -1
  for (let x = 0; x < MAP; x++) {
    if (column[x] && start < 0) start = x
    if ((!column[x] || x === MAP - 1) && start >= 0) {
      const end = column[x] ? x : x - 1
      if (end - start + 1 >= MIN_GLYPH_COLUMNS) runs.push([start, end])
      start = -1
    }
  }
  const glyphs = []
  for (const [x0, x1] of runs) {
    let y0 = MAP
    let y1 = -1
    let count = 0
    for (let y = 0; y < MAP; y++) {
      for (let x = x0; x <= x1; x++) {
        if (ink[y * MAP + x]) {
          if (y < y0) y0 = y
          if (y > y1) y1 = y
          count++
        }
      }
    }
    if (y1 < y0 || count < MIN_GLYPH_INK) continue
    glyphs.push(normalize(ink, x0, x1, y0, y1))
  }
  return glyphs
}

function normalize (ink, x0, x1, y0, y1) {
  const out = new Uint8Array(GLYPH_W * GLYPH_H)
  const width = Math.max(1, x1 - x0 + 1)
  const height = Math.max(1, y1 - y0 + 1)
  for (let gy = 0; gy < GLYPH_H; gy++) {
    const sy = y0 + Math.floor(gy * height / GLYPH_H)
    for (let gx = 0; gx < GLYPH_W; gx++) {
      const sx = x0 + Math.floor(gx * width / GLYPH_W)
      out[gy * GLYPH_W + gx] = ink[sy * MAP + sx]
    }
  }
  return out
}

function similarity (a, b) {
  let both = 0
  let either = 0
  for (let i = 0; i < a.length; i++) {
    if (a[i] && b[i]) both++
    if (a[i] || b[i]) either++
  }
  return either === 0 ? 0 : both / either
}

function safeChar (c) {
  return /[a-zA-Z0-9]/.test(c) ? c : 'u' + c.codePointAt(0).toString(16).toUpperCase()
}

function glyphPng (glyph) {
  const png = new PNG({ width: GLYPH_W, height: GLYPH_H })
  for (let y = 0; y < GLYPH_H; y++) {
    for (let x = 0; x < GLYPH_W; x++) {
      const v = glyph[y * GLYPH_W + x] ? 0 : 255
      const i = (y * GLYPH_W + x) * 4
      png.data[i] = v
      png.data[i + 1] = v
      png.data[i + 2] = v
      png.data[i + 3] = 255
    }
  }
  return PNG.sync.write(png)
}

function mapPng (colors) {
  const png = new PNG({ width: MAP, height: MAP })
  for (let y = 0; y < MAP; y++) {
    for (let x = 0; x < MAP; x++) {
      const [r, g, b] = mapColorRgb(colors[y * MAP + x])
      const i = (y * MAP + x) * 4
      png.data[i] = r
      png.data[i + 1] = g
      png.data[i + 2] = b
      png.data[i + 3] = 255
    }
  }
  return PNG.sync.write(png)
}

/** Rough terminal preview: '#' for ink, '.' for background. */
function ascii (colors, width = 64) {
  const ink = binarize(colors)
  if (!ink) return ''
  const stepX = MAP / width
  const height = Math.round(width * 0.5)
  const stepY = MAP / height
  const lines = []
  for (let ry = 0; ry < height; ry++) {
    let line = ''
    for (let rx = 0; rx < width; rx++) {
      let hit = false
      const y0 = Math.floor(ry * stepY)
      const y1 = Math.min(MAP, Math.ceil((ry + 1) * stepY))
      const x0 = Math.floor(rx * stepX)
      const x1 = Math.min(MAP, Math.ceil((rx + 1) * stepX))
      for (let y = y0; y < y1 && !hit; y++) {
        for (let x = x0; x < x1; x++) {
          if (ink[y * MAP + x]) { hit = true; break }
        }
      }
      line += hit ? '#' : '.'
    }
    lines.push(line)
  }
  return lines.join('\n')
}

class CaptchaStore {
  constructor (baseDir, logger) {
    this.baseDir = baseDir
    this.log = logger
    this.templatesDir = path.join(baseDir, 'templates')
    this.samplesDir = path.join(baseDir, 'samples')
    this.templates = null
    this.loadedAt = 0
    fs.mkdirSync(this.templatesDir, { recursive: true })
    fs.mkdirSync(this.samplesDir, { recursive: true })
  }

  /** Returns the decoded canvas + glyphs for a raw map packet. */
  read (packet) {
    const colors = decodePatch(packet)
    const ink = binarize(colors)
    const glyphs = ink ? segment(ink) : []
    return { colors, glyphs }
  }

  solve (colors) {
    const ink = binarize(colors)
    if (!ink) return null
    const glyphs = segment(ink)
    if (glyphs.length === 0) return null
    const known = this.loadTemplates()
    if (known.size === 0) {
      this.dumpSamples(colors, glyphs, 'no-templates')
      return null
    }
    let word = ''
    for (const glyph of glyphs) {
      let best = null
      let bestScore = 0
      for (const [ch, list] of known) {
        for (const template of list) {
          const score = similarity(glyph, template)
          if (score > bestScore) { bestScore = score; best = ch }
        }
      }
      if (!best || bestScore < MATCH_THRESHOLD) {
        this.dumpSamples(colors, glyphs, 'low-confidence')
        return null
      }
      word += best
    }
    return word
  }

  learn (answer, colors) {
    if (!answer || !colors) return false
    const ink = binarize(colors)
    if (!ink) return false
    const glyphs = segment(ink)
    const chars = Array.from(answer)
    if (glyphs.length !== chars.length) return false
    try {
      const stamp = Date.now()
      glyphs.forEach((glyph, i) => {
        const file = path.join(this.templatesDir, `${safeChar(chars[i])}_${stamp}_${i}.png`)
        fs.writeFileSync(file, glyphPng(glyph))
      })
      this.templates = null
      return true
    } catch (err) {
      this.log.warn(`ocr: nie udalo sie zapisac szablonu: ${err.message}`)
      return false
    }
  }

  dumpSamples (colors, glyphs, reason) {
    try {
      const dir = path.join(this.samplesDir, `${Date.now()}-${reason}`)
      fs.mkdirSync(dir, { recursive: true })
      if (colors) fs.writeFileSync(path.join(dir, 'map.png'), mapPng(colors))
      if (glyphs) {
        glyphs.forEach((glyph, i) => fs.writeFileSync(path.join(dir, `glyph_${i}.png`), glyphPng(glyph)))
      }
      return dir
    } catch (err) {
      return null
    }
  }

  loadTemplates () {
    const now = Date.now()
    if (this.templates && now - this.loadedAt < 5000) return this.templates
    const map = new Map()
    let files = []
    try { files = fs.readdirSync(this.templatesDir).filter(f => f.endsWith('.png')) } catch (err) { files = [] }
    for (const name of files) {
      const ch = name.charAt(0)
      try {
        const png = PNG.sync.read(fs.readFileSync(path.join(this.templatesDir, name)))
        const grid = new Uint8Array(GLYPH_W * GLYPH_H)
        for (let y = 0; y < GLYPH_H; y++) {
          const sy = Math.floor(y * png.height / GLYPH_H)
          for (let x = 0; x < GLYPH_W; x++) {
            const sx = Math.floor(x * png.width / GLYPH_W)
            const i = (sy * png.width + sx) * 4
            const grey = png.data[i] + png.data[i + 1] + png.data[i + 2]
            grid[y * GLYPH_W + x] = grey < 3 * 140 ? 1 : 0
          }
        }
        if (!map.has(ch)) map.set(ch, [])
        map.get(ch).push(grid)
      } catch (err) {
        // corrupt template: skip it
      }
    }
    this.templates = map
    this.loadedAt = now
    return map
  }
}

module.exports = {
  MAP,
  CaptchaStore,
  decodePatch,
  binarize,
  segment,
  similarity,
  mapPng,
  glyphPng,
  ascii,
  mapColorRgb,
  safeChar
}