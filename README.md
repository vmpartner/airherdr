# airhc

Плагин GoLand: сессии herdr-core (`hc`) прямо в IDE. Нечто среднее между
Herdr и JetBrains Air — управление агентами берётся из `hc`, а git, файлы и
редактор — из GoLand.

Зачем: в Herdr нет полноценного git и работы с файлами, как в JetBrains; в
JetBrains Air нет `hc` — передачи задач, мультиагентов, живучих терминалов.

## Что умеет

- Панель **airhc** слева, по виду как Agent Sessions в Air: кнопка
  New Session, список с группами Today / This week / Older, справа время
  с последней активности.
- В строке — иконка агента (Claude, Codex, Grok…), заголовок сессии (тот,
  что агент ставит терминалу), справа значок статуса (working, blocked,
  done, idle).
- Суб-агенты показаны деревом под родителем, как в Herdr: с линиями и
  стрелкой у родителя, которая сворачивает его детей (клик по правой
  части строки родителя).
- Клик по сессии открывает её **вкладкой редактора** (внутри `hc attach`).
  Вкладка называется так же, как строка в списке, и переименовывается
  вместе с ней. Повторный клик переключает на уже открытую вкладку.
  Закрытие вкладки только отсоединяет — агент продолжает работать.
- **New Session** сразу открывает вкладку с новым шеллом `hc` в папке
  проекта; агента запускаешь в нём сам.
- Правый клик: Send Message (`hc send`), Interrupt, Kill.
- Звуки: когда агент проекта закончил работать и когда он ждёт ответа.
  Кнопка-колокольчик выключает.
- Фильтр: по умолчанию только сессии текущего проекта, кнопка-воронка
  показывает все.

## Сборка и установка

```bash
./build.sh   # → /var/tmp/airhc-build/airhc.jar
```

Settings → Plugins → ⚙ → Install Plugin from Disk → выбрать jar,
перезапустить IDE.

- Сборка идёт JDK (`jbr/bin/javac`) и jar-ами самого GoLand, без Gradle и
  без скачиваний. Путь к IDE переопределяется: `IDE=... ./build.sh`.
- Только Java: компилятора Kotlin в IDE нет.
- Каждая сборка кладёт классы в новую папку
  `/var/tmp/airhc-build/classes-XXXX` и ничего не удаляет.
- Перед упаковкой `build.sh` запускает self-check — `main` в
  `AirhcToolWindow` (см. «Проверка»).
- Версию в `resources/META-INF/plugin.xml` поднимать вручную при каждой
  выдаче jar пользователю.

## Файлы

| Файл | Что в нём |
| --- | --- |
| `src/airhc/AirhcToolWindow.java` | весь плагин, один файл |
| `resources/META-INF/plugin.xml` | id `local.airhc`, tool window `airhc` слева, зависимости от терминала |
| `resources/icons/airhc.svg`, `airhc_dark.svg` | иконка панели: агент с двумя суб-агентами |
| `build.sh` | сборка jar и self-check |

## Устройство `AirhcToolWindow.java`

Сверху вниз:

- **Константы**: ключи настроек (`hc.allProjects`, `airhc.mute`), громкость
  и файлы звуков, папка иконок Herdr.
- **`Term`** — терминал hc: `address`, `app` (как агент себя называет, иначе
  имя программы), `program` (имя процесса на переднем плане), `title`,
  `cwd`, `status`, `activeMs`, `parent`.
- **`Row`** — строка списка: `Term`, `guides` (линии дерева, по символу на
  уровень: `│` предок продолжается, пробел — закончился, затем `├` или `└`),
  `parent` (есть ли дети). Заголовок группы — просто `String`.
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
- **`Sessions`** — сама панель:
  - опрос раз в 2 секунды (`Alarm`), идёт и при скрытой панели, иначе
    молчали бы звуки;
  - `refresh()` читает терминалы, `mine()` фильтрует по проекту,
    `notifyChanges()` играет звуки, `render()` обновляет список и
    заголовки вкладок;
  - `open()` — вкладка редактора, `retitle()` — её название,
    `newSession()` — новый шелл.

## Как плагин говорит с hc

- **Список**: один вызов `hc connect` со строкой JSON-RPC на stdin,
  метод `terminal.list` (~10 мс). Отдаёт полные факты, которых нет в
  `hc ls --json`: `title`, `name`, `status {app, state}`, `status_ms`,
  `parent`, `foreground.name`. Весь API — `hc schema`.
- **Вкладка**: команда терминала — `hc attach <адрес>`.
- **Новая сессия**: `hc run --bg --json --no-parent --cwd <проект>` без
  команды — шелл. `--no-parent` нужен: без него терминал, запущенный из
  другого hc-терминала, получает его родителем и умирает вместе с ним.
- **Действия**: `hc send`, `hc interrupt`, `hc kill`.

## Внутренний API GoLand

Вкладка редактора сделана тем же способом, каким сам GoLand переносит
терминал в редактор (действие Move to Editor):

```java
var tab = TerminalToolWindowTabsManager.getInstance(project).createTabBuilder()
    .shellCommand(...).workingDirectory(...).tabName(...)
    .shouldAddToToolWindow(false).createTab();
var file = new TerminalViewVirtualFile(tab);
FileEditorManager.getInstance(project).openFile(file, true);
```

- Классы живут в модуле `intellij.terminal.frontend` плагина терминала,
  поэтому в `plugin.xml` стоит `<module name="intellij.terminal.frontend"/>`.
  API помечен Experimental/внутренний: после обновления GoLand может
  потребовать правки.
- Название вкладки: `tab.getView().getTitle().change(...)` с
  `setUserDefinedTitle` — редактор сам переименовывает вкладку вслед за
  заголовком терминала.
- В JDK IDE нет `javap`. Сигнатуры классов смотрели так: `unzip` нужного
  jar из `<IDE>/plugins/terminal/lib/` и `strings` по `.class`.

## Проверка

- **Self-check** (в `build.sh`): разбор ответа hc, группы, дерево,
  сворачивание, возраст, выбор звука, нормализация SVG.
- **Загрузка плагина без открытого IDE** — headless-запуск GoLand в
  песочнице (свои config/system/plugins через `GOLAND_PROPERTIES`), затем в
  `idea.log` ищем `Loaded custom plugins: airhc`:

  ```bash
  S=$(mktemp -d /var/tmp/airhc-sandbox-XXXX); mkdir -p $S/{plugins,config,system,log}
  cp /var/tmp/airhc-build/airhc.jar $S/plugins/
  printf 'idea.config.path=%s/config\nidea.system.path=%s/system\nidea.plugins.path=%s/plugins\nidea.log.path=%s/log\n' $S $S $S $S > $S/idea.properties
  printf 'package main\n' > $S/x.go
  GOLAND_PROPERTIES=$S/idea.properties ~/.local/share/JetBrains/Toolbox/apps/goland/bin/goland format -allowDefaults $S/x.go
  grep -i "custom plugins\|airhc" $S/log/idea.log
  ```

- **Сам интерфейс** проверяется только вживую: установить jar и
  перезапустить IDE. Агент, работающий внутри этого же GoLand, перезапустить
  его не может — проверяет пользователь.

## Грабли, на которые уже наступали

- **Положение панели** IDE запоминает по id tool window. Чтобы новое
  значение `anchor` сработало у того, кто уже ставил плагин, нужен новый id.
- **Смена id плагина** (`local.hc` → `local.airhc`): старый плагин надо
  удалить руками, иначе будут две панели.
- **`JBList` и наведение**: по умолчанию строку с длинным текстом он
  перерисовывает во всю ширину поверх панели — правая часть строки
  (стрелка, время, статус) уезжает, клики промахиваются. Отключено через
  `setExpandableItemsEnabled(false)`.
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
- Сессии, запущенные из плагина, не получают меток `herdr.space` /
  `herdr.tab`, поэтому в окне Herdr не видны (в `hc ls` есть).
- Иконка показывает программу, а не модель (Opus, Sonnet): `hc` модель не
  знает.
- Одноцветные иконки перекрашиваются при первой загрузке; после смены
  темы IDE нужен перезапуск.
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
- Gradle и IntelliJ Platform Plugin — если плагин нужно публиковать или
  собирать под другие IDE.

## Состояние репозитория (на 2026-11-24)

- Работа идёт в ветке `airhc` репозитория `ai`; в `main` плагина нет.
- Тег `airhc-0.3-stable` — первая рабочая версия; дальше отдельными
  коммитами звуки, иконки агентов, исправление стрелки, иконка панели.
- **Эксперимент с эмодзи не закоммичен** и лежит правками в
  `src/airhc/AirhcToolWindow.java` (константы `STATUS_EMOJI`,
  `GROUP_EMOJI`, «✨ New Session»). Пользователь, скорее всего, его
  откатит: `git checkout src/airhc/AirhcToolWindow.java`. Новые правки
  коммитить отдельно от него (`git stash` → правка → коммит →
  `git stash pop`).
- В `git stash` лежит устаревший вариант эмодзи — не нужен.
- Jar-ы без эмодзи для сравнения: `/var/tmp/airhc-build/airhc-*-no-emoji.jar`.
