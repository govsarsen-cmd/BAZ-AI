# BAZ Stage 2 — GigaAM-v4 test screen

Этот пакет добавляет в Stage 1 отдельный экран разового офлайн-распознавания GigaAM-v4 CTC E2E INT8.
Существующий `MicTestService` не заменяется. Перед ASR-записью приложение проверяет, что Stage 1 микрофонный сервис остановлен.

## Что входит

- `GigaAmTestActivity.kt` — выбор ONNX и tokens через системный файловый picker, копирование в приватную папку приложения, захват одной фразы в RAM и офлайн-декодирование.
- `apply-stage2.ps1` — резервирует исходники и накладывает изменения на уже существующий проект.
- Sherpa AAR скачивается отдельно и проверяется по SHA-256.

## Требование к Android-библиотеке

Используется `sherpa-onnx-2.0.4.aar`.
Ссылка на страницу загрузки SourceForge mirror:

https://sourceforge.net/projects/sherpa-onnx.mirror/files/v2.0.4/sherpa-onnx-2.0.4.aar/download

SHA-256 из карточки файла:

`1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc`

Скрипт скачивает AAR и сверяет checksum. Если SourceForge не отдаёт файл через PowerShell, скачайте его браузером и сохраните как:

`F:\BAZ_AI_Starter\app\libs\sherpa-onnx-2.0.4.aar`

После этого запустите скрипт повторно.

## Модель на телефоне

После установки Stage 2 APK скопируйте с компьютера на POCO папку, например:

`Download/BAZ/GigaAM-v4/`

В ней должны лежать:
- `model.int8.onnx`
- `tokens.txt`

На экране GigaAM-v4 нажмите две кнопки выбора файлов и выберите эти два файла. Приложение скопирует их в собственное приватное хранилище; доступ ко всему хранилищу Android не запрашивается.

## Применение

1. Распакуйте этот пакет в отдельную папку.
2. Откройте PowerShell в `F:\BAZ_AI_Starter`.
3. Запустите скрипт из распакованного пакета:

`powershell -ExecutionPolicy Bypass -File "ПУТЬ_К_РАСПАКОВАННОМУ_ПАКЕТУ\apply-stage2.ps1"`

4. Соберите APK:

`\.\gradlew.bat assembleDebug`

5. APK появится в `app\build\outputs\apk\debug\app-debug.apk`.

## Конфигурация распознавателя

- NeMo CTC (`model_type = nemo_ctc`)
- sample rate: 16000 Hz
- feature dim: 64
- provider: CPU
- num threads: 3
- звук фразы остаётся в RAM, WAV на диск не записывается.

Примечание: подготовлен исходный код и патч, но сборка APK должна быть выполнена в локальном Android/Gradle-окружении пользователя; здесь не заявляется, что APK уже собран или испытан на POCO.
