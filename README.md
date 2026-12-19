# Print Driver (Universal Print Service, Gutenprint)

Универсальный Android `PrintService` на базе Gutenprint. Приложение фоновое: без экранов и без иконки в лаунчере (имя «Print Driver»); NicePrint обращается к нему через AIDL (`dev.universalprint.service.BIND`, API версии 4: `PrintRequest.options` — PageSize, Resolution, Quality, MediaType, InkType, InputSlot, FullBleed, Duplex, PrintingMode; `inputDpi` — разрешение растра). Служба видна всем приложениям через системный диалог печати.
Принтеры ищутся по mDNS (Wi-Fi), по USB (OTG-кабель) или добавляются вручную по IP; по сети данные уходят на raw-порт (по умолчанию 9100).

## Как это работает
Сначала пробуется IPP: принтер, принимающий PDF, получает документ как есть (параметры и возможности берутся из самого принтера). Если IPP нет или он отказал, работает Gutenprint: PDF от системы → `PdfRenderer` → bitmap → JNI → Gutenprint → поток для конкретного принтера (ESC/P2, PCL, Canon…) → TCP/USB.

## Секреты GitHub (Settings → Secrets and variables → Actions)
Создайте ключ один раз:

    keytool -genkeypair -v -keystore release.keystore -alias upload -keyalg RSA -keysize 4096 -validity 10000
    base64 -w0 release.keystore      # macOS: base64 -i release.keystore

| Secret | Значение |
|---|---|
| `KEYSTORE_BASE64` | вывод `base64` |
| `KEYSTORE_PASSWORD` | пароль хранилища |
| `KEY_ALIAS` | алиас (`upload`) |
| `KEY_PASSWORD` | пароль ключа |

Храните `release.keystore` в надёжном месте: без него обновления не встанут поверх установленной версии.

## Ключ подписи
Плагин подписывается вашим ключом `release.jks` (в секретах GitHub: `KEYSTORE_BASE64` — base64 от файла, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`). Обновления встают поверх только при одном и том же ключе; плагин с другим ключом нужно сначала удалить. Play Защита может показать окно про непроверенного разработчика — «Подробнее → Установить всё равно».

## Сборка
Push в `main` или тег `vX.Y.Z` запускает `.github/workflows/build.yml`: кросс-компиляция Gutenprint → Gradle → подписанный APK
в Artifacts (и в Release для тегов). Pull request собирает только debug-APK.

Локально: `bash scripts/build-gutenprint.sh` (нужен NDK 27), затем `gradle :app:assembleDebug` (Gradle 8.11.1, JDK 17).

## Использование
Установите APK → «Настройки → Печать» → включите «Print Driver» → печать из любого приложения.
Если модель не определилась автоматически, откройте приложение → «Добавить принтер» → IP и модель.

## Если что-то не так
- Сборка Gutenprint падает на configure/make: смотрите `.gutenprint-build/configure-<abi>.log` и хвост `config.log` в логе шага.
- Печать сдвинута на ширину полей: в `gutenprint_jni.cpp` переключите `GP_ORIGIN_IS_IMAGEABLE_AREA` на 0.
- IPP работает по обычному HTTP (порт 631); IPPS (TLS) не поддерживается, такие принтеры печатают через Gutenprint, если выбрана модель.

USB: при первой печати Android спросит разрешение на доступ к принтеру. Два одинаковых USB-принтера одной модели различаться не будут.
Печать без полей: в списке форматов появляются пункты «… Borderless» (если модель их поддерживает); страница растягивается на всё полотно.

Двусторонняя печать: появляется в диалоге, если драйвер модели её поддерживает (переплёт по длинной или короткой стороне).

## Лицензия
GPLv3 (файл `LICENSE`). Gutenprint распространяется под GPL v2 или новее — совместимо.

## Прямой интерфейс для приложений (NicePrint)
Служба `DriverApiService` (action `dev.universalprint.service.BIND`) даёт приложению прямой доступ к Gutenprint: список моделей, опции, печать в дескриптор. Контракт (пакет `com.niceprint.gutenprintplugin`, `IGutenprintPlugin`, `getApiVersion() = 3`) прежний, ограничений по пакету и подписи нет.
