# SoundAura 14 — рабочая ветка

## За что отвечает эта ветка

`work/soundaura-14` — базовая рабочая ветка SoundAura 14 до передачи глобальной разработки Antigravity. Код в `android-app/`, статус и планы — `SOUNDAURA-14-STATUS.md` и `SOUNDAURA-14-PLAN.md`. Актуальная разработка дальше идёт в ветке `antigravity`, сюда без слова Danil новые фичи не тащить.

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

---

# SoundAura — Android music app

Исходный код Android-приложения находится в каталоге [`android-app/`](android-app/).

## Сборка APK

Сборка настроена в [GitHub Actions](.github/workflows/android.yml). Для локальной сборки используйте Gradle Wrapper из `android-app/`:

```bash
cd android-app
./gradlew assembleRelease
```

## Ветка исправлений

В этой ветке исправляется переключение музыкального трека в видеоплеер и добавляется автоматическая повторная попытка при ошибке воспроизведения. Изменения не затрагивают рабочие ветки других разработчиков.
