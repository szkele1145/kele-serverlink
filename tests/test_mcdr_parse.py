import sys
sys.path.insert(0, r'C:\Users\一只屑\AppData\Local\Python\pythoncore-3.14-64\Lib\site-packages')

# 直接测 MCDR 的 handler 解析
from mcdreforged.handler.impl.forge_handler import ForgeHandler
h = ForgeHandler()
line = '[13:43:32] [Server thread/INFO]: <KeleBot> !!klsl status'
info = h.parse_server_stdout(line)
print('content:', repr(info.content))
print('player:', repr(info.player))
print('is_player:', info.is_player)
print('is_from_server:', info.is_from_server)
