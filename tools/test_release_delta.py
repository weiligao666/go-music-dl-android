import hashlib
import json
from pathlib import Path
import unittest
from unittest.mock import patch

if __package__:
    from . import release_delta as release
else:
    import release_delta as release


class ReleaseTest(unittest.TestCase):
    def setUp(self):
        self.base = b"base" * 2048
        self.new = b"new" + self.base
        self.uploads = {}
        self.tags = [{"tagName": name, "isDraft": draft, "isPrerelease": pre}
                     for name, draft, pre in [("v1.9.0", False, False), ("v1.11.0", False, False),
                                              ("v1.10.2", True, False), ("v1.10.1", False, True),
                                              ("v1.10.0", False, False), ("v1.10.3", False, False)]]

    def fake_gh(self, command, tag, *args):
        if command == "list":
            return json.dumps(self.tags)
        data = {"v1.10.0": self.base, "v1.10.3": self.new}[tag]
        if command == "view":
            files = {release.APK: data}
            if tag == "v1.10.3":
                files.update(self.uploads)
            return json.dumps({"isDraft": False, "isPrerelease": False, "assets": [
                {"name": name, "size": len(blob), "digest": "sha256:" + hashlib.sha256(blob).hexdigest()}
                for name, blob in files.items()]})
        if command == "download":
            Path(args[-1]).write_bytes(data)
        elif command == "upload":
            self.assertEqual(tag, "v1.10.3")
            path = Path(args[0])
            self.assertNotIn(path.name, self.uploads)
            self.uploads[path.name] = path.read_bytes()
        else:
            self.fail(command)

    def test_numeric_previous_stable_and_idempotent_upload(self):
        with patch.object(release, "gh", self.fake_gh):
            release.main("v1.10.3")
            release.main("v1.10.3")
        self.assertEqual(list(self.uploads), [f"go-music-android-from-{hashlib.sha256(self.base).hexdigest()}.gmpatch"])

    def test_download_digest_mismatch_cannot_publish(self):
        def corrupt(command, tag, *args):
            result = self.fake_gh(command, tag, *args)
            if command == "download":
                Path(args[-1]).write_bytes(b"x" * len(self.base))
            return result
        with patch.object(release, "gh", corrupt), self.assertRaises(ValueError):
            release.main("v1.10.3")
        self.assertFalse(self.uploads)
