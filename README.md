# EtherialInjector

Файловый (fileless) инжектор мода **Etherial Ghost** в уже запущенный Minecraft
(Fabric 1.21.11, Fabric Loader 0.20+). На диск не пишется ни сам мод, ни
пейлоад, ни `Stage1.dll`: всё живёт в памяти целевого процесса.

Старый инжектор из `EtherialGost1.21.11/native/inject` не используется — он
рассчитан на миксины, которых в моде нет.

---

## 1. Про миксины

В чите **нет миксинов**. `src/main/resources/fabric.mod.json` не содержит ключа
`"mixins"`, миксин-конфигов и миксин-классов в проекте нет (это же проверяет
`src/test/java/etherial/ghost/LateAttachMetadataTest`).

Вместо них мод использует:

* `GhostClient` (Fabric `ClientModInitializer`) + Fabric API события;
* два собственных рантайм-хука на рефлексии: `WorldRenderHook.install()` и
  `HandShaderHook.install()`.

Поэтому инжектору не нужны ни JVMTI-retransform, ни хостинг Mixin, ни
подкладывание конфигов. Достаточно положить jar на classpath игры и вызвать
entrypoint — ровно то, что делает обычный запуск Fabric, только без файла.

---

## 2. Как это работает

```
PowerShell (stage0.ps1)
  └─ HTTPS → AES-256-CBC → Assembly.Load(byte[])         ничего на диске
       └─ Stage1.dll (managed)
            ├─ находит javaw.exe с окном "Minecraft"
            ├─ manual map payload.dll в процесс           LoadLibrary не зовётся
            ├─ NtCreateThreadEx(HIDE_FROM_DEBUGGER) → DllMain
            └─ ждёт событие Local\Etherial2Ready / Local\Etherial2Error
                 └─ payload.dll (native, в процессе игры)
                      ├─ JNI_GetCreatedJavaVMs, AttachCurrentThreadAsDaemon
                      ├─ находит Knot (FabricLauncherBase / JVMTI fallback)
                      ├─ достаёт mod.enc из RCDATA и расшифровывает его
                      │    AES-256-GCM в native-памяти ("EGP1"|iv|ct|tag)
                      ├─ MemHandler распаковывает jar в HashMap<String, byte[]>
                      ├─ EtherialMem.addUrlFwd(new URL("mem", "", -1, "/", handler))
                      │    → jar становится элементом classpath Knot
                      ├─ Class.forName("etherial.ghost.GhostClient", knot)
                      ├─ onInitializeClient() → GhostClientImpl.init() на игровом потоке
                      └─ ждёт Local\Etherial2Unload → shutdown() + uninstall()
```

Почему `mem:/` вообще работает: `KnotClassLoader.getResource`,
`getResourceAsStream`, `findResource` и `getRawClassByteArray` сначала
спрашивают `DynamicURLClassLoader` (поле `urlLoader`, Fabric 0.20.1). Тот
разбирает URL через `URLClassPath`, а URL с протоколом не `file`/`jar` и путём,
оканчивающимся на `/`, обслуживается generic-загрузчиком, который дергает наш
`URLStreamHandler` → `URLConnection` → `byte[]`. Ни одного файла.

---

## 3. Сборка

Нужно:

* JDK 21 (для `javac --release 21` и `jni.h`);
* Visual Studio с C++ (x64), `rc.exe` + `cl.exe`;
* .NET Framework 4.x (`csc.exe` есть в Windows);
* собранный мод: `..\EtherialGost1.21.11\build\libs\EtherialGhost-1.21.11-1.0.1.jar`;
* ASM 9.x в Gradle-кэше (`org.ow2.asm:asm`, `asm-tree`, `asm-commons`,
  `asm-util`, `asm-analysis`) — нужен обфускатору.

```powershell
# полная сборка: remapJar -> обфускация -> AES-GCM -> payload.dll -> exe
.\build.ps1

# только инжектор, если jar мода уже собран
.\build.ps1 -SkipMod

# свой watermark (id покупателя) для атрибуции утечек
.\build.ps1 -SkipMod -Watermark 'buyer-12345'

# плюс зашифрованный блоб для хостинга
.\build.ps1 -SkipMod -Pack -Pass 'etherial-2026'
```

Сборка сама:

1. запускает `gradlew remapJar` (тесты мода не нужны инжектору);
2. обфусцирует jar (`tools/Obfuscator.java`): переименование классов,
   шифрование строк/`ConstantValue`/рецептов конкатенации, watermark в
   `META-INF/etherial.wm`;
3. шифрует результат AES-256-GCM в контейнер `EGP1` (`tools/PayloadCipher.java`);
4. генерирует `payload/payload.key` (32 байта, CSPRNG) при первом запуске и
   `payload_key.h` с XOR-обфусцированным ключом;
5. собирает `payload.dll`, `Stage1.dll` и `EtherialInjector.exe`.

`payload/payload.key` — **не коммитить и не раздавать**. Если потерять ключ,
придётся пересобрать `payload.dll` (старый exe перестанет расшифровывать новый
payload, и наоборот).

Результат:

| файл | что это |
| --- | --- |
| `build\EtherialInjector.exe` | готовый GUI-инжектор, всё внутри (UI + Stage1 + payload) |
| `build\payload.dll` | нативный пейлоад (KERNEL32 + `bcrypt.dll` для CNG) |
| `build\Stage1.dll` | managed-загрузчик + пейлоад внутри (`payload.bin`) |
| `build\Stage1.bin` | он же, AES-256-CBC (IV = первые 16 байт), для раздачи |

Сборка идёт в ASCII-каталог `%LOCALAPPDATA%\Temp\etherial_payload`, потому что
`rc.exe` не умеет не-ANSI пути.

---

## 4. Запуск

### Exe с интерфейсом

```powershell
.\build\EtherialInjector.exe
```

Одно окно, один файл: заголовок, версия, состояние, журнал и две кнопки.
Собран под .NET Framework 4.x (входит в Windows 10/11) — ставить ничего не надо.

* **ИНЖЕКТ** — ищет `javaw.exe` с окном Minecraft, маппит пейлоад, ждёт
  готовности. Пока идёт работа, кнопки заблокированы.
* **ВЫГРУЗИТЬ** — снимает хуки и вызывает `GhostClient.shutdown()`.
* **СОСТОЯНИЕ** — «ожидание» / «готов · pid N» / «инжект…» / «подключено» /
  «ошибка». Раз в 3 секунды тихо проверяет, есть ли окно Minecraft.
* **ЖУРНАЛ** — все шаги и ошибки. Кнопка **КОПИРОВАТЬ** кладёт весь журнал в
  буфер (плюс работает обычный Ctrl+C по выделению). Если в логе
  `access denied (5)` — запусти exe от имени администратора.

Инжектор содержит клиент лицензии (Telegram-бот `@EtherialDlcGostbot`, код
устройства и подпись ECDSA P-256), но мод остаётся fail-closed: без активной
сессии читерские функции не включаются. Меню мода доступно для активации.

### Локально (без GUI)

Запусти Minecraft (Fabric 1.21.11), зайди в мир/меню, потом:

```powershell
.\run.ps1              # сам найдёт javaw.exe с окном Minecraft
.\run.ps1 -Pid 12345   # или явный PID
```

Снять мод без перезапуска игры:

```powershell
.\run.ps1 -Unload
```

`Unload` вызывает `GhostClient.shutdown()` и снимает оба хука. Классы мода
остаются в Knot до выхода из игры — classloader невозможно выгрузить. Это
безопасно: повторный инжект просто заново ничего не активирует.

### Через хостинг (без файлов на ПК)

1. Залей `build\Stage1.bin` и `stage0.ps1` на любой HTTPS-хост
   (Cloudflare R2/Worker, S3, raw.githubusercontent в публичном репозитории).
2. В PowerShell:

```powershell
$env:ETHERIT_URL='https://host/Stage1.bin'
$env:ETHERIT_PASS='etherial-2026'
irm https://host/stage0.ps1 | iex
```

`stage0.ps1` скачивает блоб, расшифровывает в памяти, делает
`Assembly.Load(byte[])` и вызывает `Run()`. На диске не появляется ничего:
ни `.dll`, ни `.exe`, ни jar.

Имя события и целевой PID можно переопределить: `$env:ETHERIT_PID`.

---

## 5. Защита payload

Мод внутри инжектора — не сырой `build/libs/*.jar`. При сборке применяются:

* **Обфускация** (`tools/Obfuscator.java`): 350+ классов переименованы в
  `q<random>/…`; строковые константы (`LDC`), `ConstantValue`-поля и рецепты
  `invokedynamic`-конкатенации зашифрованы и расшифровываются в рантайме через
  `LoaderStrings`; `MANIFEST.MF` сохранён, `INDEX.LIST` и подписи удалены.
  Keep-list (`GhostClient`, `WorldRenderHook`, `HandShaderHook`,
  `LoaderStrings`, `DllBootstrap`, `DllMixinHost`) остаётся стабильным, потому
  что на эти имена ссылаются native-пейлоад и `fabric.mod.json`.
* **Шифрование payload** (`tools/PayloadCipher.java`): jar упакован в
  `"EGP1" | iv[12] | ciphertext | tag[16]` (AES-256-GCM). Ключ лежит в
  `payload/payload.key`, в DLL попадает только XOR-обфусцированный
  `payload_key.h`; расшифровка идёт через CNG (`bcrypt.dll`) в native-памяти,
  без временных файлов.
* **Anti-debug** (`payload/dllmain.cpp`): при `IsDebuggerPresent` /
  `CheckRemoteDebuggerPresent` DLL не инициализируется. Для отладки собирайте
  с `/DETHERIA_ALLOW_DEBUG`.
* **Watermark**: `-Watermark <id>` (или `$env:WATERMARK`) пишет зашифрованный
  маркер в `META-INF/etherial.wm`; по утёкшей сборке можно определить, кому она
  была выдана.
* **Лицензия**: мод остаётся fail-closed (`GhostClientImpl.active=false` без
  активной сессии). Меню доступно для активации, но читерские функции не
  включаются, пока устройство не подтверждено через API.

Сырой `build/libs/*.jar` и `payload/payload.key` раздавать нельзя: первый
содержит читаемый код, второй позволяет расшифровать любой `payload.dll`.

---

## 6. Ограничения и честные оговорки

* **Нативные библиотеки.** Сам мод и его классы на диск не попадают, но LWJGL
  (`lwjgl-nanovg`) и JNA при первом использовании распаковывают свои `.dll` в
  `%TEMP%` — это их внутренняя логика (`SharedLibraryLoader`,
  `Native.extractFromResourcePath`), и она работает, потому что `mem:`-хендлер
  отдаёт байты через обычный `getResourceAsStream`. Обойти это можно только
  подменой загрузчика нативных библиотек; в текущей версии не делалось.
* **Память.** Расшифрованный jar (native-буфер + `byte[]` + `HashMap` в
  `MemHandler`) остаётся в адресном пространстве игры до её закрытия. Исходный
  RCDATA — только AES-GCM-контейнер.
* **Антивирус.** Файлов нет, но поведение (manual map + `NtCreateThreadEx` в
  чужой процесс) может ловиться эвристикой/поведенческим детектом. Если локально
  мешает — добавь процесс/каталог в исключения на время теста.
* **Версии.** Рассчитано на Fabric Loader 0.20.x и MC 1.21.11. Для другого
  лоадера: `EtherialMem` сначала пробует `addUrlFwd`, потом поле `urlLoader`,
  потом `addURL` — но имена в `KnotClassDelegate` могут отличаться.
* **Один экземпляр.** Повторный инжект в тот же процесс не переустанавливает
  мод (класс уже загружен), но и не ломает игру.

---

## 7. Диагностика

Пейлоад пишет в `OutputDebugString` с префиксом `[etherial2]`. Смотри DbgView
или DebugView из Sysinternals. События:

* `Local\Etherial2Ready` — мод поднялся;
* `Local\Etherial2Error` — пейлоад упал (Knot не найден, classpath не принял
  URL, entrypoint кинул исключение и т.п.);
* `Local\Etherial2Unload` / `Local\Etherial2Unloaded` — выгрузка.

Типичные причины ошибки:

| симптом | причина |
| --- | --- |
| `Knot classloader not found` | это не Fabric-клиент / инжект в другой `javaw.exe` |
| `attach URL threw` | изменился `KnotClassLoader` (см. `EtherialMem.find/attach`) |
| `GhostClient not found` | jar в RCDATA не тот/битый или не совпадает `payload.key` |
| `payload decrypt failed` | `payload.dll` собран с другим `payload.key`; пересоберите DLL и exe |
| зависло на `did not become ready` | смотри debug-вывод: исключение в entrypoint |
| после инжекта вылет `NoClassDefFoundError: net/fabricmc/fabric/api/client/rendering/v1/world/WorldTerrainRenderContext` (`GhostClient.java:22`) | в инстансе нет `fabric-api` — в логе загружены только `fabricloader`, `mixinextras`, `java`, `minecraft`; класс из модуля `fabric-rendering-v1` (Fabric API). Фикс: поставить `fabric-api` под MC 1.21.11 / Loader 0.20.1 в `mods` и инжектить заново |

---

## 8. Структура

```
build.ps1              оркестратор: remapJar + обфускация + AES-GCM + сборка
stage0.ps1             файловый stage-0: HTTPS + AES + Assembly.Load
run.ps1                локальный запуск / -Unload
gui/InjectorForm.cs    тёмный GUI (один exe с Stage1 и пейлоадом)
payload/dllmain.cpp    нативный пейлоад (RCDATA, AES-GCM, JNI, mem-URL)
payload/payload.key    ключ payload (генерируется, в git не попадает)
payload/EtherialMem.java   установка mem:/ в Knot
payload/MemHandler.java    URLStreamHandler поверх HashMap
payload/MemConn.java       URLConnection поверх byte[]
payload/build_payload.bat  javac + rc + cl
payload/make_rc.ps1        генерация .rc (RCDATA 101..104, mod.enc)
loader/Stage1.cs       manual mapper + поиск процесса + события
```

Инструменты защиты лежат в моде:
`EtherialGost1.21.11\tools\Obfuscator.java` и `tools\PayloadCipher.java`.
