# Juni VPN — Android source (0.3)

Это исходный проект Android-приложения с экраном Juni VPN, импортом Xray JSON и базовой структурой Android `VpnService`.

**Важно:** эта версия пока НЕ является рабочим VPN-клиентом. Она собирается как Android-приложение, но Xray/libXray ещё не подключён к TUN-интерфейсу. Кнопка подключения не поднимает фиктивный туннель и не перехватывает трафик телефона.

## Что уже есть
- Kotlin + Android Gradle Plugin.
- Тёмный экран Juni VPN.
- Вставка Xray JSON из буфера обмена.
- Проверка, что в JSON есть `outbounds`.
- Android VPN permission flow.
- GitHub Actions workflow для сборки debug APK в облаке.

## Требования
- JDK 17
- Android SDK Platform 35 (для локальной сборки)
- Android Studio (необязательно, но удобно)

## Сборка через GitHub Actions
1. Открой вкладку **Actions** в репозитории.
2. Выбери workflow **Build Juni VPN APK** и при необходимости нажми **Run workflow**.
3. Дождись завершения сборки со статусом **Success**.
4. В разделе **Artifacts** скачай `JuniVPN-debug-apk`.
5. Распакуй artifact ZIP и установи `app-debug.apk` на Android. При первой установке может понадобиться разрешить установку из этого источника.

Последняя проверенная сборка: workflow run #7 завершился успешно.

## Локальная сборка на Windows 11
Установи Android Studio и JDK 17. Открой папку проекта в Android Studio, дождись синхронизации Gradle и выбери Build → Build Bundle(s) / APK(s) → Build APK(s).
APK появится в `app/build/outputs/apk/debug/app-debug.apk`.

## Подключение libXray
Сборка CI скачивает закреплённый upstream `libXray` Android AAR (`v26.12.22`) и проверяет SHA-256 перед сборкой. Сам AAR не хранится в репозитории. В приложении добавлен изолированный адаптер к API `Invoke` (API v3).

**Важно:** адаптер пока не подключён к `VpnService`, TUN и socket protect. Кнопка подключения не запускает VPN. Следующий этап — проверить фактические имена gomobile API в AAR, затем реализовать безопасный запуск/остановку Xray через Android TUN FD.

## Безопасность
Не добавляй реальные ключи/UUID в репозиторий. Используй локальный импорт и не публикуй конфигурации с credentials.
