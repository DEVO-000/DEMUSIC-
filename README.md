# DEMUSIC+

Неофициальное приложение YouTube Music для Android: WebView-оболочка с медиа-уведомлением
(обложка, лайк, переключение треков), обходом блокировок через движок [VelaMirel](https://github.com/FershAni/VelaMirel)
и скачиванием песен через [yt-dlp](https://github.com/yt-dlp/yt-dlp).

Репозиторий содержит исходники приложения (`app-src/src/app/demusic/*.java`, скрипты страницы в
`app-src/src/app/assets/`), инструменты сборки (`app-src/build.sh`, `app-src/build/*.py`),
`update.json` — манифест, по которому приложение само проверяет обновления, и этот README.

## Как устроена сборка

Это **не** Gradle-проект. Ресурсы, нативные библиотеки (VelaMirel, Python, FFmpeg, QuickJS), yt-dlp
и dex сторонних библиотек берутся из базового APK (`BASE_APK` — предыдущего релиза), а код
приложения компилируется заново и подменяется:

1. `build/strip_dex.py` — вырезает классы предыдущей версии приложения из dex базового APK
   **без перекомпиляции библиотек** (байт-в-байт; проверяется верификатором ART через `dexdump`);
2. `javac` → `d8` — новый `classes.dex` приложения;
3. `build/patch_manifest.py` — версия в манифесте (имя версии должно быть той же длины, что и в базе);
4. `build/pack_apk.py` — сборка APK (все прочие записи копируются как есть);
5. `zipalign` + `apksigner` — выравнивание и подпись.

Проверки после сборки: `build/dex_check.py` (состав библиотечного dex = оригиналу, ссылки
разрешаются) и `dexdump` для каждого dex.

### Что нужно

* JDK 17
* Android SDK: `build-tools` (d8, zipalign, apksigner, dexdump) и `platforms/android-35/android.jar`
* [dex2jar](https://github.com/ThexXTURBOXx/dex2jar) (`d2j-dex2jar.sh`) — только для classpath компиляции
* Базовый APK (релиз предыдущей версии)
* `keystore/demusic-release.jks` + `keystore/demusic-release.properties` (см. ниже)

```bash
BASE_APK=/path/DEMUSIC-2.9.2.apk \
JDK=/path/to/jdk-17 BUILD_TOOLS=/path/to/build-tools ANDROID_JAR=/path/to/android.jar \
DEX2JAR=/path/to/d2j-dex2jar.sh \
VERSION=2.9.3 VERSION_CODE=21 BASE_VERSION=2.9.2 \
cd app-src && bash build.sh
# результат: app-src/build/out/DEMUSIC-2.9.3.apk
```

Тест сетевого клиента (JVM, без Android): `tests/DmNetTest.java` + локальные HTTP/SOCKS5 серверы.

## Подпись

APK подписан ключом из `app-src/keystore/demusic-release.jks`. **Ключ не хранится в репозитории** — он лежит
у владельца приложения; без него следующее обновление нельзя будет установить поверх предыдущей
версии (Android требует одинаковую подпись). Файлы ключа добавлены в `.gitignore`.

## update.json

```json
{ "versionCode": 20, "versionName": "2.9.2", "apkUrl": "...", "notes": "...", "sha256": "..." }
```

Приложение проверяет его при запуске (`raw.githubusercontent.com`), скачивает APK через
`DownloadService` и открывает системный установщик.

## История версий

* **2.9.2** — обложка в уведомлении рендерится самой страницей (и дополнительно кэшируется),
  лайк реагирует мгновенно, окна открываются от края, противоположного кнопке, и никогда её не
  перекрывают; память стратегий по сети × времени суток с окном «Запомненные стратегии»;
  «часовой» воспроизведения (сам перезапускает зависший «плей»); сетевой клиент с удалённым DNS
  через SOCKS5; скачивание: yt-dlp → поток плеера → InnerTube, докачка, ошибки с пояснением.
  Подписан новым ключом (старый был утерян) — **нужно удалить предыдущую версию и поставить эту**.
* **2.9.1** — предыдущий релиз (исходники восстановлены из его APK).
