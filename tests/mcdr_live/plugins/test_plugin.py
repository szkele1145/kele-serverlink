import os
from mcdreforged.api.all import *
MARK = os.path.join(os.path.dirname(__file__), "hit.txt")
def on_load(server, prev):
    @new_thread("test")
    def _():
        server.register_command(Literal("!!hhh").runs(lambda src: open(MARK, "a").write("HIT by " + type(src).__name__ + "\n")))
    server.logger.info("TESTPLUGIN LOADED")
def on_info(server, info):
    with open(os.path.join(os.path.dirname(__file__), "info.txt"), "a", encoding="utf-8") as f:
        f.write(f"content={info.content!r} player={info.player!r} is_player={info.is_player} src={info.source}\n")
