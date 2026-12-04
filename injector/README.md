# Eucaliptus – wstrzykiwanie do działającej gry (JVMTI + body hooks)

Ten katalog zawiera wtrysk klienta do **już uruchomionego** Minecrafta (Fabric),
bez kopiowania do `mods/` i bez restartu gry.

```
eucaliptus_loader.dll    - payload JVMTI (hooki + retransformacja + watchdog)
EucaliptusInjector.exe   - mały GUI-wtrysk: znajduje javaw.exe i jar, ładuje DLL
loader_dll.cpp           - źródło payloadu
injector.cpp             - źródło GUI-wtrysku
build.ps1                - kompilacja obu (MSVC + JDK 21)
```

## Jak to działa

Wtrysk ma dwie warstwy.

### 1. Klient jako zwykły „mod” w loaderze gry

`loader_dll.cpp` odnajduje przez JVMTI loader Fabric (Knot), wywołuje jego publiczne
`addUrlFwd(URL)` z URL-em `memjar:/client.jar/`, który serwuje wpisy jara klienta
**prosto z pamięci** (protokół + własny indeks ZIP rejestruje `MemJar`), a następnie
ładuje przez niego `com.eucaliptus.client.EucaliptusClient` i uruchamia
`onInitializeClient()`. Dzięki temu wszystko, co rejestruje się z kodu (eventy
Fabric: tick, keybindy, czat, HUD), działa tak samo jak przy normalnym starcie —
bo klasy klienta naprawdę są zdefiniowane przez loader gry, a plik jara nie
istnieje na dysku.

URL celowo kończy się ukośnikiem (tryb „katalogu”). Dzięki temu
`URLClassPath` używa zwykłego `Loader`-a i czyta wpisy przez `openStream()`
bezpośrednio z RAM. Gdyby użyć URL-a typu `jar:` (albo bez ukośnika),
`JarLoader` otworzyłby go przez `JarURLConnection`, a
`URLJarFile.retrieve` **skopiowałby cały jar do `%TEMP%\jar_cache*.tmp`** —
dokładnie ten plaintext na dysku, którego unikamy (a przy zablokowanym temp
klasa w ogóle nie zostałaby znaleziona).

DLL woła `onInitializeClient()` ze swojego wątku roboczego. `EucaliptusClient`
tworzy wtedy od razu wszystkie managery (miksiny mogą ich potrzebować), a resztę
startu — rejestrację eventów, bramę licencji — przekłada przez
`MinecraftClient.execute` na wątek klienta. Bez tego pierwszy tick mógł wystartować
przed sprawdzeniem licencji (czat: „brak sprawdzenia”).

Keybind GUI jest osobnym przypadkiem: Fabric (`KeyBindingHelper`) odmawia
rejestracji po inicjalizacji `GameOptions` (`IllegalStateException`), a przy wtrysku
do działającej gry zawsze jest już po niej — dlatego Right Shift nie otwierał GUI.
`EucaliptusClient.guiKeyPressed` czyta więc klawisz wprost z GLFW
(`InputUtil.isKeyPressed`) z własnym wykrywaniem zbocza, a zarejestrowany keybind
Fabric używa tylko przy normalnym starcie z `mods/` (tam zostaje też przebindowywalny
w Opcjach).

### 2. Hooki w ciałach metod (zamiast mixinów)

Mixinów nie da się tu użyć: przepisują klasę w chwili jej ładowania, a w działającej
grze `MinecraftClient`, `PlayerEntity`, `Input`... są już załadowane. Zamiast tego DLL:

1. włącza `ClassFileLoadHook` (JVMTI),
2. wywołuje `RetransformClasses` na klasach docelowych,
3. w hooku oddaje bajty przetworzone przez
   `com.eucaliptus.client.runtime.NativeBodyHooks.transform(...)`.

Transformer **nie dodaje żadnej metody ani pola** — wstawia wyłącznie
`invokestatic` do naszego dispatchera: na początku ciała metody, przy wywołaniu
wskazanym przez `@At(INVOKE)` albo przed `RETURN`. To jest legalne na stockowym
HotSpot (zakaz dotyczy dodawania/usuwania członków), a całość jest w pełni
odwracalna: oryginalne bajty są zapamiętywane i przywracane.

Cele **nie są zahardkodowane**. Dla każdego hooka czytana jest klasa mixina z jara
(np. `MixinMinecraftClient`) i z jej adnotacji `@Mixin` / `@Inject` odczytywany jest
docelowy typ i metoda. W jarze z `remapJar` nazwy są już intermediary
(`net/minecraft/class_310`, `method_1523(Z)V`), więc pasują do działającej gry bez
refmapy. Deskryptor docelowej metody jest wyprowadzany z samego handlera (`@Inject`),
a dla `@ModifyArg` z jawnie podanego `method = "..."`; refleksja po klasie docelowej
jest tylko fallbackiem.

## Obsługiwane hooki

Przeniesiono **wszystkie 33** mixiny z handlerami `@Inject`/`@ModifyArg` (z 34 w
`eucaliptus.client.mixins.json`). Jedyny wyjątek to `MixinInGameHud`: przy wtrysku
HUD rysuje `HudRenderCallback`, więc jego port podwajałby nakładkę — dlatego
świadomie go nie ma.

Rodzaje hooków (`NativeBodyHooks.Kind`):

| Kind | Odpowiednik mixina | Zachowanie |
|---|---|---|
| `HEAD_VOID` | `@At("HEAD")` | dispatcher `void`, reszta metody leci dalej |
| `HEAD_CANCEL` | `@At("HEAD")`, `cancellable` | `true` zwraca się z metody |
| `HEAD_RETURN` | `@At("HEAD")`, `CallbackInfoReturnable` | zwraca nadpisanie albo `null` (= oryginał) |
| `TAIL_VOID` | `@At("RETURN")` | dispatcher przed każdym `RETURN` |
| `RETURN_VALUE` | `@At("RETURN")`, `cancellable` | dostaje i podmienia wartość zwracaną |
| `INVOKE_BEFORE` | `@At("INVOKE", shift=BEFORE)` | dispatcher przed wskazanym wywołaniem |
| `INVOKE_AFTER` | `@At("INVOKE", shift=AFTER)` | dispatcher po wskazanym wywołaniu |
| `HEAD_REPLACE_ARG` | `@ModifyArg` | podmienia parametr docelowej metody u jej wejścia |

Przykłady najbardziej nośnych hooków:

| Mixin → cel | Co robi |
|---|---|
| `MixinClientPlayerEntityRotation#applySilentRotation` → `sendMovementPackets` HEAD | podmiana yaw/pitch na kąty silent-aim przed pakietem ruchu |
| `MixinClientPlayerEntityRotation#restoreSilentRotation` → `sendMovementPackets` RETURN | przywrócenie kątów + wypuszczenie odroczonego hita |
| `MixinClientPlayerEntityRotation#applyMovementMods` → `Input.tick()` INVOKE_AFTER | TargetStrafe / Speed / NoWeb jeszcze w tym samym ticku |
| `MixinClientPlayerInteractionManager` → `attackEntity`/`interactBlock`/... | Knockback Displacement, crit particles, Safe Anchor, W-Tap, Spear |
| `MixinHeldItemRenderer` → `MatrixStack.push()` AFTER i `renderItem(...)` BEFORE | View Model (placement, transform, swing) |
| `MixinMinecraftClient#streamProofCapturePass` → `GameRenderer.render` BEFORE | dodatkowa klatka do okna przechwytywania |

HUD, czat-komendy i keybindy **nie potrzebują** hooków — idą przez eventy Fabric
(`HudRenderCallback`, `ClientSendMessageEvents`, ...).

## Ograniczenia

- Body-only nie dodaje członków, więc stan per-obiekt (np. „czy ten pakiet udaje
  silent rotation”) trzymają statyczne dispatchery, nie pola w klasie docelowej.
- Nowe hooki muszą używać jednego z ośmiu `Kind` powyżej; `@Redirect`,
  `@ModifyVariable`, `@WrapOperation` i `@ModifyArgs` nie są obsługiwane (żaden
  mixin w projekcie ich nie używa).
- Argumenty referencyjne dispatcherów są zawsze `Object`, więc deskryptor
  `invokestatic` jest stabilny niezależnie od zmian nazw intermediary.

## Dodanie hooka

1. W `NativeBodyHooks.defineHooks()` dodaj `new Spec("<klasa mixina>", "<handler>",
   Kind.HEAD_VOID | HEAD_RETURN | ..., "<nazwa dispatchera>")`. Dla hooków
   call-site (`INVOKE_BEFORE`/`INVOKE_AFTER`) `@At.target` i `ordinal` są czytane
   automatycznie; dla `HEAD_REPLACE_ARG` parametr wybierany jest po typie argumentu
   handlera.
2. Dodaj `public static` dispatcher o parametrach: prymitywy dokładnie jak w metodzie
   docelowej, każdy typ referencyjny jako `Object` (dzięki temu deskryptor jest
   stabilny). Dla `HEAD_RETURN` zwróć wartość docelową albo `null`; dla
   `HEAD_REPLACE_ARG` zwróć nową wartość parametru.
3. Zbuduj `.\gradlew.bat build` i przekompiluj DLL (`build.ps1`).
4. Reguła ProGuard `-keep class com.eucaliptus.client.runtime.** { *; }` już pilnuje,
   żeby nazwy dispatcherów i pole `panic` przetrwały obfuskację.

## Assety (fonty, tekstury) przy wtrysku

Wtryskiwany jar nie jest modem Fabric, więc loader nie udostępnia jego `assets/`.
Bez tego każdy niestandardowy font (`eucaliptus:suisse`, `:noweikony`, `:lohisek`)
rozwiązuje się do „brakującego glifu” i HUD rysuje rząd prostokątów czytanych jako
`00000000`.

`com.eucaliptus.client.runtime.InjectedResourcePack` zamyka tę lukę bez dotykania
wnętrzności gry: rozpakowuje `assets/` z jara do katalogu runtime
(`<gra>/config/eucaliptus/runtime/resourcepacks/injected` + generowany `pack.mcmeta`)
i rejestruje go jako wbudowany pack Fabric
(`ResourceManagerHelper.registerBuiltinResourcePack`, `ALWAYS_ENABLED`), po czym na
wątku klienta woła `reloadResources()`. Całość jest jednorazowa i w pełni
w `try/catch`; gdy się nie powiedzie, `DonetskFonts` zostaje na foncie vanilla, więc
HUD pozostaje czytelny zamiast pokazywać `00000000`. Katalog runtime jest usuwany
przy Self Destruct i na shutdown hooku.

Uwaga: rejestracja packa trafia do `HashSet` Fabric, który przegląda reload
zasobów — dlatego rejestracja i przeładowanie biegną na wątku klienta
(`MinecraftClient.execute`), a nie na wątku roboczym rozpakowującym pliki.

## Samozniszczenie

`Self Destruct` → `EucaliptusClient.selfDestruct()` → `NativeBodyHooks.requestPanic()`.
Wątek-watchdog w DLL (co 250 ms) wtedy:

1. ustawia tryb „oddawaj oryginały”,
2. `RetransformClasses` przywraca każdą tkniętą klasę do bajtów sprzed wtrysku,
3. wyłącza `ClassFileLoadHook`,
4. usuwa `eucaliptus_inject.log` i `eucaliptus_jar_path.txt`,
5. zwalnia środowisko JVMTI i wyładowuje DLL.

Po tym w klasach gry nie zostaje ani jedna wstawiona instrukcja.

## Budowanie

```powershell
.\gradlew.bat build
powershell -ExecutionPolicy Bypass -File .\injector\build.ps1
```

`build.ps1` sam znajduje JDK (przez `-Jdk` / `JAVA_HOME` / domyślną ścieżkę Adoptium)
oraz `vcvars64.bat` (przez `vswhere`).

## Użycie

1. Uruchom Minecrafta (Fabric 1.21.11) normalnie.
2. Uruchom `injector\EucaliptusInjector.exe` (najlepiej jako administrator).
3. Injector odszyfrowuje wbudowany DLL i zapisuje go w ukrytym, losowo nazwanym
   katalogu `eucaliptus_runtime_<pid>\` obok `.exe` (nigdy `%TEMP%`). Jar klienta
   trafia tam **wyłącznie jako szyfrogram** (`EUC1`); loader odszyfrowuje go
   w pamięci i udostępnia Fabricowi przez URL `memjar:/client.jar/` obsługiwany
   z RAM (własny indeks ZIP, bez `JarLoader`), więc **plaintextowy jar nigdy nie
   istnieje na dysku — także w `%TEMP%`**. `eucaliptus_jar_path.txt` wskazuje
   szyfrogram i jest kasowany zaraz po wczytaniu.

`EucaliptusInjector.exe` jest **samowystarczalny** — DLL (`eucaliptus_loader.dll`)
i jar klienta są w nim wbudowane jako zasoby **zaszyfrowane AES-256-CBC**.
Wydobycie zasobu przez Resource Hacker / `strings` daje same szyfrogramy; klucz
jest odmaskowywany dopiero w `injector.cpp` / `loader_dll.cpp`. Gdyby inny
komponent JVM zajął już globalny `URLStreamHandlerFactory` (wtedy `memjar:` jest
niedostępny), loader awaryjnie zapisuje odszyfrowany jar na dysk (ukryty) — to
jedyny przypadek, w którym plaintext pojawia się na dysku; jest kasowany przy
Self Destruct.

## Natywna VM corz (`vm.dll`), `%TEMP%` i Defender

AutoBuilder corz **wymaga** swojej natywnej VM: `gg.corz.IIIIli.<clinit>`
wywołuje `Runtime.loadVm(...)`, a `Runtime.run/runI/...` obsługuje
`invokedynamic` (odszyfrowywanie łańcuchów) niemal w całym porcie. Bez tej
biblioteki klasy corz nie mają jak wystartować.

Oryginalny `com.corz.client.qvm.Runtime` kopiował dołączony, niepodpisany
`vm.dll` przez `File.createTempFile(...)` **do `%TEMP%`** i wołał
`System.load(...)`. To łamało zasadę „nic w `%TEMP%`” i było wzorcem, na który
reaguje Defender (`Get-MpThreatDetection` pokazywał `Temp\qvm*.dll`).

Dlatego ten projekt **zastępuje tę klasę** własną implementacją
(`src/main/java/com/corz/client/qvm/Runtime.java`), z identycznymi deklaracjami
`native` (więc symbole JNI w `vm.dll` wiążą się bez zmian), która:

- wybiera bibliotekę dla danej platformy i wypakowuje ją **atomowo** do
  `<gameDir>/config/eucaliptus/runtime/native/<os>-<arch>/`,
- nigdy nie dotyka `%TEMP%` (pliki tymczasowe `.part` powstają w tym samym
  katalogu, żeby rename został na jednym wolumenie),
- nie rzuca wyjątku z `<clinit>`: nieudane ładowanie trafia do
  `Runtime.loadError()`, a `Test1MixinPlugin` czyta to i wyłącza AutoBuilder,
  zamiast wywalić `ExceptionInInitializerError` w środku mixina.

Do jar-a trafia **tylko** `windows-x86_64/vm.dll` (klient jest windowsowy);
`libvm.so` i `libvm.dylib` są wykluczone w `build.gradle`.

### Ważne: to nie jest fałszywy alarm

`vm.dll` jest **wykrywany po zawartości**, nie po ścieżce. Test: skopiowanie
go poza `%TEMP%` (np. do `%LOCALAPPDATA%`) kończy się tak samo —
`Trojan:Win32/Kepavll!rfn`, a Defender blokuje nawet *odczyt* pliku. Czyli
żadna zmiana katalogu ani szyfrowanie „w spoczynku” tego nie omija: plik musi
istnieć na dysku, żeby `System.load` go załadował, a wtedy skaner go blokuje.

Bez wykluczenia w Defenderze AutoBuilder **nie wystartuje** — pokaże
„natywny runtime corz niedostępny”, a reszta klienta działa normalnie.
Odblokowanie to świadoma decyzja użytkownika, jedna z dwóch:

```powershell
# 1. Wykluczenie katalogu runtime klienta (wymaga uprawnień administratora).
Add-MpPreference -ExclusionPath "<gameDir>\config\eucaliptus\runtime\native"
```

albo zgłoszenie fałszywego alarmu do Microsoftu
(<https://www.microsoft.com/en-us/wdsi/filesubmission>) i poczekanie na
aktualizację sygnatur. Nie ma tu obejścia po stronie kodu, które nie byłoby
jednocześnie omijaniem skanera.

## Diagnostyka

- `eucaliptus_runtime_<pid>\eucaliptus_inject.log` obok `.exe` — log payloadu
  (przy buildzie deweloperskim: `injector\eucaliptus_inject.log`). Usuwany przy
  Self Destruct. Kluczowe linie: `Jar dodany do Knot`, `Celow hookow: N`,
  `apply: N/N klas przetransformowanych`.
- `loader nie ma addUrlFwd(URL)` — inny/za stary loader Fabric.
- `AddCapabilities error` — JVM bez JVMTI `can_retransform_classes` (nie-HotSpot).
- `Celow hookow: 0` — nie udało się rozwiązać adnotacji mixinów (sprawdź, czy
  w jarze są klasy `com/eucaliptus/client/mixin/Mixin*.class`).
- Right Shift nie otwiera GUI: sprawdź, czy `assets/eucaliptus/font/suisse.json`
  jest widoczny (`00000000` w HUD = pack nie wstał); klawisz czyta `guiKeyPressed`
  z GLFW, więc działa nawet gdy Fabric odmówił rejestracji keybinda.