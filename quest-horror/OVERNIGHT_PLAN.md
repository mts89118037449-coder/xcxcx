# Ночной план доработки Quest Horror до релиза `1.0.0`

Цель: довести проект в `/data/user/0/com.agyru.t2/files/.gemini/antigravity-app/scratch/quest-horror/quest-horror` от промежуточного `0.3.0-mvp` (`versionCode = 3`) до полноценного коммерческого Android-продукта **`1.0.0`** (`versionCode = 10`) строго по ТЗ `ANTIGRAVITY.md` (Этапы 2 + 3) + расширение по запросу пользователя (60 сценариев, дедуктивные загадки, вход «Найденный телефон»).

---

## Фаза 1 — Все 60 сценариев (10 семейств × 6), вход «Найденный телефон» и все 9 типов заданий

- [x] Наполнить ВСЕ 40 базовых сценариев и расширить каталог до **60 сценариев (10 семейств × 6)** в `app/src/main/assets/scenarios.json` (новые семейства `found_phone` и `night_apartment`):
  - `foundPhoneHook` (уникальный экран блокировки «Найденный телефон» у каждого из 60 сценариев)
  - `introLines` (атмосферное вступление Muse с `{players}`, `{firstRoom}`)
  - `falseFinaleLine` и `climaxLine`
  - `roleWhispers` для всех 10 ролей (`TRUSTED`, `SUSPECT`, `CHOSEN`, `MARKED`, `WITNESS`, `RETURNED`, `LIAR`, `KEEPER`, `VICTIM`, `HEIR`)
  - `taskTemplates` для всех типов заданий каждого сценария
  - `finalTexts` (минимум 3 уникальных персональных финала на каждый сценарий)
- [x] Создать `DeductionRiddleBank.kt` (36 умных дедуктивных/логических/шифровальных загадок с найденного телефона) и расширить `ObjectRiddleBank.kt` (до 3 вариаций на частые предметы квартиры, 0 спойлеров).
- [x] Довести игровую механику ВСЕХ 9 типов заданий в `QuestGenerator.kt` и `GameSessionController.kt`:
  - `RIDDLE`, `FIND`, `BRING`, `COUNT` (распознавание русских числительных 1..20 словами и цифрами + реальные стуки), `SEQUENCE`, `CHOICE`, `RITUAL` (только безопасные действия), `PERSONAL`, `SILENCE` (с фантомным звуком и защитой микрофона от самотриггера).
- [x] Добавить психологические уловки рассказчика Muse: запоминает прошлые ошибки и задержки игроков, подначивает по имени (`SUSPECT`, `LIAR`, `narrator_lies`).

## Фаза 2 — Студийный хоррор-звук и голос Muse

- [x] Расширить `app/src/main/assets/sounds/` до 27 реальных аудиоассетов:
  - 4 бесшовных эмбиента под разные семейства сценариев (`ambient_eerie.ogg`, `ambient_ominous.ogg`, `ambient_wind.ogg`, `ambient_water_drops.ogg`).
  - 5 клипов реального рояля Yamaha C5 (`piano_dissonant.wav`, `piano_wrong_arpeggio.wav`, `piano_lone_false_note.wav`, `piano_low_toll.wav`, `piano_cluster_stinger.wav`).
  - 18 CC0 фоли и стингеров (тики часов, стекло, дополнительные шаги и стуки в дерево).
- [x] Динамическая кривая страха в `HorrorAudioController.kt` (поддержка всех 10 семейств, мёртвая тишина перед ударами).
- [x] Кэширование реплик и `AudioFocus` в `MuseNarrator.kt`, стабильный `MuseVoiceDsp` (HPF 110 Гц, bounded reverb, мягкий `tanh` лимитер).
- [x] Акустический аудит всех файлов `assets/sounds/` и проверка их наличия в релизном APK.

## Фаза 3 — Промышленная надёжность микрофона, Vosk, Speaker ID и постоянный ключ подписи

- [x] Создать постоянный ключ подписи `~/.gemini/config/questhorror-release.keystore` (вне репозитория, в git НЕ коммитится) и подключить его в `app/build.gradle.kts`.
- [x] Усилить `LocalSpeakerIdentifier.kt`: спектральное вычитание фонового шума комнаты перед MFCC, адаптивные пороги по `voiceSpread`, оценка качества записи (`SampleQuality`).
- [x] Усилить `QuestVoiceEngine.kt`: корректный `AudioSource.MIC`, адаптивный порог шума, мягкое автоусиление для Vosk, жёсткий гейт `RECORD_AUDIO`.
- [x] Расширить `AnswerMatcher.kt`: русские числительные (`1..20`), последовательности слов, 44+ популярных русских имён с разговорными вариантами.

## Фаза 4 — Мастер чужих квартир, каталог 60 сценариев, статистика и полировка OLED UI

- [x] Пошаговый мастер настройки для новых квартир (`OnboardingWizardScreen.kt`).
- [x] Каталог всех 60 сценариев (`ScenariosScreen.kt`): группировка по 10 семействам, метки пройденных сценариев, тизер входа «Найденный телефон», режим «Случайный неигранный».
- [x] Единый вход «Найденный телефон» (`Phase.FOUND_PHONE_ENTRY`) в `GameScreen.kt` и `GameSessionController.kt` + отображение метки артефакта телефона во время дедуктивных глав.
- [x] Экран хроники ночей и статистики (`StatsScreen.kt`): открытые финалы, история по игрокам, повтор по `SEED`.
- [x] Кинематографическая полировка: `AnimatedContent` переходы, визуальный сейсмограф в `SILENCE_CHECK`, дозированный haptic feedback.

## Фаза 5 — Расширенные тесты и статический анализ

- [x] 46 JVM unit-тестов (7 наборов, 0 ошибок, 0 пропущенных):
  - все 60 сценариев, 10 семейств × 6, уникальность `foundPhoneHook`,
  - 36 дедуктивных загадок `DeductionRiddleBank` + проверка всех вариаций `ObjectRiddleBank` без спойлеров,
  - все 9 типов заданий, числительные, последовательности, имена, стоп-фраза,
  - Speaker ID, DSP/аудио и `ScareDirector`,
  - сквозное прохождение `GameSessionController`, включая `Phase.FOUND_PHONE_ENTRY`, `openingWhisper`, `clock_tick`/`door_handle`.
- [x] Прогнан `gradle -p quest-horror testDebugUnitTest lintVitalRelease assembleRelease --no-daemon` — `BUILD SUCCESSFUL`.

## Фаза 6 — Финальная сборка `1.0.0`, верификация, Git и уведомление

- [x] `versionCode = 10`, `versionName = "1.0.0"` в `app/build.gradle.kts`.
- [x] Собрать `testDebugUnitTest lintVitalRelease assembleRelease --no-daemon` (`arm64-v8a` only).
- [x] Проверить `apksigner verify --verbose --print-certs`, `zipalign -c -v 4`, `aapt2 dump badging`, `unzip -l` (только `arm64-v8a`, 27 звуков, `vosk-model-small-ru-0.22.zip`, `scenarios.json`).
- [x] Скопировать в `/storage/emulated/0/Download/QuestHorror-1.0.0-arm64.apk` и `/storage/emulated/0/Download/SHA256SUMS-1.0.0.txt` (SHA-256 проверен).
- [x] Обновить `README.md` и создать `CHANGELOG.md` (версия `1.0.0`, имя APK и SHA-256 синхронизированы).
- [x] Сделать чистый коммит и пуш в `origin/quest-horror` (без `vosk-model-small-ru-0.22.zip` и `.keystore`).
- [x] Отправить уведомление `agy-notify post` и убрать устаревшую задачу cron `task_200362_5807`.
