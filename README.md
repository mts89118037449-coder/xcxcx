# xcxcx — общий репозиторий проектов Danil

## За что отвечает эта ветка

Ветка `main` репозитория `xcxcx`.

`main` — веб-приложение из AI Studio в корне репозитория: React + Vite + TypeScript (`src/`, `index.html`, `package.json`).

Запуск локально: `npm install`, затем `npm run dev`. Ключ Gemini, если нужен приложению, кладётся в `.env.local` и в репозиторий не коммитится.

Android-игры и SoundAura живут **не здесь**, а в своих ветках ниже. В `main` их код не вливать.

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
