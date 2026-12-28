#!/usr/bin/env python3
# =============================================================================
# AlasAos · args 现场再生（proot 内由 App 侧 ProotHost 每次启动拉起）
#
# 为什么存在：module/config/argument/{args.json,argument.yaml} 曾是整文件补丁，
# cp -rf 重放把活动列表冻回烘焙日（「星光之城」案，与 base.py 冻结同源同病）。
# 现这两个文件不再补丁化——上游 git 跟踪它们，热更新自动带新；本脚本每次启动
# 现场跑 ALAS 完整生成链（活动列表随 campaign/Readme.md 走），再补回 AlasAos 桥选项。
#
# 步骤：
#   1) python -m module.config.config_updater  → menu/args/config_generated/i18n/template
#   2) args.json: Alas.Emulator.Serial 默认值设 'alasaos'，
#      ScreenshotMethod / ControlMethod 在上游选项前补 'alasaos' 并设为默认
#   3) config/template.json: 同上三项默认值设 'alasaos'
#   4) module/config/i18n/*.json: 更新 Serial/ScreenshotMethod/ControlMethod 文案与显示名，
#      清空 ScreenshotDedithering.help（「在手机上运行时开启」提示不再适用）
#
# 本脚本可重复执行不会产生重复项；生成失败时返回 1，App 会记警告并继续启动。
# 改写后的配置和多语言文件会被下次热更新（git reset --hard）覆盖，每次启动都会重新应用。
# =============================================================================
import json
import os
import subprocess
import sys
import time

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))  # seeds/ 的上级 = /opt/alas

ALASAOS_OPTION_ARGS = [
    ('Alas', 'Emulator', 'ScreenshotMethod'),
    ('Alas', 'Emulator', 'ControlMethod'),
]
ALASAOS_VALUE = 'alasaos'
GENERATE_TIMEOUT_SEC = 600

I18N_OVERRIDES = {
    'zh-CN': {
        'display': 'ALAS-AOS 桥',
        'serial_help': 'ALAS-AOS 环境下默认填写 "alasaos"，用于连接 AOS 桥接服务。一般无需修改；若清空内容将自动恢复为 "alasaos"。',
        'screenshot_help': '默认使用「ALAS-AOS 桥」截取虚拟屏画面。连接虚拟机时，在 Serial 中填写 ADB 地址（IP:端口），再选择 ADB 截图。当前环境不支持 scrcpy 和桌面模拟器专用截图方案。',
        'control_help': '默认使用「ALAS-AOS 桥」控制虚拟屏。通过 ADB 连接虚拟机时，可选择 ADB 控制。其他方案需目标设备支持。',
    },
    'zh-TW': {
        'display': 'ALAS-AOS 橋',
        'serial_help': 'ALAS-AOS 環境下預設填寫 "alasaos"，用於連接 AOS 橋接服務。一般無需修改；若清空內容將自動恢復為 "alasaos"。',
        'screenshot_help': '預設使用「ALAS-AOS 橋」擷取虛擬螢幕畫面。連線至虛擬機時，在 Serial 中輸入 ADB 位址（IP:連接埠），再選擇 ADB 截圖。目前環境不支援 scrcpy 和桌面模擬器專用截圖方案。',
        'control_help': '預設使用「ALAS-AOS 橋」控制虛擬螢幕。透過 ADB 連線至虛擬機時，可選擇 ADB 控制。其他方案需目標裝置支援。',
    },
    'en-US': {
        'display': 'ALAS-AOS Bridge',
        'serial_help': 'Defaults to "alasaos" on ALAS-AOS to connect through the AOS bridge. Usually no change is needed; clearing the field automatically restores "alasaos".',
        'screenshot_help': 'ALAS-AOS Bridge captures the virtual display by default. For a virtual machine, enter its ADB address (IP:port) in Serial and select ADB. This runtime does not support scrcpy or capture methods specific to desktop emulators.',
        'control_help': 'ALAS-AOS Bridge controls the virtual display by default. For a virtual machine connected over ADB, select ADB for input. Other methods depend on device support.',
    },
    'ja-JP': {
        'display': 'ALAS-AOS Bridge',
        'serial_help': 'ALAS-AOS 環境ではデフォルトで "alasaos" が設定され、AOS ブリッジ経由で接続します。通常は変更不要です。空欄にすると自動的に "alasaos" に戻ります。',
        'screenshot_help': '既定では「ALAS-AOS Bridge」で仮想ディスプレイの画面を取得します。仮想マシンに接続する場合は、Serial に ADB アドレス（IP:ポート）を入力し、ADB を選択してください。この環境では scrcpy と PC エミュレーター専用の画面取得方式は使えません。',
        'control_help': '既定では「ALAS-AOS Bridge」で仮想ディスプレイを操作します。ADB で仮想マシンに接続する場合は、操作方式に ADB を選択できます。その他の方式は接続先の端末によって異なります。',
    },
}


def _load_json(path):
    with open(path, encoding='utf-8') as f:
        return json.load(f)


def _dump_json(path, data):
    with open(path, 'w', encoding='utf-8', newline='\n') as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
        f.write('\n')


def patch_emulator_metadata(base_dir):
    args_path = os.path.join(base_dir, 'module', 'config', 'argument', 'args.json')
    template_path = os.path.join(base_dir, 'config', 'template.json')
    i18n_dir = os.path.join(base_dir, 'module', 'config', 'i18n')

    # 1) args.json: 默认使用 AOS 桥，保留上游生成的截图和控制方案
    args = _load_json(args_path)
    patched = []
    emu = args.get('Alas', {}).get('Emulator')
    if isinstance(emu, dict):
        serial_node = emu.get('Serial')
        if isinstance(serial_node, dict) and serial_node.get('value') != ALASAOS_VALUE:
            serial_node['value'] = ALASAOS_VALUE
            patched.append('Alas.Emulator.Serial')
        for task, group, arg in ALASAOS_OPTION_ARGS:
            node = args.get(task, {}).get(group, {}).get(arg)
            if not isinstance(node, dict):
                print(f'regen_args: WARN {task}.{group}.{arg} missing in args.json', flush=True)
                continue
            changed = False
            options = node.get('option') or []
            bridge_first = [ALASAOS_VALUE] + [opt for opt in options if opt != ALASAOS_VALUE]
            if options != bridge_first:
                node['option'] = bridge_first
                changed = True
            if node.get('value') != ALASAOS_VALUE:
                node['value'] = ALASAOS_VALUE
                changed = True
            if changed:
                patched.append(f'{task}.{group}.{arg}')
    else:
        print('regen_args: WARN Alas.Emulator missing in args.json', flush=True)
    if patched:
        _dump_json(args_path, args)

    # 2) config/template.json（若存在）：同步默认值到新建配置模板
    template_patched = False
    if os.path.isfile(template_path):
        try:
            tmpl = _load_json(template_path)
            tmpl_emu = tmpl.get('Alas', {}).get('Emulator')
            if isinstance(tmpl_emu, dict):
                for key in ('Serial', 'ScreenshotMethod', 'ControlMethod'):
                    if tmpl_emu.get(key) != ALASAOS_VALUE:
                        tmpl_emu[key] = ALASAOS_VALUE
                        template_patched = True
                if template_patched:
                    _dump_json(template_path, tmpl)
        except OSError as e:
            print(f'regen_args: WARN template patch skipped: {e}', flush=True)

    # 3) module/config/i18n/*.json：更新显示名、AOS 专属说明并清空去抖提示
    i18n_patched = []
    if os.path.isdir(i18n_dir):
        for fname in sorted(os.listdir(i18n_dir)):
            if not fname.endswith('.json'):
                continue
            locale = fname[:-5]
            texts = I18N_OVERRIDES.get(locale, I18N_OVERRIDES['en-US'])
            fpath = os.path.join(i18n_dir, fname)
            try:
                data = _load_json(fpath)
                emu_i18n = data.get('Emulator')
                if not isinstance(emu_i18n, dict):
                    continue
                changed = False

                serial_i18n = emu_i18n.get('Serial')
                if isinstance(serial_i18n, dict) and serial_i18n.get('help') != texts['serial_help']:
                    serial_i18n['help'] = texts['serial_help']
                    changed = True

                for arg, help_key in (
                    ('ScreenshotMethod', 'screenshot_help'),
                    ('ControlMethod', 'control_help'),
                ):
                    node = emu_i18n.get(arg)
                    if not isinstance(node, dict):
                        continue
                    if node.get(ALASAOS_VALUE) != texts['display']:
                        node[ALASAOS_VALUE] = texts['display']
                        changed = True
                    if node.get('help') != texts[help_key]:
                        node['help'] = texts[help_key]
                        changed = True

                dedither_i18n = emu_i18n.get('ScreenshotDedithering')
                if isinstance(dedither_i18n, dict) and dedither_i18n.get('help') != '':
                    dedither_i18n['help'] = ''
                    changed = True

                if changed:
                    _dump_json(fpath, data)
                    i18n_patched.append(locale)
            except OSError as e:
                print(f'regen_args: WARN i18n patch skipped for {fname}: {e}', flush=True)

    return patched, template_patched, i18n_patched


def main():
    t0 = time.time()

    # 1) ALAS 完整生成链（其 __main__ 自己 chdir 到 alas 根；仍显式给 cwd 双保险）
    # 必须用 -m 模块方式跑：直接传脚本路径时 sys.path[0]=module/config/，
    # `from deploy.utils import ...` 会 ModuleNotFoundError；-m 让 sys.path[0]=cwd=/opt/alas
    r = subprocess.run(
        [sys.executable, '-m', 'module.config.config_updater'],
        cwd=BASE,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        timeout=GENERATE_TIMEOUT_SEC,
    )
    out = r.stdout.decode('utf-8', errors='replace')
    if r.returncode != 0:
        print(f'regen_args: generator exit={r.returncode}\n{out[-3000:]}', file=sys.stderr)
        return 1
    for line in out.strip().splitlines()[-3:]:
        print(f'regen_args| {line}', flush=True)

    patched, template_patched, i18n_patched = patch_emulator_metadata(BASE)

    print(f'regen_args: done in {time.time() - t0:.1f}s '
          f'options_patched={patched or "already"} '
          f'template_patched={template_patched} '
          f'i18n_patched={i18n_patched or "already"}', flush=True)
    return 0


if __name__ == '__main__':
    sys.exit(main())
