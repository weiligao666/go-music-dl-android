import hashlib
from pathlib import Path
import random
import struct
import tempfile
import unittest
from unittest.mock import patch
import zlib

if __package__:
    from . import make_delta
else:
    import make_delta


class DeltaTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.base = Path(temp.name) / "base.apk"
        self.target = Path(temp.name) / "target.apk"
        self.output_dir = Path(temp.name) / "updates"
        self.data = random.Random(17).randbytes(64 * 1024)
        self.base.write_bytes(self.data)
        self.digest = hashlib.sha256(self.data)
        self.output = self.output_dir / f"go-music-android-from-{self.digest.hexdigest()}.gmpatch"

    def build(self, target):
        self.target.write_bytes(target)
        return make_delta.make_delta(self.base, self.target, self.output_dir)

    def test_shifted_runs_and_literals(self):
        target = b"new" + self.data[315:30000] + b"hi" + self.data[50000:] + b"!"
        self.assertEqual(self.build(target), self.output)
        decoder = zlib.decompressobj()
        decoded = decoder.decompress(self.output.read_bytes())
        self.assertTrue(decoder.eof)
        self.assertEqual(decoder.unused_data, b"")
        self.assertEqual(decoded, b"".join([
            b"GMDIFF01", self.digest.digest(), hashlib.sha256(target).digest(),
            struct.pack(">I", len(target)),
            struct.pack(">BI", 1, 3), b"new",
            struct.pack(">BII", 0, 315, 30000 - 315),
            struct.pack(">BI", 1, 2), b"hi",
            struct.pack(">BII", 0, 50000, len(self.data) - 50000),
            struct.pack(">BI", 1, 1), b"!",
        ]))

    def test_identical_or_unprofitable_removes_old_patch(self):
        for target in [self.data, random.Random(42).randbytes(65536)]:
            self.assertIsNotNone(self.build(self.data + b"!"))
            self.assertIsNone(self.build(target))
            self.assertFalse(self.output.exists())

    def test_operation_limit_falls_back_to_final_literal(self):
        target = b"new" + self.data[:60000] + b"extra" + self.data[61000:]
        with patch.object(make_delta, "MAX_OPS", 3):
            self.assertIsNotNone(self.build(target))
            self.assertTrue(zlib.decompress(self.output.read_bytes()).endswith(target[60003:]))

    def test_rejects_oversized_inputs(self):
        with patch.object(make_delta, "MAX_APK_SIZE", len(self.data)):
            with self.assertRaises(ValueError):
                self.build(self.data + b"!")
            self.base.write_bytes(self.data + b"!")
            with self.assertRaises(ValueError):
                self.build(self.data)


if __name__ == "__main__":
    unittest.main()
