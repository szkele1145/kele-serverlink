# -*- coding: utf-8 -*-
"""MCDR 插件的自动检测逻辑离线自测。

验证：
1. MC 版本检测（server_information + jar 名回退）
2. 加载器检测（neoforge / forge / fabric）
3. 资产匹配模式生成
4. 资产文件名拼接
"""
import os
import sys
import tempfile
import types

# 插件依赖 mcdreforged（未安装）→ 造个假的 module 让 import 通过
fake = types.ModuleType("mcdreforged")
api = types.ModuleType("mcdreforged.api")
alli = types.ModuleType("mcdreforged.api.all")


class PluginServerInterface:
    pass


class PluginCommandSource:
    def __init__(self, server):
        pass


alli.PluginServerInterface = PluginServerInterface
alli.PluginCommandSource = PluginCommandSource
sys.modules["mcdreforged"] = fake
sys.modules["mcdreforged.api"] = api
sys.modules["mcdreforged.api.all"] = alli

PLUGIN = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                      'tools', 'mcdr-updater', 'kele_mod_updater.py')
spec = types.ModuleType("kele_mod_updater")
spec.__file__ = PLUGIN
with open(PLUGIN, encoding="utf-8") as f:
    code = f.read()
exec(compile(code, PLUGIN, "exec"), spec.__dict__)

failures = []


def check(name, expected, actual):
    if expected == actual:
        print(f"PASS  {name} -> {actual}")
    else:
        failures.append(name)
        print(f"FAIL  {name}: expected={expected!r} actual={actual!r}")


class FakeServer:
    """假的 PluginServerInterface。"""

    def __init__(self, workdir, version=None, logger=None):
        self.workdir = workdir
        self.version = version
        self.logger = logger or types.SimpleNamespace(
            info=lambda *a: None, warning=lambda *a: None, error=lambda *a: None)

    def get_server_information(self):
        v = self.version
        return types.SimpleNamespace(version=v)

    def get_mcdr_config(self):
        return {"working_directory": self.workdir}


# ---- 1. MC 版本检测 ----
with tempfile.TemporaryDirectory() as d:
    srv = FakeServer(d, version="1.21.1")
    check("MC 版本（server_information）", "1.21.1",
          spec.detect_minecraft_version(srv))

with tempfile.TemporaryDirectory() as d:
    open(os.path.join(d, "forge-1.20.1-47.2.0-universal.jar"), "w").close()
    srv = FakeServer(d, version=None)
    check("MC 版本（回退：目录里 jar）", "1.20.1",
          spec.detect_minecraft_version(srv))

with tempfile.TemporaryDirectory() as d:
    srv = FakeServer(d, version="26.4")
    check("MC 版本（26.x）", "26.4", spec.detect_minecraft_version(srv))

# ---- 2. 加载器检测 ----
with tempfile.TemporaryDirectory() as d:
    open(os.path.join(d, "neoforge-21.1.100-universal.jar"), "w").close()
    check("加载器（neoforge）", "neoforge", spec.detect_loader(FakeServer(d)))

with tempfile.TemporaryDirectory() as d:
    open(os.path.join(d, "forge-1.20.1-47.2.0-universal.jar"), "w").close()
    check("加载器（forge）", "forge", spec.detect_loader(FakeServer(d)))

with tempfile.TemporaryDirectory() as d:
    open(os.path.join(d, "fabric-server-launch-1.20.1.jar"), "w").close()
    check("加载器（fabric）", "fabric", spec.detect_loader(FakeServer(d)))

with tempfile.TemporaryDirectory() as d:
    os.makedirs(os.path.join(d, "mods"))
    open(os.path.join(d, "mods", "neoforge-21.1.100-universal.jar"), "w").close()
    check("加载器（mods 目录里找）", "neoforge", spec.detect_loader(FakeServer(d)))

# ---- 3. 资产匹配模式 ----
import re
for loader in ('fabric', 'neoforge', 'forge'):
    pattern = spec.asset_pattern_for(loader)
    for other in ('fabric', 'neoforge', 'forge'):
        check(f'pattern {loader} vs {other}', loader == other,
              bool(re.search(pattern, f'keleserverlink-1.20.1-{other}-1.1.0-beta3.jar')))
# pattern 必须能匹配到正确的资产名、且不匹配别的加载器
rx = re.compile(spec.asset_pattern_for("fabric"))
check("pattern fabric 匹配 26.4 fabric", True,
      bool(rx.search("keleserverlink-26.4-fabric-1.0.4.jar")))
check("pattern fabric 不匹配 neoforge", False,
      bool(rx.search("keleserverlink-1.21.1-neoforge-1.0.4.jar")))
rx2 = re.compile(spec.asset_pattern_for("neoforge"))
check("pattern neoforge 匹配 1.21.1", True,
      bool(rx2.search("keleserverlink-1.21.1-neoforge-1.0.4.jar")))
check("pattern neoforge 不匹配 fabric", False,
      bool(rx2.search("keleserverlink-26.4-fabric-1.0.4.jar")))

# ---- 4. 资产文件名拼接 ----
check("asset name fabric 26.4", "keleserverlink-26.4-fabric-1.0.4.jar",
      spec.asset_name_for("26.4", "fabric", "v1.0.4"))
check("asset name neoforge 1.21.1", "keleserverlink-1.21.1-neoforge-1.0.4.jar",
      spec.asset_name_for("1.21.1", "neoforge", "v1.0.4"))

# ---- 5. resolve_runtime_config 端到端 ----
with tempfile.TemporaryDirectory() as d:
    open(os.path.join(d, "neoforge-21.1.100-universal.jar"), "w").close()
    srv = FakeServer(d, version="1.21.1")
    cfg = dict(spec.DEFAULT_CONFIG)
    cfg = spec.resolve_runtime_config(srv, cfg)
    check("resolve mc_version", "1.21.1", cfg["minecraft_version"])
    check("resolve loader", "neoforge", cfg["loader"])
    pattern = re.compile(cfg["asset_pattern"])
    check("resolve pattern", True, bool(pattern.search("keleserverlink-1.21.1-neoforge-1.1.0-beta3.jar")))
    check("resolve pattern wrong game", False, bool(pattern.search("keleserverlink-1.20.1-neoforge-1.1.0-beta3.jar")))

with tempfile.TemporaryDirectory() as d:
    open(os.path.join(d, "fabric-server-launch-26.4.jar"), "w").close()
    srv = FakeServer(d, version="26.4")
    cfg = dict(spec.DEFAULT_CONFIG)
    cfg = spec.resolve_runtime_config(srv, cfg)
    check("resolve fabric mc_version", "26.4", cfg["minecraft_version"])
    check("resolve fabric loader", "fabric", cfg["loader"])
    pattern = re.compile(cfg["asset_pattern"])
    check("resolve fabric pattern", True, bool(pattern.search("keleserverlink-26.4-fabric-1.1.0-beta3.jar")))
    check("resolve fabric pattern wrong game", False, bool(pattern.search("keleserverlink-26.3-fabric-1.1.0-beta3.jar")))

# 手动指定时不应被检测覆盖
with tempfile.TemporaryDirectory() as d:
    srv = FakeServer(d, version="1.21.1")
    cfg = dict(spec.DEFAULT_CONFIG)
    cfg["minecraft_version"] = "26.4"
    cfg["loader"] = "fabric"
    cfg = spec.resolve_runtime_config(srv, cfg)
    check("手动指定 mc 不被覆盖", "26.4", cfg["minecraft_version"])
    check("手动指定 loader 不被覆盖", "fabric", cfg["loader"])

print()
if failures:
    print(f"{len(failures)} FAILED: {failures}")
    sys.exit(1)
print("ALL PASS")
