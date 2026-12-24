"""AOS bootstrap for the unmodified upstream GUI.

Some forks import adbutils after the WebUI replaces PIL with a lightweight
placeholder, and may launch the WebUI worker using multiprocessing spawn.
Load adbutils against real Pillow and install AOS hooks in both the parent
and any spawned child processes before running upstream code.
"""
import functools
import importlib
import multiprocessing
import multiprocessing.context
import multiprocessing.process
from pathlib import Path
import runpy
import sys


def _install_task_handler_guard():
    from module.webui.utils import TaskHandler

    if getattr(TaskHandler.stop, '_alasaos_guard', False):
        return

    # Preserve the old AOS guard without freezing the entire upstream utils.py.
    upstream_stop = TaskHandler.stop

    @functools.wraps(upstream_stop)
    def _stop_task_handler(self):
        if self._thread is None:
            self.remove_pending_task()
            self._alive = False
            return
        return upstream_stop(self)

    _stop_task_handler._alasaos_guard = True
    TaskHandler.stop = _stop_task_handler


def _uses_spawn(proc):
    if isinstance(proc, multiprocessing.context.SpawnProcess):
        return True
    return (
        type(proc) is multiprocessing.context.Process
        and multiprocessing.get_start_method(allow_none=True) == 'spawn'
    )


def _run_spawned(target, args, kwargs):
    bootstrap()
    return target(*args, **kwargs)


def install_spawn_hook():
    base_init = multiprocessing.process.BaseProcess.__init__
    if getattr(base_init, '_alasaos_spawn_hook', False):
        return
    # Import through module name so pickle serializes ('alasaos_gui', '_run_spawned')
    # instead of '__main__', which would fail or re-run gui.py in spawned children.
    runner = importlib.import_module('alasaos_gui')._run_spawned

    @functools.wraps(base_init)
    def _init(self, group=None, target=None, name=None, args=(), kwargs={}, *, daemon=None):
        if target is not None and target is not runner and _uses_spawn(self):
            args = (target, tuple(args), dict(kwargs))
            target = runner
            kwargs = {}
        return base_init(
            self,
            group=group,
            target=target,
            name=name,
            args=args,
            kwargs=kwargs,
            daemon=daemon,
        )

    _init._alasaos_spawn_hook = True
    multiprocessing.process.BaseProcess.__init__ = _init


def _clear_fake_pil():
    # Spawn unpickling imports module.webui.app, which replaces PIL with a
    # file-less stub before _run_spawned calls bootstrap(). Strip any stub so
    # adbutils can load real Pillow.
    for name in list(sys.modules):
        if name == 'PIL' or name.startswith('PIL.'):
            if getattr(sys.modules.get(name), '__file__', None) is None:
                sys.modules.pop(name, None)


def bootstrap():
    _clear_fake_pil()
    import adbutils  # noqa: F401 - preload before the WebUI installs its PIL stub

    _install_task_handler_guard()
    from alasaos_notify import install as install_notify
    install_notify()
    from alasaos_u2 import install as install_u2
    install_u2()
    from alasaos_control import install as install_control
    install_control()
    install_spawn_hook()


if __name__ == '__main__':
    bootstrap()
    runpy.run_path(str(Path(__file__).with_name('gui.py')), run_name='__main__')
