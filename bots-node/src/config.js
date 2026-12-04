'use strict'

const fs = require('fs')
const path = require('path')

const DEFAULTS = {
  server: 'localhost:25565',
  version: '1.21.11',
  count: 1,
  prefix: 'bot',
  delayMs: 600,
  password: '',
  autoAuth: true,
  logDir: 'logs',
  captchaDir: 'captcha'
}

const USAGE = `Eucaliptus bots-node

Uzycie:
  node src/index.js [opcje]

Opcje:
  --server <host[:port]>   adres serwera (SRV dziala, gdy portu nie podasz)
  --version <wersja>       wersja protokolu, np. 1.21.11
  --count <n>              liczba botow (1-100)
  --prefix <tekst>         prefiks nickow
  --delay <ms>             przerwa miedzy botami
  --password <haslo>       haslo do /register i /login
  --no-auth                wylacza auto /register i /login
  --log-dir <katalog>      katalog logow (domyslnie logs)
  --captcha-dir <katalog>  katalog map/template'ow captchy
  --config <plik>          plik JSON z konfiguracja (domyslnie config.json)
  --help                   ta pomoc

W trybie interaktywnym dostepne sa komendy: help, status, logs, chat,
captcha, verify, restart, stop, quit.
`

function load (argv) {
  const root = path.join(__dirname, '..')
  const configFlag = argv.indexOf('--config')
  const configPath = configFlag >= 0 && argv[configFlag + 1]
    ? argv[configFlag + 1]
    : path.join(root, 'config.json')

  let file = {}
  if (fs.existsSync(configPath)) {
    try {
      file = JSON.parse(fs.readFileSync(configPath, 'utf8'))
    } catch (err) {
      throw new Error(`Nie moge wczytac ${configPath}: ${err.message}`)
    }
  }

  const config = { ...DEFAULTS, ...file }
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i]
    const next = () => argv[++i]
    switch (arg) {
      case '--server': config.server = next(); break
      case '--version': config.version = next(); break
      case '--count': config.count = parseInt(next(), 10); break
      case '--prefix': config.prefix = next(); break
      case '--delay': config.delayMs = parseInt(next(), 10); break
      case '--password': config.password = next(); break
      case '--no-auth': config.autoAuth = false; break
      case '--log-dir': config.logDir = next(); break
      case '--captcha-dir': config.captchaDir = next(); break
      default: break
    }
  }
  return config
}

module.exports = { DEFAULTS, USAGE, load }