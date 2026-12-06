# -*- coding: utf-8 -*-
"""修复 D1：Resume 用 lastSeq（消除重复投递）+ D3：4008/4009 先试 Resume。"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
R = r"F:\vibe coding工程\gugubot-qq-ws\mod\src\main\java\com\kele\serverlink"


def edit(path, pairs):
    p = R + "\\" + path
    t = io.open(p, encoding="utf-8").read()
    o = t
    for old, new, why in pairs:
        if old not in t:
            print("  !! MISS:", why)
            continue
        t = t.replace(old, new, 1)
        print("  ok:", why)
    if t != o:
        io.open(p, "w", encoding="utf-8", newline="\n").write(t)


# ---------- D1：sendResume 用 lastSeq ----------
edit(r"ws\QQOfficialWSClient.java", [
    ('''        // Resume 的 seq 取**处理完成**的位点（ackedSeq），不用收到的
        // lastSeq —— 否则处理失败的事件不会被补发，会永久丢失。
        int resumeSeq = ackedSeq == null ? 0 : ackedSeq;''',
     '''        // Resume 的 seq 用**收到的最大序号**（官方语义：seq = 客户端最后
        // 收到的消息序号，服务端补发该序号之后的）。
        //
        // 之前用 ackedSeq（处理完成位点）会出问题：dispatch 队列里还有
        // 「已收到但未处理完」的事件时断线，服务端会从 ackedSeq+1 重发，
        // 这些事件被再投递一次 → 同一事件处理两次（投票双倍计数、
        // 命令执行两遍，审查 D1）。
        //
        // 代价：处理失败的事件不会被补发（服务端认为客户端已收到），
        // 所以 dispatch 失败时必须明确告警（见 handleDispatch 的 catch）。
        int resumeSeq = lastSeq == null ? 0 : lastSeq;''', "resume uses lastSeq"),

    ('''        } catch (Exception e) {
            // 处理失败 → **不**推进 ackedSeq：该事件未被真正处理，Resume
            // 时应当由服务端补发（若在这里也记 seq，事件就永久丢了）。
            throw e;''',
     '''        } catch (Exception e) {
            // 处理失败 → 不推进 ackedSeq。注意：Resume 用的是 lastSeq
            // （收到的最大序号），所以**这个事件不会被服务端补发** ——
            // 必须明确告警，否则会静默丢失（取舍见 sendResume 注释）。
            LOGGER.warn("[QQ官方] 事件处理失败，且不会由服务端补发（seq={}）：{}",
                    seq, e.toString());
            throw e;''', "dispatch failure warn"),
])

# ---------- D3：4008/4009 不清 session（先试 Resume） ----------
edit(r"ws\protocol\QQProtocol.java", [
    ('''    public static boolean isClearSessionCode(int code) {
        if (code == 4006 || code == 4007 || code == 4008 || code == 4009) {
            return true;
        }
        return code >= 4900 && code <= 4913;
    }''',
     '''    public static boolean isClearSessionCode(int code) {
        // 4006/4007：session 已失效，Resume 必被拒 → 清掉直接 Identify。
        //
        // 4008（发送过快）/4009（连接过期）**不清 session**：协议上这两类
        // 官方允许 Resume，清掉就意味着断点之后的事件永远不会补发
        // （挂机十几分钟必现 4009，期间的群消息全丢）。
        // 先试 Resume，若真被拒会收到 op:9 d=false —— 那条路径会清 session
        // 再走 Identify，有明确终止条件，不会死循环。
        if (code == 4006 || code == 4007) {
            return true;
        }
        return code >= 4900 && code <= 4913;
    }''', "4008/4009 keep session"),
])

print("---- resume fix done ----")
