# AirHerdr — заметки для разработки

Для пользователей — [README.md](../README.md) ([по-русски](../README.ru.md)).
Здесь — как плагин устроен, как собрать и выпустить версию, на что уже наступали.

Плагин GoLand: сессии herdr-core (`hc`) прямо в IDE. Нечто среднее между
Herdr и JetBrains Air — управление агентами берётся из `hc`, а git, файлы и
редактор — из GoLand.

Зачем: в Herdr нет полноценного git и работы с файлами, как в JetBrains; в
JetBrains Air нет `hc` — передачи задач, мультиагентов, живучих терминалов.

## Что умеет

- Панель **AirHerdr** слева (рядом с названием — версия плагина), по виду как Agent Sessions в Air: кнопка
  **terminal** (значок шелла), список с группами Today / This week / Older, справа время
  с последней активности.
- В строке — иконка агента (Claude, Codex, Grok…), заголовок сессии (тот,
  что агент ставит терминалу), справа значок статуса (working, blocked,
  done, idle).
- Суб-агенты показаны деревом под родителем, как в Herdr: с линиями и
  стрелкой у родителя, которая сворачивает его детей (клик по правой
  части строки родителя). Свёрнутые группы и родители запоминаются для
  проекта (`airhc.collapsed`) и переживают перезапуск IDE.
- Клик по сессии открывает её **вкладкой редактора** (внутри `hc attach`).
  Вкладка называется так же, как строка в списке, с той же иконкой агента,
  и переименовывается вместе с ней. Повторный клик переключает на уже открытую вкладку.
  Закрытие вкладки только отсоединяет — агент продолжает работать.
- **terminal** сразу открывает вкладку с новым шеллом `hc` в папке
  проекта; агента запускаешь в нём сам. То же — **Ctrl+Shift+T** из любого
  места IDE, в том числе из вкладки сессии (действие `airhc.NewSession`,
  разрешено в терминале через `allowedActionsProvider`). Клавиша отобрана
  `replace-all` у Navigate → Test и New Tab терминала; вернуть — Settings →
  Keymap.
- **Лаунчеры**: шестерёнка в панели открывает диалог — имя, команда
  (под полем — примеры для claude, codex и agy, их можно скопировать) и значок из иконок Herdr. **Add**
  добавляет кнопку во второй строке под terminal: клик открывает новую сессию и
  набирает в её шелле команду, так что работают алиасы и функции шелла, а
  шелл остаётся после выхода агента. Правый клик по кнопке — Edit… (тот же диалог, с текущими значениями) и Remove.
  Лаунчеры общие для всех проектов (`airhc.launchers`, по строке
  `значок\tимя\tкоманда`).
- **Переживает перезагрузку.** Сессии запускаются с `--keep`: после
  перезагрузки или падения herdr-core на месте сессии остаётся шелл с тем же
  адресом. Если сессию открыл лаунчер Claude, Codex или agy, плагин сам продолжает в этом
  шелле тот же разговор (`claude … --resume <id>`, `codex … resume <id>`, `agy … --conversation <id>`) с флагами лаунчера.
- Правый клик: Send Message (`hc send`), Interrupt, Kill.
- Звуки: когда агент проекта закончил работать и когда он ждёт ответа.
  Кнопка-колокольчик выключает.
- Фильтр: по умолчанию только сессии текущего проекта, кнопка-воронка
  показывает все.

## Сборка и установка

```bash
./build.sh   # → /var/tmp/airherdr-build/airherdr.jar
```

Settings → Plugins → ⚙ → Install Plugin from Disk → выбрать jar,
перезапустить IDE.

- Сборка идёт JDK (`jbr/bin/javac`) и jar-ами самого GoLand, без Gradle и
  без скачиваний. Путь к IDE переопределяется: `IDE=... ./build.sh`.
- Только Java: компилятора Kotlin в IDE нет.
- Каждая сборка кладёт классы в новую папку
  `/var/tmp/airherdr-build/classes-XXXX` и ничего не удаляет.
- Перед упаковкой `build.sh` запускает self-check — `main` в
  `AirhcToolWindow` (см. «Проверка»).
- Версию в `resources/META-INF/plugin.xml` поднимать вручную при каждой
  выдаче jar пользователю.

### Выпуск версии

1. Поднять `<version>` в `resources/META-INF/plugin.xml`.
2. `./build.sh` — сборка и self-check.
3. Закоммитить, запушить в `main`.
4. Выложить jar релизом:

   ```bash
   gh release create v0.25 /var/tmp/airherdr-build/airherdr.jar --repo vmpartner/airherdr --title "AirHerdr 0.25" --notes "…"
   ```

   Ссылка в README ведёт на `releases/latest`, её менять не надо.
5. Выложить тот же jar в JetBrains Marketplace (плагин уже опубликован,
   https://plugins.jetbrains.com/plugin/36536-airherdr, pluginId 36536):

   ```bash
   set -a; . ../.env; set +a   # PLUGIN_UPLOAD_TOKEN, .env в корне репо, в git не идёт
   curl -i --header "Authorization: Bearer $PLUGIN_UPLOAD_TOKEN" \
     -F xmlId=com.github.vmpartner.airherdr \
     -F file=@/var/tmp/airherdr-build/airherdr.jar \
     https://plugins.jetbrains.com/api/updates/upload
   ```

   Токен — https://plugins.jetbrains.com/author/me/tokens, показывается один
   раз; лежит в `.env` (корень репо) как `PLUGIN_UPLOAD_TOKEN`. Если `xmlId` не примут, передать `-F pluginId=36536`.
   Каждую версию модерируют вручную, срока нет; молчат 3–4 рабочих дня —
   писать на marketplace@jetbrains.com.

### JetBrains Marketplace

- Gradle не нужен: Marketplace принимает jar из `build.sh`, подписывает его сам.
- Опубликован: https://plugins.jetbrains.com/plugin/36536-airherdr.
- **Первая публикация (сделана) — только через сайт**: plugins.jetbrains.com → профиль →
  Add new plugin → jar, лицензия MIT (ссылка на `LICENSE`), ссылка на исходники
  (для открытой лицензии обязательна), категория. Не примет jar — загрузить zip
  с `airherdr/lib/airherdr.jar`. API (`curl` выше) — только для следующих версий.
- id `com.github.vmpartner.airherdr` после публикации не меняется.
- Иконка в списке плагинов — `META-INF/pluginIcon.svg` и `pluginIcon_dark.svg`
  (40×40, увеличенная `icons/airhc.svg`).
- Риски на модерации: название (по правилам нельзя названия продуктов JetBrains
  — Air — и чужие товарные знаки — Herdr). API терминала, на котором держится
  вкладка, помечен Experimental, не Internal (`TerminalToolWindowTabsManager`,
  `TerminalAllowedActionsProvider`; `TerminalViewVirtualFile` без пометки):
  Plugin Verifier даст предупреждения, Internal API был бы поводом отклонить.

## Файлы

| Файл | Что в нём |
| --- | --- |
| `src/airhc/AirhcToolWindow.java` | весь плагин, один файл |
| `resources/META-INF/plugin.xml` | id `com.github.vmpartner.airherdr`, tool window `AirHerdr` слева, зависимости от терминала |
| `resources/icons/airhc.svg`, `airhc_dark.svg` | иконка панели: агент с двумя суб-агентами |
| `resources/META-INF/pluginIcon.svg`, `pluginIcon_dark.svg` | иконка плагина в Marketplace и Settings → Plugins, 40×40 |
| `build.sh` | сборка jar и self-check |
| `README.md`, `README.ru.md` | для пользователей: что это, скриншот, установка |
| `docs/DEVELOPMENT.md` | этот файл; `CLAUDE.md` ссылается на него |
| `docs/screenshot.png` | скриншот для README |

## Устройство `AirhcToolWindow.java`

Сверху вниз:

- **Константы**: ключи настроек (`hc.allProjects`, `airhc.mute`, `airhc.collapsed`, `airhc.launchers`), громкость
  и файлы звуков, папка иконок Herdr.
- **`Term`** — терминал hc: `address`, `app` (как агент себя называет, иначе
  имя программы), `program` (имя процесса на переднем плане), `title`,
  `cwd`, `status`, `activeMs`, `parent`.
- **`Row`** — строка списка: `Term`, `guides` (линии дерева, по символу на
  уровень: `│` предок продолжается, пробел — закончился, затем `├` или `└`),
  `parent` (есть ли дети). Заголовок группы — просто `String`.
- **`Launcher`** — кнопка-лаунчер: `name`, `icon` (имя иконки Herdr),
  `command`; `save()`/`load()` — строка для настроек.
- **hc**: `hcPath()` (сначала `~/.local/bin/hc`: в PATH IDE его часто нет),
  `hc(stdin, args)` — запуск процесса, `parse()` — разбор ответа.
- **Чистые функции** (покрыты self-check): `group`, `age`, `rows`
  (группировка, сортировка, дерево, сворачивание), `sound` (какой звук
  заслуживает смена статуса), `normalizeSvg`.
- **Иконки**: `programIcon` → `loadIcon`. SVG берутся с диска из
  `~/.config/herdr-app/icons/<имя>.svg` (в плагин не вшиты), приводятся к
  16 px, одноцветные перекрашиваются в цвет текста темы, копия пишется во
  временную папку IDE и грузится через `IconLoader`. Имя ищется по
  `app`, `app` без `-code`/`-cli`, `program`. Нет файла — консоль для
  шелла, молния для агента.
- **`Guides`** — компонент, рисующий линии дерева слева от строки.
- **`NewSession`** — действие Ctrl+Shift+T: находит панель через
  `ToolWindowManager` (`getContentManager()` создаёт её, если панель ещё не
  открывали) и зовёт `newSession()`. Он же `TerminalAllowedActionsProvider`.
- **`Sessions`** — сама панель:
  - опрос раз в 2 секунды (`Alarm`), идёт и при скрытой панели, иначе
    молчали бы звуки;
  - `refresh()` читает терминалы, `mine()` фильтрует по проекту,
    `notifyChanges()` играет звуки, `render()` обновляет список и
    заголовки вкладок;
  - `open()` — вкладка редактора, `retitle()` — её название и иконка (иконку отдаёт `TabIcons`, `fileIconProvider`),
    `newSession(command)` — новый шелл, команда лаунчера набирается в нём;
  - `renderLaunchers()` — кнопки лаунчеров, `addLauncher()` — диалог шестерёнки.

## Как плагин говорит с hc

- **Список**: один вызов `hc connect` со строкой JSON-RPC на stdin,
  метод `terminal.list` (~10 мс). Отдаёт полные факты, которых нет в
  `hc ls --json`: `title`, `name`, `status {app, state}`, `status_ms`,
  `parent`, `foreground.name`. Весь API — `hc schema`.
- **Вкладка**: команда терминала — `hc attach <адрес>`.
- **Новая сессия**: `hc run --bg --json --no-parent --keep --cwd <проект>` без
  команды — шелл. `--no-parent` нужен: без него терминал, запущенный из
  другого hc-терминала, получает его родителем и умирает вместе с ним.
  `--keep`: после потери программы (перезагрузка, `kill -9`) ядро через пару
  секунд ставит на то же место новый шелл, метки сохраняются.
- **Лаунчер**: то же `hc run`, затем `hc send <адрес> <команда>` — вставка
  и Enter в шелл (ввод до готовности шелла буферизуется в PTY).
- **Продолжение Claude после рестарта.** Лаунчер, который начинает новый
  разговор (`newClaude`: команда начинается с `claude`, без `-c`/`-r`/
  `--continue`/`--resume`/`--session-id`), получает UUID: в шелл уходит
  `<команда> --session-id <uuid>`, а на терминал вешается метка
  `airhc.resume=<pid шелла> <команда> --resume <uuid>`. pid берётся из
  `hc get`: `run --bg` отвечает раньше, чем появится шелл (`pid: null`).
  Опрос (`lost`) ищет терминалы проекта, у которых `pid` уже не тот, что в
  метке. Такой pid значит, что шелл новый и ядро восстановило терминал.
  `/exit` оставляет прежний шелл, поэтому такие сессии не трогаются.
  `resume` сначала переносит метку на новый pid, потом набирает команду,
  так что она уходит один раз.
- **Продолжение agy.** Задать id заранее agy не даёт (`--session-id` нет), и
  клиент agy не держит открытой базу разговора — по `/proc` его не найти.
  Зато свой лог (`--log-file`) agy пишет строкой `Streaming conversation <uuid>`
  на каждый разговор, который показывает: при первом сообщении, после
  `/clear`, сразу при старте с `--conversation`. Лаунчер agy (`newAgy`: без
  `-c`/`-r`/`-p`/`-i`/`--conversation`/`--log-file`…) набирает
  `<команда> --log-file '<system IDE>/airhc/agy-<uuid>.log'`, эта же команда
  идёт в метку. `resume` читает из лога последний id и дописывает
  `--conversation <id>`; метка остаётся без id: agy перезаписывает лог при
  старте, и следующий рестарт прочитает id заново. До первого сообщения id
  в логе нет — agy стартует пустым. Логи не удаляются (десятки КБ на сессию).
- **Продолжение codex.** id заранее тоже не задать, и лога с id нет. Зато
  после первого сообщения codex держит открытым
  `~/.codex/sessions/…/rollout-<время>-<uuid>.jsonl`, а после
  `codex … resume <id>` — сразу тот же файл. Лаунчер codex (`newCodex`: без
  подкоманд `resume`/`fork`/`exec`/`e`/`review`) вешает метку с командой
  как есть. Опрос (`codexRelabels`) смотрит у терминалов с такой меткой, тем же
  шеллом и codex на переднем плане (`foreground.pid` из `terminal.list`)
  `/proc/<pid>/fd` (`codexSession`) и, если id сменился, переписывает метку на
  `<команда> resume <uuid>`. Флаги лаунчера codex принимает и перед `resume`.
  Если открыто несколько rollout, берётся самый старый: более новые, по
  идее, принадлежат его суб-агентам (не проверено).
- **Действия**: `hc send`, `hc interrupt`, `hc kill`.

## Внутренний API GoLand

Вкладка редактора сделана тем же способом, каким сам GoLand переносит
терминал в редактор (действие Move to Editor):

```java
var tabsManager = TerminalToolWindowTabsManager.getInstance(project);
var tab = tabsManager.createTabBuilder()
    .shellCommand(...).workingDirectory(...).tabName(...)
    .requestFocus(false).restoreOnProjectReopen(false).createTab();
tabsManager.detachTab(tab);
var file = new TerminalViewVirtualFile(tab);
FileEditorManager.getInstance(project).openFile(file, true);
```

- Классы живут в модуле `intellij.terminal.frontend` плагина терминала,
  поэтому в `plugin.xml` стоит `<module name="intellij.terminal.frontend"/>`.
  API помечен Experimental: после обновления GoLand может потребовать правки.
- **Internal API нельзя** — Marketplace отклоняет. До 0.27 вкладка создавалась
  через `shouldAddToToolWindow(false)` (Internal) и Plugin Verifier это
  поймал; теперь вкладка создаётся в окне Terminal и сразу отсоединяется
  `detachTab`, как в Move to Editor. Внутренние методы билдера:
  `shouldAddToToolWindow`, `userDefinedName`, `emulatorType`,
  `pendingContent`, `sourceNavigationProjectResolver`, `startupFusInfo`.
- Название вкладки: `tab.getView().getTitle().change(...)` с
  `setUserDefinedTitle` — редактор сам переименовывает вкладку вслед за
  заголовком терминала.
- В JDK IDE нет `javap`. Сигнатуры классов смотрели так: `unzip` нужного
  jar из `<IDE>/plugins/terminal/lib/` и `strings` по `.class`.

## Проверка

- **Self-check** (в `build.sh`): разбор ответа hc, группы, дерево,
  сворачивание, возраст, выбор звука, нормализация SVG, сохранение лаунчера.
- **Загрузка плагина без открытого IDE** — headless-запуск GoLand в
  песочнице (свои config/system/plugins через `GOLAND_PROPERTIES`), затем в
  `idea.log` ищем `Loaded custom plugins: AirHerdr`:

  ```bash
  S=$(mktemp -d /var/tmp/airherdr-sandbox-XXXX); mkdir -p $S/{plugins,config,system,log}
  cp /var/tmp/airherdr-build/airherdr.jar $S/plugins/
  printf 'idea.config.path=%s/config\nidea.system.path=%s/system\nidea.plugins.path=%s/plugins\nidea.log.path=%s/log\n' $S $S $S $S > $S/idea.properties
  printf 'package main\n' > $S/x.go
  GOLAND_PROPERTIES=$S/idea.properties ~/.local/share/JetBrains/Toolbox/apps/goland/bin/goland format -allowDefaults $S/x.go
  grep -i "custom plugins\|airherdr" $S/log/idea.log
  ```

- **Сам интерфейс** проверяется только вживую: установить jar и
  перезапустить IDE. Агент, работающий внутри этого же GoLand, перезапустить
  его не может — проверяет пользователь.

## Грабли, на которые уже наступали

- **Положение панели** IDE запоминает по id tool window. Чтобы новое
  значение `anchor` сработало у того, кто уже ставил плагин, нужен новый id.
- **Смена id плагина** (`local.hc` → `local.airhc` → `local.airherdr` → `com.github.vmpartner.airherdr`): старый плагин надо
  удалить руками, иначе будут две панели.
- **`JBList` и наведение**: по умолчанию строку с длинным текстом он
  перерисовывает во всю ширину поверх панели — правая часть строки
  (стрелка, время, статус) уезжает, клики промахиваются. Отключено через
  `setExpandableItemsEnabled(false)`.
- **Узкая панель**: `JList` по умолчанию не уже самой длинной строки и
  уезжает под горизонтальную прокрутку, так что время и статус справа
  скрывались. `getScrollableTracksViewportWidth() = true` держит ширину
  списка по панели: обрезается заголовок, правая часть видна всегда.
- **Клик по строке — `ClickListener`, не `mouseClicked`**: AWT не шлёт
  `mouseClicked`, если указатель сдвинулся хоть на пиксель между нажатием и
  отпусканием (тачпад, быстрый клик). Строка выделялась, а вкладка не
  открывалась — «не с первого раза». `ClickListener` платформы допускает
  сдвиг на несколько пикселей.
- **Имя метода `show()`** в панели конфликтует с `Component.show()` —
  поэтому `render()`.
- **Звуки** начинают работать только после первого открытия панели в
  сеансе IDE: содержимое tool window создаётся лениво.
- **Herdr тоже играет звук** на те же события; при открытых обоих окнах
  звук двойной.
- **Иконка `width="1em"`**: SVG из Herdr сделаны для веба, без
  `normalizeSvg` IDE их не отрисует в нужном размере.

## Ограничения

- Только GoLand 2026.3+ (сборка 263), только Linux для звуков (`paplay`,
  темы Ocean и freedesktop), только локальные терминалы (машины из
  `hc machine ls` не показываются).
- Продолжение после рестарта работает только для Claude, Codex и agy,
  запущенных лаунчером. Набранные руками в шелле возвращаются пустым шеллом.
  У Claude после `/clear` метка по-прежнему указывает на разговор до
  очистки; agy и codex продолжают последний. Codex — только на Linux
  (`/proc`), и id попадает в метку опросом панели: разговор, начатый, пока
  проект закрыт, или в первые 2 секунды перед рестартом, не запомнится. Сессию, которую закрыли `/exit` до перезагрузки,
  плагин тоже продолжит: после перезагрузки шелл всё равно новый.
  Продолжение срабатывает, когда открыт проект: опрашивает панель окна.
- Сессии, запущенные из плагина, не получают меток `herdr.space` /
  `herdr.tab`, поэтому в окне Herdr не видны (в `hc ls` есть).
- Иконка показывает программу, а не модель (Opus, Sonnet): `hc` модель не
  знает.
- Одноцветные иконки перекрашиваются при первой загрузке; после смены
  темы IDE нужен перезапуск.
- Новый или изменённый лаунчер появляется в других открытых окнах проектов только после
  перезапуска IDE.
- Статусы обновляются опросом раз в 2 секунды. Если понадобится мгновенно —
  перейти на `hc events`.

## Что можно сделать дальше

- Метки `herdr.space` / `herdr.tab` для новых сессий, чтобы они появлялись
  и в Herdr.
- Терминалы на других машинах (`hc run --on`, адреса вида `vps/t7`).
- Запуск агента или шаблона (`hc templates`) с задачей прямо из панели —
  было в ранней версии, убрано по просьбе: New Session открывает шелл.
- Группировка по статусу (Working, Blocked…), как в Herdr, вместо времени.
- Настройки звуков и громкости вместо констант.
- Gradle и IntelliJ Platform Plugin — если плагин нужно собирать под другие IDE.
- Вариант с эмодзи вместо иконок отклонён: шрифт IDE эмодзи не рисует.
