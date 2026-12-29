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
