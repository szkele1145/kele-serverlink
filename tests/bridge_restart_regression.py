"""使用本机 MCDR API 和真实文件桥；模拟管理器发出关服日志，不操作真实服。"""
from pathlib import Path
from types import SimpleNamespace
from tempfile import TemporaryDirectory
from unittest.mock import patch
import importlib.util,sys,time,zipfile

base=Path(__file__).resolve().parents[1]
source=base/'tools/mcdr-updater/kele_mod_updater.py'
spec=importlib.util.spec_from_file_location('kele_mod_updater',source)
plugin=importlib.util.module_from_spec(spec)
sys.modules[spec.name]=plugin
spec.loader.exec_module(plugin)
class EndPoll(BaseException): pass
class FakeSource:
    def __init__(self,server,token): self.token=token
    def reply(self,text): plugin._capture['lines'].append(text)

def run(cmd,fail=False):
    calls=[]
    def execute(command,src):
        calls.append(command)
        plugin.on_info(server,SimpleNamespace(content='[Server] stop-error-sentinel',is_user=False))
        if fail: raise RuntimeError('direct-failure-sentinel')
        src.reply('direct-reply-sentinel')
    server=SimpleNamespace(_mcdr_server=SimpleNamespace(command_manager=SimpleNamespace(execute_command=execute)))
    token=str(int(time.time()*1000))+'-sample'
    plugin._write({'request':{'cmd':cmd,'token':token,'group':'QQ:42'}})
    def sleep(duration):
        if duration!=0.8:raise EndPoll()
    with patch.object(plugin,'BridgeSource',FakeSource),patch.object(plugin.time,'sleep',sleep):
        try:plugin.worker(server)
        except EndPoll:pass
    state=plugin._read()
    assert calls==[cmd] and not state.get('request'),(calls,state)
    assert all(x['group']=='QQ:42' and x['token']==token for x in state['replies'])
    result='\n'.join(x['text'] for x in state['replies'])
    assert ('direct-failure-sentinel' if fail else 'direct-reply-sentinel') in result,result
    assert ('stop-error-sentinel' in result)==(cmd=='!!qb list'),result
    print('PASS',cmd,'exception' if fail else 'normal')
with TemporaryDirectory() as tmp:
    plugin.BRIDGE=str(Path(tmp)/'bridge.json')
    for cmd in ('!!MCDR server restart','!!mcdr  server  stop','!!qb list'): run(cmd)
    run('!!MCDR server restart',True)
    for file in [source.with_name('kele_mod_updater-v'+plugin.VERSION+'.mcdr')]+[base/src/'src/main/resources/keleserverlink/internal/kele_mod_updater.mcdr' for src in ('common','common26')]:
        with zipfile.ZipFile(file) as z: assert z.read(source.name)==source.read_bytes()
        print('PASS package',file.relative_to(base))
