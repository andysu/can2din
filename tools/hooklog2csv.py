#!/usr/bin/env python3
"""Перетворює кадри Canbox з logcat у CSV.

Розуміє два джерела рядків:

* хук can2din (тег OpenFytCan):  ... OpenFytCan...: RX 2E <cmd> <len> <дані> <checksum>
* штатний журнал com.syu.ms (тег CAN): ... CAN ...: SOUL :<cmd> <len> <дані>   (без 0x2E і суми)

Формати logcat `-v time` і `-v threadtime` (як у сесіях Collector) підтримуються однаково:
час береться з початку рядка (`MM-DD HH:MM:SS.mmm`).

Приклади:
    adb logcat -v time -s OpenFytCan | python3 tools/hooklog2csv.py > frames.csv
    python3 tools/hooklog2csv.py session-*/logcat-*.txt --cmd 0x20 --cmd 0x71 -o keys.csv
"""

from __future__ import annotations

import argparse
import csv
import re
import sys
from dataclasses import dataclass
from typing import Iterable, Iterator, TextIO

TIME_RE = re.compile(r"^(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})")
HOOK_RE = re.compile(r"OpenFytCan\b.*?:\s*(RX|TX)((?:\s+[0-9A-Fa-f]{2})+)\s*$")
SOUL_RE = re.compile(r"\bCAN\b.*?:\s*SOUL\s*:((?:\s*[0-9A-Fa-f]{2})+)\s*$")
HEADER = 0x2E
FIELDS = ["time", "source", "dir", "cmd", "len", "data", "checksum", "checksum_ok"]


@dataclass
class Frame:
    time: str
    source: str          # hook | soul
    direction: str       # RX | TX
    cmd: int
    length: int
    data: bytes
    checksum: int | None
    checksum_ok: bool | None

    def row(self) -> dict[str, str]:
        return {
            "time": self.time,
            "source": self.source,
            "dir": self.direction,
            "cmd": f"0x{self.cmd:02X}",
            "len": str(self.length),
            "data": " ".join(f"{b:02X}" for b in self.data),
            "checksum": "" if self.checksum is None else f"{self.checksum:02X}",
            "checksum_ok": "" if self.checksum_ok is None else ("1" if self.checksum_ok else "0"),
        }


def raise_checksum(cmd: int, length: int, data: bytes) -> int:
    """Контрольна сума Raise: інверсія суми cmd + len + data по модулю 256."""
    return 0xFF - ((cmd + length + sum(data)) & 0xFF)


def _hex(text: str) -> bytes:
    return bytes(int(h, 16) for h in text.split())


def parse_line(line: str) -> Frame | None:
    """Повертає кадр із рядка logcat або None, якщо рядок не про кадр Canbox."""
    m = TIME_RE.match(line)
    time = m.group(1) if m else ""
    h = HOOK_RE.search(line)
    if h:
        raw = _hex(h.group(2))
        # 2E cmd len data... cs ; хук обрізає межі за розміром буфера, тож кадр може бути неповним
        if len(raw) < 3 or raw[0] != HEADER:
            return None
        cmd, length = raw[1], raw[2]
        body = raw[3:]
        if len(body) >= length + 1:
            data, cs = body[:length], body[length]
            ok = cs == raise_checksum(cmd, length, data)
        else:
            data, cs, ok = body, None, None
        return Frame(time, "hook", h.group(1), cmd, length, data, cs, ok)
    s = SOUL_RE.search(line)
    if s:
        raw = _hex(s.group(1))
        if len(raw) < 2:
            return None
        cmd, length = raw[0], raw[1]
        return Frame(time, "soul", "RX", cmd, length, raw[2:2 + length], None, None)
    return None


def parse_cmd(value: str) -> int:
    try:
        n = int(value, 16)  # приймає і "0x20", і "20"
    except ValueError:
        raise argparse.ArgumentTypeError(f"некоректний cmd: {value}") from None
    if not 0 <= n <= 0xFF:
        raise argparse.ArgumentTypeError(f"cmd поза 0x00..0xFF: {value}")
    return n


def frames(lines: Iterable[str], cmds: set[int] | None = None,
           source: str = "all") -> Iterator[Frame]:
    for line in lines:
        f = parse_line(line.rstrip("\n"))
        if f is None:
            continue
        if cmds and f.cmd not in cmds:
            continue
        if source != "all" and f.source != source:
            continue
        yield f


def write_csv(out: TextIO, items: Iterable[Frame]) -> int:
    w = csv.DictWriter(out, fieldnames=FIELDS)
    w.writeheader()
    n = 0
    for f in items:
        w.writerow(f.row())
        n += 1
    return n


def _read(paths: list[str]) -> Iterator[str]:
    if not paths:
        yield from sys.stdin
        return
    for p in paths:
        with open(p, encoding="utf-8", errors="replace") as fh:
            yield from fh


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("files", nargs="*", help="файли logcat; без них читається stdin")
    ap.add_argument("--cmd", action="append", type=parse_cmd, default=[],
                    help="лише цей cmdType (hex, напр. 0x20); можна кілька разів")
    ap.add_argument("--source", choices=["all", "hook", "soul"], default="all",
                    help="hook — рядки OpenFytCan, soul — штатний журнал CAN")
    ap.add_argument("-o", "--output", help="файл CSV (типово stdout)")
    args = ap.parse_args(argv)
    items = frames(_read(args.files), set(args.cmd) or None, args.source)
    if args.output:
        with open(args.output, "w", encoding="utf-8", newline="") as out:
            n = write_csv(out, items)
    else:
        n = write_csv(sys.stdout, items)
    print(f"кадрів: {n}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
