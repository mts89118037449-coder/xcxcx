# Quest Horror — домашний хоррор-квест

## За что отвечает эта ветка

Ветка `quest-horror` репозитория `xcxcx`.

Проект — в папке [`quest-horror/`](quest-horror/). Подробное описание и версия: [`quest-horror/README.md`](quest-horror/README.md), журнал и планы рядом (`CHANGELOG.md`, `PLAN-2.1.md`, `ANTIGRAVITY.md`).

Коротко: Android-приложение превращает квартиру в хоррор-квест без актёров: найденный телефон, живая ОС, датчики, рассказчик, сценарии без повторов.

Сборка — Gradle-проект внутри `quest-horror/` (`settings.gradle.kts`, `build.gradle.kts`). Ключи подписи и fallback-учётные данные в публичный релиз не тащить.

## Карта репозитория xcxcx

| Ветка | Проект |
|---|---|
| `main` | Веб-приложение AI Studio в корне (`src/`, Vite + React). Не Android-проекты ниже. |
| `antigravity` | **SoundAura**, актуальная разработка в Antigravity, код в `android-app/`, журнал `ANTIGRAVITY.md`. |
| `work/soundaura-14` | SoundAura 14, базовая рабочая ветка до передачи Antigravity. |
| `quest-horror` | Домашний хоррор-квест, код в `quest-horror/`. |
| `train-horror` | Игра «Вагон 0», код в `train-horror/`. |
| `feature/stroyka-android` | «Стройка 3D», визуализация строительства, код в `stroyka/`. |
| `claude/tyuryaga-telegram-port-jignpo` | «Зона», тюремная RPG для Telegram Mini App, код в `zona/`. |
| `build/*`, `feature/*`, `fix/*`, `perf/*`, `ui/*`, `speed/*`, `ccr-*` | Служебные ветки отдельных задач и сборок SoundAura. Отдельный проект не заводят, результат вливается в SoundAura. |

## Общие правила

- Чужие проектные ветки не трогать: у каждого проекта своя ветка и своя папка.
- Секреты, ключи подписи и токены в репозиторий не коммитить.
- Корень репозитория — наследие AI Studio (`src/`, `package.json`), Android-проекты живут в своих папках.
