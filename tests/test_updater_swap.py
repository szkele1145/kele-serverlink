"""模拟 MCDR 按目录原值匹配路径，以及加载失败时的注册状态。"""
import importlib.util
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock


source = Path(__file__).resolve().parents[1] / 'tools/mcdr-updater/kele_mod_updater.py'
spec = importlib.util.spec_from_file_location('kele_mod_updater', source)
updater = importlib.util.module_from_spec(spec)
spec.loader.exec_module(updater)


class SwapTest(unittest.TestCase):
    def scenario(self, directory, fail_new=False, fail_old=False, fail_unload=False):
        with tempfile.TemporaryDirectory() as tmp:
            cwd = Path.cwd()
            try:
                os.chdir(tmp)
                folder = Path(tmp) / 'plugins'
                folder.mkdir()
                old, new = folder / 'old.mcdr', folder / 'new.mcdr'
                old.write_bytes(b'old')
                new.write_bytes(b'new')
                configured = Path('plugins') if directory == 'relative' else folder
                server = Mock()
                server.get_mcdr_config.return_value = {'plugin_directories': [str(configured)]}
                active = [old]
                server.get_plugin_file_path.side_effect = lambda _: str(active[0]) if active[0] else None

                def unload(_):
                    if fail_unload:
                        return False
                    active[0] = None
                    return True

                def load(path):
                    self.assertIsNone(active[0])
                    self.assertEqual(Path(path).parent, configured)
                    if (Path(path).name == new.name and fail_new) or (Path(path).name == old.name and fail_old):
                        return False
                    active[0] = Path(path).absolute()
                    return True

                server.unload_plugin.side_effect = unload
                server.load_plugin.side_effect = load
                ok = updater._hot_swap_plugin(server, str(old), str(new), old.name)
                self.assertEqual(ok, not (fail_new or fail_unload))
                if ok:
                    self.assertEqual(active[0], new)
                    self.assertEqual(new.read_bytes(), b'new')
                    self.assertFalse(old.exists())
                else:
                    self.assertFalse(new.exists())
                    self.assertEqual(old.read_bytes(), b'old')
                    self.assertEqual(active[0], None if fail_old else old)
                    self.assertEqual(server.logger.error.called, fail_old)
                    if fail_old:
                        server.logger.info.assert_not_called()
            finally:
                os.chdir(cwd)

    def test_registered_but_load_failed(self):
        # 注册路径不能代替 load_plugin 的成功结果；也不能动可能仍在使用的文件。
        with tempfile.TemporaryDirectory() as tmp:
            old, new = Path(tmp) / 'old.mcdr', Path(tmp) / 'new.mcdr'
            old.write_bytes(b'old')
            new.write_bytes(b'new')
            server = Mock()
            server.get_mcdr_config.return_value = {'plugin_directories': [tmp]}
            server.get_plugin_file_path.side_effect = [str(old), None, str(new)]
            server.unload_plugin.return_value = True
            server.load_plugin.return_value = False
            self.assertFalse(updater._hot_swap_plugin(server, str(old), str(new)))
            self.assertEqual(old.read_bytes(), b'old')
            self.assertEqual(new.read_bytes(), b'new')
            server.logger.info.assert_not_called()
            server.logger.error.assert_called_once()

    def test_swap(self):
        for mode in ['relative', 'absolute']:
            with self.subTest(mode=mode):
                self.scenario(mode)
                self.scenario(mode, fail_new=True)
                self.scenario(mode, fail_new=True, fail_old=True)
                self.scenario(mode, fail_unload=True)


if __name__ == '__main__':
    unittest.main()
