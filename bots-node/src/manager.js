'use strict'

const path = require('path')
const { EucaBot } = require('./bot')
const { CaptchaStore } = require('./captcha')
const { Logger } = require('./logger')

const NAME_CHARS = 'abcdefghijklmnopqrstuvwxyz0123456789'

class BotManager {
  constructor (config) {
    this.config = config
    this.root = path.join(__dirname, '..')
    this.logger = new Logger(resolve(this.root, config.logDir || 'logs'))
    this.captcha = new CaptchaStore(resolve(this.root, config.captchaDir || 'captcha'), this.logger)
    this.bots = []
    this.timers = []
  }

  start () {
    this.stopAll()
    const total = Math.max(1, Math.min(100, Number(this.config.count) || 1))
    const delay = Math.max(0, Number(this.config.delayMs) || 0)
    const used = new Set()
    this.logger.info(`# start ${total} x ${this.config.version} na ${this.config.server}`)
    for (let i = 0; i < total; i++) {
      const bot = new EucaBot(this.config, makeName(this.config.prefix, used), this.logger, this.captcha)
      this.bots.push(bot)
      const timer = setTimeout(() => bot.start(), i * delay)
      this.timers.push(timer)
    }
    return this.bots.length
  }

  stopAll () {
    for (const timer of this.timers) clearTimeout(timer)
    this.timers = []
    for (const bot of this.bots) bot.stop()
    this.bots = []
  }

  online () {
    return this.bots.filter(bot => bot.online).length
  }

  sendChat (target, message) {
    const matched = this.match(target)
    let sent = 0
    for (const bot of matched) if (bot.sendChat(message)) sent++
    const result = matched.length === 0
      ? `Brak bota online: ${target || '*'}`
      : `Wyslano do ${sent}/${matched.length} botow`
    this.logger.info('Bot: ' + result)
    return result
  }

  solveCaptcha (target, answer) {
    const matched = this.match(target)
    let solved = 0
    for (const bot of matched) if (bot.solveCaptcha(answer)) solved++
    const result = matched.length === 0
      ? `Brak bota online: ${target || '*'}`
      : `Captcha: ${solved}/${matched.length} (${answer})`
    this.logger.info('Bot: ' + result)
    return result
  }

  forceVerify (target) {
    const matched = this.match(target)
    for (const bot of matched) bot.startVerification('recznie')
    return matched.length === 0 ? `Brak bota: ${target || '*'}` : `Weryfikacja: ${matched.length} botow`
  }

  match (target) {
    const who = String(target || '').trim()
    const all = who === '' || who === '*'
    const prefix = who.toLowerCase()
    return this.bots.filter(bot => bot.online && (all ||
      bot.name.toLowerCase() === prefix || bot.name.toLowerCase().startsWith(prefix)))
  }

  statusLines () {
    if (this.bots.length === 0) return ['bezczynny - wpisz start']
    return this.bots.map(bot => {
      const pos = bot.position()
      const where = pos ? `${pos.x.toFixed(1)} ${pos.y.toFixed(1)} ${pos.z.toFixed(1)}` : '-'
      const flags = []
      if (bot.verifying) flags.push('weryfikacja')
      if (bot.captchaPending) flags.push('captcha')
      return `${bot.name} | ${bot.status} | ${where} | ${bot.held()}` +
        (flags.length ? ' | ' + flags.join(', ') : '')
    })
  }

  summary () {
    return `online ${this.online()}/${this.bots.length}`
  }
}

function makeName (prefix, used) {
  const head = String(prefix || 'bot').toLowerCase().replace(/[^a-z0-9_]/g, '').slice(0, 10) || 'bot'
  let name
  do {
    let tail = ''
    for (let i = 0; i < 8; i++) tail += NAME_CHARS[Math.floor(Math.random() * NAME_CHARS.length)]
    name = (head + '_' + tail).slice(0, 16)
  } while (used.has(name))
  used.add(name)
  return name
}

function resolve (root, p) {
  return path.isAbsolute(p) ? p : path.join(root, p)
}

module.exports = { BotManager }