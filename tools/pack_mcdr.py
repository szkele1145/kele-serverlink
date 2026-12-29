# -*- coding: utf-8 -*-
"""把 MCDR 插件源码打包成 .mcdr（zip：<name>.py + mcdreforged.plugin.json）。

.mcdr 就是 zip，MCDR 按扩展名识别插件包。打包后同步到各模块的资源目录
（jar 内置的 keleserverlink/internal/ 下），用户用 #安装插件 就能拿到。
"""
import json
import os
import shutil
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC_DIR = os.path.join(ROOT, "tools", "mcdr-updater")
PY = os.path.join(SRC_DIR, "kele_mod_updater.py")
JSON = os.path.join(SRC_DIR, "mcdreforged.plugin.json")
with open(JSON, encoding="utf8") as manifest:
    VERSION = json.load(manifest)["version"]
OUT = os.path.join(SRC_DIR, f"kele_mod_updater-v{VERSION}.mcdr")

# 需要同步到的位置（jar 内置资源 + 独立分发）
TARGETS = [
    os.path.join(ROOT, "common", "src", "main", "resources", "keleserverlink", "internal"),
    os.path.join(ROOT, "common26", "src", "main", "resources", "keleserverlink", "internal"),
    os.path.join(ROOT, "mod", "plugins"),
]


def pack():
    tmp = OUT + ".tmp"
    if os.path.exists(tmp):
        os.remove(tmp)
    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as z:
        z.write(PY, "kele_mod_updater.py")
        z.write(JSON, "mcdreforged.plugin.json")
    os.replace(tmp, OUT)
    return os.path.getsize(OUT)


def verify():
    """验证包里确实是最新源码（含自动检测与新版本号）。"""
    with zipfile.ZipFile(OUT) as z:
        names = z.namelist()
        code = z.read("kele_mod_updater.py").decode("utf-8")
    checks = {
        "含 py": "kele_mod_updater.py" in names,
        "含 plugin.json": "mcdreforged.plugin.json" in names,
        "版本一致": f'VERSION = "{VERSION}"' in code,
        "loader auto": '"loader": "auto"' in code,
        "detect_loader": "def detect_loader(" in code,
        "resolve_runtime_config": "def resolve_runtime_config(" in code,
    }
    return checks


def main():
    size = pack()
    print(f"packed: {OUT} ({size} bytes)")
    for d in TARGETS:
        os.makedirs(d, exist_ok=True)
        shutil.copy2(OUT, os.path.join(d, os.path.basename(OUT) if d.endswith("plugins") else "kele_mod_updater.mcdr"))
        print(f"  synced -> {os.path.relpath(d, ROOT)}")
    checks = verify()
    print("verify:")
    ok = True
    for k, v in checks.items():
        print(f"  {'OK  ' if v else 'FAIL'} {k}")
        ok = ok and v
    if not ok:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
