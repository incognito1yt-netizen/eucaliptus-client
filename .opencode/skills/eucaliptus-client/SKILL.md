---
name: Eucaliptus Client
description: Kompletna wiedza o projekcie Eucaliptus — klient Fabric na Minecraft 1.21.11 (Java 21, Gradle/Loom). Struktura pakietów, konwencje kodu, build i testowanie, rejestracja modułów, HUD i GUI (liquid glass), konfiguracja, iniekcja oraz rzeczy, których nie wolno ruszać. Używaj przy jakiejkolwiek pracy nad tym repozytorium.
---

# Eucaliptus Client

Repozytorium: `C:\Users\uzytk\OneDrive\Desktop\eucaliptus client`
Język odpowiedzi: **polski** (identyfikatory kodu i ścieżki po angielsku).

## ZASADA NADRZĘDNA — NIE odpalaj `graphify update` przy każdej zmianie

**Nie uruchamiaj `python -m graphify update .` (ani `graphify update .`) po każdej zmianie kodu.** To jest główna rzecz, której użytkownik nie chce:

- `graphify update` jest wolny (setki sekund, ekstrakcja AST ~13 tys. plików),
- tworzy **procesy w tle** i szum w konsoli (`[graphify watch] ...`),
- wynik i tak nie jest potrzebny do poprawnej pracy.

Kiedy wolno odpalić aktualizację grafu:

- **tylko na wyraźne życzenie użytkownika** (np. `/graphify`, „zaktualizuj graf", „odśwież graphify"),
- albo gdy użytkownik prosi o zbudowanie/przebudowanie grafu.

W codziennej pracy: **nie** odpalaj nic z `graphify` automatycznie. Jeśli `graphify-out/graph.json` istnieje, do pytań o kod korzystaj z `graphify query "<pytanie>"` (zwraca mały podgraf — szybkie), a do zadań nad plikami po prostu czytaj pliki. Reguła „po zmianie kodu uruchom `graphify update`" **nie obowiązuje** — świadomie z niej zrezygnowano.

## Co to za projekt

Klient **Fabric** na Minecraft **1.21.11**, Java **21**, budowany Gradle + Fabric Loom (Yarn mappings). To klient anarchy z modułami, HUD-em, ClickGUI i iniekcją.

- Wejście: `com.eucaliptus.client.EucaliptusClient`, zarejestrowane jako entrypoint `client` w `src/main/resources/fabric.mod.json` (id `eucaliptus`).
- Rejestracja modułów i HUD jest **ręczna** (bez skanowania adnotacji): nowy moduł = plik w `module/modules/<kategoria>` **oraz** wpis w `ModuleManager`; nowy element HUD = plik w `hud/components` **oraz** wpis w `HudManager.init()`.
- Metadane: `src/main/resources/fabric.mod.json` (mixins: `eucaliptus.client.mixins.json`, `test1.mixins.json`; accessWidener: `eucaliptus.accesswidener`). Uwaga: plik `fabric.mod.json` w **katalogu głównym** to kopia metadata Fabric API, **nie** naszego moda — nie edytować.

## Build i testowanie (Windows, PowerShell)

```powershell
.\gradlew.bat build --offline          # kompilacja + zasoby + JAR (sprawdza się tym)
.\gradlew.bat runClient --offline      # deweloperski klient (do testów wizualnych)
.\gradlew.bat clean build --offline    # przebudowa od zera
```

- JDK: `C:\Program Files\Eclipse Adoptium\jdk-21.0.11.10-hotspot`.
- Artefakty w `build/libs/`.
- **Brak działającego harnessu testowego** (brak JUnit/Kotlin pluginu) — `gradlew test` nic nie robi. Weryfikuj przez `build` + `runClient`.
- Jeśli zmieniamy JAR pod iniekcję: po `build` uruchom `injector\build.ps1` i przeinfiltruj świeży payload.

## Struktura kodu (`src/main/java/com/eucaliptus/client/`)

| Pakiet | Rola |
| --- | --- |
| `EucaliptusClient.java` | wejście moda |
| `module/` | system modułów + `ModuleManager`, `ActionSorter`, `module/setting/Setting` |
| `module/modules/` | moduły wg kategorii: `bot`(1), `combat`(20), `misc`(25), `movement`(14), `render`(34) |
| `hud/` | `HudManager`, `HudElement`, `HudStyle`, `hud/components/*` |
| `gui/` | ekrany (m.in. `gui/eucaliptus/EClickGUI`, `ETheme`, `AutoBuilderScreen`), `gui/HudEditorScreen`, `gui/BotViewScreen` |
| `render/` | `LiquidGlass`, `SkyNebulaRenderer`, `WorldRender3D`, `StreamProofEngine`, `WorldOcclusion`, `AuraRender` |
| `config/` | `ConfigManager` (persystencja) |
| `mixin/` | mixin-y (lista poniżej) |
| `rotation/`, `util/`, `keybind/`, `command/`, `bot/`, `ai/`, `license/`, `runtime/` | wsparcie |

## Moduły — jak dodać nowy (często tu jest błąd)

1. Utwórz klasę w `module/modules/<kategoria>/<Modul>.java` rozszerzającą `Module`, z konstruktorem bezargumentowym.
2. **Zarejestruj** — `ModuleManager` tworzy moduły tylko z dwóch źródeł:
   - listy z **odszyfrowanego payloadu licencyjnego** (`init(List<String>)`),
   - tablicy **`BUNDLED_MODULES`** w `ModuleManager.java` (fallback dla modułów wkompilowanych w JAR).
   Nowy moduł musi trafić do `BUNDLED_MODULES` (pełna nazwa klasy jako `String`), inaczej **nigdy nie powstanie** i nie będzie w GUI.
   Mechanizm `init()` sam pomija duplikaty, więc dodanie do `BUNDLED_MODULES` jest bezpieczne nawet gdy payload zna moduł.
3. Ustawienia: klasy `Setting` z `module/setting/Setting`; **każdy nowy typ `Setting` musi być obsłużony w `ConfigManager.load` ORAZ `save`**, inaczej nie zapisze się/odczyta.

Przykład błędu: `Scaffold` istniał i kompilował się, ale nie był w żadnej z list → nie było go w GUI (naprawione przez dodanie do `BUNDLED_MODULES`).

## Rotacja (SilentRotation / CraftCube)

- `rotation/SilentRotation` — slot rotacji „tylko dla serwera": `set(yaw,pitch,action)` = natychmiastowa, `steer(yaw,pitch,speed,snapToGcd,craftCube)` = wygładzana co klatkę (`speed/50` st./ms), `queueAction(runnable)` = akcja po wysłaniu zafałszowanego pakietu ruchu, `clear()` = łagodny powrót do kamery.
- `rotation/CraftCubeRotation` — profil „craftcube": easing ostatnich stopni, twardy limit `MAX_STEP = 25°/tick`, blokada GCD (siatka myszy), tremor 1 GCD; `AIM_TOLERANCE = 4°` — atak/stawianie dopiero po wyrównaniu.
- Wzorzec w module (KillAura, AutoTrap, AutoWeb, KnockbackWeb, Scaffold): wybierz cel, `steer(..., speed, true, true)`, sprawdź `MathHelper.wrapDegrees(aim - SilentRotation.getYaw()) <= AIM_TOLERANCE`, potem `queueAction(() -> place/hit)`.
- CraftCube **nie** działa w pojeździe/elytrze/riptide (mixin tam nie podmienia looku) — moduł musi wtedy `SilentRotation.clear()`.
- `Scaffold` (`module/modules/movement`) ma tryby `Silent` (instant), `Client` (widoczny), `CraftCube` (wygładzany, z ustawieniem `Rotate Speed`) i `Off`; w trybie CraftCube blok jest blokowany (`craftTarget/craftHit`) aż do wyrównania lub utraty ważności.

## Liquid glass (ClickGUI + HUD)

Efekt szkła „liquid glass" (mleczna, wygięta tafla odbijająca tło):

- Renderer: `render/LiquidGlass.java` — `capture()` kopiuje framebuffer do tekstury pozaekranowej, `drawAt(...)` rysuje panel **natychmiastowym `RenderPass`** (GUI w 1.21.11 jest odroczone — `Screen.render` tylko *rejestruje*, `GuiRenderer` flushuje przy `GameRenderer.render`). Dzięki temu szkło widzi tło ze światem, a widgety flushują się na wierzchu.
- Shadery: `assets/eucaliptus/shaders/core/liquid_glass.vsh/.fsh` (+ `gui_blit.*`, `sky_nebula.*`). Pipeline budowany leniwie, **nigdy** przez `RenderPipelines.register`; awaria shadera wycisza efekt (fallback) zamiast przerywać reload zasobów.
- Przełącznik: `ETheme.glassEnabled()/setGlassEnabled()/toggleGlass()`, zapisywany w configu jako `gui_glass`; przycisk jest w popupie profilu obok „Self Destruct" i swatchy motywu.
- Ważne: `renderBackground` w `EClickGUI` rysuje **natychmiastową ciemną zasłonę** (scrim), żeby szkło ją przechwyciło; gdy szkło wyłączone → `super.renderBackground` (vaniliowy blur).
- HUD korzysta z tego samego shadera przez `HudStyle.card()` / `HudStyle.rowCard()` + `LiquidGlass.capture()` w `HudManager.onRender()`.

## HUD

- `HudManager.onRender(DrawContext, RenderTickCounter)` — pętla po widocznych `HudElement`; pomija `EClickGUI`, `HudEditorScreen`, `BotViewScreen`.
- Nowy element: klasa w `hud/components/` **oraz** instancja w `HudManager.init()` — inaczej się nie pojawi.
- Karty rysuje `HudStyle.card(...)`, wiersze listy modułów `HudStyle.rowCard(...)` (pieczone tekstury + fallback przy braku alokacji).

## Konfiguracja

- `config/ConfigManager` zapisuje do `<run>/config/eucaliptus/default.json` (klucze typu `gui_glass`).
- Nowe typy `Setting` → obsłużyć w `load` i `save`.

## Mixiny

- Każdy mixin musi być wypisany w `src/main/resources/eucaliptus.client.mixins.json` (`defaultRequire: 1`) **oraz** w `fabric.mod.json` (lista `mixins`).
- Uwaga ze stanu repo: `MixinPlayerEntity.java` istnieje w pakiecie mixin, ale **nie jest** wypisany w `eucaliptus.client.mixins.json` — zweryfikuj przed użyciem.
- Access widener: `src/main/resources/eucaliptus.accesswidener` (nowe wpisy dodawać tam).

## Iniekcja / licencja

- Iniekcja jest **w pełni in-process**: brak plaintext JAR na dysku, brak `mods/`, brak flag JVM/`-javaagent`, brak wpisu na liście modów Fabric, brak nowych pól w klasach docelowych; payload jest szyfrowany (EXE) + JNI loader `com/corz/client/qvm/Runtime.java`.
- Klient i iniekcja **nie mają robić nic w `%TEMP%`**.
- Skrypt buildu payloadu: `injector/build.ps1`.

## Czego NIE ruszać (katalogi/pliki poza zakresem)

- `src_veltra/` — referencyjna implementacja innego klienta; **nie importować** do `src/main`.
- `gui_backup/` — stare kopie HUD/GUI.
- Jary w katalogu głównym (`Veltragossa.jar`, `donetsk-testing.jar`), `src.zip`, zdekompilowane klasy `net/` — scratch, nie źródła.
- `native/`, `best client/native/` — nie dotykać.
- Katalog `Temp/` — czyjeś/eksperymentalne kopie innych klientów.

## Inne ważne rzeczy

- **Deferred GUI 1.21.11**: `Screen.render`/`renderBackground` tylko *rejestrują* w `GuiRenderState`; natychmiastowe efekty (szkło, scrim) trzeba rysować własnym `RenderPass` wewnątrz ekstrakcji GUI.
- Shadery GLSL kompilują się **w runtime** — błąd składni wycisza efekt bez crasha; szukaj w `run/logs/latest.log`.
- Defender: `vm.dll` = fałszywy alarm `Trojan:Win32/Kepavll!rfn`; dodane wyłączenia (Prism + drzewa `run`), natywne pliki pre-wypakowane do `...\config\eucaliptus\runtime\native\windows-x86_64\`.
- Katalog `visuals/` to drugi moduł (auravisuals) z własnymi shaderami — przydatny jako wzorzec `MirageGlassPipeline`/`FramebufferBlitter`.
- W repo jest `graphify-out/` (graf wiedzy) — do pytań o kod używaj `graphify query`, ale **nie aktualizuj grafu automatycznie** (patrz ZASADA NADRZĘDNA).
