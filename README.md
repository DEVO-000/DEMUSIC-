# DEMUSIC+

Неофициальное приложение YouTube Music для Android: WebView-оболочка с медиа-уведомлением
(обложка, лайк, переключение треков), обходом блокировок через движок [VelaMirel](https://github.com/FershAni/VelaMirel)
и скачиванием песен напрямую у YouTube (подход [YoutubeToMP3](https://github.com/PackJC/YoutubeToMP3) /
YoutubeExplode: InnerTube-клиенты VISIONOS → ANDROID, без yt-dlp и Python).

Репозиторий содержит исходники приложения (`src/app/demusic/*.java`, Java-порт кодировщика LAME в
`src/app/lame/`, скрипты страницы и окно обновлений в `src/app/assets/`), инструменты сборки
(`build.sh`, `build/*.py`) и `update.json` — манифест, по которому приложение само проверяет обновления.

## Как устроена сборка

Это **не** Gradle-проект. Ресурсы, нативные библиотеки (VelaMirel, Python, FFmpeg, QuickJS), yt-dlp
и dex сторонних библиотек берутся из базового APK (`BASE_APK` — APK 2.9.1), а код приложения
компилируется заново и подменяется:

1. `build/strip_dex.py` — вырезает классы предыдущей версии приложения из dex базового APK
   **без перекомпиляции библиотек** (байт-в-байт; проверяется верификатором ART через `dexdump`);
2. `javac` → `d8` — новый `classes.dex` приложения (вместе с `net.sourceforge.lame.*`);
3. `build/patch_manifest.py` — версия в манифесте (имя версии должно быть той же длины, что и в базе);
4. `build/pack_apk.py` — сборка APK (все прочие записи копируются как есть; `src/app/assets/` добавляются);
5. `zipalign` + `apksigner` — выравнивание и подпись.

Проверки после сборки: `build/dex_check.py` (состав библиотечного dex = оригиналу, ссылки
разрешаются) и `dexdump` для каждого dex.

Окно обновлений (`src/app/assets/dm_update.html`) собирается из HTML-макета дизайнера скриптом
`build/make_update_html.py <макет.html> <выход.html> --font-dir DIR --font-extra ExtraBold.ttf --font-bold Bold.ttf`
(шрифты M PLUS Rounded 1c берутся из репозитория Google Fonts): логотип DETUBE+ заменяется на
логотип DEMUSIC+ (глифы шрифта как SVG-пути), фон страницы становится прозрачным, шрифты встраиваются
в файл, кнопка «Обновить» вызывает `window.DmUpdate.install()`, закрытие — `window.DmUpdate.closed()`.

### Что нужно

* JDK 17
* Android SDK: `build-tools` (d8, zipalign, apksigner, dexdump) и `platforms/android-35/android.jar`
* classpath для компиляции: либо готовые jar (`CP_JARS=lib1.jar:lib2.jar`), либо
  [dex2jar](https://github.com/ThexXTURBOXx/dex2jar) (`DEX2JAR=/path/d2j-dex2jar.sh`) — они строятся
  из библиотечных dex базового APK
* Базовый APK 2.9.1
* `keystore/demusic-release.jks` + `keystore/demusic-release.properties` (см. ниже)

```bash
BASE_APK=/path/DEMUSIC-2.9.1.apk \
JDK=/path/to/jdk-17 BUILD_TOOLS=/path/to/build-tools ANDROID_JAR=/path/to/android.jar \
CP_JARS=/path/lib1.jar:/path/lib2.jar \
VERSION=2.9.3 VERSION_CODE=21 BASE_VERSION=2.9.1 \
bash build.sh
# результат: build/out/DEMUSIC-2.9.3.apk
```

Тесты на JVM (без Android): `tests/DmNetTest.java` (сетевой клиент, нужны локальные HTTP/SOCKS5
серверы) и `tests/Mp3EncoderTest.java` (`java app.demusic.Mp3EncoderTest in.wav out.mp3 192`).

## Подпись

APK подписан ключом из `keystore/demusic-release.jks`. **Ключ не хранится в репозитории** — он лежит
у владельца приложения; без него следующее обновление нельзя будет установить поверх предыдущей
версии (Android требует одинаковую подпись). Файлы ключа добавлены в `.gitignore`.

## update.json

```json
{ "versionCode": 21, "versionName": "2.9.3", "apkUrl": "...", "notesList": ["#Исправлено", "..."], "notes": "...", "sha256": "..." }
```

Приложение проверяет его при запуске (`raw.githubusercontent.com`), показывает окно обновлений
(карточка с Землёй; строки `notesList`, начинающиеся с `#`, становятся заголовками — если списка нет,
он собирается из строк `notes`), скачивает APK через `DownloadService` и открывает системный установщик.

## История версий

* **2.9.3** — скачивание без yt-dlp: ссылка на звук берётся у YouTube так же, как в YoutubeToMP3
  (клиенты VISIONOS/ANDROID, новый «посетитель» при отказе 403), файл сохраняется как **MP3 192 кбит/с
  с названием, исполнителем и обложкой** (декодер Android + Java-порт LAME) или M4A без перекодирования;
  yt-dlp остаётся запасным путём. Имя исполнителя больше не подменяется названием песни. Окна снова
  открываются снизу, ширина 280 dp, как раньше; окно инструкции убрано. Песни с клипом играют в свёрнутом
  приложении (WebView не сообщает системе, что окно скрыто). Строка состояния скрывается при входе,
  вернуть её можно в меню. Окно обновлений — карточка с Землёй поверх приложения.
* **2.9.2** — обложка в уведомлении рендерится самой страницей (и дополнительно кэшируется),
  лайк реагирует мгновенно, окна никогда не перекрывают кнопку; память стратегий по сети × времени суток;
  «часовой» воспроизведения (сам перезапускает зависший «плей»); сетевой клиент с удалённым DNS
  через SOCKS5; докачка, ошибки с пояснением. Подписан новым ключом (старый был утерян).
* **2.9.1** — предыдущий релиз (исходники восстановлены из его APK).

## Лицензии сторонних частей

* Движок VelaMirel — MIT (FershAni / Vela Mirel).
* yt-dlp — Unlicense (используется как запасной путь скачивания).
* java-lame (`net.sourceforge.lame.*`, Java-порт LAME 3.98.4, https://github.com/nwaldispuehl/java-lame) —
  GNU LGPL v3; исходники включены в `src/app/lame/`, лицензия — `src/app/lame/LICENSE.java-lame`.
