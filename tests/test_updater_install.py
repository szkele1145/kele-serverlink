"""Offline tests for staged updates and rollback."""
import io
import os
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import Mock, patch
from test_updater_swap import updater


class InstallTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.mods = Path(tmp.name)
        self.old = self.mods / 'keleserverlink-26.4-fabric-1.1.0-beta2.jar'
        self.old.write_bytes(b'old')
        self.new = self.mods / 'keleserverlink-26.4-fabric-1.1.0-beta3.jar'
        self.cfg = dict(loader='fabric', asset_pattern=updater.asset_pattern_for('fabric', '26.4'))
        self.asset = dict(name=self.new.name, browser_download_url='https://example.invalid/test')
        out = io.BytesIO()
        with zipfile.ZipFile(out, 'w') as z:
            z.writestr('fabric.mod.json', '{"id":"keleserverlink"}')
            z.writestr('com/kele/serverlink/core/ServerLinkCore.class', b'x'*2048)
        self.payload = out.getvalue()

    def install(self, data=None, length=None):
        stream = io.BytesIO(self.payload if data is None else data)
        stream.headers = {'Content-Length': str(length or len(stream.getvalue()))}
        url = self.asset['browser_download_url']
        with patch.object(updater, '_mirror_urls', return_value=[url]), \
             patch.object(updater, '_open', return_value=(stream, url)), \
             patch.object(updater, 'remote_info', return_value=(0, 0, None)):
            return updater.install(Mock(), self.cfg, self.asset, str(self.mods))

    def test_bad_download(self):
        for data, length in [(b'<html>'*500, None), (self.payload[:-32], None),
                             (self.payload, len(self.payload)+20)]:
            with self.assertRaises(RuntimeError):
                self.install(data, length)
            self.assertEqual(self.old.read_bytes(), b'old')
            self.assertFalse(self.new.exists())
        self.cfg['loader'] = 'neoforge'
        with self.assertRaises(RuntimeError):
            self.install()
        self.assertEqual(self.old.read_bytes(), b'old')

    def test_backup_same_name_and_legacy(self):
        self.new.write_bytes(b'previous')
        other = self.mods/'keleserverlink-extras-1.jar'
        other.write_bytes(b'extras')
        legacy = self.mods/'keleserverlink-fabric-26.4-1.0.3.jar'
        legacy.write_bytes(b'legacy')
        self.assertEqual(self.install(), self.new.name)
        self.assertEqual(self.new.read_bytes(), self.payload)
        self.assertEqual(other.read_bytes(), b'extras')
        self.assertEqual(sorted(p.read_bytes() for p in (self.mods/'.backup').rglob('*.jar')),
                         [b'legacy', b'old', b'previous'])
        self.assertFalse(self.old.exists() or legacy.exists())

    def test_failed_move_or_activation(self):
        self.cfg['keep_backup'] = False
        replace = os.replace
        for blocked in (self.old, self.new):
            def fail(src, dst):
                if Path(src) == blocked or Path(dst) == self.new:
                    raise PermissionError('file busy')
                replace(src, dst)
            with patch.object(os, 'replace', side_effect=fail), self.assertRaises(PermissionError):
                self.install()
            self.assertEqual(self.old.read_bytes(), b'old')
            self.assertFalse(self.new.exists())

    def test_expired_after_staging(self):
        with patch.object(updater, '_require_not_aborted', side_effect=[None, TimeoutError]), \
             self.assertRaises(TimeoutError):
            self.install()
        self.assertEqual(self.old.read_bytes(), b'old')
        self.assertFalse(self.new.exists())


if __name__ == '__main__':
    unittest.main()
