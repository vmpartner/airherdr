# AirHerdr

[English version](README.md)

Плагин GoLand: сессии агентов [herdr-core](https://herdr.dev) (`hc`) прямо в
IDE. Агенты, суб-агенты и живучие терминалы — из `hc`, а git, файлы и
редактор — из IDE.

![AirHerdr в GoLand](docs/screenshot.png)

## Что умеет

- Панель **AirHerdr** слева: сессии `hc` по группам Today / This week / Older,
  у каждой иконка агента (Claude, Codex…), заголовок, статус (working,
  blocked, done, idle) и время с последней активности.
- Суб-агенты — сворачиваемым деревом под родителем.
- Клик по сессии открывает её вкладкой редактора. Закрытие вкладки только
  отсоединяет — агент продолжает работать.
- Кнопка **terminal** или **Ctrl+Shift+T** — новый шелл `hc` в папке
  проекта.
- Лаунчеры: кнопки, которые открывают новую сессию и запускают в ней команду
  (`claude`, `codex`…). Добавляются шестерёнкой.
- Сессии переживают перезагрузку. Claude, Codex и agy, запущенные
  лаунчером, продолжают тот же разговор.
- Значок статуса — кнопка: у работающего агента она его останавливает, строка
  остаётся серой с кнопкой продолжения, которая возвращает тот же разговор
  (Claude и Codex; agy — если запущен лаунчером).
- Агенты, простоявшие 12 часов, останавливаются так же сами, проверка раз в
  час; работающий агент не трогается.
- Правый клик по сессии: Send Message, Interrupt, Kill.
- Звук, когда агент закончил или ждёт ответа; колокольчик выключает.
- Показывает сессии текущего проекта; воронка — все.

## Что нужно

- GoLand 2026.3 или новее. В других IDE JetBrains той же версии может
  работать, но не проверялось.
- [herdr-core](https://herdr.dev): `hc` в `~/.local/bin` или в `PATH`.
- Необязательно: приложение Herdr — из него берутся иконки агентов. Без него
  иконки общие.

## Установка

Из [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/36536-airherdr):
**Settings → Plugins → Marketplace**, найти **AirHerdr**, **Install**,
перезапустить IDE. Слева появится панель **AirHerdr**. Обновляет его сама IDE,
как любой плагин.

Или с диска: скачать `airherdr.jar` из
[последнего релиза](https://github.com/vmpartner/airherdr/releases/latest) и
**Settings → Plugins → ⚙ → Install Plugin from Disk…**.

Ctrl+Shift+T плагин забирает у Navigate → Test и New Tab терминала. Сменить:
**Settings → Keymap → AirHerdr: New Session**.

## Ограничения

- Звуки только в Linux (`paplay`).
- Только локальные терминалы; сессии на других машинах `hc` не видны.
- Сессии, открытые из плагина, не видны в окне Herdr (в `hc ls` есть).
- Плагин использует внутренний API терминала IDE: после обновления GoLand
  может понадобиться новая версия плагина.

## Сборка из исходников

Сборка идёт JDK и jar-ами самого GoLand: без Gradle и без скачиваний.

```bash
./build.sh                       # → /var/tmp/airherdr-build/airherdr.jar
IDE=/path/to/goland ./build.sh   # GoLand не в ~/.local/share/JetBrains/Toolbox/apps/goland
```

Как устроен плагин и на что уже наступали:
[docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

## См. также

- [agent-router](https://github.com/vmpartner/agent-router) — скил для Claude
  Code, который делит долгую задачу между агентами (Claude, Codex, agy,
  OpenCode). Если они запущены в `hc`, AirHerdr показывает их деревом
  суб-агентов под сессией, которая их запустила.

## Лицензия

[MIT](LICENSE)
