# smali_hooks

Власні smali-класи у просторі імен `org/openfyt/canbus/`. `inject_patch.py` копіює всі `*.smali` звідси в `smali/` розпакованого APK.

`org/openfyt/canbus/RawCanHook.smali` — статичний `onFrame([BII)V` (масив, початок, довжина). Викликається перед `onHandle` у парсері кадрів Raise `CanbusTypeXP1`, де `start` вказує на `cmdType` після `0x2E`, а довжина не включає контрольну суму. Хук друкує `data[start-1 .. start+length]`, тобто повний кадр `2E … CS`, у `logcat` (тег `OpenFytCan`, рівень `I`). Межі обрізаються до розміру масиву, винятки поглинаються.

Без цього файлу `inject_patch.py` відмовляється патчити APK (крім режиму `--allow-missing-hook`).
