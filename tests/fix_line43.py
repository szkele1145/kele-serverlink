import io
p = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink\command\CommandSystem.java"
lines = io.open(p, encoding="utf-8").read().splitlines()
lines[42] = "    /** 等待二次确认的安装请求（群号）；防止别的群抢先确认。 */"
io.open(p, "w", encoding="utf-8", newline="\n").write("\n".join(lines))
print("fixed line 43")
