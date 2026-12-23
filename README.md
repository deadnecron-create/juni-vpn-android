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

## Сборка через GitHub Actions (рекомендуется)
1. Создай пустой репозиторий GitHub с именем `juni-vpn-android`.
2. Распакуй архив и загрузи **содержимое папки** `JuniVPN` в корень репозитория.
3. Открой вкладку **Actions**. Если GitHub попросит разрешить Actions — разреши.
4. Выбери workflow **Build Juni VPN APK** и нажми **Run workflow**.
5. Дождись зелёного статуса. Внизу страницы запуска будет раздел **Artifacts** — скачай `JuniVPN-debug-apk`.
6. Распакуй скачанный artifact ZIP. Установи `app-debug.apk` на Android. При первой установке может понадобиться разрешить установку из этого источника.

## Локальная сборка на Windows 11
Установи Android Studio и JDK 17. Открой папку проекта в Android Studio, дождись синхронизации Gradle и выбери Build → Build Bundle(s) / APK(s) → Build APK(s).
APK появится в `app/build/outputs/apk/debug/app-debug.apk`.

## Следующий этап
Подключить upstream XTLS/libXray AAR, реализовать Android `VpnService` с `xray.tun.fd`, socket protect и корректным start/stop lifecycle. Только после этого можно проверять VLESS + REALITY конфигурацию на реальном сервере.

## Безопасность
Не добавляй реальные ключи/UUID в репозиторий. Используй локальный импорт и не публикуй конфигурации с credentials.
