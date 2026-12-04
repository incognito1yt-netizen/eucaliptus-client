# bots-node

Samodzielne boty do CraftCube/Eucaliptus napisane w Node.js na [mineflayer](https://github.com/PrismarineJS/mineflayer).
To osobny projekt — nie dotyka Javy, Gradle ani `build/libs`, więc można go odpalac równolegle z klientem.

## Dlaczego Node

Mineflayer ma prawdziwą fizykę, kolizje, pojazdy (łódka/wagonik), `tick_end` i ruch 20 Hz.
Dzięki temu bot zachowuje się jak vanilla klient, a nie jak klient, który tylko odpisuje na keepalive.
To była główna przyczyna kicków `ANTIBOT - WERYFIKACJA` w wersji Java.

## Instalacja

```powershell
cd bots-node
npm install
```

Wymagania: Node.js 22+ (sprawdzone na 26.3.0).

## Szybki start

```powershell
copy config.example.json config.json
# wpisz hasło do /register i /login w config.json (opcjonalnie)
node src/index.js --server mc.craftcube.pl --version 1.21.11 --count 1
```

albo bez pliku konfiguracyjnego:

```powershell
node src/index.js --server mc.craftcube.pl --version 1.21.11 --count 1 --password "mojehaslo"
```

Gdy nie podasz portu, mineflayer sam robi lookup SRV (`_minecraft._tcp`), tak jak klient gry.

## Komendy w konsoli

| Komenda | Działanie |
| --- | --- |
| `status` | nick, status, koordynaty, trzymany item, captcha/weryfikacja |
| `logs [n]` | ostatnie n linii logu (domyślnie 30) + ścieżka pliku |
| `chat <bot\|*> <tekst>` | wyślij czat/komendę jako bot |
| `captcha <bot\|*> <slowo>` | wyślij odpowiedź captchy i naucz OCR |
| `verify <bot\|*>` | ręcznie uruchom symulację ruchu |
| `restart` | zatrzymaj i odpal partię od nowa |
| `stop` | zatrzymaj wszystkie boty |
| `quit` | wyjdź |

## Co robi bot

- Loguje **każdą** wiadomość z czatu, action bara, tytułu i podtytułu (z deduplikacją).
- **Auto-auth**: na prośbę o rejestrację/logowanie wysyła `/register <hasło> <hasło>` albo `/login <hasło>` (max raz na 10 s).
- **Antibot/weryfikacja**: gdy zobaczy `ANTIBOT`, `WERYFIKACJA`, `verification` — wchodzi w tryb ruchu:
  - chodzi w przód/tył z prawdziwą fizyką (mineflayer sam liczy kolizje),
  - rozgląda się,
  - skacze co ~3,5 s,
  - co 3 s próbuje otworzyć mapę (`activateItem`),
  - kończy po teleporcie serwera albo po 60 s.
- **Captcha z mapy**: dekoduje packet `map`, robi podgląd ASCII w konsoli, zapisuje `map.png` i glify do `captcha/samples/`, a po podaniu odpowiedzi uczy szablony w `captcha/templates/`. Kolejne captchy w tym samym foncie rozwiązuje sam.
- **Pojazdy/spadanie**: mineflayer sam obsługuje `set_passengers` i fizykę pojazdów, więc bot nie wypada z łódki/wagonika.

## Captcha — jak to działa w praktyce

Gdy bot nie zna fontu, w konsoli pojawi się mapa w ASCII oraz:

```
bot1: captcha: nie znam fontu - zapisano bots-node/captcha/samples/<czas>-operator
bot1: wpisz: captcha bot1 <slowo z obrazka>
```

Wpisz w konsoli:

```
captcha bot1 ABC123
```

Bot wyśle odpowiedź i zapisze glify jako szablony. Po kilku takich próbach następne captchy pójdą same.
Podgląd mapy: `bots-node/captcha/samples/<...>/map.png`, pojedyncze znaki: `glyph_0.png`, `glyph_1.png`, ...

## Logi

```
bots-node/logs/bots-YYYYMMDD-HHmmss.log
```

Na początku jest nagłówek z serwerem, wersją i liczbą botów. Każda linia ma `HH:mm:ss nick: źródło: treść`.

## Diagnostyka

```powershell
npm run diag
```

Sprawdza dekodowanie mapy, binaryzację/segmentację OCR, detekcję promptów i parsowanie adresu (SRV).

## Uwagi

- Konto musi być offline (`auth: 'offline'`), tak jak w kliencie na serwerach non-premium.
- `bots-node/` nie jest częścią builda Gradle — `./gradlew build` go nie dotyka.
- Jeśli serwer nadal kickuje, wklej ostatnie linie z `logs/` — w szczególności action bar i powód `kicked`.

## CraftCube: "Wykryto VPN lub Proxy!"

To nie jest błąd bota. CraftCube sprawdza adres IP i blokuje połączenia z VPN/proxy.
Cloudflare WARP (i podobne) wystarczy, żeby kicked nastąpił 2-3 s po `online`.
Sprawdź:

```powershell
(Invoke-WebRequest -UseBasicParsing https://www.cloudflare.com/cdn-cgi/trace).Content
```

Jeśli w wyniku jest `warp=on`, wyłącz WARP/VPN i połącz ponownie. Ten sam kick
dotknie klienta Java — to warstwa sieciowa, nie protokół bota.