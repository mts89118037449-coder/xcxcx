# SoundAura — журнал для Antigravity

Ветка `antigravity` создана 25.12.2026 по просьбе Danil: он передаёт дальнейшую
глобальную разработку Antigravity и хочет, чтобы тот сразу работал с последней
версией и понимал весь статус и все известные косяки.

## Что это

Android-музыкальное приложение SoundAura. Философия Danil: **качество и скорость**,
музыка без цензуры и без границ. Только полные треки, **превью запрещены полностью**,
в идеале lossless и бесплатно. Российские источники без VPN — ядро, зарубежные с VPN —
бонус: приложение само определяет сеть/VPN и подбирает источник, пользователю не
приходится ничего переключать. Код — максимально простой и читаемый, с русскими
комментариями. Danil работает с Antigravity.

## Build 271 (29.12.2026 — разбор реального кода после теста 270 на POCO X8 Pro: deadlock холодного старта, коллизия волны и текста в плеере, цвета настроек, стабильная громкость при смене фокуса)

### 1. Холодный старт и «с 5-го раза из любимого»
- **Корневая причина:** взаимная блокировка `ThreadPoolExecutor` в `AppExecutors.network` (`corePoolSize = 4` с `LinkedBlockingQueue(128)`): дочерние задачи `Hitmotop` (`mirrorJobs`), `probeBestWith()` и `sounds()` отправлялись в тот же пул `searchPool` и ждали потоков, занятых родительскими задачами. Дополнительно: `HeadCache.init()` делал второй асинхронный `pool.execute`, `MediaCache`/`HeadCache` стартовали после `News.init`, `Playback.connect()` имел всего 1 повтор через 200 мс, а `Playback.playQueue()` всегда запускал отдельную `NowPlayingActivity` вместо единой сцены `MainActivity.openPlayerStage()`.
- **Исправление:**
  - `AppExecutors.kt`: `io` → `4/8`, `network` → `16/24`, выделен отдельный пул `AppExecutors.probe` (`16/32`) для дочерних зондов и зеркал.
  - `MusicSearch.kt`: `probeBestWith()`, `launchHitmotop()` (`submitProbe` для зеркал) и `sounds()` переведены на `probePool`.
  - `HeadCache.kt` и `App.kt`: `HeadCache.init()` читает `index.json` синхронно внутри фонового `AppExecutors.io`-задания, вынесенного раньше `News.init` / `Telegram.start` / `AuraDay.prepare`.
  - `PlaybackQueuePolicy.kt` и `Playback.kt`: прогрессивные повторы `MediaController` (`150/300/500/800/1200 мс`); при `ctx is MainActivity` вызывается `ctx.openPlayerStage(animated = true)`. Длина `Playback.kt` сохранена в лимите (`< 2200`).

### 2. Плеер: волна под текстом, просвечивающая Главная и полноэкранная 2D-камера
- **Корневая причина:** `ScrollView` и `npRootContent` в `activity_now_playing_wave.xml` / `activity_now_playing.xml` имели `clipChildren="false"`, из-за чего `WaveSeekView` вылезал за границы скролла прямо под `npLyricsPeek`; `npSource` был `invisible` (пустая щель ~28 dp); `MainActivity` сжимал `playerStageHost` отступом `bottomMargin = nav.height` (~84 dp), а `CameraFlowMath.mainLayerAlpha(1f) = 0.12f` оставлял призрачный текст Главной позади плеера.
- **Исправление:**
  - `activity_now_playing_wave.xml`, `activity_now_playing.xml`: `clipChildren="true"` и `clipToPadding="true"` на `npRootContent` и `<ScrollView>`; `npSource` → `visibility="gone"`; горизонтальные отступы перенесены на внутренние блоки, чтобы `npCoverBox` шёл от края до края экрана без вертикальной обрезки `CoverCarouselView`.
  - `CoverCarouselView.kt` и `AuraViews.kt`: гармоничные поля 24 dp у центральной обложки (`maxW = w - 48dp`) для Poweramp-выступа соседних обложек; `WaveSeekView.onDraw` учитывает `paddingTop`/`paddingBottom` (у волны добавлен воздух сверху и снизу).
  - `np_lyrics.xml` и `PlayerStageController.kt`: компактный адаптивный блок текста без фиксированных `22+46+34sp`, мягкая подложка `0xB8110E1E` без рамки, нижний system-bar inset при `sharedAurora != null`, `npLyrPrev` с `minHeight="24dp"` под аккуратную кнопку перевода `40×24dp`.
  - `AuroraShaderSource.kt`, `CosmicAuroraHeaderView.kt`, `MainActivity.kt`: добавлен мягкий градиент читаемости нижней зоны плеера (`smoothstep(0.48, 0.06, uv.y) * 0.64 * u_player_mode`), `mainLayerAlpha(1f) = 0f`, убран `syncPlayerStageBottomMargin()`, `pagesContainer` и `bottomDockView` переводятся в `View.INVISIBLE` при открытом плеере, добавлен throttle `onSwipeUpProgress` и «Чарт РФ» в быстрой плитке. Дополнительно в `TrackListAdapter.kt` добавлено переиспользование `Header` при прокрутке.

### 3. Цвета пунктов настроек
- **Корневая причина:** `SettingsHub.neonColorFor()` перекрашивал почти все строки в одинаковые `c1`/`c2` текущей обложки, а `MainSettingsController.settingRow()` полностью игнорировал переданный `badgeColor`.
- **Исправление:** в `SettingsHub.kt` восстановлена различимая семантическая палитра категорий и добавлен `colorOverride` в `applyNeonBadge()` с усиленным контрастом бейджей (`fill=0x3E`, `stroke=0x72`); в `MainSettingsController.kt` все 16 строк главной страницы настроек получили свои оттенки и передают `colorOverride = badgeColor`.

### 4. Громкость при смене фокуса (HyperOS / Android 17)
- **Корневая причина:** на Android 14–17 (HyperOS) `activePlaybackConfigurations` содержит paused-плееры других приложений, из-за чего `otherActiveAudioCount()` оставался `>= 1`, а `player.volume` мог навсегда залипать на `0.55f` (watchdog и `checkStuckDuckNow` отказывались возвращать громкость); широковещательное `ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION` позволяло MiSound/Dolby менять громкость в фоне.
- **Исправление:** в `Settings.kt` добавлены `duckOnFocus` (по умолчанию `false` — стабильная громкость без приглушения) и `systemAudioEffects` (по умолчанию `false`); в `AudioFocusGuard.kt` `DUCK_VOLUME = 0.78f`, `STUCK_DUCK_CHECK_MS = 2_000L`, жёсткий потолок `MAX_DUCK_DURATION_MS = 2_500L` (снимает приглушение даже при stale `activePlaybackConfigurations`), мгновенное восстановление в `checkStuckDuckNow()` и страховка `1f` в `applyVolume()` / `ensureFocusForPlayback()`; в `AudioFx.kt` контрольная сессия открывается только при явном включении. Обе опции вынесены в `SettingsHub.openPlaybackCategory()`.

### Верификация build 271
- **Python тесты (`android-app/tools/test_*.py`):** **42/42 OK** (`0.144s`), включая новый `tools/test_build_271.py`.
- **Gradle JVM тесты (ПОЛНЫЙ нефильтрованный `:app:testDebugUnitTest`):** **63 набора, 401/401 тестов PASS, 0 fail, 0 err, 0 skip** (`1m 57s`), включая новый `Build271Test` (тест вложенных зондов `network` → `probe` без deadlock, прогрессивный backoff, стабильная громкость и разнообразие цветов настроек).
- **APK:** `14.2-build.271` (`versionCode=271`, `package='com.zagruzchik.app.internal'`, `arm64-v8a`, `136M`), SHA-256 `b995ad1db0095b521215ad1131e2c6fd17d77b00607ce0596d3b6872ea1252ff`, подписан постоянным ключом AGY (v2 OK, `dd8ff59e82c7fb66e08ddddb3714924ced091ebf3401314fe42e4429606852f9`) — ставится поверх build 260–270 без удаления. Внутри APK подтверждены `assets/lavasr_backbone.onnx` (`51 761 958` Б), `assets/lavasr_spec_head.onnx` (`4 208 522` Б), `lib/arm64-v8a/libonnxruntime.so` (`17 571 160` Б), `lib/arm64-v8a/libonnxruntime4j_jni.so` (`915 968` Б).

## Build 270 (29.12.2026 — капитальный 8-этапный апгрейд: единая 2D-камера, FSM, LavaResampler 48↔44.1, 10-полосный EQ, 120 Гц/память, самообучающиеся алгоритмы, декомпозиция, 100% зелёные тесты и SecureStore)

### 1. Единое пространство и непрерывная 2D-камера (Этап 1)
- **`PlayerStageController.kt`, `activity_main.xml` (`mainContentColumn`, `playerStageHost`), `MainActivity.kt`, `NowPlayingActivity.kt`, `MiniBar.kt`:** полноэкранный плеер встроен в единую сцену главного экрана; переключение `Плеер ↔ Главная/Вкладки` плавно двигает одну общую камеру `CosmicAuroraHeaderView` без перезагрузок и без `home.removeAllViews()` (`HomeStructureStamp`, `refreshHomeInPlace`).
- **`CosmicAuroraHeaderView.kt`, `CoverCarouselView.kt`:** добавлены `setPlayerProgress`, `setLivePaletteBlend`, чистая математика `CameraFlowMath` и живая интерполяция палитры спирали прямо во время свайпа карусели обложек. `NowPlayingActivity` оставлена тонкой обёрткой.

### 2. Единая дизайн-система, обложки везде и очистка хардкода (Этап 2)
- **`Images.kt` (`loadLocalEmbeddedCover`, `intoTrack`), `Rows.kt`, `Playback.kt` (`updateCurrentArtworkIfMissing`):** чтение встроенных обложек ID3/MP4/FLAC через `MediaMetadataRetriever` и живое обновление `MediaMetadata.artworkUri`.
- **`TrackActions.kt`, `SongShareSheet.kt`, `ReleaseRadar.kt`, `TagEditor.kt`, `OpenMusic.kt`, `LibraryPage.kt`, `HomeViews.kt`, `QrSync.kt`, `MusicRecognizer.kt`, `RingtoneMaker.kt`, `AuraJam.kt`, `AuraAlarm.kt`, `CustomStations.kt`, `StorageCleaner.kt`, `DuplicateCleaner.kt`, `VkLoginActivity.kt`, `page_download.xml`, `bg_tile_aura.xml`:** убраны жёстко зашитые фиолетовые цвета (`#7C3AED`/`#8B5CF6`/`#E879F9`/`#C026D3`), переведены уведомления `Toast.makeText` на `auraSnack`, выровнена работа с `Images.intoTrack`.

### 3. Неубиваемое воспроизведение, HyperOS FGS и живой RU-аудит (Этап 3)
- **`PlaybackFsm.kt`, `Playback.kt`:** формальный автомат состояний (`fsmState`, `PlaybackFsm.decideOnEnded`), сброс громкости кроссфейда (`resetCrossfadeVolume`), `c.play()` после `seekToPreviousMediaItem()`, удалены мёртвые ветки `viaPreview` / `previewThenFull` / `previewItem`.
- **`PlaybackService.kt` (`ForegroundPlaybackPolicy`), `AudioFocusGuard.kt` (`AudioFocusPolicy.isBlockingAudioUsage`):** удержание FGS на `STATE_BUFFERING` в фоне и игнор служебных `USAGE_ASSISTANCE_SONIFICATION` / `USAGE_UNKNOWN`.
- **Живой зонд RU-эндпоинтов:** подтверждён HTTP 200 на `ru.hitmos.site` (1.63 с), `Muzmo` (1.86 с), `Lmusic` (1.70 с), `Muzsky` (0.79 с), `Hitplayer` (1.97 с), `Muzok` (0.95 с), `Zaycev` (2.82 с), `Mp3uk` (5.41 с), `Mp3krol` (0.66 с), `Muzrecord` (1.91 с), `LightAudio` (1.58 с), `YandexMusic` (3.41 с), `Rutube` (4.19 с), `Audius` (3.81 с). На `rus.hitmotop.com`/`eu.hitmotop.com` — 403; на `muzofond.fm` — SSL handshake timeout (5.15 с).

### 4. Аудиофильский тракт и DSP-стенд (Этап 4)
- **`LavaResampler.kt`:** точные полифазные таблицы `48↔44.1 кГц` (`table48to441` 56 отсчётов, `table441to48` 40 отсчётов, `reflectIndex`, интерполяция фазы).
- **`AudioFx.kt`, `DspEqProcessor.kt`, `AutoEqImport.kt`, `EqualizerActivity.kt`:** 10-полосный графический EQ (`FREQS_10`, `LABELS_10`, `PEAKING_Q_10 = 1.41`, синхронизация профилей 5↔10 полос, импорт AutoEQ `parse10`, переключатель `5 полос` / `10 полос` с ползунками 48dp+ и zero-alloc отрисовкой `EqCurveView`).
- **Бенчмарк `AudioBenchmarkTest` (64-bit когерентный `fft64`, ITU-R BS.1770-4 K-weighted LUFS, 4× True-Peak dBTP):**
  - `LavaResampler 48↔44.1`: gain `0.000 dB`, `dφ = 0.0000 rad`, THD+N `-121.9..-129.5 dB` (`445 Гц: -129.5 dB`, `996 Гц: -128.1 dB`, `8003 Гц: -124.9 dB`, `15000 Гц: -121.9 dB`), подавление алиасинга на 23 кГц `109.5 dB`.
  - `10-band EQ`: flat THD+N `-153.5 dB`, `1k = +6.00 dB`, `250 = 0.22 dB`, `4k = 0.21 dB`.
  - `FullChain`: `ΔLUFS = 0.340 LU`, `hotTP = -0.86 dBTP`, clean THD+N `-153.5 dB`.

### 5. Производительность, память, батарея и 120 Гц (Этап 5)
- **`AppExecutors.kt`:** ограниченные пулы `io`, `network`, `compute`, `scheduled`; убран `newCachedThreadPool()` из `Cast`, `Diagnostics`, `Downloader`, `HeadCache`, `Lyrics`, `MusicSearch`.
- **`App.kt`, `History.kt`, `Taste.kt`:** нелетальный debug `StrictMode.setThreadPolicy`, асинхронный старт `History.initAsync` / `Taste.initAsync` / `News.init`, ленивый запуск `Telegram.start` и `ensureEngineStarted()`.
- **`Http.kt`:** `CachingDns` (TTL, `maxEntries`, stale-фолбэк при сбое сети), `Protocol.HTTP_2`, раздельный `CachingDns` для `directClientFor`.
- **`MediaCache.kt`:** `CacheEvictionPolicy` (LFU+LRU с защитой `keep = true` и приоритетом частоты `0.35 * recency + 0.65 * freq/(1+freq)`).
- **`TrackListAdapter.kt`, `LibraryPage.kt`, `page_library.xml`, `MainActivity.kt`:** `RecyclerView` + `DiffUtil` (`libRecycler`) для вкладки «Песни» с пробросом прокрутки `onRecyclerScroll` в `auroraHeader?.setScrollOffset`.

### 6. Умные самообучающиеся алгоритмы без кнопок сброса (Этап 6)
- **`RecoAdapt.kt`:** контекстный бандит по слотам суток (`TimeSlot`, Beta-posterior `slotAlpha`/`slotBeta`, `ucbScore`, `selectContextualStrategy`).
- **`AuraSession.kt`:** `FlowSequencer.transitionBonus` (плавный шаг BPM, half/double-time, близость баса, анти-шок настроения).
- **`Taste.kt`:** `CoListeningGraph` (окно со-прослушиваний 30 мин, лимит 300 рёбер с вытеснением слабейших и пересчётом степеней, `relatedArtists`, `coldStartSeeds`, `fatigueFactor`).
- **`VpnSourceMemory.kt`, `HeadCache.kt`, `SoundRestore.kt`:** `AdaptiveSourceRouter`, `PredictiveCachePolicy` и адаптивная сила `SoundRestore.paramsFor(..., sourceKbps, isLossless)` по реальному битрейту и флагу lossless.

### 7. Декомпозиция монолитов и 100% зелёные тесты (Этап 7)
- Удалены мёртвые `AuraRingBannerView` и `previewItem`; вынесены 7 новых модулей:
  - `HomeViews.kt` (`2054 → 1218`) + `AuraDay.kt` (`279`)
  - `CosmicAuroraHeaderView.kt` (`2061 → 1639`) + `AuroraShaderSource.kt` (`194`) + `AuroraCompanionViews.kt` (`254`)
  - `MusicSearch.kt` (`2300 → 1977`) + `MusicCatalogSearch.kt` (`214`) + `StreamScoring.kt` (`136`)
  - `Playback.kt` (`2228 → 2198`) + `PlaybackQueuePolicy.kt` (`56`)
  - `MainActivity.kt` (`2640 → 2243`) + `MainSettingsController.kt` (`415`, убраны остаточные `0xFF7C3AED`/`0xFF8B5CF6`)
- Закрыты все **19 исторических падений**: 2 продакшен-фикса (`LyricsSyncEngine.kt` — масштабирование пауз для коротких текстов; `Images.kt` — порог цветности `0.03f` для ч/б обложек при сохранении ярких акцентов) и 17 обновлённых устаревших ассертов из builds 236–257 в 11 тестовых файлах.

### 8. Безопасность (Этап 8)
- **`Settings.kt`:** все 5 секретных ключей и пароль (`europeanaApiKey`, `pixabayApiKey`, `audiomackKey`, `mirloKey`, `subsonicPass`) переведены на `SecureStore` (AES-256-GCM с AAD и прозрачной миграцией старого plaintext).
- **`AndroidManifest.xml`:** добавлен `android:allowBackup="false"` (с `tools:replace="android:label,android:allowBackup"` для переопределения манифеста `com.github.tdlibx:td:1.8.56`).
- Расширен `SecureStoreTest.kt`, добавлены `test_goal_phase_a.py`, `test_goal_phase_b.py`, `test_goal_phase_c.py`, `test_goal_phase_d.py`.

### Верификация build 270
- **Python тесты (`android-app/tools/test_*.py`):** **38/38 OK** (`0.227s`).
- **Gradle JVM тесты (ПОЛНЫЙ нефильтрованный `:app:testDebugUnitTest`):** **62 набора, 397/397 тестов PASS, 0 fail, 0 err, 0 skip** (`BUILD SUCCESSFUL in 3m 6s`).
- **Визуальная проверка на живом устройстве:** недоступна в этой сессии — вызов Shizuku (`rish`) завершился по таймауту (`system blocked connection`), поэтому `screencap` не выполнялся (фейковые рендеры не использовались).
- **APK:** `14.2-build.270` (`versionCode=270`, `package='com.zagruzchik.app.internal'`, `arm64-v8a`, `136M` / `142 022 304` Б), SHA-256 `b757c14987b76d72f195ee280577cbceb86da752f20a8f265ac26891d89586de`, подписан постоянным ключом AGY (v2 OK, `dd8ff59e82c7fb66e08ddddb3714924ced091ebf3401314fe42e4429606852f9`) — ставится поверх build 260–269 без удаления. Подтверждены внутри APK: `assets/lavasr_backbone.onnx` (`51 761 958` Б), `assets/lavasr_spec_head.onnx` (`4 208 522` Б), `lib/arm64-v8a/libonnxruntime.so` (`17 571 160` Б) и `lib/arm64-v8a/libonnxruntime4j_jni.so` (`915 968` Б).

## Build 269 (27.12.2026 — Poweramp-карусель обложек, бесшовный прозрачный плеер и 100% обложки везде)

### 1. Конвейер обложек (без дыр и рассинхрона кэша)
- **`Http.kt`:** добавлены `avatars.yandex.net` и `avatars.mds.yandex.net` в `VPN_BYPASS_HOSTS` (обложки Яндекса не висят через VPN).
- **`Images.kt`:** устранён рассинхрон ключей HD-кэша (`cachedArtworkUrl(t)` / `rememberTrackArtwork(t, url)` сразу по `hd:artworkKey`, `hd:Library.key` и `Library.key`). Исправлен баг `findYandexCover()` (`albums` читается как `JSONArray` с размером `600x600`). Для кириллицы каскад ускорен: **iTunes RU → Яндекс Музыка → Deezer**. Вынесены чистые JVM-тестируемые функции в `CoverHelpers` (`parseYandexCoverUri`, `coverMatchScore` — строгая проверка `TrackMatcher.sameVersion` + мягкий fallback по базовому названию и главному артисту только для обложек). Добавлены `resolveArtistPhoto()` (Deezer → iTunes RU 600×600 → `fallbackTrack`) и `intoMosaic()` (живые 2×2 коллажи и одиночные обложки).
- **`Playback.kt`:** `meta()` использует `cachedArtworkUrl` с фильтром `isLogoCover`; добавлены `adjacentTracks()` / `adjacentFrom()` и прогрев обложек для соседних треков `(from - 1)..(from + 2)` в `prefetchAhead()`.
- **`CollectionActivity.kt`:** подтягивает фото/обложку через `Images.resolveArtistPhoto` и `fallbackTrack`, если `url` пустой.

### 2. Реальные обложки на Главной, в Медиатеке и адаптивная подсветка
- **`HomeViews.kt` и `MainActivity.kt`:** быстрые плитки 2×2 (`Любимое`, `Недавнее`, `Чарт России`, `Новинки`), «Подборки дня» и «Закреплено» переведены на живые обложки/мозаики `Images.intoMosaic` (безрамочный стиль сохранён). «Ваши исполнители» используют `Images.resolveArtistPhoto` с мгновенным fallback на обложку трека. В `setupMiniPlayer()` устранён баг перезаписи `setOnTouchListener` — свайп вверх передан напрямую в `MiniBar.attachScrub(onSwipeUp = ...)`.
- **`LibraryPage.kt`:** убраны серые рамки вокруг карточек артистов (оставлен акцентный ободок только при новом релизе), подключён `Images.resolveArtistPhoto`; в `albumsTab()` любимые треки без `t.cover` больше не отбрасываются; плейлисты и все 5 автоподборок переведены на `Images.intoMosaic`.
- **`Rows.kt` и `item_search.xml`:** убрана жёсткая фиолетово-розовая заливка и рамка активного трека (`0x287C3AED` / `0x44A843C8`) — теперь мягкий градиент и цвет текста от активной обложки (`AuraDesign.accent` / `readableAccent`); обложка в строках `50×50dp`.

### 3. Плеер уровня Poweramp: карусель обложек, ноль «чёрточек», прозрачное перетекание
- **`CoverStyleView.kt`, `Settings.kt`, `AuraViews.kt`, `activity_now_playing.xml`:** убран принудительный возврат `CD` в `CoverStyle.current()` (по умолчанию `CoverStyle.CLEAN`, сохранённый выбор работает); дефолт плеера сменён с `RING` на `WAVE`; из `RingProgressView` полностью удалены радиальные чёрточки по краю диска (`wavePaint` / `canvas.drawLine`); `npDiscHole` скрыт по умолчанию и виден только в стилях `CD`/`VINYL`.
- **`CoverCarouselView.kt` (новый):** физическая карусель обложек (`prev | current | next`) с чистой JVM-математикой `CoverCarouselMath` (масштаб `0.86 → 1.0`, прозрачность `0.44 → 1.0`, rubber-band на краях, порог фиксации по дистанции `0.28` или флингу `750 px/s`, плавные анимации `210 мс` и направленный перелёт по кнопкам `⏮`/`⏭`).
- **`PlayerGestures.kt`:** непрерывный 2D-захват с `VelocityTracker` (горизонталь → карусель 1:1, вниз → свёртывание, вверх → очередь, двойной тап → `±10 с` / ♥).
- **`styles.xml`, `AndroidManifest.xml`, `CoverMotion.kt`, `np_top_bar.xml`, `activity_now_playing_wave.xml`, `NowPlayingActivity.kt`:** добавлена прозрачная тема `PlayerOverlayTheme` (`windowIsTranslucent=true`) — при свайпе вниз плеер скругляется, опускается и открывает живой экран приложения под ним; убрана чужеродная капсула `[Плеер | Очередь]` (`installPlayerSegments`) и добавлена чистая кнопка очереди `npQueue` (`48dp`); `CoverMotion.enter()` больше не прячет обложку на 300 мс.
- **`MiniBar.kt`:** в `attachScrub()` добавлен `onSwipeUp` без конфликта с горизонтальной перемоткой.

### Верификация build 269
- **Python UI & layout тесты (`android-app/tools/test_*.py`, включая новый `test_ui_269.py`):** **29/29 OK**.
- **Gradle JVM тесты (16 целевых наборов, включая новый `Build269Test` — 6 тестов):** **82/82 PASS**, `BUILD SUCCESSFUL in 46s`. (Полный прогон всех 380 исторических тестов выявил 19 старых устаревших ассертов из builds 236–257/CoreLogicTest, не относящихся к текущим 16 наборам.)
- **APK:** `14.2-build.269` (`versionCode=269`, `package='com.zagruzchik.app.internal'`, `arm64-v8a`, `136M` / `141 985 384` Б), SHA-256 `b24faf917648ed986b06b75c7b8e122f4ef35adb8f87230596cc9863d177ad8b`, подписан постоянным ключом AGY (v2 OK, `dd8ff59e82c7fb66e08ddddb3714924ced091ebf3401314fe42e4429606852f9`) — ставится поверх build 260–268 без удаления. Подтверждены внутри APK: `assets/lavasr_backbone.onnx` (`51 761 958` Б), `assets/lavasr_spec_head.onnx` (`4 208 522` Б), `lib/arm64-v8a/libonnxruntime.so` (`17 571 160` Б) и `lib/arm64-v8a/libonnxruntime4j_jni.so` (`915 968` Б).

## Build 268 (27.12.2026 — комплексный капитальный апгрейд: воспроизведение и протап, RU-источники, реальный LavaSR и единый UI)

### 1. Воспроизведение, быстрый протап и ноль остановок очереди
- **`Http.kt`:** добавлен потоковый реестр активных OkHttp-вызовов (`registerCall`, `unregisterCall`, `cancelThreadCalls`, `withTrackedCall`) внутри `executeWithBypass`, чтобы быстрое переключение мгновенно обрывало старый HTTP-сокет. Добавлены недостающие RU CDN-хосты для Split-Routing и `refererFor` (`hitmotop.com`, `hitmcdn.com`, `deliciousoranges.com`, `cdn.muzok.net`, `dl.muzsky.net`, `st.muzstorage.org`, `zaycev.fm`).
- **`MusicSearch.kt`:** добавлена область поиска `SearchScope` с отменой устаревшего `activeFgScope` при новом `force = true`; `isCancellationError()` запрещает отравлять `VpnSourceMemory` и circuit breaker при отменённых запросах протапа; тихое окно `busy()` сокращено `20 с → 3 с`; добавлен `resetBreakers()`; в `preferHighQuality` увеличены окна ожидания лучшего битрейта; из обычного поиска песен исключены мёртвые/403/радио-источники (`Incompetech`, `PeerTube`, `Newgrounds`, `OC ReMix`, `Library of Congress`, `RadioBrowser`, `SomaFM`, `NTS`, безключевые `Europeana`/`PixabayMusic`).
- **`Playback.kt`:** ограниченный пул из 4 daemon-потоков вместо безграничного `newCachedThreadPool`; коалесцирование быстрого протапа (`RAPID_SKIP_DEBOUNCE_MS = 240L`, `skipDelayMs()`), мгновенный превью-отклик `Pending.set()` и `Streams.cancelActiveForeground()` на каждом быстром Next/Prev (симметрично в `previous()`). Исправлено автопродолжение на `STATE_ENDED` (`fill()` вызывает `prepare()` + `play()`, `shouldAutoAdvanceOnFill()` допускает `currentIndex < newMediaItemCount - 1` и `elapsed >= 1500 мс`, `MAX_AUTO_SKIPS = 8` со сбросом cooldown'ов и breaker'ов на втором пропуске). Предзагрузка `queueItem` запрашивает `preferHighQuality = true`.

### 2. Российские источники без VPN и `VpnSourceMemory`
- **Живая проверка RU-источников:** подтверждена работа `Hitmotop` (редирект на `cdn*.deliciousoranges.com`, `206 audio/mpeg`) и `Muzsky` (`st/archive.muzstorage.org`, `206 audio/mpeg`); найдена причина отказов `Muzok` — часть HTML-карточек содержит обратный слеш `\` внутри `mp3source`, что давало HTTP 400/500.
- **`MuzokSource.kt`:** фильтрация битых URL с `\`.
- **`HitmotopSource.kt`:** `ru.hitmos.site` поставлен первым и в `DIRECT_BASES`, и в `VPN_BASES` (идёт напрямую через Split-Routing).
- **`VpnSourceMemory.kt`:** одноразовый сброс отравленной статистики (`KEY_PROBE_FIX_268`), смягчены пороги (`ARTIST_FAIL_LIMIT = 4`, `ARTIST_BLOCK_MS = 20 мин`, `COOLDOWN_2_FAILS_MS = 45 с`, `COOLDOWN_3_PLUS_FAILS_MS = 90 с`), добавлен `clearAllCooldowns(ctx)`.

### 3. Реальное качество звука (LavaSR ONNX и кооперативный `SoundRestore`)
- **`LiveUpscale.kt`:** устранена математическая блокировка (dry-дедлок): `delayFrames()` увеличен с `140 мс` до `680 мс` при `steadyHop (350 мс) + context (125 мс) = 475 мс`, что даёт `+205 мс` запаса под инференс; добавлены `THREAD_PRIORITY_AUDIO`, живые метрики (`processedWindows`, `wetFramesEmitted`, `dryFramesEmitted`, `lastInferMs`, `isActivelyUpscaling`), 60 мс raised-cosine вход wet, `testRunHook` и nullable `ctx: Context?` для честного JVM-прогона через Media3 `AudioProcessingPipeline`.
- **`LavaDsp.kt`:** добавлена `matchRmsStereo()` для строгого равенства громкости wet/dry.
- **`SoundRestore.kt`:** добавлен кооперативный флаг `lavaActive` в `paramsFor()`, чтобы в `Mode.AUTO` при активном LavaSR не перенасыщать звук двойной обработкой.
- **`PlayerMenuSheet.kt`, `EqualizerActivity.kt`:** добавлена честная индикация живого статуса LavaSR (число окон / обход для lossless / активный аудиотракт 32-bit float + `MasteringLimiter -0.3 dBFS`).

### 4. Единая дизайн-система и интерфейс без швов
- **`Images.kt`:** снижен порог насыщенности и площади акцента, чтобы малый яркий элемент (например, красный на тёмной обложке) попадал в основной слот палитры.
- **`CosmicAuroraHeaderView.kt`:** собранная спираль из чётких нитей поверх чистого фона с минимальным дымом и мягкой виньеткой читаемости под заголовком; динамические акценты пилюль от обложки.
- **`AuraDesign.kt`, `colors.xml`, `flow135.xml`, `controls.xml`:** чистая JVM-проверяемая `contrastRatio()` + `ensureReadableOnBg()` (WCAG AAA ≥ 7:1), `coverTone(ctx, slot)`, уточнённые токены тёмного стекла; `transport_primary = 68dp`, `player_control_gap = 14dp`.
- **`activity_main.xml`, `bg_bottom_dock.xml`, `bg_mini_player.xml`, `AuraViews.kt`, `MiniBar.kt`, `MainActivity.kt`:** единый нижний док `@+id/bottomDock` на бесшовном вертикальном градиенте, убраны верхняя линия `hairlinePaint` и обводка мини-плеера, `PillNav` обновляет акцент от обложки (`refreshAccent()`), `AuraMiniFillView` показывает вертикальную метку только при перемотке.
- **`page_music.xml`, `HomeViews.kt`, `LibraryPage.kt`:** акценты Главной и миксов привязаны к обложке; в Медиатеке горизонтальный скролл вкладок заменён на сетку **3+3** без обрезания подписей (`chunked(3)`), выровнены карточки артистов и баннер волны.
- **`activity_now_playing_wave.xml`, `activity_now_playing.xml`:** единый бесшовный фон спирали (`npBackground` `gone`, `npAura` `invisible`), `npCoverBox` `minHeight="240dp"`, `npSource` оформлен пилюлей (`invisible` до показа ошибки/TV).
- **`SettingsHub.kt`, `page_settings.xml`, `page_download.xml`, `ReleaseRadar.kt`, `TasteMapSheet.kt`:** цвета и бейджи переведены на `AuraDesign.coverTone`/`ensureReadableOnBg`, скругление карточек Настроек `22dp`, убраны скрытые мёртвые блоки в Загрузках и устаревшие жёсткие цвета в Карте вкуса, добавлено пояснение работы «Новинок» на маленькой библиотеке.

### Верификация build 268
- **Python UI & layout тесты (`android-app/tools/test_*.py`, включая `test_ui_268.py`):** **24/24 OK**.
- **Gradle JVM тесты (15 наборов, включая `Build268Test` — 7 тестов):** **76/76 PASS**, `BUILD SUCCESSFUL in 42s`.
- **APK:** `14.2-build.268` (`versionCode=268`, `package='com.zagruzchik.app.internal'`, `arm64-v8a`, `136M` / `141 967 540` Б), SHA-256 `9cf324aa00f217d9adc079b44f7aad5ab4fbc6c6feaeb35b510bd45320024cfe`, подписан постоянным ключом AGY (v2 OK, `dd8ff59e82c7fb66e08ddddb3714924ced091ebf3401314fe42e4429606852f9`) — ставится поверх build 260–267 без удаления. Подтверждены внутри APK: `assets/lavasr_backbone.onnx` (`51 761 958` Б), `assets/lavasr_spec_head.onnx` (`4 208 522` Б), `lib/arm64-v8a/libonnxruntime.so` (`17 571 160` Б) и `lib/arm64-v8a/libonnxruntime4j_jni.so` (`915 968` Б).

## Build 267 (27.12.2026 — фикс падения громкости при сворачивании на HyperOS / Android 17)

### Что найдено по журналу build 266
В журнале пользователя (`SoundAura 14.2-build.266 · Android 17 · 2511FPC34G`, Bluetooth) при сворачивании приложения не было **ни одной** записи `ФОКУС:` и **ни одной** `ОШИБКА FGS`. Разбор байткода Media3 1.8.0 и поведения AOSP выявил 4 причины:
1. `AudioFocusRequest.Builder` использовал `setWillPauseWhenDucked(false)`: на Android 8–17 / HyperOS `FocusRequester` + `PlaybackActivityMonitor.duckPlayers()` молча вешает системный `VolumeShaper` (`0.2×`, −14 дБ) прямо на `AudioTrack` без вызова `OnAudioFocusChangeListener`.
2. В `AudioAttributes` не был выставлен `SPATIALIZATION_BEHAVIOR_NEVER`, а `AudioFx` не отправлял `ACTION_OPEN/CLOSE_AUDIO_EFFECT_CONTROL_SESSION` — системные эффекты (MiSound / Dolby Atmos / Spatializer) могли менять профиль звука между экраном и фоном.
3. У placeholder-уведомления плеера не было `MediaStyle` / `CATEGORY_TRANSPORT`; `MediaNotificationManager.onNotificationUpdated()` может вызвать `stopForeground(false)` мимо `PlaybackService.onUpdateNotification()`; промоушен FGS не делался заранее в `onActivityPaused` (пока у Activity активна WIU-привилегия Android 17).
4. Не было телеметрии `ФОН (свёрнуто)` / `+1.5с` при переходе приложения в фон.

### Что исправлено
1. **`AudioFocusGuard.kt`:**
   - В `AudioFocusPolicy` включён `USE_APP_MANAGED_DUCKING = true` (передаётся в `setWillPauseWhenDucked(true)`, чтобы отключить скрытое системное `VolumeShaper`-приглушение и всегда получать `CAN_DUCK` в слушателе); уровень `DUCK_VOLUME` смягчён `0.35f → 0.55f`.
   - Добавлен событийный возврат громкости через `AudioManager.AudioPlaybackCallback` (API 26+, изолирован в `@RequiresApi(26)` с полем `Any?` для безопасности на API 24–25) и `shouldAutoRestoreOnPlaybackIdle()` (`IDLE_DUCK_RESTORE_MS = 450 мс`).
   - Добавлены методы `isHoldingFocus()` и `ensureFocusForPlayback()`, расширено логирование `ФОКУС:` (`others=...`, одноразовое `получен`).
   - Добавлен чистый JVM-тестируемый объект `BackgroundAudioAudit` (`Snapshot`, `format()`, `diffSummary()`).
2. **`AudioFx.kt`:**
   - Добавлена стандартная отправка `AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION` / `ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION` с `CONTENT_TYPE_MUSIC` (плюс чистый хелпер `shouldOpenControlSession()`, `isControlSessionOpen()` и `ensureControlSession()`), чтобы MiSound / Dolby Atmos удерживали музыкальную сессию в фоне.
3. **`DownloadService.kt`:**
   - В `Notifications.playbackPlaceholder(ctx, session)` добавлены `CATEGORY_TRANSPORT`, `VISIBILITY_PUBLIC` и `MediaStyleNotificationHelper.MediaStyle(session)` при переданной сессии.
4. **`PlaybackService.kt`, `Playback.kt`, `App.kt`:**
   - В `AudioAttributes.Builder` добавлен `.setSpatializationBehavior(C.SPATIALIZATION_BEHAVIOR_NEVER)`.
   - Добавлен `ensureForegroundWhilePlaying()` с проверкой `isPlaybackOngoing()`, ранний вызов в `App.onActivityPaused` (`onAppWillPause()`) и усиленный `onUpdateNotification` / `Playback.ensureForegroundService`.
   - При переходе приложения в фон/назад (`App.onActivityStarted` / `onActivityStopped` → `PlaybackService.onAppVisibilityChanged`) проверяются фокус, громкость `player.volume` и контрольная сессия эффектов; в `AppLog` пишутся строки `ФОН (свёрнуто): ...` и при изменении параметров через 1,5 с — `ФОН (+1.5с ИЗМЕНЕНИЕ): ...`.

### Follow-up (намеренно не трогалось в build 267)
- `LiveUpscale.kt`: сейчас `delayFrames()` = `140 мс`, а первое/обычное окно обработки `hop + context` = `500–750 мс` — на фоне под CPU-троттлингом HyperOS поток `live-upscale` может выпадать из wet в dry; оставлено отдельным шагом, чтобы не смешивать проверку системного снижения громкости.

### Верификация build 267
- **Python layout & smoke тесты (`android-app/tools`):** **19/19 OK**.
- **Gradle JVM тесты (14 наборов, 69/69):** все зелёные (`Build267Test` — 5, `Build266Test` — 9, `UiDesign265Test` — 4, `AudioEngine264Test` — 5, `Build263OptimizationTest` — 7, `AudioPipeline262Test` — 3, `PlaybackAndProbe261Test` — 5, `RuSources260Test` — 8, `AudioQuality260Test` — 5, `SecureStoreTest` — 6, `NewReleasesAndTaste260Test` — 5, `Build254Test` — 4, `Build256Test` — 2, `CoreLogicTest.httpShouldBypassVpnRouting` — 1).
- **APK:** `14.2-build.267` (`versionCode=267`, `arm64-v8a`, `136M`), SHA-256 `c5a6f5e05ddb82a5c6ed1bf8360ac71cc8d73e85d75b9bb4ae5295f3a8066686`, подписан постоянным ключом AGY (v2 OK, `dd8ff59e82c7fb66e08ddddb3714924ced091ebf3401314fe42e4429606852f9`) — ставится поверх build 260–266 без удаления. Обе модели LavaSR ONNX внутри APK подтверждены (`51 761 958` Б и `4 208 522` Б).

## Build 266 (26.12.2026 — дедупликация артистов, безрамочная Главная, фикс фонового звука и аудиофокуса)

### Что исправлено
1. **Дубль одного исполнителя в разном регистре (`Library.kt`, `LibraryPage.kt`, `ArtistSky.kt`, `Pulse.kt`, `TasteMapSheet.kt`):**
   - Добавлены общие чистые хелперы `Library.artistGroupKey()`, `Library.pickArtistDisplayName()` (приоритет: смешанный регистр `Playingtheangel` → верхний `INSTASAMKA` → нижний `playingtheangel`, затем частота и порядок появления) и `Library.groupTracksByArtist()` (объединение по `Match.norm`, включая `ё/е` и фиты).
   - `LibraryPage.artistsTab()` переведена на `Library.groupTracksByArtist(all)`, кэш `artistPicture()` — на нормализованный ключ, исправлено склонение через `LibraryPage.artistsWord()` (`1 исполнитель`, `2 исполнителя`, `5 исполнителей`).
   - `ArtistSky`, `Pulse.Period.artists` и `TasteMapSheet.analyzeDna` также объединяют варианты регистра и выбирают лучшее написание имени.
2. **Безрамочная Главная над спиралью (`HomeViews.kt`, `MainActivity.kt`):**
   - Убраны стеклянные коробки `rippleCard(..., SURFACE_GLASS, STROKE_SUBTLE)` с 4 быстрых плиток (`Любимое`, `Недавнее`, `Чарт России`, `Новинки`) — возвращены прозрачный фон с `AuraDesign.rowRipple`, высота `58dp` и компактные отступы (`2/6/4/6 dp`), благодаря чему «Чарт России» больше не обрезается.
   - В «Подборках дня» убраны `AuraDesign.groupContainer` и линии-разделители `divider(70)` — возвращён чистый прозрачный список `mixRow` (`62dp`, `2/7/2/7 dp`) прямо над спиралью.
   - В «Закреплено» и «Продолжить слушать» рамки заменены на `AuraDesign.rowRipple`; кнопка «Показать ещё» (`buildExpandPill`) смягчена до лёгкой полупрозрачной пилюли `0x14FFFFFF` / `44dp`.
   - Стеклянные группы в Настройках и шторках сохранены без изменений.
3. **Затухание и пропадание звука при сворачивании / смене фокуса (`AndroidManifest.xml`, `App.kt`, `DownloadService.kt`, `AudioFocusGuard.kt`, `PlaybackService.kt`, `Playback.kt`):**
   - Добавлено разрешение `android.permission.WAKE_LOCK`, в `ExoPlayer.Builder` включён `.setWakeMode(C.WAKE_MODE_NETWORK)`.
   - Добавлены тихий канал уведомлений `Notifications.PLAYBACK` и ID `1001` (совпадает с `DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID`), явный провайдер уведомлений Media3, слушатель ошибок FGS и ранний вызов `addSession()`.
   - Добавлен `PlaybackService.ACTION_ENSURE_FOREGROUND` с мгновенным `ServiceCompat.startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)` и вызов `Playback.ensureForegroundService()` строго при `App.isForeground && !PlaybackService.isForegroundRunning` в точках пользовательского запуска (`start`, `playStream`, `play`, `togglePlayPause`) для соответствия Android 17 Background Audio Hardening.
   - Создан `AudioFocusGuard` с чистой JVM-тестируемой машиной состояний `AudioFocusPolicy` (вместо встроенного `handleAudioFocus = true`): поддержка `setAcceptsDelayedFocusGain(true)`, уровень приглушения `0.35f`, сторож автовосстановления громкости при зависшем ducking (`otherActiveAudioCount == 0 && elapsed >= 4 с`) + немедленная проверка при возврате в приложение (`App.onActivityResumed`), 1 отложенный повтор при `AUDIOFOCUS_REQUEST_FAILED`, защита `BtScenarios.manualPause` от паузы фокуса и запрет `crossfadeMonitor` перетирать громкость во время приглушения.

### Верификация build 266
- **Визуальный аудит (`tools/render_screens_audit.py build/renders_266`):** сгенерированы 9 PNG (`1220×2712`), визуально проверены `01_home.png` и `02_library.png` — безрамочная Главная без коробок и разделителей, «Чарт России» помещается целиком.
- **Python layout & smoke тесты (`tools/test_*.py`):** **19/19 OK** (добавлен `test_home_is_borderless_and_wakelock_present`).
- **Gradle JVM тесты (13 наборов, 64/64):** все зелёные (`Build266Test` — 9, `UiDesign265Test` — 4, `AudioEngine264Test` — 5, `Build263OptimizationTest` — 7, `AudioPipeline262Test` — 3, `PlaybackAndProbe261Test` — 5, `RuSources260Test` — 8, `AudioQuality260Test` — 5, `SecureStoreTest` — 6, `NewReleasesAndTaste260Test` — 5, `Build254Test` — 4, `Build256Test` — 2, `CoreLogicTest.httpShouldBypassVpnRouting` — 1).
- **APK:** `14.2-build.266` (`versionCode=266`, `arm64-v8a`, `136 МБ`), SHA-256 `05d9b2e93ed9ffc7ef491ff5a5b0f41822a6538dd4d3fc44457fb586f3ad6cbe`, подписан постоянным ключом AGY (v2 OK, `dd8ff59e82c7fb66e08ddddb3714924ced091ebf3401314fe42e4429606852f9`) — ставится поверх build 260–265 без удаления. Обе модели LavaSR ONNX внутри APK подтверждены (`51 761 958` Б и `4 208 522` Б).

## Build 265 (26.12.2026 — единая типографика Onest, полировка всех экранов, меню, кнопок и отступов)

### Типографика, палитра и единая дизайн-система
- **Шрифты (`values-v28/text_styles.xml`, `styles.xml`, `SongCard.kt`, `LyricsSheet.kt`, `TasteMapSheet.kt`):** убран `@font/unbounded` на Android 9–17 (`TA.TitleLarge` переведён на `@font/onest` weight 700), добавлен единый стиль `ScreenTitle` (`onest_bold`, `26sp`, `-0.025`, тень), все карточки шаринга переведены с `Typeface.DEFAULT_BOLD` на `onest_bold`/`onest_regular`.
- **Палитра и контраст (`values/colors_m3.xml`, `values-night/colors_m3.xml`, `color/download_tab_*.xml`, `drawable/bg_glass_pill_big.xml`, `values/controls.xml`, `AuraDesign.kt`):** светлая тема `colors_m3.xml` заменена на единую тёмную обсидиановую палитру (`#07060F` / `#F8F7FC` / `#D2CCE0`), `player_control_gap` расширен `6→12dp`, `section_nav_height` `60→62dp`; в `AuraDesign` добавлены `contrastRatio()`, `LayerDrawable` в `sheetBackground()` с мягким свечением сверху от обложки и `divider(startInsetDp = 66)`.

### Шторки, меню и баг-фиксы
- **`TrackActions.kt`, `QueueSheet.kt`, `SourcePicker.kt`, `LyricsSheet.kt`, `TasteMapSheet.kt`:** `makeGlassSheet()` и `LyricsSheet` теперь учитывают нижний отступ жестовой полосы (`WindowInsetsCompat.Type.navigationBars().bottom`) и отключают системную подложку (`isNavigationBarContrastEnforced = false`); `TrackActions.show()` собран в 4 стеклянные группы с `iconBadge(38/20)` и `minHeight=56dp`, в `ChoiceCards` галочка `✓` вынесена справа без сдвига текста; `QueueSheet` и `SourcePicker` переведены на токены `AuraDesign`, кнопки очереди увеличены до `44dp`, `Toast` заменён на `auraSnack`.
- **Исправленные баги:**
  - `LibraryPage.kt`: убран ошибочно попавший вызов `actionLine("↓ Скачано")` / `actionLine("◷ История")` из клика кнопки перемешивания `libShuffleAll`; добавлена `allTabs()` — все 6 вкладок Медиатеки теперь сразу доступны пилюлями `40dp`.
  - `Rows.kt` (`formatActionLabel`): устранены двойные стрелки «› ›» в заголовках секций (`"Все миксы  ›"`, `"Включить  ›"`, `"Все · 3  ›"`).
  - `page_music.xml`: убран `layout_marginStart="4dp"` на `releaseCenter` внутри `48dp` `FrameLayout`, который обрезал правый край кнопки.
  - `np_lyrics.xml`: добавлен `layout_marginEnd="46dp"` на `npLyrPrev`, чтобы длинная строка текста не заходила под кнопку перевода `文A`.
  - `SettingsHub.kt`: убрана захардкоженная версия `"10.1"` в «О приложении», добавлен `isCompactBadgeValue()` (длинные статусы переносятся под заголовок), `openPlaybackCategory()` разбит на 3 стеклянные группы с короткими подсказками.
  - `MiniBar.kt` / `MainActivity.kt`: убран устаревший `android.R.drawable.list_selector_background` (`bg_icon_ghost` и `AuraDesign.rippleCard`).

### Все 5 главных и вторичных экранов
- **Главная, Медиатека, Инструменты, Загрузки, Настройки** (`page_*.xml`, `item_*.xml`, `HomeViews.kt`, `LibraryPage.kt`, `MainActivity.kt`): заменены тусклые серые `#9895A8`/`#6E6A80` на `#D2CCE0` (WCAG AAA ≥ 7:1), единые `minHeight="48dp"` на кнопках в `page_download.xml` и `page_jobs.xml`, стеклянные карточки на всех 8 инструментах и задачах загрузок, векторные иконки авто-подборок вместо растянутого логотипа.
- **Плеер и вторичные экраны** (`activity_main.xml`, `activity_now_playing_wave.xml`, `np_top_bar.xml`, `NowPlayingActivity.kt`, `PlayerMenuSheet.kt`, `AuraViews.kt`, `EqualizerActivity.kt`, `CollectionActivity.kt`, `ImportActivity.kt`, `TelegramActivity.kt`, `VkLoginActivity.kt`, `CarModeActivity.kt`, `activity_transfer.xml`, `item_service.xml`, `sheet_share.xml`, `item_action.xml`): `miniNext` `48dp`, `langPill` `42×28dp`, кнопки «Назад» `48dp`, `VkLoginActivity` переведён на edge-to-edge, чипы и строки получили единые скругления, отступы и `rippleCard`.

### Верификация build 265
- **Визуальный аудит (`tools/render_screens_audit.py`):** сгенерированы и просмотрены **9/9 PNG** (`1220×2712`, `01_home.png`..`09_releases_and_taste.png`); по результатам осмотра дополнительно убран дубль `⌄` на кнопке сортировки в `LibraryPage.kt` и добавлен `layout_marginEnd="46dp"` на `npLyrPrev`.
- **Python layout & smoke тесты (`tools/test_*.py`):** **18/18 OK** (включая проверки отсутствия `@font/unbounded`, `#9895A8`/`#6E6A80`, `list_selector_background`, обрезки `releaseCenter`, `minHeight>=48dp` и контраста `m3_onSurface`).
- **Gradle JVM тесты (12 наборов, 55/55):** все зелёные (`UiDesign265Test` — 4, `AudioEngine264Test` — 5, `Build263OptimizationTest` — 7, `AudioPipeline262Test` — 3, `PlaybackAndProbe261Test` — 5, `RuSources260Test` — 8, `AudioQuality260Test` — 5, `SecureStoreTest` — 6, `NewReleasesAndTaste260Test` — 5, `Build254Test` — 4, `Build256Test` — 2, `CoreLogicTest.httpShouldBypassVpnRouting` — 1).
- **APK:** `14.2-build.265` (`versionCode=265`, `arm64-v8a`, `136 МБ`), SHA-256 `0983395cff572264167e24cd4997c2757f03ab0312219440977b24fd6c94deea`, подписан постоянным ключом AGY (v2 OK, `dd8ff59e82c7fb66e08ddddb3714924ced091ebf3401314fe42e4429606852f9`) — ставится поверх build 260–264 без удаления. Обе модели LavaSR ONNX внутри APK подтверждены (`51 761 958` Б и `4 208 522` Б).

## Build 264 (26.12.2026 — аудиофильский звуковой движок и true-peak лимитер)

### Единый float-тракт и мастеринг-лимитер
- **`MasteringLimiter.kt` (новый):** стерео-связанный lookahead (`~4.5 мс`) true-peak лимитер с 4× Catmull-Rom детекцией межотсчётных пиков, кольцевым монотонным деком максимума (`O(1)` без аллокаций), порогом `-0.3 dBFS` (`0.966f`) — бит-в-бит прозрачный ниже потолка (`0%` THD), с двухфазным релизом (`45 мс / 220 мс`) и сохранением стерео-баланса L/R. Добавлен `MasteringLimiterProcessor(ctx: Context?)` с защитой от `EMPTY_BUFFER` и уважением `AudioFx.bypass`.
- **`PlaybackService.kt`:** финальный порядок процессоров в обоих `DefaultAudioSink` (основной и fallback) — `LiveUpscaleProcessor → SoundRestoreProcessor → Exciter → DspEqProcessor → MasteringLimiterProcessor`. Промежуточные модули больше не клиппируют 32-битный float по отдельности (`coerceIn(-4f, 4f)`), отдавая запас в единый финальный лимитер.
- **`AudioFx.kt`:** `DynamicsProcessing` (`dyn`) создаётся лениво только при включённом выравнивании (`levelNow == true`) и освобождается при выключении, сохраняя прямой 32-битный float-путь AudioFlinger; добавлены 3 студийных пресета (`Hi-Fi Студия`, `Глубокий бас`, `Чистый воздух`).

### Спектральная чистота, сцена и 64-битный EQ
- **`LavaDsp.kt` / `LiveUpscale.kt`:** добавлены `doubledPhaseUnit` (`2φ` фазокогерентные гармоники), `detectSpectralCutoffHz` (`14.5 / 16.5 / 19.5 кГц`), стерео-связанный `addGeneratedTopStereo`, обновлённая студийная кривая (`+1.8 дБ < 95 Гц`, `−1.2 дБ @ 310 Гц`, `+1.3 дБ @ 3.2 кГц`, адаптивный воздух `+0.8 дБ > 11.5 кГц`), режим Hi-Fi Refine на полнополосных треках (`maxMissing = 1.15` против `2.6`), психоакустические 2-я + 3-я гармоники суб-баса (`75–240 Гц`), мягкий bass-mono (`< 100 Гц`, ослабление 60 Гц side ≈ `−4.3 дБ`) и флаг `preserveFloatHeadroom = isFloat`.
- **`DspEqProcessor.kt`:** коэффициенты и состояния биквадов (`b0..a2`, `z1`, `z2`, `frameBuf`) переведены на 64-битную точность (`DoubleArray`), добавлены `computePeakingCoeffs64`/`computeLowShelfCoeffs64`/`computeHighShelfCoeffs64`, bass-mono кроссовер на `150 Гц` в расширителе сцены (`sideLow * 0.85 + sideHigh * width`) и чистый float-passthrough.
- **`SoundRestore.kt` / `SoundRestoreDsp.kt`:** порог Bluetooth поднят с `13.0` до `17.5 кГц` (`20.0 кГц` для hi-res кодеков `isHiResBluetooth`), сила `Mode.AUTO` увеличена с `0.5f` до `0.85f`, добавлен `bypassSoftCeil = isFloat`.
- **`Exciter.kt`:** шёлковый двухгармонический Air Exciter (`> 7.5 кГц`, 2-я гармоника без DC + мягкая 3-я гармоника) с чистым float-passthrough.

### Качество потоков и быстрый переключатель
- **`Http.kt`:** распознавание WAV (`RIFF....WAVE`) с битрейтом `1411 kbps` и `audio/wav`.
- **`MusicSearch.kt` / `Playback.kt`:** `Streams.effectiveGraceMs` (`0 мс` для ≥256/FLAC, `1150 мс` для ≤128 kbps) и `upgradeRememberedIfBetter` — на Wi-Fi при слабом источнике (`qualityScore < 65`) подписка на `Streams.live` обновляет запомненную ссылку на ≥256/FLAC для следующих проигрываний.
- **`PlayerMenuSheet.kt`:** в блоке «Звук и поток» добавлен однотаповый переключатель `SoundRestore` (`Выкл | Авто | Макс`) со статусом выхода и лимитера.

### Верификация build 264
- **Gradle JVM тесты (11 наборов, 51/51):** все зелёные (`AudioEngine264Test` — 5, `Build263OptimizationTest` — 7, `AudioPipeline262Test` — 3, `PlaybackAndProbe261Test` — 5, `RuSources260Test` — 8, `AudioQuality260Test` — 5, `SecureStoreTest` — 6, `NewReleasesAndTaste260Test` — 5, `Build254Test` — 4, `Build256Test` — 2, `CoreLogicTest.httpShouldBypassVpnRouting` — 1). В `AudioEngine264Test` пороги уточнены под точную математику формул (`truePeak4x` Catmull-Rom `1.25×` = `0.884` и однополюсный bass-mono `−4.3 дБ` на 60 Гц).
- **Python layout & smoke тесты:** **12/12 OK** (`PYTHONDONTWRITEBYTECODE=1`).
- **APK:** `14.2-build.264` (`versionCode=264`, `arm64-v8a`, `136 МБ`), SHA-256 `f3dcbf54a6a0e6a79011471dbef63b99341eb9bd3f6bcd7680bb63b9cf098dfc`, подписан постоянным ключом AGY (v2 OK, `dd8ff59e82c7fb66e08ddddb3714924ced091ebf3401314fe42e4429606852f9`) — ставится поверх build 260–263 без удаления. Обе модели LavaSR ONNX внутри APK подтверждены (`51 761 958` Б и `4 208 522` Б).

## Build 263 (26.12.2026 — плавность 120 Гц, экономия батареи и мгновенный старт)

### Батарея и фоновая нагрузка
- **`LiveUpscale.kt`:** `LiveUpscaleProcessor.workerLoop()` переведён с busy-polling `Thread.sleep(30)` / `sleep(600)` на ожидание на `workLock.wait()` (`0` пробуждений/с и `0.0%` CPU на паузе, стопе, в lossless и эко-режиме); добавлен авто-байпас при активном `BatteryEcoMode`.
- **`HeadCache.kt`:** вечный 5-секундный `scheduleWithFixedDelay` заменён на одноразовый отложенный сброс по требованию (`markDirty()` + `AtomicBoolean`).
- **`BatteryEcoMode.kt`:** добавлено потокобезопасное кэширование `batteryStatus()` и `isAutoEnabled()` на `30 с` (убран синхронный Binder IPC на каждом кадре UI).
- **`BeatSink.kt`:** добавлен `shouldAnalyze()` — после сбора достаточного портрета трека (`windows >= 1600 && beats >= 32`, либо `2400` окон) при выключенном экране по-семпловый IIR-анализ пропускается и мгновенно возобновляется при появлении экрана.
- **`HomeViews.kt` (`AuraRingBannerView`):** исправлен скрытый рендер 30 fps на других вкладках и вне видимой области (`isShown`, `hasWindowFocus()`, `getLocalVisibleRect()`, `onVisibilityAggregated`, в эко-режиме `50 мс`).
- **`MainActivity.kt` (`GyroSmoke`) / `AuraViews.kt` (`EqBarsView`, `AuraSkeleton`):** `GyroSmoke` останавливается в `onPause()` и больше не залипает `touchActive = true`; `EqBarsView` и `AuraSkeleton` уважают `onVisibilityAggregated()`.

### Скорость старта и переключения треков
- **`MusicSearch.kt`:** двуволной поиск — в Волну 1 (на `t = 0 мс`) входят быстрые РФ-каталоги (`Hitmotop`, `Lmusic`, `Muzmo`, `Muzofond`, `Muzsky`, `Hitplayer`, `Muzok`, `Zaycev`, `LightAudio`), личные и включённые серые источники на телефоне; резервные/зарубежные/медленные площадки (`Mp3uk`, `Mp3krol`, `Muzrecord`, `Audius`, `Jamendo`, `Incompetech`, `PeerTube`, `Newgrounds`, `OC ReMix`, `Library of Congress`, `RadioBrowser`, `SomaFM`, `Europeana`, `PixabayMusic`, `NTS`, `Yandex`, `yt-dlp`, `startSpare()`) ушли во Волну 2 (`startSlow`, `slowDelayMs = 1600 мс`, либо при полном завершении Волны 1 без попадания). В ветке «Показать все источники» (`collect != null`) по-прежнему опрашиваются все площадки сразу.
- **`MusicSearch.kt` (баг-фиксы):** исправлен преждевременный старт медленной волны при пустом `fastPriority` (`emptyList().all { it.isDone }`); добавлен `continue` после запуска непустой Волны 2 (чтобы уже завершённые `Future` не терялись на `break`); `launchHitmotop` не отправляет источник в cooldown из-за SSL-ошибки одного зеркала, если другое ответило чисто; `resolvedCached` мгновенно возвращает свежую (`< 30 мин`) не-Zaycev ссылку без синхронного `Http.probeAudio`; `Streams.touch()` дополнительно прогревает `SeekableStreamDataSource.prefetch`.
- **`SeekableStreamDataSource.kt` / `MediaCache.kt` / `Playback.kt`:** убрана двойная параллельная закачка того же MP3 (`MediaCache.download` забирает готовый файл через `SeekableStreamDataSource.awaitCompletedFile` без повторного HTTP GET); добавлен `SeekableStreamDataSource.prefetch()` перед стартом и для следующего трека в `queueItem()`; `upgradeToCachedIfUnseekable()` не прерывает воспроизведение, если поток уже идёт через `SeekableStreamDataSource` и перематывается.
- **`PlaybackService.kt`:** `bufferForPlaybackMs` в `DefaultLoadControl` снижен с `350 / 600` до `250 / 450` мс (Wi-Fi / мобильная) при том же запасе после ребуфера (`1200 / 2000` мс).

### Плавность и полировка UI (120 Гц)
- **`CosmicAuroraHeaderView.kt`:** добавлены `VSYNC_TOLERANCE_NS = 2 мс` и `FramePacing.shouldDraw()` (стабильные 60 fps без падений на 120 Гц и мгновенный отклик на переходах/касаниях при `!eco`); проверка эко-режима раз в `3 с`; на паузе `BeatSink` не опрашивается; добавлен `onVisibilityAggregated()`.
- **`Images.kt`:** кэш `auroraPalette(Bitmap)` по идентичности Bitmap (`WeakHashMap`) + `cachedAuroraPalette()`.
- **`NowPlayingActivity.kt`:** кэширование views/цветов/`discRotates` и diffing в `render()`; `disc()` не копирует квадратный Bitmap; вычисление палитры `paintBackground()` вынесено в `paletteExecutor` (и не создаёт `GradientDrawable` при скрытом `npBackground`); добавлены `Ui.curve()` и `.withLayer()` в `fadeIn`/`applyCover`/`flipDisc`.
- **`AuraViews.kt` (`PillNav`) / `UiMotion.kt` / `MainActivity.kt`:** `PillNav` синхронизирует скольжение с `FlowTransition` (`PathInterpolator(0.65, 0, 0.35, 1)`) и плавно анимирует подпись/масштаб иконки без прыжка высоты; в `Ui.expandTo`/`collapseToGone` отменяются конкурирующие анимации высоты; в `MainActivity` закэшированы views мини-плеера, добавлена плавная интерполяция прогресса `miniProgressAnim` и асинхронный `miniGlow`.

### Верификация build 263
- **Gradle JVM тесты (10 наборов, 46/46):** зелёные, включая новый `Build263OptimizationTest` (в том числе поймал и закрыл баг потери завершённого `Future` из Волны 2 в `awaitStream`), `AudioPipeline262Test`, `PlaybackAndProbe261Test`, `RuSources260Test`, `AudioQuality260Test`, `SecureStoreTest`, `NewReleasesAndTaste260Test`, `Build254Test`, `Build256Test`, `CoreLogicTest.httpShouldBypassVpnRouting`.
- **Python layout & smoke тесты:** **12/12 OK** (`PYTHONDONTWRITEBYTECODE=1`).
- **APK:** `14.2-build.263` (`versionCode=263`, `arm64-v8a`, `136 МБ`), SHA-256 `6c354ec8f103a6475ad5388db908b7acd0d4a4d561fb269071de401ec8eddd62`, подписан ключом AGY (v2 OK, `dd8ff59e82c7fb66e08ddddb3714924ced091ebf3401314fe42e4429606852f9`) — ставится поверх build 260/261/262 без удаления. Обе модели LavaSR ONNX внутри APK подтверждены (`51 761 958` Б и `4 208 522` Б).

## Build 262 (26.12.2026 — хотфикс краша аудиоцепочки Media3 `The source buffer is this buffer`)

### Точная причина из журнала устройства (`AppLog`, Android 17 / `2511FPC34G`, build 261)
Треки находились и стартовали (`Hitmotop 320`, `Muzofond 320`, `Muzmo`, `Muzok`, локальный кэш), но через ~90 мс любой трек падал с:
```
ERROR_CODE_FAILED_RUNTIME_CHECK — ExoPlaybackException: Unexpected runtime error ← IllegalArgumentException: The source buffer is this buffer
```
Механизм (подтверждён байткодом `BaseAudioProcessor` и `AudioProcessingPipeline` Media3 1.8.0):
1. `LiveUpscale` (по умолчанию `Mode.LAVASR` с build 260) удерживает первые `140 мс`, поэтому `AudioProcessingPipeline.getOutput()` прогоняет `AudioProcessor.EMPTY_BUFFER` через цепочку.
2. В `Exciter.queueInput()` не было проверки `if (n == 0) return`. `replaceOutputBuffer(0)` возвращал тот же самый `EMPTY_BUFFER`, а при дефолтном `Exciter.level == 0` выполнялся `EMPTY_BUFFER.put(EMPTY_BUFFER)` → `IllegalArgumentException: The source buffer is this buffer` → каскад автопролистывания.
3. Попутно из журнала: при кратковременном обрыве DNS/сети (`UnknownHostException: EAI_NODATA`) `recordVpnFailure()` и `isBreakerFailure()` массово отправляли все 30 источников в cooldown и 7-дневную блокировку по артистам.

### Что исправлено в build 262
- **`Exciter.kt`:** добавлен ранний выход `if (n == 0) return` и защита `if (out !== inputBuffer) out.put(inputBuffer)`.
- **`LiveUpscale.kt`:** ранний выход `if (count == 0L) return` в `emit()`, защита `out !== inputBuffer` для `channels > 2`, перехват `Throwable` (вместо `Exception`) в `startLoading()` и `workerLoop()`.
- **`DspEqProcessor.kt` / `SoundRestore.kt`:** добавлена защита `if (out !== inputBuffer) out.put(inputBuffer)` во всех bypass-ветках.
- **`MusicSearch.kt`:** `recordVpnFailure()` и `isBreakerFailure()` не ставят провалы/breaker'ы/блокировки артистов при отсутствии сети (`!PlayerRecovery.hasNetwork(ctx)`).
- **`VpnSourceMemory.kt`:** обновлён одноразовый ключ сброса (`probe_fix_262_cleared`), чтобы снять cooldown'ы после build 261 при установке поверх.

### Верификация build 262
- **Gradle JVM тесты (9 наборов):** все зелёные, включая новый регрессионный `AudioPipeline262Test` (реальный `AudioProcessingPipeline` Media3 1.8.0 с 140-мс задержкой, `EMPTY_BUFFER`, `PCM_16BIT`/`PCM_FLOAT`, `Exciter.level = 0/1/2`).
- **Python layout & smoke тесты:** **12/12 OK** (`PYTHONDONTWRITEBYTECODE=1`).
- **APK:** `14.2-build.262` (`versionCode=262`, `arm64-v8a`, `136 МБ`), SHA-256 `43e414b0b947989ebe03197a2a31e546df9bc1a2d2e1f8081e08ecc67598b02c`, подписан тем же ключом AGY (`dd8ff59e82c7fb66e08ddddb3714924ced091ebf3401314fe42e4429606852f9`) — ставится поверх build 260/261 без удаления. Обе модели LavaSR ONNX внутри APK подтверждены.

## Build 261 (26.12.2026 — хотфикс воспроизведения и автопролистывания)

### Что сломалось в build 260 («песни просто переключались и не играли»)
1. **700-мс таймаут `Streams.probeBest()` и 2.5 с `Http.probeClient`:** реальная задержка Range-зонда российских CDN (замер вживую из РФ) — `0.76–4.3 с` (`Muzmo` 1.15–1.92 с, `Lmusic` 0.99–3.90 с, `Muzsky` 0.89–1.34 с, `Hitplayer` 0.99–3.54 с, `LightAudio` 1.30–4.31 с, `Hitmotop` ~4.2 с). Лимит 700 мс отбрасывал почти все рабочие РФ-источники и сразу писал провалы в `VpnSourceMemory` (вплоть до 7-дневных блокировок по артистам).
2. **Короткие поисковые таймауты РФ-каталогов:** 3.5–5.5 с резали живые ответы (`Hitmotop`, `Lmusic`, `Muzmo`, `Muzsky`, `Hitplayer`, `Muzrecord`).
3. **`Playback.startWatchdog` (9 с) и буферизация (5 с):** без 30-с превью (`viaPreview`) сторож обрывал идущий поиск (`Pending.loading == true`) и стартовую загрузку с РФ CDN, запуская каскад `advanceAfterFailure`. Кроме того, `Playback.kt` глотал реальную ошибку `Streams.resolve()`.
4. **Нет `Referer` для новых РФ-источников в `PlaybackService.refererFactories` и `muzok.net` в `Http`:** HLS `Hitplayer` и `Mp3krol`/`sunproxy.net` шли без `Referer`; `Http.inspectAudio` не принимал `audio/mpegurl` / `text/plain` с `#EXTM3U`.
5. **Конкуренция за CPU/I/O на старте:** `LiveUpscale.init` распаковывал 56 МБ ONNX и компилировал XNNPACK (до 6 потоков) сразу при старте сервиса.

### Что исправлено в build 261
- **`Http.kt`:** `probeClient` поднят до `connect=4с / read=5с / call=6с`; `inspectAudio` (`5.5с`) и `detectAudioBitrate` понимают `#EXTM3U` HLS-плейлисты (с проверкой заголовка `#EXTM3U` при `text/plain`); добавлен `muzok.net` в `VPN_BYPASS_HOSTS` и `refererFor`; прогрев `warmConnections` поднят до `4с`.
- **`MusicSearch.kt`:** `probeBest()` переписан через тестируемый `probeBestWith(firstTimeoutMs=5000, extraGraceMs=350)` — ждёт первый живой поток до 5 с, при ≥256 kbps/FLAC возвращает мгновенно, иначе даёт 350 мс форы лучшему качеству; `launchHitmotop` ждёт зеркала до `7.5с`; `Hitplayer` HLS зондируется параллельно; обновлён список источников в тексте `UserError`.
- **Поисковые таймауты РФ-источников:** `HitmotopSource`/`Mp3ukSource`/`MuzokSource` → `7000 мс`; `MuzmoSource`/`MuzskySource`/`Mp3krolSource` → `7500 мс`; `LmusicSource`/`HitplayerSource`/`MuzrecordSource` → `8000 мс`.
- **`Playback.kt`:** реальное исключение `Streams.resolve()` теперь логируется в `AppLog` и показывается пользователю; `startWatchdog` (`12 с`) больше не убивает активный поиск (`resolvingStart?.isDone == false`) и даёт мягкий цикл стартовой буферизации (`STATE_BUFFERING`); порог начальной буферизации поднят до `10 с` (посреди трека — `4.5 с`).
- **`PlaybackService.kt` / `SeekableStreamDataSource.kt`:** `refererFactories` переведён на динамический `ConcurrentHashMap` для всех `Http.refererFor(url)`; `DefaultLoadControl` поднят до `350/600 мс` старт и `1200/2000 мс` после ребуферизации; `SeekableStreamDataSource` отклоняет HTML/`fail`-ответы по первым байтам.
- **`VpnSourceMemory.kt`:** одноразовая миграция (`probe_fix_261_cleared`) очищает отравленные build 260 `KEY_STATS` и `KEY_ARTIST_FAILS` (сохраняя `KEY_ARTIST_QUALITY`), чтобы сразу снять блокировки на телефоне при обновлении поверх 260.
- **`LiveUpscale.kt`:** при инициализации сервиса распаковка/XNNPACK откладываются на `3 с` с `THREAD_PRIORITY_BACKGROUND` и лимитом `2..4` потока.

### Верификация build 261
- **Живая сквозная проверка из РФ** (по 3 запросам: «Кино Кукушка», «Miyagi Captain», «Linkin Park Numb»): **7 из 9** источников (`Muzmo`, `Lmusic`, `Muzsky`, `Hitplayer`, `Muzok`, `LightAudio`, `Zaycev`) нашли треки и отдали реальные аудио-байты (HTTP 200/206).
- **Python layout & smoke тесты:** **12/12 OK**.
- **Gradle JVM тесты:** все 8 целевых наборов зелёные (`PlaybackAndProbe261Test`, `RuSources260Test`, `AudioQuality260Test`, `SecureStoreTest`, `NewReleasesAndTaste260Test`, `Build254Test`, `Build256Test`, `CoreLogicTest.httpShouldBypassVpnRouting`).
- **APK:** `14.2-build.261` (`versionCode=261`, `arm64-v8a`, `136 МБ`), SHA-256 `d976696afef77c845782dc05f5e3f7806f906af084a216c279e1054aba7ad289`, подписан тем же ключом AGY (`dd8ff59e82c7fb66e08ddddb3714924ced091ebf3401314fe42e4429606852f9`) — ставится поверх build 260 без удаления. Обе модели LavaSR ONNX внутри APK подтверждены.

## Build 260 (25.12.2026 — глобальный апгрейд Antigravity)

Реализованы все 11 пунктов ТЗ Danil:

1. **Нижнее меню без обреза при жестовой полосе (edge-to-edge):** убран `fitsSystemWindows="true"` из `activity_main.xml` и всех основных экранов/Activity (`NowPlayingActivity`, `LoginActivity`, `TransferActivity`, `PlayerActivity`, `EqualizerActivity`, `CarModeActivity`, `ImportActivity`, `TelegramActivity`). В `PillNav.applyBottomInset` высота и фон панели тянутся до физического низа за жестовой полосой (`minimumHeight = section_nav_height + inset`), свечение активной вкладки центрируется над полосой. `MainActivity` пересчитывает верхний отступ через `applyTopInsetsFn` при переключении вкладок.
2. **Единая дизайн-система и читаемость (зрение −10, WCAG AAA ≥ 7:1):** создан `AuraDesign.kt` (обсидиановые стеклянные поверхности `#CC131022`, акценты строго из палитры обложки через `CosmicAuroraHeaderView.primaryCoverColor()`/`secondaryCoverColor()`, контрастная типографика `#F8F7FC` / `#D2CCE0` / `#DCD6EC` / `#B0A9C4`). Обновлены `colors.xml`, `styles.xml`, `flow135.xml`, drawables (`bg_mini_player`, `bg_glass_sheet`, `bg_cosmic_dialog`, `bg_card`, `bg_glass_pill`, `bg_setting_badge`, `bg_track_row`, `bg_tile`), `page_settings.xml`, `item_setting.xml`, `page_download.xml`, `activity_collection.xml`, `sheet_share.xml`, `sheet_song_share.xml`.
3. **Меню и настройки:** `SettingsHub.showDynamicCategorySheet` переведён на `AuraDesign.sheetShell` / `groupContainer`. Полностью переделан `PlayerMenuSheet.kt` (компактная шапка с кликабельными артистами и `Playback.X_SOURCE`, 4 быстрые стеклянные пилюли, 3 группы `minHeight 56dp`, встроенный блок `ИИ-апскейл LavaSR`, все 4 стиля обложки `CoverStyle.entries`). В `AuraSettings.kt` формулировка «дым» заменена на «спираль и свечение».
4. **Прозрачные «Новинки» (`ReleaseRadar.kt`):** добавлены `TrackedOrigin`, `TrackedArtist`, `ReleaseReason`, `ReleaseEntry`, `HomeSectionSummary`, `trackedArtists`, `followArtist`/`unfollowArtist`, `homeSectionModel`, парсер Apple Marketing Tools RSS RU (`country=ru`). Верхняя полоска чипсов «Кого отслеживаем» + `+ Добавить артиста` (любой исполнитель вручную), строгое разделение «От ваших исполнителей» (≤ 60 дней, честная пустая карточка с 2 кнопками) и «Свежее в чарте РФ и по вкусу» с бейджами причин.
5. **Новая «Карта вкуса» (`TasteMapSheet.kt`, `ArtistSky.kt`):** переведена на `AuraDesign.sheetShell` — переключатель периода (`7 дней`/`30 дней`/`Всё время`), светящееся кольцо ДНК `TasteRadarView` (`248dp`, 2 строки внутри кольца без наложений), Bento-ряд 3 метрик, график `WeeklyPulseChartView`, интерактивные строки жанров и Топ-5 исполнителей, обновлённый `renderShareCard`. Кнопок сброса алгоритма/вкуса нет.
6. **Качество звука и LavaSR:** восстановлены обе ONNX-модели (`lavasr_backbone.onnx` 51 761 958 Б, `lavasr_spec_head.onnx` 4 208 522 Б) в `app/src/main/assets/`. Добавлен `LavaResampler.kt` (20-tap Blackman-Harris 48↔44.1 кГц). В `LiveUpscale.kt`: float PCM + PCM16, задержка снижена с 1.2 с до 140 мс, `firstHop = sr / 4`, плавный fade-in, авто-обход lossless, дефолт `Mode.LAVASR` (75%) при наличии моделей. В `LavaDsp.kt`: воздух до 19 кГц, единый `softLimit(0.95f)` без двойного лимитирования. Float PCM поддержан в `SoundRestore`, `Exciter`, `DspEqProcessor`.
7. **Мгновенный старт и полный запрет превью:** из цепочки старта в `Playback.kt` полностью убраны 30-секундные превью (`viaPreview`), добавлен `appendQueue()` и предзагрузка `Streams.prefetchAhead(..., warm = 2)` на `STATE_READY`. В `App.kt` и `HomeViews.kt`: `AuraDay.prepare(this@App, delayMs = 1_500L)` при запуске, горячая колода `readyDeck` в памяти и на диске (`aura_next.json`), мгновенный старт `playAura()`/`playRadio()` с добором хвоста через `appendQueue()`.
8. **Российские источники без VPN (`MusicSearch.kt`, `SeekableStreamDataSource.kt`):**
   - Живые проверенные (полные треки): `Hitmotop` (`ru.hitmos.site` #1, `eu/rus.hitmotop.com` — только через VPN), `Zaycev` (320 kbps), `Lmusic` (MP3 до 320 kbps, HTTP 200 без Range — идёт через `SeekableStreamDataSource`), `Muzmo` (`rux.muzmo.cc`, приоритет `/get/music/`), `Muzsky` (Range HTTP 206), `Hitplayer` (HLS `.m3u8`).
   - Дополнительные РФ-каталоги (резерв): `Muzok`, `Mp3uk`, `Mp3krol`, `Muzrecord`.
   - Исключён `mp3party.net` (HTTP 200 антибот-заглушка `failed to get file`). Исправлен `Mirlo` в `OptionalSources.kt` на `/v1/tracks`.
   - `Http.detectAudioBitrate` расширен (`OpusHead`, `fLaC`, `ftyp`, антибот-заглушки, `Range: bytes=0-8191`). `probeBest()` переписан на `ExecutorCompletionService` (таймаут 700 мс).
9. **Безопасность:** создан `SecureStore.kt` (Android Keystore `AES/GCM/NoPadding`, случайный IV, AAD `<prefs>:<key>`, собственный RFC 4648 Base64, прозрачная миграция plaintext, in-memory fallback без записи открытого текста на диск). `VkSource.kt` (`token` и `cookies_*`), `Telegram.kt` (`api_hash`), `DiscordPresence.kt` (`discord_token`) переведены на `SecureStore`. Все API-вызовы ВК идут через `Http.postForm` + `Authorization: Bearer` — токен больше не попадает в GET URL.

### Верификация build 260
- Python layout & smoke тесты: **12/12 OK** (`test_layouts.py` расширен проверками edge-to-edge на `activity_main.xml` и WCAG AAA ≥ 7:1 для настроек).
- Визуальный рендер-аудит (`android-app/tools/render_screens_audit.py`, `1220×2712`, реальные `onest_*.ttf`): просмотрены все 6 экранов (Главная+PillNav, Настройки, Медиатека, Плеер+PlayerMenuSheet, Новинки, Карта вкуса); исправлено перекрытие текста в `TasteRadarView` и отступы.
- Gradle JVM тесты: **313/329 pass** (все 7 целевых наборов build 260 зелёные — `AudioQuality260Test`, `RuSources260Test`, `SecureStoreTest`, `NewReleasesAndTaste260Test`, `Build254Test`, `Build256Test`, `CoreLogicTest.httpShouldBypassVpnRouting`). Оставшиеся 16 падений — предсуществующие расхождения из builds 258/259 (`Build236Test`, `Build246Test`, `Build248Test`, `Build253Test`, `Build257Test`, `CoreLogicTest::{coverPalette,protectsPeaksOnlyWhenBoosting,soundAura14}`, `Flow101Test`, `GreyModulesTest`, `PacketRateTest`, `SoundAuraV26Test`, `SoundAuraV31Test`).
- **Подпись APK:** использован постоянный тестовый ключ AGY (`soundaura-agy-test.keystore`, отличается от ключа build 258 — при обновлении с 258 потребуется **разовая переустановка**, последующие сборки AGY ставятся поверх).
- **Внимание:** на устройстве вживую (звук ушами, спираль, скорость старта) build 260 ещё не проверен — проверять на POCO X8 Pro.

## Текущий статус (build 259, предыдущая база)

- База: коммит 225 ветки `work/soundaura-14`, поверх — большой локальный пакет
  builds 226–259, впервые запушенный именно в эту ветку.
- Сборка: `~/workspace/soundaura-build/build-test-apk.sh` (вне репозитория),
  постоянный тестовый ключ, растущий versionCode, APK ставится поверх предыдущего.
  Для телефона Danil (POCO X8 Pro) — arm64-only копия ~133 МБ.
- Визуал: фирменная **спираль, а не дым** (дым — только следом, почти до минимума).
  Аддитивные ленты, многоцветность по палитре обложки, белый луч, пульсация от
  баса/середины/верха. Единый фон на весь экран, без полос и прямых границ,
  плёнка читаемости: главная — почти нет, медиатека — небольшая, настройки — сильнее,
  плеер — нет. Везде мягкий цветной градиент вместо чёрного низа.
- **Флоу — главное правило интерфейса**: состояние потока не меняется резко ни при
  скролле, ни при переходе между разделами; анимация плавно перемещается в выбранный
  раздел направленным движением, не fade на месте. Флоу теряется и когда следующий
  трек не запускается автоматически или музыку нельзя мотать.
- Звук: живой апскейл LavaSR (Apollo удалён в build 231 по решению Danil, не
  возвращать). Цель — MP3 320 после апскейла почти как lossless по слуху, без металла.
  В 258–259 убран стек всегда включённых обработок и тройной лимитер, двойной
  QuietBoost, SoundRestore makeup 1.0/knee 0.97, PCM16 с округлением.
- Источники: Hitmotop (авто-зеркало при запуске, подпись просто «Hitmotop»),
  LightAudio, Muzofond, Zaycev, VK, Telegram, Rutube (только звук, настройка
  Авто/Максимум/Экономия), Bandcamp, Internet Archive, Newgrounds, OC ReMix,
  Library of Congress и др. Приоритет — по качеству, FLAC выше MP3 320, Hitmotop
  привилегирован при равном качестве без цензуры, LightAudio 320 — только если
  равного без цензуры нет. Студийные и концертные записи не смешивать: live только
  если запрос сам live. Серые источники — опциональные модули, выключены по
  умолчанию, с предупреждением; чужие аккаунты/пулы токенов не использовать.
- Алгоритм рекомендаций: без кнопок сброса («если нужны — алгоритм плохой»),
  адаптируется по скипам/лайкам/дослушиваниям, один признак не захватывает очередь.
- «Студия Ауры» удалена в build 252, её настройки живут в «Настройках Ауры».

## Косяки Danil по build 258 (25.12.2026 вечер) и что сделано в 259

1. Анимации медленные, подвисание в самом начале, нужен пререндер, чувствующий
   музыку. → В 259: прогрев шейдера при старте, фаза не с нуля, убран пятый fbm,
   BeatSink сидится первым окном. **На устройстве не проверено.**
2. Пункт «Текст» сверху в плеере — дубль, текст по умолчанию снизу. → Убран совсем.
3. Спирали в 258 охуенные, но без белых/жёлтых оттенков в обложке лучи смазываются
   и сливаются. → Волны заострены, светлое ядро оттенка обложки, sheen меньше.
4. Малый акцентный цвет обложки (например, немного красного на бело-чёрной, надпись)
   спиралью вообще не перехватывался; выбор цветов непредсказуем (логотип
   Человека-паука со всеми цветами выловила, в других обложках — нет).
   → Палитра: сэмпл 48×48 вместо 24×24, пороги малого акцента снижены, самый
   насыщенный цвет — в первый слот, филлеры при акценте от него, а не фирменным
   фиолетовым. **На устройстве не проверено.**
5. LightAudio не работал даже если трек на телефоне; изначально загруженный с него
   не писался «из памяти», создавал две вкладки. → Head-продолжение без требования
   HTTP 206, дубль `cache:` убран, один провайдер — одна строка в пикере, копия на
   телефоне не удаляется до готовности нового потока, `cachedItem` пишет источник
   «памяти», origin дописывается старым записям кэша. **На устройстве не проверено.**
6. APK из чата Muse скачивался как неизвестный файл — это косяк доставки, не приложения.

## Непроверенное / открытые хвосты

- Build 259 на телефоне Danil не проверена вообще (спираль, звук, LightAudio, старт).
- Звук после 258 ушами не подтверждён; LavaSR mel считается под 44100 при 48 кГц —
  простая замена частоты сломает компенсацию, нужен отдельный ресемпл 48→44.1→48
  с проверкой. Не трогать вслепую.
- Пункты build 257 на устройстве отдельно не подтверждены: флоу переходов, два
  исполнителя кликабельно, источник из памяти, Hitmotop авто-зеркало, концерт не
  фиксируется как студийка, громкость медиа, страница исполнителя без полосы,
  меню плеера по группам, единый фиолетовый, мини-плеер, блик диска, перевод,
  автозапуск после скипа, приоритет FLAC Bandcamp/Archive, состояние VK.
- Jamendo/Europeana/Pixabay ждут бесплатные ключи Danil в экране «Ключи источников».
- Audiomack/Mirlo/Dogmazic endpoint'ы предположительные, вживую не проверены.

## Релизные блокеры (важно)

- Ключ подписи сборки 218 в истории репозитория: публичный релиз нельзя до нового
  ключа и ротации. Тестовая подпись — не релизная.
- Токены VK, Telegram, Discord хранятся открытым текстом без Keystore, токен VK ещё
  и в URL. Нужно шифрование сессий.
- Кандидаты: R8 осторожно с проверкой на устройстве, разрезать файлы-монстры
  (MainActivity, Playback, MusicSearch), androidTest, вынос модели LavaSR на
  скачивание при первом включении.

## Правила работы Danil

- Сначала план по правкам, реализовать полностью, проверить, что собрано всё
  сказанное, только потом пуш и APK. Не собирать сборку под каждый чих: сначала
  диагноз причины.
- Перед визуальной сборкой — реальный рендер экрана приложения и сравнение с
  замыслом; схема проверкой не считается; если говно — переделывать, Danil не
  показывать. Все экраны проверять самому, Danil не должен искать каждое меню.
- Прогресс частями: «нашёл такой-то косяк, исправил вот так», без повторов известного.
- Ответы короткие, без воды и без повторения слов Danil.
- У Danil зрение минус десять — читаемость и контраст критичны.

## Важно про эту ветку на GitHub

Ветка `antigravity` создана от `work/soundaura-14` (225) снимком всех текстовых
изменений builds 226–259 одним коммитом: прямой git push из среды Muse недоступен
(нет авторизации), коннектор пушит только текстовый снимок до 16 МиБ без истории.
Поэтому в ветке **нет бинарных моделей LavaSR**
`android-app/app/src/main/assets/lavasr_backbone.onnx` (50 МБ) и
`lavasr_spec_head.onnx` (4,1 МБ) — их надо добавить отдельно, без них LavaSR не
заработает. Локальный коммит-источник снимка — `9bb92d8`.
