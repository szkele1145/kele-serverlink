import tempfile,subprocess,os,sys,time,threading,shutil,re,socket
from pathlib import Path
import atexit

class Rcon:
    """每次命令独立连接：认证与命令各自读满两个包，避免半截会话。"""
    def __init__(self,host,port,password):
        self.host=host;self.port=port;self.password=password
    def _recv(self,sock,n):
        buf=b''
        while len(buf)<n:
            chunk=sock.recv(n-len(buf))
            if not chunk:raise IOError('closed')
            buf+=chunk
        return buf
    def _read(self,sock):
        size=int.from_bytes(self._recv(sock,4),'little')
        return self._recv(sock,size)
    def _write(self,sock,kind,body):
        sock.sendall(kind.to_bytes(4,'little')+len(body).to_bytes(4,'little')+body+b'\x00\x00')
    def send(self,command):
        try:
            with socket.create_connection((self.host,self.port),timeout=8) as sock:
                sock.settimeout(10)
                self._write(sock,3,self.password.encode('utf8'))
                self._read(sock)
                self._read(sock)
                self._write(sock,2,command.encode('utf8'))
                self._read(sock)
                packet=self._read(sock)
                return packet[4:].decode('utf8','replace') if len(packet)>4 else ''
        except Exception:
            return ''

root=Path(__file__).resolve().parents[1]
base=Path(r'C:\gradle-home')
mods=['fabric-1.20.1','mod','fabric-26.1','fabric-26.2','fabric-26.3','fabric-26.4']

def test(m):
    d=Path(tempfile.mkdtemp(prefix='kele-run-'));print(m,d,flush=True)
    # 加载器可能覆盖 JavaExec 的工作目录。只在隔离副本启动，不触碰模块原 run。
    project=d/'project'; module=project/m
    module.mkdir(parents=True)
    for source in (root/m).iterdir():
        if source.is_file() and source.suffix in ('.gradle','.properties','.kts','.toml'): shutil.copy2(source,module/source.name)
    for name in ('src','gradle','libs'):
        if (root/m/name).is_dir():shutil.copytree(root/m/name,module/name,dirs_exist_ok=True)
    # 测试专用本地仓库：从 Gradle 缓存复制少量离线依赖（不进版本库）
    local=project/'localrepo'
    # NeoForge 的 moddev 插件本体（只存在于仓库里）
    if (root/'localrepo').is_dir():
        for f in (root/'localrepo').rglob('*'):
            if f.is_file():
                out=local/f.relative_to(root/'localrepo')
                out.parent.mkdir(parents=True,exist_ok=True)
                if not out.exists(): shutil.copy2(f,out)
    for group,art,ver in [('net.minecrell','terminalconsoleappender','1.3.0'),
                           ('org.jline','jline-reader','3.20.0'),
                           ('org.jline','jline-terminal','3.20.0'),
                           ('org.jline','jline-terminal-jna','3.20.0'),
                           ('org.jline','jline-parent','3.20.0'),
                           ('org.jline','jline-native','3.20.0'),
                           ('org.jline','jline-builtins','3.20.0')]:
        src=base/'caches/modules-2/files-2.1'/group/art/ver
        if not src.is_dir(): continue
        dst=local/Path(*group.split('.'))/art/ver
        dst.mkdir(parents=True,exist_ok=True)
        for f in src.rglob('*'):
            if f.is_file() and f.suffix in ('.jar','.pom','.module'):
                out=dst/f.name
                if not out.exists(): shutil.copy2(f,out)
    shared='common26' if m=='mod' else ('common' if '1.20.1' in m else 'common26')
    shutil.copytree(root/shared/'src',project/shared/'src')
    for extra in ('common','common26'):
        if extra!=shared and (root/extra).is_dir(): shutil.copytree(root/extra/'src',project/extra/'src',dirs_exist_ok=True)
    eula=root/m/'run/eula.txt'
    if not eula.exists(): eula=root/'fabric-26.4/run/eula.txt'
    shutil.copyfile(eula,d/'eula.txt')
    (d/'server.properties').write_text('server-ip=127.0.0.1\nserver-port=0\nenable-rcon=true\nrcon.port=25575\nrcon.password=kelesmoke\nenable-query=false\nview-distance=2\nsimulation-distance=2\nspawn-protection=0\nmax-players=1\n',encoding='ascii')
    cfg=d/'config/keleserverlink';cfg.mkdir(parents=True)
    (cfg/'config.yml').write_text('mcdr:\n  enable: false\nconnector:\n  QQ:\n    enable: false\n  Telegram:\n    enable: false\n  Discord:\n    enable: false\nsystem:\n  self_test:\n    auto: true\n  online_report:\n    name: Smoke\n    enable: true\n',encoding='utf8')
    fallback=module/'run';fallback.mkdir(exist_ok=True)
    for fn in ('server.properties','eula.txt'):shutil.copyfile(d/fn,fallback/fn)
    shutil.copytree(d/'config',fallback/'config')
    rcon=Rcon('127.0.0.1',25575,'kelesmoke')
    modern=m.startswith('fabric-26');forge=m.startswith('forge')
    g=base/('gradle-9.9.0/gradle-9.9.0/bin/gradle.bat' if modern else 'wrapper/dists/gradle-8.11-bin/gradle-8.11/bin/gradle.bat' if forge else 'wrapper/dists/gradle-9.2.1-bin/2t0n5ozlw9xmuyvbp7dnzaxug/gradle-9.2.1/bin/gradle.bat')
    env=dict(os.environ,KELE_SMOKE_DIR=str(d),KELE_LOCAL_REPO=str(project/'localrepo'),GRADLE_OPTS='-Dhttp.proxyHost= -Dhttps.proxyHost= -Dhttp.proxyPort= -Dhttps.proxyPort= ',JAVA_HOME=str(base/('jdk25/jdk-25.0.5.1+2' if modern else 'jdk21')),GRADLE_USER_HOME=str(base))
    task='runServer' if m!='forge-1.20.1' else 'runServer'
    p=subprocess.Popen([str(g),'-p',str(module),'-I',str(root/'tests/isolated.init.gradle'),task,'--offline','--max-workers=1','--console=plain','--no-daemon'],cwd=root,env=env,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.STDOUT)
    ready=threading.Event(); lines=[]
    def collect():
        with (d/'smoke.log').open('wb') as f:
            for line in p.stdout:
                f.write(line); f.flush();lines.append(line)
                if b'Done (' in line: ready.set()
        ready.set()
    reader=threading.Thread(target=collect,daemon=True);reader.start()
    try:
        if ready.wait(240) and any(b'Done (' in x for x in lines) and p.poll() is None:
            for cmd in ['kele test','kele status','kele help','kele reload','kele test','stop']:
                sent = rcon.send(cmd)
                if sent: lines.append(('RCON '+cmd+' -> '+sent).encode('utf8'))
                if not sent:
                    try:
                        p.stdin.write((cmd+'\n').encode());p.stdin.flush()
                    except (BrokenPipeError,OSError):
                        break
                time.sleep(2.0)
        p.wait(timeout=45)
    except (subprocess.TimeoutExpired,OSError):
        if p.poll() is None:subprocess.run(['taskkill','/PID',str(p.pid),'/T','/F']);p.wait()
    reader.join(5);data=b''.join(lines)
    report=None
    for candidate in (cfg/'selftest-latest.txt', fallback/'config/keleserverlink/selftest-latest.txt'):
        if candidate.exists():
            report=candidate.read_text('utf8',errors='replace');break
    stop_marker=(cfg/'online/stopped').exists() or (fallback/'config/keleserverlink/online/stopped').exists()
    ok_report=report is not None and report.count('[OK]')>=7 and '[FAIL]' not in report and '结论' in report
    result=bool(b'Done (' in data and ok_report and stop_marker)
    print(('PASS' if result else 'FAIL'),m,'rc',p.returncode,'ready',bool(b'Done (' in data),
          'reportOK',(report or '').count('[OK]'),'skip',(report or '').count('[SKIP]'),'fails',(report or '').count('[FAIL]'),
          'stop',stop_marker,flush=True)
    if report and '[FAIL]' in report:
        for line in report.splitlines():
            if '[FAIL]' in line:print('   ',line[:200])
    if result: shutil.rmtree(d,ignore_errors=True)
    if not result:
        print('\n'.join(x.decode('utf8','replace')[:240] for x in lines if any(k in x for k in [b'Exception',b'error:',b'failed',b'Could not',b'FAIL',b'EULA',b'not found',b'not resolve',b'Cannot',b'ERROR',b'What went wrong',b'> ']))[-1600:])
    return result
if __name__=='__main__':
    outcomes=[test(m) for m in (sys.argv[1:] or mods)];sys.exit(not all(outcomes))
