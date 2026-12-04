'use strict'

const fs = require('fs')
const path = require('path')

const TIME = new Intl.DateTimeFormat('pl-PL', {
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hour12: false
})

/**
 * Console + file logger shared by the whole batch.
 *
 * Every line goes to stdout (so the terminal shows it live) and to
 * `logs/bots-YYYYMMDD-HHmmss.log`. The last 500 lines are kept in memory for
 * the interactive `logs` command.
 */
class Logger {
  constructor (dir) {
    this.dir = dir
    fs.mkdirSync(dir, { recursive: true })
    const stamp = new Date().toISOString().replace(/[-:T]/g, '').slice(0, 15)
    this.file = path.join(dir, `bots-${stamp}.log`)
    this.stream = fs.createWriteStream(this.file, { flags: 'a' })
    this.lines = []
    this.line(`${'# Eucaliptus bots-node ' + new Date().toISOString()}`)
  }

  get filePath () {
    return this.file
  }

  line (text, color) {
    const stamp = TIME.format(new Date())
    const entry = `${stamp} ${text}`
    this.lines.push(entry)
    if (this.lines.length > 500) this.lines.shift()
    this.stream.write(entry + '\n')
    const prefix = color ? `\x1b[${color}m` : ''
    const suffix = color ? '\x1b[0m' : ''
    console.log(`${prefix}${entry}${suffix}`)
  }

  info (text) { this.line(text) }
  warn (text) { this.line(text, '33') }
  error (text) { this.line(text, '31') }
  chat (text) { this.line(text, '36') }

  tail (count = 20) {
    return this.lines.slice(-Math.max(1, Math.min(200, count)))
  }

  close () {
    try { this.stream.end() } catch (err) { /* already closed */ }
  }
}

module.exports = { Logger }