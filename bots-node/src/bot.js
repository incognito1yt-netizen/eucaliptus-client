'use strict'

const mineflayer = require('mineflayer')

const CAPTCHA_WORDS = /(captcha|przepisz kod|kod z obraz|wpisz kod|type the word|word you see)/i
const VERIFY_WORDS = /(antibot|antybot|weryfikacj|verification|verify)/i
const AUTH_REGISTER = /(register|zarejestruj|rejestracja|\/reg)/i
const AUTH_LOGIN = /(login|zaloguj|logowanie|\/l )/i

function looksLikeCaptcha (text, fromChat) {
  if (!text) return false
  if (/captcha/i.test(text)) return true
  if (fromChat) return false
  return CAPTCHA_WORDS.test(text) && !/^captcha: /i.test(text)
}

function looksLikeVerification (text) {
  return !!text && VERIFY_WORDS.test(text)
}

/**
 * One mineflayer connection.
 *
 * mineflayer owns the protocol, physics, collisions, vehicles and tick_end, so
 * this class only adds what the server actually judges a bot by: readable logs,
 * a reaction to anti-bot / captcha prompts, auto /register + /login, and map
 * captcha OCR with operator learning.
 */
class EucaBot {
  constructor (config, name, logger, captcha) {
    this.config = config
    this.name = name
    this.log = logger
    this.captcha = captcha
    this.bot = null
    this.status = 'laczenie'
    this.startedAt = Date.now()

    this.lastSource = new Map()
    this.lastAuthAt = 0
    this.captchaPending = false
    this.captchaPrompt = ''
    this.lastCaptcha = null
    this.lastMapUse = 0
    this.mapTries = 0

    this.verifying = false
    this.verifyStarted = 0
    this.verifyBaseYaw = 0
    this.verifyBasePitch = 0
    this.verifyTimer = null
    this.verifyLastJump = 0
    this.verifyStartPos = null
    this.heldLabel = ''
  }

  get online () {
    return this.status === 'online'
  }

  start () {
    const [host, port] = splitAddress(this.config.server)
    this.log.info(`${this.name}: laczenie: ${host}:${port || 25565} (${this.config.version})`)
    try {
      const options = {
        host,
        username: this.name,
        version: this.config.version,
        auth: 'offline',
        hideErrors: true,
        checkTimeoutInterval: 60000
      }
      // Leaving port unset keeps minecraft-protocol's SRV lookup enabled.
      if (port) options.port = port
      this.bot = mineflayer.createBot(options)
    } catch (err) {
      this.status = 'blad: ' + err.message
      this.log.error(`${this.name}: ${this.status}`)
      return
    }
    this.attach()
  }

  attach () {
    const bot = this.bot

    bot.once('login', () => {
      this.status = 'online'
      this.log.info(`${this.name}: online na ${this.config.server} (${this.config.version})`)
    })

    bot.once('spawn', () => {
      const p = bot.entity.position
      this.log.info(`${this.name}: spawn ${fmtPos(p)}`)
    })

    bot.on('title', (text, type) => this.handleText(text, type === 'subtitle' ? 'podtytul' : 'tytul'))
    bot.on('actionBar', (msg) => this.handleText(msg && msg.toString ? msg.toString() : String(msg), 'actionbar'))
    bot.on('messagestr', (message, position) => {
      const source = position === 'chat' ? 'czat' : position === 'system' ? 'system' : 'actionbar'
      this.handleText(message, source)
    })

    bot.on('forcedMove', () => this.onForcedMove())
    bot.on('death', () => this.log.warn(`${this.name}: zginieto`))
    bot.on('heldItemChanged', (item) => {
      const label = item ? (item.displayName || item.name) + (item.count > 1 ? ` x${item.count}` : '') : 'pusto'
      if (label !== this.heldLabel) {
        this.heldLabel = label
        this.log.info(`${this.name}: trzyma: ${label}`)
      }
    })

    bot.on('kicked', (reason) => {
      const text = readable(reason)
      this.status = 'rozlaczony: ' + text
      this.log.warn(`${this.name}: kicked: ${text}`)
    })
    bot.on('error', (err) => {
      this.log.error(`${this.name}: blad: ${err.message}`)
    })
    bot.on('end', (reason) => {
      if (this.status.startsWith('rozlaczony')) return
      this.status = reason ? 'rozlaczony: ' + reason : 'rozlaczony'
      this.log.warn(`${this.name}: ${this.status}`)
      this.stopVerification('koniec polaczenia')
    })

    bot._client.on('map', (packet) => this.onMap(packet))

    if (this.config.autoAuth && this.config.password) {
      this.log.info(`${this.name}: auto-auth aktywne`)
    }
  }

  handleText (raw, source) {
    if (!raw) return
    const text = String(raw).replace(/\s+/g, ' ').trim()
    if (!text) return
    const now = Date.now()
    const previous = this.lastSource.get(source)
    if (previous && previous.text === text && now - previous.at < 30000) return
    this.lastSource.set(source, { text, at: now })
    const shortened = text.length > 220 ? text.slice(0, 220) + '...' : text
    this.log.chat(`${this.name}: ${source}: ${shortened}`)

    if (looksLikeCaptcha(text, source === 'czat')) {
      this.onCaptchaPrompt(text)
    } else if (looksLikeVerification(text)) {
      this.startVerification(text)
    } else {
      this.maybeAutoAuth(text)
    }
  }

  maybeAutoAuth (text) {
    if (!this.config.autoAuth || !this.config.password) return
    const now = Date.now()
    if (now - this.lastAuthAt < 10000) return
    const register = AUTH_REGISTER.test(text)
    const login = AUTH_LOGIN.test(text)
    if (register && !login) {
      this.lastAuthAt = now
      this.log.info(`${this.name}: auth: /register`)
      this.bot.chat(`/register ${this.config.password} ${this.config.password}`)
    } else if (login) {
      this.lastAuthAt = now
      this.log.info(`${this.name}: auth: /login`)
      this.bot.chat(`/login ${this.config.password}`)
    }
  }

  // --------------------------------------------------------------- verification

  /**
   * Anti-bot plugins reject a client that never moves. Once a verification
   * prompt is seen the bot patrols a small area with real physics (mineflayer
   * collides with the platform), sweeps its look and retries the captcha map.
   * It stops after a real teleport (verification passed) or 60 s.
   */
  startVerification (reason) {
    if (this.verifying || !this.bot) return
    this.verifying = true
    this.verifyStarted = Date.now()
    this.verifyLastJump = 0
    this.verifyBaseYaw = this.bot.entity ? this.bot.entity.yaw : 0
    this.verifyBasePitch = this.bot.entity ? this.bot.entity.pitch : 0
    this.verifyStartPos = this.bot.entity ? this.bot.entity.position.clone() : null
    this.log.info(`${this.name}: weryfikacja: ${shorten(reason)} - symuluje ruch`)
    this.verifyTimer = setInterval(() => this.verifyTick(), 100)
  }

  verifyTick () {
    if (!this.verifying) return
    const bot = this.bot
    if (!bot || !bot.entity) return
    const elapsed = Date.now() - this.verifyStarted
    if (elapsed > 60000) {
      this.stopVerification('timeout 60 s')
      return
    }
    const forward = Math.floor(elapsed / 1500) % 2 === 0
    bot.setControlState('forward', forward)
    bot.setControlState('back', !forward)
    const yaw = this.verifyBaseYaw + Math.sin(elapsed / 700) * 0.35
    const pitch = Math.max(-0.6, Math.min(0.5, this.verifyBasePitch + Math.sin(elapsed / 500) * 0.2))
    bot.look(yaw, pitch, true).catch(() => {})
    if (elapsed - this.verifyLastJump > 3500) {
      this.verifyLastJump = elapsed
      bot.setControlState('jump', true)
      setTimeout(() => {
        try { bot.setControlState('jump', false) } catch (err) { /* ended */ }
      }, 180)
    }
    if (Date.now() - this.lastMapUse > 3000 && this.mapTries < 20) {
      this.tryOpenMap()
    }
  }

  stopVerification (reason) {
    if (!this.verifying) return
    this.verifying = false
    if (this.verifyTimer) {
      clearInterval(this.verifyTimer)
      this.verifyTimer = null
    }
    if (this.bot) {
      try {
        this.bot.setControlState('forward', false)
        this.bot.setControlState('back', false)
        this.bot.setControlState('jump', false)
      } catch (err) { /* ended */ }
    }
    this.log.info(`${this.name}: weryfikacja zakonczona (${reason})`)
  }

  onForcedMove () {
    if (!this.verifying || !this.bot || !this.bot.entity) return
    const pos = this.bot.entity.position
    const dist = this.verifyStartPos ? pos.distanceTo(this.verifyStartPos) : 0
    if (dist > 8) this.stopVerification('teleport serwera')
  }

  // ------------------------------------------------------------------- captcha

  onCaptchaPrompt (text) {
    const first = !this.captchaPending
    this.captchaPending = true
    this.captchaPrompt = text
    if (first) this.log.info(`${this.name}: captcha: ${shorten(text)}`)
    this.startVerification(text)
    this.tryOpenMap()
  }

  tryOpenMap () {
    const bot = this.bot
    if (!bot || !bot.inventory) return
    const now = Date.now()
    if (now - this.lastMapUse < 3000) return
    this.lastMapUse = now
    this.mapTries++
    try {
      const map = bot.inventory.items().find(item => /filled_map|_map$|^map$/.test(item.name))
      if (map && map.slot >= 36 && map.slot <= 44) {
        bot.setQuickBarSlot(map.slot - 36)
      }
      bot.activateItem()
    } catch (err) {
      // inventory not ready / hand empty: harmless during verification
    }
  }

  onMap (packet) {
    if (!this.captchaPending && !this.verifying) return
    if (!packet || !packet.columns) return
    const preview = this.captcha.read(packet)
    if (preview.glyphs.length === 0) {
      this.log.warn(`${this.name}: captcha: mapa bez czytelnych znakow (${packet.columns}x${packet.rows})`)
      return
    }
    this.lastCaptcha = preview
    const word = this.captcha.solve(preview.colors)
    this.captchaPending = true
    if (!this.captchaPrompt) this.captchaPrompt = 'mapa'
    this.log.info(`${this.name}: captcha: mapa ${packet.columns}x${packet.rows}, ${preview.glyphs.length} znakow`)
    this.log.info(this.captchaAscii(preview.colors))
    if (word) {
      this.log.info(`${this.name}: captcha: rozwiazano jako ${word}`)
      this.bot.chat(word)
      this.captchaPending = false
    } else {
      const dir = this.captcha.dumpSamples(preview.colors, preview.glyphs, 'operator')
      this.log.warn(`${this.name}: captcha: nie znam fontu${dir ? ' - zapisano ' + dir : ''}`)
      this.log.warn(`${this.name}: wpisz: captcha ${this.name} <slowo z obrazka>`)
    }
  }

  captchaAscii (colors) {
    const { ascii } = require('./captcha')
    return '\n' + ascii(colors, 64)
  }

  solveCaptcha (answer) {
    if (!answer || !this.bot) return false
    const text = String(answer).trim()
    if (!text) return false
    this.bot.chat(text)
    if (this.lastCaptcha) this.captcha.learn(text, this.lastCaptcha.colors)
    this.captchaPending = false
    this.lastCaptcha = null
    this.log.info(`${this.name}: captcha: wyslano ${text}`)
    return true
  }

  // --------------------------------------------------------------------- misc

  sendChat (message) {
    if (!this.bot || !this.online) return false
    const text = String(message || '').trim()
    if (!text) return false
    this.bot.chat(text.length > 256 ? text.slice(0, 256) : text)
    this.log.info(`${this.name}: wyslano: ${text}`)
    return true
  }

  position () {
    if (!this.bot || !this.bot.entity) return null
    return this.bot.entity.position
  }

  held () {
    return this.heldLabel || 'pusto'
  }

  stop () {
    this.stopVerification('stop')
    if (this.bot) {
      try { this.bot.quit() } catch (err) { /* already gone */ }
    }
  }
}

function splitAddress (address) {
  const text = String(address || '').trim()
  const colon = text.lastIndexOf(':')
  if (colon > 0 && /^\d+$/.test(text.slice(colon + 1))) {
    return [text.slice(0, colon), parseInt(text.slice(colon + 1), 10)]
  }
  return [text || 'localhost', null]
}

function readable (reason) {
  if (!reason) return 'brak powodu'
  if (typeof reason === 'string') return cleanColor(reason)
  const parts = []
  collectStrings(reason, parts)
  if (parts.length > 0) {
    const text = cleanColor(parts.join(' '))
    if (text.trim()) return text.trim()
  }
  try { return cleanColor(JSON.stringify(reason)) } catch (err) { return String(reason) }
}

/** Minecraft kick reasons are NBT/components; pull every visible string out of them. */
function collectStrings (node, out, depth = 0) {
  if (node == null || depth > 12) return
  if (typeof node === 'string') { out.push(node); return }
  if (Array.isArray(node)) {
    for (const value of node) collectStrings(value, out, depth + 1)
    return
  }
  if (typeof node !== 'object') return
  if (typeof node.value === 'string') { out.push(node.value); return }
  for (const [key, value] of Object.entries(node)) {
    if (key === 'type') continue
    collectStrings(value, out, depth + 1)
  }
}

function cleanColor (text) {
  return String(text).replace(/\u00a7./g, '').replace(/\s+/g, ' ')
}

function shorten (text) {
  const value = String(text || '').replace(/\s+/g, ' ').trim()
  return value.length > 120 ? value.slice(0, 120) + '...' : value
}

function fmtPos (pos) {
  return `${pos.x.toFixed(2)} ${pos.y.toFixed(2)} ${pos.z.toFixed(2)}`
}

module.exports = { EucaBot, looksLikeCaptcha, looksLikeVerification, splitAddress }