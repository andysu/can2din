import csv
import io
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))

import hooklog2csv as h  # noqa: E402

HOOK_TIME = "12-02 15:31:09.466 I/OpenFytCan( 5119): RX 2E 71 0A 80 00 00 00 02 00 00 BA 32 00 16"
HOOK_THREAD = "12-02 15:35:18.372  5119  5131 I OpenFytCan: RX 2E 20 02 01 01 DB"
HOOK_BADSUM = "12-02 15:35:18.372  5119  5131 I OpenFytCan: RX 2E 20 02 01 01 00"
HOOK_SHORT = "12-02 15:35:18.372  5119  5131 I OpenFytCan: RX 2E 20 02 01"
SOUL = "12-02 15:19:15.107 D/CAN     (32192): SOUL :20 02 06 00 "
OTHER = "12-02 15:09:07.024 E/Qin     (32192): ------------------ lamplet value : 1"


class ParseTest(unittest.TestCase):
    def test_checksum_matches_known_frames(self):
        self.assertEqual(h.raise_checksum(0x71, 0x0A, bytes([0x80, 0, 0, 0, 2, 0, 0, 0xBA, 0x32, 0])), 0x16)
        self.assertEqual(h.raise_checksum(0xEE, 0x02, bytes([0x10, 0x02])), 0xFD)

    def test_hook_time_format(self):
        f = h.parse_line(HOOK_TIME)
        self.assertEqual((f.time, f.source, f.direction, f.cmd, f.length), ("12-02 15:31:09.466", "hook", "RX", 0x71, 10))
        self.assertEqual(f.data.hex(" ").upper(), "80 00 00 00 02 00 00 BA 32 00")
        self.assertTrue(f.checksum_ok)

    def test_hook_threadtime_format(self):
        f = h.parse_line(HOOK_THREAD)
        self.assertEqual((f.cmd, f.data, f.checksum, f.checksum_ok), (0x20, b"\x01\x01", 0xDB, True))

    def test_bad_checksum_flagged(self):
        self.assertFalse(h.parse_line(HOOK_BADSUM).checksum_ok)

    def test_truncated_hook_frame(self):
        f = h.parse_line(HOOK_SHORT)
        self.assertEqual((f.data, f.checksum, f.checksum_ok), (b"\x01", None, None))

    def test_soul_line(self):
        f = h.parse_line(SOUL)
        self.assertEqual((f.source, f.cmd, f.length, f.data, f.checksum), ("soul", 0x20, 2, b"\x06\x00", None))

    def test_other_lines_ignored(self):
        for line in (OTHER, "", "--------- beginning of main",
                     "12-02 15:31:09.466 I/OpenFytCan( 5119): RX 71 0A"):
            self.assertIsNone(h.parse_line(line))


class FilterAndCsvTest(unittest.TestCase):
    LINES = [HOOK_TIME, HOOK_THREAD, SOUL, OTHER]

    def test_filter_by_cmd_and_source(self):
        self.assertEqual([f.cmd for f in h.frames(self.LINES, {0x20})], [0x20, 0x20])
        self.assertEqual([f.source for f in h.frames(self.LINES, None, "soul")], ["soul"])

    def test_csv_output(self):
        buf = io.StringIO()
        self.assertEqual(h.write_csv(buf, h.frames(self.LINES)), 3)
        rows = list(csv.DictReader(io.StringIO(buf.getvalue())))
        self.assertEqual(rows[0]["cmd"], "0x71")
        self.assertEqual(rows[0]["checksum_ok"], "1")
        self.assertEqual(rows[2]["source"], "soul")
        self.assertEqual(rows[2]["checksum_ok"], "")

    def test_parse_cmd(self):
        self.assertEqual(h.parse_cmd("0x20"), 0x20)
        self.assertEqual(h.parse_cmd("7F"), 0x7F)
        for bad in ("zz", "0x100"):
            with self.assertRaises(Exception):
                h.parse_cmd(bad)

    def test_main_with_file(self):
        with tempfile.TemporaryDirectory() as d:
            src = Path(d) / "log.txt"
            src.write_text("\n".join(self.LINES) + "\n", encoding="utf-8")
            out = Path(d) / "out.csv"
            self.assertEqual(h.main([str(src), "--cmd", "0x71", "-o", str(out)]), 0)
            rows = list(csv.DictReader(out.open(encoding="utf-8")))
            self.assertEqual([r["cmd"] for r in rows], ["0x71"])


if __name__ == "__main__":
    unittest.main()
