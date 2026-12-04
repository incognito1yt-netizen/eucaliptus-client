# obfuscator

Build-time narzędzie ASM dla Eucaliptusa. Działa na wyjściu zadania `jar`
(named / Yarn), tuż przed `remapJar`. ProGuard został usunięty — całą robotę
robi ten moduł.

## Co robi

1. **Renamer** — klasy i wybrane składowe dostają krótkie nazwy (`a`, `b`, ...).
   Wszystkie referencje przepisuje `ClassRemapper`, a nazwy pakietów zostają
   (m.in. `StreamProofEngine` sprawdza `startsWith("com.eucaliptus.")`).
2. **Szyfrowanie stringów** — każdy `LDC "string"` w ciele metody staje się
   `ObfStrings.d(LDC "<base64>")`; klasa deszyfrująca jest wstrzykiwana jako
   `com/eucaliptus/client/runtime/ObfStrings`.
3. **Czyszczenie metadanych** — usuwany jest `SourceFile`, `SourceDebugExtension`,
   tablica zmiennych lokalnych i `MethodParameters`, żeby dekompilator nie
   wypisywał oryginalnej nazwy pliku `.java` ani nazw parametrów (`reachDistance`,
   `killAura`) obok zmienionych klas i metod. `LineNumberTable` zostaje (stack
   trace nadal ma sens).

## Zakres nazw

| obszar | klasy | składowe |
| --- | --- | --- |
| wolne pakiety: `bot`, `command`, `config`, `gui`, `hud`, `keybind`, `render`, `rotation`, `util` | zmieniane | pełny zestaw (patrz niżej) |
| `license/**` | zmieniane | **nie** — Gson wiąże pola `LicenseConfig` po nazwie, a ścieżka `integrity.dat` jest pakietowa |
| `module/**`, `ai/**` | zmieniane (nazwy **stabilne**, wyliczane z SHA-256 oryginału) | tylko `private` pola/metody i `static` metody |
| `mixin/**` | zmieniane; `mixins.json` i `plugin` są przepisywane | **nie** — handlery zostają czytelne dla debugowania |
| `runtime/**` | zmieniane **poza** `NativeBodyHooks` | **nie** — DLL JVMTI woła metody po nazwie |
| `EucaliptusClient` | nie | nie — entrypoint Fabric wołany po nazwie metody |
| `NativeBodyHooks` | nie — `eucaliptus_loader.dll` ładuje ją po literalnej nazwie |
| `com/corz`, `gg/corz`, `corzbot`, `de/neo/uhcbot` | nie | nie — natywny qvm rozwiązuje nazwy; i tak są już nieczytelne |

`module/**` dostało **stabilne** nazwy (10 liter z SHA-256 pełnej nazwy klasy),
a nie licznik per build. Powód: lista modułów żyje w payloadzie licencji, który
jest generowany niezależnie od konkretnego builda. Dzięki stabilnym nazwom
payload pozostaje ważny między rebuildami i dodanie jednego modułu nie
przesuwa nazw wszystkich pozostałych. Build wypisuje mapę
`build/obf/obfuscation-map.json`; payload generuje się z
`--map build/obf/obfuscation-map.json` (patrz `licensing/README.md`).

Wolne pakiety: zmieniane są

- `private` metody i pola — nigdy nie są częścią kontraktu zewnętrznego,
- `static` metody — rozwiązywane po jawnym właścicielu, nie przez nadpisywanie,
- nieprywatne metody instancyjne klasy `final`, której cała hierarchia leży
  w modzie i której żaden przodek nie deklaruje tej metody — czyli prawdziwe
  liście, niczego nie nadpisujące.

Dzięki temu metody nadpisujące Minecraft/Fabric (ekrany, `Runnable`,
`AutoCloseable`, ...), enumy, rekordy i interfejsy zostają nietknięte.

Stringi, które zawierają **pełną nazwę** zmienianej klasy (np.
`ModuleManager.BUNDLED_MODULES`, `Test1MixinPlugin.VM_RUNTIME`) są przepisywane
na nową nazwę przed zaszyfrowaniem. Dzięki temu rename klas nie zostawia
martwych `Class.forName`.

## Dlaczego jest stabilny na tym kliencie

- Transformacja jest **stack-neutralna** (push String → `(String)String`) i nie
  tworzy nowych celów skoku, więc oryginalny `StackMapTable` i `max_stack`
  zostają poprawne — `ClassWriter(0)`, zero `COMPUTE_FRAMES`, zero `VerifyError`.
- Stringi adnotacji mixin (`@At`, `method`, `targets`) nie są `LDC` i nie są
  ruszane — `remapJar` nadal je widzi. Dlatego szyfrowanie stringów objęło też
  `mixin/**`.
- Argumenty `invokedynamic` (lambdy, `makeConcatWithConstants`) nie są `LDC`;
  uchwyty `Handle` są remapowane przez ASM, a nazwy syntetycznych ciał lambd
  (`lambda$...`) nie są zmieniane.
- Deszyfrator robi `.intern()`, więc `==` na literałach i `switch` po stringach
  zachowują semantykę.
- Metody `native` nie są zmieniane (JNA `Native.register`) — dotyczy m.in.
  `UnlimitedFileDeleter.UnlockAndForceDeleteW` w wolnym pakiecie `util`.
- `InvokeDynamicInsnNode.bsm`/`bsmArgs` remapuje ASM; nie ma ręcznych nazw do
  synchronizacji.

Weryfikacja po buildzie: statyczny link-check całego jara (każda referencja do
klasy/składowej musi się rozwiązać). Wynik dla tego repo: **0 nowych błędów**
(124 „dangling” wpisy w `gg/corz` istnieją już w oryginalnym jarze — to
generowany protobuf/grpc z opcjonalnymi zależnościami).

## Wpięcie w Gradle

`settings.gradle`:
```groovy
include 'obfuscator'
project(':obfuscator').projectDir = file('_extras/obfuscator')
```

`build.gradle` (root):
```
jar ─► obfuscate ─► remapJar (+ pieczęć integrity.dat) ─► build/libs/*.jar
```

`obfuscate` uruchamia `com.eucaliptus.obfuscator.Main <jar> <out.jar>`.
Po `remapJar` build wypisuje `[license-integrity] gate digest <hex>` i zapisuje
go do `build/libs/integrity-digest.txt`; tę wartość ustawia się w workerze jako
`EXPECTED_GATE_DIGEST`.

## Uruchomienie ręczne

```powershell
.\gradlew.bat :obfuscator:obfJar
java -jar _extras\obfuscator\build\libs\obfuscator-all.jar <in.jar> <out.jar>
```

Trzeci argument (opcjonalny) to dodatkowe prefiksy pakietów wyłączonych
z renaming **i** ze szyfrowania, oddzielone przecinkami.

## Czego świadomie nie robi

- Nie renumeruje pakietów (payload, `mixins.json`, `fabric.mod.json` i
  `StreamProofEngine` polegają na ścieżkach).
- Nie rusza kodu natywnego ani nazw metod `native`.
- Nie robi control-flow flattening / opaque predicates. To nie jest kwestia
  „braku chęci”: każda nowa gałąź wymaga poprawnych wpisów w `StackMapTable`,
  a `ClassWriter.COMPUTE_FRAMES` potrzebuje pełnej hierarchii typów
  (Minecraft + Fabric API + mod). Obfuscator działa na pojedynczym jarze przed
  `remapJar` i tej hierarchii nie ma, więc `COMPUTE_FRAMES` kończy się
  `VerifyError` albo `ClassNotFoundException` przy pierwszym typie MC.
  Włączenie tego wymaga dowiezienia named-jara Minecrafta do zadania
  `obfuscate` i przebiegu `-Xverify:all` po całym jarze w CI. Przy priorytecie
  stabilności zostaje poza zakresem; obecnie realną ochronę czytelności dają
  rename, szyfrowanie stringów i wycięcie nazw zmiennych/parametrów.
- Nie unifikuje stylu `gg/corz` (`IIIII`, `IIiIii`). To vendored, już
  zobfuskowany kod, a jego nazwy rozwiązuje natywny qvm; przepisywanie ich to
  ryzyko bez zysku.
