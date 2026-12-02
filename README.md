# can2din

Відкритий набір інструментів для CAN-модуля головних пристроїв FYT на платформі UIS7862 (UMS512, Android 10).

Мета — отримувати з автомобіля більше даних, ніж показує штатна прошивка (зовнішня температура, події шини), і дати власникам інших авто спосіб додавати власні протоколи Canbox без перезбирання системної прошивки.

Стан: ранній етап. Протокол і коди оновлень ще не звірені з реальними логами. Поточний план — у [TODO.md](TODO.md).

## Що є в репозиторії

| Шлях | Призначення |
|---|---|
| [docs/HARDWARE_MEGANE2.md](docs/HARDWARE_MEGANE2.md) | Тестовий стенд: Renault Megane II Ph2 + Canbox Raise (RZC) + ГП FYT UIS7862 |
| [docs/FYT_ARCHITECTURE.md](docs/FYT_ARCHITECTURE.md) | Як прошивка FYT обробляє CAN-дані і де можна втрутитися |
| [docs/UART_PROTOCOL.md](docs/UART_PROTOCOL.md) | Формат пакетів MCU ↔ FYT |
| [docs/UPDATE_CODES.md](docs/UPDATE_CODES.md) | Таблиця внутрішніх `updateCode` (заповнюється) |
| [protocols/](protocols/) | JSON-профілі авто; схема — `protocols/schema.json` |
| [patcher/](patcher/) | `inject_patch.py` — вставляє виклик хука в локально розпакований `com.syu.ms.apk` |
| [tools/adb_dump.sh](tools/adb_dump.sh) | Збір технічного дампу з ГП через ADB |
| [tools/public_guard.py](tools/public_guard.py) | Перевірка файлів перед комітом і публікацією |
| [tools/hooklog2csv.py](tools/hooklog2csv.py) | Кадри Canbox з `logcat` (хук `OpenFytCan` або штатний тег `CAN`) → CSV з перевіркою контрольної суми |
| [collector_app/](collector_app/) | Автономний збірник логів і файлів `/oem` на ГП (Kotlin, без сторонніх бібліотек) |
| [tests/](tests/) | Unit-тести патчера та перевірка профілів |

## Що сюди не потрапляє

Код FYT/Teyes є пропрієтарним, тому в репозиторії немає APK, декомпільованих джерел, образів прошивок і сирих логів (див. `.gitignore`). Патчер працює лише з копією APK, яку користувач сам витягнув зі свого пристрою.

Дампи, логи й аналіз автор веде в окремому приватному репозиторії. Звідти сюди вручну публікуються лише перелічені файли: профілі авто і `docs/UPDATE_CODES.md`. Ці файли не варто правити тут напряму, наступна публікація їх перезапише. Перед кожною публікацією файли перевіряє `tools/public_guard.py`.

### Перевірка перед комітом

```bash
tools/install_hooks.sh
```

Скрипт підключає pre-commit hook. Hook запускає `tools/public_guard.py --staged` і блокує коміт, якщо знаходить APK, образи, логи, дампи getprop, код `com.syu`, VIN, IP/MAC-адреси або файли більші за 1 МБ. Хибне спрацювання на окремому рядку можна вимкнути позначкою `public-guard: allow`.

## Швидкий старт

Потрібні `adb` і ГП з увімкненим ADB (USB або Wi-Fi).

```bash
adb connect <IP_магнітоли>:5555
./tools/adb_dump.sh ./work/dump
```

Скрипт збирає `getprop`, `fyt.prop`, `config.txt` і копії `com.syu.ms.apk` / `com.syu.canbus.apk` у вказану теку. Тека `work/` ігнорується Git.

### Кадри Canbox у CSV

```bash
adb logcat -v time -s OpenFytCan | python3 tools/hooklog2csv.py > frames.csv
python3 tools/hooklog2csv.py session-*/logcat-*.txt --cmd 0x20 -o keys.csv
```

Читає рядки хука `RawCanHook` (`RX 2E <cmd> <len> <дані> <CS>`) і штатного журналу `com.syu.ms` (тег `CAN`, `SOUL :<cmd> <len> <дані>`, без заголовка й суми). Колонки: час, джерело, напрямок, `cmd`, `len`, дані, контрольна сума і чи вона правильна. `--cmd` фільтрує за типом кадру (можна кілька разів), `--source hook|soul` — за джерелом.

### Патчер

Для Raise (`CanbusTypeXP1`) хук ставиться перед кожним викликом `onHandle` у парсері кадрів:

```bash
apktool d -r work/dump/com.syu.ms.apk -o work/ms_src
python3 patcher/inject_patch.py work/ms_src \
    --class module/canbus/analysis/CanbusTypeXP1 \
    --method 'onReceive([B)V' \
    --before-call 'Lmodule/canbus/CanbusBase;->onHandle([BII)V'
```

`--before-call` передає хуку ті самі аргументи, що й виклик (без `this`), і викликає `org.openfyt.canbus.RawCanHook.onFrame(<ті самі параметри>)V`. Режим `--register p1[,p2,...]` (з `--hook-method`) вставляє виклик на початку методу. Скрипт копіює хуки з `patcher/smali_hooks/`; повторний запуск нічого не змінює.

`RawCanHook` пише кожен прийнятий кадр у `logcat` з тегом `OpenFytCan` (`RX 2E <cmd> <len> <дані> <CS>`). Після патчу APK збирають (`apktool b`), вирівнюють (`zipalign`) і підписують тим самим ключем, що й оригінал (`com.syu.ms` працює з `sharedUserId=android.uid.system`). Ключі, APK і скрипт збирання в цей репозиторій не входять.

## Тести

```bash
python3 -m unittest discover -s tests -v
```

## Ліцензія

MIT, див. [LICENSE](LICENSE).
