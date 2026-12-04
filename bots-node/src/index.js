'use strict'

const readline = require('readline')
const { load, USAGE } = require('./config')
const { BotManager } = require('./manager')

function main () {
  const argv = process.argv.slice(2)
  if (argv.includes('--help') || argv.includes('-h')) {
    console.log(USAGE)
    return
  }

  let config
  try {
    config = load(argv)
  } catch (err) {
    console.error(err.message)
    process.exit(1)
  }

  const manager = new BotManager(config)
  manager.logger.info(`# konfiguracja: ${config.server} ${config.version} x${config.count}` +
    (config.password ? ' (auth)' : ''))
  manager.start()
  console.log(USAGE)

  const rl = readline.createInterface({ input: process.stdin, output: process.stdout, prompt: 'bot> ' })
  rl.prompt()

  const commands = {
    help () {
      console.log(USAGE)
    },
    status () {
      for (const line of manager.statusLines()) console.log(line)
      console.log(manager.summary())
    },
    logs (args) {
      const count = parseInt(args[0], 10) || 30
      for (const line of manager.logger.tail(count)) console.log(line)
      console.log('Log: ' + manager.logger.filePath)
    },
    chat (args) {
      const target = args.shift() || '*'
      const message = args.join(' ')
      console.log(manager.sendChat(target, message))
    },
    captcha (args) {
      const target = args.shift() || '*'
      const answer = args.join(' ')
      console.log(manager.solveCaptcha(target, answer))
    },
    verify (args) {
      console.log(manager.forceVerify(args[0] || '*'))
    },
    restart () {
      manager.logger.info('# restart partii')
      manager.start()
    },
    stop () {
      manager.stopAll()
      console.log('Zatrzymano wszystkie boty')
    },
    quit () {
      manager.stopAll()
      manager.logger.close()
      rl.close()
      process.exit(0)
    }
  }

  rl.on('line', (line) => {
    const trimmed = line.trim()
    if (!trimmed) { rl.prompt(); return }
    const parts = trimmed.split(/\s+/)
    const command = parts.shift().toLowerCase()
    const handler = commands[command]
    if (handler) {
      try {
        handler(parts)
      } catch (err) {
        console.error('Blad komendy: ' + err.message)
      }
    } else {
      console.log(`Nieznana komenda: ${command} (wpisz help)`)
    }
    rl.prompt()
  })

  rl.on('SIGINT', () => commands.quit())
  process.on('SIGINT', () => commands.quit())
  process.on('SIGTERM', () => commands.quit())
}

main()