#!/usr/bin/env python3
"""Вставляє виклик хука can2din у локально розпаковану (apktool) копію com.syu.ms.apk.

Два режими, обидва змінюють рівно один метод:

* на вході методу (--register): на початку тіла додається
      invoke-static {<регістри>}, Lorg/openfyt/canbus/RawCanHook;-><hook-method>
* перед викликом (--before-call): перед кожним викликом заданого методу додається
      invoke-static {<аргументи виклику без this>}, Lorg/openfyt/canbus/RawCanHook;->onFrame(<ті самі параметри>)V

Потім smali-хуки з patcher/smali_hooks/ копіюються в дерево APK.
Повторний запуск нічого не змінює (маркер MARKER).
"""

from __future__ import annotations

import argparse
import re
import shutil
import sys
from pathlib import Path

MARKER = "# can2din-hook"
HOOK_CLASS = "Lorg/openfyt/canbus/RawCanHook;"
HOOK_NAME = "onFrame"
HOOK_METHOD = "onFrame([B)V"
HOOK_REL_PATH = Path("org/openfyt/canbus/RawCanHook.smali")
DEFAULT_HOOKS_DIR = Path(__file__).resolve().parent / "smali_hooks"

REGISTER_RE = re.compile(r"^[pv]\d+$")
HOOK_METHOD_RE = re.compile(r"^[A-Za-z_$][\w$]*\([\w/;\[$]*\)V$")
CALL_TARGET_RE = re.compile(r"^L[\w/$]+;->[\w$<>]+\(([\w/;\[$]*)\)\S+$")
INVOKE_RE = re.compile(
    r"^(?P<indent>\s*)invoke-(?P<kind>virtual|super|direct|static|interface)(?P<range>/range)?"
    r"\s+\{(?P<regs>[^}]*)\}\s*,\s*(?P<target>\S+)\s*$"
)


class PatchError(Exception):
    pass


def find_class_file(smali_root: Path, class_path: str) -> Path:
    rel = Path(class_path.strip("/").removesuffix(".smali") + ".smali")
    candidates = sorted(smali_root.glob("smali*/" + rel.as_posix()))
    if not candidates:
        raise PatchError(f"клас {class_path} не знайдено в {smali_root}/smali*/")
    if len(candidates) > 1:
        raise PatchError(f"клас {class_path} знайдено кілька разів: {candidates}")
    return candidates[0]


def _find_method_start(lines: list[str], method: str) -> int:
    matches = [
        i for i, line in enumerate(lines)
        if line.startswith(".method ") and line.rstrip().endswith(" " + method)
    ]
    if not matches:
        raise PatchError(f"метод {method} не знайдено")
    if len(matches) > 1:
        raise PatchError(f"метод {method} знайдено кілька разів")
    return matches[0]


def _method_bounds(lines: list[str], method: str) -> tuple[int, int]:
    start = _find_method_start(lines, method)
    for i in range(start + 1, len(lines)):
        if lines[i].strip() == ".end method":
            return start, i
    raise PatchError("не знайдено кінець методу")


def _find_insert_index(lines: list[str], start: int) -> int:
    """Індекс першого рядка коду після .locals/.registers, .param і .annotation."""
    i = start + 1
    seen_locals = False
    block_end = None
    while i < len(lines):
        s = lines[i].strip()
        if s == ".end method":
            raise PatchError("метод без тіла (abstract/native?)")
        if block_end:
            if s == block_end:
                block_end = None
            i += 1
            continue
        if s.startswith((".locals", ".registers")):
            seen_locals = True
        elif s.startswith((".param", ".end param")):
            # блок .param ... .end param містить лише .annotation, які пропускаються нижче
            pass
        elif s.startswith(".annotation"):
            block_end = ".end annotation"
        elif s and s != ".prologue" and not s.startswith("#"):
            if not seen_locals:
                raise PatchError("не знайдено .locals/.registers перед кодом методу")
            return i
        i += 1
    raise PatchError("не знайдено кінець методу")


def _parse_registers(spec: str) -> list[str]:
    regs = [r.strip() for r in spec.split(",") if r.strip()]
    if not regs:
        raise PatchError("не вказано жодного регістра")
    for reg in regs:
        if not REGISTER_RE.match(reg):
            raise PatchError(f"некоректний регістр: {reg}")
    return regs


def _invoke_line(indent: str, regs: list[str], hook_method: str) -> str:
    if len(regs) == 1:
        args = f"/range {{{regs[0]} .. {regs[0]}}}"
    else:
        args = " {" + ", ".join(regs) + "}"
    return f"{indent}invoke-static{args}, {HOOK_CLASS}->{hook_method}\n"


def patch_lines(lines: list[str], method: str, register: str,
                hook_method: str = HOOK_METHOD) -> tuple[list[str], bool]:
    """Вставка на вході методу. Повертає (нові рядки, чи були зміни).

    register — один регістр або кілька через кому (p1,p2,p3), у порядку параметрів хука.
    """
    regs = _parse_registers(register)
    if not HOOK_METHOD_RE.match(hook_method):
        raise PatchError(f"некоректна сигнатура хука: {hook_method}")
    start, end = _method_bounds(lines, method)
    if any(MARKER in line for line in lines[start:end]):
        return lines, False
    idx = _find_insert_index(lines, start)
    hook = [f"    {MARKER}\n", _invoke_line("    ", regs, hook_method), "\n"]
    return lines[:idx] + hook + lines[idx:], True


def _call_args(m: re.Match) -> tuple[list[str], bool]:
    """Регістри аргументів виклику без this; (регістри, чи це /range)."""
    spec = m.group("regs").strip()
    if m.group("range"):
        parts = [p.strip() for p in spec.split("..")]
        if len(parts) != 2 or not all(REGISTER_RE.match(p) for p in parts) \
                or parts[0][0] != parts[1][0]:
            raise PatchError(f"некоректний діапазон регістрів: {{{spec}}}")
        prefix, first, last = parts[0][0], int(parts[0][1:]), int(parts[1][1:])
        regs = [f"{prefix}{n}" for n in range(first, last + 1)]
        is_range = True
    else:
        regs = [r.strip() for r in spec.split(",") if r.strip()]
        is_range = False
    if m.group("kind") != "static":
        regs = regs[1:]
    return regs, is_range


def patch_before_call(lines: list[str], method: str, call_target: str) -> tuple[list[str], int]:
    """Вставка перед кожним викликом call_target у методі. Повертає (нові рядки, кількість вставок).

    Хук отримує ті самі аргументи, що й виклик (без this), і має сигнатуру onFrame(<параметри виклику>)V.
    """
    tm = CALL_TARGET_RE.match(call_target)
    if not tm:
        raise PatchError(f"некоректний цільовий виклик: {call_target}")
    hook_method = f"{HOOK_NAME}({tm.group(1)})V"
    start, end = _method_bounds(lines, method)
    if any(MARKER in line for line in lines[start:end]):
        return lines, 0
    out = lines[:start]
    count = 0
    for line in lines[start:end]:
        m = INVOKE_RE.match(line.rstrip("\n"))
        if m and m.group("target") == call_target:
            regs, is_range = _call_args(m)
            if not regs:
                raise PatchError(f"виклик {call_target} без аргументів — нічого передати в хук")
            indent = m.group("indent")
            if is_range:
                hook = f"{indent}invoke-static/range {{{regs[0]} .. {regs[-1]}}}, {HOOK_CLASS}->{hook_method}\n"
            else:
                hook = _invoke_line(indent, regs, hook_method)
            out += [f"{indent}{MARKER}\n", hook, "\n"]
            count += 1
        out.append(line)
    if count == 0:
        raise PatchError(f"у методі {method} немає виклику {call_target}")
    return out + lines[end:], count


def copy_hooks(hooks_dir: Path, smali_root: Path) -> list[Path]:
    target_root = smali_root / "smali"
    copied = []
    for src in sorted(hooks_dir.rglob("*.smali")):
        dst = target_root / src.relative_to(hooks_dir)
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src, dst)
        copied.append(dst)
    return copied


def run(smali_root: Path, class_path: str, method: str, register: str | None,
        hooks_dir: Path, allow_missing_hook: bool, dry_run: bool,
        before_call: str | None = None, hook_method: str = HOOK_METHOD) -> bool:
    if (register is None) == (before_call is None):
        raise PatchError("потрібен рівно один режим: --register або --before-call")
    if not (smali_root / "apktool.yml").is_file():
        raise PatchError(f"{smali_root} не схоже на теку apktool (немає apktool.yml)")
    if not (hooks_dir / HOOK_REL_PATH).is_file() and not allow_missing_hook:
        raise PatchError(
            f"немає {hooks_dir / HOOK_REL_PATH}; без хука APK впаде з NoClassDefFoundError. "
            "Для перевірки самої вставки використайте --allow-missing-hook"
        )
    target = find_class_file(smali_root, class_path)
    lines = target.read_text(encoding="utf-8").splitlines(keepends=True)
    if before_call:
        new_lines, count = patch_before_call(lines, method, before_call)
        where = f"{method} перед {count} викликом(-ами) {before_call}"
    else:
        new_lines, changed = patch_lines(lines, method, register, hook_method)
        count = int(changed)
        where = f"{method} на вході"
    if not count:
        print(f"{target}: хук уже вставлено, змін немає")
        return False
    if dry_run:
        print(f"{target}: буде вставлено хук у {where} (dry-run, файли не змінено)")
        return True
    target.write_text("".join(new_lines), encoding="utf-8")
    print(f"{target}: хук вставлено в {where}")
    for path in copy_hooks(hooks_dir, smali_root):
        print(f"скопійовано {path}")
    return True


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("smali_root", type=Path, help="тека, створена 'apktool d'")
    ap.add_argument("--class", dest="class_path", required=True,
                    help="клас у форматі module/canbus/analysis/CanbusTypeXP1")
    ap.add_argument("--method", required=True,
                    help="ім'я методу з сигнатурою, напр. 'onReceive([B)V'")
    mode = ap.add_mutually_exclusive_group(required=True)
    mode.add_argument("--register",
                      help="вставка на вході: регістр(и) параметрів хука, напр. p1 або p1,p2,p3")
    mode.add_argument("--before-call",
                      help="вставка перед викликом, напр. 'Lmodule/canbus/CanbusBase;->onHandle([BII)V'")
    ap.add_argument("--hook-method", default=HOOK_METHOD,
                    help=f"сигнатура хука для --register (типово {HOOK_METHOD})")
    ap.add_argument("--hooks-dir", type=Path, default=DEFAULT_HOOKS_DIR)
    ap.add_argument("--allow-missing-hook", action="store_true")
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args(argv)
    try:
        run(args.smali_root, args.class_path, args.method, args.register,
            args.hooks_dir, args.allow_missing_hook, args.dry_run,
            before_call=args.before_call, hook_method=args.hook_method)
    except PatchError as exc:
        print(f"помилка: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
