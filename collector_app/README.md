# FYT Canbus Collector

Автономний збірник логів для головних пристроїв FYT на UIS7862 (Android 10, API 29).
Працює без ПК: після встановлення сам починає писати `logcat` і файли `/oem` у
`/sdcard/FYTCanbus/`, користувач забирає теку через файловий менеджер або USB.

Системні APK не змінюються, тому підхід не залежить від перевірки підписів.
Root (Magisk) потрібен, щоб читати `logcat` інших процесів; без root застосунок
усе одно працює, але бачить лише власні логи — це фіксується в `status.txt`.

## Збірка

Потрібні JDK 17–21, Android SDK з `platforms;android-36` і `build-tools;36.0.0`,
Gradle 9.6 (AGP 9.5.3). Gradle wrapper у репозиторії не зберігається, бо
`public_guard` блокує `.jar`. На машині розробки Gradle 9.6.0 встановлено
локально: `~/.local/share/gradle-9.6.0`, у `PATH` — `~/.local/bin/gradle`
(дистрибутив звірено з офіційною SHA-256).

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-temurin-jdk
export ANDROID_HOME=~/Android/Sdk
gradle :app:assembleDebug :app:testDebugUnitTest
```

Готовий APK: `app/build/outputs/apk/debug/app-debug.apk` (debug-підпис, ставиться
без ADB).

## Встановлення без ADB

1. Скопіювати APK на флешку або в Downloads ГП.
2. Відкрити файловим менеджером, дозволити встановлення з невідомих джерел.
3. Запустити один раз: застосунок попросить дозвіл на сховище, а Magisk —
   дозвіл `su` (позначити «запам'ятати»). Після цього працює автозапуск.
4. У заводських налаштуваннях `3368` увімкнути CAN Log / Print Canbus Data.

## ADB по Wi-Fi

У ГП лише USB-хости (роз'єми «мама»), тому звичайний USB-ADB недоступний.
Розділ «Налагодження по Wi-Fi» на екрані застосунку вмикає порт через root:

```
setprop service.adb.tcp.port 5555; stop adbd; start adbd
```

Після цього на екрані видно адресу, а з ноутбука в тій самій мережі:

```bash
adb connect <IP_ГП>:5555
adb devices
adb pull /sdcard/FYTCanbus ./logs
```

Перше підключення показує на ГП діалог підтвердження ключа — «Дозволити»
й «Always allow from this computer». «Вимкнути ADB» повертає порт у `0`;
після перезавантаження ГП ADB закритий завжди, бо `service.adb.tcp.port`
не зберігається. Дозвіл `INTERNET` застосунку не потрібен: слухає порт
системний `adbd`, а адресу ГП застосунок читає через root командою
`ip -4 -o addr show` (без `INTERNET` `NetworkInterface` повертає порожній
список — у 0.2.0 через це замість адреси показувалось `?`).

## Що пише

Тека `/sdcard/FYTCanbus/session-YYYYMMDD-HHMMSS/`:

| Файл | Вміст |
|---|---|
| `logcat-0001.txt` … | `logcat -v threadtime -b all`, ротація по 100 МБ |
| `markers.txt` | `#MARK <epoch_ms> <uptime_ns> <НАЗВА>` для суміщення з логами |
| `props.txt` | `getprop`, лише build/FYT/CAN-ключі, без `serial`/`mac` |
| `oem/fyt.prop`, `oem/config.txt` | копії з `/oem/app/` |
| `manifest.json` | прошивка, час, root, перелік файлів із розмірами та SHA-256 |
| `status.txt` | журнал запуску: шлях, стан root, причина зупинки («зупинено користувачем» після кнопки «Стоп», інакше текст помилки) |

Якщо тека `/sdcard/FYTCanbus` недоступна (немає дозволу), дані пишуться в
`Android/data/org.openfyt.collector/files/FYTCanbus/`; фактичний шлях є в
`status.txt` і на екрані застосунку.

## Поведінка

- Автозапуск після завантаження ГП, якщо запис не зупинено кнопкою «Стоп».
- Foreground service з постійним повідомленням; кнопка «Стоп» у повідомленні.
- Запис зупиняється, коли на диску лишається менше 300 МБ.
- Маркери дій (`VOL_UP`, `DOOR_FL`, `LIGHTS`, `REVERSE`, `IGN_ON` тощо) — кнопками
  на екрані; пишуться з двома мітками часу (epoch і uptime).

## Приватність

- Немає дозволу `INTERNET` — дані нікуди не надсилаються.
- `getprop` фільтрується: виключаються ключі з `serial`, `mac`, `android_id`,
  `imei`, `iccid`; VIN не збирається.
- Файли логів можуть містити ідентифікатори авто, тому публікуються лише
  вручну й після перевірки `public_guard`.
