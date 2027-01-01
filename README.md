# SoundAura — ветка antigravity

## За что отвечает эта ветка

`antigravity` — актуальная ветка разработки SoundAura в Antigravity. Код Android-приложения в `android-app/`, подробный журнал, статус и известные косяки — в `ANTIGRAVITY.md`. Философия: качество и скорость, только полные треки, превью запрещены, в идеале lossless и бесплатно, российские источники без VPN — ядро.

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

Служебные ветки `build/*`, `fix/*`, `perf/*`, `ui/*` — отдельные задачи SoundAura, их результат вливается сюда или в рабочую ветку, отдельными проектами они не являются.

## Правила

- Последняя APK — на странице проекта и файлом в чат Danil, скачивание со страницы у него не работает.
- Ключи подписи и токены источников в репозиторий не коммитить, публичный релиз только после ротации засвеченных ключей.
- Чужие проектные ветки (`quest-horror`, `train-horror`, `stroyka`, `zona`) не трогать.

---

# SoundAura — Android music app

Исходный код Android-приложения находится в каталоге [`android-app/`](android-app/).
Подробный журнал изменений и статус ветки `antigravity` ведутся в [`ANTIGRAVITY.md`](ANTIGRAVITY.md).

## Сборка и проверки

Актуальная тестовая сборка ARM64 (ставится поверх предыдущих тестовых билдов AGY без удаления):

```bash
gradle -p android-app :app:assembleDebug --no-daemon \
  -PsaArm64Only=true \
  -PsaVersionCode=270 \
  -PsaVersionName=14.2-build.270 \
  -PsaDebugKeystore=/path/to/soundaura-agy-test.keystore
```

Полный прогон модульных и инструментальных проверок:

```bash
gradle -p android-app :app:testDebugUnitTest --no-daemon
python3 -m unittest discover -s android-app/tools -p "test_*.py" -v
```

Релизная сборка настроена в [GitHub Actions](.github/workflows/android.yml).

## Ветка `antigravity`

Текущая версия — `14.2-build.270`: единая 2D-камера плеера и главной, обновлённая дизайн-система и встроенные обложки, автомат воспроизведения `PlaybackFsm` с защитой FGS под HyperOS, полифазный ресемплер `LavaResampler` `48↔44.1 кГц` и 10-полосный EQ, `AppExecutors`/`CachingDns`/LFU+LRU/`RecyclerView`, самообучающиеся алгоритмы без сброса, декомпозиция 5 монолитов, `SecureStore` для API-ключей и `android:allowBackup="false"`.
