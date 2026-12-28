"""Bootstrap preserves upstream main/argv and preloads against real dependencies."""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]


class GuiBootstrapTests(unittest.TestCase):
    def test_preload_before_fake_pil_and_preserve_upstream_main(self):
        base = ROOT / '.tmp/gui-bootstrap-tests'
        base.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=base) as tmp:
            target = Path(tmp)
            shutil.copyfile(ROOT / 'rootfs/overlays/alasaos_gui.py', target / 'alasaos_gui.py')
            (target / 'alasaos_control.py').write_text('def install(): pass\n')
            (target / 'alasaos_u2.py').write_text('def install(): pass\n')
            (target / 'alasaos_notify.py').write_text('def install(): pass\n')
            (target / 'PIL.py').write_text('class UnidentifiedImageError(Exception): pass\n')
            (target / 'adbutils.py').write_text('from PIL import UnidentifiedImageError\n')
            utils = target / 'module/webui'
            utils.mkdir(parents=True)
            (utils / 'utils.py').write_text(
                'class TaskHandler:\n'
                ' _thread = None\n _alive = True\n'
                ' def remove_pending_task(self): self.cleared = True\n'
                ' def stop(self): self._thread.join()\n'
                'class Icon:\n STOP = "fork-icon"\n')
            (target / 'gui.py').write_text(
                'import sys\nfrom types import ModuleType\n'
                'sys.modules["PIL"] = ModuleType("PIL")\n'
                'import adbutils\n'
                'assert issubclass(adbutils.UnidentifiedImageError, Exception)\n'
                'from module.webui.utils import TaskHandler, Icon\n'
                'handler = TaskHandler(); handler.stop()\n'
                'assert handler.cleared and not handler._alive\n'
                'assert Icon.STOP == "fork-icon"\n'
                'assert __name__ == "__main__"\n'
                'assert sys.argv[1:] == ["--port", "22268"]\n'
                'print("UPSTREAM_MAIN_OK")\n')
            env = dict(os.environ, PYTHONDONTWRITEBYTECODE='1')
            direct = subprocess.run([sys.executable, str(target / 'gui.py'), '--port', '22268'],
                                    env=env, capture_output=True, text=True, timeout=10)
            self.assertNotEqual(direct.returncode, 0)
            self.assertIn('UnidentifiedImageError', direct.stderr)
            wrapped = subprocess.run([sys.executable, str(target / 'alasaos_gui.py'), '--port', '22268'],
                                     env=env, capture_output=True, text=True, timeout=10)
            self.assertEqual(wrapped.returncode, 0, wrapped.stderr)
            self.assertIn('UPSTREAM_MAIN_OK', wrapped.stdout)

    def test_spawn_child_preloads_adbutils_and_installs_hooks(self):
        base = ROOT / '.tmp/gui-bootstrap-tests'
        base.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=base) as tmp:
            target = Path(tmp)
            shutil.copyfile(ROOT / 'rootfs/overlays/alasaos_gui.py', target / 'alasaos_gui.py')
            (target / 'alasaos_control.py').write_text(
                'import os\n'
                'INSTALLED = False\n'
                'def install():\n'
                ' global INSTALLED\n'
                ' INSTALLED = True\n'
                ' os.environ["TEST_CONTROL_PID"] = str(os.getpid())\n')
            (target / 'alasaos_u2.py').write_text(
                'import os\n'
                'def install(): os.environ["TEST_U2_PID"] = str(os.getpid())\n')
            (target / 'alasaos_notify.py').write_text(
                'import os\n'
                'def install(): os.environ["TEST_NOTIFY_PID"] = str(os.getpid())\n')
            (target / 'PIL.py').write_text('class UnidentifiedImageError(Exception): pass\n')
            (target / 'adbutils.py').write_text('from PIL import UnidentifiedImageError\n')
            utils = target / 'module/webui'
            utils.mkdir(parents=True)
            (utils / 'utils.py').write_text(
                'class TaskHandler:\n'
                ' _thread = None\n _alive = True\n'
                ' def remove_pending_task(self): self.cleared = True\n'
                ' def stop(self): self._thread.join()\n'
                'class Icon:\n STOP = "spawn-icon"\n')
            (target / 'gui.py').write_text(
                'import multiprocessing, os, sys\n'
                'from types import ModuleType\n'
                'def worker(ev):\n'
                ' sys.modules["PIL"] = ModuleType("PIL")\n'
                ' import adbutils\n'
                ' assert issubclass(adbutils.UnidentifiedImageError, Exception)\n'
                ' from module.webui.utils import TaskHandler, Icon\n'
                ' handler = TaskHandler(); handler.stop()\n'
                ' assert handler.cleared and not handler._alive\n'
                ' assert Icon.STOP == "spawn-icon"\n'
                ' pid = str(os.getpid())\n'
                ' assert os.environ.get("TEST_CONTROL_PID") == pid\n'
                ' assert os.environ.get("TEST_U2_PID") == pid\n'
                ' assert os.environ.get("TEST_NOTIFY_PID") == pid\n'
                ' assert sys.argv[1:] == ["--port", "22268"]\n'
                ' ev.set()\n'
                'if __name__ == "__main__":\n'
                ' ctx = multiprocessing.get_context("spawn")\n'
                ' ev = ctx.Event()\n'
                ' p = ctx.Process(target=worker, args=(ev,))\n'
                ' p.start()\n'
                ' p.join(timeout=10)\n'
                ' assert p.exitcode == 0 and ev.is_set(), f"exitcode={p.exitcode} set={ev.is_set()}"\n'
                ' print("SPAWN_CHILD_OK")\n')
            env = dict(os.environ, PYTHONDONTWRITEBYTECODE='1')
            direct = subprocess.run([sys.executable, str(target / 'gui.py'), '--port', '22268'],
                                    cwd=str(target), env=env, capture_output=True, text=True, timeout=15)
            self.assertNotEqual(direct.returncode, 0)
            self.assertIn('UnidentifiedImageError', direct.stderr)
            wrapped = subprocess.run([sys.executable, str(target / 'alasaos_gui.py'), '--port', '22268'],
                                     cwd=str(target), env=env, capture_output=True, text=True, timeout=15)
            self.assertEqual(wrapped.returncode, 0, wrapped.stderr)
            self.assertIn('SPAWN_CHILD_OK', wrapped.stdout)

    def test_bootstrap_strips_fake_pil_installed_during_spawn_unpickle(self):
        base = ROOT / '.tmp/gui-bootstrap-tests'
        base.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=base) as tmp:
            target = Path(tmp)
            shutil.copyfile(ROOT / 'rootfs/overlays/alasaos_gui.py', target / 'alasaos_gui.py')
            (target / 'alasaos_control.py').write_text('def install(): pass\n')
            (target / 'alasaos_u2.py').write_text('def install(): pass\n')
            (target / 'alasaos_notify.py').write_text('def install(): pass\n')
            (target / 'PIL.py').write_text('class UnidentifiedImageError(Exception): pass\n')
            (target / 'adbutils.py').write_text('from PIL import UnidentifiedImageError\n')
            utils = target / 'module/webui'
            utils.mkdir(parents=True)
            (utils / 'utils.py').write_text(
                'class TaskHandler:\n'
                ' _thread = None\n _alive = True\n'
                ' def remove_pending_task(self): pass\n'
                ' def stop(self): pass\n')
            env = dict(os.environ, PYTHONDONTWRITEBYTECODE='1')
            script = (
                'import sys; from types import ModuleType; '
                f'sys.path.insert(0, {str(target)!r}); '
                'sys.modules["PIL"] = ModuleType("PIL"); '
                'sys.modules["PIL.Image"] = ModuleType("PIL.Image"); '
                'import alasaos_gui; alasaos_gui.bootstrap(); '
                'import adbutils; assert issubclass(adbutils.UnidentifiedImageError, Exception); '
                'print("FAKE_PIL_STRIPPED_OK")'
            )
            res = subprocess.run([sys.executable, '-c', script],
                                 cwd=str(target), env=env, capture_output=True, text=True, timeout=15)
            self.assertEqual(res.returncode, 0, res.stderr)
            self.assertIn('FAKE_PIL_STRIPPED_OK', res.stdout)

    def test_manual_stop_sigkill_does_not_report_startup_error(self):
        import importlib.util
        spec = importlib.util.spec_from_file_location(
            'alasaos_control_under_test', ROOT / 'rootfs/overlays/alasaos_control.py')
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)

        class FakeProc:
            pid = 4242
            exitcode = None

        class FakeManager:
            def __init__(self, name):
                self.config_name = name
                self.alive = False
                self.state = 2
                self.renderables = []
                self._process = FakeProc()

            def start(self, func=None, ev=None):
                self.alive = True
                self.state = 1
                self._process.exitcode = None

            def stop(self):
                self.alive = False
                self.state = 2
                self._process.exitcode = -9

        class FakeManagers:
            def __init__(self):
                self.mgr = FakeManager('alas')

            def running_instances(self):
                return [self.mgr] if self.mgr.alive else []

            def get_manager(self, name):
                return self.mgr

        class FakeState:
            theme = 'dark'

        base = ROOT / '.tmp/gui-bootstrap-tests'
        base.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=base) as tmp:
            cfg = Path(tmp) / 'config'
            cfg.mkdir()
            (cfg / 'alas.json').write_text('{}', encoding='utf-8')
            old_cwd = os.getcwd()
            os.chdir(tmp)
            try:
                control = mod.Control(FakeManagers(), FakeState(), lambda: None)
                control.start('alas')
                stopped = control.stop()
                self.assertFalse(stopped['runner_alive'])
                self.assertIsNone(stopped['last_error'])
                self.assertNotEqual(stopped['runner_state'], 3)

                # Unexpected crash (without manual stop) still surfaces failure
                control.start('alas')
                mgr = control.managers.mgr
                mgr.alive = False
                mgr.state = 2
                mgr._process.exitcode = -9
                crashed = control.status()
                self.assertEqual(crashed['runner_state'], 3)
                self.assertIn('-9', crashed['last_error'])
            finally:
                os.chdir(old_cwd)

    def test_config_updater_hooks_restore_empty_serial_and_preserve_methods(self):
        import importlib.util
        import types

        written = []
        fake_cu_mod = types.ModuleType('module.config.config_updater')

        class FakeConfigUpdater:
            @staticmethod
            def write_file(config_name, data, mod_name='alas'):
                written.append((config_name, data, mod_name))

            def config_update(self, old, is_template=False):
                return old

            def save_callback(self, key, value):
                if False:
                    yield None

        fake_cu_mod.ConfigUpdater = FakeConfigUpdater
        fake_pkg = types.ModuleType('module')
        fake_cfg_pkg = types.ModuleType('module.config')
        saved_modules = {
            k: sys.modules.get(k)
            for k in ('module', 'module.config', 'module.config.config_updater')
        }
        sys.modules['module'] = fake_pkg
        sys.modules['module.config'] = fake_cfg_pkg
        sys.modules['module.config.config_updater'] = fake_cu_mod
        try:
            spec = importlib.util.spec_from_file_location(
                'alasaos_control_cfg_test', ROOT / 'rootfs/overlays/alasaos_control.py')
            mod = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(mod)
            mod.install_config_writer()
            # Idempotent second call
            mod.install_config_writer()

            updater = FakeConfigUpdater()
            # write_file restores empty / whitespace-only Serial, preserves custom Serial
            FakeConfigUpdater.write_file('alas', {'Alas': {'Emulator': {'Serial': '   '}}})
            FakeConfigUpdater.write_file('alas', {'Alas': {'Emulator': {'Serial': ''}}})
            FakeConfigUpdater.write_file('alas', {'Alas': {'Emulator': {'Serial': 'alasaos-custom'}}})
            self.assertEqual(written[0][1]['Alas']['Emulator']['Serial'], 'alasaos')
            self.assertEqual(written[1][1]['Alas']['Emulator']['Serial'], 'alasaos')
            self.assertEqual(written[2][1]['Alas']['Emulator']['Serial'], 'alasaos-custom')

            # Clearing the serial must not reset either selected method.
            updated = updater.config_update({
                'Alas': {'Emulator': {
                    'Serial': '',
                    'ScreenshotMethod': 'auto',
                    'ControlMethod': 'MaaTouch',
                }}
            })
            self.assertEqual(updated['Alas']['Emulator']['Serial'], 'alasaos')
            self.assertEqual(updated['Alas']['Emulator']['ScreenshotMethod'], 'auto')
            self.assertEqual(updated['Alas']['Emulator']['ControlMethod'], 'MaaTouch')

            custom = {
                'Serial': '127.0.0.1:5666',
                'ScreenshotMethod': 'DroidCast_raw',
                'ControlMethod': 'ADB',
            }
            for key, value in custom.items():
                self.assertEqual(list(updater.save_callback(f'Alas.Emulator.{key}', value)), [])
            FakeConfigUpdater.write_file('alas', {'Alas': {'Emulator': custom.copy()}})
            self.assertEqual(written[-1][1]['Alas']['Emulator'], custom)
            reloaded = updater.config_update(written[-1][1])
            self.assertEqual(reloaded['Alas']['Emulator'], custom)

            # save_callback yields alasaos when Serial is cleared or whitespace
            self.assertEqual(
                list(updater.save_callback('Alas.Emulator.Serial', '  ')),
                [('Alas.Emulator.Serial', 'alasaos')],
            )
            self.assertEqual(
                list(updater.save_callback('Alas.Emulator.Serial', 'alasaos-2')),
                [],
            )
        finally:
            for k, v in saved_modules.items():
                if v is None:
                    sys.modules.pop(k, None)
                else:
                    sys.modules[k] = v

    @staticmethod
    def load_wrapper():
        import importlib.util
        import types

        saved_fcntl = sys.modules.get('fcntl')
        if saved_fcntl is None:
            sys.modules['fcntl'] = types.ModuleType('fcntl')
        try:
            spec = importlib.util.spec_from_file_location(
                'wrapper_trim_test', ROOT / 'rootfs/overlays/wrapper.py')
            mod = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(mod)
        finally:
            if saved_fcntl is None:
                sys.modules.pop('fcntl', None)
            else:
                sys.modules['fcntl'] = saved_fcntl

        return mod

    def test_adb_is_lazy_and_cleanup_only_targets_the_private_server(self):
        mod = self.load_wrapper()
        with patch.object(mod.os, 'access', return_value=True), \
                patch.object(mod.subprocess, 'run') as run, \
                patch.object(mod.os.path, 'isfile', return_value=False) as exists, \
                patch.object(mod.os, 'unlink') as unlink:
            mod._gui_environment()
            mod._stop_adb()
            run.assert_not_called()
            env = mod._gui_environment()
            port = env['ANDROID_ADB_SERVER_PORT']
            self.assertGreater(int(port), 0)
            self.assertEqual(env['ADBUTILS_ADB_PATH'], '/usr/bin/adb')
            self.assertEqual(env['ADB_LOCAL_TRANSPORT_MAX_PORT'], '0')
            exists.return_value = True
            mod._stop_adb()
            mod._stop_adb()
            run.assert_called_once()
            self.assertEqual(run.call_args.args[0], ['/usr/bin/adb', '-P', port, 'kill-server'])
            unlink.assert_called_once_with(env['ANDROID_ADB_LOG_PATH'])

    def test_legacy_rootfs_does_not_override_environment(self):
        mod = self.load_wrapper()
        with patch.object(mod.os, 'access', return_value=False):
            self.assertEqual(mod._gui_environment(), os.environ.copy())
            self.assertIsNone(mod._adb_port)

    def test_wrapper_trim_gui_out_truncates_on_utf8_line_boundary(self):
        mod = self.load_wrapper()
        base = ROOT / '.tmp/gui-bootstrap-tests'
        base.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=base) as tmp:
            p = Path(tmp) / 'gui.out'
            line = 'INFO 中文日志行 0123456789abcdef\n'
            p.write_text(line * 400, encoding='utf-8')
            # Under limit -> unchanged
            self.assertFalse(mod._trim_gui_out(str(p), max_bytes=1024 * 1024, keep_bytes=512 * 1024))
            # Over limit -> truncated to tail aligned on newline with valid UTF-8
            self.assertTrue(mod._trim_gui_out(str(p), max_bytes=4096, keep_bytes=1024))
            text = p.read_text(encoding='utf-8')
            lines = text.splitlines()
            self.assertTrue(lines[0].startswith('[wrapper] truncated gui.out'))
            self.assertEqual(lines[1], line.strip())
            self.assertEqual(lines[-1], line.strip())
            self.assertLessEqual(p.stat().st_size, 1024 + len(lines[0].encode('utf-8')) + 1)


if __name__ == '__main__':
    unittest.main()
